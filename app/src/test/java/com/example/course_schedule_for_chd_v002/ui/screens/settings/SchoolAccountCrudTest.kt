package com.example.course_schedule_for_chd_v002.ui.screens.settings

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import com.example.course_schedule_for_chd_v002.ui.screens.login.CredentialPrompt
import com.example.course_schedule_for_chd_v002.ui.screens.login.CredentialPromptController
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v209] 学校账号 CRUD 单测：遮蔽展示、直开修改框、彻底清除全部登录态与残留。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SchoolAccountCrudTest {

    @Test
    fun `maskAccountUsername hides middle digits safely`() {
        assertEquals("2023******56", maskAccountUsername("202312345656"))
        assertEquals("20***6", maskAccountUsername("202356"))
        assertEquals("1234", maskAccountUsername("1234"))
    }

    @Test
    fun `showInput opens dialog directly with prefilled username for editing`() = runTest {
        val enrollment = mockk<SilentReloginEnrollment>(relaxed = true)
        val controller = CredentialPromptController(
            enrollment = enrollment,
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            prefill = { "2023000001" }
        )

        controller.showInput()

        val state = controller.prompt.value
        assertTrue(state is CredentialPrompt.Input)
        assertEquals("2023000001", (state as CredentialPrompt.Input).username)
    }

    @Test
    fun `clearAccountCompletely wipes password, username, flags, login state, polling and tronclass`() = runTest {
        val loginFlow = mockk<CasLoginFlow>(relaxed = true)
        val credentialStore = mockk<CredentialStore>(relaxed = true)
        val prefs = mockk<UserPreferences>(relaxed = true)
        val logs = mutableListOf<String>()
        val enrollment = SilentReloginEnrollment(
            loginFlow = loginFlow,
            credentialStore = credentialStore,
            preferences = prefs,
            logger = { logs += it }
        )

        enrollment.clearAccountCompletely()

        coVerify(exactly = 1) { credentialStore.clearPassword() }
        coVerify(exactly = 1) { prefs.saveSilentReloginEnabled(false) }
        coVerify(exactly = 1) { prefs.saveSilentReloginSuspended(null) }
        coVerify(exactly = 1) { prefs.saveSilentReloginCoolUntil(0L) }
        coVerify(exactly = 1) { prefs.saveSilentReloginAsked(false) }
        coVerify(exactly = 1) { prefs.saveSilentReloginUsername("") }
        coVerify(exactly = 1) { prefs.saveSilentReloginStudentId(null) }
        coVerify(exactly = 1) { prefs.saveLoginState(false, "", "", "") }
        coVerify(exactly = 1) { prefs.savePollingEnabled(false) }
        coVerify(exactly = 1) { prefs.clearTronClassConnection() }
        assertTrue(logs.single().contains("已彻底清除学校账号"))
    }
}
