package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.BuildFlags
import org.koin.androidx.compose.koinViewModel

/**
 * [v114] 签到辅助主界面
 * [v152] E5 六分区信息架构重组（L1 §6.1，破坏式更新）：
 * 顶部 NLS 警示条之下依次为——
 * ① 状态总览（四芯片只读汇总）→ 手动提交（二维码）→ ② 签到历史 → ③ 使用手册入口 →
 * ④ 畅课连接与轮询（原「设置」+「轮询通道」+「权限状态」三区合并）→ ⑤ 签到位置 →
 * ⑥ 开发者选项（默认折叠，开发向按钮藏不删）。
 * 共 7 个可见分组（手动提交算常用功能独立分区，不计入六分区）。
 * [v160] 手动提交分区与开发者选项里的「QR 识别测试」按钮挂在构建类型常量后面，只在调试包（契约层 §2.5）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CheckInAssistScreen(
    onBack: () -> Unit,
    onNavigateToConnect: () -> Unit = {},
    onNavigateToQrScanTest: () -> Unit = {},
    // [v152] E3 手动提交入口组：条目点击 → qr_submit 深链（rollcallId + courseHint）
    onNavigateToQrSubmit: (String, String?) -> Unit = { _, _ -> },
    // [v152] E5 分区 3：使用手册入口 → ManualScreen
    onNavigateToManual: () -> Unit = {},
    viewModel: CheckInAssistViewModel = koinViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // [v128] 自启动回报确认框的 UI 侧开关（ON_RESUME 时若 ViewModel 标记待确认则弹）
    var showAutoStartConfirm by remember { mutableStateOf(false) }

    // [v114] 跳转本应用详情页（权限被永久拒绝时，运行时申请器不弹窗，统一跳设置页）
    val openAppDetailsSettings = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    // 一次性提示
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // 运行时权限请求：定位 + 通知
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        viewModel.refreshPermissions()
    }
    // 进入页面时请求一次
    LaunchedEffect(Unit) {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    // [v114] 回到前台时刷新权限状态——模拟定位应用、通知使用权是在外部设置页改的，
    // 运行时权限申请器管不到，需在 ON_RESUME 重新检测
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
                viewModel.checkNlsHealth()
                viewModel.checkFullscreenChannel() // [v143] 从系统设置回来后降级警示自动消解
                viewModel.refreshManualSubmitEntries() // [v152] E3 手动提交入口组随回前台刷新
                // [v128] 刚从自启动设置页回来 → 弹回报确认框（无 API 可查，只能问用户）
                if (viewModel.uiState.value.autoStartConfirmPending) showAutoStartConfirm = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // [v126] 位置数据导入（换机/重装迁移，ACTION_OPEN_DOCUMENT 选 JSON；结果走 message 提示）
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::importLocations) }

    // [v127] 位置数据导出（SAF 另存为：用户亲自选保存位置，与导入对称；不再写私有目录+分享面板）
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(viewModel::exportLocationsTo) }

    // [v152] E4 签到数据导出（SAF 另存 CreateDocument；对齐位置导出范式，ViewModel 写 Uri）
    val exportCheckInLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(viewModel::exportCheckInData) }

    // 编辑器
    // [v141] C3 地图选点状态（Dialog 叠加在 sheet 上；选完回填 pendingMapPick）
    var mapPickerOpen by remember { mutableStateOf(false) }
    var pendingMapPick by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    if (state.editorOpen) {
        LocationEditorSheet(
            editing = state.editing,
            courseRoomMap = state.courseRoomMap,
            onSave = viewModel::saveLocation,
            onDismiss = viewModel::closeEditor,
            onOpenMapPicker = { mapPickerOpen = true },
            pendingMapPick = pendingMapPick
        )
    }
    if (state.editorOpen && mapPickerOpen) {
        MapPickerDialog(
            // [v144] 优先级：本次会话已选过的点 > 正在编辑的位置 > 渭水校区中心
            initial = pendingMapPick ?: state.editing?.let { it.latitude to it.longitude },
            onPicked = { lat, lng ->
                pendingMapPick = lat to lng
                mapPickerOpen = false
            },
            onDismiss = { mapPickerOpen = false }
        )
    }

    // [v126] 畅课通知原文记录查看（最近 50 条，长按可复制）
    if (state.notificationLogOpen) {
        AlertDialog(
            onDismissRequest = viewModel::closeNotificationLog,
            title = { Text("畅课通知记录（最近 ${state.notificationLog.size} 条）") },
            text = {
                Column {
                    if (state.notificationLog.isEmpty()) {
                        Text("还没有收到过畅课通知（含营销/普通推送都会记录在此）")
                    } else {
                        LazyColumn(modifier = Modifier.height(360.dp)) {
                            items(state.notificationLog.reversed()) { record ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {},
                                            onLongClick = {
                                                val cm = context.getSystemService(
                                                    android.content.Context.CLIPBOARD_SERVICE
                                                ) as android.content.ClipboardManager
                                                cm.setPrimaryClip(
                                                    android.content.ClipData.newPlainText(
                                                        "畅课通知",
                                                        "${record.title.orEmpty()} ${record.text.orEmpty()}"
                                                    )
                                                )
                                            }
                                        )
                                        .padding(vertical = 6.dp)
                                ) {
                                    Text(
                                        record.title.orEmpty().ifBlank { "（无标题）" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        record.text.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
                                            .format(java.util.Date(record.timestamp))} · 渠道 ${record.channelId.orEmpty().ifBlank { "-" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Text(
                            "长按单条复制原文（关键字校准用）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::closeNotificationLog) { Text("关闭") }
            }
        )
    }

    // [v128] 自启动回报确认（从系统「应用启动管理」回来后弹；无标准 API 可查，只能问用户）
    if (showAutoStartConfirm) {
        AlertDialog(
            onDismissRequest = {
                showAutoStartConfirm = false
                viewModel.dismissAutoStartConfirm()
            },
            title = { Text("启动权限都设置好了吗？") },
            text = {
                Text(
                    "请到系统「应用启动管理」检查两个应用：\n" +
                        "【本应用】关闭「自动管理」改手动管理，三开关全开：\n" +
                        "• 自启动——重启后监听自动恢复\n" +
                        "• 关联启动 / 后台运行——畅课联动与轮询的前提\n" +
                        "【畅课】同样关闭「自动管理」，至少开启「允许关联启动」\n" +
                        "（荣耀定义关联启动 = 可被其他应用启动；不开则本应用拉不起畅课）"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showAutoStartConfirm = false
                    viewModel.answerAutoStartConfirm(true)
                }) { Text("已开启") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAutoStartConfirm = false
                    viewModel.answerAutoStartConfirm(false)
                }) { Text("还没开启") }
            }
        )
    }

    // 手动选位置
    if (state.pendingManualSelection.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = viewModel::dismissManualSelection,
            title = { Text("选择签到位置") },
            text = {
                Column {
                    state.pendingManualSelection.forEach { loc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.onManualSelected(loc) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.LocationOn, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(loc.name)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissManualSelection) { Text("取消") }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("签到辅助") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // ===== [v126] NLS 疑似未绑定警示条（>24h 无心跳；E5 重组后维持页面顶部） =====
            if (state.nlsSuspectUnbound) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "⚠ 通知监听可能未生效",
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            "超过 24 小时没有收到通知心跳。可尝试重连，或在「通知使用权」里关掉本应用再重新打开。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { viewModel.verifyNlsBinding() }) { Text("验证监听") }
                            TextButton(onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }) { Text("去设置") }
                        }
                    }
                }
            }

            // ===== [v152] E5 分区 1 · 状态总览（L1 §6.1：四状态芯片只读汇总，一屏看健康度）=====
            SectionHeader("状态总览", "四项核心状态与健康度一览")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusOverviewChip(
                    label = "畅课连接",
                    ok = state.tronClassConnected,
                    okText = "已连接",
                    badText = "未连接",
                    modifier = Modifier.weight(1f)
                )
                StatusOverviewChip(
                    label = "轮询通道",
                    ok = state.pollingEnabled,
                    okText = "开",
                    badText = "关",
                    modifier = Modifier.weight(1f)
                )
                StatusOverviewChip(
                    label = "自动签到",
                    ok = state.autoSubmitEnabled,
                    okText = "开",
                    badText = "关",
                    modifier = Modifier.weight(1f)
                )
                StatusOverviewChip(
                    label = "通知监听",
                    ok = state.notificationListenerEnabled,
                    okText = "正常",
                    badText = "未授权",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(16.dp))

            // [v160] 手动提交分区挂在构建类型常量后面：正式包不带这个分区（契约层 §2.5）
            if (BuildFlags.QR_UI) {
                // ===== [v152] E3 手动提交（二维码代提交入口组；E5 重组为独立分区，置于历史之前）=====
                SectionHeader("手动提交（二维码）", "检出未自动处理的签到，点按拍码补交")
                if (state.manualSubmitEntries.isEmpty()) {
                    Text(
                        "暂无可提交的签到——先连接畅课并保持轮询开启，检出签到后会出现在这里",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    state.manualSubmitEntries.forEach { entry ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable {
                                    onNavigateToQrSubmit(entry.rollcallId, entry.courseHint)
                                }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    entry.courseHint ?: "签到 ${entry.rollcallId}",
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    buildString {
                                        append("签到号 ${entry.rollcallId} · ${entry.kind.name}")
                                        append(" · ").append(
                                            java.text.SimpleDateFormat(
                                                "HH:mm", java.util.Locale.getDefault()
                                            ).format(java.util.Date(entry.detectedAt))
                                        )
                                        append(" 检出")
                                        if (entry.statusUnknown) append(" · 状态未知，可能已关闭")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (entry.statusUnknown) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
                Text(
                    "点条目进入拍码/相册/粘贴提交页；二维码有时效（秒级），检出后尽快提交",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(16.dp))
            }

            // ===== [v152] E5 分区 2 · 签到历史卡片（E4 建区迁位至状态总览/手动提交之后）=====
            var historyExpandedUi by remember { mutableStateOf(false) }
            SectionHeader("签到历史", "自动/手动签到记录与数据导出（已脱敏）")
            if (state.history.isEmpty()) {
                Text(
                    "暂无签到记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                state.history.forEach { row -> CheckInHistoryRow(row) }
                TextButton(onClick = {
                    historyExpandedUi = !historyExpandedUi
                    if (historyExpandedUi) viewModel.expandHistory() else viewModel.collapseHistory()
                }) {
                    Text(if (historyExpandedUi) "收起" else "查看全部")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val ts = java.text.SimpleDateFormat(
                            "yyyyMMdd_HHmmss", java.util.Locale.getDefault()
                        ).format(java.util.Date())
                        exportCheckInLauncher.launch("chd_checkin_export_$ts.json")
                    },
                    enabled = !state.exportInProgress,
                    modifier = Modifier.weight(1f)
                ) { Text(if (state.exportInProgress) "导出中…" else "导出（另存）") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val intent = viewModel.prepareShareIntent()
                            intent?.let {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent.createChooser(it, "分享签到数据")
                                    )
                                }.onFailure { viewModel.notifyMessage("无法启动分享：${it.message}") }
                            }
                        }
                    },
                    enabled = !state.exportInProgress,
                    modifier = Modifier.weight(1f)
                ) { Text("分享") }
            }

            Spacer(Modifier.height(16.dp))

            // ===== [v152] E5 分区 3 · 使用手册入口（L1 §6.1：顶部显眼按钮 → ManualScreen）=====
            SectionHeader("使用手册", "控件用法与时机速查")
            Button(
                onClick = onNavigateToManual,
                modifier = Modifier.fillMaxWidth()
            ) { Text("打开使用手册") }

            Spacer(Modifier.height(16.dp))

            // ===== [v152] E5 分区 4 · 畅课连接与轮询（原「设置」+「轮询通道」合并，权限状态归并于此）=====
            SectionHeader("畅课连接与轮询", "连接畅课、轮询与触发行为配置")
            if (!state.tronClassConnected) {
                OutlinedButton(
                    onClick = onNavigateToConnect,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("连接畅课账号（轮询前置）") }
                Text(
                    "畅课通知被吞/文案不命中时的兜底通道：登录一次畅课，上课时段自动查询签到状态",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("畅课已连接")
                    Row {
                        // [v136] C1：连接活性随时可验（token 失效/域名不可达不再等课时窗口才暴露）
                        TextButton(onClick = viewModel::testTronClassConnection) { Text("测试连接") }
                        TextButton(onClick = viewModel::disconnectTronClass) { Text("断开") }
                    }
                }
                state.connectionTestResult?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("课时有窗轮询畅课签到")
                        Text(
                            // [v152] E5 真删过时文案「每 30 秒查一次」，对齐 v148 自适应两档
                            // （TronClassPoller.adaptiveTickMs：常态 30s，检出进行中签到 15s）
                            "课前 5 分钟至课后 10 分钟自动查询；常态约 30 秒一次，" +
                                "检出进行中签到加密至 15 秒；无课时段不请求",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.pollingEnabled,
                        onCheckedChange = viewModel::setPollingEnabled
                    )
                }
                // [v139] C4 自动签到开关（GPS 雷达自动提交；依赖轮询通道发现签到）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("自动签到（GPS 雷达）")
                        Text(
                            "轮询发现 GPS 雷达签到后，用已保存位置自动提交（坐标转 GCJ-02，附匹配依据通知）；" +
                                "蓝牙雷达、超出范围或位置不唯一时不盲试，改为提醒你手动处理",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.autoSubmitEnabled,
                        onCheckedChange = viewModel::setAutoSubmitEnabled
                    )
                }
                // [v138] C2 停滞警示条（grill Q6：窗内心跳缺失超两拍——服务死了可见可定位）
                if (state.pollingEnabled && state.pollingStalled) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "⚠ 课时窗口内轮询心跳缺失——服务可能已被系统终止，尝试重新开启轮询开关",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            // [v143] C5 全屏渠道降级警示（A5' step3；假设 G 实证 MagicOS 自动降 HIGH→DEFAULT，
            // 降级后强通知自动回退横幅不静默，但息屏点亮全屏的触达保底需要用户手动开「紧急」）
            if (state.fullscreenChannelDegraded) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "⚠ 全屏强提醒被系统降级为普通通知（息屏无法点亮全屏）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = viewModel::openFullscreenChannelSettings) {
                        Text("去开启")
                    }
                }
            }

            // —— 触发行为（原「设置区」内容并入本分区）——
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("收到签到触发后自动打开畅课")
                Switch(
                    checked = state.settings.autoOpenChaoqing,
                    onCheckedChange = { viewModel.updateSettings(autoOpenChaoqing = it) }
                )
            }
            Spacer(Modifier.height(8.dp))
            // [v133] 拖动过程只改内存 state、松手 onValueChangeFinished 才落盘一次
            // （此前每 tick 写一次 DataStore，实测拖一下 1.4 秒约 40 次写盘）
            var durationInput by remember { mutableStateOf<Float?>(null) }
            Text("虚拟定位保持时长：${(durationInput?.toInt()) ?: state.settings.mockDurationMinutes} 分钟")
            Slider(
                value = durationInput ?: state.settings.mockDurationMinutes.toFloat(),
                onValueChange = { durationInput = it },
                onValueChangeFinished = {
                    durationInput?.let { viewModel.updateSettings(mockDurationMinutes = it.toInt()) }
                    durationInput = null
                },
                valueRange = 1f..10f,
                steps = 8
            )

            Spacer(Modifier.height(8.dp))
            // 签到通知关键字（可配置）：本地 state 避免 DataStore 往返导致光标跳动
            var keywordsInput by remember { mutableStateOf<String?>(null) }
            OutlinedTextField(
                value = keywordsInput ?: state.keywordsText,
                onValueChange = {
                    keywordsInput = it
                    viewModel.updateKeywords(it)
                },
                label = { Text("签到通知关键字（逗号分隔）") },
                placeholder = { Text("签到,考勤,点名") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "命中任一关键字即视为签到通知；开学收到真实签到后可按实际文案调整",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // —— 前置权限（原「权限状态」六行归并进本分区：轮询/触发链路的前提，点击行可修复）——
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("前置权限", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleSmall)
                IconButton(onClick = { viewModel.refreshPermissions() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新权限状态")
                }
            }
            PermissionStatusRow(
                ok = state.mockAppEnabled,
                label = "模拟位置应用",
                hint = "开发者选项 → 选择模拟位置信息应用 → 选本应用",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
            PermissionStatusRow(
                ok = state.locationPermissionGranted,
                label = "定位权限",
                hint = "点击跳转应用详情，在「权限」中开启定位",
                onClick = { openAppDetailsSettings() }
            )
            PermissionStatusRow(
                ok = state.notificationPermissionGranted,
                label = "通知权限",
                hint = "点击跳转应用详情，开启通知",
                onClick = { openAppDetailsSettings() }
            )
            PermissionStatusRow(
                ok = state.notificationListenerEnabled,
                label = "通知使用权（监听签到）",
                hint = "设置 → 通知 → 通知使用权 → 开启本应用",
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            )
            // [v126] 电池优化白名单（荣耀省电管控杀后台风险；点击直申系统对话框，失败跳设置列表）
            PermissionStatusRow(
                ok = state.batteryWhitelisted,
                label = "电池优化白名单",
                hint = if (state.batteryWhitelisted) "已豁免，后台不易被杀" else "点击申请「忽略电池优化」，降低监听被系统杀掉的概率",
                onClick = {
                    if (context is android.app.Activity) {
                        if (!com.example.course_schedule_for_chd_v002.util.PowerSaveWhitelist.request(context)) {
                            com.example.course_schedule_for_chd_v002.util.PowerSaveWhitelist.openSettings(context)
                        }
                        // 回到前台后 refreshPermissions 会刷新状态
                    }
                }
            )
            // [v128→v130] 自启动/后台启动（各厂商私有设置无查询 API：深链直达，回前台回报确认）
            PermissionStatusRow(
                ok = state.settings.autoStartConfirmed,
                label = "自启动/后台启动",
                hint = if (state.settings.autoStartConfirmed) {
                    "已记录开启；系统更新可能重置该设置，建议点进来复查"
                } else {
                    "点击进入系统设置：本应用与「畅课」都改为手动管理，检查自启动/关联启动/后台运行均允许"
                },
                onClick = {
                    val opened = com.example.course_schedule_for_chd_v002.util.AutoStartLauncher.openSettings(context)
                    if (opened) viewModel.onAutoStartSettingVisited()
                    else viewModel.notifyMessage("无法直达自启动设置，请在应用详情页手动查找")
                }
            )

            Spacer(Modifier.height(16.dp))

            // ===== [v152] E5 分区 5 · 签到位置（现状保留迁位）=====
            SectionHeader("签到位置（${state.locations.size}）", "保存常用位置并一键选用触发")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("位置列表", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.titleSmall)
                IconButton(onClick = { viewModel.openEditor(null) }) {
                    Icon(Icons.Filled.Add, contentDescription = "新增")
                }
            }
            Spacer(Modifier.height(8.dp))

            // [v126] 位置选用下拉（签到位置改下拉：选已有位置立即使用；新建走右上角 +）
            if (state.locations.isNotEmpty()) {
                var useMenuExpanded by remember { mutableStateOf(false) }
                val selectedName = state.locations
                    .firstOrNull { it.id == state.selectedLocationId }?.name ?: "选择要使用的位置"
                androidx.compose.material3.ExposedDropdownMenuBox(
                    expanded = useMenuExpanded,
                    onExpandedChange = { useMenuExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedName,
                        onValueChange = { },
                        readOnly = true,
                        label = { Text("签到位置") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(),
                        trailingIcon = {
                            IconButton(onClick = { useMenuExpanded = !useMenuExpanded }) {
                                Icon(Icons.Filled.ArrowDropDown, contentDescription = "选择位置")
                            }
                        }
                    )
                    androidx.compose.material3.DropdownMenu(
                        expanded = useMenuExpanded,
                        onDismissRequest = { useMenuExpanded = false },
                        modifier = Modifier.exposedDropdownSize()
                    ) {
                        state.locations.forEach { loc ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(loc.name) },
                                onClick = {
                                    viewModel.onSelectedLocationChanged(loc.id)
                                    useMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = viewModel::useSelectedLocation,
                    enabled = state.selectedLocationId != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.LocationOn, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("使用该位置（立即触发）")
                }
                Spacer(Modifier.height(8.dp))
            }

            if (state.locations.isEmpty()) {
                Text(
                    "还没有签到位置，点右上角 + 添加一个",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                state.locations.forEach { loc -> LocationCard(loc, viewModel) }
            }

            Spacer(Modifier.height(16.dp))

            // ===== [v152] E5 分区 6 · 开发者选项（默认折叠；L1 §6.1 开发向按钮藏不删）=====
            var devExpanded by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { devExpanded = !devExpanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("开发者选项", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "装机核验与故障排查工具",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    if (devExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (devExpanded) "收起开发者选项" else "展开开发者选项"
                )
            }
            AnimatedVisibility(visible = devExpanded) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    // [v126] 测试与调试（全部手机端自助，不依赖电脑）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = viewModel::sendTestNotification,
                            modifier = Modifier.weight(1f)
                        ) { Text("端到端测试通知") }
                        OutlinedButton(
                            onClick = viewModel::verifyNlsBinding,
                            modifier = Modifier.weight(1f)
                        ) { Text("验证监听绑定") }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 模拟触发（E5 由页面主区迁入折叠区）
                    Button(
                        onClick = {
                            viewModel.refreshPermissions()
                            viewModel.triggerMock()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("模拟签到触发")
                    }
                    // [v114] 手动停止虚拟定位（会话激活时可用）
                    if (state.mockLocationActive) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = viewModel::stopMock,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("■  停止虚拟定位", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = viewModel::openNotificationLog,
                            modifier = Modifier.weight(1f)
                        ) { Text("畅课通知记录（${state.notificationLog.size}）") }
                        OutlinedButton(
                            onClick = {
                                val ts = java.text.SimpleDateFormat(
                                    "yyyyMMdd_HHmmss", java.util.Locale.getDefault()
                                ).format(java.util.Date())
                                exportLauncher.launch("checkin_locations_$ts.json")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("位置导出") }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json")) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("位置导入（换机迁移）") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val result = com.example.course_schedule_for_chd_v002.util.LogExporter.exportLogs(context)
                                if (result.success) {
                                    viewModel.notifyMessage("日志已导出：${result.file?.name}（${result.formattedSize}）")
                                } else {
                                    viewModel.notifyMessage("日志导出失败：${result.error ?: "未知错误"}")
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("导出日志（含触发管线事件）") }
                    // [v160] 识别测试入口挂在构建类型常量后面：正式包不带
                    if (BuildFlags.QR_UI) {
                        Spacer(Modifier.height(8.dp))
                        // [v152] E1 识别栈实测闸门入口
                        OutlinedButton(
                            onClick = onNavigateToQrScanTest,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("QR 识别测试") }
                    }
                    // [v168] 调试维护区：换票链探测与三个维护动作。两份源集各有一个同名函数，正式包那份是空的
                    DeveloperMaintenanceSection()
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * [v152] E5 分区标题 + 副文案（L1 §6.2：每分区标题下一句 ≤20 字，手册集中原则的页面侧轻提示）。
 */
@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))
}

/**
 * [v152] E5 分区 1 状态芯片：只读汇总，不承载操作（操作入口在对应分区）。
 */
@Composable
private fun StatusOverviewChip(
    label: String,
    ok: Boolean,
    okText: String,
    badText: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (ok) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (ok) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error
                        )
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (ok) okText else badText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

/**
 * [v152] E4 历史卡片单条：kind / outcome（含 errorCode）/ 时间 / channel / courseHint。
 */
@Composable
private fun CheckInHistoryRow(
    row: com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(
                buildString {
                    append("[${row.kind}] ")
                    append(row.outcome)
                    if (!row.errorCode.isNullOrBlank()) append(" · ${row.errorCode}")
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (row.outcome == "SUBMITTED") {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                buildString {
                    append(
                        java.text.SimpleDateFormat(
                            "MM-dd HH:mm", java.util.Locale.getDefault()
                        ).format(java.util.Date(row.occurredAt))
                    )
                    append(" · ").append(row.channel)
                    row.courseHint?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun LocationCard(loc: CheckInLocation, viewModel: CheckInAssistViewModel) {
    var confirmDelete by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(loc.name, fontWeight = FontWeight.Medium)
                Text(
                    "%.6f, %.6f".format(loc.latitude, loc.longitude),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val assoc = listOfNotNull(
                    loc.linkedCourseIds.takeIf { it.isNotEmpty() }?.joinToString("/"),
                    loc.linkedRoomNames.takeIf { it.isNotEmpty() }?.joinToString("/")
                ).joinToString(" · ")
                if (assoc.isNotEmpty()) {
                    Text(
                        "关联：$assoc",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = { viewModel.openEditor(loc) }) {
                Icon(Icons.Filled.Edit, contentDescription = "编辑")
            }
            IconButton(onClick = { confirmDelete = true }) {
                Icon(Icons.Filled.Delete, contentDescription = "删除", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除「${loc.name}」？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteLocation(loc.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } }
        )
    }
}
