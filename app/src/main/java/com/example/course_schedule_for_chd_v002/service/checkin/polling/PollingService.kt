package com.example.course_schedule_for_chd_v002.service.checkin.polling

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerCoordinator
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerEvent
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerSource
import com.example.course_schedule_for_chd_v002.service.checkin.CourseTitleMatcher
import com.example.course_schedule_for_chd_v002.service.checkin.DetectedCheckInNotice
import com.example.course_schedule_for_chd_v002.service.checkin.auto.AutoCheckInResult
import com.example.course_schedule_for_chd_v002.service.checkin.auto.NumberCodeNotifications
import com.example.course_schedule_for_chd_v002.service.checkin.auto.notificationReason
import com.example.course_schedule_for_chd_v002.service.checkin.auto.notificationTitle
import com.example.course_schedule_for_chd_v002.service.checkin.historyOutcome
import com.example.course_schedule_for_chd_v002.service.checkin.qr.QrGuidanceNotifications
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.time.LocalDateTime

/**
 * [v129] B5 轮询通道载体：前台服务（原 dataSync 选型；[v149] ADR-0011 修订为 API 34+ specialUse
 * ——dataSync 6h/24h 配额触顶 + START_STICKY 自拉起 = 崩溃循环，绕开 location 类型与 Mock 服务
 * 权限耦合的原选型理由不变）。
 *
 * 循环纪律（L0「克制约束」）：60 秒 tick；每 tick 先过 ClassWindowScheduler 课时有窗闸门，
 * 窗口外不请求畅课；学期/周次/课表缓存 30 分钟刷新一次（避免高频打教务）。
 * 发现签到 → 组装 Polling 源事件进现有触发管线（与通知源共用去重与会话逻辑）。
 */
class PollingService : Service() {

    companion object {
        private const val TAG = "CheckIn_Polling"
        const val CHANNEL_ID = "checkin_polling_channel"
        private const val NOTIFICATION_ID = 4129
        // [v138] C2：60s→30s；[v148] v4 §2.7 升自适应：常态 30s / 点名进行中 15s
        // （两档常量与判档逻辑单源在 TronClassPoller.adaptiveTickMs，JVM 可测）

        fun start(context: Context) {
            context.startForegroundService(Intent(context, PollingService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PollingService::class.java))
        }

        // ================ [v152] E3 进程内最近发现列表（手动提交入口双兜底源 1） ================

        /** companion 持有 = 进程级缓存（服务重建不清零，进程存活期有效）；cap 10 环形 */
        private val recentRollcalls = ArrayList<RecentRollcall>()
        private const val RECENT_ROLLCALL_CAP = 10

        /** 只读快照（手动提交入口组读取） */
        fun recentDiscoveries(): List<RecentRollcall> =
            synchronized(recentRollcalls) { recentRollcalls.toList() }

        /** 记录一次发现（同 id 去重取最新检出时刻；纯增量调用，异常不影响轮询主链） */
        fun recordRecentRollcall(
            rollcallId: String,
            courseHint: String?,
            kind: RollcallKind,
            now: Long = System.currentTimeMillis()
        ) {
            runCatching {
                synchronized(recentRollcalls) {
                    recentRollcalls.removeAll { it.rollcallId == rollcallId }
                    recentRollcalls.add(RecentRollcall(rollcallId, courseHint, kind, now))
                    while (recentRollcalls.size > RECENT_ROLLCALL_CAP) recentRollcalls.removeAt(0)
                }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        // [v149] ADR-0011：FGS 类型三段分支 + 启动容错（修 dataSync 配额耗尽崩溃循环）。
        // API 34+ 走 specialUse（无 6h/24h 配额）；29–33 仍 dataSync（配额限制仅 targetSdk 35+
        // 生效，此段无配额风险）；28 两参重载（[v136] 沿革：三参与 per-type 限制均 API 29+）。
        // startForeground 失败（配额耗尽 ForegroundServiceStartNotAllowedException 等）留痕 +
        // 自停，绝不冒泡——10-30 06:05 / 11-01 14:36 两份崩溃报告即此异常未捕获的进程崩。
        val started = runCatching {
            val notification = buildNotification("轮询监听中：课时有窗时查询畅课签到")
            when {
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q ->
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                else -> startForeground(NOTIFICATION_ID, notification)
            }
        }
        if (started.isFailure) {
            val t = started.exceptionOrNull()
            AppLogger.e(
                TAG,
                "event=FGS_START_FAILED type=${t?.javaClass?.simpleName} reason=${t?.message} → 自停，等课前十分钟预热拉起"
            )
            stopSelf()
            return
        }
        serviceScope.launch { pollingLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        // [v149] STICKY→NOT_STICKY（ADR-0011）：配额被系统杀后 STICKY 自动重启会在配额未释放时
        // 再撞 startForeground 异常（11-01 三份「启动 44ms 即崩」会话日志 = 系统重启实录）；
        // 拉起职责交 KeepAlive 课前十分钟 OneTime 预热 + 15 分钟 Periodic 兜底
        START_NOT_STICKY

    /** [v149] dataSync 配额触顶回调（API 35+；specialUse 路径理论不触发，纯防御留痕）：
     *  系统给数秒宽限自停，未停则强杀——留痕 + 主动自停，窗口滚动释放后由保活拉回 */
    override fun onTimeout(startId: Int) {
        AppLogger.w(TAG, "event=FGS_TIMEOUT（前台服务配额触顶，自停等窗口释放后保活拉回）")
        stopSelf()
    }

    private suspend fun pollingLoop() {
        val koin = GlobalContext.get()
        val prefs = koin.get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
        // [v178] 失效提醒与自动重连入口（构建层 S3b）
        val expiryAlerter = koin.get<com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter>()
        val reconnector = koin.get<com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector>()
        val repo = koin.get<com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository>()
        val poller = koin.get<TronClassPoller>()
        val coordinator = koin.get<CheckInTriggerCoordinator>()
        val autoEngine = koin.get<com.example.course_schedule_for_chd_v002.service.checkin.auto.AutoCheckInEngine>()
        // [v148] v4 D1 监听探针（单例：去重表随进程存活，服务重启不清零）
        val probe = koin.get<RollcallProbe>()
        // [v152] E3 历史写入（L1 §5.2 写入点①/④）：自动链终态 + 引导检出统一经单一写入口；
        // 会话级去重记录器（同 rollcall 同终态只记首行，防逐拍刷屏）
        val historyRecorder = com.example.course_schedule_for_chd_v002.service.checkin
            .RollcallHistoryRecorder(
                koin.get<com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository>()
            )

        // [v136] C1 每拍留痕（L1 §2.9）：每 tick 一行结构化日志（tick#N win=.. code=..），
        // 自停事件统一 event=SELF_STOP reason=..——「服务死了」与「活着但没发现」从此可区分
        //
        // [v138] C2 窗口数据只认本地（grill Q1）：Room 本地课表 + DataStore 生效周次（advanceWeek
        // 自推进）+ DataStore 校区，教务网络彻底剥离——教务 cookie 过期不再影响窗口计算；
        // 本地读取足够便宜，不再做 30 分钟缓存结构。窗外 IDLE 留痕降频（每 10 拍）防刷屏。
        var tick = 0
        // [v148] v4 §2.7 自适应间隔：下一拍延档由上一拍轮询结果决定（Found→15s，其余保守 30s）
        var lastPollResult: TronClassPollResult? = null
        while (serviceScope.isActive) {
            tick++
            val enabled = prefs.pollingEnabled.first()
            val token = prefs.tronClassToken.first()
            if (!enabled || token.isNullOrBlank()) {
                AppLogger.w(TAG, "tick#$tick event=SELF_STOP reason=${if (enabled) "token_missing" else "disabled"}")
                stopSelf()
                return
            }
            try {
                val now = LocalDateTime.now()
                val semester = repo.getCurrentSemester()
                val courses = semester?.let {
                    runCatching { repo.getLocalSchedule(it) }.getOrDefault(emptyList())
                } ?: emptyList()
                if (courses.isEmpty()) {
                    AppLogger.w(TAG, "tick#$tick event=SELF_STOP reason=no_schedule（本地课表空，请先完成一次课表同步）")
                    stopSelf()
                    return
                }
                val week = prefs.getEffectiveCurrentWeekOnce()
                val campus = com.example.course_schedule_for_chd_v002.domain.model.Campus.fromName(prefs.getCampusOnce())
                val inWindow = ClassWindowScheduler.inAnyClassWindow(
                    courses = courses,
                    currentWeek = week,
                    today = com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek.fromValue(now.dayOfWeek.value),
                    now = now.toLocalTime(),
                    classTimes = ClassWindowScheduler.classTimesFor(campus)
                )
                if (inWindow) {
                    // [v138] C2 自检心跳（grill Q6）：窗内每拍写 DataStore，App 内警示条据此判停滞
                    prefs.savePollingHeartbeat()
                    val result = withContext(Dispatchers.IO) { poller.pollOnce() }
                    lastPollResult = result
                    // 发现延迟对账字段（grill Q5）：响应含开始时间则附 lagMs = now − 开始
                    val lagPart = (result as? TronClassPollResult.FoundCheckIn)?.rollcalls
                        ?.firstNotNullOfOrNull { TronClassPoller.rollcallStartMillis(it.rawFields) }
                        ?.let { start -> " lagMs=${System.currentTimeMillis() - start}" }
                        ?: ""
                    AppLogger.i(TAG, "tick#$tick win=IN code=${TronClassPoller.resultCode(result)}$lagPart")
                    when (result) {
                        is TronClassPollResult.FoundCheckIn -> {
                            // [v148] v4 D1 rollcall 原文走 logRaw 专用通道（4KB，R1 #2：
                            // 原 take(300) 把 type/number_code 等关键字段截在门外，探针裁决数据受损）
                            result.rollcalls.forEach {
                                AppLogger.raw(TAG, "rollcall原文: ${it.rawFields}")
                            }
                            // [v148] v4 D1 监听探针（L1 §2.1）：每个新发现 rollcall 生命周期一轮
                            // 三连只读探针（fire-and-forget，不阻塞本链；去重在探针器内）
                            result.rollcalls.forEach {
                                if (!it.rollcallId.isNullOrBlank()) probe.launchProbe(serviceScope, it.rollcallId)
                            }
                            // [v148] v4 D1 courseHint 匹配桥（L1 §2.3，R1 P0）：
                            // 签到自带 course_title = 权威课程信息 → CourseTitleMatcher 匹配本地课表
                            // 课程名（规范化+剥尾缀+精确/前缀）；命中才作为 hint 传引擎，未命中传
                            // null 交引擎位置闸节次推断兜底——优先级反转（权威信息 > 时间推测）
                            val engineRollcall = result.rollcalls.firstOrNull { !it.rollcallId.isNullOrBlank() }
                            val rollcallId = engineRollcall?.rollcallId
                            var matchedHint: String? = null
                            if (rollcallId != null && engineRollcall != null) {
                                val title = engineRollcall.courseTitle
                                if (title != null && semester != null) {
                                    val courseNames = runCatching { repo.getCourseRoomUnion(semester).keys }
                                        .getOrDefault(emptySet())
                                    matchedHint = CourseTitleMatcher.match(title, courseNames)
                                    AppLogger.i(
                                        TAG,
                                        "course_title匹配: title=$title → ${matchedHint ?: "未命中（落节次推断兜底）"}"
                                    )
                                } else {
                                    AppLogger.i(
                                        TAG,
                                        "course_title匹配: ${if (title == null) "响应未下发 course_title" else "本地无学期"} → 节次推断兜底"
                                    )
                                }
                            }
                            // [v139] C4 先走自动引擎（L1 §1：Submitted 只发结果通知不进旧管线；
                            // Skipped/Failed 回落旧管线强通知+Mock 行为不变；无 rollcallId 无法提交直接回落）
                            // [v140] C5 提醒分层（L0 丁①）：引擎非静默 Skipped/Failed → 全屏强通知（S2'）；
                            // SwitchOff/Debounced 静默回落维持横幅语义；Submitted 结果通知 id 绑 rollcallId。
                            // [v148] v4 D1：传匹配 hint 与 type（引擎侧 type 暂仅留痕，分发归 D4）。
                            // [v151] F2：type 弃用（恒 "another"），改传 kind 判型（B5 §6.3 ④）。
                            var handledByAuto = false
                            if (rollcallId != null) {
                                // [v152] E3 进程内最近发现列表（纯增量记录，不参与判定/分发）：
                                // 手动提交入口双兜底源 1，cap 10 同 id 去重
                                PollingService.recordRecentRollcall(
                                    rollcallId, matchedHint,
                                    engineRollcall?.kind ?: RollcallKind.UNKNOWN
                                )
                                val autoResult = withContext(Dispatchers.IO) {
                                    autoEngine.handle(
                                        rollcallId, matchedHint,
                                        engineRollcall?.kind ?: RollcallKind.UNKNOWN
                                    )
                                }
                                // [v152] E3 历史写入（L1 §5.2 写入点①自动链终态 / ④引导检出）：
                                // 三链检出族（NumberDetected/QrDetected）记 Guidance、其余终态记
                                // Auto；DebouncedBySession 静默跳过（同会话已记过首行）；SessionExpired
                                // 在下方分支 stopSelf+return，故记录须在 when 之前。runCatching 隔离：
                                // 历史失败绝不阻断引导/回落主链
                                if (autoResult !is AutoCheckInResult.Skipped.DebouncedBySession) {
                                    runCatching {
                                        historyRecorder.recordOnce(
                                            com.example.course_schedule_for_chd_v002.data.repository
                                                .CheckInHistoryEvent(
                                                    rollcallId = rollcallId,
                                                    kind = engineRollcall?.kind ?: RollcallKind.UNKNOWN,
                                                    outcome = autoResult.historyOutcome(),
                                                    channel = when (autoResult) {
                                                        is AutoCheckInResult.Skipped.NumberDetected,
                                                        is AutoCheckInResult.Skipped.QrDetected ->
                                                            com.example.course_schedule_for_chd_v002
                                                                .data.repository.CheckInChannel.GUIDANCE
                                                        else ->
                                                            com.example.course_schedule_for_chd_v002
                                                                .data.repository.CheckInChannel.AUTO
                                                    },
                                                    sourceRaw = engineRollcall?.source,
                                                    courseHint = matchedHint,
                                                    errorCode = (autoResult as?
                                                        AutoCheckInResult.Failed.Rejected)?.code
                                                )
                                        )
                                    }.onFailure {
                                        AppLogger.w(TAG, "tick#$tick 历史写入失败（纯留痕）: ${it.message}")
                                    }
                                }
                                when (autoResult) {
                                    is AutoCheckInResult.Submitted -> {
                                        handledByAuto = true
                                        CheckInGuidance.post(
                                            this,
                                            "✅ 已自动签到：${autoResult.courseHint ?: "当前课程"} @ ${autoResult.locationName ?: "已保存位置"}",
                                            "匹配依据「${autoResult.matchBasis}」 坐标 %.5f,%.5f（GCJ-02）".format(
                                                autoResult.latitude ?: 0.0, autoResult.longitude ?: 0.0
                                            ),
                                            notificationId = CheckInGuidance.notificationIdFor(rollcallId)
                                        )
                                    }
                                    is AutoCheckInResult.Skipped.NumberDetected -> {
                                        // [v151] F2+F3（ADR-0013 决策 3）：number 引导通知（带
                                        // RemoteInput 直输 4 位码 action，F020）——不回落旧管线
                                        // （Mock 定位链对数字签到无意义，且防 11-03 误导横幅 +
                                        // 后台引导横幅叠加复发）；普通 HIGH 通知非全屏（数字窗口
                                        // 5 分钟，直输回执压到 ~10 秒级）
                                        handledByAuto = true
                                        // [v160] 按构建类型分流（契约层 §2.5）：正式包不带数字码入口，走通用强提醒
                                        when (DetectedCheckInNotice.forNumber()) {
                                            DetectedCheckInNotice.Channel.NUMBER_REMOTE_INPUT -> {
                                                NumberCodeNotifications.postGuidanceWithRemoteInput(
                                                    this, rollcallId, matchedHint,
                                                    autoResult.notificationTitle() + (matchedHint?.let { "：$it" } ?: ""),
                                                    "${autoResult.notificationReason()}。点下方「输入数字码」可直接代提交"
                                                )
                                                AppLogger.i(TAG, "tick#$tick auto=${autoResult.code()} → 数字直输引导通知（不回落旧管线）")
                                            }
                                            else -> {
                                                CheckInGuidance.postFullScreen(
                                                    this,
                                                    DetectedCheckInNotice.unsupportedTitle(
                                                        DetectedCheckInNotice.NUMBER_KIND_LABEL, matchedHint
                                                    ),
                                                    DetectedCheckInNotice.UNSUPPORTED_TEXT,
                                                    rollcallId
                                                )
                                                AppLogger.i(TAG, "tick#$tick auto=${autoResult.code()} → 本包不带数字码代提交，发通用强提醒（不回落旧管线）")
                                            }
                                        }
                                    }
                                    is AutoCheckInResult.Skipped.QrDetected -> {
                                        // [v152] E3（ADR-0014 决策 1 / L1 §4）：二维码拍码引导通知——
                                        // 挂老渠道 checkin_assist_alert_channel（荣耀坑 2：不开新 HIGH
                                        // 渠道）+ notificationIdFor(rollcallId) 同签到覆盖；标题
                                        // 「检测到二维码签到：{courseHint}」；handledByAuto=true 不回落
                                        // 旧管线（Mock 定位链对二维码签到无意义，NumberDetected 同构）
                                        handledByAuto = true
                                        // [v160] 按构建类型分流（契约层 §2.5）：正式包不带二维码入口，走通用强提醒
                                        when (DetectedCheckInNotice.forQr()) {
                                            DetectedCheckInNotice.Channel.QR_GUIDE -> {
                                                QrGuidanceNotifications.postGuidance(this, rollcallId, matchedHint)
                                                AppLogger.i(TAG, "tick#$tick auto=${autoResult.code()} → 二维码拍码引导通知（不回落旧管线）")
                                            }
                                            else -> {
                                                CheckInGuidance.postFullScreen(
                                                    this,
                                                    DetectedCheckInNotice.unsupportedTitle(
                                                        DetectedCheckInNotice.QR_KIND_LABEL, matchedHint
                                                    ),
                                                    DetectedCheckInNotice.UNSUPPORTED_TEXT,
                                                    rollcallId
                                                )
                                                AppLogger.i(TAG, "tick#$tick auto=${autoResult.code()} → 本包不带二维码代提交，发通用强提醒（不回落旧管线）")
                                            }
                                        }
                                    }
                                    is AutoCheckInResult.Failed.SessionExpired -> {
                                        // L1 §2.2：自动链发现登录态失效 → 全屏提醒重连 + 停轮询
                                        CheckInGuidance.postFullScreen(
                                            this, "自动签到提交失败：畅课登录已失效", "请打开 App 重新连接畅课账号", rollcallId
                                        )
                                        AppLogger.w(TAG, "tick#$tick event=SELF_STOP reason=token_expired(auto)")
                                        stopSelf()
                                        return
                                    }
                                    is AutoCheckInResult.Skipped.SwitchOff,
                                    is AutoCheckInResult.Skipped.DebouncedBySession ->
                                        AppLogger.i(TAG, "tick#$tick auto=${autoResult.code()} → 静默回落旧管线")
                                    else -> {
                                        // 非静默 Skipped（蓝牙/无位置/多候选）与 Failed（超范围/被拒/网络）：
                                        // S2' 自动失败降级 → 全屏强通知（附原因），再回落旧管线跑 Mock 链。
                                        // [v148] v4 D1 文案语义（L1 §2.6，R1 #3）：Skipped=「未能自动签到」
                                        // （未尝试提交）、Failed=「自动签到提交失败」（提交了但失败）——两族不混用
                                        CheckInGuidance.postFullScreen(
                                            this,
                                            autoResult.notificationTitle(),
                                            "原因：${autoResult.notificationReason()}。点「进 App 手动处理」去签到",
                                            rollcallId
                                        )
                                        AppLogger.i(TAG, "tick#$tick auto=${autoResult.code()} → 全屏+回落旧管线")
                                    }
                                }
                            }
                            if (!handledByAuto) {
                                // [v135] 消费触发结果：后台命中签到会被管线拦截
                                // （AppInBackground，Android 14+ 限制 location 型 FGS
                                // 仅前台 eligible state 可启动），此时发引导通知代替硬启动
                                // [v148] v4 D1：courseHint 传匹配结果（匹配桥收益同步到旧管线）
                                val triggerResult = coordinator.onEvent(
                                    CheckInTriggerEvent(
                                        source = CheckInTriggerSource.Polling,
                                        timestamp = System.currentTimeMillis(),
                                        courseHint = matchedHint,
                                        rawText = "轮询发现 ${result.rollcalls.size} 个进行中签到",
                                        checkInId = rollcallId
                                    )
                                )
                                if (triggerResult is CheckInTriggerCoordinator.TriggerResult.AppInBackground) {
                                    CheckInGuidance.post(
                                        this,
                                        "检测到签到，但应用在后台无法自动切换虚拟定位",
                                        "点此打开 App，在「签到辅助」中手动触发"
                                    )
                                }
                            }
                        }
                        is TronClassPollResult.SessionExpired -> {
                            // [v178] 判定失效不立即停：先尝试自动重连，等到结果（构建层 S3b「轮询主路径」）。
                            // 成功就继续轮询，轮询器每拍都重新读凭据；没成功才发失效提醒，然后停。
                            // [v180] 自动重连换成真实现（构建层 S3c）。它自带 60 秒总超时，这一拍等到它出结果
                            val reconnected = runCatching { reconnector.reconnect() }
                                .onFailure { AppLogger.w(TAG, "tick#$tick event=RECONNECT action=error type=${it.javaClass.simpleName}") }
                                .getOrNull() is com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector.Outcome.Success
                            if (reconnected) {
                                AppLogger.i(TAG, "tick#$tick event=RECONNECT action=ok（继续轮询）")
                            } else {
                                AppLogger.w(TAG, "tick#$tick event=SELF_STOP reason=token_expired")
                                runCatching { expiryAlerter.notify(this) }
                                    .onFailure { AppLogger.w(TAG, "tick#$tick event=EXPIRY_REMIND action=error type=${it.javaClass.simpleName}") }
                                stopSelf()
                                return
                            }
                        }
                        else -> Unit // NoActiveCheckIn / NetworkError / ParseError：下个 tick 再试
                    }
                } else {
                    lastPollResult = null // 窗外不请求 → 保守 30s
                    // [v138] 窗外待命降频留痕（约每 5 分钟一条；首拍必留）
                    if (tick == 1 || tick % 10 == 1) {
                        AppLogger.i(TAG, "tick#$tick win=OUT(week=$week campus=$campus) code=IDLE")
                    }
                }
            } catch (t: Throwable) {
                lastPollResult = null // 异常拍判定不确定 → 保守 30s（L1 §2.7）
                AppLogger.e(TAG, "tick#$tick 轮询循环异常：${t.message}")
            }
            // [v148] v4 §2.7 自适应：上一拍存在未结束 rollcall → 15s，否则 30s
            delay(TronClassPoller.adaptiveTickMs(lastPollResult))
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "签到轮询（第二监听通道）",
                NotificationManager.IMPORTANCE_MIN
            ).apply { description = "课时有窗时轮询畅课签到状态的前台服务" }
        )
    }

    private fun buildNotification(text: String): Notification {
        return androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("课程表 · 签到轮询")
            .setContentText(text)
            .setOngoing(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_MIN)
            .build()
    }
}

/**
 * [v152] E3 最近发现的进行中签到轻量缓存条目（L1 §4 手动入口组数据源；文件级顶层类——
 * companion 内嵌类无法经外部类名引用。纯增量记录，不参与任何判定/分发——只供
 * CheckInAssistScreen「手动提交」入口组读取）。
 */
data class RecentRollcall(
    val rollcallId: String,
    val courseHint: String?,
    val kind: RollcallKind,
    val detectedAt: Long
)
