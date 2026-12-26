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
        assertEquals(3, ONBOARDING_PAGES.size)
        assertTrue(onboardingModeConfig(isReview = false).showSkipButton)
        assertFalse(onboardingModeConfig(isReview = true).showSkipButton)
        assertEquals("下一步", onboardingModeConfig(isReview = true).nextLabel)
        assertEquals("完成", onboardingModeConfig(isReview = true).finishLabel)
    }
}
