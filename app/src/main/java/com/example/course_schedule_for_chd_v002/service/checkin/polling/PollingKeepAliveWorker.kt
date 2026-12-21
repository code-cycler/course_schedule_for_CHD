package com.example.course_schedule_for_chd_v002.service.checkin.polling

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * [v138] C2 WorkManager 保活任务族（L1 §2.6）：
 * - 课前 10 分钟 OneTime「确保 PollingService 在位」（未运行则拉起，醒了链式自续下一个）
 * - 窗内/全天 15 分钟 Periodic 兜底（服务死了拉起）
 * - 每次唤醒留痕 TAG=KeepAlive（L1 §2.9，A6' 可验收）
 * - [v178] 课前预热先自检（构建层 S3b；契约层 §2.3「触发二」）：只在原本要拉起轮询的分支里做，
 *   窗外待命的唤醒不发请求。自检按结果分流，见 [PreClassSelfCheck]
 *
 * 已知限制（L1 风险节）：课中被杀的短窗口兜不住（WorkManager 15 分钟粒度）。
 */
class PollingKeepAliveWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.get()
        val prefs = koin.get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
        val repo = koin.get<com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository>()

        val enabled = prefs.pollingEnabled.first()
        val token = prefs.tronClassToken.first()
        if (!enabled || token.isNullOrBlank()) {
            AppLogger.i(TAG, "event=WAKE action=skip reason=${if (enabled) "no_token" else "disabled"}")
            return Result.success() // 周期任务保留（幂等），开关再开时自然恢复工作
        }

        val now = LocalDateTime.now()
        val semester = repo.getCurrentSemester()
        val courses = semester?.let {
            runCatching { repo.getLocalSchedule(it) }.getOrDefault(emptyList())
        } ?: emptyList()
        if (courses.isEmpty()) {
            AppLogger.i(TAG, "event=WAKE action=skip reason=no_schedule")
            return Result.success()
        }
        val week = prefs.getEffectiveCurrentWeekOnce()
        val campus = Campus.fromName(prefs.getCampusOnce())
        val classTimes = ClassWindowScheduler.classTimesFor(campus)
        val nowTime = now.toLocalTime()
        val todayDow = DayOfWeek.fromValue(now.dayOfWeek.value)
        val inWindow = ClassWindowScheduler.inAnyClassWindow(courses, week, todayDow, nowTime, classTimes)
        // 课前 10 分钟内即将进窗：今天的窗 start 落在 (now, now+10min] 即拉起（服务窗外待命，进窗即轮询）
        val startsSoon = ClassWindowScheduler.windowsForDay(courses, week, todayDow, classTimes)
            .any { it.start.isAfter(nowTime) && !it.start.isAfter(nowTime.plusMinutes(10)) }

        if (inWindow || startsSoon) {
            // [v178] 先自检再决定拉不拉起。失效且救不回、或域名查不到：不拉起，发失效提醒（同一次失效只提醒一次）
            val decision = runCatching {
                koin.get<PreClassSelfCheck>().run()
            }.getOrElse {
                AppLogger.w(TAG, "event=PRECHECK action=error type=${it.javaClass.simpleName}（按拉起处理）")
                PreClassSelfCheck.Decision.StartPolling
            }
            if (decision == PreClassSelfCheck.Decision.Remind) {
                runCatching { koin.get<com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter>().notify(applicationContext) }
                    .onFailure { AppLogger.w(TAG, "event=PRECHECK action=remind_failed type=${it.javaClass.simpleName}") }
                AppLogger.i(TAG, "event=WAKE action=remind_reconnect win=$inWindow soon=$startsSoon week=$week campus=$campus")
            } else {
                val started = runCatching { PollingService.start(applicationContext) }.isSuccess
                AppLogger.i(
                    TAG,
                    "event=WAKE action=${if (started) "ensure_service" else "start_failed"} win=$inWindow soon=$startsSoon week=$week campus=$campus"
                )
            }
        } else {
            AppLogger.i(TAG, "event=WAKE action=idle（窗外，无需服务）")
        }

        // 链式自续：排下一个「窗开始前 10 分钟」OneTime（取消旧的同名任务）
        PollingKeepAlive.scheduleNextOneTime(applicationContext, courses, week, campus)
        return Result.success()
    }

    companion object {
        private const val TAG = "KeepAlive"
    }
}

/**
 * [v138] C2 排程入口：轮询开关开 → Periodic 兜底 + 首个 OneTime；关 → 全取消。
 * 触发点：setPollingEnabled / disconnectTronClass / App 冷启动（幂等 UPDATE）。
 */
object PollingKeepAlive {

    private const val PERIODIC_NAME = "checkin_polling_keepalive_periodic"
    private const val ONETIME_NAME = "checkin_polling_keepalive_onetime"
    private const val TAG = "KeepAlive"
    private const val PRE_WAKE_MINUTES = 10L

    /** 开关开启时调用：15 分钟 Periodic + 需要课程数据后另行 scheduleNextOneTime（Worker 自续） */
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<PollingKeepAliveWorker>(15, TimeUnit.MINUTES).build()
        )
        // Periodic 醒来即会链式排 OneTime；这里先排一个立即 OneTime 触发首轮排程
        wm.enqueueUniqueWork(
            ONETIME_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PollingKeepAliveWorker>().build()
        )
        AppLogger.i(TAG, "event=SCHEDULE periodic=15min + onetime=now")
    }

    fun cancel(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_NAME)
        wm.cancelUniqueWork(ONETIME_NAME)
        AppLogger.i(TAG, "event=CANCEL")
    }

    /**
     * 排下一个「窗开始前 10 分钟」的 OneTime：扫今天剩余 + 未来 7 天的合并窗口，
     * 找第一个「**预热时刻（start−10min）还在未来**」的窗。找不到（7 天无课）不排——
     * Periodic 15 分钟兜底仍在。
     *
     * [v142] 修复自旋风暴：原候选条件只看 start>now，进预热区后 delay 钳 0 →
     * WorkManager 立即执行 → WAKE 再排 delay=0 → 每秒几十次循环（真机实测 5 小时
     * 20929 次 ensure_service 刷屏）。预热时刻已过的窗不再候选（服务已拉起，
     * Periodic 兜底够用），跳去排下一个窗。
     */
    fun scheduleNextOneTime(
        context: Context,
        courses: List<Course>,
        week: Int,
        campus: Campus
    ) {
        val start = nextSchedulableWindowStart(courses, week, campus, LocalDateTime.now())
            ?: run {
                AppLogger.i(TAG, "event=SCHEDULE_ONETIME action=skip reason=no_window_in_7d")
                return
            }
        val delay = Duration.between(LocalDateTime.now(), start.minusMinutes(PRE_WAKE_MINUTES))
        WorkManager.getInstance(context).enqueueUniqueWork(
            ONETIME_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PollingKeepAliveWorker>()
                .setInitialDelay(delay.toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("scheduled_for" to start.toString()))
                .build()
        )
        AppLogger.i(TAG, "event=SCHEDULE_ONETIME target=$start delayMin=${delay.toMinutes()}")
    }

    /**
     * [v142] 纯函数：未来 7 天内第一个「预热时刻 > now」的合并窗开始时刻。
     * 抽出便于 JVM 单测锚（防 delay=0 自旋回归）。
     */
    fun nextSchedulableWindowStart(
        courses: List<Course>,
        week: Int,
        campus: Campus,
        now: LocalDateTime
    ): LocalDateTime? {
        val classTimes = ClassWindowScheduler.classTimesFor(campus)
        for (dayOffset in 0..7L) {
            val day = now.plusDays(dayOffset)
            val dow = DayOfWeek.fromValue(day.dayOfWeek.value)
            val dayWeek = week // 近似：跨周边界由 Worker 醒来时现算 effectiveWeek 修正
            val candidate = ClassWindowScheduler.windowsForDay(courses, dayWeek, dow, classTimes)
                .map { LocalDateTime.of(day.toLocalDate(), it.start) }
                .firstOrNull { it.minusMinutes(PRE_WAKE_MINUTES).isAfter(now) }
            if (candidate != null) return candidate
        }
        return null
    }
}
