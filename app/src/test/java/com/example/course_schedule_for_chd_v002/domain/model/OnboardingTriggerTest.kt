package com.example.course_schedule_for_chd_v002.domain.model

import com.example.course_schedule_for_chd_v002.ui.screens.onboarding.ONBOARDING_PAGES
import com.example.course_schedule_for_chd_v002.ui.screens.onboarding.onboardingModeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v197] 首次引导触发条件真值表（8 种组合全覆盖，dual-table-drawer-onboarding 构建层 S4）
 */
class OnboardingTriggerTest {

    @Test
    fun `no semesters, first launch, no target screen shows onboarding`() {
        assertTrue(OnboardingTrigger.shouldShow(hasSavedSemesters = false, isFirstLaunch = true, hasTargetScreen = false))
    }

    @Test
    fun `no semesters, first launch, has target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = false, isFirstLaunch = true, hasTargetScreen = true))
    }

    @Test
    fun `no semesters, already seen, no target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = false, isFirstLaunch = false, hasTargetScreen = false))
    }

    @Test
    fun `no semesters, already seen, has target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = false, isFirstLaunch = false, hasTargetScreen = true))
    }

    @Test
    fun `has semesters, first launch, no target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = true, isFirstLaunch = true, hasTargetScreen = false))
    }

    @Test
    fun `has semesters, first launch, has target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = true, isFirstLaunch = true, hasTargetScreen = true))
    }

    @Test
    fun `has semesters, already seen, no target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = true, isFirstLaunch = false, hasTargetScreen = false))
    }

    @Test
    fun `has semesters, already seen, has target screen skips onboarding`() {
        assertFalse(OnboardingTrigger.shouldShow(hasSavedSemesters = true, isFirstLaunch = false, hasTargetScreen = true))
    }

    @Test
    fun `first launch shows skip button while review mode hides skip button`() {
        assertEquals(6, ONBOARDING_PAGES.size)
        assertEquals("桌面显示课程小组件", ONBOARDING_PAGES.last().title)
        assertEquals(3, OnboardingTrigger.CURRENT_ONBOARDING_VERSION)
        assertTrue(onboardingModeConfig(isReview = false).showSkipButton)
        assertFalse(onboardingModeConfig(isReview = true).showSkipButton)
        assertEquals("下一步", onboardingModeConfig(isReview = true).nextLabel)
        assertEquals("完成", onboardingModeConfig(isReview = true).finishLabel)
    }

    @Test
    fun `seen version 2 triggers onboarding once after upgrade to version 3`() {
        assertTrue(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = true,
                isFirstLaunch = false,
                hasTargetScreen = false,
                seenVersion = 2,
                currentVersion = OnboardingTrigger.CURRENT_ONBOARDING_VERSION,
            )
        )
        assertFalse(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = true,
                isFirstLaunch = false,
                hasTargetScreen = false,
                seenVersion = 3,
                currentVersion = OnboardingTrigger.CURRENT_ONBOARDING_VERSION,
            )
        )
    }

    @Test
    fun `older seen version triggers animated onboarding once for existing users`() {
        assertTrue(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = true,
                isFirstLaunch = false,
                hasTargetScreen = false,
                seenVersion = 0,
                currentVersion = 2,
            )
        )
        assertTrue(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = true,
                isFirstLaunch = false,
                hasTargetScreen = false,
                seenVersion = 1,
                currentVersion = 2,
            )
        )
    }

    @Test
    fun `target screen still beats version upgrade onboarding`() {
        assertFalse(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = true,
                isFirstLaunch = false,
                hasTargetScreen = true,
                seenVersion = 0,
                currentVersion = 2,
            )
        )
    }

    @Test
    fun `seen current version respects saved semesters and first launch flag`() {
        assertFalse(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = true,
                isFirstLaunch = false,
                hasTargetScreen = false,
                seenVersion = 2,
                currentVersion = 2,
            )
        )
        assertTrue(
            OnboardingTrigger.shouldShow(
                hasSavedSemesters = false,
                isFirstLaunch = true,
                hasTargetScreen = false,
                seenVersion = 2,
                currentVersion = 2,
            )
        )
    }
}
