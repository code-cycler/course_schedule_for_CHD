package com.example.course_schedule_for_chd_v002.domain.model

/**
 * [v197] 首次引导触发判定（dual-table-drawer-onboarding 契约层 §2.8，构建层 S4）
 *
 * 三个条件同时成立才进引导页：
 * - 本机没有任何已保存的学期（老用户升级不会被引导打断）；
 * - 引导没有被看过（复用偏好里既有的首次启动标记）；
 * - 这次启动没有带通知的目标页（通知目标页优先）。
 */
object OnboardingTrigger {

    fun shouldShow(
        hasSavedSemesters: Boolean,
        isFirstLaunch: Boolean,
        hasTargetScreen: Boolean,
    ): Boolean = !hasSavedSemesters && isFirstLaunch && !hasTargetScreen
}
