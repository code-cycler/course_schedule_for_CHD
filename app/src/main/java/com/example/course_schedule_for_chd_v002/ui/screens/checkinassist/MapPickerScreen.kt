package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import android.preference.PreferenceManager
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
 * 全屏 Dialog 形态（编辑器 sheet 之上叠加，选完回填编辑器坐标）。
 *
 * **[v144] 用户反馈打磨**：
 * - 校区标注与直达：渭水/本部锚点 marker（InfoWindow 常开）+ 顶部跳转按钮；
 *   渭水中心改用用户实测教学楼点位中点（旧值偏东北 2.2km），本部为瓦片视觉定标
 * - 深缩放加载慢：osmdroid 下载线程 2→4、请求队列 40→128、内存 LRU 9→32
 * - 初始 zoom 17→16（先见校园全貌再点选）
 *
 * **[v147] 校区标注终态**：InfoWindow 常显四轮尝试真机全不生效（post / onGlobalLayout /
 * addOnFirstLayoutListener / 时序 hack）——弃常显，改**库原生点击弹窗**：置点
 * MapEventsOverlay 先加作回退层、校区 Marker 后加优先收事件，点钉弹校名、点空地置点；
 * 校区钉染蓝与置点默认绿钉区分（subagent 视觉发现同款图标两钉叠放无法区分）。
 */
private const val TAG = "MapPicker"

/**
 * [v144] 校区锚点（WGS-84，高德瓦片视觉定标 + 用户实测点交叉验证）。
 * 渭水 = 高德「长安大学渭水校区」校名标注位（z16 瓦片定标反算），与用户地图点选的
 * 两教学楼中点 (34.3709,108.8961) 仅偏 191m 互证——旧近似值 (34.3833,108.9139)
 * 实测偏东北约 2.2km，已弃用；
 * 本部 = 高德「长安大学南校区」标注位（z15 定标；北院更精锚待用户实测反馈）。
 */
private val WEISHUI_CENTER_WGS = GeoPoint(34.3719, 108.8978)
private val BENBU_CENTER_WGS = GeoPoint(34.2323, 108.9507)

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
    val mapViewRef = remember { mutableStateOf<MapView?>(null) }

    // osmdroid 初始化（userAgent 必须 = 包名，OSM 瓦片服务政策；缓存配置持久化）
    val initialized = remember {
        runCatching {
            Configuration.getInstance().apply {
                userAgentValue = context.packageName
                load(context, PreferenceManager.getDefaultSharedPreferences(context))
                // [v144] 深缩放加载慢调优：下载线程 2→4（对应 4 台瓦片机），
                // 请求队列 40→128（一屏深缩放瓦片不丢弃），内存 LRU 9→32
                tileDownloadThreads = 4
                tileDownloadMaxQueueSize = 128
                cacheMapTileCount = 32
            }
            true
        }.getOrElse {
            AppLogger.e(TAG, "[v141] osmdroid 初始化失败：${it.message}")
            false
        }
    }

    // [v144] 校区跳转（GCJ 网格定位 + 常用级 zoom，飞行动画）
    val flyToCampus: (GeoPoint, Double) -> Unit = { wgsCenter, zoom ->
        mapViewRef.value?.let { mv ->
            val (lat, lng) = CoordinateConverter.wgs84ToGcj02(wgsCenter.latitude, wgsCenter.longitude)
            mv.controller.animateTo(GeoPoint(lat, lng))
            mv.controller.setZoom(zoom)
        }
    }

    // [v144] 弃 AlertDialog 改自定义 Dialog：真机实测瓦片层把 AlertDialog 的
    // 标题/按钮区盖住（AndroidView 在 dialog 内容区的高度与绘制层级都不稳）。
    // [v145] 全屏改居中卡片 + 地图限正方形（用户反馈：全屏地图太大）——
    // 卡片高度自适应，底部按钮不再贴屏缘（上版被导航手势条裁切一半）。
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text("在地图上选点", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                if (!initialized) {
                    Text("地图组件初始化失败，请使用「采集当前位置」获取坐标")
                } else {
                    // [v144] 校区跳转按钮（用户反馈：地图应标注/直达渭水与本部校区）
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { flyToCampus(WEISHUI_CENTER_WGS, 16.0) },
                            modifier = Modifier.weight(1f)
                        ) { Text("📍渭水校区") }
                        OutlinedButton(
                            onClick = { flyToCampus(BENBU_CENTER_WGS, 16.0) },
                            modifier = Modifier.weight(1f)
                        ) { Text("📍本部校区") }
                    }
                    Spacer(Modifier.height(8.dp))
                    // [v145] 正方形地图（宽 × 宽）：用户反馈全屏地图太大，选点不需要纵长视野。
                    // [v146] 真机实测 MapView 绘制越界（语义树位置正常但瓦片盖掉标题/按钮，
                    // Compose AndroidView 默认不裁剪越界绘制）——双保险：clipToBounds +
                    // 原生 FrameLayout 包装（View 体系 clipChildren 默认裁剪子绘制）。
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clipToBounds(),
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                clipChildren = true
                                addView(
                                    MapView(ctx).apply {
                                        setTileSource(AmapTileSource)
                                        setMultiTouchControls(true)
                                        // [v144] 17→16：先见校园全貌再放大点选更直观（原 17 起步只见街区）
                                        controller.setZoom(16.0)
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
                                        // [v147] overlays 顺序 = 事件分发顺序（DefaultOverlayManager 反向遍历，
                                        // 后加的先收）：置点 MapEventsOverlay 先加作回退层，校区 Marker 后加
                                        // 优先收事件——点图钉走库原生 onSingleTapConfirmed 弹 InfoWindow，
                                        // 点空地落到回退层置点。常显三方案（post/onGlobalLayout/
                                        // addOnFirstLayoutListener）真机全不生效已弃，改交互式点击弹窗。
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
                                        // [v144] 校区锚点 marker（蓝钉与置点默认绿钉区分；点钉弹校名）
                                        overlays.add(campusMarker(this, "渭水校区", WEISHUI_CENTER_WGS))
                                        overlays.add(campusMarker(this, "本部校区", BENBU_CENTER_WGS))
                                        mapViewRef.value = this
                                    },
                                    FrameLayout.LayoutParams(
                                        FrameLayout.LayoutParams.MATCH_PARENT,
                                        FrameLayout.LayoutParams.MATCH_PARENT
                                    )
                                )
                            }
                        },
                        onRelease = { (it.getChildAt(0) as? MapView)?.onDetach() }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = picked?.let { "已选坐标（WGS-84）：%.6f, %.6f".format(it.first, it.second) }
                        ?: "点地图任意处置点；蓝钉为两校区位置（点击显示校名），上方按钮可直达",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) { Text("取消") }
                    Button(
                        enabled = picked != null,
                        onClick = { picked?.let { (lat, lng) -> onPicked(lat, lng) } },
                        modifier = Modifier.weight(1f)
                    ) { Text("使用此坐标") }
                }
            }
        }
    }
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
/**
 * [v144] 校区锚点 marker：定位校区中心，title 供 InfoWindow 点击弹出。
 * （WGS → GCJ 转换后放置，贴合高德瓦片网格。
 * [v147] 钉染蓝与置点默认绿钉区分——subagent 视觉发现同款图标两钉叠放无法区分；
 * osmdroid 6.1.20 Marker 无 textLabel API，文字走库原生点击弹窗。）
 */
private fun campusMarker(mapView: MapView, title: String, wgsCenter: GeoPoint): Marker {
    val (lat, lng) = CoordinateConverter.wgs84ToGcj02(wgsCenter.latitude, wgsCenter.longitude)
    return Marker(mapView).apply {
        position = GeoPoint(lat, lng)
        this.title = title
        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        icon?.mutate()?.setTint(0xFF42A5F5.toInt())
    }
}
// [v144] 校区切换已落地（渭水/本部锚点 + 跳转按钮）；本部坐标来源为瓦片视觉定标，
// 用户实测本部位置后可替换 BENBU_CENTER_WGS（原假设 I 数据缺口缩小为「待实测校准」）
