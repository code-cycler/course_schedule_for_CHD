package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import android.preference.PreferenceManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.geo.CoordinateConverter
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker

/**
 * [v141] C3 地图选点（L2 C3 / L1 §1：OSMDroid 浏览+置点+预览+回传 WGS-84）。
 *
 * 实测闸门三步的载体：② 真机渲染瓦片 ③ 点选回传坐标——真机装机后按 DoD 验证，
 * 任一不过 → 移除 osmdroid 依赖与本文件，按 ADR-0009 备选链（WebView→Intent）重估。
 *
 * **[v142] 瓦片源实测定稿：高德栅格瓦片**（真机实测 tile.openstreetmap.org 100% 丢包，
 * webrd0{1-4}.is.autonavi.com 53ms 200——L2 预案「OSM 慢则高德瓦片 URL 直配」触发）。
 * 高德瓦片 = GCJ-02 坐标系，双向转换纪律：
 * - 初始视野 center 用 wgs84ToGcj02(渭水WGS)——瓦片网格按 slippy 数学定位，内容在 GCJ 偏移位置
 * - 点选回传：osmdroid 返回的点击坐标 = GCJ 网格坐标，经 gcj02ToWgs84 转回真实 WGS-84 入库
 *   （marker 仍放点击原位贴合屏幕显示）。
 * 全屏 Dialog 形态（编辑器 sheet 之上叠加，选完回填 latText/lngText）。
 */
private const val TAG = "MapPicker"

/** 渭水校区近似中心（WGS-84；初始视野经 wgs84ToGcj02 转换后定位） */
private val WEISHUI_CENTER_WGS = GeoPoint(34.3833, 108.9139)

/**
 * 高德栅格瓦片源（路网图 style=8；无需 Key 的公开瓦片服务，用瓦片不装 SDK 不破 ADR-0002 免 Key 约束）
 */
private object AmapTileSource : OnlineTileSourceBase(
    "AMap",
    0 /* minZoom */, 19 /* maxZoom */,
    256 /* tileSize */, ".png",
    arrayOf(
        "https://webrd01.is.autonavi.com/appmaptile",
        "https://webrd02.is.autonavi.com/appmaptile",
        "https://webrd03.is.autonavi.com/appmaptile",
        "https://webrd04.is.autonavi.com/appmaptile"
    )
) {
    override fun getTileURLString(pTileIndex: Long): String {
        val z = MapTileIndex.getZoom(pTileIndex)
        val x = MapTileIndex.getX(pTileIndex)
        val y = MapTileIndex.getY(pTileIndex)
        return baseUrl + "?x=$x&y=$y&z=$z&lang=zh_cn&size=1&scale=1&style=8"
    }
}

@Composable
fun MapPickerDialog(
    initial: Pair<Double, Double>? = null,
    onPicked: (lat: Double, lng: Double) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var picked by remember { mutableStateOf(initial) }

    // osmdroid 初始化（userAgent 必须 = 包名，OSM 瓦片服务政策；缓存配置持久化）
    val initialized = remember {
        runCatching {
            Configuration.getInstance().apply {
                userAgentValue = context.packageName
                load(context, PreferenceManager.getDefaultSharedPreferences(context))
            }
            true
        }.getOrElse {
            AppLogger.e(TAG, "[v141] osmdroid 初始化失败：${it.message}")
            false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("在地图上选点") },
        text = {
            Column {
                if (!initialized) {
                    Text("地图组件初始化失败，请使用「采集当前位置」或手动输入经纬度")
                } else {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(420.dp),
                        factory = { ctx ->
                            MapView(ctx).apply {
                                setTileSource(AmapTileSource)
                                setMultiTouchControls(true)
                                controller.setZoom(17.0)
                                // 高德瓦片（GCJ-02）：初始视野用转换后的校区坐标才能落在校园上；
                                // 编辑已有位置时同样转换后定位
                                controller.setCenter(
                                    initial?.let {
                                        CoordinateConverter.wgs84ToGcj02(it.first, it.second)
                                            .let { (lat, lng) -> GeoPoint(lat, lng) }
                                    } ?: CoordinateConverter.wgs84ToGcj02(
                                        WEISHUI_CENTER_WGS.latitude, WEISHUI_CENTER_WGS.longitude
                                    ).let { (lat, lng) -> GeoPoint(lat, lng) }
                                )
                                overlays.add(tapOverlay(this) { gcjLat, gcjLng ->
                                    // 点击坐标是 GCJ 网格坐标 → 转真实 WGS-84 回传（marker 放原位贴屏）
                                    val (wgsLat, wgsLng) = CoordinateConverter.gcj02ToWgs84(gcjLat, gcjLng)
                                    picked = wgsLat to wgsLng
                                    AppLogger.i(
                                        TAG,
                                        "[v142] 地图置点: gcj=%.6f,%.6f → wgs=%.6f,%.6f".format(
                                            gcjLat, gcjLng, wgsLat, wgsLng
                                        )
                                    )
                                })
                            }
                        },
                        onRelease = { it.onDetach() }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = picked?.let { "已选坐标（WGS-84）：%.6f, %.6f".format(it.first, it.second) }
                        ?: "点击地图任意位置置点（默认视野为渭水校区，可拖动缩放）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                enabled = picked != null,
                onClick = { picked?.let { (lat, lng) -> onPicked(lat, lng) } }
            ) { Text("使用此坐标") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 单击置点 overlay（点选即移动 marker；再点别处覆盖——与「一个位置一个点」语义一致） */
private fun tapOverlay(mapView: MapView, onPick: (Double, Double) -> Unit): MapEventsOverlay {
    val marker = Marker(mapView).apply {
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        title = "签到位置"
    }
    return MapEventsOverlay(object : MapEventsReceiver {
        override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
            if (p != null) {
                marker.position = p
                if (marker !in mapView.overlays) mapView.overlays.add(marker)
                // [v142] 真机实证：add/移位后必须显式 invalidate，否则 marker 不重绘
                mapView.invalidate()
                onPick(p.latitude, p.longitude)
            }
            return true
        }

        override fun longPressHelper(p: GeoPoint?): Boolean = false
    })
}
// 校区切换按钮（L1 §2.7）：本部中心坐标待数据（假设 I），到位后再加切换行——当前仅渭水初始视野
