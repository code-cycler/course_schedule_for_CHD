package com.example.course_schedule_for_chd_v002.service.checkin.polling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [v152] E2 ProbeSampleStore 单测（L1 §5.5 契约）：文件根目录构造注入（纯 JVM 零 Android）。
 * - 追加与读取往返（含 JSON 特殊字符转义：引号/反斜杠/换行/控制符）；
 * - 环形截断 cap 100（超出删最旧，写入顺序 = 发生顺序）；
 * - responseFull 4KB 截断纪律（对齐 AppLogger.RAW_LINE_MAX）；
 * - responseDigest 256 上限。
 */
class ProbeSampleStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(): ProbeSampleStore =
        ProbeSampleStore(file = java.io.File(tmp.root, "probe_samples.jsonl"))

    private fun sample(
        rollcallId: String = "664449",
        endpoint: String = "lite",
        httpStatus: Int = 200,
        responseFull: String = """{"id":664449,"useBeacon":false}""",
        responseDigest: String = "digest",
        occurredAt: Long = 1_700_000_000_000
    ): ProbeSampleStore.ProbeSample =
        ProbeSampleStore.ProbeSample(
            rollcallId = rollcallId, endpoint = endpoint, httpStatus = httpStatus,
            responseFull = responseFull, responseDigest = responseDigest, occurredAt = occurredAt
        )

    @Test
    fun `append and read back round trip preserves all fields`() {
        val s = store()
        s.append(
            sample(
                rollcallId = "664449", endpoint = "student", httpStatus = 403,
                responseFull = """{"error":"含\"引号\"与\\反斜杠","note":"换行
第二行"}""",
                responseDigest = "d<=256",
                occurredAt = 1_711_111_111_111
            )
        )
        val all = s.readAll()
        assertEquals(1, all.size)
        val loaded = all[0]
        assertEquals("664449", loaded.rollcallId)
        assertEquals("student", loaded.endpoint)
        assertEquals(403, loaded.httpStatus)
        assertEquals("""{"error":"含\"引号\"与\\反斜杠","note":"换行
第二行"}""", loaded.responseFull)
        assertEquals("d<=256", loaded.responseDigest)
        assertEquals(1_711_111_111_111, loaded.occurredAt)
    }

    @Test
    fun `read all on missing file returns empty`() {
        assertTrue(store().readAll().isEmpty())
    }

    @Test
    fun `ring buffer caps at 100 - oldest dropped`() {
        val s = store()
        repeat(105) { i -> s.append(sample(rollcallId = "id$i", occurredAt = i.toLong())) }
        val all = s.readAll()
        assertEquals(100, all.size)
        // 删最旧：id0..id4 被淘汰，id5..id104 保留
        assertEquals("id5", all.first().rollcallId)
        assertEquals("id104", all.last().rollcallId)
        assertEquals(5, all.first().occurredAt)
    }

    @Test
    fun `append beyond cap never grows past 100`() {
        val s = store()
        repeat(250) { s.append(sample(occurredAt = 1L)) }
        assertEquals(100, s.readAll().size)
    }

    @Test
    fun `response full capped at 4kb with truncation marker`() {
        val s = store()
        val big = "x".repeat(ProbeSampleStore.SAMPLE_MAX_CHARS + 1000)
        s.append(sample(responseFull = big))
        val loaded = s.readAll().single()
        assertTrue(
            "responseFull 应超 4KB 截断并附标记，实际长度 ${loaded.responseFull.length}",
            loaded.responseFull.length < ProbeSampleStore.SAMPLE_MAX_CHARS + 50
        )
        assertTrue(loaded.responseFull.contains("RAW_TRUNCATED"))
        assertTrue(loaded.responseFull.startsWith("x"))
    }

    @Test
    fun `response full at exactly 4kb not truncated`() {
        val s = store()
        val exact = "y".repeat(ProbeSampleStore.SAMPLE_MAX_CHARS)
        s.append(sample(responseFull = exact))
        assertEquals(exact, s.readAll().single().responseFull)
    }

    @Test
    fun `digest capped at 256 chars`() {
        val s = store()
        val longDigest = "d".repeat(300)
        s.append(sample(responseDigest = longDigest))
        val loaded = s.readAll().single()
        assertEquals(256, loaded.responseDigest.length)
    }

    @Test
    fun `clear removes everything`() {
        val s = store()
        s.append(sample())
        assertEquals(1, s.readAll().size)
        s.clear()
        assertTrue(s.readAll().isEmpty())
    }

    @Test
    fun `corrupted line skipped - good lines survive`() {
        val s = store()
        s.append(sample(rollcallId = "good1"))
        // 模拟外部写入的坏行
        java.io.File(tmp.root, "probe_samples.jsonl").appendText("\nnot-a-json-line\n{\"broken\": \n")
        s.append(sample(rollcallId = "good2"))
        val all = s.readAll()
        assertEquals(listOf("good1", "good2"), all.map { it.rollcallId })
    }
}
