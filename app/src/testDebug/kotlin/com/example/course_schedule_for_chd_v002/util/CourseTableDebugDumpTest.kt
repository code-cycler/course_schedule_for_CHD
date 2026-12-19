package com.example.course_schedule_for_chd_v002.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [v164] 调试包课表诊断输出的单元测试（构建层 S1 甲第 5 条）。本文件只在 testDebug 源集里，只对调试包跑。
 *
 * 课表数据与整页源码成对写进目录，用同一个时间戳配对；目录里最多留最近几对。
 */
class CourseTableDebugDumpTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-19 12:00:00.000 */
    private val base = 1_797_681_600_000L

    private fun stampOf(offsetMillis: Long): String =
        java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.US).format(java.util.Date(base + offsetMillis))

    private fun names(dir: File): List<String> = dir.listFiles()!!.map { it.name }.sorted()

    @Test
    fun `writes a pair with the same stamp`() {
        val dir = File(tmp.root, "debug_dump")

        val pairs = CourseTableDebugDump.saveToDir(dir, """{"unitCount":11}""", "<html>页</html>", base)

        assertEquals(1, pairs)
        assertEquals(
            listOf("${stampOf(0)}${CourseTableDebugDump.PAGE_SUFFIX}", "${stampOf(0)}${CourseTableDebugDump.TABLE_SUFFIX}"),
            names(dir)
        )
        assertEquals("""{"unitCount":11}""", File(dir, "${stampOf(0)}${CourseTableDebugDump.TABLE_SUFFIX}").readText())
        assertEquals("<html>页</html>", File(dir, "${stampOf(0)}${CourseTableDebugDump.PAGE_SUFFIX}").readText())
    }

    @Test
    fun `keeps only the newest three pairs`() {
        val dir = File(tmp.root, "debug_dump")

        var pairs = 0
        for (i in 0..4) {
            pairs = CourseTableDebugDump.saveToDir(dir, "表 $i", "页 $i", base + i * 60_000L)
        }

        assertEquals(CourseTableDebugDump.KEEP_PAIRS, pairs)
        val kept = names(dir)
        assertEquals(6, kept.size)
        // 最旧的两对删了，最近的三对都在，且每一对的表文件和页文件时间戳相同
        for (i in 0..1) {
            assertFalse(kept.any { it.startsWith(stampOf(i * 60_000L)) })
        }
        for (i in 2..4) {
            val stamp = stampOf(i * 60_000L)
            assertTrue(kept.contains(stamp + CourseTableDebugDump.TABLE_SUFFIX))
            assertTrue(kept.contains(stamp + CourseTableDebugDump.PAGE_SUFFIX))
        }
        assertEquals("表 4", File(dir, "${stampOf(4 * 60_000L)}${CourseTableDebugDump.TABLE_SUFFIX}").readText())
    }

    @Test
    fun `removes unpaired halves stray temp files and anything else in the folder`() {
        val dir = tmp.newFolder("debug_dump")
        File(dir, "20260101_000000_000${CourseTableDebugDump.TABLE_SUFFIX}").writeText("半个表")
        File(dir, "20260101_000001_000${CourseTableDebugDump.PAGE_SUFFIX}").writeText("半个页")
        File(dir, "note.txt").writeText("别的文件")
        File(dir, "20260101_000002_000${CourseTableDebugDump.TABLE_SUFFIX}.tmp").writeText("没写完的")

        val pairs = CourseTableDebugDump.saveToDir(dir, "表", "页", base)

        assertEquals(1, pairs)
        assertEquals(
            listOf("${stampOf(0)}${CourseTableDebugDump.PAGE_SUFFIX}", "${stampOf(0)}${CourseTableDebugDump.TABLE_SUFFIX}"),
            names(dir)
        )
    }
}
