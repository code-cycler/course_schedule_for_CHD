package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStoreException
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v162] 采集流程单元测试（构建层 S1 乙；契约层 §2.1「采集与同意」第 4 至 7 条）
 *
 * 校验通过才保存密码、打开开关、记「已问」；任何一种没通过都不保存、不开启、不记。
 * 测试数据全是假的。
 */
class SilentReloginEnrollmentTest {

    private companion object {
        const val USERNAME = "FAKE_STUDENT_0001"
        const val PASSWORD = "FAKE_PLAIN_PASSWORD_XYZ"
    }

    private val loginFlow = mockk<CasLoginFlow>()
    private val credentialStore = mockk<CredentialStore>()
    private val preferences = mockk<UserPreferences>(relaxed = true)
    private val logs = mutableListOf<String>()
    private val enrollment = SilentReloginEnrollment(
        loginFlow = loginFlow,
        credentialStore = credentialStore,
        preferences = preferences,
        logger = { logs += it }
    )

    private fun nothingSaved() {
        coVerify(exactly = 0) { credentialStore.savePassword(any()) }
        coVerify(exactly = 0) { credentialStore.clearPassword() }
        coVerify(exactly = 0) { preferences.saveSilentReloginUsername(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginAsked(any()) }
    }

    @Test
    fun `saves the password and switches on only after the login check passes`() = runTest {
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.Success
        coEvery { credentialStore.savePassword(PASSWORD) } just Runs

        val result = enrollment.saveWithValidation(USERNAME, PASSWORD)

        assertEquals(SilentReloginEnrollment.SaveResult.Saved, result)
        coVerify(exactly = 1) { credentialStore.savePassword(PASSWORD) }
        coVerify(exactly = 1) { preferences.saveSilentReloginUsername(USERNAME) }
        coVerify(exactly = 1) { preferences.saveSilentReloginEnabled(true) }
        coVerify(exactly = 1) { preferences.saveSilentReloginAsked(true) }
    }

    @Test
    fun `wrong password saves nothing and does not mark asked`() = runTest {
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.WrongPassword

        val result = enrollment.saveWithValidation(USERNAME, PASSWORD)

        assertEquals(SilentReloginEnrollment.SaveResult.WrongPassword, result)
        nothingSaved()
    }

    @Test
    fun `every other unverified outcome saves nothing and reports which step failed`() = runTest {
        val outcomes = listOf(
            CasLoginOutcome.CaptchaRequired,
            CasLoginOutcome.PageChanged,
            CasLoginOutcome.Network,
            CasLoginOutcome.Unknown
        )
        for (outcome in outcomes) {
            coEvery { loginFlow.login(USERNAME, PASSWORD) } returns outcome

            val result = enrollment.saveWithValidation(USERNAME, PASSWORD)

            assertEquals(SilentReloginEnrollment.SaveResult.NotVerified(outcome), result)
        }
        nothingSaved()
    }

    @Test
    fun `keystore failure on save reports SaveFailed and switches nothing on`() = runTest {
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.Success
        coEvery { credentialStore.savePassword(PASSWORD) } throws CredentialStoreException()

        val result = enrollment.saveWithValidation(USERNAME, PASSWORD)

        assertEquals(SilentReloginEnrollment.SaveResult.SaveFailed, result)
        coVerify(exactly = 0) { preferences.saveSilentReloginUsername(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginAsked(any()) }
    }

    @Test
    fun `decline marks asked and touches nothing else`() = runTest {
        enrollment.decline()

        coVerify(exactly = 1) { preferences.saveSilentReloginAsked(true) }
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
        coVerify(exactly = 0) { credentialStore.savePassword(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginEnabled(any()) }
    }

    @Test
    fun `logs only the result class and never the account or password`() = runTest {
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.CaptchaRequired
        enrollment.saveWithValidation(USERNAME, PASSWORD)
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.WrongPassword
        enrollment.saveWithValidation(USERNAME, PASSWORD)

        assertEquals(listOf("采集校验结果：NotVerified", "采集校验结果：WrongPassword"), logs)
        logs.forEach { line ->
            assertFalse(line.contains(USERNAME))
            assertFalse(line.contains(PASSWORD))
        }
    }

    @Test
    fun `save result names never carry account data`() = runTest {
        val results = listOf(
            SilentReloginEnrollment.SaveResult.Saved,
            SilentReloginEnrollment.SaveResult.WrongPassword,
            SilentReloginEnrollment.SaveResult.NotVerified(CasLoginOutcome.Network),
            SilentReloginEnrollment.SaveResult.SaveFailed
        )
        results.forEach { result ->
            assertFalse(result.toString().contains(USERNAME))
            assertFalse(result.toString().contains(PASSWORD))
        }
        assertTrue(SilentReloginEnrollment.SaveResult.Saved.toString() == "Saved")
    }
}
