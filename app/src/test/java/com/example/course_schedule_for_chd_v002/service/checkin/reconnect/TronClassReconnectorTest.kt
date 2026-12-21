package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.data.repository.ReloginOutcome
import com.example.course_schedule_for_chd_v002.data.repository.SuspendReason
import com.example.course_schedule_for_chd_v002.service.checkin.TronClassExpiryAlerter
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector.Outcome
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient.FailReason
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient.Outcome as ChainOutcome
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassTicketClient.Result as ChainResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * [v180] 自动重连执行器的单测（构建层 S3c「执行器」「串联静默重登」；契约层 §2.7）。
 *
 * 换票与静默重登都换成假的：假的按脚本给链路结果，假的重登闸门记下「握锁、放锁、重登」的先后。
 * 结果映射表全分支。每条留痕的来源、分类、原因逐项核对。
 * 「总超时停得下来」一条用真客户端对假服务器，验证在途的请求会被取消。
 * 测试数据全是假的
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TronClassReconnectorTest {

    private companion object {
        const val FAKE_BASE = "https://course-online.example.invalid"
        const val FAKE_TRON_COOKIES = "session=FAKE-TRON-SESSION-DDD"
        const val FAKE_CAS_COOKIES = "CASTGC=FAKE-CAS-TICKET-AAA"
        const val LOOKED_UP_BASE = "https://course-online.example.edu.cn/"

        val REACHED = ChainResult(ChainOutcome.Success, tronCookies = FAKE_TRON_COOKIES, hopCount = 5)
        val LOGIN_PAGE = ChainResult(ChainOutcome.CasLoginPage, hopCount = 3)
        val CHAIN_OFFLINE = ChainResult(ChainOutcome.Offline, hopCount = 1)
        val NOT_ALLOWED = ChainResult(ChainOutcome.ChainFailed, FailReason.DomainNotAllowed, hopCount = 1)
        val HOPS_USED_UP = ChainResult(ChainOutcome.ChainFailed, FailReason.HopsExhausted, hopCount = 12)
        val NO_LOCATION = ChainResult(ChainOutcome.ChainFailed, FailReason.NoNextLocation, hopCount = 2)
        val CHAIN_NOT_CONFIGURED = ChainResult(ChainOutcome.NotConfigured)

        val FOUND = TronClassPollResult.FoundCheckIn(emptyList(), "{}")
        val RELOGGED_IN = ReloginOutcome.Success(recent = false)

        /** 日志里绝不该出现的片段：登录态的值、地址 */
        val FORBIDDEN_IN_LOGS = listOf(
            "FAKE-TRON-SESSION-DDD", "FAKE-CAS-TICKET-AAA", "https://", "http://",
            "Cookie", "cookie", "session", "密码", "example.invalid",
        )
    }

    /** 一次测试的家当：被测对象加几个替身 */
    private class Harness(
        val reconnector: TronClassReconnector,
        val prefs: UserPreferences,
        val traceStore: SyncTraceStore,
        val alerter: TronClassExpiryAlerter,
        val logs: List<String>,
    ) {
        /** 这次重连记下的那一条留痕（同时核对只记了一条） */
        fun recordedTrace(): SyncTraceStore.Entry.Reconnect {
            val captured = slot<SyncTraceStore.Entry>()
            verify(exactly = 1) { traceStore.record(capture(captured)) }
            return captured.captured as SyncTraceStore.Entry.Reconnect
        }
    }

    /** 假的换票。按第几次调用给结果，并记下调用次数 */
    private class FakeTicketExchange(private val script: suspend (call: Int) -> ChainResult) : TicketExchange {
        var calls = 0
        override suspend fun exchange(): ChainResult {
            calls += 1
            return script(calls)
        }
    }

    /** 假的重登闸门。记下握锁、放锁、重登的先后，用来验证串联时先放锁再重登 */
    private class FakeReloginGate(
        var relogin: ReloginOutcome = RELOGGED_IN,
    ) : ReloginGate {
        val events = mutableListOf<String>()

        override suspend fun <T> exclusive(block: suspend () -> T): T {
            events += "握锁"
            try {
                return block()
            } finally {
                events += "放锁"
            }
        }

        override suspend fun ensureLoggedIn(): ReloginOutcome {
            events += "重登"
            return relogin
        }
    }

    /** 被测对象。IO 调度器与协程范围都用本次测试的，虚拟时间才对得上 */
    private fun TestScope.harness(
        exchange: TicketExchange,
        gate: ReloginGate = FakeReloginGate(),
        pollOnce: suspend () -> TronClassPollResult = { TronClassPollResult.NoActiveCheckIn },
        online: Boolean = true,
        baseUrl: String? = FAKE_BASE,
        lookupBaseUrl: suspend () -> String? = { null },
        onReconnected: () -> Unit = {},
    ): Harness {
        val prefs = mockk<UserPreferences>(relaxed = true)
        every { prefs.tronClassBaseUrl } returns flowOf(baseUrl)
        val traceStore = mockk<SyncTraceStore>(relaxed = true)
        val alerter = mockk<TronClassExpiryAlerter>(relaxed = true)
        val logs = mutableListOf<String>()
        val reconnector = TronClassReconnector(
            client = exchange,
            relogin = gate,
            prefs = prefs,
            lookupBaseUrl = lookupBaseUrl,
            pollOnce = pollOnce,
            traceStore = traceStore,
            alerter = alerter,
            network = NetworkGate { online },
            onReconnected = onReconnected,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = this,
            logger = { logs += it },
        )
        return Harness(reconnector, prefs, traceStore, alerter, logs)
    }

    // ================ 结果映射表 ================

    private class Mapping(
        val name: String,
        val chain: ChainResult,
        val relogin: ReloginOutcome? = null,
        val chainAfterRelogin: ChainResult? = null,
        val poll: TronClassPollResult = TronClassPollResult.NoActiveCheckIn,
        val expected: Outcome,
        val traceResult: ReconnectResult,
        val traceReason: Reason,
    )

    private fun checkMapping(case: Mapping) = runTest {
        val exchange = FakeTicketExchange { call ->
            if (call == 1) case.chain else case.chainAfterRelogin ?: error("不该重走链路")
        }
        val gate = FakeReloginGate(case.relogin ?: ReloginOutcome.NotConfigured)
        var polled = 0
        var reconnected = 0
        val harness = harness(
            exchange = exchange,
            gate = gate,
            pollOnce = { polled++; case.poll },
            onReconnected = { reconnected++ },
        )

        val outcome = harness.reconnector.reconnect()

        assertEquals(case.expected, outcome)
        val trace = harness.recordedTrace()
        assertEquals(SyncTraceStore.Source.RECONNECT, trace.source)
        assertEquals(case.traceResult, trace.outcome)
        assertEquals(case.traceReason, trace.reason)
        // 成功才重置「失效已提醒」、才通知调用方
        if (case.expected == Outcome.Success) {
            coVerify(exactly = 1) { harness.alerter.reset() }
            assertEquals(1, reconnected)
        } else {
            coVerify(exactly = 0) { harness.alerter.reset() }
            assertEquals(0, reconnected)
        }
        // 走到过登录页才重登；重登成功才重走一趟
        val stoppedAtLoginPage = case.chain.outcome == ChainOutcome.CasLoginPage
        assertEquals(if (stoppedAtLoginPage) 1 else 0, gate.events.count { it == "重登" })
        assertEquals(if (stoppedAtLoginPage && case.relogin == RELOGGED_IN) 2 else 1, exchange.calls)
        // 只有拿到了凭据才自检
        val finalChain = case.chainAfterRelogin ?: case.chain
        val credentialExpected = finalChain.outcome == ChainOutcome.Success && !finalChain.tronCookies.isNullOrEmpty()
        assertEquals(if (credentialExpected) 1 else 0, polled)
    }

    @Test
    fun `a chain that goes through maps to ok only when the self check passes`() {
        val cases = listOf(
            Mapping("链路走通，自检正常", REACHED, poll = TronClassPollResult.NoActiveCheckIn, expected = Outcome.Success, traceResult = ReconnectResult.OK, traceReason = Reason.NONE),
            Mapping("链路走通，自检发现签到", REACHED, poll = FOUND, expected = Outcome.Success, traceResult = ReconnectResult.OK, traceReason = Reason.NONE),
            Mapping("链路走通，自检仍判失效", REACHED, poll = TronClassPollResult.SessionExpired, expected = Outcome.Failed(ReconnectResult.SELF_CHECK_FAILED), traceResult = ReconnectResult.SELF_CHECK_FAILED, traceReason = Reason.UNKNOWN),
            Mapping("链路走通，自检没网", REACHED, poll = TronClassPollResult.NetworkError("FAKE"), expected = Outcome.Failed(ReconnectResult.SELF_CHECK_FAILED), traceResult = ReconnectResult.SELF_CHECK_FAILED, traceReason = Reason.UNKNOWN),
            Mapping("链路走通，自检结构不认识", REACHED, poll = TronClassPollResult.ParseError("FAKE", "{}"), expected = Outcome.Failed(ReconnectResult.SELF_CHECK_FAILED), traceResult = ReconnectResult.SELF_CHECK_FAILED, traceReason = Reason.UNKNOWN),
            Mapping("链路走通，但没拿到凭据", ChainResult(ChainOutcome.Success, hopCount = 5), expected = Outcome.Failed(ReconnectResult.SELF_CHECK_FAILED), traceResult = ReconnectResult.SELF_CHECK_FAILED, traceReason = Reason.UNKNOWN),
        )
        cases.forEach { case ->
            try {
                checkMapping(case)
            } catch (e: RuntimeException) {
                // 把用例名带到报错里
                throw AssertionError("「${case.name}」：${e.message}", e)
            }
        }
    }

    @Test
    fun `stopping at the cas login page brings in the silent relogin and maps its outcomes`() {
        val unrecoverable = Outcome.Failed(ReconnectResult.CAS_UNRECOVERABLE)
        val cases = listOf(
            Mapping("重登成功，重走通过", LOGIN_PAGE, RELOGGED_IN, REACHED, expected = Outcome.Success, traceResult = ReconnectResult.OK, traceReason = Reason.NONE),
            Mapping("重登成功，重走还停在登录页", LOGIN_PAGE, RELOGGED_IN, LOGIN_PAGE, expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.UNKNOWN),
            Mapping("重登要验证码", LOGIN_PAGE, ReloginOutcome.Suspended(SuspendReason.CAPTCHA_REQUIRED), expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.CAPTCHA_REQUIRED),
            Mapping("重登密码错", LOGIN_PAGE, ReloginOutcome.Suspended(SuspendReason.WRONG_PASSWORD), expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.WRONG_PASSWORD),
            Mapping("登录页变了", LOGIN_PAGE, ReloginOutcome.Suspended(SuspendReason.PAGE_CHANGED), expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.PAGE_CHANGED),
            Mapping("挂起原因认不出", LOGIN_PAGE, ReloginOutcome.Suspended(null), expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.SUSPENDED),
            Mapping("重登冷却中", LOGIN_PAGE, ReloginOutcome.Cooling(until = 0L), expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.COOLING),
            Mapping("没存密码", LOGIN_PAGE, ReloginOutcome.NotConfigured, expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.NOT_CONFIGURED),
            Mapping("重登没网", LOGIN_PAGE, ReloginOutcome.Network, expected = Outcome.Failed(ReconnectResult.OFFLINE), traceResult = ReconnectResult.OFFLINE, traceReason = Reason.NETWORK),
            Mapping("重登未分类", LOGIN_PAGE, ReloginOutcome.Unknown, expected = unrecoverable, traceResult = ReconnectResult.CAS_UNRECOVERABLE, traceReason = Reason.UNKNOWN),
        )
        cases.forEach { case ->
            try {
                checkMapping(case)
            } catch (e: RuntimeException) {
                // 把用例名带到报错里
                throw AssertionError("「${case.name}」：${e.message}", e)
            }
        }
    }

    @Test
    fun `a chain that breaks or cannot be configured maps to offline or chain failed`() {
        val cases = listOf(
            Mapping("链路没网", CHAIN_OFFLINE, expected = Outcome.Failed(ReconnectResult.OFFLINE), traceResult = ReconnectResult.OFFLINE, traceReason = Reason.NETWORK),
            Mapping("去向不在白名单", NOT_ALLOWED, expected = Outcome.Failed(ReconnectResult.CHAIN_FAILED), traceResult = ReconnectResult.CHAIN_FAILED, traceReason = Reason.UNKNOWN),
            Mapping("跳数用完", HOPS_USED_UP, expected = Outcome.Failed(ReconnectResult.CHAIN_FAILED), traceResult = ReconnectResult.CHAIN_FAILED, traceReason = Reason.UNKNOWN),
            Mapping("没有去向", NO_LOCATION, expected = Outcome.Failed(ReconnectResult.CHAIN_FAILED), traceResult = ReconnectResult.CHAIN_FAILED, traceReason = Reason.UNKNOWN),
            Mapping("链路说域名没配置", CHAIN_NOT_CONFIGURED, expected = Outcome.Failed(ReconnectResult.CHAIN_FAILED), traceResult = ReconnectResult.CHAIN_FAILED, traceReason = Reason.UNKNOWN),
        )
        cases.forEach { case ->
            try {
                checkMapping(case)
            } catch (e: RuntimeException) {
                // 把用例名带到报错里
                throw AssertionError("「${case.name}」：${e.message}", e)
            }
        }
    }

    @Test
    fun `a passed self check saves the credential in the same format as the connect page`() = runTest {
        val harness = harness(FakeTicketExchange { REACHED })

        harness.reconnector.reconnect()

        coVerify(exactly = 1) { harness.prefs.saveTronClassConnection(FAKE_TRON_COOKIES, FAKE_BASE) }
    }

    @Test
    fun `a failed self check still leaves the fresh credential saved and nothing else`() = runTest {
        val harness = harness(FakeTicketExchange { REACHED }, pollOnce = { TronClassPollResult.SessionExpired })

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Failed(ReconnectResult.SELF_CHECK_FAILED), outcome)
        // 新凭据已经存下，下次轮询用的是它。自检没过只是这一次不算成功
        coVerify(exactly = 1) { harness.prefs.saveTronClassConnection(FAKE_TRON_COOKIES, FAKE_BASE) }
        coVerify(exactly = 0) { harness.alerter.reset() }
    }

    @Test
    fun `a self check that throws counts as not passed`() = runTest {
        val harness = harness(
            FakeTicketExchange { REACHED },
            pollOnce = { throw IllegalStateException("https://evil.example.invalid/?ticket=FAKE-TRON-SESSION-DDD") },
        )

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Failed(ReconnectResult.SELF_CHECK_FAILED), outcome)
        assertEquals(Reason.UNKNOWN, harness.recordedTrace().reason)
    }

    // ================ 串联静默重登 ================

    @Test
    fun `the chain holds the relogin lock and the lock is let go before relogging in`() = runTest {
        val gate = FakeReloginGate()
        val exchange = FakeTicketExchange { call ->
            gate.events += "链路$call"
            if (call == 1) LOGIN_PAGE else REACHED
        }
        val harness = harness(exchange, gate)

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Success, outcome)
        // 顺序：握锁走链路、放锁、重登、再握锁重走。重登那把锁不可重入，握着它去重登会死等
        assertEquals(listOf("握锁", "链路1", "放锁", "重登", "握锁", "链路2", "放锁"), gate.events)
    }

    @Test
    fun `a chain that goes straight through never touches the relogin`() = runTest {
        val gate = FakeReloginGate()
        val harness = harness(FakeTicketExchange { REACHED }, gate)

        harness.reconnector.reconnect()

        assertEquals(listOf("握锁", "放锁"), gate.events)
    }

    @Test
    fun `after a successful relogin the second walk runs under the lock again`() = runTest {
        val gate = FakeReloginGate()
        var heldDuringSecondWalk = -1
        val exchange = FakeTicketExchange { call ->
            if (call == 1) {
                LOGIN_PAGE
            } else {
                heldDuringSecondWalk = gate.events.count { it == "握锁" } - gate.events.count { it == "放锁" }
                REACHED
            }
        }
        val harness = harness(exchange, gate)

        harness.reconnector.reconnect()

        assertEquals(1, heldDuringSecondWalk)
    }

    // ================ 没网、域名兜底 ================

    @Test
    fun `without network nothing is sent and nothing is relogged`() = runTest {
        val gate = FakeReloginGate()
        val exchange = FakeTicketExchange { error("没网不该发请求") }
        val harness = harness(exchange, gate, online = false)

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Failed(ReconnectResult.OFFLINE), outcome)
        assertEquals(0, exchange.calls)
        assertTrue(gate.events.isEmpty())
        assertEquals(Reason.NETWORK, harness.recordedTrace().reason)
    }

    @Test
    fun `a missing domain is looked up and saved before the chain starts`() = runTest {
        val harness = harness(FakeTicketExchange { REACHED }, baseUrl = "", lookupBaseUrl = { "  $LOOKED_UP_BASE  " })
        // 存下之后偏好里读到的是新值，真机的偏好存储也是这样
        coEvery { harness.prefs.saveTronClassBaseUrl(any()) } coAnswers {
            every { harness.prefs.tronClassBaseUrl } returns flowOf(firstArg<String>())
        }

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Success, outcome)
        coVerify(exactly = 1) { harness.prefs.saveTronClassBaseUrl("https://course-online.example.edu.cn") }
        // 连接存下的地址就是新查到的那个
        coVerify(exactly = 1) { harness.prefs.saveTronClassConnection(FAKE_TRON_COOKIES, "https://course-online.example.edu.cn") }
    }

    @Test
    fun `a missing domain that cannot be looked up fails without sending`() = runTest {
        val exchange = FakeTicketExchange { error("查不到域名不该发请求") }
        val harness = harness(exchange, baseUrl = null, lookupBaseUrl = { null })

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Failed(ReconnectResult.CHAIN_FAILED), outcome)
        val trace = harness.recordedTrace()
        assertEquals(ReconnectResult.CHAIN_FAILED, trace.outcome)
        assertEquals(Reason.NOT_CONFIGURED, trace.reason)
        assertEquals(0, exchange.calls)
        coVerify(exactly = 0) { harness.prefs.saveTronClassBaseUrl(any()) }
    }

    @Test
    fun `a domain lookup that throws counts as not found and leaks nothing in the log`() = runTest {
        val exchange = FakeTicketExchange { error("查域名出错不该发请求") }
        val harness = harness(
            exchange,
            baseUrl = "",
            lookupBaseUrl = { throw IllegalStateException("https://ids.chd.edu.cn/?FAKE-CAS-TICKET-AAA") },
        )

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Failed(ReconnectResult.CHAIN_FAILED), outcome)
        assertEquals(Reason.NOT_CONFIGURED, harness.recordedTrace().reason)
        assertEquals(0, exchange.calls)
        assertTrue(harness.logs.any { it.startsWith("查畅课域名没成功（") })
    }

    @Test
    fun `a configured domain is used as is and nothing is looked up`() = runTest {
        var lookups = 0
        val harness = harness(FakeTicketExchange { REACHED }, lookupBaseUrl = { lookups++; LOOKED_UP_BASE })

        harness.reconnector.reconnect()

        assertEquals(0, lookups)
        coVerify(exactly = 0) { harness.prefs.saveTronClassBaseUrl(any()) }
    }

    // ================ 单飞与总超时 ================

    @Test
    fun `callers that arrive during a run wait for it instead of starting another`() = runTest {
        val release = CompletableDeferred<Unit>()
        val exchange = FakeTicketExchange { release.await(); REACHED }
        val harness = harness(exchange)
        val first = async { harness.reconnector.reconnect() }
        val second = async { harness.reconnector.reconnect() }
        runCurrent()

        // 两边都在等，链路只走了一次
        assertEquals(1, exchange.calls)

        release.complete(Unit)
        assertEquals(Outcome.Success, first.await())
        assertEquals(Outcome.Success, second.await())
        assertEquals(1, exchange.calls)
        harness.recordedTrace()

        // 那一次结束后再来，是新一轮
        assertEquals(Outcome.Success, harness.reconnector.reconnect())
        assertEquals(2, exchange.calls)
    }

    @Test
    fun `the total timeout ends a chain that never answers`() = runTest {
        val exchange = FakeTicketExchange { awaitCancellation() }
        val harness = harness(exchange)

        val outcome = harness.reconnector.reconnect()

        assertEquals(Outcome.Failed(ReconnectResult.CHAIN_TIMEOUT), outcome)
        val trace = harness.recordedTrace()
        assertEquals(ReconnectResult.CHAIN_TIMEOUT, trace.outcome)
        assertEquals(Reason.UNKNOWN, trace.reason)
        coVerify(exactly = 0) { harness.alerter.reset() }
    }

    @Test
    fun `the total timeout cancels the request the real client has in flight`() = runTest {
        // 真客户端对假服务器：对方收到请求后一直不回应。总超时到了要把这个请求取消掉，
        // 而不是挂到客户端自己的读取超时
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val local = server.url("/")
            val http = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val original = chain.request()
                    chain.proceed(
                        original.newBuilder()
                            .url(original.url.newBuilder().scheme(local.scheme).host(local.host).port(local.port).build())
                            .build()
                    )
                }
                // 保险：万一取消没把连接断掉，读取超时到点也会断，测试不至于挂死
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
            val logs = mutableListOf<String>()
            val real = TronClassTicketClient(
                tronClassBaseUrl = { FAKE_BASE },
                readCasCookies = { FAKE_CAS_COOKIES },
                client = http,
                logger = { logs += it },
            )
            val harness = harness(real)
            val pending = async { harness.reconnector.reconnect() }
            runCurrent()
            // 等假服务器真的收到请求，再让虚拟时间走到总超时
            assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)

            assertEquals(Outcome.Failed(ReconnectResult.CHAIN_TIMEOUT), pending.await())
            assertEquals(ReconnectResult.CHAIN_TIMEOUT, harness.recordedTrace().outcome)
            assertEquals(1, server.requestCount)
            // 客户端自己的日志里没有地址
            logs.forEach { assertFalse(it, it.contains("http") || it.contains("FAKE-")) }
        } finally {
            server.shutdown()
        }
    }

    // ================ 日志红线 ================

    /** 日志行只允许六种写法 */
    private val allowedLineShapes = listOf(
        Regex("^没网，不发请求$"),
        Regex("^查畅课域名没成功（[A-Za-z]+）$"),
        Regex("^畅课域名没配置，也查不到$"),
        Regex("^走到统一认证登录页，先静默重登再重走一遍$"),
        Regex("^自检没过（[A-Z_]+）$"),
        Regex("^自动重连结束：结果=[a-z_]+，耗时\\d+毫秒$"),
    )

    private class Branch(val name: String, val build: suspend TestScope.() -> Harness)

    @Test
    fun `logs of every branch match the allowed shapes and carry no credential or address`() = runTest {
        val branches = listOf(
            Branch("走通") { harness(FakeTicketExchange { REACHED }) },
            Branch("停在登录页，重登要验证码") {
                harness(FakeTicketExchange { LOGIN_PAGE }, FakeReloginGate(ReloginOutcome.Suspended(SuspendReason.CAPTCHA_REQUIRED)))
            },
            Branch("停在登录页，重登没网") {
                harness(FakeTicketExchange { LOGIN_PAGE }, FakeReloginGate(ReloginOutcome.Network))
            },
            Branch("链路没网") { harness(FakeTicketExchange { CHAIN_OFFLINE }) },
            Branch("自检没过") {
                harness(FakeTicketExchange { REACHED }, pollOnce = { TronClassPollResult.NetworkError("https://evil.example.invalid") })
            },
            Branch("设备没网") { harness(FakeTicketExchange { error("不该发请求") }, online = false) },
            Branch("域名查不到") { harness(FakeTicketExchange { error("不该发请求") }, baseUrl = "", lookupBaseUrl = { null }) },
            Branch("查域名出错") {
                harness(
                    FakeTicketExchange { error("不该发请求") },
                    baseUrl = "",
                    lookupBaseUrl = { throw IllegalStateException("https://ids.chd.edu.cn/") },
                )
            },
        )

        for (branch in branches) {
            val build = branch.build
            val harness = build()
            harness.reconnector.reconnect()

            assertTrue("${branch.name} 没记日志", harness.logs.isNotEmpty())
            harness.logs.forEach { message ->
                assertTrue("${branch.name} 的日志行写法不对：$message", allowedLineShapes.any { it.matches(message) })
                FORBIDDEN_IN_LOGS.forEach { fragment ->
                    assertFalse("${branch.name} 的日志里出现了「$fragment」：$message", message.contains(fragment))
                }
            }
        }
    }
}
