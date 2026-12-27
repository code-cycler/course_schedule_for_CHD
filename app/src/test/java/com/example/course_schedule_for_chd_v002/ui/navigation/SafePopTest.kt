package com.example.course_schedule_for_chd_v002.ui.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafePopTest {

    @Test
    fun `allows pop only when on expected route with previous entry`() {
        assertTrue(shouldSafePop(Screen.Exams.route, Screen.Exams.route, hasPreviousEntry = true))
        assertFalse(shouldSafePop(Screen.Schedule.route, Screen.Exams.route, hasPreviousEntry = true))
        assertFalse(shouldSafePop(Screen.Exams.route, Screen.Exams.route, hasPreviousEntry = false))
        assertFalse(shouldSafePop(null, Screen.Exams.route, hasPreviousEntry = true))
    }
}
