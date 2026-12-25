package com.example.course_schedule_for_chd_v002.service.checkin.maintenance

import android.content.Context
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller
import com.example.course_schedule_for_chd_v002.service.checkin.polling.selfTestText
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketChainProbe
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v168] 调试维护动作的单测（构建层 S1 丁；只在 testDebug 源集里）。
 *
 * 守的是构建层写死的边界：三个动作只清凭据、制造过期现场，**不直接触发静默重登**。
 * [v177] 第四个「制造挂起现场」只写挂起标记，同属制造现场，一样不触发重登。
 * [v178] 第五个「改坏畅课凭据」只把偏好里的畅课凭据换成固定假值，用来造「凭据还在、已被拒」的现场。
 * [v184] 第六个「发一条测试失效提醒」只发一条通知，同样不触发重登，也不碰「同一次失效只提醒一次」的标记。
 * 本类的依赖里没有凭据存储，也没有重登协调器，所以从构造上就触发不了。
 * 这里的断言把「不得越过的东西」逐项钉住：已登录标记、密码密文、静默重登的开关与记录、轮询开关。
 * 测试数据全是假的。
 */
class DebugMaintenanceTest {

    private companion object {
        const val TAG = "DebugMaintenance"
        const val CAS_HOST = "ids.chd.edu.cn"
        /** 统一认证的登录页地址。读、清它的登录态都要给到这个路径：登录态挂在 /authserver 下，用域根读不到 */
        const val CAS_LOGIN_URL = "https://$CAS_HOST/authserver/login"
        const val EAMS_HOST = "bkjw.chd.edu.cn"
        /** 教务首页地址。教务的登录态挂在 /eams 下 */
        const val EAMS_HOME_URL = Constants.EamsUrls.HOME_PAGE
        const val TRON_BASE = "https://course-online.chd.edu.cn"

        const val FAKE_CAS_COOKIES = "CASTGC=FAKE-CAS-TICKET-HHH; SESSION=FAKE-CAS-SESSION-III"
        const val FAKE_SERVER_BODY = "FAKE-SERVER-BODY-JJJ"
    }

    /** 网页控件登录态存储的假实现：记下读过、清过哪些域 */
    private class FakeWebViewCookieStore : DebugMaintenance.WebViewCookieStore {
        val read = mutableListOf<String>()
        val cleared = mutableListOf<String>()
        /**
         * 键是完整的地址。假实现按地址精确匹配：路径给得不对就取不到、也清不掉，
         * 和真实存储按路径匹配登录态是一个道理
         */
        var cookies: Map<String, String> = mapOf(
            CAS_LOGIN_URL to FAKE_CAS_COOKIES,
            EAMS_HOME_URL to "JSESSIONID=FAKE-EAMS-SESSION-KKK"
        )

        override fun read(url: String): String? {
            read += url
            return cookies[url]
        }

        override fun clear(origin: String): Int {
            cleared += origin
            return if (cookies.containsKey(origin)) 2 else 0
        }
    }

    private val prefs = mockk<UserPreferences>(relaxed = true)
    private val cookieManager = mockk<CookieManager>(relaxed = true)
    private val webViewCookies = FakeWebViewCookieStore()
    private val poller = mockk<TronClassPoller>()
    private lateinit var maintenance: DebugMaintenance

    @Before
    fun setUp() {
        AppLogger.clear()
        every { prefs.tronClassBaseUrl } returns flowOf(TRON_BASE)
        maintenance = DebugMaintenance(
            prefs = prefs,
            cookieManager = cookieManager,
            webViewCookies = webViewCookies,
            poller = { poller },
            mainDispatcher = Dispatchers.Unconfined,
            ioDispatcher = Dispatchers.Unconfined
        )
    }

    @After
    fun tearDown() {
        AppLogger.clear()
    }

    /**
     * 不得越过的东西：一项都没被调用过。
     * [v178] 「改坏畅课凭据」本来就要写畅课凭据，调这个检查时把那一张放开（[tronclassCredentialTouched]）
     */
    private fun verifyForbiddenThingsUntouched(tronclassCredentialTouched: Boolean = false) {
        coVerify(exactly = 0) { prefs.updateLoginState(any()) }
        coVerify(exactly = 0) { prefs.clear() }
        coVerify(exactly = 0) { prefs.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { prefs.saveSilentReloginUsername(any()) }
        coVerify(exactly = 0) { prefs.saveSilentReloginAsked(any()) }
        coVerify(exactly = 0) { prefs.savePasswordCipher(any()) }
        coVerify(exactly = 0) { prefs.savePollingEnabled(any()) }
        if (!tronclassCredentialTouched) coVerify(exactly = 0) { prefs.saveTronClassConnection(any(), any()) }
    }

    private fun loggedMessages(): List<String> = AppLogger.getAllLogs().filter { it.tag == TAG }.map { it.message }

    // ================ 清除教务登录态 ================

    @Test
    fun `clearing the eams login state clears exactly the two eams domains`() = runTest {
        val removed = maintenance.clearEamsLoginState()

        assertEquals(4, removed)
        // 应用内存里的登录态存储：只清这两个域，不做整体清空
        verify(exactly = 1) { cookieManager.clearForHost(CAS_HOST) }
        verify(exactly = 1) { cookieManager.clearForHost(EAMS_HOST) }
        verify(exactly = 2) { cookieManager.clearForHost(any()) }
        verify(exactly = 0) { cookieManager.clearAll() }
        // 网页控件的登录态存储：同样只清这两个域
        // 地址给到登录态所在的路径
        assertEquals(listOf(CAS_LOGIN_URL, EAMS_HOME_URL), webViewCookies.cleared)
        assertTrue(webViewCookies.read.isEmpty())
        // 畅课这边什么都不碰
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
        coVerify(exactly = 0) { prefs.clearTronClassConnection() }
        coVerify(exactly = 0) { poller.pollOnce() }
        verifyForbiddenThingsUntouched()
    }

    @Test
    fun `clearing the eams login state never reads what the cookies contain`() = runTest {
        maintenance.clearEamsLoginState()

        // 只清不读：登录态的内容不会经过这一步
        assertTrue(webViewCookies.read.isEmpty())
        verifyForbiddenThingsUntouched()
    }

    // ================ 清除畅课登录态 ================

    @Test
    fun `clearing the tronclass login state drops the stored credential and keeps the domain`() = runTest {
        val removed = maintenance.clearTronClassLoginState()

        assertEquals(0, removed)
        coVerify(exactly = 1) { prefs.clearTronClassCredential() }
        coVerify(exactly = 0) { prefs.clearTronClassConnection() }
        assertEquals(listOf("$TRON_BASE/"), webViewCookies.cleared)
        // 教务与身份服务的登录态不归它管
        verify(exactly = 0) { cookieManager.clearForHost(any()) }
        verify(exactly = 0) { cookieManager.clearAll() }
        assertTrue(webViewCookies.cleared.none { CAS_HOST in it || EAMS_HOST in it })
        coVerify(exactly = 0) { poller.pollOnce() }
        verifyForbiddenThingsUntouched()
    }

    @Test
    fun `clearing the tronclass login state trims a trailing slash off the configured domain`() = runTest {
        every { prefs.tronClassBaseUrl } returns flowOf("$TRON_BASE/")

        maintenance.clearTronClassLoginState()

        assertEquals(listOf("$TRON_BASE/"), webViewCookies.cleared)
    }

    @Test
    fun `clearing the tronclass login state does nothing without a configured domain`() = runTest {
        every { prefs.tronClassBaseUrl } returns flowOf(null)

        val removed = maintenance.clearTronClassLoginState()

        assertEquals(0, removed)
        assertTrue(webViewCookies.cleared.isEmpty())
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
        coVerify(exactly = 0) { prefs.clearTronClassConnection() }
        verify(exactly = 0) { cookieManager.clearForHost(any()) }
        verifyForbiddenThingsUntouched()
    }

    // ================ 立即自检一次 ================

    @Test
    fun `self check runs exactly one poll with the stored credential and changes nothing`() = runTest {
        every { poller.pollOnce() } returns TronClassPollResult.NoActiveCheckIn

        val text = maintenance.selfCheckNow()

        assertEquals(TronClassPollResult.NoActiveCheckIn.selfTestText(), text)
        coVerify(exactly = 1) { poller.pollOnce() }
        assertTrue(webViewCookies.cleared.isEmpty())
        assertTrue(webViewCookies.read.isEmpty())
        verify(exactly = 0) { cookieManager.clearForHost(any()) }
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
        verifyForbiddenThingsUntouched()
    }

    @Test
    fun `self check logs only the result category even when the message carries a server body`() = runTest {
        every { poller.pollOnce() } returns TronClassPollResult.NetworkError("HTTP 500 $FAKE_SERVER_BODY")

        val text = maintenance.selfCheckNow()

        // 屏幕文案沿用连接页的既有写法；日志里不能有服务器的回应片段
        assertTrue(text.contains(FAKE_SERVER_BODY))
        assertEquals(listOf("立即自检 NetworkError"), loggedMessages())
    }

    // ================ 换票链探测的编排 ================

    @Test
    fun `probe hands the cas cookies and the domain to the probe and stores nothing`() = runTest {
        val fakeProbe = mockk<TicketChainProbe>()
        val fakeResult = TicketChainProbe.Result(
            hops = listOf(TicketChainProbe.Hop(1, "course-online.chd.edu.cn", 200)),
            outcome = TicketChainProbe.Outcome.ReachedTronClass
        )
        every { fakeProbe.probe() } returns fakeResult
        var seenBase: String? = null
        var seenCas: String? = null
        maintenance.newProbe = { base, casCookies, _ ->
            seenBase = base
            seenCas = casCookies
            fakeProbe
        }

        val result = maintenance.probeTicketChain {}

        assertEquals(fakeResult, result)
        assertEquals(TRON_BASE, seenBase)
        assertEquals(FAKE_CAS_COOKIES, seenCas)
        // 只读统一认证域的登录态，不读别的域，更不清。地址要带登录页的路径：用域根读不到 CASTGC
        assertEquals(listOf(CAS_LOGIN_URL), webViewCookies.read)
        assertTrue(webViewCookies.cleared.isEmpty())
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
        coVerify(exactly = 0) { prefs.saveTronClassConnection(any(), any()) }
        verify(exactly = 0) { cookieManager.clearForHost(any()) }
        coVerify(exactly = 0) { poller.pollOnce() }
        verifyForbiddenThingsUntouched()
    }

    // ================ 清除时路径的各层候选 ================

    @Test
    fun `path candidates cover every level with and without a trailing slash`() {
        // 教务首页：要覆盖 /eams 下的、/eams/ 下的、根路径下的登录态
        assertEquals(
            listOf("/eams/home.action", "/eams/home.action/", "/eams", "/eams/", "/"),
            pathCandidates("/eams/home.action")
        )
        // 统一认证登录页：要覆盖 /authserver 下的登录态
        assertEquals(
            listOf("/authserver/login", "/authserver/login/", "/authserver", "/authserver/", "/"),
            pathCandidates("/authserver/login")
        )
        // 只有根路径、或者地址不带路径
        assertEquals(listOf("/"), pathCandidates("/"))
        assertEquals(listOf("/"), pathCandidates(""))
    }

    // ================ [v177] 制造挂起现场（构建层 S3a 轻提示的真机验法） ================

    @Test
    fun `v177 staging a suspension writes the captcha reason and nothing else`() = runTest {
        maintenance.stageReloginSuspension()

        coVerify(exactly = 1) { prefs.saveSilentReloginSuspended("captcha_required") }
        // 偏好里只写了这一个键，别的写入一次都没有
        coVerify(exactly = 1) { prefs.saveSilentReloginSuspended(any()) }
        coVerify(exactly = 0) { prefs.saveSilentReloginCoolUntil(any()) }
        verifyForbiddenThingsUntouched()
        // 两份登录态存储都没碰，轮询也没发
        verify(exactly = 0) { cookieManager.clearForHost(any()) }
        assertTrue(webViewCookies.cleared.isEmpty())
        coVerify(exactly = 0) { poller.pollOnce() }
    }

    @Test
    fun `v177 staging logs the category only`() = runTest {
        maintenance.stageReloginSuspension()

        assertEquals(
            listOf("制造挂起现场 已写挂起标记，原因记要验证码。密码、开关、已登录标记都没动"),
            loggedMessages()
        )
    }

    // ================ [v178] 改坏畅课凭据（构建层 S3b 真机验收 B3 的现场） ================

    @Test
    fun `v178 breaking the tronclass credential writes a fake value and keeps the domain`() = runTest {
        val changed = maintenance.breakTronClassCredential()

        assertTrue(changed)
        coVerify(exactly = 1) { prefs.saveTronClassConnection(BROKEN_TRONCLASS_CREDENTIAL, TRON_BASE) }
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
        coVerify(exactly = 0) { prefs.clearTronClassConnection() }
        // 除了畅课凭据这一张，教务这边、两份登录态存储、轮询都不碰
        verifyForbiddenThingsUntouched(tronclassCredentialTouched = true)
        coVerify(exactly = 0) { prefs.savePollingEnabled(any()) }
        verify(exactly = 0) { cookieManager.clearForHost(any()) }
        assertTrue(webViewCookies.cleared.isEmpty())
        coVerify(exactly = 0) { poller.pollOnce() }
    }

    @Test
    fun `v178 breaking the credential does nothing without a configured domain`() = runTest {
        every { prefs.tronClassBaseUrl } returns flowOf("  ")

        val changed = maintenance.breakTronClassCredential()

        assertFalse(changed)
        verifyForbiddenThingsUntouched()
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
    }

    @Test
    fun `v178 the broken credential is obviously fake and never logged`() = runTest {
        maintenance.breakTronClassCredential()

        assertTrue(BROKEN_TRONCLASS_CREDENTIAL.contains("FAKE"))
        val messages = loggedMessages()
        assertEquals(listOf("改坏畅课凭据 已换成固定假值。域名、轮询开关、教务这边都没动"), messages)
    }

    // ================ 日志：只记数量与类别 ================

    @Test
    fun `logs of the maintenance actions carry counts and categories only`() = runTest {
        every { poller.pollOnce() } returns TronClassPollResult.SessionExpired

        maintenance.clearEamsLoginState()
        maintenance.clearTronClassLoginState()
        maintenance.selfCheckNow()

        val messages = loggedMessages()
        assertEquals(
            listOf(
                "清除教务登录态 清掉 4 个。已登录标记、密码、开关都没动",
                "清除畅课登录态 清掉 0 个。域名、身份服务域、轮询开关都没动",
                "立即自检 SessionExpired"
            ),
            messages
        )
        messages.forEach { message ->
            listOf("FAKE-CAS-TICKET-HHH", "FAKE-CAS-SESSION-III", "CASTGC", "SESSION=", "Cookie").forEach {
                assertFalse("$message 里出现了「$it」", message.contains(it))
            }
        }
    }

    // ================ [v184] 发一条测试失效提醒 ================

    @Test
    fun `v184 the test expiry reminder waits for the delay then posts once and touches nothing else`() = runTest {
        // 只发通知：不动凭据，不触发重登，也不碰「同一次失效只提醒一次」的标记
        val context = mockk<Context>()
        val posted = mutableListOf<Context>()
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        val poster = DebugMaintenance(
            prefs = prefs,
            cookieManager = cookieManager,
            webViewCookies = webViewCookies,
            poller = { poller },
            postExpiryReminder = { posted += it },
            schedule = { delayMs, action -> scheduled += delayMs to action },
            mainDispatcher = Dispatchers.Unconfined,
            ioDispatcher = Dispatchers.Unconfined
        )

        val text = poster.postTestExpiryReminder(context)

        // 按下去的那一刻还没发：只排了一件事，留出按电源键息屏的时间
        assertTrue(posted.isEmpty())
        assertEquals(listOf(DebugMaintenance.TEST_REMINDER_DELAY_MS), scheduled.map { it.first })
        assertEquals(emptyList<String>(), loggedMessages())

        // 时间到了才发，而且只发一次
        scheduled.single().second.invoke()
        assertEquals(listOf(context), posted)
        assertTrue(text.contains(CheckInGuidance.SESSION_EXPIRED_TITLE))
        assertTrue(text.contains("${DebugMaintenance.TEST_REMINDER_DELAY_MS / 1000} 秒后"))
        verifyForbiddenThingsUntouched()
        coVerify(exactly = 0) { prefs.saveTronClassExpiryNotified(any()) }
        coVerify(exactly = 0) { prefs.clearTronClassCredential() }
        coVerify(exactly = 0) { prefs.clearTronClassConnection() }
        coVerify(exactly = 0) { poller.pollOnce() }
        assertEquals(listOf("已发测试失效提醒"), loggedMessages())
    }

    @Test
    fun `v184 the test expiry reminder text says it is only a reminder`() = runTest {
        val poster = DebugMaintenance(
            prefs = prefs,
            cookieManager = cookieManager,
            webViewCookies = webViewCookies,
            poller = { poller },
            postExpiryReminder = {},
            schedule = { _, _ -> },
            mainDispatcher = Dispatchers.Unconfined,
            ioDispatcher = Dispatchers.Unconfined
        )

        val text = poster.postTestExpiryReminder(mockk())

        assertTrue(text.contains("只发提醒"))
        assertTrue(text.contains("不改「已提醒」标记"))
        assertTrue(text.contains("全屏页"))
    }
}
