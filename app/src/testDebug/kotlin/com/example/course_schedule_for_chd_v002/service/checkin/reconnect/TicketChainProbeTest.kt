package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketChainProbe.FailReason
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketChainProbe.Hop
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketChainProbe.Outcome
import com.example.course_schedule_for_chd_v002.util.AppLogger
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * [v168] 换票链探测的单测（构建层 S1 丙；只在 testDebug 源集里）。
 *
 * 发往三个真实域名的请求由拦截器改道到假服务器，路径与查询原样保留。
 * 假服务器按到达顺序给出每一跳的回应，编排成不同的链路。
 * 测试数据全是假的：假的统一认证登录态、假的服务票据、假的回应正文。
 */
class TicketChainProbeTest {

    private companion object {
        const val TRON = "course-online.chd.edu.cn"
        const val IDP = "identity.chd.edu.cn"
        const val CAS = "ids.chd.edu.cn"
        const val BASE = "https://$TRON"
        const val TAG = "TicketChainProbeTest"
        const val REQUESTED_WITH = "XMLHttpRequest"

        const val FIRST_HOP_PATH = "/api/radar/rollcalls?api_version=1.1.0"
        const val IDP_LOGIN = "https://$IDP/auth/realms/chd/protocol/cas/login?service=https%3A%2F%2F$TRON%2Fapi%2Fradar%2Frollcalls"
        const val CAS_LOGIN = "https://$CAS/authserver/login?service=https%3A%2F%2F$IDP%2Fauth%2Frealms%2Fchd%2Fbroker%2Fcas-client%2Fendpoint%3Fstate%3DFAKE-STATE-909"
        const val IDP_ENDPOINT = "https://$IDP/auth/realms/chd/broker/cas-client/endpoint?state=FAKE-STATE-909&ticket=ST-FAKE-SERVICE-TICKET-111"
        const val TRON_RETURN = "https://$TRON/api/radar/rollcalls?api_version=1.1.0&ticket=ST-FAKE-SERVICE-TICKET-222"

        const val FAKE_CAS_COOKIES = "CASTGC=FAKE-CAS-TICKET-AAA; SESSION=FAKE-CAS-SESSION-BBB"
        const val IDP_COOKIE_V1 = "AUTH_SESSION_ID=FAKE-IDP-SESSION-CCC"
        const val IDP_COOKIE_V2 = "AUTH_SESSION_ID=FAKE-IDP-SESSION-CCC2"
        const val TRON_SESSION = "FAKE-TRON-SESSION-DDD"
        const val FAKE_BODY = "FAKE-RESPONSE-BODY-EEE"

        /** 日志里绝不该出现的片段：票据、登录态的值、回应正文、地址、路径、查询、状态串 */
        val FORBIDDEN_IN_LOGS = listOf(
            "ST-FAKE-SERVICE-TICKET-111", "ST-FAKE-SERVICE-TICKET-222",
            "FAKE-CAS-TICKET-AAA", "FAKE-CAS-SESSION-BBB", "FAKE-IDP-SESSION-CCC",
            "FAKE-TRON-SESSION-DDD", "FAKE-RESPONSE-BODY-EEE", "FAKE-STATE-909",
            "https://", "http://", "/api/", "/auth", "?", "=", "CASTGC", "AUTH_SESSION_ID", "Cookie"
        )
    }

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        AppLogger.clear()
    }

    @After
    fun tearDown() {
        server.shutdown()
        AppLogger.clear()
    }

    /**
     * 把发往真实域名的请求改道到假服务器。方案沿用 EamsApiConfirmLoggedInTest。
     * 这里故意不动「自动跟随跳转」的设置：探测必须自己守这条纪律，不靠调用方
     */
    private fun reroutedClient(timeoutMs: Long = 5_000): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val original = chain.request()
            val local = server.url("/")
            chain.proceed(
                original.newBuilder()
                    .url(original.url.newBuilder().scheme(local.scheme).host(local.host).port(local.port).build())
                    .build()
            )
        }
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private fun probe(
        casCookies: String? = FAKE_CAS_COOKIES,
        baseUrl: String = BASE,
        timeoutMs: Long = 5_000,
        onHop: (Hop) -> Unit = {}
    ): TicketChainProbe.Result =
        TicketChainProbe(baseUrl, casCookies, client = reroutedClient(timeoutMs), tag = TAG, onHop = onHop).probe()

    /** 取出假服务器到目前为止收到的全部请求。按实际收到的数量取，带超时只是防万一 */
    private fun recordedRequests(): List<RecordedRequest> =
        (0 until server.requestCount).map { server.takeRequest(2, TimeUnit.SECONDS) ?: error("假服务器少收到了请求") }

    private fun loggedMessages(): List<String> = AppLogger.getAllLogs().filter { it.tag == TAG }.map { it.message }

    // ================ 排队用的回应 ================

    private fun redirect(code: Int, location: String, setCookie: String? = null): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Location", location).apply {
            setCookie?.let { addHeader("Set-Cookie", "$it; Path=/; HttpOnly") }
        }

    private fun ok(): MockResponse =
        MockResponse().setResponseCode(200).setBody(FAKE_BODY)
            .addHeader("Set-Cookie", "session=$TRON_SESSION; Path=/; HttpOnly")

    // ================ 走通的链 ================

    @Test
    fun `logged in chain reaches the tronclass domain in five hops`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())
        val seen = mutableListOf<Hop>()

        val result = probe(onHop = { seen += it })

        assertEquals(
            listOf(Hop(1, TRON, 302), Hop(2, IDP, 303), Hop(3, CAS, 302), Hop(4, IDP, 303), Hop(5, TRON, 200)),
            result.hops
        )
        assertEquals(Outcome.ReachedTronClass, result.outcome)
        assertNull(result.reason)
        assertEquals(result.hops, seen)
        assertEquals("终态：走通（5 跳）", result.summary())
    }

    @Test
    fun `first hop asks the polling endpoint with the same header as the poller and no cookies`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        probe()

        val requests = recordedRequests()
        assertEquals(5, requests.size)
        requests.forEach { assertEquals("GET", it.method) }
        assertEquals(FIRST_HOP_PATH, requests[0].path)
        assertEquals(REQUESTED_WITH, requests[0].getHeader("X-Requested-With"))
        // 首跳不带畅课域的登录态：模拟的是「畅课登录态已过期」
        assertNull(requests[0].getHeader("Cookie"))
    }

    @Test
    fun `later hops carry no requested-with header`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        probe()

        recordedRequests().drop(1).forEach { assertNull(it.path, it.getHeader("X-Requested-With")) }
    }

    // ================ 登录态按域名隔离 ================

    @Test
    fun `cas cookies go to the cas domain only`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        probe()

        val requests = recordedRequests()
        // 统一认证域：带着预置的登录态
        assertEquals(FAKE_CAS_COOKIES, requests[2].getHeader("Cookie"))
        // 别的域名：一个字都不能带出去
        listOf(0, 1, 3, 4).forEach { i ->
            val cookie = requests[i].getHeader("Cookie")
            assertFalse("第 ${i + 1} 跳不该带统一认证的登录态", cookie.orEmpty().contains("FAKE-CAS"))
        }
    }

    @Test
    fun `cookies set by one domain are sent back to that domain only`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        probe()

        val requests = recordedRequests()
        // 身份服务域第一次去时还没有它的登录态，第二次去时带上它自己设的
        assertNull(requests[1].getHeader("Cookie"))
        assertEquals(IDP_COOKIE_V1, requests[3].getHeader("Cookie"))
        // 畅课域在回跳时也没有别的域的登录态
        assertNull(requests[4].getHeader("Cookie"))
    }

    @Test
    fun `without cas cookies the cas hop is sent with no cookie header`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        probe(casCookies = null)

        // 没有可预置的统一认证登录态，去统一认证的那一跳只能空手去
        assertNull(recordedRequests()[2].getHeader("Cookie"))
    }

    @Test
    fun `a deleted cookie is dropped and a refreshed one replaces the old`() {
        // 身份服务域先设一个登录态，再把它删掉，再设一个新的；第二次访问时只该带新的那个
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(
            MockResponse().setResponseCode(303).setHeader("Location", TRON_RETURN)
                .addHeader("Set-Cookie", "$IDP_COOKIE_V1; Max-Age=0; Path=/")
                .addHeader("Set-Cookie", "KC_RESTART=FAKE-IDP-RESTART-FFF; Path=/; HttpOnly")
        )
        server.enqueue(redirect(302, "https://$IDP/auth/realms/chd/protocol/cas/login?service=x"))
        server.enqueue(redirect(303, TRON_RETURN))
        server.enqueue(ok())

        val result = probe()

        assertEquals(Outcome.ReachedTronClass, result.outcome)
        assertEquals("KC_RESTART=FAKE-IDP-RESTART-FFF", recordedRequests()[5].getHeader("Cookie"))
    }

    // ================ 三种不走通的终态 ================

    @Test
    fun `stopping at the cas login page while carrying cookies means cas rejected them`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>login page</html>"))

        val result = probe()

        assertEquals(3, result.hops.size)
        assertEquals(Outcome.CasLoginPage, result.outcome)
        assertTrue(result.casCookiesCarried)
        assertEquals("终态：停在统一认证登录页。带了现有的登录态，但统一认证不认。先同步一次课表再探测", result.summary())
        // 停在登录页，不再往下走
        assertEquals(3, recordedRequests().size)
    }

    @Test
    fun `stopping at the cas login page without carrying cookies says so instead of blaming expiry`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>login page</html>"))

        val result = probe(casCookies = null)

        assertEquals(Outcome.CasLoginPage, result.outcome)
        assertFalse(result.casCookiesCarried)
        assertEquals("终态：停在统一认证登录页。这一跳没有带统一认证的登录态，是探测没取到，不是登录态过期", result.summary())
    }

    @Test
    fun `a 200 from the cas domain that is not the login page is not the expired outcome`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1).setHeader("Location", "https://$CAS/authserver/checkNeedCaptcha.htl?username=x"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        val result = probe()

        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.NoNextLocation, result.reason)
    }

    @Test
    fun `redirect to a host outside the allowlist stops the chain before sending`() {
        server.enqueue(redirect(302, "https://evil.example.com/login"))

        val result = probe()

        assertEquals(listOf(Hop(1, TRON, 302)), result.hops)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals("终态：走不通（去向不在白名单）", result.summary())
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `identity host must end with the school domain suffix`() {
        server.enqueue(redirect(302, "https://identity.other.edu.cn/login"))

        val result = probe()

        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `an identity host that only shows up after the first hop is not allowed`() {
        // 第一跳的去向是畅课自己，身份服务域到第二跳才出现：没被登记，不放行
        server.enqueue(redirect(302, "https://$TRON/login"))
        server.enqueue(redirect(302, "https://$IDP/login"))

        val result = probe()

        assertEquals(listOf(Hop(1, TRON, 302), Hop(2, TRON, 302)), result.hops)
        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(2, recordedRequests().size)
    }

    @Test
    fun `an http redirect target is refused`() {
        server.enqueue(redirect(302, "http://$IDP/login"))

        val result = probe()

        assertEquals(FailReason.InsecureTarget, result.reason)
        assertEquals("终态：走不通（去向不是 https）", result.summary())
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `the chain gives up after the hop limit`() {
        repeat(TicketChainProbe.MAX_HOPS) { server.enqueue(redirect(302, "https://$IDP/loop")) }

        val result = probe()

        assertEquals(TicketChainProbe.MAX_HOPS, result.hops.size)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.HopsExhausted, result.reason)
    }

    @Test
    fun `a response without a location ends the chain`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(MockResponse().setResponseCode(400).setBody("<html>bad request</html>"))

        val result = probe()

        assertEquals(listOf(Hop(1, TRON, 302), Hop(2, IDP, 400)), result.hops)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.NoNextLocation, result.reason)
    }

    @Test
    fun `a location that cannot be resolved to an address ends the chain`() {
        // 合法的头值，但解析不出主机
        server.enqueue(redirect(302, "https://"))

        val result = probe()

        assertEquals(FailReason.NoNextLocation, result.reason)
    }

    @Test
    fun `no response is recorded as a hop without a code`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val result = probe(timeoutMs = 300)

        assertEquals(listOf(Hop(1, TRON, null)), result.hops)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.NoResponse, result.reason)
        assertEquals("终态：走不通（网络异常，没拿到回应）", result.summary())
    }

    @Test
    fun `without a tronclass base url nothing is sent`() {
        val result = probe(baseUrl = "")

        assertEquals(Outcome.NotConfigured, result.outcome)
        assertTrue(result.hops.isEmpty())
        assertEquals(0, server.requestCount)
        assertTrue(result.summary().contains("未配置畅课域名"))
    }

    // ================ 日志红线：只记序号、域名、状态码、终态 ================

    @Test
    fun `the probe walks hop by hop even when the caller hands in a client that follows redirects`() {
        // 调用方的客户端故意配成最糟的样子：自动跟随跳转，还带一个会给出登录态的存储。
        // 探测仍须逐跳自己走，并且不把那个存储里的东西带出去
        val leakyJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
            override fun loadForRequest(url: HttpUrl): List<Cookie> =
                listOf(Cookie.Builder().name("LEAK").value("FAKE-LEAK-COOKIE-GGG").domain(TRON).build())
        }
        val leaky = reroutedClient().newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(leakyJar)
            .build()
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        val result = TicketChainProbe(BASE, FAKE_CAS_COOKIES, client = leaky, tag = TAG).probe()

        assertEquals(Outcome.ReachedTronClass, result.outcome)
        assertEquals(listOf(TRON, IDP, CAS, IDP, TRON), result.hops.map { it.host })
        // 五跳各自单独到了假服务器，没有第六个请求
        val requests = recordedRequests()
        assertEquals(5, requests.size)
        requests.forEach { assertFalse(it.path.orEmpty(), it.getHeader("Cookie").orEmpty().contains("FAKE-LEAK")) }
    }

    @Test
    fun `logs of the logged in chain are exactly the hops and the outcome`() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())

        probe()

        val messages = loggedMessages()
        assertEquals(
            listOf(
                "第1跳 $TRON 302", "第2跳 $IDP 303", "第3跳 $CAS 302",
                "第4跳 $IDP 303", "第5跳 $TRON 200", "终态 ReachedTronClass"
            ),
            messages
        )
    }

    /** 日志行只允许三种写法：有回应的一跳、没回应的一跳、终态 */
    private val allowedLineShapes = listOf(
        Regex("^第\\d+跳 [a-z0-9.-]+ \\d{3}$"),
        Regex("^第\\d+跳 [a-z0-9.-]+ 无回应 [A-Za-z]+$"),
        Regex("^终态 (ReachedTronClass|CasLoginPage|NotConfigured|ChainFailed( NoNextLocation| DomainNotAllowed| InsecureTarget| HopsExhausted| NoResponse)?)$")
    )

    @Test
    fun `logs of every failing chain match the allowed shapes and end with the outcome`() {
        val chains = listOf(
            Triple("停在登录页", {
                server.enqueue(redirect(302, IDP_LOGIN))
                server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
                server.enqueue(MockResponse().setResponseCode(200).setBody(FAKE_BODY))
                probe()
            }, "终态 CasLoginPage"),
            Triple("去向不在白名单", {
                server.enqueue(redirect(302, "https://evil.example.com/?ticket=ST-FAKE-SERVICE-TICKET-111"))
                probe()
            }, "终态 ChainFailed DomainNotAllowed"),
            Triple("去向不是 https", {
                server.enqueue(redirect(302, "http://$IDP/login?ticket=ST-FAKE-SERVICE-TICKET-222"))
                probe()
            }, "终态 ChainFailed InsecureTarget"),
            Triple("没有去向", {
                server.enqueue(MockResponse().setResponseCode(502).setBody(FAKE_BODY))
                probe()
            }, "终态 ChainFailed NoNextLocation"),
            Triple("跳数用完", {
                repeat(TicketChainProbe.MAX_HOPS) { server.enqueue(redirect(302, "https://$IDP/loop?ticket=ST-FAKE-SERVICE-TICKET-111")) }
                probe()
            }, "终态 ChainFailed HopsExhausted"),
            Triple("没拿到回应", {
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
                probe(timeoutMs = 300)
            }, "终态 ChainFailed NoResponse")
        )

        for ((name, runChain, expectedLastLine) in chains) {
            // 每条链单独起一个干净的服务器与日志
            server.shutdown()
            server = MockWebServer()
            server.start()
            AppLogger.clear()

            runChain()

            val messages = loggedMessages()
            assertTrue(name, messages.size >= 2)
            messages.forEach { message ->
                assertTrue("$name 的日志行写法不对：$message", allowedLineShapes.any { it.matches(message) })
                FORBIDDEN_IN_LOGS.forEach { fragment ->
                    assertFalse("$name 的日志里出现了「$fragment」：$message", message.contains(fragment))
                }
            }
            assertEquals(name, expectedLastLine, messages.last())
            recordedRequests()
        }
    }
}
