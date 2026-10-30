package com.example.course_schedule_for_chd_v002.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v148] v4 D1 logRaw 通道行长单测（grill W01 Q9，F014 step 6）：
 * 响应原文行 4KB 上限（超限截断带标记）；常规行维持现状（不截断）。
 */
class AppLoggerRawLineTest {

    @Test
    fun `raw line within limit passes through unchanged`() {
        val line = "a".repeat(AppLogger.RAW_LINE_MAX)
        assertEquals(line, AppLogger.capRawLine(line))
    }

    @Test
    fun `raw line beyond limit truncated with marker carrying original length`() {
        val line = "b".repeat(AppLogger.RAW_LINE_MAX + 1000)
        val capped = AppLogger.capRawLine(line)
        assertEquals(AppLogger.RAW_LINE_MAX, capped.length - "…[RAW_TRUNCATED len=${line.length}]".length)
        assertTrue(capped.endsWith("…[RAW_TRUNCATED len=${line.length}]"))
    }

    @Test
    fun `marker contains original length for forensics`() {
        val line = "c".repeat(9999)
        val capped = AppLogger.capRawLine(line)
        assertTrue(capped.contains("len=9999"))
    }

    @Test
    fun `short lines never touched`() {
        assertEquals("{\"id\":1}", AppLogger.capRawLine("{\"id\":1}"))
        assertEquals("", AppLogger.capRawLine(""))
    }

    @Test
    fun `regular log methods apply no cap - current behavior preserved`() {
        // grill Q9「常规行维持现状上限」：现状 = AppLogger 对 d/i/w/e 不做任何截断——
        // 用超长消息走常规通道构造 LogEntry 后从缓存读回，验证全文保留（未引入新上限）
        val longMsg = "x".repeat(AppLogger.RAW_LINE_MAX + 500)
        AppLogger.i("RawLineTest", longMsg)
        val stored = AppLogger.getAllLogs().lastOrNull { it.tag == "RawLineTest" }
        assertTrue("常规行不得被新引入的截断缩水", stored != null && stored.message.length == longMsg.length)
        assertFalse(stored!!.message.contains("RAW_TRUNCATED"))
    }
}
