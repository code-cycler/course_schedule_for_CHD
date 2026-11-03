package com.example.course_schedule_for_chd_v002.service.checkin.polling

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [v152] E3 探针采集点接线单测（L1 §5.5：各请求完成处同步 append——E2 留的活）：
 * - 成功响应 → 样本 httpStatus=200、endpoint ∈ lite|detail|student 闭集；
 * - 失败请求 → 样本照记（httpStatus=-1、responseFull=异常摘要）；
 * - digest ≤ 256；store 未注入（null，既有调用兼容）→ 零影响不抛。
 */
class RollcallProbeSampleStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var storeFile: java.io.File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        storeFile = java.io.File(tmp.newFolder(), "probe_samples.jsonl")
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun probe(store: ProbeSampleStore?): RollcallProbe = RollcallProbe(
        baseUrl = { server.url("/").toString().trimEnd('/') },
        token = { "session=fake-cookie" },
        sampleStore = store
    )

    private fun newStore() = ProbeSampleStore(storeFile)

    @Test
    fun `completed requests append one sample each with endpoint and status`() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":1}""")) }
        val store = newStore()
        probe(store).markProbed("900")
        probe(store).probeOnce("900")

        val samples = store.readAll()
        assertEquals(3, samples.size)
        assertEquals(listOf("lite", "detail", "student"), samples.map { it.endpoint })
        samples.forEach {
            assertEquals(200, it.httpStatus)
            assertEquals("900", it.rollcallId)
            assertTrue(it.responseFull.contains("id"))
            assertTrue(it.occurredAt > 0)
        }
    }

    @Test
    fun `failed request still appends sample with sentinel status`() {
        // 指向一个必然拒绝连接的端口（先开后关：端口此时无监听 → 连接吃 IOException）
        val deadSocket = java.net.ServerSocket(0)
        val port = deadSocket.localPort
        deadSocket.close()
        val store = newStore()
        val deadProbe = RollcallProbe(
            baseUrl = { "http://127.0.0.1:$port" },
            token = { "session=fake-cookie" },
            sampleStore = store
        )
        deadProbe.markProbed("901")
        deadProbe.probeOnce("901")

        val samples = store.readAll()
        assertEquals(3, samples.size)
        samples.forEach {
            assertEquals(-1, it.httpStatus)
            assertTrue(it.responseFull.startsWith("IO_ERROR"))
        }
    }

    @Test
    fun `digest capped at 256 while full response preserved up to store cap`() {
        val bigBody = "x".repeat(10_000)
        server.enqueue(MockResponse().setResponseCode(200).setBody(bigBody))
        server.enqueue(MockResponse().setResponseCode(200).setBody(bigBody))
        server.enqueue(MockResponse().setResponseCode(200).setBody(bigBody))
        val store = newStore()
        probe(store).markProbed("902")
        probe(store).probeOnce("902")

        store.readAll().forEach { sample ->
            assertTrue(
                "digest ≤ 256（得 ${sample.responseDigest.length}）",
                sample.responseDigest.length <= ProbeSampleStore.DIGEST_MAX_CHARS
            )
            assertTrue(sample.responseFull.isNotEmpty())
        }
    }

    @Test
    fun `null store keeps legacy behavior without crash`() {
        repeat(3) { server.enqueue(MockResponse().setBody("{}")) }
        probe(null).markProbed("903")
        probe(null).probeOnce("903") // 不抛即契约成立
        assertEquals(3, server.requestCount)
    }
}
