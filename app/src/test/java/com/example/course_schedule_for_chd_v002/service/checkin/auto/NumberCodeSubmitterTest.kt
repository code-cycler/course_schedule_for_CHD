package com.example.course_schedule_for_chd_v002.service.checkin.auto

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v151] F3 数字码代提交器单测（feature_list F020 step 6：mockwebserver 全错误族）。
 *
 * 覆盖：200 成功（路径/头/body 断言）、wrong_number_code（**断言零自动重试**——10 次额度
 * 保护，ADR-0013 决策 4 硬约束）、rollcall_already_closed、302/401 SessionExpired、
 * 网络异常、直输归一纯函数矩阵、结果文案族（WrongCode 必含额度提示）。
 */
class NumberCodeSubmitterTest {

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

    private fun submitter(): NumberCodeSubmitter = NumberCodeSubmitter(
        baseUrl = { server.url("/").toString().trimEnd('/') },
        token = { "session=fake-cookie" },
        deviceIdProvider = { "test-device-id" }
    )

    // ================ 200 成功全参数 ================

    @Test
    fun `submit success - path headers body asserted`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))

        val result = submitter().submit("669759", "1234")

        assertTrue("得 ${result.logCode()}", result is NumberCodeSubmitter.Result.Submitted)
        assertEquals("1234", (result as NumberCodeSubmitter.Result.Submitted).numberCode)

        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/api/rollcall/669759/answer_number_rollcall", req.path)
        assertEquals("session=fake-cookie", req.getHeader("Cookie"))
        assertEquals("XMLHttpRequest", req.getHeader("X-Requested-With"))
        // [v149] 教训锚：必带 application/json（OkHttp 自动补 charset，前缀匹配）
        assertTrue(
            "Content-Type 应为 application/json，得 ${req.getHeader("Content-Type")}",
            req.getHeader("Content-Type")?.startsWith("application/json") == true
        )
        val body = req.body.readUtf8()
        assertTrue("body 缺 deviceId: $body", body.contains("\"deviceId\":\"test-device-id\""))
        assertTrue("body 缺 numberCode: $body", body.contains("\"numberCode\":\"1234\""))
    }

    // ================ 错误族映射 ================

    @Test
    fun `wrong_number_code mapped and never retried - quota guard`() = runBlocking {
        // ADR-0013 决策 4 硬约束：单发不重试（每次错误消耗同场 10 次额度）
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"wrong_number_code"}""")
        )

        val result = submitter().submit("669759", "0000")

        assertTrue("得 ${result.logCode()}", result is NumberCodeSubmitter.Result.WrongCode)
        assertEquals("零自动重试（恰一次请求）", 1, server.requestCount)
    }

    @Test
    fun `rollcall_already_closed mapped`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"rollcall_already_closed"}""")
        )

        val result = submitter().submit("669759", "1234")

        assertTrue(result is NumberCodeSubmitter.Result.AlreadyClosed)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `other error code mapped to rejected with raw code`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(409).setBody("""{"code":"rollcall_device_already_in_use"}""")
        )

        val result = submitter().submit("669759", "1234")

        assertTrue(result is NumberCodeSubmitter.Result.Rejected)
        assertEquals(
            "rollcall_device_already_in_use",
            (result as NumberCodeSubmitter.Result.Rejected).code
        )
    }

    @Test
    fun `302 mapped to session expired`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302))
        assertTrue(submitter().submit("669759", "1234") is NumberCodeSubmitter.Result.SessionExpired)
    }

    @Test
    fun `401 mapped to session expired`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(submitter().submit("669759", "1234") is NumberCodeSubmitter.Result.SessionExpired)
    }

    @Test
    fun `non 2xx without known code keeps http status`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        val result = submitter().submit("669759", "1234")
        assertTrue(result is NumberCodeSubmitter.Result.Rejected)
        assertEquals("HTTP_500", (result as NumberCodeSubmitter.Result.Rejected).code)
    }

    @Test
    fun `missing base url is network error`() = runBlocking {
        val result = NumberCodeSubmitter(
            baseUrl = { null }, token = { "t" }, deviceIdProvider = { "d" }
        ).submit("669759", "1234")
        assertTrue(result is NumberCodeSubmitter.Result.Network)
    }

    @Test
    fun `blank token is session expired`() = runBlocking {
        val result = NumberCodeSubmitter(
            baseUrl = { server.url("/").toString() }, token = { "" }, deviceIdProvider = { "d" }
        ).submit("669759", "1234")
        assertTrue(result is NumberCodeSubmitter.Result.SessionExpired)
        assertEquals(0, server.requestCount)
    }

    // ================ 直输归一纯函数（Receiver 收码前置闸）================

    @Test
    fun `normalize accepts plain half width four digits`() {
        assertEquals("1234", NumberCodeSubmitter.normalizeInput("1234"))
        assertEquals("0000", NumberCodeSubmitter.normalizeInput("0000"))
        assertEquals("9999", NumberCodeSubmitter.normalizeInput("9999"))
    }

    @Test
    fun `normalize trims whitespace and full width digits`() {
        // 通知直输常见形态：前后空格 / 内部空格 / 中文输入法全角数字
        assertEquals("1234", NumberCodeSubmitter.normalizeInput(" 1234 "))
        assertEquals("1234", NumberCodeSubmitter.normalizeInput("12 34"))
        assertEquals("1234", NumberCodeSubmitter.normalizeInput("１２３４"))
        assertEquals("0001", NumberCodeSubmitter.normalizeInput("０００１"))
    }

    @Test
    fun `normalize rejects non four digit forms - no request no quota cost`() {
        assertNull(NumberCodeSubmitter.normalizeInput(null))
        assertNull(NumberCodeSubmitter.normalizeInput(""))
        assertNull(NumberCodeSubmitter.normalizeInput("123"))    // 3 位
        assertNull(NumberCodeSubmitter.normalizeInput("12345"))  // 5 位
        assertNull(NumberCodeSubmitter.normalizeInput("12a4"))   // 含字母
        assertNull(NumberCodeSubmitter.normalizeInput("１２３"))  // 全角 3 位
    }

    // ================ 结果文案族（额度提示为 WrongCode 硬要求）================

    @Test
    fun `wrong code text must carry quota warning`() {
        // ADR-0013 决策 4：首错即附「剩余额度宝贵」提示（10 次限次，错误代价高昂）
        val text = NumberCodeSubmitter.Result.WrongCode.notificationText()
        assertTrue("WrongCode 文案缺额度提示：$text", text.contains("额度"))
        val title = NumberCodeSubmitter.Result.WrongCode.notificationTitle()
        assertTrue("标题不得误称「失败」族混淆：$title", !title.contains("提交失败"))
    }

    @Test
    fun `all result titles and texts non blank`() {
        val cases: List<NumberCodeSubmitter.Result> = listOf(
            NumberCodeSubmitter.Result.Submitted("1234"),
            NumberCodeSubmitter.Result.WrongCode,
            NumberCodeSubmitter.Result.AlreadyClosed,
            NumberCodeSubmitter.Result.Rejected("some_code"),
            NumberCodeSubmitter.Result.Network("timeout"),
            NumberCodeSubmitter.Result.SessionExpired
        )
        cases.forEach { r ->
            assertTrue(r.notificationTitle().isNotBlank())
            assertTrue(r.notificationText().isNotBlank())
        }
    }

    @Test
    fun `log codes are short and traceable`() {
        assertEquals("SUBMITTED", NumberCodeSubmitter.Result.Submitted("1234").logCode())
        assertTrue(NumberCodeSubmitter.Result.WrongCode.logCode().startsWith("WRONG_NUMBER_CODE"))
        assertEquals("ALREADY_CLOSED", NumberCodeSubmitter.Result.AlreadyClosed.logCode())
        assertEquals("SESSION_EXPIRED", NumberCodeSubmitter.Result.SessionExpired.logCode())
    }
}
