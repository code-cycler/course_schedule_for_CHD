package com.example.course_schedule_for_chd_v002.util

import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * [v159] 日志导出末尾「静默同步留痕」一节的单测（契约层 §2.2 第 9 条；构建层 S0.3 第 7 条）。
 *
 * - 按日期顺序并入全部留痕文件，每个文件一个小标题；
 * - 目录不存在或没有留痕时写一行说明；
 * - 只带出符合白名单的行，小标题里的条数只数带出去的；
 * - 读不了的文件只报日期，不报路径，不报异常文字。
 */
class LogExporterTraceSectionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val dir: File get() = File(tmp.root, SyncTraceStore.DIR_NAME)

    /** 留痕行里的毫秒时间戳是 13 位。用例里用「基数 + 小偏移」造时间戳，方便比较先后 */
    private val baseT = 1_734_690_000_000L

    private fun line(t: Long, result: String = "no_update", reason: String = "none") =
        """{"t":${baseT + t},"src":"sync","result":"$result","reason":"$reason","ms":5}"""

    private fun traceFile(date: String): File =
        File(dir, "trace-$date.jsonl").apply { parentFile!!.mkdirs() }

    private fun jsonLines(section: String): List<String> =
        section.lines().filter { it.startsWith("""{"t":""") }

    @Test
    fun `section merges trace files in date order with one date header each`() {
        traceFile("2026-12-19").writeText(line(3, "update_found") + "\n")
        traceFile("2026-12-17").writeText(line(1) + "\n")
        traceFile("2026-12-18").writeText(line(2) + "\n" + line(22, "offline", "network") + "\n")
        File(dir, "notes.txt").writeText("unrelated content must not appear\n")

        val section = LogExporter.buildTraceExportSection(dir)

        val lines = section.lines()
        assertTrue(lines.contains("========== 静默同步留痕 =========="))
        assertTrue(lines.any { it.startsWith("# 字段：") })
        assertEquals(
            listOf("# 2026-12-17（1 条）", "# 2026-12-18（2 条）", "# 2026-12-19（1 条）"),
            lines.filter { it.startsWith("# 2026-") },
        )
        assertEquals(
            listOf(line(1), line(2), line(22, "offline", "network"), line(3, "update_found")),
            jsonLines(section),
        )
        assertFalse(section.contains("unrelated content"))
    }

    @Test
    fun `section says there are no records when nothing was traced yet`() {
        assertTrue(LogExporter.buildTraceExportSection(dir).contains("(暂无留痕记录)"))

        dir.mkdirs()
        assertTrue(LogExporter.buildTraceExportSection(dir).contains("(暂无留痕记录)"))
    }

    @Test
    fun `section drops lines that fail the whitelist and counts only the kept ones`() {
        traceFile("2026-12-19").writeText(
            line(1) + "\n" +
                """{"t":${baseT + 2},"src":"sync","result":"no_update","reason":"none","ms":5,"extra":1}""" + "\n" +
                "\n" +
                line(3, "offline", "network") + "\n"
        )

        val section = LogExporter.buildTraceExportSection(dir)

        assertTrue(section.contains("# 2026-12-19（2 条）"))
        assertFalse(section.contains("extra"))
        assertEquals(listOf(line(1), line(3, "offline", "network")), jsonLines(section))
    }

    @Test
    fun `section reports a read failure with the date only, never the path or exception text`() {
        // 让某个「留痕文件」其实是个目录：读它必然失败。目录名里放一个金丝雀当假登录态
        val canary = "FAKE_SESSION_TOKEN_7f3a"
        val trappedDir = File(tmp.root, "$canary/${SyncTraceStore.DIR_NAME}")
        File(trappedDir, "trace-2026-12-19.jsonl").apply { mkdirs() }
        File(trappedDir, "trace-2026-12-18.jsonl").writeText(line(1) + "\n")

        val section = LogExporter.buildTraceExportSection(trappedDir)

        assertTrue(section.contains("# 2026-12-18（1 条）"))
        assertTrue(section.contains("# 2026-12-19（读取失败）"))
        assertFalse(section, section.contains(canary))
        assertFalse(section, section.contains(tmp.root.absolutePath))
        assertEquals(listOf(line(1)), jsonLines(section))
    }
}
