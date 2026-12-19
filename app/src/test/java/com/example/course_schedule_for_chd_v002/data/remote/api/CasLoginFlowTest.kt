package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.data.remote.dto.CasLoginPage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v162] 登录流程单元测试（构建层 S1 乙）：预判 → 取登录页 → 加密 → 提交 → 教务确认
 * [v166] 最后一步的确认改调 confirmLoggedIn（带等待与重试的那个）；等待与重试本身在 EamsApiConfirmLoggedInTest 里测
 *
 * 登录客户端与教务接口用假对象，只看流程编排与每一步失败时的归类。测试数据全是假的。
 */
class CasLoginFlowTest {

    private companion object {
        const val USERNAME = "FAKE_STUDENT_0001"
        const val PASSWORD = "FAKE_PLAIN_PASSWORD_XYZ"
        const val SALT = "ABCDEFGHJKMNPQRS"
        const val SERVICE = "http://bkjw.chd.edu.cn/eams/home.action"
    }

    private val casApi = mockk<CasApi>()
    private val eamsApi = mockk<EamsApi>()
    private val logs = mutableListOf<String>()
    private val flow = CasLoginFlow(casApi = casApi, eamsApi = eamsApi, serviceUrl = SERVICE, logger = { logs += it })

    private fun page(needCaptcha: Boolean = false, salt: String = SALT) = CasLoginPage(
        lt = null,
        execution = "e1s1FAKE",
        eventId = "submit",
        cllt = "userNameLogin",
        dllt = "generalLogin",
        rmShown = null,
        salt = salt,
        needCaptcha = needCaptcha
    )

    @Test
    fun `returns CaptchaRequired from the precheck without fetching the page or submitting`() = runTest {
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(true)

        assertEquals(CasLoginOutcome.CaptchaRequired, flow.login(USERNAME, PASSWORD))

        coVerify(exactly = 0) { casApi.getLoginPage(any()) }
        coVerify(exactly = 0) { casApi.login(any(), any(), any(), any()) }
        coVerify(exactly = 0) { eamsApi.confirmLoggedIn() }
    }

    @Test
    fun `returns CaptchaRequired when the login page carries the marker without submitting`() = runTest {
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.success(page(needCaptcha = true))

        assertEquals(CasLoginOutcome.CaptchaRequired, flow.login(USERNAME, PASSWORD))

        coVerify(exactly = 0) { casApi.login(any(), any(), any(), any()) }
    }

    @Test
    fun `encrypts the password with the page salt submits and confirms with one eams request`() = runTest {
        val loginPage = page()
        val encryptedSlot = slot<String>()
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.success(loginPage)
        coEvery { casApi.login(USERNAME, capture(encryptedSlot), loginPage, SERVICE) } returns CasLoginOutcome.Success
        coEvery { eamsApi.confirmLoggedIn() } returns Result.success(true)

        assertEquals(CasLoginOutcome.Success, flow.login(USERNAME, PASSWORD))

        // 提交出去的是加密后的密码，不是明文
        assertNotEquals(PASSWORD, encryptedSlot.captured)
        assertFalse(encryptedSlot.captured.contains(PASSWORD))
        // 用页面给的盐能解开：明文是「64 个随机字符 + 密码」。
        // 向量是随机取的，测试不知道，所以解出来的第一块是乱码，看后面的部分
        val decrypted = TestAes.decrypt(encryptedSlot.captured, SALT)
        assertTrue(decrypted.endsWith(PASSWORD))
        val randomPart = decrypted.substring(16, decrypted.length - PASSWORD.length)
        assertEquals(48, randomPart.length)
        assertTrue(randomPart.all { CasPasswordEncryptor.AES_CHARS.indexOf(it) >= 0 })
        coVerify(exactly = 1) { eamsApi.confirmLoggedIn() }
    }

    @Test
    fun `reports Unknown when the login succeeded but the eams session check says not logged in`() = runTest {
        val loginPage = page()
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.success(loginPage)
        coEvery { casApi.login(any(), any(), loginPage, SERVICE) } returns CasLoginOutcome.Success
        coEvery { eamsApi.confirmLoggedIn() } returns Result.success(false)

        assertEquals(CasLoginOutcome.Unknown, flow.login(USERNAME, PASSWORD))
    }

    @Test
    fun `passes the eams check failure through by its type`() = runTest {
        val loginPage = page()
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.success(loginPage)
        coEvery { casApi.login(any(), any(), loginPage, SERVICE) } returns CasLoginOutcome.Success
        coEvery { eamsApi.confirmLoggedIn() } returns Result.failure(java.io.IOException("timeout"))

        assertEquals(CasLoginOutcome.Network, flow.login(USERNAME, PASSWORD))
    }

    @Test
    fun `stops at the first failing step and never goes on`() = runTest {
        // 预判网络不通
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.failure(java.io.IOException("timeout"))
        assertEquals(CasLoginOutcome.Network, flow.login(USERNAME, PASSWORD))

        // 取不到登录页
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.failure(CasPageChangedException())
        assertEquals(CasLoginOutcome.PageChanged, flow.login(USERNAME, PASSWORD))

        // 提交后密码错误
        val loginPage = page()
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.success(loginPage)
        coEvery { casApi.login(any(), any(), loginPage, SERVICE) } returns CasLoginOutcome.WrongPassword
        assertEquals(CasLoginOutcome.WrongPassword, flow.login(USERNAME, PASSWORD))

        // 三种情况都没有走到教务确认
        coVerify(exactly = 0) { eamsApi.confirmLoggedIn() }
    }

    @Test
    fun `reports PageChanged when the salt cannot be used as a key`() = runTest {
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.success(page(salt = "short"))

        assertEquals(CasLoginOutcome.PageChanged, flow.login(USERNAME, PASSWORD))

        coVerify(exactly = 0) { casApi.login(any(), any(), any(), any()) }
    }

    @Test
    fun `skips the form submission and confirms when CAS still has a session`() = runTest {
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.failure(CasAlreadySignedInException())
        coEvery { eamsApi.confirmLoggedIn() } returns Result.success(true)

        assertEquals(CasLoginOutcome.Success, flow.login(USERNAME, PASSWORD))

        // 不提交账号密码，只做教务确认
        coVerify(exactly = 0) { casApi.login(any(), any(), any(), any()) }
        coVerify(exactly = 1) { eamsApi.confirmLoggedIn() }
    }

    @Test
    fun `reports Unknown when CAS still has a session but the eams check says not logged in`() = runTest {
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(false)
        coEvery { casApi.getLoginPage(SERVICE) } returns Result.failure(CasAlreadySignedInException())
        coEvery { eamsApi.confirmLoggedIn() } returns Result.success(false)

        assertEquals(CasLoginOutcome.Unknown, flow.login(USERNAME, PASSWORD))

        coVerify(exactly = 0) { casApi.login(any(), any(), any(), any()) }
    }

    @Test
    fun `logs only the outcome and never the account or password`() = runTest {
        coEvery { casApi.checkNeedCaptcha(USERNAME) } returns Result.success(true)

        flow.login(USERNAME, PASSWORD)

        assertEquals(listOf("登录流程结束：结果=CaptchaRequired"), logs)
        logs.forEach { line ->
            assertFalse(line.contains(USERNAME))
            assertFalse(line.contains(PASSWORD))
        }
    }

    /** 测试里用来解开提交内容的 AES-CBC。向量取不到，解出的第一块（16 字节）是乱码，原样保留 */
    private object TestAes {
        fun decrypt(base64: String, salt: String): String {
            val blob = java.util.Base64.getDecoder().decode(base64)
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(salt.toByteArray(Charsets.UTF_8), "AES"),
                javax.crypto.spec.IvParameterSpec(ByteArray(16))
            )
            return String(cipher.doFinal(blob), Charsets.UTF_8)
        }
    }
}
