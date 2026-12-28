package com.example.course_schedule_for_chd_v002.domain.model

/**
 * [v197] 首次引导触发判定；[v201] 升级为动画版引导并支持按版本号对老用户重弹一次。
 *
 * 规则：
 * - 带通知目标页（如签到失效提醒）时一律跳过，通知目标页最优先；
 * - 已看过的引导版本低于当前版本时自动弹一次新版动画引导（覆盖老用户升级）；
 * - 否则仅在「无已保存学期且 isFirstLaunch == true」时弹出。
 */
object OnboardingTrigger {

    /** [v214] 引导版本：首版纯文字 1，五页动画版 2，加小组件 3，七页全链路与考试版升至 4 */
    const val CURRENT_ONBOARDING_VERSION = 4

    fun shouldShow(
        hasSavedSemesters: Boolean,
        isFirstLaunch: Boolean,
        hasTargetScreen: Boolean,
        seenVersion: Int = CURRENT_ONBOARDING_VERSION,
        currentVersion: Int = CURRENT_ONBOARDING_VERSION,
    ): Boolean {
        if (hasTargetScreen) return false
        if (seenVersion < currentVersion) return true
        return !hasSavedSemesters && isFirstLaunch
    }
}
