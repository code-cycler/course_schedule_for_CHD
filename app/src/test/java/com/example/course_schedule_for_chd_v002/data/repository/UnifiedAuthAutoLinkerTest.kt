package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v202] 保存统一认证账密后的后台联动器单测。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedAuthAutoLinkerTest {

    @Test
    fun `triggers both schedule callback and tronclass reconnect on save`() = runTest {
        var scheduleRefreshed = false
        var reconnectCalls = 0
        val logs = mutableListOf<String>()
        val linker = UnifiedAuthAutoLinker(
            reconnectTronClass = {
                reconnectCalls++
                TronClassReconnector.Outcome.Success
            },
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            logger = { logs += it },
        )

        linker.onCredentialsSaved { scheduleRefreshed = true }

        assertTrue(scheduleRefreshed)
        assertEquals(1, reconnectCalls)
        assertTrue(logs.single().contains("已自动连接畅课"))
    }

    @Test
    fun `failed reconnect logs category cleanly without throwing`() = runTest {
        val logs = mutableListOf<String>()
        val linker = UnifiedAuthAutoLinker(
            reconnectTronClass = { TronClassReconnector.Outcome.Failed(ReconnectResult.OFFLINE) },
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            logger = { logs += it },
        )

        linker.onCredentialsSaved()

        assertTrue(logs.single().contains(ReconnectResult.OFFLINE.wire))
    }

    @Test
    fun `exception during reconnect is caught and logged by class name only`() = runTest {
        val logs = mutableListOf<String>()
        val linker = UnifiedAuthAutoLinker(
            reconnectTronClass = { throw IllegalStateException("SECRET_TOKEN_SHOULD_NOT_LEAK") },
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            logger = { logs += it },
        )

        linker.onCredentialsSaved()

        assertTrue(logs.single().contains("IllegalStateException"))
        assertTrue(!logs.single().contains("SECRET_TOKEN_SHOULD_NOT_LEAK"))
    }
}
