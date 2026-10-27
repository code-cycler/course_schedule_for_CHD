package com.example.course_schedule_for_chd_v002.service.checkin.polling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v129] B5 轮询响应手写解析单测（org.json JVM 不可用 → JsonScan 纯 Kotlin）。
 */
class TronClassPollParseTest {

    @Test
    fun `standard rollcalls array parsed with fields`() {
        val json = """{"rollcalls":[{"id":123,"courseId":456,"type":"qr"},{"id":124,"courseId":457}],"other":1}"""
        val result = TronClassPoller.parseOngoingRollcalls(json)
        assertTrue(result is TronClassPollResult.FoundCheckIn)
        val found = result as TronClassPollResult.FoundCheckIn
        assertEquals(2, found.rollcalls.size)
        assertEquals("123", found.rollcalls[0].rollcallId)
        assertEquals("456", found.rollcalls[0].courseId)
        assertEquals("457", found.rollcalls[1].courseId)
    }

    @Test
    fun `empty rollcalls means no active checkin`() {
        val result = TronClassPoller.parseOngoingRollcalls("""{"rollcalls":[]}""")
        assertTrue(result is TronClassPollResult.NoActiveCheckIn)
    }

    @Test
    fun `no rollcalls key no error key means no active`() {
        val result = TronClassPoller.parseOngoingRollcalls("""{"data":{"a":1}}""")
        assertTrue(result is TronClassPollResult.NoActiveCheckIn)
    }

    @Test
    fun `error payload is parse error with raw kept`() {
        val json = """{"error":{"code":401,"message":"expired"}}"""
        val result = TronClassPoller.parseOngoingRollcalls(json)
        assertTrue(result is TronClassPollResult.ParseError)
        assertTrue((result as TronClassPollResult.ParseError).rawJson.contains("expired"))
    }

    @Test
    fun `top level bare array accepted`() {
        val result = TronClassPoller.parseOngoingRollcalls("""[{"id":9,"courseId":8}]""")
        assertTrue(result is TronClassPollResult.FoundCheckIn)
        assertEquals("9", (result as TronClassPollResult.FoundCheckIn).rollcalls[0].rollcallId)
    }

    @Test
    fun `snake_case course_id fallback`() {
        val json = """{"rollcalls":[{"id":1,"course_id":77}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        assertEquals("77", found.rollcalls[0].courseId)
    }

    @Test
    fun `bracket inside string does not close array`() {
        // 对象字段值里带 ] 与引号转义，配对括号必须跳过字符串内字符
        val json = """{"rollcalls":[{"id":1,"note":"a]b\"c,d"}],"x":2}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        assertEquals(1, found.rollcalls.size)
        assertEquals("1", found.rollcalls[0].rollcallId)
    }

    @Test
    fun `empty body is parse error`() {
        assertTrue(TronClassPoller.parseOngoingRollcalls("  ") is TronClassPollResult.ParseError)
    }

    @Test
    fun `null literal value skipped`() {
        val json = """{"rollcalls":[{"id":null,"courseId":5}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        assertNull(found.rollcalls[0].rollcallId)
        assertEquals("5", found.rollcalls[0].courseId)
    }
}

/**
 * [v136] C1 每拍留痕配套：结构化结果码 + 发现延迟对账字段提取 + 自检文案（L1 §2.9）。
 */
class TronClassPollAuditTest {

    @Test
    fun `result code maps all five branches`() {
        assertEquals("NO_ACTIVE", TronClassPoller.resultCode(TronClassPollResult.NoActiveCheckIn))
        assertEquals("SESSION_EXPIRED", TronClassPoller.resultCode(TronClassPollResult.SessionExpired))
        assertEquals(
            "NET_ERR(HTTP 500 oops)",
            TronClassPoller.resultCode(TronClassPollResult.NetworkError("HTTP 500 oops"))
        )
        assertTrue(
            TronClassPoller.resultCode(TronClassPollResult.ParseError("数组未闭合", "raw"))
                .startsWith("PARSE_ERR(数组未闭合)")
        )
        val found = TronClassPoller.parseOngoingRollcalls(
            """{"rollcalls":[{"id":123},{"id":124}]}"""
        ) as TronClassPollResult.FoundCheckIn
        assertEquals("FOUND n=2 ids=[123,124]", TronClassPoller.resultCode(found))
    }

    @Test
    fun `start millis extracted from epoch millis`() {
        val raw = """{"id":1,"createdAt":1730029320000}"""
        assertEquals(1730029320000L, TronClassPoller.rollcallStartMillis(raw))
    }

    @Test
    fun `start millis extracted from epoch seconds`() {
        val raw = """{"id":1,"startAt":1730029320}"""
        assertEquals(1730029320000L, TronClassPoller.rollcallStartMillis(raw))
    }

    @Test
    fun `start millis extracted from iso zulu`() {
        val raw = """{"id":1,"createdAt":"2026-10-27T09:02:00Z"}"""
        // OffsetDateTime 解析 Z → UTC 时刻，与本地时区无关
        assertNotNull(TronClassPoller.rollcallStartMillis(raw))
    }

    @Test
    fun `start millis extracted from iso with offset`() {
        val raw = """{"id":1,"created_at":"2026-10-27T17:02:00+08:00"}"""
        val millis = TronClassPoller.rollcallStartMillis(raw)
        assertNotNull(millis)
        assertTrue(millis!! > 1_700_000_000_000L) // 合理 epoch 毫秒量级（2023 年之后）
    }

    @Test
    fun `start millis null when absent or unrecognizable`() {
        assertNull(TronClassPoller.rollcallStartMillis("""{"id":1,"courseId":2}"""))
        assertNull(TronClassPoller.rollcallStartMillis("""{"id":1,"createdAt":"not-a-time"}"""))
        assertNull(TronClassPoller.rollcallStartMillis("""{"id":1,"createdAt":123}""")) // 太小的数字不猜
    }

    @Test
    fun `self test text five states`() {
        assertTrue(TronClassPollResult.NoActiveCheckIn.selfTestText().contains("自检通过"))
        assertTrue(TronClassPollResult.SessionExpired.selfTestText().contains("401/403"))
        assertTrue(TronClassPollResult.NetworkError("boom").selfTestText().contains("boom"))
    }
}

/**
 * [v129] org（学校租户）解析单测（结构按 2026-10-15 CHD 实测响应校准）。
 */
class TronClassOrgResolverTest {

    @Test
    fun `typical chd results payload parsed`() {
        // 实测响应骨架（脱敏缩减）
        val json = """
            {"results":[{"deliveryOrg":"CHD","apiUrl":"https://course-online.chd.edu.cn",
              "orgName":"长安大学","area":"cn",
              "identityConfig":{"isApiLogin":false,"resource":"tronclass-app",
                "auth-server-url":"https://identity.chd.edu.cn/auth","realm":"chd"}}]}
        """.trimIndent()
        val org = TronClassOrgResolver.parseOrg(json)
        assertNotNull(org)
        assertEquals("https://course-online.chd.edu.cn", org!!.apiUrl)
        assertEquals("长安大学", org.orgName)
        assertEquals("https://identity.chd.edu.cn/auth", org.authServerUrl)
    }

    @Test
    fun `orgs key fallback still works`() {
        val json = """{"orgs":[{"name":"x","apiUrl":"https://w.example.cn"}]}"""
        val org = TronClassOrgResolver.parseOrg(json)
        assertNotNull(org)
        assertEquals("https://w.example.cn", org!!.apiUrl)
    }

    @Test
    fun `no results key returns null`() {
        assertNull(TronClassOrgResolver.parseOrg("""{"error":"x"}"""))
    }

    @Test
    fun `org without apiurl skipped`() {
        val json = """{"results":[{"name":"a"},{"name":"b","apiUrl":"https://b.cn"}]}"""
        val org = TronClassOrgResolver.parseOrg(json)
        assertEquals("https://b.cn", org!!.apiUrl)
    }
}
