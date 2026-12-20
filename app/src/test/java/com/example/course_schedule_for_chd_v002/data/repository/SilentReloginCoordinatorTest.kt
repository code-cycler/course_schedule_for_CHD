package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.local.security.LoginStateWriteBack
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v173] 静默重登协调器的单测（构建层 S3a；契约层 §2.1「触发、守卫与失败处置」）。
 *
 * - 入口三查的先后：挂起最先，其次开关与密文，最后冷却（先后由人在开工面板选定）；
 * - 三类不可重试的失败写挂起，密码错误还清密码、关开关；
 * - 网络与未分类进冷却；
 * - 单飞、60 秒内刚成功过、与换票共用一把锁；
 * - 登录成功后访问一次课表入口页（2026-12-21 真机诊断：不访问，随后取学期列表是空的）；
 * - 金丝雀：假学号、假密码、假密文在日志里零出现。
 *
 * 测试数据全是假的。偏好、凭据存储、登录流程、回写都用替身；
 * 偏好替身背后是一张可变的表，模拟挂起与冷却真的被写下、又被读到
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SilentReloginCoordinatorTest {

    private val fakeUsername = "FAKE_USER_2026000000"
    private val fakePassword = "FAKE_PASSWORD_xyz123"
    private val fakeCipher = "FAKE_CIPHER_abc"
    private val logs = StringBuilder()

    private lateinit var loginFlow: CasLoginFlow
    private lateinit var eamsApi: EamsApi
    private lateinit var credentialStore: CredentialStore
    private lateinit var preferences: UserPreferences
    private lateinit var writeBack: LoginStateWriteBack
    private lateinit var coordinator: SilentReloginCoordinator

    // 偏好替身背后的那张表
    private var enabled = true
    private var username = fakeUsername
    private var cipher = fakeCipher
    private var suspended: String? = null
    private var coolUntil = 0L
    private var now = 1_000_000L

    @Before
    fun setUp() {
        loginFlow = mockk()
        eamsApi = mockk()
        credentialStore = mockk()
        preferences = mockk()
        writeBack = mockk()
        coEvery { preferences.getSilentReloginEnabledOnce() } coAnswers { enabled }
        coEvery { preferences.saveSilentReloginEnabled(any()) } coAnswers { enabled = firstArg() }
        coEvery { preferences.getSilentReloginUsernameOnce() } coAnswers { username }
        coEvery { preferences.getPasswordCipher() } coAnswers { cipher }
        coEvery { preferences.getSilentReloginSuspendedOnce() } coAnswers { suspended }
        coEvery { preferences.saveSilentReloginSuspended(any()) } coAnswers { suspended = firstArg() }
        coEvery { preferences.getSilentReloginCoolUntilOnce() } coAnswers { coolUntil }
        coEvery { preferences.saveSilentReloginCoolUntil(any()) } coAnswers { coolUntil = firstArg() }
        coEvery { credentialStore.readPassword() } returns fakePassword
        coEvery { credentialStore.clearPassword() } coAnswers { cipher = "" }
        coEvery { writeBack.writeBack() } coAnswers { }
        coEvery { eamsApi.warmUpSession() } returns Result.success(Unit)
        coordinator = SilentReloginCoordinator(
            loginFlow = loginFlow,
            eamsApi = eamsApi,
            credentialStore = credentialStore,
            preferences = preferences,
            writeBack = writeBack,
            now = { now },
            logger = { logs.appendLine(it) },
        )
    }

    // ================ 入口三查 ================

    @Test
    fun `switch off means not configured and sends nothing`() = runTest {
        enabled = false

        assertEquals(ReloginOutcome.NotConfigured, coordinator.ensureLoggedIn())
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `no stored password means not configured and the password is never decrypted`() = runTest {
        cipher = ""

        assertEquals(ReloginOutcome.NotConfigured, coordinator.ensureLoggedIn())
        coVerify(exactly = 0) { credentialStore.readPassword() }
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `suspension is checked before the switch so a wrong password keeps its reason`() = runTest {
        // 判定密码错误之后的状态：密码已清、开关已关、挂起原因在
        enabled = false
        cipher = ""
        suspended = "wrong_password"

        assertEquals(ReloginOutcome.Suspended(SuspendReason.WRONG_PASSWORD), coordinator.ensureLoggedIn())
        assertEquals(ReloginFailure.WRONG_PASSWORD, coordinator.ensureLoggedIn().toFailure())
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `an unrecognised suspension reason is still suspended`() = runTest {
        suspended = "something_new"

        assertEquals(ReloginOutcome.Suspended(null), coordinator.ensureLoggedIn())
        assertEquals(ReloginFailure.SUSPENDED, coordinator.ensureLoggedIn().toFailure())
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `cooling returns the deadline and sends nothing`() = runTest {
        coolUntil = now + 60_000

        assertEquals(ReloginOutcome.Cooling(now + 60_000), coordinator.ensureLoggedIn())
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `a blank username or an unreadable password means not configured`() = runTest {
        username = ""
        assertEquals(ReloginOutcome.NotConfigured, coordinator.ensureLoggedIn())
        coVerify(exactly = 0) { credentialStore.readPassword() }

        username = fakeUsername
        coEvery { credentialStore.readPassword() } returns null
        assertEquals(ReloginOutcome.NotConfigured, coordinator.ensureLoggedIn())
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }
    }

    // ================ 成功、60 秒窗口、回写 ================

    @Test
    fun `success writes the login state back and a call within 60 seconds reuses it`() = runTest {
        coEvery { loginFlow.login(fakeUsername, fakePassword) } returns CasLoginOutcome.Success

        assertEquals(ReloginOutcome.Success(recent = false), coordinator.ensureLoggedIn())
        // 协调器用的是注入的时钟，不随虚拟时间走，这里手动拨一下
        now += SilentReloginCoordinator.RECENT_WINDOW_MS - 1
        assertEquals(ReloginOutcome.Success(recent = true), coordinator.ensureLoggedIn())

        coVerify(exactly = 1) { loginFlow.login(fakeUsername, fakePassword) }
        coVerify(exactly = 1) { writeBack.writeBack() }
        // 课表入口页只在真登录之后访问一次；沿用结果那次不访问
        coVerify(exactly = 1) { eamsApi.warmUpSession() }
        // 交回控制权之前等了 2 秒（与登录确认重试的间隔是同一个数）；只有真登录那一次等
        assertEquals(SilentReloginCoordinator.RESEND_DELAY_MS, currentTime)
        assertEquals(EamsApi.CONFIRM_RETRY_DELAY_MS, SilentReloginCoordinator.RESEND_DELAY_MS)
    }

    @Test
    fun `the course table entry page is visited after the login state is written back`() = runTest {
        val events = mutableListOf<String>()
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success
        coEvery { writeBack.writeBack() } coAnswers { events += "回写登录态" }
        coEvery { eamsApi.warmUpSession() } coAnswers {
            events += "访问课表入口页"
            Result.success(Unit)
        }

        assertEquals(ReloginOutcome.Success(recent = false), coordinator.ensureLoggedIn())

        // 先回写、后访问。2026-12-21 真机诊断：不访问课表入口页，新会话里取学期列表是空的
        assertEquals(listOf("回写登录态", "访问课表入口页"), events)
    }

    @Test
    fun `a failing visit to the course table entry page is logged and the relogin still succeeds`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success
        coEvery { eamsApi.warmUpSession() } returns Result.failure(java.io.IOException("disk"))

        assertEquals(ReloginOutcome.Success(recent = false), coordinator.ensureLoggedIn())
        // 日志里只有异常的类名
        assertTrue(logs.toString().contains("IOException"))
        assertFalse(logs.toString().contains("disk"))
    }

    @Test
    fun `after 60 seconds the coordinator logs in again`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success
        coordinator.ensureLoggedIn()

        now += SilentReloginCoordinator.RECENT_WINDOW_MS

        assertEquals(ReloginOutcome.Success(recent = false), coordinator.ensureLoggedIn())
        coVerify(exactly = 2) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `a failing write back does not turn a success into a failure`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success
        coEvery { writeBack.writeBack() } throws IllegalStateException("网页控件不可用")

        assertEquals(ReloginOutcome.Success(recent = false), coordinator.ensureLoggedIn())
        assertTrue(logs.toString().contains("IllegalStateException"))
    }

    // ================ 三类不可重试的失败：挂起 ================

    @Test
    fun `captcha required suspends and the next call does not log in`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.CaptchaRequired

        assertEquals(ReloginOutcome.Suspended(SuspendReason.CAPTCHA_REQUIRED), coordinator.ensureLoggedIn())
        assertEquals("captcha_required", suspended)

        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success
        assertEquals(ReloginOutcome.Suspended(SuspendReason.CAPTCHA_REQUIRED), coordinator.ensureLoggedIn())
        coVerify(exactly = 1) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `page changed suspends`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.PageChanged

        assertEquals(ReloginOutcome.Suspended(SuspendReason.PAGE_CHANGED), coordinator.ensureLoggedIn())
        assertEquals("page_changed", suspended)
    }

    @Test
    fun `wrong password clears the password switches off and suspends`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.WrongPassword

        assertEquals(ReloginOutcome.Suspended(SuspendReason.WRONG_PASSWORD), coordinator.ensureLoggedIn())

        assertEquals("", cipher)
        assertFalse(enabled)
        assertEquals("wrong_password", suspended)
        coVerify(exactly = 1) { credentialStore.clearPassword() }
        coVerify(exactly = 1) { preferences.saveSilentReloginEnabled(false) }
        coVerify(exactly = 0) { writeBack.writeBack() }
        coVerify(exactly = 0) { eamsApi.warmUpSession() }
    }

    @Test
    fun `a suspension cleared elsewhere lets the coordinator work again`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.CaptchaRequired
        coordinator.ensureLoggedIn()

        suspended = null // 网页登录成功后由别处清除（S3a 的「开关与清除」）
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success

        assertEquals(ReloginOutcome.Success(recent = false), coordinator.ensureLoggedIn())
    }

    // ================ 网络与未分类：冷却 ================

    @Test
    fun `network failure cools down for 15 minutes and recovers after it`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Network

        assertEquals(ReloginOutcome.Network, coordinator.ensureLoggedIn())
        assertEquals(now + SilentReloginCoordinator.COOL_DOWN_MS, coolUntil)
        assertNull(suspended)

        // 冷却期内再调：不发请求
        assertEquals(
            ReloginOutcome.Cooling(now + SilentReloginCoordinator.COOL_DOWN_MS),
            coordinator.ensureLoggedIn(),
        )
        coVerify(exactly = 1) { loginFlow.login(any(), any()) }

        // 冷却期满：恢复
        now += SilentReloginCoordinator.COOL_DOWN_MS
        assertEquals(ReloginOutcome.Network, coordinator.ensureLoggedIn())
        coVerify(exactly = 2) { loginFlow.login(any(), any()) }
    }

    @Test
    fun `an unclassified failure cools down too`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Unknown

        assertEquals(ReloginOutcome.Unknown, coordinator.ensureLoggedIn())

        assertEquals(now + SilentReloginCoordinator.COOL_DOWN_MS, coolUntil)
        assertNull(suspended)
    }

    @Test
    fun `an unexpected exception from the login flow is treated as unclassified`() = runTest {
        coEvery { loginFlow.login(any(), any()) } throws IllegalArgumentException("boom")

        assertEquals(ReloginOutcome.Unknown, coordinator.ensureLoggedIn())

        assertEquals(now + SilentReloginCoordinator.COOL_DOWN_MS, coolUntil)
        // 日志里只有异常的类名，没有异常文字
        assertTrue(logs.toString().contains("IllegalArgumentException"))
        assertFalse(logs.toString().contains("boom"))
    }

    @Test
    fun `a preference write that fails is logged and the outcome is still returned`() = runTest {
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.PageChanged
        coEvery { preferences.saveSilentReloginSuspended(any()) } throws java.io.IOException("disk")

        assertEquals(ReloginOutcome.Suspended(SuspendReason.PAGE_CHANGED), coordinator.ensureLoggedIn())
        assertTrue(logs.toString().contains("IOException"))
        assertFalse(logs.toString().contains("disk"))
    }

    // ================ 单飞与互斥 ================

    @Test
    fun `concurrent calls log in once and the others reuse the result`() = runTest {
        val gate = CompletableDeferred<Unit>()
        coEvery { loginFlow.login(any(), any()) } coAnswers {
            gate.await()
            CasLoginOutcome.Success
        }
        val first = async { coordinator.ensureLoggedIn() }
        val second = async { coordinator.ensureLoggedIn() }
        val third = async { coordinator.ensureLoggedIn() }

        gate.complete(Unit)

        assertEquals(ReloginOutcome.Success(recent = false), first.await())
        assertEquals(ReloginOutcome.Success(recent = true), second.await())
        assertEquals(ReloginOutcome.Success(recent = true), third.await())
        coVerify(exactly = 1) { loginFlow.login(any(), any()) }
        coVerify(exactly = 1) { writeBack.writeBack() }
    }

    @Test
    fun `a relogin request waits while the ticket exchange holds the lock`() = runTest {
        val release = CompletableDeferred<Unit>()
        coEvery { loginFlow.login(any(), any()) } returns CasLoginOutcome.Success
        val exchange = async { coordinator.exclusive { release.await(); "done" } }
        val relogin = async { coordinator.ensureLoggedIn() }

        runCurrent()
        // 换票还持着锁：重登还没发出登录
        coVerify(exactly = 0) { loginFlow.login(any(), any()) }

        release.complete(Unit)

        assertEquals("done", exchange.await())
        assertEquals(ReloginOutcome.Success(recent = false), relogin.await())
        coVerify(exactly = 1) { loginFlow.login(any(), any()) }
    }

    // ================ 金丝雀 ================

    @Test
    fun `the fake credentials never appear in the logs`() = runTest {
        val outcomes = listOf(
            CasLoginOutcome.Success,
            CasLoginOutcome.CaptchaRequired,
            CasLoginOutcome.WrongPassword,
            CasLoginOutcome.PageChanged,
            CasLoginOutcome.Network,
            CasLoginOutcome.Unknown,
        )
        for (outcome in outcomes) {
            // 每种结果前都把状态复位，不然上一种写下的挂起或冷却会挡住下一种
            enabled = true
            cipher = fakeCipher
            suspended = null
            coolUntil = 0L
            coEvery { loginFlow.login(any(), any()) } returns outcome
            coordinator.ensureLoggedIn()
        }

        val text = logs.toString()
        assertTrue(text.isNotBlank())
        listOf(fakeUsername, fakePassword, fakeCipher).forEach { assertFalse(it, text.contains(it)) }
    }
}
