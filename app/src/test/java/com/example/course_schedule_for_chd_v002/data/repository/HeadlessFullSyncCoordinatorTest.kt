package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.LoginStateWriteBack
import com.example.course_schedule_for_chd_v002.domain.repository.HeadlessSyncResult
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HeadlessFullSyncCoordinatorTest {

    @Test
    fun `syncNow updates semester reconnects tronclass and triggers alarm hook`() = runTest {
        val repo = mockk<ICourseRepository>(relaxed = true)
        val prefs = mockk<UserPreferences>(relaxed = true)
        val writeBack = mockk<LoginStateWriteBack>(relaxed = true)
        var alarmRescheduled = false
        var tronCalled = false

        coEvery { repo.syncCurrentSemesterHeadless() } returns Result.success(
            HeadlessSyncResult(
                semester = "2026-2027-1",
                currentWeek = 18,
                courseCount = 12,
                classTableFetched = true,
                relogined = false
            )
        )
        coEvery { repo.getCurrentSemester() } returns "2026-2027-1"
        coEvery { prefs.getSilentReloginUsernameOnce() } returns "test_user"
        coEvery { prefs.getSilentReloginStudentIdOnce() } returns "10001"

        val coordinator = HeadlessFullSyncCoordinator(
            repository = repo,
            userPreferences = prefs,
            writeBack = writeBack,
            reconnectTronClass = {
                tronCalled = true
                TronClassReconnector.Outcome.Success
            },
            onScheduleUpdated = { alarmRescheduled = true },
            todayProvider = { LocalDate.of(2026, 12, 28) }
        )

        val outcome = coordinator.syncNow()
        assertTrue(outcome is HeadlessFullSyncCoordinator.Outcome.Success)
        val ok = outcome as HeadlessFullSyncCoordinator.Outcome.Success
        assertEquals(12, ok.courseCount)
        assertTrue(ok.tronClassConnected)
        assertTrue(tronCalled)
        assertTrue(alarmRescheduled)
        coVerify { prefs.saveCurrentSemester("2026-2027-1") }
        coVerify { prefs.saveCurrentWeek(18) }
        coVerify { writeBack.writeBack() }
    }

    @Test
    fun `captcha required returns webview fallback outcome`() = runTest {
        val repo = mockk<ICourseRepository>(relaxed = true)
        val prefs = mockk<UserPreferences>(relaxed = true)
        val writeBack = mockk<LoginStateWriteBack>(relaxed = true)

        coEvery { repo.syncCurrentSemesterHeadless() } returns Result.failure(
            SessionExpiredException(ReloginFailure.CAPTCHA_REQUIRED)
        )

        val coordinator = HeadlessFullSyncCoordinator(
            repository = repo,
            userPreferences = prefs,
            writeBack = writeBack,
            reconnectTronClass = { TronClassReconnector.Outcome.Success }
        )

        val outcome = coordinator.syncNow()
        assertTrue(outcome is HeadlessFullSyncCoordinator.Outcome.NeedWebViewFallback)
        assertEquals(
            ReloginFailure.CAPTCHA_REQUIRED,
            (outcome as HeadlessFullSyncCoordinator.Outcome.NeedWebViewFallback).reason
        )
    }
}
