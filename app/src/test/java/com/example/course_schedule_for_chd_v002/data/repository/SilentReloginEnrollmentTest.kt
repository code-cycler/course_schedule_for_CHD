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
 *
 * [v177] 另测三条清除路径里归采集管的两条（构建层 S3a「开关与清除」；契约层验收 A4）：
 * 关开关、换账号。第三条「重登判定密码错误」在协调器里，见 SilentReloginCoordinatorTest。
 * 还测保存成功时记下教务的内部学生编号、清挂起标记。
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
        coVerify(exactly = 0) { preferences.saveSilentReloginStudentId(any()) }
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

    // ================ [v177] 保存成功时记学生编号、清挂起标记 ================

    /** 假的教务内部学生编号：采集时记下的、这次网页登录取到的 */
    private val recordedStudentId = "2026001"
    private val currentStudentId = "2026002"

    /** 能取到教务内部学生编号的采集 */
    private fun enrollmentKnowing(studentId: String?) = SilentReloginEnrollment(
        loginFlow = loginFlow,
        credentialStore = credentialStore,
        preferences = preferences,
        studentIdProvider = { studentId },
        logger = { logs += it }
    )

    private fun loginSucceeds() {
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.Success
        coEvery { credentialStore.savePassword(PASSWORD) } just Runs
    }

    @Test
    fun `v177 saving records the student id the provider returns`() = runTest {
        loginSucceeds()

        val result = enrollmentKnowing(recordedStudentId).saveWithValidation(USERNAME, PASSWORD)

        assertEquals(SilentReloginEnrollment.SaveResult.Saved, result)
        coVerify(exactly = 1) { preferences.saveSilentReloginStudentId(recordedStudentId) }
    }

    @Test
    fun `v177 saving lifts the suspension so the banner goes away`() = runTest {
        loginSucceeds()

        enrollment.saveWithValidation(USERNAME, PASSWORD)

        coVerify(exactly = 1) { preferences.saveSilentReloginSuspended(null) }
    }

    @Test
    fun `v177 a student id that cannot be read or that throws still saves and records nothing`() = runTest {
        loginSucceeds()
        val providers: List<suspend () -> String?> = listOf(
            { null },
            { "" },
            { throw IllegalStateException("取不到 FAKE_STUDENT_0001") },
        )
        providers.forEachIndexed { index, provider ->
            val saving = SilentReloginEnrollment(
                loginFlow = loginFlow,
                credentialStore = credentialStore,
                preferences = preferences,
                studentIdProvider = provider,
                logger = { logs += it }
            )

            val result = saving.saveWithValidation(USERNAME, PASSWORD)

            assertEquals(SilentReloginEnrollment.SaveResult.Saved, result)
            // 每一轮都记了一次「空」：同一替身上按累计次数核对
            coVerify(exactly = index + 1) { preferences.saveSilentReloginStudentId(null) }
        }
        // 日志里只有结果分类与异常的类名
        logs.forEach { line ->
            assertFalse(line, line.contains(USERNAME))
            assertFalse(line, line.contains(PASSWORD))
        }
    }

    @Test
    fun `v177 a failed validation records no student id`() = runTest {
        coEvery { loginFlow.login(USERNAME, PASSWORD) } returns CasLoginOutcome.WrongPassword

        enrollmentKnowing(recordedStudentId).saveWithValidation(USERNAME, PASSWORD)

        nothingSaved()
    }

    // ================ [v177] 清除路径一：关开关 ================

    @Test
    fun `v177 switching off clears the cipher and the suspension mark and switches off`() = runTest {
        coEvery { credentialStore.clearPassword() } just Runs

        enrollment.disable()

        coVerify(exactly = 1) { credentialStore.clearPassword() }
        coVerify(exactly = 1) { preferences.saveSilentReloginSuspended(null) }
        coVerify(exactly = 1) { preferences.saveSilentReloginEnabled(false) }
    }

    @Test
    fun `v177 switching off keeps the asked flag and the username`() = runTest {
        coEvery { credentialStore.clearPassword() } just Runs

        enrollment.disable()

        coVerify(exactly = 0) { preferences.saveSilentReloginAsked(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginUsername(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginStudentId(any()) }
    }

    @Test
    fun `v177 switching off still lifts the suspension and switches off when the cipher cannot be cleared`() = runTest {
        coEvery { credentialStore.clearPassword() } throws CredentialStoreException()

        enrollment.disable()

        coVerify(exactly = 1) { preferences.saveSilentReloginSuspended(null) }
        coVerify(exactly = 1) { preferences.saveSilentReloginEnabled(false) }
    }

    @Test
    fun `v177 forgetting the password touches nothing but the cipher`() = runTest {
        coEvery { credentialStore.clearPassword() } just Runs

        enrollment.forgetPassword()

        coVerify(exactly = 1) { credentialStore.clearPassword() }
        coVerify(exactly = 0) { preferences.saveSilentReloginSuspended(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginAsked(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginUsername(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginStudentId(any()) }
    }

    @Test
    fun `v177 switching off never logs in`() = runTest {
        coEvery { credentialStore.clearPassword() } just Runs

        enrollment.disable()

        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    // ================ [v177] 清除路径三：换账号 ================

    @Test
    fun `v177 a different student id after a web login clears the old password and asks again`() = runTest {
        coEvery { credentialStore.clearPassword() } just Runs
        coEvery { preferences.getSilentReloginStudentIdOnce() } returns recordedStudentId

        val changed = enrollment.reconcileAccount(currentStudentId)

        assertTrue(changed)
        coVerify(exactly = 1) { credentialStore.clearPassword() }
        coVerify(exactly = 1) { preferences.saveSilentReloginEnabled(false) }
        coVerify(exactly = 1) { preferences.saveSilentReloginSuspended(null) }
        coVerify(exactly = 1) { preferences.saveSilentReloginAsked(false) }
        coVerify(exactly = 1) { preferences.saveSilentReloginUsername("") }
        coVerify(exactly = 1) { preferences.saveSilentReloginStudentId(null) }
    }

    @Test
    fun `v177 the same student id changes nothing`() = runTest {
        coEvery { preferences.getSilentReloginStudentIdOnce() } returns recordedStudentId

        val changed = enrollment.reconcileAccount(recordedStudentId)

        assertFalse(changed)
        coVerify(exactly = 0) { credentialStore.clearPassword() }
        coVerify(exactly = 0) { preferences.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginAsked(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginUsername(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginStudentId(any()) }
    }

    @Test
    fun `v177 nothing is compared when either student id is missing`() = runTest {
        val cases = listOf(
            "" to currentStudentId,
            "   " to currentStudentId,
            recordedStudentId to null,
            recordedStudentId to "",
            recordedStudentId to "   ",
        )
        for ((recorded, current) in cases) {
            coEvery { preferences.getSilentReloginStudentIdOnce() } returns recorded

            assertFalse("记下的是「$recorded」，这次是「$current」", enrollment.reconcileAccount(current))
        }
        coVerify(exactly = 0) { credentialStore.clearPassword() }
        coVerify(exactly = 0) { preferences.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { preferences.saveSilentReloginAsked(any()) }
    }

    @Test
    fun `v177 an account change still switches off when the old password cannot be cleared`() = runTest {
        coEvery { preferences.getSilentReloginStudentIdOnce() } returns recordedStudentId
        coEvery { credentialStore.clearPassword() } throws CredentialStoreException()

        val changed = enrollment.reconcileAccount(currentStudentId)

        assertTrue(changed)
        coVerify(exactly = 1) { preferences.saveSilentReloginEnabled(false) }
        coVerify(exactly = 1) { preferences.saveSilentReloginAsked(false) }
    }

    @Test
    fun `v177 an account change never logs in`() = runTest {
        coEvery { preferences.getSilentReloginStudentIdOnce() } returns recordedStudentId
        coEvery { credentialStore.clearPassword() } just Runs

        enrollment.reconcileAccount(currentStudentId)

        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `v177 logs of the clear paths carry no account data`() = runTest {
        coEvery { credentialStore.clearPassword() } throws CredentialStoreException()
        coEvery { preferences.getSilentReloginStudentIdOnce() } returns recordedStudentId

        enrollment.disable()
        enrollment.forgetPassword()
        enrollment.reconcileAccount(currentStudentId)
        enrollment.reconcileAccount(recordedStudentId)

        assertTrue(logs.isNotEmpty())
        logs.forEach { line ->
            assertFalse(line, line.contains(USERNAME))
            assertFalse(line, line.contains(PASSWORD))
            assertFalse(line, line.contains(recordedStudentId))
            assertFalse(line, line.contains(currentStudentId))
        }
    }
}
