package com.example.course_schedule_for_chd_v002.service.checkin

import android.app.Notification
import android.content.pm.ApplicationInfo
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * [v114] 畅课签到通知监听服务（阶段二）
 *
 * 监听系统通知，识别来自畅课（TronClass）的签到通知（包名 + 关键字），
 * 命中后委托 [CheckInTriggerCoordinator] 触发虚拟定位。
 *
 * - 需用户在「设置 → 通知 → 通知使用权」中授权本应用。
 * - 签到关键字可配置（DataStore，设置页可编辑），默认「签到/考勤/点名」。
 * - debug 构建额外放行 `com.android.shell`（adb 测试通知来源包），便于无真实签到时测试。
 * - 15s 内重复触发会被防抖跳过（避免同一条通知更新导致的重复触发）；
 *   真正的连续新签到通知间隔通常 > 15s，仍会按设计重新触发。
 */
class CheckInNotificationListener : NotificationListenerService(), KoinComponent {

    private val triggerCoordinator: CheckInTriggerCoordinator by inject()
    private val userPreferences: UserPreferences by inject()
    private val courseRepository: com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository by inject()
    private val nlsHealth: NlsHealthMonitor by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 是否 debug 构建（放行 adb shell 测试通知，便于无真实签到时端到端测试） */
    private val isDebuggable: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onListenerConnected() {
        super.onListenerConnected()
        // [v126] 连接即心跳（必写）
        scope.launch { nlsHealth.onListenerConnected() }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName
        // [v126] 畅课通知原文记录（全量，含未命中关键字；假设 A 校准的手机端取证主入口）
        if (pkg == CheckInNotificationMatcher.TRONCLASS_PACKAGE) {
            val extras = notification.extras
            scope.launch {
                userPreferences.appendTronClassNotification(
                    com.example.course_schedule_for_chd_v002.util.TronClassNotificationRecord(
                        channelId = notification.channelId,
                        title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
                        timestamp = sbn.postTime
                    )
                )
                nlsHealth.onNotificationPosted()
            }
        }
        // 廉价包名预检（不挂起）：非目标包直接忽略。
        // [v126] 正式版自测通知白名单：本包名 + 私有 extras 标记双条件（走真实匹配→触发管线，不绕过环节）
        val isSelfTest = CheckInNotificationMatcher.isSelfTestNotification(
            pkg, packageName,
            notification.extras?.getBoolean(CheckInNotificationMatcher.TEST_EXTRA_KEY) == true
        )
        if (!CheckInNotificationMatcher.isTargetPackage(pkg, isDebuggable) && !isSelfTest) return

        // [v126] 自测探针：Listener 收到自测通知即刷新（NLS 绑定验证按钮轮询此时间戳）
        if (isSelfTest) {
            com.example.course_schedule_for_chd_v002.service.checkin.CheckInTestTools.lastSelfTestReceivedAt =
                System.currentTimeMillis()
        }

        AppLogger.d(TAG, "[v126] 收到目标通知: pkg=$pkg, selfTest=$isSelfTest")
        val content = extractContent(notification)
        scope.launch {
            val keywords = userPreferences.getCheckInKeywordsOnce()
            if (!CheckInNotificationMatcher.matchesKeywords(content, keywords)) {
                // 记录非签到的畅课通知原文，便于开学收到真实签到通知后校准关键字
                AppLogger.d(TAG, "[v114] 畅课通知(非签到关键字)，忽略。原文: $content")
                return@launch
            }
            // [v126] 构造触发事件（source=Notification，courseHint 通知子串提取，去重由管线内会话级 Deduper 接管）
            val event = CheckInTriggerEvent(
                source = CheckInTriggerSource.Notification,
                courseHint = extractCourseHint(content),
                rawText = content
            )
            AppLogger.i(TAG, "[v126] 识别到签到通知（courseHint=${event.courseHint}）: $content")
            handleTrigger(event)
        }
    }

    /** [v126] 通知文本与当前学期课表课程名子串匹配提取 courseHint；学期未设置返回 null（由管线推断兜底） */
    private suspend fun extractCourseHint(content: String): String? {
        return try {
            val semester = courseRepository.getCurrentSemester() ?: return null
            CourseHintExtractor.extract(content, courseRepository.getCourseRoomUnion(semester).keys)
        } catch (e: Exception) {
            AppLogger.w(TAG, "[v126] courseHint 提取失败: ${e.message}")
            null
        }
    }

    /** 提取通知的标题 + 正文 + 大文本，拼成一段用于关键字匹配 */
    private fun extractContent(notification: Notification): String {
        val extras = notification.extras ?: return ""
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        return "$title $text $bigText"
    }

    private suspend fun handleTrigger(event: CheckInTriggerEvent) {
        // [v140] C5 NLS 让位判定（L1 §2.8 grill Q8）：自动签到开关开 + 轮询开 + 心跳健康
        // （90s 内有拍点，与页内停滞警示同阈值）→ 通知通道让位轮询主通道（零打扰只留痕，
        // 提醒由轮询链的引擎结果负责）；否则 NLS 自动回位全屏强通知。
        val yieldToPolling = userPreferences.autoSubmitEnabled.firstOrNull() == true &&
            userPreferences.pollingEnabled.firstOrNull() == true &&
            (System.currentTimeMillis() - (userPreferences.getPollingHeartbeatOnce() ?: 0L)) <= 90_000L
        when (val result = triggerCoordinator.onEvent(event)) {
            is CheckInTriggerCoordinator.TriggerResult.MockStarted -> {
                // Mock 服务自身已显示持久通知，此处无需额外通知
                AppLogger.i(TAG, "[v114] 已由签到通知触发 Mock: ${result.locationName}")
            }
            is CheckInTriggerCoordinator.TriggerResult.AppInBackground ->
                // [v135→v140] 后台命中：让位期零打扰；否则升级全屏强通知（息屏点亮，进 App 手动处理）
                postAlert(
                    "检测到签到，但应用在后台无法自动切换虚拟定位",
                    "点此打开 App，在「签到辅助」中手动触发",
                    yieldToPolling
                )
            is CheckInTriggerCoordinator.TriggerResult.NoLocation ->
                postAlert("检测到签到，但还没有签到位置", "打开 App，在「签到辅助」中添加一个位置", yieldToPolling)
            is CheckInTriggerCoordinator.TriggerResult.PermissionMissing ->
                postAlert("检测到签到，但无法切换虚拟定位", result.reason, yieldToPolling)
            is CheckInTriggerCoordinator.TriggerResult.NeedsManualSelection ->
                postAlert("检测到签到，有多个候选位置", "打开 App，在「签到辅助」中选择要使用的位置", yieldToPolling)
            is CheckInTriggerCoordinator.TriggerResult.DebouncedBySession -> {
                // 会话级去重命中：同一签到近期已响应过，静默跳过不打扰
                AppLogger.d(TAG, "[v126] 会话级去重命中，跳过本次触发")
            }
        }
    }

    /** [v140] C5 分层提醒：让位→只留痕；未让位→全屏强通知（降级自动回退横幅） */
    private suspend fun postAlert(title: String, text: String, yieldToPolling: Boolean) {
        if (yieldToPolling) {
            AppLogger.i(TAG, "[v140] NLS 命中让位轮询主通道（零打扰），提醒由引擎结果链负责: $title")
            return
        }
        AppLogger.i(TAG, "[v140] NLS 未让位→全屏强通知: $title")
        withContext(Dispatchers.Main) {
            CheckInGuidance.postFullScreen(this@CheckInNotificationListener, title, text)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    companion object {
        private const val TAG = "CheckInNotifListener"
        // [v126] 15s 纯时间防抖已由管线内会话级 CheckInDeduper（课程名/签到 ID + 2 分钟窗）取代
        // [v135] 引导通知渠道/ID 移至 CheckInGuidance 统一管理
    }
}
