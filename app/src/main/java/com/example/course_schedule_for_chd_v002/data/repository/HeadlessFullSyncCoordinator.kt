package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.exam.ExamStore
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.LoginStateWriteBack
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.inferCurrentSemester
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.isSemesterOutdated
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.semesterCode
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import java.time.LocalDate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * [v210] 纯接口全链路自动同步协调器（无需打开网页控件）。
 *
 * 串起：教务首页教学周 → 学生课表 + 班级课表合并入库 → 时间线（只升不降）→
 * 跨学期自动追加抓取 → 回写登录态 → 重排早课闹钟 → 自动连接畅课。
 *
 * 遇验证码、密码错、登录页改版时返回 [Outcome.NeedWebViewFallback]，由界面提供一键改用网页登录兜底。
 */
class HeadlessFullSyncCoordinator(
    private val repository: ICourseRepository,
    private val userPreferences: UserPreferences,
    private val writeBack: LoginStateWriteBack,
    private val reconnectTronClass: suspend () -> TronClassReconnector.Outcome,
    private val examStore: ExamStore? = null,
    private val onExamsUpdated: () -> Unit = {},
    private val onScheduleUpdated: () -> Unit = {},
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) }
) {
    private val mutex = Mutex()

    sealed interface Outcome {
        data class Success(
            val semester: String,
            val courseCount: Int,
            val classTableFetched: Boolean,
            val tronClassConnected: Boolean,
            val displaySemester: String,
            val examCount: Int = 0
        ) : Outcome

        data class NeedWebViewFallback(
            val reason: ReloginFailure,
            val userMessage: String
        ) : Outcome

        data class Failed(val userMessage: String) : Outcome
    }

    /** 是否正在执行全链路同步（避免按钮连点或后台并发重入） */
    suspend fun syncNow(): Outcome = mutex.withLock {
        val syncResult = repository.syncCurrentSemesterHeadless()
        val data = syncResult.getOrElse { error ->
            if (error is CancellationException) throw error
            return@withLock classifyError(error)
        }

        // 只升不降：与网页登录同步保持同一口径，不把当前学期打回旧学期
        val current = repository.getCurrentSemester()
        val rc = semesterCode(data.semester)
        val cc = current?.let { semesterCode(it) }
        val shouldWriteCurrent = when {
            current.isNullOrBlank() -> true
            rc == null || cc == null -> false
            else -> rc >= cc
        }
        if (shouldWriteCurrent) {
            userPreferences.saveCurrentSemester(data.semester)
            if (data.weekDetectedFromRemote) {
                val startDate = TimeUtils.calculateSemesterStartDate(data.currentWeek)
                userPreferences.saveCurrentWeek(data.currentWeek)
                userPreferences.saveSemesterStartDate(startDate)
                userPreferences.saveLastParsedWeek(data.currentWeek)
            }
        }
        userPreferences.saveLoginState(
            isLoggedIn = true,
            username = userPreferences.getSilentReloginUsernameOnce(),
            studentId = userPreferences.getSilentReloginStudentIdOnce(),
            studentName = ""
        )

        // 若教务首页学期落后于日期推断学期，顺手尝试追加抓新学期
        val today = todayProvider()
        val inferredSemester = inferCurrentSemester(today.year, today.monthValue, today.dayOfMonth)
        if (isSemesterOutdated(data.semester, inferredSemester)) {
            runCatching {
                val remoteId = repository.getRemoteSemesterOptions().getOrNull()
                    ?.firstOrNull { ScheduleHtmlParser.parseSemesterString(it.label) == inferredSemester }
                    ?.remoteId
                if (remoteId != null) {
                    val count = repository.fetchSpecifiedSemester(remoteId, inferredSemester).getOrDefault(0)
                    if (count > 0) {
                        val currentAfter = repository.getCurrentSemester()
                        val ci = currentAfter?.let { semesterCode(it) }
                        val ii = semesterCode(inferredSemester)
                        if (currentAfter.isNullOrBlank() || (ci != null && ii != null && ii > ci)) {
                            repository.promoteCurrentSemester(inferredSemester)
                        }
                    }
                }
            }
        }

        // 同步成功说明登录态有效，清理挂起标记并回写给网页控件备用
        runCatching { userPreferences.saveSilentReloginSuspended(null) }
        runCatching { writeBack.writeBack() }

        // 触发早课闹钟重排
        onScheduleUpdated()

        // [v211] 顺手自动抓取当前学期考试安排（保留手动添加的考试）
        var examCount = 0
        if (examStore != null) {
            repository.fetchRemoteExams(data.semester).onSuccess { parsed ->
                examStore.mergeEamsExams(parsed.exams)
                examCount = parsed.exams.size
                onExamsUpdated()
                logger("纯接口同步考试完成：已排考 ${parsed.exams.size} 场，未安排 ${parsed.unscheduledCount} 场")
            }.onFailure { e ->
                logger("纯接口同步考试跳过（${e.javaClass.simpleName}）")
            }
        }

        // 自动连接畅课（纯接口换票优先读内存 Cookie）
        val tronOk = try {
            reconnectTronClass() is TronClassReconnector.Outcome.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("全链路同步后自动连接畅课异常（${e.javaClass.simpleName}）")
            false
        }

        val displaySemester = repository.getCurrentSemester() ?: data.semester
        logger("纯接口全链路同步结束：学期=$displaySemester，课程=${data.courseCount}，考试=$examCount，畅课=$tronOk")
        Outcome.Success(
            semester = data.semester,
            courseCount = data.courseCount,
            classTableFetched = data.classTableFetched,
            tronClassConnected = tronOk,
            displaySemester = displaySemester,
            examCount = examCount
        )
    }

    private fun classifyError(error: Throwable): Outcome {
        if (error is SessionExpiredException) {
            val failure = error.failure
            return when (failure) {
                ReloginFailure.CAPTCHA_REQUIRED -> Outcome.NeedWebViewFallback(
                    failure, "学校要求输入验证码，请改用网页登录完成同步"
                )
                ReloginFailure.WRONG_PASSWORD -> Outcome.NeedWebViewFallback(
                    failure, "学校账号密码有误，请重新填写或改用网页登录"
                )
                ReloginFailure.PAGE_CHANGED -> Outcome.NeedWebViewFallback(
                    failure, "登录页格式有变化，请改用网页登录完成同步"
                )
                ReloginFailure.NOT_CONFIGURED -> Outcome.NeedWebViewFallback(
                    failure, "还没有保存学校账号，请先添加或用网页登录"
                )
                ReloginFailure.COOLING -> Outcome.Failed("刚刚尝试过自动登录，请稍候再试")
                ReloginFailure.NETWORK -> Outcome.Failed("网络暂时不通，请检查校园网或网络后重试")
                ReloginFailure.SUSPENDED, ReloginFailure.UNKNOWN -> Outcome.NeedWebViewFallback(
                    failure, "自动登录未能完成，可改用网页登录"
                )
            }
        }
        return Outcome.Failed(error.message ?: "同步失败，请稍后重试")
    }

    companion object {
        private const val TAG = "HeadlessFullSync"
    }
}
