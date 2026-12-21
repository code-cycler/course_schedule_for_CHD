package com.example.course_schedule_for_chd_v002.service.checkin.polling

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.PrecheckResult
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v178] 课前预热先自检的单测（构建层 S3b「课前预热先自检」；契约层 §2.3「触发二：课前预热」）。
 *
 * 分流表全分支，含「域名未配置」的三种情况。每条留痕的来源与分类也逐项核对。
 * 自检请求与查域名都换成替身，不联网。测试数据全是假的
 */
class PreClassSelfCheckTest {

    private companion object {
        const val FAKE_BASE = "https://course-online.example.invalid"
        const val LOOKED_UP_BASE = "https://course-online.example.edu.cn/"
    }

    private val prefs = mockk<UserPreferences>(relaxed = true)
    private val traceStore = mockk<SyncTraceStore>(relaxed = true)
    private val reconnector = mockk<TronClassReconnector>()
    private val logs = mutableListOf<String>()
    private var pollCount = 0

    /** 被测对象。自检请求、查域名都换成替身；IO 调度器用本次测试的调度器，虚拟时间才对得上 */
    private fun TestScope.check(
        pollOnce: suspend () -> TronClassPollResult = { pollCount++; TronClassPollResult.NoActiveCheckIn },
        lookupBaseUrl: suspend () -> String? = { null },
        baseUrl: String? = FAKE_BASE,
    ): PreClassSelfCheck {
        coEvery { prefs.tronClassBaseUrl } returns flowOf(baseUrl)
        coEvery { reconnector.reconnect() } returns TronClassReconnector.Outcome.Failed(ReconnectResult.CHAIN_FAILED)
        return PreClassSelfCheck(
            prefs = prefs,
            pollOnce = pollOnce,
            lookupBaseUrl = lookupBaseUrl,
            reconnector = reconnector,
            traceStore = traceStore,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            logger = { logs += it },
        )
    }

    /** 这次自检记下的那一条留痕（同时核对只记了一条） */
    private fun recordedTrace(): SyncTraceStore.Entry.Precheck {
        val captured = slot<SyncTraceStore.Entry>()
        coVerify(exactly = 1) { traceStore.record(capture(captured)) }
        return captured.captured as SyncTraceStore.Entry.Precheck
    }

    // ================ 域名 ================

    @Test
    fun `a configured domain is used as is and nothing is looked up`() = runTest {
        coEvery { prefs.tronClassBaseUrl } returns flowOf(FAKE_BASE)
        var lookups = 0
        val selfCheck = check(lookupBaseUrl = { lookups++; LOOKED_UP_BASE })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        assertEquals(0, lookups)
        coVerify(exactly = 0) { prefs.saveTronClassBaseUrl(any()) }
    }

    @Test
    fun `a missing domain is looked up, saved and the self check goes on`() = runTest {
        val selfCheck = check(lookupBaseUrl = { "  $LOOKED_UP_BASE  " }, baseUrl = "")

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        // 存下时去掉首尾空白与末尾斜杠
        coVerify(exactly = 1) { prefs.saveTronClassBaseUrl("https://course-online.example.edu.cn") }
        assertEquals(1, pollCount)
    }

    @Test
    fun `a blank configured domain counts as missing`() = runTest {
        val selfCheck = check(lookupBaseUrl = { LOOKED_UP_BASE }, baseUrl = "   ")

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        coVerify(exactly = 1) { prefs.saveTronClassBaseUrl(any()) }
    }

    @Test
    fun `a missing domain that cannot be looked up reminds and never polls`() = runTest {
        val selfCheck = check(lookupBaseUrl = { null }, baseUrl = null)

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.Remind, decision)
        assertEquals(0, pollCount)
        // 不算没网：记其它错误加未配置
        recordedTrace().let {
            assertEquals(PrecheckResult.OTHER_ERROR, it.outcome)
            assertEquals(Reason.NOT_CONFIGURED, it.reason)
        }
    }

    @Test
    fun `a domain lookup that throws is treated the same as not found`() = runTest {
        val selfCheck = check(lookupBaseUrl = { throw IllegalStateException("FAKE_LOOKUP_FAILED") }, baseUrl = "")

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.Remind, decision)
        assertEquals(0, pollCount)
        assertTrue(logs.any { it.contains("IllegalStateException") })
        assertTrue(logs.none { it.contains("FAKE_LOOKUP_FAILED") })
    }

    // ================ 自检结果分流 ================

    @Test
    fun `no active check-in starts polling and traces ok`() = runTest {
        val selfCheck = check()

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        recordedTrace().let {
            assertEquals(PrecheckResult.OK, it.outcome)
            assertEquals(Reason.NONE, it.reason)
        }
    }

    @Test
    fun `a found check-in also starts polling and traces ok`() = runTest {
        val selfCheck = check(pollOnce = { TronClassPollResult.FoundCheckIn(emptyList(), "{}") })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        assertEquals(PrecheckResult.OK, recordedTrace().outcome)
    }

    @Test
    fun `no network starts polling, traces offline and does not remind`() = runTest {
        val selfCheck = check(pollOnce = { TronClassPollResult.NetworkError("FAKE_HOST_UNREACHABLE") })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        recordedTrace().let {
            assertEquals(PrecheckResult.OFFLINE, it.outcome)
            assertEquals(Reason.NETWORK, it.reason)
        }
        coVerify(exactly = 0) { reconnector.reconnect() }
    }

    @Test
    fun `a self check that throws counts as no network`() = runTest {
        val selfCheck = check(pollOnce = { throw IllegalStateException("FAKE_POLL_BOOM") })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        assertEquals(PrecheckResult.OFFLINE, recordedTrace().outcome)
        assertEquals(Reason.NETWORK, recordedTrace().reason)
        assertTrue(logs.none { it.contains("FAKE_POLL_BOOM") })
    }

    @Test
    fun `a self check past the budget counts as no network`() = runTest {
        val selfCheck = check(pollOnce = {
            delay(PreClassSelfCheck.SELF_CHECK_BUDGET_MS + 1)
            pollCount++
            TronClassPollResult.NoActiveCheckIn
        })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        assertEquals(PrecheckResult.OFFLINE, recordedTrace().outcome)
    }

    @Test
    fun `an unknown response starts polling and traces other error`() = runTest {
        val selfCheck = check(pollOnce = { TronClassPollResult.ParseError("FAKE_SHAPE", "{}") })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        recordedTrace().let {
            assertEquals(PrecheckResult.OTHER_ERROR, it.outcome)
            assertEquals(Reason.UNKNOWN, it.reason)
        }
    }

    @Test
    fun `an expired session with a failed reconnect reminds and does not poll again`() = runTest {
        var polls = 0
        val selfCheck = check(pollOnce = { polls++; TronClassPollResult.SessionExpired })

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.Remind, decision)
        assertEquals(1, polls)
        coVerify(exactly = 1) { reconnector.reconnect() }
        recordedTrace().let {
            assertEquals(PrecheckResult.EXPIRED, it.outcome)
            assertEquals(Reason.NONE, it.reason)
        }
    }

    @Test
    fun `an expired session with a successful reconnect starts polling`() = runTest {
        val selfCheck = check(pollOnce = { TronClassPollResult.SessionExpired })
        coEvery { reconnector.reconnect() } returns TronClassReconnector.Outcome.Success

        val decision = selfCheck.run()

        assertEquals(PreClassSelfCheck.Decision.StartPolling, decision)
        assertEquals(PrecheckResult.EXPIRED, recordedTrace().outcome)
    }

    @Test
    fun `only expired sessions trigger a reconnect`() = runTest {
        val selfCheck = check()

        selfCheck.run()

        coVerify(exactly = 0) { reconnector.reconnect() }
    }

    // ================ 留痕 ================

    @Test
    fun `every self check leaves exactly one trace`() = runTest {
        val outcomes = listOf(
            TronClassPollResult.NoActiveCheckIn,
            TronClassPollResult.NetworkError("x"),
            TronClassPollResult.ParseError("x", "{}"),
            TronClassPollResult.SessionExpired,
        )
        for (outcome in outcomes) {
            val selfCheck = check(pollOnce = { outcome })
            selfCheck.run()
        }

        coVerify(exactly = outcomes.size) { traceStore.record(any()) }
    }

    @Test
    fun `a missing domain leaves exactly one trace too`() = runTest {
        val selfCheck = check(lookupBaseUrl = { null }, baseUrl = null)

        selfCheck.run()

        recordedTrace()
    }

    // ================ 日志 ================

    @Test
    fun `logs carry categories only`() = runTest {
        val selfCheck = check(
            pollOnce = { TronClassPollResult.NetworkError("FAKE_SECRET_IN_MESSAGE") },
            lookupBaseUrl = { null },
        )

        selfCheck.run()

        assertTrue(logs.isNotEmpty())
        assertTrue(logs.none { it.contains("FAKE_SECRET_IN_MESSAGE") })
        assertTrue(logs.none { it.contains(FAKE_BASE) })
    }
}
