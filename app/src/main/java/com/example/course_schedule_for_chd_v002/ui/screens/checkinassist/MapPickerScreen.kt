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
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker

/**
 * [v141] C3 地图选点（L2 C3 / L1 §1：OSMDroid 浏览+置点+预览+回传 WGS-84）。
 *
 * 实测闸门三步的载体：② 真机渲染瓦片 ③ 点选回传坐标——真机装机后按 DoD 验证，
 * 任一不过 → 移除 osmdroid 依赖与本文件，按 ADR-0009 备选链（WebView→Intent）重估。
 *
 * 坐标系纪律：OSM 瓦片 = WGS-84，点选坐标直接回传**零转换**；若换高德瓦片（GCJ-02）
 * 需在回传前 CoordinateConverter.gcj02ToWgs84（瓦片源常量区已备注，真机体验 OSM 慢时切换）。
 * 全屏 Dialog 形态（编辑器 sheet 之上叠加，选完回填 latText/lngText）。
 */
private const val TAG = "MapPicker"

/** 渭水校区近似中心（初始视野；本部中心待数据=假设 I，到位前不提供本部按钮） */
private val WEISHUI_CENTER = GeoPoint(34.3833, 108.9139)

// 备选瓦片源（真机 OSM 慢时切换；GCJ-02 坐标系，回传前必须 gcj02ToWgs84）：
// val AMAP_TILE_URL = "http://mt1.aeminfo.com..." —— 以真机体验为准记批处理注记，未配不强加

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
                                setTileSource(TileSourceFactory.MAPNIK)
                                setMultiTouchControls(true)
                                controller.setZoom(17.0)
                                controller.setCenter(
                                    initial?.let { GeoPoint(it.first, it.second) } ?: WEISHUI_CENTER
                                )
                                overlays.add(tapOverlay(this) { lat, lng ->
                                    picked = lat to lng
                                    AppLogger.i(TAG, "[v141] 地图置点: %.6f,%.6f".format(lat, lng))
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
                if (marker !in mapView.overlays) mapView.overlays.add(marker) else mapView.invalidate()
                onPick(p.latitude, p.longitude)
            }
            return true
        }

        override fun longPressHelper(p: GeoPoint?): Boolean = false
    })
}
// 校区切换按钮（L1 §2.7）：本部中心坐标待数据（假设 I），到位后再加切换行——当前仅渭水初始视野
