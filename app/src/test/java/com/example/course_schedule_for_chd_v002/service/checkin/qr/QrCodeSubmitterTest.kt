package com.example.course_schedule_for_chd_v002.service.checkin.qr

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v152] E2 二维码代提交器单测（L1 §3 / §7 契约；NumberCodeSubmitterTest 同范式）：
 * mockwebserver 全错误族——Submitted（路径/body/头断言）/ QrExpired 三码各一 /
 * AlreadyClosed / not_found_qr_rollcall / 302 / 401 / 500 无码 Rejected /
 * 零 baseUrl / blank token 零请求。**单发不重试**纪律随每例 requestCount==1 锚定。
 */
class QrCodeSubmitterTest {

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

    private fun submitter(): QrCodeSubmitter = QrCodeSubmitter(
        baseUrl = { server.url("/").toString().trimEnd('/') },
        token = { "session=fake-cookie" },
        deviceIdProvider = { "test-device-id" }
    )

    private val data = "1751568000abcdef0123456789abcdef0123456789"

    // ================ 200 成功全参数 ================

    @Test
    fun `submit success - path headers body asserted`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))

        val result = submitter().submit("664449", data)

        assertTrue("得 ${result.logCode()}", result is QrCodeSubmitter.Result.Submitted)
        assertEquals(data, (result as QrCodeSubmitter.Result.Submitted).data)

        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/rollcall/664449/answer_qr_rollcall", req.path)
        assertEquals("session=fake-cookie", req.getHeader("Cookie"))
        assertEquals("XMLHttpRequest", req.getHeader("X-Requested-With"))
        // [v149] 教训锚：必带 application/json（OkHttp 自动补 charset，前缀匹配）
        assertTrue(
            "Content-Type 应为 application/json，得 ${req.getHeader("Content-Type")}",
            req.getHeader("Content-Type")?.startsWith("application/json") == true
        )
        val body = req.body.readUtf8()
        assertTrue("body 缺 deviceId: $body", body.contains("\"deviceId\":\"test-device-id\""))
        assertTrue("body 缺 data: $body", body.contains("\"data\":\"$data\""))
        assertEquals("单发不重试（恰一次请求）", 1, server.requestCount)
    }

    // ================ QrExpired 三码族 ================

    @Test
    fun `qr_code_expired mapped to QrExpired`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"qr_code_expired"}""")
        )
        val result = submitter().submit("664449", data)
        assertTrue("得 ${result.logCode()}", result is QrCodeSubmitter.Result.QrExpired)
        assertEquals("零自动重试（恰一次请求）", 1, server.requestCount)
    }

    @Test
    fun `invalid_qr_create_time mapped to QrExpired`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"invalid_qr_create_time"}""")
        )
        assertTrue(submitter().submit("664449", data) is QrCodeSubmitter.Result.QrExpired)
    }

    @Test
    fun `invalid_create_time_hash mapped to QrExpired`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"invalid_create_time_hash"}""")
        )
        assertTrue(submitter().submit("664449", data) is QrCodeSubmitter.Result.QrExpired)
    }

    // ================ 其余错误族映射 ================

    @Test
    fun `rollcall_already_closed mapped`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"rollcall_already_closed"}""")
        )
        val result = submitter().submit("664449", data)
        assertTrue(result is QrCodeSubmitter.Result.AlreadyClosed)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `not_found_qr_rollcall mapped to rejected with raw code`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(404).setBody("""{"error":"not_found_qr_rollcall"}""")
        )
        val result = submitter().submit("664449", data)
        assertTrue(result is QrCodeSubmitter.Result.Rejected)
        assertEquals("not_found_qr_rollcall", (result as QrCodeSubmitter.Result.Rejected).code)
    }

    @Test
    fun `device in use mapped to rejected with raw code`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(409)
                .setBody("""{"code":"rollcall_device_already_in_use"}""")
        )
        val result = submitter().submit("664449", data)
        assertEquals(
            "rollcall_device_already_in_use",
            (result as QrCodeSubmitter.Result.Rejected).code
        )
    }

    @Test
    fun `302 mapped to session expired`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302))
        assertTrue(submitter().submit("664449", data) is QrCodeSubmitter.Result.SessionExpired)
    }

    @Test
    fun `401 mapped to session expired`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(submitter().submit("664449", data) is QrCodeSubmitter.Result.SessionExpired)
    }

    @Test
    fun `non 2xx without known code keeps http status`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        val result = submitter().submit("664449", data)
        assertTrue(result is QrCodeSubmitter.Result.Rejected)
        assertEquals("HTTP_500", (result as QrCodeSubmitter.Result.Rejected).code)
    }

    // ================ 零 baseUrl / blank token 零请求 ================

    @Test
    fun `missing base url is network error with zero request`() = runBlocking {
        val result = QrCodeSubmitter(
            baseUrl = { null }, token = { "t" }, deviceIdProvider = { "d" }
        ).submit("664449", data)
        assertTrue(result is QrCodeSubmitter.Result.Network)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `blank token is session expired with zero request`() = runBlocking {
        val result = QrCodeSubmitter(
            baseUrl = { server.url("/").toString() }, token = { "  " }, deviceIdProvider = { "d" }
        ).submit("664449", data)
        assertTrue(result is QrCodeSubmitter.Result.SessionExpired)
        assertEquals(0, server.requestCount)
    }

    // ================ 结果文案族（L1 §3：QrExpired 引导重拍，两族纪律） ================

    @Test
    fun `qr expired title is 过期无效 and text guides re-scan`() {
        val title = QrCodeSubmitter.Result.QrExpired.notificationTitle()
        assertEquals("二维码已过期或无效", title)
        assertTrue("标题不得称「失败」族：$title", !title.contains("失败"))
        val text = QrCodeSubmitter.Result.QrExpired.notificationText()
        assertTrue("正文须引导重拍/重贴：$text", text.contains("重新拍摄") || text.contains("粘贴"))
    }

    @Test
    fun `submitted text carries masked data prefix`() {
        val text = QrCodeSubmitter.Result.Submitted(data).notificationText()
        assertTrue("正文应含 data 前 8 位：$text", text.contains(data.take(8)))
    }

    @Test
    fun `all result titles and texts non blank`() {
        val cases: List<QrCodeSubmitter.Result> = listOf(
            QrCodeSubmitter.Result.Submitted(data),
            QrCodeSubmitter.Result.QrExpired,
            QrCodeSubmitter.Result.AlreadyClosed,
            QrCodeSubmitter.Result.Rejected("some_code"),
            QrCodeSubmitter.Result.Network("timeout"),
            QrCodeSubmitter.Result.SessionExpired
        )
        cases.forEach { r ->
            assertTrue(r.notificationTitle().isNotBlank())
            assertTrue(r.notificationText().isNotBlank())
        }
    }

    @Test
    fun `log codes are short and traceable`() {
        assertEquals("SUBMITTED", QrCodeSubmitter.Result.Submitted(data).logCode())
        assertTrue(QrCodeSubmitter.Result.QrExpired.logCode().startsWith("QR_EXPIRED"))
        assertEquals("ALREADY_CLOSED", QrCodeSubmitter.Result.AlreadyClosed.logCode())
        assertEquals("SESSION_EXPIRED", QrCodeSubmitter.Result.SessionExpired.logCode())
    }
}
