package com.example.course_schedule_for_chd_v002.service.checkin

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.repository.ICheckInLocationRepository
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.service.checkin.auto.locationMatchBasis
import com.example.course_schedule_for_chd_v002.service.mocklocation.LocationSelection
import com.example.course_schedule_for_chd_v002.service.mocklocation.MockLocationController
import com.example.course_schedule_for_chd_v002.util.AppForegroundTracker
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import java.time.LocalTime

/**
 * [v114] 签到触发协调器（阶段二）
 *
 * 把「权限门禁 → 选位置 → 启动 Mock 定位 → 可选打开畅课」的触发逻辑从 ViewModel 抽出，
 * 供两条路径复用：
 * - UI 路径：CheckInAssistViewModel 的模拟触发按钮 / 手动选位置
 * - 后台路径：[CheckInNotificationListener] 监听真实畅课签到通知
 *
 * 不持有 UiState，返回 [TriggerResult] 由调用方映射到 UI 或通知。
 */
class CheckInTriggerCoordinator(
    private val app: Application,
    private val locationRepository: ICheckInLocationRepository,
    private val userPreferences: UserPreferences,
    private val courseRepository: ICourseRepository
) {

    sealed class TriggerResult {
        /** 已启动 Mock 定位 */
        data class MockStarted(
            val locationName: String,
            val durationMin: Int,
            val autoOpenedChaoqing: Boolean
        ) : TriggerResult()

        /** 没有保存的签到位置 */
        object NoLocation : TriggerResult()

        /** 前置权限缺失（模拟定位应用未设置 / 定位权限缺失） */
        data class PermissionMissing(val reason: String) : TriggerResult()

        /** 多个候选位置，需用户手动选择 */
        data class NeedsManualSelection(val candidates: List<CheckInLocation>) : TriggerResult()

        /** [v126] 会话级去重命中：同一签到（同课程/同 ID）近期已响应过，本次跳过 */
        object DebouncedBySession : TriggerResult()

        /**
         * [v135] app 在后台，未启动虚拟定位（Android 14+ 限制 location 型前台服务
         * 仅前台 eligible state 可启动，后台硬启动会被系统拒绝并崩进程）。
         * 调用方应发引导通知让用户进 App 手动触发。
         */
        object AppInBackground : TriggerResult()
    }

    /** 主入口：权限门禁 → 选位置 → 启动 Mock。供 UI 与后台服务复用（= 手动触发事件，不走去重）。 */
    suspend fun trigger(): TriggerResult =
        onEvent(CheckInTriggerEvent(source = CheckInTriggerSource.Manual))

    /**
     * [v139] C4 位置闸解析（courseHint 补全 + 位置匹配 + 匹配依据），旧管线 ⑤ 段与
     * AutoCheckInEngine 位置闸共用此单源。返回补全后的课程提示与匹配结果。
     */
    data class LocationResolutionOutcome(
        val courseHint: String?,
        val selection: LocationSelection.Result,
        val matchBasis: String
    )

    suspend fun resolveLocationFor(rawCourseHint: String?): LocationResolutionOutcome {
        val course = computeCurrentCourse()
        val effectiveHint = rawCourseHint?.takeIf { it.isNotBlank() } ?: course?.name
        val locations = locationRepository.getAll()
        val semester = courseRepository.getCurrentSemester()
        val fallbackRooms = if (effectiveHint != null && semester != null) {
            courseRepository.getCourseRoomUnion(semester)[effectiveHint] ?: emptySet()
        } else emptySet()
        val activeRooms = course?.rooms ?: emptySet()
        val remembered = effectiveHint?.let { userPreferences.getRememberedLocationId(it) }
        // [v148] v4 D1 位置闸留痕加密度（R1 教训：只有 SKIP_AMBIGUOUS(n=3) 一行、断点定位
        // 靠事后拉库推测）：输入三级（hint/节次推断/终值）+ 两级命中数与位置名 + 终态——
        // 任何点名场景可从日志回答链路全貌（grill W01 Q10 验收口径）
        val traced = LocationSelection.selectTraced(locations, effectiveHint, activeRooms, fallbackRooms, remembered)
        val selection = traced.result
        AppLogger.i(
            TAG,
            "[v148] 位置闸输入: hint=${rawCourseHint ?: "无"} 节次推断=${course?.name ?: "无"} effectiveHint=${effectiveHint ?: "无"}"
        )
        AppLogger.i(
            TAG,
            "[v148] 位置闸匹配: 教室级=${traced.roomTierHits.size}个${traced.roomTierHits} " +
                "课程级=${traced.courseTierHits.size}个${traced.courseTierHits} " +
                // [v150] 多候选自动选留痕（ADR-0012）：Auto 带 N 候选时终态显式标注，错配可追溯
                "终态=${(selection as? LocationSelection.Result.Auto)?.let {
                    if (it.chosenFromCandidates > 1) "Auto(${it.chosenFromCandidates}候选按优先级自动选用『${it.location.name}』)"
                    else "Auto"
                } ?: selection::class.simpleName}"
        )
        // [v144] 匹配教室集合单源：选择与依据推导用同一份归一化结果（教室优先两级匹配口径一致）
        val matchRooms = (if (activeRooms.isNotEmpty()) activeRooms else fallbackRooms)
            .map { LocationSelection.normalizeRoom(it) }
            .filter { it.isNotEmpty() }
            .toSet()
        val basis = (selection as? LocationSelection.Result.Auto)?.let {
            val b = locationMatchBasis(locations, it.location, effectiveHint, remembered, matchRooms)
            // [v150] 多候选自动选（ADR-0012）：提交成功通知的匹配依据带上候选数，签错位置事后可查
            if (it.chosenFromCandidates > 1) "$b（${it.chosenFromCandidates}个候选按优先级自动选用）" else b
        } ?: ""
        return LocationResolutionOutcome(effectiveHint, selection, basis)
    }

    /**
     * [v126] 管线主入口（ADR-0006）：收事件 → courseHint 补全 → 会话级去重 → 响应动作序列。
     * Manual 源跳过去重（用户主动动作）；去重只针对 Notification / Polling / ReservedAuto。
     */
    suspend fun onEvent(rawEvent: CheckInTriggerEvent): TriggerResult {
        // ① courseHint 补全：事件未携带（通知不含课程名/未提取到）→ 用当前时段课推断（grill W01 Q2 兜底）
        val course = computeCurrentCourse()
        val effectiveHint = rawEvent.courseHint?.takeIf { it.isNotBlank() } ?: course?.name
        val event = if (effectiveHint != rawEvent.courseHint) rawEvent.copy(courseHint = effectiveHint) else rawEvent

        // ② 会话级去重（替换 v114 的 15s 纯时间防抖）
        if (event.source != CheckInTriggerSource.Manual && CheckInDeduper.shouldSuppress(event)) {
            return TriggerResult.DebouncedBySession
        }

        // ③ [v135] 前后台预判：Android 14+ 要求 location 型 FGS 启动时 app 处于前台
        //    eligible state；NLS/轮询把进程从后台拉起时无 Activity，权限门禁的静态
        //    checkSelfPermission 反映不了 while-in-use 限制，硬启动必被系统拒绝。
        //    Manual 源来自 UI（必然前台），豁免。
        if (event.source != CheckInTriggerSource.Manual && !AppForegroundTracker.isAppInForeground) {
            AppLogger.w(TAG, "[v135] app 在后台，不启动 location 型前台服务，交由调用方发引导通知")
            return TriggerResult.AppInBackground
        }

        // ④ 权限门禁
        checkPrerequisites()?.let { return it }

        // ⑤ 选位置 + 启动（[v139] 与 AutoCheckInEngine 位置闸共用 resolveLocationFor 单源）
        return when (val sel = resolveLocationFor(effectiveHint).selection) {
            is LocationSelection.Result.Empty -> TriggerResult.NoLocation
            is LocationSelection.Result.Auto -> startMock(sel.location)
            is LocationSelection.Result.NeedManual -> TriggerResult.NeedsManualSelection(sel.candidates)
        }
    }

    /** 用户手动选定某位置后启动（记忆该选择 + 启动 Mock）。
     *  [v135] 补权限门禁：此前直接 startMock 绕过检查，权限缺失时异常全靠服务端兜底 */
    suspend fun startForLocation(location: CheckInLocation): TriggerResult {
        checkPrerequisites()?.let { return it }
        val course = computeCurrentCourse()
        course?.let { userPreferences.rememberLocation(it.name, location.id) }
        return startMock(location)
    }

    /** [v135] 权限门禁（onEvent 与 startForLocation 共用）：模拟位置应用已设 + 精确定位已授 */
    private fun checkPrerequisites(): TriggerResult.PermissionMissing? {
        if (!MockLocationController.isMockLocationAppEnabled(app)) {
            return TriggerResult.PermissionMissing("请先在「开发者选项 → 模拟位置信息应用」中选择本应用")
        }
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return TriggerResult.PermissionMissing("请授予定位权限")
        }
        return null
    }

    private suspend fun startMock(location: CheckInLocation): TriggerResult {
        val settings = userPreferences.getCheckInAssistSettingsOnce()
        MockLocationController.start(app, location, settings.mockDurationMinutes)
        val autoOpened = settings.autoOpenChaoqing && openChaoqing()
        AppLogger.i(
            TAG,
            "[v114] 触发 Mock: ${location.name}, ${settings.mockDurationMinutes}分钟, 自动开畅课=$autoOpened"
        )
        return TriggerResult.MockStarted(location.name, settings.mockDurationMinutes, autoOpened)
    }

    /** 启动畅课（TronClass）；返回是否成功拉起 */
    private fun openChaoqing(): Boolean {
        val intent = app.packageManager.getLaunchIntentForPackage(CheckInNotificationMatcher.TRONCLASS_PACKAGE)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { app.startActivity(intent) }.isSuccess
    }

    /** 计算当前正在上的课程（用于位置自动匹配） */
    private suspend fun computeCurrentCourse(): Course? {
        return try {
            val semester = courseRepository.getCurrentSemester() ?: return null
            val week = userPreferences.getCurrentWeekOnce()
            val todayDow = TimeUtils.getTodayDayOfWeek()
            val campus = Campus.fromName(userPreferences.getCampusOnce())
            val classTimes = CalendarSyncService.getClassTimes(campus)
            val now = LocalTime.now()

            courseRepository.getLocalSchedule(semester).firstOrNull { c ->
                c.dayOfWeek == todayDow &&
                    c.isWeekInRange(week) &&
                    isInClassNow(c.startNode, c.endNode, classTimes, now)
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "[v114] 计算当前课程失败: ${e.message}")
            null
        }
    }

    private fun isInClassNow(
        startNode: Int,
        endNode: Int,
        classTimes: Map<Int, Pair<String, String>>,
        now: LocalTime
    ): Boolean {
        val startStr = classTimes[startNode]?.first ?: return false
        val endStr = classTimes[endNode]?.second ?: return false
        val s = LocalTime.parse(startStr)
        val e = LocalTime.parse(endStr)
        // 含下课前 10 分钟缓冲，仍视为在上课
        return !now.isBefore(s) && now.isBefore(e.plusMinutes(10))
    }

    companion object {
        private const val TAG = "CheckInTrigger"
    }
}
