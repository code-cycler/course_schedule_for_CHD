package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.domain.repository.ICheckInLocationRepository
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerCoordinator
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerCoordinator.TriggerResult
import com.example.course_schedule_for_chd_v002.service.checkin.polling.selfTestText
import com.example.course_schedule_for_chd_v002.service.mocklocation.MockLocationController
import com.example.course_schedule_for_chd_v002.service.mocklocation.MockLocationService
import com.example.course_schedule_for_chd_v002.util.CheckInDataExporter
import com.example.course_schedule_for_chd_v002.util.PowerSaveWhitelist
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * [v114] 签到辅助 ViewModel
 *
 * 触发逻辑（选位置 + 启动 Mock + 可选打开畅课）委托给 [CheckInTriggerCoordinator]，
 * 与后台通知监听服务共用同一套逻辑；本 ViewModel 只负责把 [TriggerResult] 映射到 UI 状态。
 */
class CheckInAssistViewModel(
    private val app: Application,
    private val locationRepository: ICheckInLocationRepository,
    private val userPreferences: UserPreferences,
    private val triggerCoordinator: CheckInTriggerCoordinator,
    private val courseRepository: com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository,
    private val nlsHealth: com.example.course_schedule_for_chd_v002.service.checkin.NlsHealthMonitor,
    private val tronClassPoller: com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller,
    // [v152] E3 手动提交入口组双兜底源 2（历史表近 2h 检出查询）
    private val checkInHistoryRepository: com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository,
    // [v152] E4 导出链 probeSamples 节数据源（JSONL 环形样本读取）
    private val probeSampleStore: com.example.course_schedule_for_chd_v002.service.checkin.polling.ProbeSampleStore
) : ViewModel() {

    /** [v152] E4 历史卡片默认展示条数（L1 §6.1 分区 2：最近 10 条） */
    private companion object {
        const val HISTORY_RECENT_LIMIT = 10
        const val TAG = "CheckInDataExporter"
    }

    private val _uiState = MutableStateFlow(CheckInAssistUiState())
    val uiState: StateFlow<CheckInAssistUiState> = _uiState.asStateFlow()

    init {
        observeLocations()
        observeSettings()
        observeKeywords()
        observeNotificationLog()
        refreshPermissions()
        loadCourseRoomMap()
        checkNlsHealth()
        observeTronClassConnection()
        checkPollingHealth() // [v138] C2 轮询停滞警示（进页即查一次）
        checkFullscreenChannel() // [v143] C5 全屏渠道降级警示（A5' step3）
        refreshManualSubmitEntries() // [v152] E3 手动提交入口组（进页即派生一次，回前台再刷）
        observeHistory() // [v152] E4 签到历史摘要订阅（历史卡片）
    }

    /**
     * [v152] E4 签到历史摘要订阅（L1 §6.1 分区 2：默认最近 [HISTORY_RECENT_LIMIT] 条）。
     * 「查看全部」展开态（[historyExpanded]）时 Flow 发射不覆盖全量列表——避免持续发射
     * 把 all() 结果冲回 10 条。
     */
    private var historyExpanded = false

    private fun observeHistory() {
        viewModelScope.launch {
            checkInHistoryRepository.recent(HISTORY_RECENT_LIMIT).collect { list ->
                if (!historyExpanded) {
                    _uiState.update { it.copy(history = list) }
                }
            }
        }
    }

    /** [v152] E4 「查看全部」：切全量（历史表无容量上限，一次性拉取；E5 重组时统一） */
    fun expandHistory() {
        historyExpanded = true
        viewModelScope.launch {
            val all = runCatching { checkInHistoryRepository.all() }
                .onFailure { AppLogger.w(TAG, "拉取全部历史失败: ${it.message}") }
                .getOrDefault(emptyList())
            _uiState.update { it.copy(history = all) }
        }
    }

    /** [v152] E4 「收起」：回到最近 [HISTORY_RECENT_LIMIT] 条（Flow 订阅恢复接管） */
    fun collapseHistory() {
        historyExpanded = false
        viewModelScope.launch {
            val recent = runCatching { checkInHistoryRepository.recent(HISTORY_RECENT_LIMIT).firstOrNull() }
                .onFailure { AppLogger.w(TAG, "拉取最近历史失败: ${it.message}") }
                .getOrNull().orEmpty()
            _uiState.update { it.copy(history = recent) }
        }
    }

    /**
     * [v152] E4 三源组装导出 JSON（IO；脱敏在 [CheckInDataExporter.buildExportJson]
     * 组装层结构性生效——L1 §5.4 五规则 + ADR-0014 决策 4 单向门）。
     * 失败返回 null（message 通道提示）。
     */
    private suspend fun buildExportJsonOrNull(): String? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                CheckInDataExporter.buildExportJson(
                    history = checkInHistoryRepository.all(),
                    probeSamples = probeSampleStore.readAll(),
                    notificationLog = _uiState.value.notificationLog,
                    appVersion = CheckInDataExporter.readAppVersion(app),
                    now = System.currentTimeMillis()
                )
            }.onFailure {
                AppLogger.w(TAG, "组装导出 JSON 失败: ${it.message}")
            }.getOrNull()
        }

    /**
     * [v152] E4 SAF 另存通道（L1 §5.3）：UI 侧持 `CreateDocument("application/json")`
     * launcher，用户选好位置回传 Uri 在此写入（对齐 exportLocationsTo 范式）。
     */
    fun exportCheckInData(uri: android.net.Uri) {
        if (_uiState.value.exportInProgress) return
        _uiState.update { it.copy(exportInProgress = true) }
        viewModelScope.launch {
            val json = buildExportJsonOrNull()
            if (json == null) {
                _uiState.update { it.copy(exportInProgress = false, message = "导出失败：数据组装出错") }
                return@launch
            }
            val written = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CheckInDataExporter.writeToUri(app, uri, json)
            }
            written.fold(
                onSuccess = {
                    _uiState.update { s ->
                        s.copy(exportInProgress = false, message = "签到数据已导出：${queryDisplayName(uri)}")
                    }
                },
                onFailure = { e ->
                    _uiState.update { s ->
                        s.copy(exportInProgress = false, message = "导出失败：${e.message}")
                    }
                }
            )
        }
    }

    /**
     * [v152] E4 分享通道准备（L1 §5.3）：IO 组装 + cacheDir 临时文件 + FileProvider
     * ACTION_SEND Intent。返回 null = 组装或建临时文件失败（message 通道提示）。
     * startActivity 由 UI 侧执行（Intent.createChooser）。
     */
    suspend fun prepareShareIntent(): android.content.Intent? {
        if (_uiState.value.exportInProgress) return null
        _uiState.update { it.copy(exportInProgress = true) }
        val intent = buildExportJsonOrNull()?.let { json ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                CheckInDataExporter.buildShareIntent(app, json)
            }
        }
        _uiState.update { it.copy(exportInProgress = false) }
        if (intent == null) {
            _uiState.update { it.copy(message = "分享失败：数据组装出错") }
        }
        return intent
    }

    /**
     * [v152] E3 手动提交入口组（L1 §4 双兜底数据源）：进程内缓存优先
     * （PollingService.recentDiscoveries），缓存空查历史表近 2h 检出且无 Submitted 终态的
     * rollcall（条目标注「状态未知，可能已关闭」）；两源皆空 UI 提示先连接畅课。
     * 派生逻辑单源在 ManualSubmitEntries.derive（纯函数，单测锚定）。
     */
    fun refreshManualSubmitEntries() {
        viewModelScope.launch {
            val cache = com.example.course_schedule_for_chd_v002.service.checkin.polling
                .PollingService.recentDiscoveries()
            val rows = runCatching {
                checkInHistoryRepository.since(
                    System.currentTimeMillis() -
                        com.example.course_schedule_for_chd_v002.service.checkin.qr
                            .ManualSubmitEntries.FALLBACK_WINDOW_MS
                )
            }.getOrDefault(emptyList())
            val entries = com.example.course_schedule_for_chd_v002.service.checkin.qr
                .ManualSubmitEntries.derive(cache, rows, now = System.currentTimeMillis())
            _uiState.update { it.copy(manualSubmitEntries = entries) }
        }
    }

    /**
     * [v143] C5 全屏渠道降级检测（假设 G 已实证：MagicOS 自动把新渠道从 HIGH 降 DEFAULT）。
     * 渠道存在且 importance < HIGH → 警示条 + 设置引导；channel 不存在（从未发过全屏）不提示。
     */
    fun checkFullscreenChannel() {
        val nm = app.getSystemService(android.content.Context.NOTIFICATION_SERVICE)
            as android.app.NotificationManager
        val channel = nm.getNotificationChannel(
            com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance.FULLSCREEN_CHANNEL_ID
        )
        val degraded = channel != null && channel.importance < android.app.NotificationManager.IMPORTANCE_HIGH
        _uiState.update { it.copy(fullscreenChannelDegraded = degraded) }
    }

    /** [v143] 跳系统渠道设置页（用户手动把「签到强提醒（全屏）」设为紧急） */
    fun openFullscreenChannelSettings() {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
        ).apply {
            putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, app.packageName)
            putExtra(
                android.provider.Settings.EXTRA_CHANNEL_ID,
                com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance.FULLSCREEN_CHANNEL_ID
            )
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
            .onFailure { _uiState.update { s -> s.copy(message = "无法打开系统设置：${it.message}") } }
    }

    /** [v129] 畅课连接与轮询开关状态（B5 轮询通道） */
    private fun observeTronClassConnection() {
        viewModelScope.launch {
            userPreferences.tronClassToken.collect { token ->
                _uiState.update { it.copy(tronClassConnected = !token.isNullOrBlank()) }
            }
        }
        viewModelScope.launch {
            userPreferences.pollingEnabled.collect { enabled ->
                _uiState.update { it.copy(pollingEnabled = enabled) }
            }
        }
        // [v139] C4 自动提交开关（引擎总开关闸的 UI 镜像）
        viewModelScope.launch {
            userPreferences.autoSubmitEnabled.collect { enabled ->
                _uiState.update { it.copy(autoSubmitEnabled = enabled) }
            }
        }
    }

    /**
     * [v139] C4 自动提交开关：开 = 发现雷达签到自动提交（库存 WGS-84 位置转 GCJ-02 上报）；
     * 关 = 发现签到只走旧管线（强通知 + Mock 定位）。开时前置校验畅课已连接。
     */
    fun setAutoSubmitEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val token = userPreferences.tronClassToken.firstOrNull().orEmpty()
                if (token.isBlank()) {
                    _uiState.update { it.copy(message = "请先连接畅课账号，再开启自动签到") }
                    return@launch
                }
                // 预生成 deviceId（首次生成落库，避免首个签到提交时才做 IO）
                userPreferences.getOrCreateCheckInDeviceId()
            }
            userPreferences.saveAutoSubmitEnabled(enabled)
            _uiState.update {
                it.copy(
                    message = if (enabled) "自动签到已开启：GPS 雷达签到将自动提交（蓝牙雷达仍会提醒手动处理）" else "自动签到已关闭"
                )
            }
        }
    }

    /**
     * [v129] 轮询开关（B5）：开 = 前置校验（token + 当前学期课表非空，grill W01 Q6 静默失效变可见）
     * 后启动 dataSync 前台服务；关 = 先落库再停服务。
     * [v138] C2：开 → 一并排 WorkManager 保活任务族；关 → 取消。
     */
    fun setPollingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                val token = userPreferences.tronClassToken.firstOrNull().orEmpty()
                if (token.isBlank()) {
                    _uiState.update { it.copy(message = "请先连接畅课账号，再开启轮询") }
                    return@launch
                }
                val semester = courseRepository.getCurrentSemester()
                val hasCourses = semester != null &&
                    courseRepository.getLocalSchedule(semester).isNotEmpty()
                if (!hasCourses) {
                    _uiState.update { it.copy(message = "当前学期无课表数据，轮询通道未启用") }
                    return@launch
                }
                userPreferences.savePollingEnabled(true)
                runCatching {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingService.start(app)
                }.onFailure {
                    _uiState.update { it.copy(message = "轮询服务启动失败：${it.message}") }
                }
                runCatching {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingKeepAlive.schedule(app)
                }
            } else {
                userPreferences.savePollingEnabled(false)
                com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingService.stop(app)
                runCatching {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingKeepAlive.cancel(app)
                }
            }
        }
    }

    /** [v129] 断开畅课连接（连带停轮询 + 取消保活任务） */
    fun disconnectTronClass() {
        viewModelScope.launch {
            userPreferences.savePollingEnabled(false)
            com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingService.stop(app)
            runCatching {
                com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingKeepAlive.cancel(app)
            }
            userPreferences.clearTronClassConnection()
            _uiState.update { it.copy(message = "已断开畅课连接") }
        }
    }

    /**
     * [v136] C1「测试连接」（L1 §2.5）：真实请求一次 rollcalls 端点，连接活性随时可验——
     * token 是否仍有效、域名是否可达，不再等课时窗口才发现已静默失效。留痕同格式（tick#manual）。
     */
    fun testTronClassConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(connectionTestResult = "正在测试连接…") }
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { tronClassPoller.pollOnce() }.getOrElse {
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult.NetworkError(
                        it.message ?: it.javaClass.simpleName
                    )
                }
            }
            com.example.course_schedule_for_chd_v002.util.AppLogger.i(
                "CheckIn_Polling",
                "tick#manual event=TEST_CONNECTION code=${
                    com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller.resultCode(result)
                }"
            )
            _uiState.update { it.copy(connectionTestResult = result.selfTestText()) }
        }
    }

    private fun observeLocations() {
        viewModelScope.launch {
            locationRepository.observeAll().collect { list ->
                _uiState.update { it.copy(locations = list) }
            }
        }
    }

    private fun observeSettings() {
        viewModelScope.launch {
            userPreferences.checkInAssistSettings.collect { s ->
                _uiState.update { it.copy(settings = s) }
            }
        }
    }

    private fun observeKeywords() {
        viewModelScope.launch {
            userPreferences.checkInKeywordsRaw.collect { raw ->
                _uiState.update { it.copy(keywordsText = raw) }
            }
        }
    }

    /** [v126] 畅课通知原文记录（最近 50 条） */
    private fun observeNotificationLog() {
        viewModelScope.launch {
            userPreferences.tronClassNotificationLog.collect { log ->
                _uiState.update { it.copy(notificationLog = log) }
            }
        }
    }

    /** [v126] 课程 → 教室并集（当前学期；课程下拉数据源，选课预填教室 tag） */
    private fun loadCourseRoomMap() {
        viewModelScope.launch {
            val map = runCatching {
                courseRepository.getCurrentSemester()
                    ?.let { courseRepository.getCourseRoomUnion(it) } ?: emptyMap()
            }.getOrDefault(emptyMap())
            _uiState.update { it.copy(courseRoomMap = map) }
        }
    }

    /** [v126] NLS 健康检查（>24h 无心跳 → 警示条） */
    fun checkNlsHealth() {
        viewModelScope.launch {
            val suspect = runCatching { nlsHealth.isSuspectUnbound() }.getOrDefault(false)
            _uiState.update { it.copy(nlsSuspectUnbound = suspect) }
        }
    }

    /**
     * [v138] C2 轮询自检心跳检查（grill Q6）：开关开 + 当前在课时窗口内 + 心跳缺失/超两拍
     * （30s 一拍，阈值 90s）→ 警示条。窗外无心跳是正常态（不轮询），不警示。
     */
    fun checkPollingHealth() {
        viewModelScope.launch {
            val enabled = _uiState.value.pollingEnabled
            if (!enabled) {
                _uiState.update { it.copy(pollingStalled = false) }
                return@launch
            }
            val stalled = runCatching {
                val now = java.time.LocalDateTime.now()
                val semester = courseRepository.getCurrentSemester()
                val courses = semester?.let {
                    courseRepository.getLocalSchedule(it)
                } ?: emptyList()
                if (courses.isEmpty()) return@runCatching false
                val week = userPreferences.getEffectiveCurrentWeekOnce()
                val campus = com.example.course_schedule_for_chd_v002.domain.model.Campus
                    .fromName(userPreferences.getCampusOnce())
                val inWindow = com.example.course_schedule_for_chd_v002.service.checkin.polling
                    .ClassWindowScheduler.inAnyClassWindow(
                        courses, week,
                        com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
                            .fromValue(now.dayOfWeek.value),
                        now.toLocalTime(),
                        com.example.course_schedule_for_chd_v002.service.checkin.polling
                            .ClassWindowScheduler.classTimesFor(campus)
                    )
                if (!inWindow) return@runCatching false
                val lastBeat = userPreferences.getPollingHeartbeatOnce()
                lastBeat == null || System.currentTimeMillis() - lastBeat > 90_000L
            }.getOrDefault(false)
            _uiState.update { it.copy(pollingStalled = stalled) }
        }
    }

    /** 刷新各项权限的实际状态（从系统查询） */
    fun refreshPermissions() {
        val ctx: Context = app
        _uiState.update {
            it.copy(
                mockAppEnabled = MockLocationController.isMockLocationAppEnabled(ctx),
                locationPermissionGranted = ContextCompat.checkSelfPermission(
                    ctx, Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED,
                notificationPermissionGranted = notificationGranted(ctx),
                notificationListenerEnabled = isNotificationListenerEnabled(ctx),
                batteryWhitelisted = PowerSaveWhitelist.isIgnored(ctx),
                mockLocationActive = MockLocationService.isRunning
            )
        }
    }

    private fun notificationGranted(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 本应用是否被授予「通知使用权」（NotificationListenerService 能否收到通知） */
    private fun isNotificationListenerEnabled(ctx: Context): Boolean {
        return NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    }

    // ================ 位置 CRUD ================

    fun openEditor(editing: CheckInLocation? = null) {
        _uiState.update { it.copy(editorOpen = true, editing = editing) }
    }

    fun closeEditor() {
        _uiState.update { it.copy(editorOpen = false, editing = null) }
    }

    fun saveLocation(location: CheckInLocation) {
        viewModelScope.launch {
            if (location.id == 0L) {
                locationRepository.insert(location)
                _uiState.update { it.copy(message = "已添加：${location.name}") }
            } else {
                locationRepository.update(location)
                _uiState.update { it.copy(message = "已更新：${location.name}") }
            }
            closeEditor()
        }
    }

    fun deleteLocation(id: Long) {
        viewModelScope.launch {
            locationRepository.deleteById(id)
            _uiState.update { it.copy(message = "已删除") }
        }
    }

    fun updateSettings(autoOpenChaoqing: Boolean? = null, mockDurationMinutes: Int? = null) {
        viewModelScope.launch {
            val current = _uiState.value.settings
            val updated = current.copy(
                autoOpenChaoqing = autoOpenChaoqing ?: current.autoOpenChaoqing,
                mockDurationMinutes = mockDurationMinutes ?: current.mockDurationMinutes
            )
            userPreferences.saveCheckInAssistSettings(updated)
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }

    /** [v128] 通用一次性提示（测试入口按钮结果反馈） */
    fun notifyMessage(text: String) = _uiState.update { it.copy(message = text) }

    /** [v128] 已跳去系统自启动设置页（回前台时弹回报确认；无标准 API 可查，仅记忆） */
    fun onAutoStartSettingVisited() = _uiState.update { it.copy(autoStartConfirmPending = true) }

    /** [v128] 回前台确认对话框：用户回报自启动是否已开启 */
    fun answerAutoStartConfirm(enabled: Boolean) {
        viewModelScope.launch {
            userPreferences.saveCheckInAssistSettings(
                _uiState.value.settings.copy(autoStartConfirmed = enabled)
            )
            _uiState.update {
                it.copy(
                    autoStartConfirmPending = false,
                    message = if (enabled) "已记录：自启动已开启" else "未开启自启动（开机后需手动打开本应用一次恢复监听）"
                )
            }
        }
    }

    /** [v128] 确认对话框取消：不落盘，仅清待确认标记 */
    fun dismissAutoStartConfirm() = _uiState.update { it.copy(autoStartConfirmPending = false) }

    /** 保存签到通知识别关键字（逗号分隔原始串） */
    fun updateKeywords(raw: String) {
        viewModelScope.launch {
            userPreferences.saveCheckInKeywords(raw)
        }
    }

    // ================ 触发 Mock 定位 ================

    /** 模拟触发按钮 / 真实通知（第二阶段）入口 */
    fun triggerMock() {
        viewModelScope.launch {
            applyResult(triggerCoordinator.trigger())
        }
    }

    /** [v126] 位置选用下拉：选中变化 */
    fun onSelectedLocationChanged(id: Long?) {
        _uiState.update { it.copy(selectedLocationId = id) }
    }

    /** [v126] 使用下拉选中的位置立即触发（走 startForLocation：记忆 + Mock） */
    fun useSelectedLocation() {
        val id = _uiState.value.selectedLocationId ?: return
        val loc = _uiState.value.locations.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            applyResult(triggerCoordinator.startForLocation(loc))
        }
    }

    /** [v126] 端到端测试通知（走真实「通知 → 匹配 → 触发」管线） */
    fun sendTestNotification() {
        com.example.course_schedule_for_chd_v002.service.checkin.CheckInTestTools
            .sendSelfTestNotification(app)
        _uiState.update { it.copy(message = "已发送测试通知（走真实管线），观察触发结果与通知") }
    }

    /** [v126] NLS 绑定实时验证：发探针通知 → 3 秒后查 Listener 是否收到（探测荣耀「授权但未绑定」） */
    fun verifyNlsBinding() {
        viewModelScope.launch {
            val before = com.example.course_schedule_for_chd_v002.service.checkin.CheckInTestTools.lastSelfTestReceivedAt
            com.example.course_schedule_for_chd_v002.service.checkin.CheckInTestTools
                .sendSelfTestNotification(app, title = "【绑定验证】签到探针")
            kotlinx.coroutines.delay(3000)
            val after = com.example.course_schedule_for_chd_v002.service.checkin.CheckInTestTools.lastSelfTestReceivedAt
            val received = after > before
            _uiState.update {
                it.copy(
                    message = if (received) "监听回调正常（探针已收到）"
                    else "3 秒内未收到探针回调——通知使用权可能被授权但未绑定，尝试重开开关"
                )
            }
            checkNlsHealth()
        }
    }

    /** [v126] 通知记录查看对话框 */
    fun openNotificationLog() = _uiState.update { it.copy(notificationLogOpen = true) }
    fun closeNotificationLog() = _uiState.update { it.copy(notificationLogOpen = false) }

    /**
     * [v127] 导出全部位置数据到用户选定位置（SAF 另存为；换机迁移用途）。
     * 旧实现先写应用私有目录再弹分享面板，用户不选目标就找不到文件；改为 UI 端
     * ACTION_CREATE_DOCUMENT 由用户亲自选保存位置，这里只负责把 JSON 写入返回的 Uri。
     */
    fun exportLocationsTo(uri: android.net.Uri) {
        viewModelScope.launch {
            runCatching {
                val locations = locationRepository.getAll()
                val json = com.example.course_schedule_for_chd_v002.util.CheckInLocationBackup.serialize(locations)
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: throw IllegalStateException("无法打开所选保存位置")
                locations.size
            }.onSuccess { n ->
                _uiState.update {
                    it.copy(message = "已导出 $n 个位置到：${queryDisplayName(uri)}")
                }
            }.onFailure {
                _uiState.update { it.copy(message = "导出失败：${it.message}") }
            }
        }
    }

    /** [v127] 从 SAF Uri 查显示文件名（提示用户导出到哪了；查不到退化为通用名） */
    private fun queryDisplayName(uri: android.net.Uri): String {
        return runCatching {
            app.contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: "所选位置"
    }

    /** [v126] 从 JSON 导入位置（合并插入，不覆盖已有；结果走 message 通道） */
    fun importLocations(uri: android.net.Uri) {
        viewModelScope.launch {
            runCatching {
                val json = app.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() }
                    ?: throw IllegalStateException("无法读取所选文件")
                val (locations, _) = com.example.course_schedule_for_chd_v002.util.CheckInLocationBackup.deserialize(json)
                locations.forEach { locationRepository.insert(it.copy(id = 0)) }
                locations.size
            }.onSuccess { n ->
                _uiState.update { it.copy(message = "已导入 $n 个位置") }
            }.onFailure {
                _uiState.update { it.copy(message = "导入失败：${it.message}") }
            }
        }
    }

    /** [v114] 手动停止虚拟定位会话 */
    fun stopMock() {
        MockLocationController.stop(app)
        _uiState.update { it.copy(mockLocationActive = false, message = "已停止虚拟定位") }
    }

    /** 用户从手动选择列表选了某个位置 */
    fun onManualSelected(location: CheckInLocation) {
        viewModelScope.launch {
            _uiState.update { it.copy(pendingManualSelection = emptyList()) }
            applyResult(triggerCoordinator.startForLocation(location))
        }
    }

    fun dismissManualSelection() {
        _uiState.update { it.copy(pendingManualSelection = emptyList()) }
    }

    /** 把协调器结果映射到 UI 状态 */
    private fun applyResult(result: TriggerResult) {
        when (result) {
            is TriggerResult.MockStarted ->
                _uiState.update {
                    it.copy(
                        mockLocationActive = true,
                        message = "已切换虚拟定位到「${result.locationName}」，${result.durationMin}分钟后自动关闭"
                    )
                }
            is TriggerResult.NoLocation ->
                _uiState.update { it.copy(message = "还没有保存的签到位置，请先添加") }
            is TriggerResult.PermissionMissing ->
                _uiState.update { it.copy(message = result.reason) }
            is TriggerResult.NeedsManualSelection ->
                _uiState.update { it.copy(pendingManualSelection = result.candidates) }
            is TriggerResult.DebouncedBySession ->
                _uiState.update { it.copy(message = "同一签到刚已处理过，本次已跳过") }
            is TriggerResult.AppInBackground ->
                // [v135] Manual 源已豁免前后台判定，UI 路径理论不可达；保守兜底成提示
                _uiState.update { it.copy(message = "应用不在前台，无法自动切换虚拟定位，请稍后重试") }
        }
    }
}
