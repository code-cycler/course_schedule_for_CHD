package com.example.course_schedule_for_chd_v002.data.local.trace

import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Entry
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.PrecheckResult
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.SyncResult
import com.example.course_schedule_for_chd_v002.util.LogExporter
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * [v159] SyncTraceStore 单测（契约层 §2.2 十条硬约束；构建层 S0.3 与 §4「留痕与日志红线的三层证明」）。
 * 目录、时钟、时区、日志器全部注入，纯 JVM。
 *
 * - 每行匹配白名单，结果与原因都在枚举里，来源与结果搭配得当；
 * - 每天一个文件、追加写、五个字段顺序固定（含构建层文档给的那一行样例）；
 * - 写入后删掉超过 35 天的文件，不认识的文件不碰；
 * - 写失败只记日志、不抛，日志里没有异常文字；
 * - 金丝雀：假账号、假密码、假登录态塞进失败的异常文字和被改坏的留痕行，日志与导出内容里零出现。
 */
class SyncTraceStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 2024-12-20 19:00（东八区） */
    private var nowMs = 1_734_690_000_000L
    private val logs = mutableListOf<String>()
    private val zone = ZoneId.of("Asia/Shanghai")

    /** 金丝雀：假账号、假密码、假登录态。全部是编造值，任何输出里都不该出现 */
    private val canaries = listOf("FAKE_ACCOUNT_00000000", "FAKE_PASSWORD_Zz9", "FAKE_SESSION_TOKEN_7f3a")

    private val dir: File get() = File(tmp.root, SyncTraceStore.DIR_NAME)

    private fun store(dir: File = this.dir, logger: MutableList<String> = logs) = SyncTraceStore(
        dir = dir,
        now = { nowMs },
        zone = zone,
        logger = { logger += it },
    )

    private fun today(): LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    private fun traceFile(date: LocalDate): File = File(dir, SyncTraceStore.fileName(date))

    // ================ 行格式 ================

    @Test
    fun `record writes exactly the five-field sample line from the build doc`() {
        store().record(Entry.Sync(SyncResult.NO_UPDATE, Reason.NONE, ms = 842))

        val file = traceFile(LocalDate.of(2024, 12, 20))
        assertTrue(file.isFile)
        assertEquals(
            """{"t":1734690000000,"src":"sync","result":"no_update","reason":"none","ms":842}""" + "\n",
            file.readText(),
        )
    }

    @Test
    fun `every written line matches the whitelist and pairs a source with its own results`() {
        val store = store()
        val entries = buildList {
            for (outcome in SyncResult.entries) for (reason in Reason.entries) add(Entry.Sync(outcome, reason, 1))
            for (outcome in PrecheckResult.entries) for (reason in Reason.entries) add(Entry.Precheck(outcome, reason, 2))
            for (outcome in ReconnectResult.entries) for (reason in Reason.entries) add(Entry.Reconnect(outcome, reason, 3))
        }
        entries.forEach { store.record(it) }

        val lines = traceFile(today()).readLines()
        assertEquals(entries.size, lines.size)
        lines.zip(entries).forEach { (line, entry) ->
            assertTrue(line, SyncTraceStore.isWellFormedLine(line))
            assertTrue(line, line.startsWith("""{"t":$nowMs,"src":"${entry.source.wire}","result":"${entry.result}","reason":"${entry.reason.wire}","ms":"""))
        }
    }

    @Test
    fun `whitelist rejects anything that is not a clean five-field record`() {
        val good = """{"t":1734690000000,"src":"sync","result":"no_update","reason":"none","ms":842}"""
        val bad = listOf(
            // 多出一个字段
            """{"t":1734690000000,"src":"sync","result":"no_update","reason":"none","ms":842,"note":"x"}""",
            // 来源与结果搭配不当：静默同步没有 ok 这种结果
            """{"t":1734690000000,"src":"sync","result":"ok","reason":"none","ms":842}""",
            """{"t":1734690000000,"src":"precheck","result":"no_update","reason":"none","ms":842}""",
            """{"t":1734690000000,"src":"reconnect","result":"update_found","reason":"none","ms":842}""",
            // 原因档里放了异常文字
            """{"t":1734690000000,"src":"sync","result":"other_error","reason":"UnknownHost","ms":842}""",
            // 字段顺序变了、少了一个字段
            """{"src":"sync","t":1734690000000,"result":"no_update","reason":"none","ms":842}""",
            """{"t":1734690000000,"src":"sync","result":"no_update","reason":"none"}""",
            // 来源、结果不在枚举里
            """{"t":1734690000000,"src":"login","result":"no_update","reason":"none","ms":842}""",
            """{"t":1734690000000,"src":"sync","result":"password=hunter2","reason":"none","ms":842}""",
            // 前后带了别的内容
            """prefix $good""",
            """$good suffix""",
            "",
        )
        assertTrue(SyncTraceStore.isWellFormedLine(good))
        bad.forEach { assertFalse(it, SyncTraceStore.isWellFormedLine(it)) }
    }

    @Test
    fun `the class table unavailable reason is written with every sync result and passes the whitelist`() {
        // [v189] 班级课表没取到：原因档单独记一笔，结果分类照常。所以每一种同步结果都能配它
        val store = store()
        val entries = SyncResult.entries.map { Entry.Sync(it, Reason.CLASS_TABLE_UNAVAILABLE, 5) }
        entries.forEach { store.record(it) }

        val lines = traceFile(today()).readLines()
        assertEquals(SyncResult.entries.size, lines.size)
        lines.zip(SyncResult.entries).forEach { (line, outcome) ->
            assertTrue(line, SyncTraceStore.isWellFormedLine(line))
            assertTrue(line, line.startsWith("""{"t":$nowMs,"src":"sync","result":"${outcome.wire}","reason":"class_table_unavailable","ms":"""))
        }
        // 别的拼法不算合格：来源与结果搭配不当的行照样被挡下
        assertFalse(
            SyncTraceStore.isWellFormedLine(
                """{"t":1734690000000,"src":"precheck","result":"no_update","reason":"class_table_unavailable","ms":5}"""
            )
        )
    }

    // ================ 文件组织与清理 ================

    @Test
    fun `entries go to one file per day and same-day entries append`() {
        val store = store()
        store.record(Entry.Sync(SyncResult.NO_UPDATE, Reason.NONE, 10))
        nowMs += 24 * 60 * 60 * 1000L
        store.record(Entry.Sync(SyncResult.UPDATE_FOUND, Reason.NONE, 20))
        store.record(Entry.Sync(SyncResult.OFFLINE, Reason.NETWORK, 30))

        val names = dir.listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("trace-2024-12-20.jsonl", "trace-2024-12-21.jsonl"), names)
        assertEquals(1, traceFile(LocalDate.of(2024, 12, 20)).readLines().size)
        assertEquals(2, traceFile(LocalDate.of(2024, 12, 21)).readLines().size)
    }

    @Test
    fun `files older than 35 days are deleted and everything else is left alone`() {
        dir.mkdirs()
        val edgeKept = File(dir, "trace-${today().minusDays(35)}.jsonl").apply { writeText("edge\n") }
        val edgeDeleted = File(dir, "trace-${today().minusDays(36)}.jsonl").apply { writeText("old\n") }
        val muchOlder = File(dir, "trace-${today().minusDays(400)}.jsonl").apply { writeText("older\n") }
        val recent = File(dir, "trace-${today().minusDays(1)}.jsonl").apply { writeText("recent\n") }
        val unrelated = File(dir, "notes.txt").apply { writeText("keep me\n") }
        val oddName = File(dir, "trace-2024-13-99.jsonl").apply { writeText("not a date\n") }

        store().record(Entry.Sync(SyncResult.NO_UPDATE, Reason.NONE, 1))

        assertTrue(edgeKept.exists())
        assertTrue(recent.exists())
        assertTrue(unrelated.exists())
        assertTrue(oddName.exists())
        assertFalse(edgeDeleted.exists())
        assertFalse(muchOlder.exists())
        assertTrue(logs.isEmpty())
    }

    // ================ 写失败与金丝雀 ================

    @Test
    fun `write failure is logged by exception class only and never thrown`() {
        // 目录位置被一个普通文件占着，写入必然失败
        val blocker = File(tmp.root, "blocker").apply { writeText("not a directory") }

        store(dir = blocker).record(Entry.Sync(SyncResult.NO_UPDATE, Reason.NONE, 1))

        assertEquals(1, logs.size)
        val line = logs.single()
        assertTrue(line, line.startsWith("留痕写入失败（") && line.endsWith("）"))
        assertFalse(line, line.contains(tmp.root.absolutePath))
    }

    @Test
    fun `canaries never reach the logs`() {
        // 把金丝雀塞进失败的异常文字：目录名就是金丝雀，而目录位置被一个普通文件占着
        val trap = File(tmp.root, canaries.joinToString("_")).apply { writeText("not a directory") }
        val trapLogs = mutableListOf<String>()

        store(dir = trap, logger = trapLogs).record(
            Entry.Sync(SyncResult.RELOGIN_FAILED, Reason.NOT_CONFIGURED, 1)
        )

        // 先证明这条失败路径的异常文字里确实带着金丝雀，否则下面的断言证明不了什么
        val thrown = runCatching { File(trap, "probe").appendText("x") }.exceptionOrNull()
        val message = thrown?.message.orEmpty()
        assertTrue(message, canaries.any { message.contains(it) })
        assertEquals(1, trapLogs.size)
        canaries.forEach { assertFalse(it, trapLogs.single().contains(it)) }
    }

    @Test
    fun `canaries never reach the trace file or the exported section`() {
        val store = store()
        for (outcome in SyncResult.entries) store.record(Entry.Sync(outcome, Reason.UNKNOWN, 1))

        val file = traceFile(today())
        val written = file.readText()
        canaries.forEach { assertFalse(it, written.contains(it)) }

        // 把留痕文件改坏一行，塞进金丝雀：导出不能把它带出去
        file.appendText(
            """{"t":1734690000000,"src":"sync","result":"other_error","reason":"${canaries[1]}","ms":1}""" + "\n"
        )
        val section = LogExporter.buildTraceExportSection(dir)

        canaries.forEach { assertFalse(it, section.contains(it)) }
        // 六条合格记录都在，被改坏的那条不在
        assertEquals(SyncResult.entries.size, Regex("""\{"t":""").findAll(section).count())
        assertTrue(logs.isEmpty())
    }
}
