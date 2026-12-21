package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient.FailReason
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient.Hop
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient.Outcome
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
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
 * [v180] 换票客户端的单测（构建层 S3c「换票客户端」；契约层 §2.7）。
 *
 * 做法沿用探测类的单测：发往三个真实域名的请求由拦截器改道到假服务器，路径与查询原样保留。
 * 假服务器按到达顺序给出每一跳的回应，编排成不同的链路。
 * 与探测类单测的差别只有终态：没拿到回应算「没网」，走通时要交出畅课域的凭据。
 * 测试数据全是假的：假的统一认证登录态、假的服务票据、假的回应正文
 */
class TronClassTicketClientTest {

    private companion object {
        const val TRON = "course-online.chd.edu.cn"
        const val IDP = "identity.chd.edu.cn"
        const val CAS = "ids.chd.edu.cn"
        const val BASE = "https://$TRON"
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
    private val logs = mutableListOf<String>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /**
     * 把发往真实域名的请求改道到假服务器。方案沿用 EamsApiConfirmLoggedInTest。
     * 这里故意不动「自动跟随跳转」的设置：客户端必须自己守这条纪律，不靠调用方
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

    private fun client(
        casCookies: String? = FAKE_CAS_COOKIES,
        baseUrl: String? = BASE,
        identityAddress: suspend () -> String? = { null },
        timeoutMs: Long = 5_000,
        onHop: (Hop) -> Unit = {},
        http: OkHttpClient? = null,
    ): TronClassTicketClient = TronClassTicketClient(
        tronClassBaseUrl = { baseUrl },
        readCasCookies = { casCookies },
        lookupIdentityAddress = identityAddress,
        client = http ?: reroutedClient(timeoutMs),
        onHop = onHop,
        logger = { logs += it },
    )

    private suspend fun TestScope.exchange(
        casCookies: String? = FAKE_CAS_COOKIES,
        baseUrl: String? = BASE,
        identityAddress: suspend () -> String? = { null },
        timeoutMs: Long = 5_000,
        onHop: (Hop) -> Unit = {},
    ): TronClassTicketClient.Result = client(casCookies, baseUrl, identityAddress, timeoutMs, onHop).exchange()

    /** 取出假服务器到目前为止收到的全部请求。按实际收到的数量取，带超时只是防万一 */
    private fun recordedRequests(): List<RecordedRequest> =
        (0 until server.requestCount).map { server.takeRequest(2, TimeUnit.SECONDS) ?: error("假服务器少收到了请求") }

    // ================ 排队用的回应 ================

    private fun redirect(code: Int, location: String, setCookie: String? = null): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Location", location).apply {
            setCookie?.let { addHeader("Set-Cookie", "$it; Path=/; HttpOnly") }
        }

    private fun ok(vararg extraCookies: String): MockResponse =
        MockResponse().setResponseCode(200).setBody(FAKE_BODY)
            .addHeader("Set-Cookie", "session=$TRON_SESSION; Path=/; HttpOnly")
            .apply { extraCookies.forEach { addHeader("Set-Cookie", it) } }

    /** 真机上的七跳形态去掉重复的一次身份服务跳转：畅课、身份服务、统一认证、身份服务、畅课 */
    private fun enqueueLoggedInChain() {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok())
    }

    // ================ 走通的链 ================

    @Test
    fun `logged in chain reaches the tronclass domain in five hops and hands out its credential`() = runTest {
        enqueueLoggedInChain()
        val seen = mutableListOf<Hop>()

        val result = exchange(onHop = { seen += it })

        assertEquals(Outcome.Success, result.outcome)
        assertNull(result.reason)
        assertEquals(5, result.hopCount)
        assertEquals(
            listOf(Hop(1, TRON, 302), Hop(2, IDP, 303), Hop(3, CAS, 302), Hop(4, IDP, 303), Hop(5, TRON, 200)),
            seen
        )
        // 交出去的就是轮询器要带的那个：畅课域给这个接口的登录态
        assertEquals("session=$TRON_SESSION", result.tronCookies)
    }

    @Test
    fun `only cookies valid for the polling address are handed out`() = runTest {
        // 最后一跳还设了一个只给别的路径用的登录态：它不该混进凭据
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN, IDP_COOKIE_V2))
        server.enqueue(ok("locale=FAKE-TRON-LOCALE-HHH; Path=/login"))

        val result = exchange()

        assertEquals(Outcome.Success, result.outcome)
        assertEquals("session=$TRON_SESSION", result.tronCookies)
    }

    @Test
    fun `first hop asks the polling endpoint with the same header as the poller and no cookies`() = runTest {
        enqueueLoggedInChain()

        exchange()

        val requests = recordedRequests()
        assertEquals(5, requests.size)
        requests.forEach { assertEquals("GET", it.method) }
        assertEquals(FIRST_HOP_PATH, requests[0].path)
        assertEquals(REQUESTED_WITH, requests[0].getHeader("X-Requested-With"))
        // 首跳不带畅课域的登录态：模拟的是「畅课登录态已过期」
        assertNull(requests[0].getHeader("Cookie"))
    }

    @Test
    fun `later hops carry no requested-with header`() = runTest {
        enqueueLoggedInChain()

        exchange()

        recordedRequests().drop(1).forEach { assertNull(it.path, it.getHeader("X-Requested-With")) }
    }

    // ================ 登录态按域名隔离 ================

    @Test
    fun `cas cookies go to the cas domain only`() = runTest {
        enqueueLoggedInChain()

        exchange()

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
    fun `cookies set by one domain are sent back to that domain only`() = runTest {
        enqueueLoggedInChain()

        exchange()

        val requests = recordedRequests()
        // 身份服务域第一次去时还没有它的登录态，第二次去时带上它自己设的
        assertNull(requests[1].getHeader("Cookie"))
        assertEquals(IDP_COOKIE_V1, requests[3].getHeader("Cookie"))
        // 畅课域在回跳时也没有别的域的登录态
        assertNull(requests[4].getHeader("Cookie"))
    }

    @Test
    fun `without cas cookies the cas hop is sent with no cookie header`() = runTest {
        enqueueLoggedInChain()

        exchange(casCookies = null)

        // 没有可预置的统一认证登录态，去统一认证的那一跳只能空手去
        assertNull(recordedRequests()[2].getHeader("Cookie"))
    }

    @Test
    fun `a blank cas cookie string counts as none`() = runTest {
        enqueueLoggedInChain()

        exchange(casCookies = "   ")

        assertNull(recordedRequests()[2].getHeader("Cookie"))
    }

    @Test
    fun `a deleted cookie is dropped and a refreshed one replaces the old`() = runTest {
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

        val result = exchange()

        assertEquals(Outcome.Success, result.outcome)
        assertEquals("KC_RESTART=FAKE-IDP-RESTART-FFF", recordedRequests()[5].getHeader("Cookie"))
    }

    @Test
    fun `a set-cookie that expired in the past deletes the stored one`() = runTest {
        // 删除指令的另一种写法：有效期是过去的时刻。旧的登录态要删掉，这一条不留
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(
            MockResponse().setResponseCode(303).setHeader("Location", "https://$IDP/auth/realms/chd/protocol/cas/login?service=x")
                .addHeader("Set-Cookie", "$IDP_COOKIE_V1; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/")
        )
        server.enqueue(redirect(303, TRON_RETURN))
        server.enqueue(ok())

        val result = exchange()

        assertEquals(Outcome.Success, result.outcome)
        assertNull(recordedRequests()[4].getHeader("Cookie"))
    }

    @Test
    fun `a set-cookie valid for a limited time is dropped once that time has passed`() = runTest {
        // 登录态带一分钟的有效期。链路每走一跳时钟拨快两分钟，回到身份服务域时它已经过期，不再带。
        // 网络库按真实时钟算有效期，所以假时钟也从真实时钟出发
        var clock = System.currentTimeMillis()
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, "$IDP_COOKIE_V1; Max-Age=60"))
        server.enqueue(redirect(302, IDP_ENDPOINT))
        server.enqueue(redirect(303, TRON_RETURN))
        server.enqueue(ok())

        val result = TronClassTicketClient(
            tronClassBaseUrl = { BASE },
            readCasCookies = { FAKE_CAS_COOKIES },
            client = reroutedClient(),
            now = { clock.also { clock += 120_000 } },
            logger = { logs += it },
        ).exchange()

        assertEquals(Outcome.Success, result.outcome)
        // 回跳身份服务域的那一跳，登录态已经过期
        assertNull(recordedRequests()[3].getHeader("Cookie"))
    }

    // ================ 停在统一认证登录页 ================

    @Test
    fun `stopping at the cas login page is the expired outcome`() = runTest {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>login page</html>"))

        val result = exchange()

        assertEquals(3, result.hopCount)
        assertEquals(Outcome.CasLoginPage, result.outcome)
        assertNull(result.tronCookies)
        // 停在登录页，不再往下走
        assertEquals(3, recordedRequests().size)
    }

    @Test
    fun `a 200 from the cas domain that is not the login page is not the expired outcome`() = runTest {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1).setHeader("Location", "https://$CAS/authserver/checkNeedCaptcha.htl?username=x"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        val result = exchange()

        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.NoNextLocation, result.reason)
    }

    // ================ 走不通 ================

    @Test
    fun `redirect to a host outside the allowlist stops the chain before sending`() = runTest {
        server.enqueue(redirect(302, "https://evil.example.com/login"))

        val result = exchange()

        assertEquals(1, result.hopCount)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `identity host must end with the school domain suffix`() = runTest {
        server.enqueue(redirect(302, "https://identity.other.edu.cn/login"))

        val result = exchange()

        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `an identity host that only shows up after the first hop is not allowed`() = runTest {
        // 第一跳的去向是畅课自己，身份服务域到第二跳才出现：没被登记，不放行
        server.enqueue(redirect(302, "https://$TRON/login"))
        server.enqueue(redirect(302, "https://$IDP/login"))

        val result = exchange()

        assertEquals(2, result.hopCount)
        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(2, recordedRequests().size)
    }

    @Test
    fun `an http redirect target is refused`() = runTest {
        server.enqueue(redirect(302, "http://$IDP/login"))

        val result = exchange()

        assertEquals(FailReason.InsecureTarget, result.reason)
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `the chain gives up after the hop limit`() = runTest {
        repeat(TronClassTicketClient.MAX_HOPS) { server.enqueue(redirect(302, "https://$IDP/loop")) }

        val result = exchange()

        assertEquals(TronClassTicketClient.MAX_HOPS, result.hopCount)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.HopsExhausted, result.reason)
    }

    @Test
    fun `a response without a location ends the chain`() = runTest {
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(MockResponse().setResponseCode(400).setBody("<html>bad request</html>"))

        val result = exchange()

        assertEquals(2, result.hopCount)
        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.NoNextLocation, result.reason)
    }

    @Test
    fun `a location that cannot be resolved to an address ends the chain`() = runTest {
        // 合法的头值，但解析不出主机
        server.enqueue(redirect(302, "https://"))

        val result = exchange()

        assertEquals(FailReason.NoNextLocation, result.reason)
    }

    // ================ 没网、没配置、超时 ================

    @Test
    fun `no response is offline and the hop is reported without a code`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val seen = mutableListOf<Hop>()

        val result = exchange(onHop = { seen += it })

        assertEquals(listOf(Hop(1, TRON, null)), seen)
        assertEquals(Outcome.Offline, result.outcome)
        assertNull(result.reason)
    }

    @Test
    fun `a read timeout is offline`() = runTest {
        // 超时（构建层 S3c 完成判定）：对方一直不回应
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val result = exchange(timeoutMs = 300)

        assertEquals(Outcome.Offline, result.outcome)
        assertEquals("第1跳 $TRON 无回应 SocketTimeoutException", logs.first())
    }

    @Test
    fun `a timeout in the middle of the chain is offline and keeps the hops walked so far`() = runTest {
        // 走到一半对方不回应。不用「一上来就断开」：那是换一条新连接会自动重试的情况
        server.enqueue(redirect(302, IDP_LOGIN))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val result = exchange(timeoutMs = 300)

        assertEquals(Outcome.Offline, result.outcome)
        assertEquals(2, result.hopCount)
        assertEquals("第2跳 $IDP 无回应 SocketTimeoutException", logs[logs.size - 2])
    }

    @Test
    fun `without a tronclass base url nothing is sent`() = runTest {
        val result = exchange(baseUrl = "")

        assertEquals(Outcome.NotConfigured, result.outcome)
        assertEquals(0, result.hopCount)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a tronclass base url that is not an address counts as not configured`() = runTest {
        val result = exchange(baseUrl = "not a url")

        assertEquals(Outcome.NotConfigured, result.outcome)
        assertEquals(0, server.requestCount)
    }

    // ================ 身份服务域以组织查询为准 ================

    /** 组织查询给的身份服务地址。电脑上实测（2026-12-21）就是这个形态：有路径，结尾没有斜杠 */
    private val ORG_IDENTITY = "https://$IDP/auth"

    @Test
    fun `the identity host the org lookup names is allowed and later hops to it go through`() = runTest {
        enqueueLoggedInChain()
        var lookups = 0

        val result = exchange(identityAddress = { lookups++; ORG_IDENTITY })

        assertEquals(Outcome.Success, result.outcome)
        assertEquals(1, lookups)
        assertTrue(logs.contains("身份服务域取自组织查询"))
    }

    @Test
    fun `a school host other than the one the org lookup names is refused`() = runTest {
        server.enqueue(redirect(302, "https://other.chd.edu.cn/login"))

        val result = exchange(identityAddress = { ORG_IDENTITY })

        assertEquals(Outcome.ChainFailed, result.outcome)
        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `an org identity host outside the school domain is not trusted even when it matches`() = runTest {
        server.enqueue(redirect(302, "https://idp.vendor.example.com/login"))

        val result = exchange(identityAddress = { "https://idp.vendor.example.com/auth" })

        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(1, recordedRequests().size)
    }

    @Test
    fun `when the org lookup gives nothing the first hop target is trusted instead`() = runTest {
        enqueueLoggedInChain()

        val result = exchange(identityAddress = { null })

        assertEquals(Outcome.Success, result.outcome)
        assertTrue(logs.contains("身份服务域取自第一跳去向"))
    }

    @Test
    fun `an org identity address that is not an address counts as nothing`() = runTest {
        enqueueLoggedInChain()

        val result = exchange(identityAddress = { "not a url" })

        assertEquals(Outcome.Success, result.outcome)
        assertTrue(logs.contains("身份服务域取自第一跳去向"))
    }

    @Test
    fun `a lookup that throws counts as nothing and the log carries only the exception type`() = runTest {
        enqueueLoggedInChain()

        val result = exchange(identityAddress = { throw IllegalStateException("https://api-org.tronclass.com.cn/orgs?keywords=FAKE") })

        assertEquals(Outcome.Success, result.outcome)
        assertTrue(logs.contains("组织查询没成功（IllegalStateException）"))
        assertFalse(logs.any { it.contains("tronclass") })
    }

    @Test
    fun `the org lookup is only asked when the first hop leaves the known hosts`() = runTest {
        // 第一跳直接去了统一认证域：不用查
        server.enqueue(redirect(302, CAS_LOGIN))
        server.enqueue(redirect(302, TRON_RETURN))
        server.enqueue(ok())
        var lookups = 0

        val result = exchange(identityAddress = { lookups++; ORG_IDENTITY })

        assertEquals(Outcome.Success, result.outcome)
        assertEquals(0, lookups)
    }

    @Test
    fun `the org lookup is not asked for a host outside the school domain`() = runTest {
        server.enqueue(redirect(302, "https://evil.example.com/login"))
        var lookups = 0

        val result = exchange(identityAddress = { lookups++; ORG_IDENTITY })

        assertEquals(FailReason.DomainNotAllowed, result.reason)
        assertEquals(0, lookups)
    }

    @Test
    fun `a slow org lookup is given up and the first hop target is trusted instead`() = runTest {
        enqueueLoggedInChain()

        val result = client(
            // 阻塞的查询要 3 秒才回。只等 100 毫秒：到点不再等，那次查询自己跑完就结束
            identityAddress = {
                TronClassTicketClient.identityAddressFromOrg(resolve = { Thread.sleep(3_000); ORG_IDENTITY }, timeoutMs = 100)
            },
        ).exchange()

        assertEquals(Outcome.Success, result.outcome)
        assertTrue(logs.contains("身份服务域取自第一跳去向"))
    }

    @Test
    fun `the org lookup helper hands out the address as is and treats every failure as nothing`() = runTest {
        // 阻塞的查询放到本次测试的调度器上跑，当场就回
        val io = UnconfinedTestDispatcher(testScheduler)
        // 原样返回：首尾空白、解析主机名都不归它管
        assertEquals("  $ORG_IDENTITY/  ", TronClassTicketClient.identityAddressFromOrg(resolve = { "  $ORG_IDENTITY/  " }, io = io))
        assertNull(TronClassTicketClient.identityAddressFromOrg(resolve = { null }, io = io))
        // 查询自己抛异常也算取不到，不会漏到线程的去处
        assertNull(TronClassTicketClient.identityAddressFromOrg(resolve = { throw IllegalStateException("FAKE") }, io = io))
    }

    @Test
    fun `the address the org lookup helper hands out is what the chain registers`() = runTest {
        // 把帮助函数与登记那一处连起来验：一个交地址，一个从地址里取主机名。
        // 两边约定不一致时（一边给主机名、一边当地址解析），组织查询会被悄悄当成没查到
        enqueueLoggedInChain()
        val io = UnconfinedTestDispatcher(testScheduler)

        val result = client(
            identityAddress = { TronClassTicketClient.identityAddressFromOrg(resolve = { ORG_IDENTITY }, io = io) },
        ).exchange()

        assertEquals(Outcome.Success, result.outcome)
        assertTrue(logs.contains("身份服务域取自组织查询"))
    }

    // ================ 纪律：调用方给的客户端再糟，也按客户端自己认的来 ================

    @Test
    fun `the chain walks hop by hop even when the caller hands in a client that follows redirects, carries a cookie jar and logs bodies`() = runTest {
        // 调用方的客户端故意配成最糟的样子：自动跟随跳转、带一个会给登录态的存储、带一个会记正文的日志拦截器。
        // 换票仍须逐跳自己走，不把那个存储里的东西带出去，也不留一行日志
        val leakyJar = object : CookieJar {
            override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<Cookie>) = Unit
            override fun loadForRequest(url: okhttp3.HttpUrl): List<Cookie> =
                listOf(Cookie.Builder().name("LEAK").value("FAKE-LEAK-COOKIE-GGG").domain(TRON).build())
        }
        val httpLines = mutableListOf<String>()
        val logging = HttpLoggingInterceptor { httpLines += it }.apply { level = HttpLoggingInterceptor.Level.BODY }
        val leaky = reroutedClient().newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(leakyJar)
            .addInterceptor(logging)
            .addNetworkInterceptor(logging)
            .build()
        enqueueLoggedInChain()

        val result = client(http = leaky).exchange()

        assertEquals(Outcome.Success, result.outcome)
        assertEquals(5, result.hopCount)
        // 五跳各自单独到了假服务器，没有第六个请求
        val requests = recordedRequests()
        assertEquals(5, requests.size)
        requests.forEach { assertFalse(it.path.orEmpty(), it.getHeader("Cookie").orEmpty().contains("FAKE-LEAK")) }
        assertTrue("日志拦截器必须被摘掉", httpLines.isEmpty())
    }

    // ================ 日志红线：只记序号、域名、状态码、终态 ================

    @Test
    fun `logs of the logged in chain are exactly the hops and the outcome`() = runTest {
        enqueueLoggedInChain()

        exchange()

        assertEquals(
            listOf(
                "第1跳 $TRON 302", "身份服务域取自第一跳去向", "第2跳 $IDP 303", "第3跳 $CAS 302",
                "第4跳 $IDP 303", "第5跳 $TRON 200", "终态 Success"
            ),
            logs
        )
    }

    @Test
    fun `the result never prints the credential`() = runTest {
        enqueueLoggedInChain()

        val result = exchange()

        assertEquals("Result(outcome=Success, reason=null, hopCount=5)", result.toString())
    }

    /** 日志行只允许五种写法：有回应的一跳、没回应的一跳、身份服务域的来源、组织查询出错、终态 */
    private val allowedLineShapes = listOf(
        Regex("^第\\d+跳 [a-z0-9.-]+ \\d{3}$"),
        Regex("^第\\d+跳 [a-z0-9.-]+ 无回应 [A-Za-z]+$"),
        Regex("^身份服务域取自(组织查询|第一跳去向)$"),
        Regex("^组织查询没成功（[A-Za-z]+）$"),
        Regex("^终态 (Success|CasLoginPage|NotConfigured|Offline|ChainFailed( NoNextLocation| DomainNotAllowed| InsecureTarget| HopsExhausted)?)$")
    )

    /** 一条编排好的链：名字、怎么排回应并走一遍、日志最后一行该是什么 */
    private class ChainCase(val name: String, val run: suspend TestScope.() -> TronClassTicketClient.Result, val expectedLastLine: String)

    @Test
    fun `logs of every failing chain match the allowed shapes and end with the outcome`() = runTest {
        val chains = listOf(
            ChainCase("停在登录页", {
                server.enqueue(redirect(302, IDP_LOGIN))
                server.enqueue(redirect(303, CAS_LOGIN, IDP_COOKIE_V1))
                server.enqueue(MockResponse().setResponseCode(200).setBody(FAKE_BODY))
                exchange()
            }, "终态 CasLoginPage"),
            ChainCase("去向不在白名单", {
                server.enqueue(redirect(302, "https://evil.example.com/?ticket=ST-FAKE-SERVICE-TICKET-111"))
                exchange()
            }, "终态 ChainFailed DomainNotAllowed"),
            ChainCase("组织查询对不上", {
                // 去向是学校的别的域，组织查询说的不是它：不放行
                server.enqueue(redirect(302, "https://other.chd.edu.cn/login?ticket=ST-FAKE-SERVICE-TICKET-222"))
                exchange(identityAddress = { "$ORG_IDENTITY?ticket=ST-FAKE-SERVICE-TICKET-111" })
            }, "终态 ChainFailed DomainNotAllowed"),
            ChainCase("组织查询出错后退回第一跳去向", {
                enqueueLoggedInChain()
                exchange(identityAddress = { throw IllegalStateException(FAKE_CAS_COOKIES) })
            }, "终态 Success"),
            ChainCase("去向不是 https", {
                server.enqueue(redirect(302, "http://$IDP/login?ticket=ST-FAKE-SERVICE-TICKET-222"))
                exchange()
            }, "终态 ChainFailed InsecureTarget"),
            ChainCase("没有去向", {
                server.enqueue(MockResponse().setResponseCode(502).setBody(FAKE_BODY))
                exchange()
            }, "终态 ChainFailed NoNextLocation"),
            ChainCase("跳数用完", {
                repeat(TronClassTicketClient.MAX_HOPS) { server.enqueue(redirect(302, "https://$IDP/loop?ticket=ST-FAKE-SERVICE-TICKET-111")) }
                exchange()
            }, "终态 ChainFailed HopsExhausted"),
            ChainCase("没拿到回应", {
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
                exchange()
            }, "终态 Offline")
        )

        for (chain in chains) {
            // 每条链单独起一个干净的服务器与日志
            server.shutdown()
            server = MockWebServer()
            server.start()
            logs.clear()

            val run = chain.run
            run()

            assertTrue(chain.name, logs.size >= 2)
            logs.forEach { message ->
                assertTrue("${chain.name} 的日志行写法不对：$message", allowedLineShapes.any { it.matches(message) })
                FORBIDDEN_IN_LOGS.forEach { fragment ->
                    assertFalse("${chain.name} 的日志里出现了「$fragment」：$message", message.contains(fragment))
                }
            }
            assertEquals(chain.name, chain.expectedLastLine, logs.last())
            recordedRequests()
        }
    }
}
