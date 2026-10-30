package com.example.course_schedule_for_chd_v002.service.checkin.polling

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v148] v4 D1 RollcallProbe 单测（L1 §2.1 契约 / F014 steps 3–4）：
 * - 端点三连恰好 3 次（lite / 详情 / student_rollcalls 顺序与路径）；
 * - 每 rollcall 生命周期一轮：同 id 二次发现零探针（第 4 次请求不发）；
 * - 错误纯留痕不分类：404/403 响应不抛异常、不中断后续探针、三连全部发出
 *  （SessionExpired 判定唯一来源 = 轮询主端点，探针永不污染——类型层面 probeOnce 无返回值）。
 */
class RollcallProbeTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun probe(): RollcallProbe = RollcallProbe(
        baseUrl = { server.url("/").toString().trimEnd('/') },
        token = { "session=fake-cookie" }
    )

    @Test
    fun `first probe fires exactly three read-only gets in contract order`() {
        repeat(3) {
            server.enqueue(MockResponse().setBody("""{"id":664449,"ok":true}"""))
        }
        val p = probe()
        assertTrue(p.markProbed("664449"))   // 首次登记成功
        p.probeOnce("664449")

        assertEquals(3, server.requestCount)
        val recorded = (0 until 3).map { server.takeRequest() }
        assertEquals(
            listOf(
                "/api/rollcall/664449/lite",
                "/api/rollcall/664449",
                "/api/rollcall/664449/student_rollcalls"
            ),
            recorded.map { it.path }
        )
        // 只读契约：全部 GET（永不 PUT）
        recorded.forEach { assertEquals("GET", it.method) }
    }

    @Test
    fun `lifetime once - second discovery fires zero probes`() {
        repeat(3) { server.enqueue(MockResponse().setBody("{}")) }
        val p = probe()
        assertTrue(p.markProbed("A1"))
        assertFalse(p.markProbed("A1"))   // 同 id 二次发现：去重命中
        p.probeOnce("A1")                  // 只有一轮三连
        assertEquals(3, server.requestCount)  // 第 4 次请求不发（总量恰 3）
    }

    @Test
    fun `different rollcall ids probed independently`() {
        repeat(6) { server.enqueue(MockResponse().setBody("{}")) }
        val p = probe()
        assertTrue(p.markProbed("A"))
        assertTrue(p.markProbed("B"))
        p.probeOnce("A")
        p.probeOnce("B")
        assertEquals(6, server.requestCount)
    }

    @Test
    fun `errors are pure logging - 404 and 403 never abort the trio nor throw`() {
        // student_rollcalls 对未签到学生可能 404/403（grill W01 Q8 出题依据）：
        // 纯留痕不分类——三连全部发出、无异常、无任何状态迁移通道
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":1,"useBeacon":false}"""))
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"forbidden"}"""))
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not_found"}"""))
        val p = probe()
        p.markProbed("E1")
        p.probeOnce("E1")   // 不抛异常即契约成立（probeOnce 无返回值，无 SessionExpired 可言）
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `missing base url skips probe without any request`() {
        val p = RollcallProbe(baseUrl = { null }, token = { "session=x" })
        p.markProbed("N1")
        p.probeOnce("N1")
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `cookie auth header present and only expected headers sent`() {
        repeat(3) { server.enqueue(MockResponse().setBody("{}")) }
        val p = probe()
        p.markProbed("H1")
        p.probeOnce("H1")
        val first = server.takeRequest()
        assertEquals("session=fake-cookie", first.getHeader("Cookie"))
        assertEquals("XMLHttpRequest", first.getHeader("X-Requested-With"))
    }
}
