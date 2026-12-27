package com.example.course_schedule_for_chd_v002.ui.screens.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.course_schedule_for_chd_v002.data.local.exam.ExamStore
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.local.trace.toTraceReason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.SyncResult
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.data.repository.HeadlessFullSyncCoordinator
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import com.example.course_schedule_for_chd_v002.domain.merge.ArrangementFingerprint
import com.example.course_schedule_for_chd_v002.domain.merge.ScheduleViewFilter
import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.ui.screens.login.CredentialPromptController
import com.example.course_schedule_for_chd_v002.util.Constants
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.PerfLog
import com.example.course_schedule_for_chd_v002.util.ReportGenerator
import com.example.course_schedule_for_chd_v002.util.ScheduleDiffCalculator
import com.example.course_schedule_for_chd_v002.util.ScheduleStatsCalculator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * 课程表界面 ViewModel
 * 管理课程表显示、周次选择、刷新等逻辑
 *
 * @param repository 课程仓库接口
 * @param userPreferences 用户偏好设置
 * @param semester 当前学期
 * @param calendarSyncService 日历同步服务
 * @param traceStore 静默同步命中率留痕（[v159]，契约层 §2.2）
 * @param enrollment 静默重登的采集（[v177]，构建层 S3a）：关开关时清除，设置里打开开关时走告知流程
 * @param defaultDispatcher CPU 重计算调度器（[v123] 注入式，单测可换 TestDispatcher）
 * @param ioDispatcher IO 调度器（[v123] 注入式）
 */
class ScheduleViewModel(
    private val repository: ICourseRepository,
    private val userPreferences: UserPreferences,
    private val semester: String,
    private val calendarSyncService: CalendarSyncService,
    private val traceStore: SyncTraceStore,
    private val enrollment: SilentReloginEnrollment,
    private val onUnifiedAuthSaved: () -> Unit = {},
    private val onMorningAlarmChanged: () -> Unit = {},
    private val onClearSessionSideEffects: () -> Unit = {},
    private val headlessSyncCoordinator: HeadlessFullSyncCoordinator? = null,
    private val examStore: ExamStore? = null,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScheduleUiState(semester = semester))
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()

    // ================ [v125] 启动静默同步（L2-build D 批，ADR-0007 先展示后确认） ================
    // 注意：以下成员必须声明在 init 块之前（Kotlin 按声明顺序初始化，Unconfined 协程立即执行
    // loadSilentSyncEnabled 时若字段尚未初始化会 NPE——测试实测踩过）

    private val _silentSyncState = MutableStateFlow<SilentSyncState>(SilentSyncState.Idle)
    val silentSyncState: StateFlow<SilentSyncState> = _silentSyncState.asStateFlow()

    private val _silentSyncEnabled = MutableStateFlow(true)
    val silentSyncEnabled: StateFlow<Boolean> = _silentSyncEnabled.asStateFlow()

    // ================ [v177] 静默重登：设置开关、课表页轻提示（构建层 S3a「轻提示」「开关与清除」） ================

    /** [v177] 静默重登开关。跟着偏好走：保存成功才开；关闭或清除之后就是关 */
    private val _silentReloginEnabled = MutableStateFlow(false)
    val silentReloginEnabled: StateFlow<Boolean> = _silentReloginEnabled.asStateFlow()

    /** [v209] 学校账号摘要（供课表设置页「学校账号」CRUD 卡片展示，不含密码与密文） */
    data class SchoolAccountSummary(
        val username: String = "",
        val enabled: Boolean = false,
        val hasPassword: Boolean = false,
        val suspendedReason: String? = null,
        val tronClassConnected: Boolean = false,
    ) {
        val isConfigured: Boolean get() = enabled && hasPassword
        val hasAnyResidue: Boolean
            get() = username.isNotBlank() || hasPassword || !suspendedReason.isNullOrBlank() || tronClassConnected
    }

    private val _accountSummary = MutableStateFlow(SchoolAccountSummary())
    val accountSummary: StateFlow<SchoolAccountSummary> = _accountSummary.asStateFlow()

    /** [v209] 账号增改删完成后的一次性轻提示 */
    private val _accountMessage = MutableStateFlow<String?>(null)
    val accountMessage: StateFlow<String?> = _accountMessage.asStateFlow()

    fun consumeAccountMessage() {
        _accountMessage.value = null
    }

    /** [v177] 当前的挂起原因，没挂起是空。只在 [observeSilentRelogin] 里写 */
    private var suspendedReason: String? = null

    /**
     * [v177] 用户点关闭时挂着的原因。原因没变就不再显示，换了原因会再出现。
     * 只记在内存里：下次启动应用重新出现（撤下时机由人在开工面板选定）
     */
    private var reloginBannerDismissedFor: String? = null

    /** [v210] 是否已在本进程内检查过首次进入应用申请账密 */
    private var startupAccountPromptChecked = false

    /** [v210] 是否正在走启动申请账密的告知文案 */
    private val _isStartupCredentialPrompt = MutableStateFlow(false)
    val isStartupCredentialPrompt: StateFlow<Boolean> = _isStartupCredentialPrompt.asStateFlow()

    /** [v210] 同步成功后的可选跳转学期回调（仅本次同步） */
    private var pendingNavigateToSemester: ((String) -> Unit)? = null

    /** [v177] 设置里打开开关或启动申请时走的告知与输入框；[v210] 保存成功后优先走纯接口全链路同步 */
    val credentialPrompt = CredentialPromptController(
        enrollment = enrollment,
        scope = viewModelScope,
        prefill = { userPreferences.getSilentReloginUsernameOnce() },
        onSaved = {
            _isStartupCredentialPrompt.value = false
            val coordinator = headlessSyncCoordinator
            if (coordinator != null) {
                _accountMessage.value = "学校账号已保存，正在自动同步课表并连接畅课"
                syncHeadlessNow(onNavigateToSemester = pendingNavigateToSemester)
            } else {
                _accountMessage.value = "学校账号已保存，正在自动连接畅课并检查课表"
                onUnifiedAuthSaved()
                checkForUpdatesSilently(force = true)
            }
        },
        onLeft = {
            _isStartupCredentialPrompt.value = false
        },
    )

    companion object {
        /** [v125] 静默同步节流窗（L1 契约第 8 条） */
        private const val SILENT_SYNC_THROTTLE_MS = 15L * 60 * 1000

        /** [v158] 远程学期抓取遇到登录已过期时给用户的操作提示（文案只用来显示） */
        private const val SESSION_EXPIRED_HINT = "登录已过期，请点右上角「同步」重新登录"
    }

    // 日历同步设置状态
    private val _reminderSettings = MutableStateFlow<ReminderSettings>(ReminderSettings())

    /**
     * 获取日历同步设置
     */
    val reminderSettings: StateFlow<ReminderSettings> = _reminderSettings.asStateFlow()

    // [v119] 设备日历列表（「同步目标日历」选择器数据源）
    private val _deviceCalendars = MutableStateFlow<List<CalendarSyncService.DeviceCalendarInfo>>(emptyList())

    /**
     * [v119] 设备日历列表
     */
    val deviceCalendars: StateFlow<List<CalendarSyncService.DeviceCalendarInfo>> = _deviceCalendars.asStateFlow()

    // [v204] 早课起床闹钟下次响铃预览
    private val _nextMorningAlarm = MutableStateFlow<com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmPlan?>(null)
    val nextMorningAlarm: StateFlow<com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmPlan?> =
        _nextMorningAlarm.asStateFlow()

    // [v205] 手机自带时钟待添加列表、指纹与上次添加时间
    private val _systemClockAlarmItems =
        MutableStateFlow<List<com.example.course_schedule_for_chd_v002.service.alarm.SystemClockAlarmItem>>(emptyList())
    val systemClockAlarmItems: StateFlow<List<com.example.course_schedule_for_chd_v002.service.alarm.SystemClockAlarmItem>> =
        _systemClockAlarmItems.asStateFlow()

    private val _systemClockAlarmSignature = MutableStateFlow("")
    val systemClockAlarmSignature: StateFlow<String> = _systemClockAlarmSignature.asStateFlow()

    private val _systemClockAlarmSynced = MutableStateFlow(false)
    val systemClockAlarmSynced: StateFlow<Boolean> = _systemClockAlarmSynced.asStateFlow()

    private val _systemClockAlarmAddedAt = MutableStateFlow(0L)
    val systemClockAlarmAddedAt: StateFlow<Long> = _systemClockAlarmAddedAt.asStateFlow()

    /** 本次进程内用户已关闭提醒的指纹；课表变化或重启应用后会重新提示 */
    private var clockAlarmBannerDismissedFor: String? = null

    /** [v189] 用户点关闭时，哪个学期没取到班级课表。这次取到了就作废，之后同一学期再没取到是新的一次 */
    private var classTableBannerDismissedFor: String? = null

    // [v37] 添加初始化保护，防止启动崩溃
    init {
        try {
            AppLogger.d("ScheduleViewModel", "[v37] 初始化,学期: $semester")
            loadCampus()
            loadSchedule()
            loadReminderSettings()
            loadSilentSyncEnabled()
            observeSilentRelogin()
            observeClassTableAvailability()
            observeExams()
            refreshMorningAlarmPreview()
        } catch (e: Exception) {
            AppLogger.e("ScheduleViewModel", "[v37] 初始化失败: ${e.message}", e)
            _uiState.update { it.copy(isLoading = false, errorMessage = "初始化失败: ${e.message}") }
        }
    }

    // ================ [v125] 静默同步方法区（成员声明已前置到 init 之前） ================

    private fun loadSilentSyncEnabled() {
        viewModelScope.launch {
            _silentSyncEnabled.value = userPreferences.getSilentSyncEnabledOnce()
        }
    }

    /** [v125] 设置抽屉「静默同步」开关（独立开关，由用户控制） */
    fun setSilentSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userPreferences.saveSilentSyncEnabled(enabled)
            _silentSyncEnabled.value = enabled
        }
    }

    // ================ [v177] 静默重登方法区：设置开关与课表页轻提示（构建层 S3a） ================

    /** 开关与挂起标记都跟着偏好走。协调器、采集、登录页哪一边改了，这边自动跟上 */
    private fun observeSilentRelogin() {
        viewModelScope.launch {
            userPreferences.silentReloginEnabled.collect { enabled ->
                _silentReloginEnabled.value = enabled
                _accountSummary.update { it.copy(enabled = enabled) }
            }
        }
        viewModelScope.launch {
            userPreferences.silentReloginUsername.collect { username ->
                _accountSummary.update { it.copy(username = username) }
            }
        }
        viewModelScope.launch {
            userPreferences.hasPasswordCipher.collect { hasPassword ->
                _accountSummary.update { it.copy(hasPassword = hasPassword) }
            }
        }
        viewModelScope.launch {
            userPreferences.hasTronClassCredential.collect { connected ->
                _accountSummary.update { it.copy(tronClassConnected = connected) }
            }
        }
        viewModelScope.launch {
            userPreferences.silentReloginSuspended.collect { reason ->
                suspendedReason = reason
                _accountSummary.update { it.copy(suspendedReason = reason) }
                // 标记清掉了，关过的记录一并作废：之后同样原因再挂起，是新的一次
                if (reason.isNullOrBlank()) reloginBannerDismissedFor = null
                applyReloginBanner()
            }
        }
    }

    /** [v209] 新增学校账号：先展示告知再输入验证 */
    fun addSchoolAccount() {
        _isStartupCredentialPrompt.value = false
        credentialPrompt.showNotice()
    }

    /** [v210] 监听私有 JSON 考试列表，供顶部倒计时卡与网格时间刻度映射实时更新 */
    private fun observeExams() {
        val store = examStore ?: return
        viewModelScope.launch {
            val initial = store.getAll()
            _uiState.update { state ->
                val expandedMax = com.example.course_schedule_for_chd_v002.ui.components.ExamGridMapper
                    .maxWeekIncludingExams(state.maxWeeks, initial, state.semesterStartDate, Constants.Schedule.MAX_WEEKS)
                state.copy(exams = initial, maxWeeks = expandedMax)
            }
            store.examsFlow.collect { list ->
                _uiState.update { state ->
                    val expandedMax = com.example.course_schedule_for_chd_v002.ui.components.ExamGridMapper
                        .maxWeekIncludingExams(state.maxWeeks, list, state.semesterStartDate, Constants.Schedule.MAX_WEEKS)
                    state.copy(exams = list, maxWeeks = expandedMax)
                }
            }
        }
    }

    /**
     * [v210] 首次进入应用主界面时主动申请本地存储学校账密：
     * 仅在未开启、无密文、且用户未明确拒绝过时弹一次。
     */
    fun checkStartupAccountPrompt(onNavigateToSemester: ((String) -> Unit)? = null) {
        if (startupAccountPromptChecked) return
        startupAccountPromptChecked = true
        pendingNavigateToSemester = onNavigateToSemester
        viewModelScope.launch {
            val enabled = userPreferences.getSilentReloginEnabledOnce()
            val hasCipher = !userPreferences.getPasswordCipher().isNullOrBlank()
            val asked = userPreferences.getSilentReloginAskedOnce()
            if (!enabled && !hasCipher && !asked) {
                _isStartupCredentialPrompt.value = true
                credentialPrompt.showNotice()
            }
        }
    }

    /** [v210] 暂不保存并切去网页登录时收起告知/输入框（不标记「已问」） */
    fun dismissCredentialPromptForWebView() {
        _isStartupCredentialPrompt.value = false
        credentialPrompt.dismissTemporarily()
    }

    /** [v210] 纯接口全链路同步（不打开浏览器）：课表 + 班级课表 + 时间线 + 闹钟 + 畅课 */
    fun syncHeadlessNow(onNavigateToSemester: ((String) -> Unit)? = null) {
        val coordinator = headlessSyncCoordinator ?: return
        if (_uiState.value.isHeadlessSyncing) return
        viewModelScope.launch {
            _uiState.update { it.copy(isHeadlessSyncing = true, headlessSyncFallbackMessage = null) }
            when (val outcome = coordinator.syncNow()) {
                is HeadlessFullSyncCoordinator.Outcome.Success -> {
                    val tronTip = if (outcome.tronClassConnected) "畅课已连接" else "畅课待稍后连接"
                    val examTip = if (outcome.examCount > 0) "，${outcome.examCount} 场考试" else ""
                    val classTip = if (outcome.classTableFetched) "" else "（班级课表暂未取到）"
                    _accountMessage.value = "已同步 ${outcome.courseCount} 门课程$examTip，$tronTip$classTip"
                    _uiState.update { it.copy(isHeadlessSyncing = false) }
                    refreshMorningAlarmPreview()
                    if (outcome.displaySemester.isNotBlank() && outcome.displaySemester != semester && onNavigateToSemester != null) {
                        onNavigateToSemester(outcome.displaySemester)
                    } else {
                        reload()
                    }
                }
                is HeadlessFullSyncCoordinator.Outcome.NeedWebViewFallback -> {
                    _uiState.update {
                        it.copy(
                            isHeadlessSyncing = false,
                            headlessSyncFallbackMessage = outcome.userMessage
                        )
                    }
                }
                is HeadlessFullSyncCoordinator.Outcome.Failed -> {
                    _uiState.update { it.copy(isHeadlessSyncing = false) }
                    _accountMessage.value = outcome.userMessage
                }
            }
        }
    }

    fun consumeHeadlessFallbackMessage() {
        _uiState.update { it.copy(headlessSyncFallbackMessage = null) }
    }

    /** [v209] 修改账密或换账号：直达输入框并预填学号；取消或验证失败不破坏原已保存的账密 */
    fun editSchoolAccount() {
        credentialPrompt.showInput()
    }

    /** [v209] 彻底删除学校账号与登录态（停轮询、清 Cookie、清密码与学号、清畅课连接，保留已下载课表） */
    fun deleteSchoolAccount() {
        viewModelScope.launch {
            onClearSessionSideEffects()
            enrollment.clearAccountCompletely()
            _accountMessage.value = "已清除学校账号与登录状态（课表已保留）"
        }
    }

    /** 挂起标记在、且用户没关过当前这个原因，才显示轻提示。网络不通没有挂起标记，所以不提示 */
    private fun applyReloginBanner() {
        val reason = suspendedReason
        _uiState.update {
            it.copy(reloginBannerVisible = !reason.isNullOrBlank() && reason != reloginBannerDismissedFor)
        }
    }

    /** 用户点关闭：当前这个原因不再显示。换了原因会再出现，下次启动应用也会 */
    fun dismissReloginBanner() {
        reloginBannerDismissedFor = suspendedReason
        applyReloginBanner()
    }

    // ================ [v189] 班级课表没取到时的轻提示（构建层 S2「班级课表取不到」） ================

    /** 仓库层「哪些学期这次没取到班级课表」变了就跟着改。只看当前这个学期 */
    private fun observeClassTableAvailability() {
        viewModelScope.launch {
            repository.classTableUnavailable.collect { unavailable ->
                val isUnavailable = semester in unavailable
                // 这次取到了，关过的记录一并作废：之后同一学期再没取到，是新的一次
                if (!isUnavailable) classTableBannerDismissedFor = null
                applyClassTableBanner(isUnavailable)
            }
        }
    }

    private fun applyClassTableBanner(isUnavailable: Boolean) {
        _uiState.update {
            it.copy(classTableUnavailable = isUnavailable && semester != classTableBannerDismissedFor)
        }
    }

    /** 用户点关闭：这一轮不再显示。下次同步取到了会重置；一直没取到，关一次就管到取到为止 */
    fun dismissClassTableBanner() {
        classTableBannerDismissedFor = semester
        applyClassTableBanner(semester in repository.classTableUnavailable.value)
    }

    /**
     * 设置抽屉「登录过期后自动重新登录」开关
     *
     * - 关：立即清密码密文，挂起标记一并清除（清除路径一）。
     * - 开：开关开着必须是刚保存的。所以不直接置开，而是先清掉可能残留的旧密文，再弹告知与输入框；
     *   保存成功开关自己变成开，取消就保持关（契约层 §2.1「采集与同意」第 7 条）
     */
    fun setSilentReloginEnabled(enabled: Boolean) {
        if (!enabled) {
            viewModelScope.launch { enrollment.disable() }
            return
        }
        viewModelScope.launch {
            enrollment.forgetPassword()
            credentialPrompt.showNotice()
        }
    }

    /**
     * [v125] 静默检查：ON_RESUME 触发（节流 15 分钟），拉取当前学期课表 diff；
     * 有差异 → HasUpdate（弹确认框，不自动入库）；无差异/失败 → 完全静默（ADR-0007）。
     * [v202] force=true 用于保存统一认证账密后立即检查一次（跳过 15 分钟节流）。
     */
    fun checkForUpdatesSilently(force: Boolean = false) {
        viewModelScope.launch {
            if (!force && !_silentSyncEnabled.value) return@launch
            if (_silentSyncState.value is SilentSyncState.Checking) return@launch
            // 已有差异待确认时不重复检查（差异框还在时不打挠）
            if (_silentSyncState.value is SilentSyncState.HasUpdate) return@launch
            // [R5] currentSemester 未设置 → 静默跳过；只检查当前学期视图
            val currentSemester = repository.getCurrentSemester() ?: return@launch
            if (semester != currentSemester) return@launch
            // 节流：距上次尝试 < 15 分钟直接返回；每次尝试（含失败）都更新时间戳，防失败后反复重试
            val now = System.currentTimeMillis()
            if (!force && now - userPreferences.getLastSilentSyncAtOnce() < SILENT_SYNC_THROTTLE_MS) return@launch
            userPreferences.saveLastSilentSyncAt(now)

            _silentSyncState.value = SilentSyncState.Checking
            AppLogger.d("ScheduleViewModel", "[v125] 静默同步检查开始: $semester")
            // [v159] 留痕只记结果分类、原因档和耗时（契约层 §2.2）。写盘放到 IO 线程
            val startedAt = System.nanoTime()
            suspend fun trace(outcome: SyncResult, reason: Reason) {
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                withContext(ioDispatcher) {
                    traceStore.record(SyncTraceStore.Entry.Sync(outcome, reason, elapsedMs))
                }
            }
            repository.fetchRemoteCoursesOnly(currentSemester)
                .onSuccess { remote ->
                    val localCourses = repository.getLocalSchedule(currentSemester)
                    // [v193] 差异比较两边都用合并视图口径：本地已过滤「不上」，远端同样过滤掉（契约层 §2.5 第 4 条）
                    val skipped = userPreferences.getSkippedArrangements(currentSemester)
                    val remoteCourses = ScheduleViewFilter.filter(remote.courses, ScheduleView.MERGED, skipped)
                    val diff = ScheduleDiffCalculator.computeDiff(localCourses, remoteCourses)
                    // [v173] 中途重登过的这一次记「过期后重登成功」，不再看有没有差异（取舍由人在开工面板选定）
                    val outcome = when {
                        remote.relogined -> SyncResult.RELOGIN_OK
                        diff.isEmpty -> SyncResult.NO_UPDATE
                        else -> SyncResult.UPDATE_FOUND
                    }
                    if (diff.isEmpty) {
                        _silentSyncState.value = SilentSyncState.NoUpdate
                        AppLogger.d("ScheduleViewModel", "[v125] 静默同步: 无更新")
                    } else {
                        _silentSyncState.value = SilentSyncState.HasUpdate(diff)
                        AppLogger.i("ScheduleViewModel", "[v125] 静默同步: 检测到差异 新增${diff.added.size}/删除${diff.removed.size}/变更${diff.changed.size}")
                    }
                    if (remote.relogined) {
                        AppLogger.i("ScheduleViewModel", "[v173] 静默同步: 登录已过期，自动重登后取到了课表")
                    }
                    // [v189] 班级课表没取到：有没有差异照常记，原因档单独记一笔。
                    // 〔偏离构建层字面〕构建层写的是「结果分类里加一个」。差异与取不到会同时发生，
                    // 放进结果分类会丢掉前者，所以记在原因档
                    trace(outcome, if (remote.classTableFetched) Reason.NONE else Reason.CLASS_TABLE_UNAVAILABLE)
                }
                .onFailure { e ->
                    // cookie 过期/网络异常 → 完全静默（D5 验收：不干扰使用）
                    _silentSyncState.value = SilentSyncState.Failed
                    AppLogger.d("ScheduleViewModel", "[v125] 静默同步失败(静默): ${e.message}")
                    val (outcome, reason) = classifySilentSyncFailure(e)
                    trace(outcome, reason)
                }
        }
    }

    /**
     * [v159] 静默同步失败的留痕分类。按异常类型分，不看报错文字。
     *
     * [v173] 登录已过期：仓库层已调过静默重登，没成功的原因随异常带回（构建层 S3a）。
     * 一律记「重登失败」加原因档。重登成功但重发又过期也落在这一类，原因档是 unknown；
     * 重登成功但重发遇到网络异常，落在下面网络不通那一类
     */
    private fun classifySilentSyncFailure(e: Throwable): Pair<SyncResult, Reason> = when (e) {
        is SessionExpiredException -> SyncResult.RELOGIN_FAILED to e.failure.toTraceReason()
        is IOException -> SyncResult.OFFLINE to Reason.NETWORK
        else -> SyncResult.OTHER_ERROR to Reason.UNKNOWN
    }

    /**
     * [v125] 用户确认更新：解析 remoteId → 走现有入库链路 fetchSpecifiedSemester
     * （全量替换学期 + 冲突缓存重算，ADR-0007）→ 刷新课表。
     */
    fun confirmSilentUpdate() {
        if (_silentSyncState.value !is SilentSyncState.HasUpdate) return
        viewModelScope.launch {
            _silentSyncState.value = SilentSyncState.Checking
            val remoteId = repository.resolveRemoteSemesterId(semester).getOrNull()
            if (remoteId == null) {
                _silentSyncState.value = SilentSyncState.Failed
                return@launch
            }
            repository.fetchSpecifiedSemester(remoteId, semester)
                .onSuccess {
                    AppLogger.i("ScheduleViewModel", "[v125] 静默同步确认入库: $it 门")
                    _silentSyncState.value = SilentSyncState.Idle
                    loadSchedule()
                }
                .onFailure { e ->
                    AppLogger.e("ScheduleViewModel", "[v125] 确认入库失败", e)
                    _silentSyncState.value = SilentSyncState.Failed
                }
        }
    }

    /** [v125] 取消/关闭差异确认框：本地数据不动（D4 验收）；也用于手动同步导航前的互斥重置（grill-W01 Q4） */
    fun cancelSilentUpdate() {
        _silentSyncState.value = SilentSyncState.Idle
    }

    /**
     * 重新加载课程数据
     */
    fun reload() {
        AppLogger.d("ScheduleViewModel", "[v24] reload() 被调用")
        loadSchedule()
    }

    /**
     * 加载保存的校区设置
     */
    private fun loadCampus() {
        viewModelScope.launch {
            val campusName = userPreferences.getCampusOnce()
            val campus = Campus.fromName(campusName)
            AppLogger.d("ScheduleViewModel", "加载校区: $campusName")
            _uiState.update { it.copy(campus = campus) }
        }
    }

    /**
     * 切换校区
     */
    fun onCampusChanged(campus: Campus) {
        viewModelScope.launch {
            AppLogger.d("ScheduleViewModel", "切换校区: ${campus.name}")
            val oldSettings = _reminderSettings.value
            userPreferences.saveCampus(campus.name)
            _uiState.update { it.copy(campus = campus) }

            // 如果日历同步已启用，自动重新同步
            if (oldSettings.calendarSyncEnabled) {
                AppLogger.i("ScheduleViewModel", "校区变更，自动重新同步日历")
                syncToCalendar()
            }
            // [v204] 校区变更会影响早课时间（本部 8:00 / 渭水 8:30），重排闹钟
            onMorningAlarmChanged()
            refreshMorningAlarmPreview()
        }
    }

    /**
     * 加载本地课表
     */
    private fun loadSchedule() {
        viewModelScope.launch {
            // [v123] PerfLog 打点：load_schedule 场景（L2-build B 批）
            val perfStart = PerfLog.begin(PerfLog.SCENE_LOAD)
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

            AppLogger.i("CHD_CurrentWeek", "========== [ScheduleViewModel] loadSchedule 开始 ==========")

            // [v191] 合并视图口径固定用来算统计与冲突缓存；当前若处于单表视图，显示列表另按视图取
            val mergedCourses = repository.getLocalSchedule(semester)
            val currentView = _uiState.value.scheduleView
            val courses = if (currentView == ScheduleView.MERGED) {
                mergedCourses
            } else {
                repository.getCoursesByView(semester, currentView)
            }
            AppLogger.i("CHD_CurrentWeek", "[Step1] 合并课程数: ${mergedCourses.size}, 当前视图($currentView)课程数: ${courses.size}")

            // [切换学期] 加载本地所有学期（供学期选择器）
            val allSemesters = repository.getAllSemesters()

            val mergedMaxWeek = findMaxWeekWithCourse(mergedCourses)
            val baseMaxWeek = findMaxWeekWithCourse(courses)
            AppLogger.i("CHD_CurrentWeek", "[Step2] 课程最大周数: $baseMaxWeek")

            val currentSemester = repository.getCurrentSemester()
            val isCurrentSemester = semester == currentSemester
            // [v113] semesterStartDate 是全局单值（当前学期的）；非当前学期忽略，避免表头日期错
            val semesterStartDate = if (isCurrentSemester) userPreferences.getSemesterStartDateOnce() else null
            val lastParsedWeek = if (isCurrentSemester) userPreferences.getLastParsedWeekOnce() else null
            val currentExams = _uiState.value.exams
            val maxWeek = com.example.course_schedule_for_chd_v002.ui.components.ExamGridMapper
                .maxWeekIncludingExams(baseMaxWeek, currentExams, semesterStartDate, Constants.Schedule.MAX_WEEKS)
            AppLogger.i("CHD_CurrentWeek", "[Step3] 学期开始日期: $semesterStartDate, 上次解析周次: $lastParsedWeek, 当前学期=$isCurrentSemester (本=$semester 存=$currentSemester)")

            val actualCurrentWeek = when {
                semesterStartDate != null -> TimeUtils.calculateCurrentWeek(semesterStartDate)
                lastParsedWeek != null && lastParsedWeek in 1..maxWeek -> lastParsedWeek
                else -> null
            }
            AppLogger.i("CHD_CurrentWeek", "[Step4] 实际当前教学周: $actualCurrentWeek")

            val todayDayOfWeek = TimeUtils.getTodayDayOfWeek()
            AppLogger.i("CHD_CurrentWeek", "[Step5] 今天是: $todayDayOfWeek")

            val waterCourses = userPreferences.getWaterCoursesForSemester(semester)
            val skippedFingerprints = userPreferences.getSkippedArrangements(semester)
            AppLogger.d("ScheduleViewModel", "水课数量: ${waterCourses.size}, 不上数量: ${skippedFingerprints.size}")

            val savedCurrentWeek = userPreferences.getCurrentWeekOnce()
            val initialWeek = when {
                actualCurrentWeek != null && actualCurrentWeek in 1..maxWeek -> {
                    AppLogger.i("CHD_CurrentWeek", "[Step6] 使用实际当前周: $actualCurrentWeek")
                    actualCurrentWeek
                }
                savedCurrentWeek in 1..maxWeek -> {
                    AppLogger.i("CHD_CurrentWeek", "[Step6] 使用保存的周次: $savedCurrentWeek")
                    savedCurrentWeek
                }
                else -> {
                    val firstWeek = findFirstWeekWithCourse(courses)
                    AppLogger.i("CHD_CurrentWeek", "[Step6] 回退到第一个有课周次: $firstWeek")
                    firstWeek
                }
            }

            // 冲突缓存（[v191] 固定基于合并视图课程计算，不随所选视图变）
            if (mergedCourses.isNotEmpty()) {
                val cache = repository.getConflictCache(semester)
                val cachedMaxWeek = cache.keys.maxOrNull() ?: 0
                val isComplete = cache.isNotEmpty() && cachedMaxWeek >= mergedMaxWeek

                if (!isComplete) {
                    AppLogger.i("CHD_Conflict", "缓存不完整: 缓存覆盖周1-$cachedMaxWeek, 需要1-$mergedMaxWeek, 重新预计算...")
                    // [v123] 冲突预计算（CPU 循环 + JSON 序列化）移出主线程
                    withContext(defaultDispatcher) {
                        repository.precomputeAndCacheConflicts(mergedCourses, semester)
                    }
                } else {
                    AppLogger.i("CHD_Conflict", "缓存完整: 覆盖周1-$cachedMaxWeek")
                }
            }

            val conflicts = repository.getConflictsForWeek(semester, initialWeek)
            val conflictIds: Set<Long> = conflicts ?: emptySet()
            AppLogger.i("CHD_Conflict", "[Step7] 周$initialWeek 最终冲突数: ${conflictIds.size}")

            AppLogger.i("CHD_CurrentWeek", "[Step8] 最终显示周次: $initialWeek")

            val weekStartDate = if (semesterStartDate != null) {
                TimeUtils.calculateWeekStartDate(semesterStartDate, initialWeek)
            } else {
                null
            }

            AppLogger.i("CHD_CurrentWeek", "========== [ScheduleViewModel] loadSchedule 结束 ==========")

            // [v123] 全周索引 O(周数×课程数) 是本场景最重的计算，移出主线程
            val (initialDisplayCourses, initialCoursesByWeek) = withContext(defaultDispatcher) {
                val display = courses.filter { it.isWeekInRange(initialWeek) }
                val byWeek = (1..maxWeek).associateWith { week ->
                    courses.filter { course -> course.isWeekInRange(week) }
                }
                display to byWeek
            }

            // [v124] 本学期课表统计（纯函数派生，供设置抽屉统计区；[v191] 口径固定为合并视图）
            val stats = ScheduleStatsCalculator.calculate(mergedCourses, waterCourses)

            _uiState.update {
                it.copy(
                    courses = courses,
                    conflictingCourseIds = conflictIds,
                    currentWeek = initialWeek,
                    maxWeeks = maxWeek,
                    actualCurrentWeek = actualCurrentWeek,
                    todayDayOfWeek = todayDayOfWeek,
                    weekStartDate = weekStartDate,
                    semesterStartDate = semesterStartDate.orEmpty(),
                    waterCourseNames = waterCourses,
                    skippedFingerprints = skippedFingerprints,
                    allSemesters = allSemesters,
                    displayCourses = initialDisplayCourses,
                    coursesByWeek = initialCoursesByWeek,
                    scheduleStats = stats,
                    isLoading = false
                )
            }

            // [跨学期] 加载完成后检测学期是否过期（横幅）
            checkSemesterOutdated()

            PerfLog.end(PerfLog.SCENE_LOAD, perfStart)
        }
    }

    /**
     * 根据周次更新冲突课程ID
     */
    private fun updateConflictsForWeek(week: Int) {
        viewModelScope.launch {
            val conflicts = repository.getConflictsForWeek(semester, week)
            val conflictIds: Set<Long> = conflicts ?: emptySet()
            AppLogger.d("ScheduleViewModel", "updateConflictsForWeek: 周$week, ${conflictIds.size} 个冲突")
            _uiState.update { it.copy(conflictingCourseIds = conflictIds) }
        }
    }

    private fun findFirstWeekWithCourse(courses: List<Course>): Int {
        if (courses.isEmpty()) {
            return 1
        }
        var minStartWeek = Int.MAX_VALUE
        for (course in courses) {
            if (course.startWeek < minStartWeek) {
                minStartWeek = course.startWeek
            }
        }
        return maxOf(1, if (minStartWeek == Int.MAX_VALUE) 1 else minStartWeek)
    }

    private fun findMaxWeekWithCourse(courses: List<Course>): Int {
        if (courses.isEmpty()) {
            return Constants.Schedule.MAX_WEEKS
        }
        var maxEndWeek = 0
        for (course in courses) {
            if (course.endWeek > maxEndWeek) {
                maxEndWeek = course.endWeek
            }
        }
        return if (maxEndWeek == 0) Constants.Schedule.MAX_WEEKS else maxEndWeek
    }

    /**
     * [v191] 切换课表视图（合并 / 只看学生课表 / 只看班级课表）。
     * 只改显示用的课程与周索引；冲突缓存与课表统计固定为合并视图口径，不随所选视图改写
     */
    fun onScheduleViewSelected(view: ScheduleView) {
        if (view == _uiState.value.scheduleView) return
        viewModelScope.launch {
            val viewCourses = repository.getCoursesByView(semester, view)
            val maxWeek = findMaxWeekWithCourse(viewCourses)
            val previousWeek = _uiState.value.currentWeek
            val targetWeek = previousWeek.coerceIn(1, maxWeek)
            val weekStartDate = if (targetWeek == previousWeek) {
                _uiState.value.weekStartDate
            } else {
                val isCurrentSemester = semester == repository.getCurrentSemester()
                val semesterStartDate = if (isCurrentSemester) userPreferences.getSemesterStartDateOnce() else null
                if (semesterStartDate != null) {
                    TimeUtils.calculateWeekStartDate(semesterStartDate, targetWeek)
                } else {
                    null
                }
            }
            val (displayCourses, coursesByWeek) = withContext(defaultDispatcher) {
                val display = viewCourses.filter { it.isWeekInRange(targetWeek) }
                val byWeek = (1..maxWeek).associateWith { week ->
                    viewCourses.filter { course -> course.isWeekInRange(week) }
                }
                display to byWeek
            }
            val conflicts = repository.getConflictsForWeek(semester, targetWeek) ?: emptySet()
            _uiState.update {
                it.copy(
                    scheduleView = view,
                    courses = viewCourses,
                    maxWeeks = maxWeek,
                    currentWeek = targetWeek,
                    weekStartDate = weekStartDate,
                    displayCourses = displayCourses,
                    coursesByWeek = coursesByWeek,
                    conflictingCourseIds = conflicts
                )
            }
        }
    }

    fun onWeekSelected(week: Int) {
        val newWeek = week.coerceIn(1, _uiState.value.maxWeeks)

        viewModelScope.launch {
            // [v123] PerfLog 打点：week_switch 场景
            val perfStart = PerfLog.begin(PerfLog.SCENE_WEEK)
            // [v113] 非当前学期不对齐日期：semesterStartDate 是当前学期的，非当前学期忽略
            val isCurrentSemester = semester == repository.getCurrentSemester()
            val semesterStartDate = if (isCurrentSemester) userPreferences.getSemesterStartDateOnce() else null
            val weekStartDate = if (semesterStartDate != null) {
                TimeUtils.calculateWeekStartDate(semesterStartDate, newWeek)
            } else {
                null
            }

            val allCourses = _uiState.value.courses
            val cachedDisplayCourses = _uiState.value.coursesByWeek[newWeek]
                ?: withContext(defaultDispatcher) {
                    // 缓存未命中才过滤（与迁移前回退路径一致），过滤同样移出主线程
                    allCourses.filter { it.isWeekInRange(newWeek) }
                }

            _uiState.update {
                it.copy(
                    currentWeek = newWeek,
                    weekStartDate = weekStartDate,
                    displayCourses = cachedDisplayCourses
                )
            }
            PerfLog.end(PerfLog.SCENE_WEEK, perfStart)
        }

        updateConflictsForWeek(newWeek)
    }

    fun goToCurrentWeek() {
        val targetWeek = _uiState.value.actualCurrentWeek ?: return
        if (targetWeek in 1.._uiState.value.maxWeeks) {
            AppLogger.i("ScheduleViewModel", "跳转到当前教学周: $targetWeek")
            onWeekSelected(targetWeek)
        }
    }

    /**
     * 刷新当前时间和教学周信息
     */
    fun refreshCurrentTimeInfo() {
        viewModelScope.launch {
            // [v113] 非当前学期不对齐日期：semesterStartDate 是当前学期的，非当前学期忽略
            val isCurrentSemester = semester == repository.getCurrentSemester()
            val semesterStartDate = if (isCurrentSemester) userPreferences.getSemesterStartDateOnce() else null
            val maxWeek = _uiState.value.maxWeeks
            val currentDisplayWeek = _uiState.value.currentWeek

            val actualCurrentWeek = when {
                semesterStartDate != null -> TimeUtils.calculateCurrentWeek(semesterStartDate)
                else -> null
            }

            val todayDayOfWeek = TimeUtils.getTodayDayOfWeek()

            val weekStartDate = if (semesterStartDate != null) {
                TimeUtils.calculateWeekStartDate(semesterStartDate, currentDisplayWeek)
            } else {
                null
            }

            _uiState.update { currentState ->
                val shouldUpdateDisplayWeek = actualCurrentWeek != null &&
                    actualCurrentWeek in 1..maxWeek &&
                    currentState.currentWeek != actualCurrentWeek &&
                    currentState.currentWeek == currentState.actualCurrentWeek

                currentState.copy(
                    actualCurrentWeek = actualCurrentWeek,
                    todayDayOfWeek = todayDayOfWeek,
                    weekStartDate = weekStartDate,
                    semesterStartDate = semesterStartDate.orEmpty(),
                    currentWeek = if (shouldUpdateDisplayWeek) actualCurrentWeek else currentState.currentWeek
                )
            }

            // [跨学期] ON_RESUME 时重新检测学期过期（跨天/跨学期窗口切换的兜底）
            checkSemesterOutdated()
        }
    }

    fun onCourseSelected(course: Course?) {
        _uiState.update { it.copy(selectedCourse = course) }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun toggleWaterCourse(courseName: String) {
        viewModelScope.launch {
            val isWaterCourse = courseName in _uiState.value.waterCourseNames

            if (isWaterCourse) {
                userPreferences.removeWaterCourse(courseName, semester)
                _uiState.update {
                    it.copy(waterCourseNames = it.waterCourseNames - courseName)
                }
            } else {
                userPreferences.addWaterCourse(courseName, semester)
                _uiState.update {
                    it.copy(waterCourseNames = it.waterCourseNames + courseName)
                }
            }
        }
    }

    /**
     * [v192] 切换某条安排的「不上」标记（按七字段指纹存入偏好，不删数据库行）。
     * 合并视图里会立即隐藏或恢复该安排，单表视图照常显示；冲突缓存与统计同步按合并视图重算
     */
    fun toggleSkippedArrangement(course: Course) {
        viewModelScope.launch {
            val fingerprint = ArrangementFingerprint.of(course)
            val isSkipped = fingerprint in _uiState.value.skippedFingerprints
            if (isSkipped) {
                userPreferences.removeSkippedArrangement(fingerprint, semester)
            } else {
                userPreferences.addSkippedArrangement(fingerprint, semester)
            }
            // [v204] 「这不是我的课」变化会影响合并视图早课列表，重排闹钟
            onMorningAlarmChanged()
            refreshMorningAlarmPreview()
            val updatedSkipped = if (isSkipped) {
                _uiState.value.skippedFingerprints - fingerprint
            } else {
                _uiState.value.skippedFingerprints + fingerprint
            }
            val mergedCourses = repository.getLocalSchedule(semester)
            val currentView = _uiState.value.scheduleView
            val displaySource = if (currentView == ScheduleView.MERGED) {
                mergedCourses
            } else {
                repository.getCoursesByView(semester, currentView)
            }
            val maxWeek = findMaxWeekWithCourse(displaySource)
            val targetWeek = _uiState.value.currentWeek.coerceIn(1, maxWeek)
            if (mergedCourses.isNotEmpty()) {
                withContext(defaultDispatcher) {
                    repository.precomputeAndCacheConflicts(mergedCourses, semester)
                }
            }
            val conflicts = repository.getConflictsForWeek(semester, targetWeek) ?: emptySet()
            val (displayCourses, coursesByWeek) = withContext(defaultDispatcher) {
                val display = displaySource.filter { it.isWeekInRange(targetWeek) }
                val byWeek = (1..maxWeek).associateWith { week ->
                    displaySource.filter { it.isWeekInRange(week) }
                }
                display to byWeek
            }
            val stats = ScheduleStatsCalculator.calculate(mergedCourses, _uiState.value.waterCourseNames)
            _uiState.update {
                it.copy(
                    skippedFingerprints = updatedSkipped,
                    courses = displaySource,
                    maxWeeks = maxWeek,
                    currentWeek = targetWeek,
                    conflictingCourseIds = conflicts,
                    displayCourses = displayCourses,
                    coursesByWeek = coursesByWeek,
                    scheduleStats = stats,
                )
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            _uiState.update { it.copy(isLoggedOut = true) }
        }
    }

    // ================ 导入导出相关 ================

    /** [v194] 导出课程数据 ZIP 用不过滤的全部记录，避免单表视图或「不上」标记导致备份漏课 */
    suspend fun getAllCoursesForExport(): List<Course> = repository.getAllLocalCourses(semester)

    private val _exportResult = MutableStateFlow<ExportResult?>(null)
    val exportResult: StateFlow<ExportResult?> = _exportResult.asStateFlow()

    private val _importResult = MutableStateFlow<ImportResult?>(null)
    val importResult: StateFlow<ImportResult?> = _importResult.asStateFlow()

    fun exportSchedule() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val json = repository.exportScheduleToJson(semester)
                _exportResult.value = ExportResult.Success(json)
            } catch (e: Exception) {
                _exportResult.value = ExportResult.Error(e.message ?: "Export failed")
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun importSchedule(jsonString: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val count = repository.importScheduleFromJson(jsonString, semester)
                _importResult.value = ImportResult.Success(count)
                loadSchedule()
            } catch (e: Exception) {
                _importResult.value = ImportResult.Error(e.message ?: "Import failed")
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun clearExportResult() {
        _exportResult.value = null
    }

    fun clearImportResult() {
        _importResult.value = null
    }

    // ================ 日历同步设置相关 ================

    /**
     * 加载日历同步设置
     */
    private fun loadReminderSettings() {
        viewModelScope.launch {
            val settings = userPreferences.getReminderSettingsOnce()
            _reminderSettings.value = settings
            AppLogger.d("ScheduleViewModel", "加载日历同步设置: $settings")
        }
    }

    /**
     * [v204] 刷新早课起床闹钟预览；[v205] 同时计算手机自带时钟待添加列表与课表页轻提示状态
     */
    fun refreshMorningAlarmPreview() {
        viewModelScope.launch {
            val settings = userPreferences.getReminderSettingsOnce()
            if (!settings.morningAlarmEnabled) {
                _nextMorningAlarm.value = null
                _systemClockAlarmItems.value = emptyList()
                _systemClockAlarmSignature.value = ""
                _systemClockAlarmSynced.value = false
                _uiState.update { it.copy(systemClockAlarmBannerVisible = false) }
                return@launch
            }
            val currentSem = repository.getCurrentSemester().orEmpty()
            val startDate = userPreferences.getSemesterStartDateOnce().orEmpty()
            val campus = Campus.fromName(userPreferences.getCampusOnce())
            if (currentSem.isBlank() ||
                (settings.morningAlarmClockScope != ReminderSettings.SCOPE_FULL_SEMESTER && startDate.isBlank())
            ) {
                _nextMorningAlarm.value = null
                _systemClockAlarmItems.value = emptyList()
                _systemClockAlarmSignature.value = ""
                _systemClockAlarmSynced.value = false
                _uiState.update { it.copy(systemClockAlarmBannerVisible = false) }
                return@launch
            }
            val courses = repository.getLocalSchedule(currentSem)
            val now = java.time.ZonedDateTime.now()

            if (settings.morningAlarmMode == ReminderSettings.MODE_APP_ALARM) {
                _nextMorningAlarm.value = if (startDate.isBlank()) null else {
                    com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmCalculator
                        .findNextMorningAlarm(
                            courses = courses,
                            semesterStartDate = startDate,
                            campus = campus,
                            settings = settings,
                            now = now
                        )
                }
                _systemClockAlarmItems.value = emptyList()
                _systemClockAlarmSignature.value = ""
                _systemClockAlarmSynced.value = false
                _uiState.update { it.copy(systemClockAlarmBannerVisible = false) }
            } else {
                _nextMorningAlarm.value = null
                val items = com.example.course_schedule_for_chd_v002.service.alarm.SystemClockAlarmPlanner.buildItems(
                    courses = courses,
                    semesterStartDate = startDate,
                    campus = campus,
                    settings = settings,
                    now = now
                )
                val signature = com.example.course_schedule_for_chd_v002.service.alarm.SystemClockAlarmPlanner.computeSignature(
                    scope = settings.morningAlarmClockScope,
                    semester = currentSem,
                    advanceMinutes = settings.morningAlarmAdvanceMinutes,
                    items = items
                )
                val savedSig = userPreferences.getSystemClockAlarmSignatureOnce()
                val addedAt = userPreferences.getSystemClockAlarmAddedAtOnce()
                val needsPrompt = com.example.course_schedule_for_chd_v002.service.alarm.SystemClockAlarmPlanner.needsPrompt(
                    enabled = true,
                    mode = settings.morningAlarmMode,
                    signature = signature,
                    savedSignature = savedSig
                )
                _systemClockAlarmItems.value = items
                _systemClockAlarmSignature.value = signature
                _systemClockAlarmSynced.value = signature.isNotEmpty() && signature == savedSig
                _systemClockAlarmAddedAt.value = addedAt
                val bannerText = when (settings.morningAlarmClockScope) {
                    ReminderSettings.SCOPE_FULL_SEMESTER ->
                        "本学期早课闹钟待添加到手机时钟（共 ${items.size} 条）"
                    ReminderSettings.SCOPE_TOMORROW_ONCE ->
                        "未来 24 小时有早课闹钟待添加（只响一次）"
                    else ->
                        "下一周早课闹钟待添加到手机时钟（共 ${items.size} 条）"
                }
                _uiState.update {
                    it.copy(
                        systemClockAlarmBannerVisible = needsPrompt && signature != clockAlarmBannerDismissedFor,
                        systemClockAlarmBannerText = bannerText
                    )
                }
            }
        }
    }

    /** [v205] 用户关闭课表页「手机时钟闹钟待添加」轻提示（指纹变化或下次启动后重现） */
    fun dismissSystemClockAlarmBanner() {
        clockAlarmBannerDismissedFor = _systemClockAlarmSignature.value
        _uiState.update { it.copy(systemClockAlarmBannerVisible = false) }
    }

    /** [v205] 向手机自带时钟发送添加请求后记录指纹，撤下轻提示 */
    fun markSystemClockAlarmsAdded(signature: String) {
        if (signature.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            userPreferences.saveSystemClockAlarmRecord(signature, now)
            _systemClockAlarmSynced.value = true
            _systemClockAlarmAddedAt.value = now
            clockAlarmBannerDismissedFor = null
            _uiState.update { it.copy(systemClockAlarmBannerVisible = false) }
        }
    }

    /**
     * 更新日历同步与早课闹钟设置
     */
    fun updateReminderSettings(settings: ReminderSettings) {
        val oldSettings = _reminderSettings.value

        viewModelScope.launch {
            _reminderSettings.value = settings
            userPreferences.saveReminderSettings(settings)
            AppLogger.d("ScheduleViewModel", "保存日历同步设置: $settings")

            // 检查是否需要自动重新同步日历
            if (settings.calendarSyncEnabled && shouldResyncCalendar(oldSettings, settings)) {
                AppLogger.i("ScheduleViewModel", "日历提醒设置变更，自动重新同步")
                syncToCalendar()
            }
            // [v204/v205] 早课闹钟开关、模式或时间变更时立即重排（切回手机时钟模式会自动取消本应用闹钟）
            if (oldSettings.morningAlarmEnabled != settings.morningAlarmEnabled ||
                oldSettings.morningAlarmMode != settings.morningAlarmMode ||
                oldSettings.morningAlarmAdvanceMinutes != settings.morningAlarmAdvanceMinutes ||
                oldSettings.morningAlarmRepeatCount != settings.morningAlarmRepeatCount ||
                oldSettings.morningAlarmRingSeconds != settings.morningAlarmRingSeconds
            ) {
                onMorningAlarmChanged()
            }
            refreshMorningAlarmPreview()
        }
    }

    /**
     * 判断是否需要重新同步日历
     */
    private fun shouldResyncCalendar(old: ReminderSettings, new: ReminderSettings): Boolean {
        return old.calendarBeforeClassReminderEnabled != new.calendarBeforeClassReminderEnabled ||
               old.calendarEarlyMorningReminderEnabled != new.calendarEarlyMorningReminderEnabled ||
               old.beforeClassReminderMinutes != new.beforeClassReminderMinutes ||
               old.earlyMorningReminderHour != new.earlyMorningReminderHour ||
               old.earlyMorningReminderMinute != new.earlyMorningReminderMinute ||
               old.calendarId != new.calendarId  // [v119] 切换目标日历后自动重同步
    }

    /**
     * [v119] 加载设备日历列表（打开目标日历选择器时调用）
     */
    fun loadDeviceCalendars() {
        viewModelScope.launch {
            try {
                val calendars = calendarSyncService.queryDeviceCalendars()
                _deviceCalendars.value = calendars
                AppLogger.d("ScheduleViewModel", "[v119] 设备日历列表加载完成: ${calendars.size} 个")
            } catch (e: Exception) {
                AppLogger.e("ScheduleViewModel", "[v119] 加载设备日历列表失败", e)
            }
        }
    }

    /**
     * 同步课程到日历
     */
    fun syncToCalendar() {
        viewModelScope.launch {
            AppLogger.i("CHD_CalendarDebug", "========== syncToCalendar 开始 ==========")

            _uiState.update { it.copy(calendarSyncState = CalendarSyncState.Syncing) }

            // [v191] 日历同步固定用合并视图的课，不随所选视图变（契约层 §2.4 第 5 条）
            val courses = repository.getLocalSchedule(semester)
            val semesterStartDate = userPreferences.getSemesterStartDateOnce()
            val campus = _uiState.value.campus
            val reminderSettings = _reminderSettings.value

            AppLogger.i("CHD_CalendarDebug", "课程数: ${courses.size}, 校区: ${campus.displayName}")

            if (courses.isEmpty()) {
                _uiState.update {
                    it.copy(
                        calendarSyncState = CalendarSyncState.Error("没有课程可同步"),
                        errorMessage = "没有课程可同步"
                    )
                }
                return@launch
            }

            if (semesterStartDate == null) {
                _uiState.update {
                    it.copy(
                        calendarSyncState = CalendarSyncState.Error("缺少学期开始日期，请先同步课表"),
                        errorMessage = "缺少学期开始日期，请先同步课表"
                    )
                }
                return@launch
            }

            try {
                val result = calendarSyncService.syncCoursesToCalendar(
                    courses,
                    semesterStartDate,
                    campus,
                    reminderSettings
                )
                val statusMsg = buildString {
                    append("同步完成: 成功 ${result.successCount} 节")
                    if (result.failCount > 0) {
                        append(", 失败 ${result.failCount} 节")
                    }
                    if (result.reminderCount > 0) {
                        append(", 提醒 ${result.reminderCount} 个")
                    }
                    if (result.earlyMorningCount > 0) {
                        append(", 早八提醒 ${result.earlyMorningCount} 个")
                    }
                    append(" (${campus.displayName})")
                }

                _uiState.update {
                    it.copy(
                        calendarSyncState = CalendarSyncState.Synced(result.successCount),
                        errorMessage = statusMsg
                    )
                }
                AppLogger.i("CHD_CalendarDebug", "同步完成: $result")
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        calendarSyncState = CalendarSyncState.Error(e.message ?: "同步失败"),
                        errorMessage = "同步失败: ${e.message}"
                    )
                }
                AppLogger.e("CHD_CalendarDebug", "同步失败", e)
            }
        }
    }

    /**
     * 删除日历中的所有课程事件
     */
    fun deleteCalendarEvents() {
        viewModelScope.launch {
            AppLogger.d("ScheduleViewModel", "开始删除日历事件...")

            _uiState.update { it.copy(calendarSyncState = CalendarSyncState.Deleting) }

            try {
                val deleted = calendarSyncService.deleteAllAppEvents()
                if (deleted) {
                    _uiState.update {
                        it.copy(
                            calendarSyncState = CalendarSyncState.Deleted,
                            errorMessage = "已删除日历中的所有课程事件"
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            calendarSyncState = CalendarSyncState.Error("删除日历失败，请检查权限"),
                            errorMessage = "删除日历失败，请检查权限"
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        calendarSyncState = CalendarSyncState.Error(e.message ?: "删除失败"),
                        errorMessage = "删除失败: ${e.message}"
                    )
                }
            }
        }
    }

    /**
     * 日历权限结果处理
     */
    fun onCalendarPermissionResult(isGranted: Boolean) {
        AppLogger.d("ScheduleViewModel", "日历权限结果: $isGranted")
        if (isGranted) {
            syncToCalendar()
        }
    }

    // ================ 课程编辑相关 ================

    fun openCourseEditor(courseName: String) {
        viewModelScope.launch {
            try {
                val instances = repository.getCoursesByName(semester, courseName)
                if (instances.isEmpty()) return@launch

                val group = CourseEditGroup(
                    courseName = courseName,
                    semester = semester,
                    instances = instances,
                    courseType = instances.first().courseType,
                    credit = instances.first().credit
                )

                val teachers = repository.getDistinctTeachers(semester)
                val locations = repository.getDistinctLocations(semester)

                _uiState.update {
                    it.copy(
                        editCourseGroup = group,
                        suggestedTeachers = teachers,
                        suggestedLocations = locations,
                        editConflicts = emptyList()
                    )
                }
            } catch (e: Exception) {
                AppLogger.e("ScheduleViewModel", "[编辑] 打开编辑器失败", e)
            }
        }
    }

    fun updateCourseInstance(course: Course) {
        viewModelScope.launch {
            try {
                repository.updateCourse(course)
                refreshAfterEdit()
            } catch (e: Exception) {
                AppLogger.e("ScheduleViewModel", "[编辑] 更新失败", e)
            }
        }
    }

    fun addCourseInstance(course: Course) {
        viewModelScope.launch {
            try {
                repository.insertCourse(course)
                refreshAfterEdit()
            } catch (e: Exception) {
                AppLogger.e("ScheduleViewModel", "[编辑] 添加失败", e)
            }
        }
    }

    fun deleteCourseInstance(courseId: Long) {
        viewModelScope.launch {
            try {
                repository.deleteCourseById(courseId)
                refreshAfterEdit()
            } catch (e: Exception) {
                AppLogger.e("ScheduleViewModel", "[编辑] 删除失败", e)
            }
        }
    }

    fun dismissCourseEditor() {
        _uiState.update {
            it.copy(
                editCourseGroup = null,
                suggestedTeachers = emptyList(),
                suggestedLocations = emptyList(),
                editConflicts = emptyList()
            )
        }
    }

    /**
     * 编辑后刷新数据
     */
    private suspend fun refreshAfterEdit() {
        // [v191] 冲突缓存与统计固定用合并视图口径；显示列表按当前视图取
        val mergedCourses = repository.getLocalSchedule(semester)
        val currentView = _uiState.value.scheduleView
        val courses = if (currentView == ScheduleView.MERGED) {
            mergedCourses
        } else {
            repository.getCoursesByView(semester, currentView)
        }
        val maxWeek = findMaxWeekWithCourse(courses)
        val currentWeek = _uiState.value.currentWeek.coerceIn(1, maxWeek)

        if (mergedCourses.isNotEmpty()) {
            // [v123] 冲突预计算移出主线程（与 loadSchedule 同款迁移）
            withContext(defaultDispatcher) {
                repository.precomputeAndCacheConflicts(mergedCourses, semester)
            }
        }

        val conflicts = repository.getConflictsForWeek(semester, currentWeek) ?: emptySet()

        // [v123] 全周索引移出主线程（与 loadSchedule 同款迁移）
        val (displayCourses, coursesByWeek) = withContext(defaultDispatcher) {
            val display = courses.filter { it.isWeekInRange(currentWeek) }
            val byWeek = (1..maxWeek).associateWith { week ->
                courses.filter { course -> course.isWeekInRange(week) }
            }
            display to byWeek
        }

        val teachers = repository.getDistinctTeachers(semester)
        val locations = repository.getDistinctLocations(semester)

        // [v124] 编辑后统计同步刷新（[v191] 口径固定为合并视图）
        val waterCourses = userPreferences.getWaterCoursesForSemester(semester)
        val updatedStats = ScheduleStatsCalculator.calculate(mergedCourses, waterCourses)

        val currentGroupName = _uiState.value.editCourseGroup?.courseName
        val updatedGroup = if (currentGroupName != null) {
            val instances = repository.getCoursesByName(semester, currentGroupName)
            if (instances.isEmpty()) {
                null
            } else {
                CourseEditGroup(
                    courseName = currentGroupName,
                    semester = semester,
                    instances = instances,
                    courseType = instances.first().courseType,
                    credit = instances.first().credit
                )
            }
        } else null

        _uiState.update {
            it.copy(
                courses = courses,
                conflictingCourseIds = conflicts,
                maxWeeks = maxWeek,
                displayCourses = displayCourses,
                coursesByWeek = coursesByWeek,
                suggestedTeachers = teachers,
                suggestedLocations = locations,
                scheduleStats = updatedStats,
                editCourseGroup = updatedGroup,
                editConflicts = emptyList()
            )
        }

        // 重新同步日历（如果已启用）
        val settings = _reminderSettings.value
        if (settings.calendarSyncEnabled) {
            AppLogger.d("ScheduleViewModel", "[编辑] 日历同步已启用，自动重新同步")
            syncToCalendar()
        }

        AppLogger.d("ScheduleViewModel", "[编辑] 刷新完成, 课程数: ${courses.size}")
    }

    // ================ 课程识别错误报告相关 ================

    /**
     * 从课程详情发起报告
     */
    fun onReportFromCourseDetail(course: Course) {
        AppLogger.d("ScheduleViewModel", "[报告] onReportFromCourseDetail: course=${course.name}")
        _uiState.update {
            it.copy(
                showCourseReport = true,
                reportTargetCourse = course,
                reportState = ReportState.Idle
            )
        }
    }

    /**
     * 从设置发起报告（无指定课程）
     */
    fun onReportFromSettings() {
        AppLogger.d("ScheduleViewModel", "[报告] onReportFromSettings")
        _uiState.update {
            it.copy(
                showCourseReport = true,
                reportTargetCourse = null,
                reportState = ReportState.Idle
            )
        }
    }

    /**
     * 关闭报告对话框
     */
    fun dismissCourseReport() {
        _uiState.update {
            it.copy(
                showCourseReport = false,
                reportTargetCourse = null,
                reportState = ReportState.Idle
            )
        }
    }

    /**
     * 生成课程识别错误报告
     */
    fun generateReport(
        context: android.content.Context,
        userDescription: String,
        targetCourse: Course?,
        includeCourses: Boolean,
        includeTableData: Boolean,
        includeLogs: Boolean
    ) {
        AppLogger.d("ScheduleViewModel", "[报告] generateReport 开始: description='${userDescription.take(50)}', targetCourse=${targetCourse?.name}, includeCourses=$includeCourses, includeTableData=$includeTableData, includeLogs=$includeLogs")
        viewModelScope.launch {
            _uiState.update { it.copy(reportState = ReportState.Generating) }

            try {
                val courses = repository.getLocalSchedule(semester)
                AppLogger.d("ScheduleViewModel", "[报告] 本地课程数: ${courses.size}")

                val config = ReportGenerator.ReportConfig(
                    semester = semester,
                    userDescription = userDescription,
                    targetCourse = targetCourse,
                    includeCourses = includeCourses,
                    includeTableData = includeTableData,
                    includeLogs = includeLogs
                )

                val result = ReportGenerator.generateReport(context, courses, config)
                AppLogger.d("ScheduleViewModel", "[报告] 生成结果: success=${result.success}, file=${result.file?.absolutePath}, error=${result.error}")

                if (result.success) {
                    _uiState.update {
                        it.copy(reportState = ReportState.Success(result.file!!))
                    }
                } else {
                    _uiState.update {
                        it.copy(reportState = ReportState.Error(result.error ?: "生成失败"))
                    }
                }
            } catch (e: Exception) {
                AppLogger.e("ScheduleViewModel", "[报告] 生成报告异常: ${e.message}", e)
                _uiState.update {
                    it.copy(reportState = ReportState.Error(e.message ?: "未知错误"))
                }
            }
        }
    }

    // ================ [获取新学期] 远程学期抓取 ================

    /**
     * [v158] 远程学期抓取失败的展示文案：登录已过期按类型给带操作提示的固定文案，
     * 其余沿用异常文字。逻辑按类型分支，文字只用来显示。
     */
    private fun remoteFetchErrorText(e: Throwable): String {
        if (e is SessionExpiredException) return SESSION_EXPIRED_HINT
        return e.message?.takeIf { it.isNotBlank() } ?: "获取失败"
    }

    /**
     * [获取新学期] 拉取教务系统候选学期（智能筛选前2+当前+往后1）
     */
    fun fetchRemoteSemesterOptions() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isFetchingSemester = true, fetchSemesterError = null, remoteSemesterOptions = emptyList())
            }
            repository.getRemoteSemesterOptions()
                .onSuccess { allOptions ->
                    val cal = java.util.Calendar.getInstance()
                    val year = cal.get(java.util.Calendar.YEAR)
                    val month = cal.get(java.util.Calendar.MONTH) + 1
                    val day = cal.get(java.util.Calendar.DAY_OF_MONTH)
                    val current = inferCurrentSemester(year, month, day)
                    val ordered = candidateSemesters(current).mapNotNull { wantedLocal ->
                        allOptions.find { ScheduleHtmlParser.parseSemesterString(it.label) == wantedLocal }
                    }
                    _uiState.update {
                        it.copy(remoteSemesterOptions = ordered, isFetchingSemester = false)
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isFetchingSemester = false, fetchSemesterError = remoteFetchErrorText(e))
                    }
                }
        }
    }

    /**
     * [获取新学期] 抓取单个学期并入库，成功后回调 onDone 触发导航切换 + Toast
     */
    fun fetchSpecifiedSemester(remoteId: String, localSemester: String, onDone: (String, Int) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingSemester = true, fetchSemesterError = null) }
            repository.fetchSpecifiedSemester(remoteId, localSemester)
                .onSuccess { count ->
                    _uiState.update { it.copy(isFetchingSemester = false) }
                    if (count > 0) {
                        onDone(localSemester, count)
                    } else {
                        _uiState.update { it.copy(fetchSemesterError = "该学期暂无课程") }
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(isFetchingSemester = false, fetchSemesterError = remoteFetchErrorText(e))
                    }
                }
        }
    }

    /**
     * [清除数据] 清除所有本地课表，保留登录态/偏好；清后重新加载（显示空状态）
     */
    fun clearAllSchedules() {
        viewModelScope.launch {
            repository.clearAllSchedules()
            onMorningAlarmChanged()
            refreshMorningAlarmPreview()
            loadSchedule()
        }
    }

    // ================ [跨学期] 学期过期检测与新学期获取 ================

    /**
     * [跨学期] 检测本地当前学期是否落后于日期推断学期（2/15、8/15 规则）；
     * 落后且横幅当日未被关闭时暴露提醒状态。纯本地比对（DataStore + Room + 日期），开销可忽略。
     * 未登录（无 currentSemester）不检测——既有空状态引导已覆盖。
     */
    private suspend fun checkSemesterOutdated() {
        val currentSemester = repository.getCurrentSemester()
        if (currentSemester == null) {
            _uiState.update { it.copy(newSemesterBanner = null) }
            return
        }
        val today = java.time.LocalDate.now()
        val inferred = inferCurrentSemester(today.year, today.monthValue, today.dayOfMonth)
        if (!isSemesterOutdated(currentSemester, inferred)) {
            _uiState.update { it.copy(newSemesterBanner = null) }
            return
        }
        val dismissed = userPreferences.getSemesterBannerDismissedDateOnce()
        if (dismissed == today.toString()) {
            // 当日已关闭，不再弹；次日仍过期会重新出现
            _uiState.update { it.copy(newSemesterBanner = null) }
            return
        }
        val localExists = inferred in repository.getAllSemesters()
        AppLogger.i("CHD_Semester", "[跨学期] 学期过期: 本地=$currentSemester, 推断=$inferred, 本地已有新课表=$localExists")
        _uiState.update { it.copy(newSemesterBanner = NewSemesterBanner(inferredSemester = inferred, localExists = localExists)) }
    }

    /**
     * [跨学期] 关闭新学期横幅（当天内不再显示）
     */
    fun dismissNewSemesterBanner() {
        viewModelScope.launch {
            userPreferences.saveSemesterBannerDismissedDate(java.time.LocalDate.now().toString())
            _uiState.update { it.copy(newSemesterBanner = null, newSemesterError = null) }
        }
    }

    /**
     * [跨学期] 横幅点击：获取并切换到新学期。
     * 本地已有该学期课表 → 直接升级当前学期并切换（不重复抓取）；
     * 没有 → 走 OkHttp 免登录抓取（cookie 持久化 + repository 内 syncFromWebView 兜底），
     * Cookie 失效时提示走顶栏「同步」重新登录。
     */
    fun acquireNewSemester(onNavigateToSemester: (String) -> Unit) {
        val banner = _uiState.value.newSemesterBanner ?: return
        val target = banner.inferredSemester
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingNewSemester = true, newSemesterError = null) }

            if (banner.localExists) {
                repository.promoteCurrentSemester(target)
                _uiState.update { it.copy(isFetchingNewSemester = false, newSemesterBanner = null) }
                onNavigateToSemester(target)
                return@launch
            }

            val optionsResult = repository.getRemoteSemesterOptions()
            val remoteId = optionsResult.getOrNull()
                ?.firstOrNull { ScheduleHtmlParser.parseSemesterString(it.label) == target }
                ?.remoteId
            if (remoteId == null) {
                _uiState.update {
                    it.copy(
                        isFetchingNewSemester = false,
                        // [v158] 按类型分支：失败给对应文案；成功但列表里没有该学期，才提示「暂无数据」
                        newSemesterError = optionsResult.exceptionOrNull()
                            ?.let { remoteFetchErrorText(it) }
                            ?: "教务系统暂无该学期数据，请稍后再试"
                    )
                }
                return@launch
            }

            repository.fetchSpecifiedSemester(remoteId, target)
                .onSuccess { count ->
                    if (count > 0) {
                        repository.promoteCurrentSemester(target)
                        _uiState.update { it.copy(isFetchingNewSemester = false, newSemesterBanner = null) }
                        onNavigateToSemester(target)
                    } else {
                        _uiState.update {
                            it.copy(isFetchingNewSemester = false, newSemesterError = "教务系统尚未发布新学期课表")
                        }
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isFetchingNewSemester = false,
                            newSemesterError = e.message ?: "获取失败，请点右上角「同步」重新登录"
                        )
                    }
                }
        }
    }
}

/**
 * 导出结果密封类
 */
sealed class ExportResult {
    data class Success(val json: String) : ExportResult()
    data class Error(val message: String) : ExportResult()
}

/**
 * 导入结果密封类
 */
sealed class ImportResult {
    data class Success(val count: Int) : ImportResult()
    data class Error(val message: String) : ImportResult()
}
