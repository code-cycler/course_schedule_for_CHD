package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v178] 自动重连入口的单测（构建层 S3b 的占位）。
 *
 * 守的是占位的两条：不联网，总是失败。构建层 S3c 换成真实现时，这个文件按新实现重写
 */
class TronClassReconnectorTest {

    @Test
    fun `the placeholder always fails without touching the network`() = runTest {
        val logs = mutableListOf<String>()
        val reconnector = TronClassReconnector(logger = { logs += it })

        val first = reconnector.reconnect()
        val second = reconnector.reconnect()

        assertEquals(TronClassReconnector.Outcome.Failed(ReconnectResult.CHAIN_FAILED), first)
        assertEquals(first, second)
        assertEquals(2, logs.size)
    }

    @Test
    fun `the placeholder log says it is a placeholder and carries no account data`() = runTest {
        val logs = mutableListOf<String>()

        TronClassReconnector(logger = { logs += it }).reconnect()

        assertTrue(logs.single().contains("占位"))
        listOf("密码", "session", "cookie", "token").forEach { word ->
            assertTrue("日志里不该出现「$word」", logs.single().contains(word).not())
        }
    }
}
