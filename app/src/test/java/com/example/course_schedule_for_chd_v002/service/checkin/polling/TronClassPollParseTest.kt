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

    // ================ [v148] v4 §2.2 类型解析（null 容忍，snake+camel 兼容） ================

    @Test
    fun `type radar and boolean flags parsed from camel keys`() {
        val json = """{"rollcalls":[{"id":1,"type":"radar","isRadar":true,"isNumber":false,"courseTitle":"模式识别与机器学习 (一) (双语)"}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        val r = found.rollcalls[0]
        assertEquals("radar", r.type)
        assertEquals(true, r.isRadar)
        assertEquals(false, r.isNumber)
        assertEquals("模式识别与机器学习 (一) (双语)", r.courseTitle)
    }

    @Test
    fun `snake_case keys fallback for flags and title`() {
        val json = """{"rollcalls":[{"id":1,"type":"number","is_radar":false,"is_number":true,"course_title":"数电和模电（二）"}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        val r = found.rollcalls[0]
        assertEquals("number", r.type)
        assertEquals(false, r.isRadar)
        assertEquals(true, r.isNumber)
        assertEquals("数电和模电（二）", r.courseTitle)
    }

    @Test
    fun `v150 unicode escaped course_title decoded to plain text`() {
        // 11-03 真机响应实录形态：中文值全 \uXXXX 转义。原实现丢 '\' 留十六进制 →
        // 匹配桥拿到 "u6a21u5f0f…" 必然未命中（当日两场日志实锤）
        val json = """{"rollcalls":[{"rollcall_id":669129,"course_title":"\u6a21\u5f0f\u8bc6\u522b\u4e0e\u673a\u5668\u5b66\u4e60 (\u4e00) (\u53cc\u8bed)","is_radar":true,"is_number":false,"source":"radar"}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        val r = found.rollcalls[0]
        assertEquals("模式识别与机器学习 (一) (双语)", r.courseTitle)
    }

    @Test
    fun `v150 surrogate pair and malformed escape tolerated in string value`() {
        // 代理对（两个 \uXXXX 连续）原生拼出；非法十六进制与截断转义按原样保留不崩
        val emoji = JsonScan.stringValue("""{"k":"\ud83d\ude00"}""", listOf("k"))
        assertEquals("😀", emoji)
        val bad = JsonScan.stringValue("""{"k":"\uzzzz"}""", listOf("k"))
        assertEquals("uzzzz", bad)
        val truncated = JsonScan.stringValue("""{"k":"\u41"}""", listOf("k"))
        assertEquals("u41", truncated)
    }

    @Test
    fun `absent type fields all null - no guessing no defaults`() {
        // v4 §2.2 硬契约：服务端不下发即 null，不猜测不默认（R1 实证截断响应未见这些键）
        val json = """{"rollcalls":[{"id":9,"courseId":228709}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        val r = found.rollcalls[0]
        assertNull(r.type)
        assertNull(r.isRadar)
        assertNull(r.isNumber)
        assertNull(r.courseTitle)
    }

    @Test
    fun `non boolean flag value tolerated as null`() {
        // 值形态异常（字符串数字/其它）→ null（保守侧），不抛异常不猜
        val json = """{"rollcalls":[{"id":1,"is_radar":"1","is_number":0}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        assertNull(found.rollcalls[0].isRadar)
        assertNull(found.rollcalls[0].isNumber)
    }

    @Test
    fun `explicit null literals stay null`() {
        val json = """{"rollcalls":[{"id":1,"type":null,"is_radar":null}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        assertNull(found.rollcalls[0].type)
        assertNull(found.rollcalls[0].isRadar)
    }

    @Test
    fun `bool value extraction helper covers quoted and bare forms`() {
        assertEquals(true, JsonScan.boolValue("""{"k":"true"}""", listOf("k")))
        assertEquals(false, JsonScan.boolValue("""{"k":false}""", listOf("k")))
        assertNull(JsonScan.boolValue("""{"k":"yes"}""", listOf("k")))
        assertNull(JsonScan.boolValue("""{"other":1}""", listOf("k")))
    }

    // ================ [v151] F2 分型判据（ADR-0013 决策 3；B5 §6.3 ④ 实锤判据） ================

    @Test
    fun `source field parsed from v150 real payload shapes`() {
        // 11-03 真机实录：source="radar"（669129 雷达）/ source="number"（669759 数字）
        val radar = TronClassPoller.parseOngoingRollcalls(
            """{"rollcalls":[{"id":669129,"source":"radar","is_radar":true,"is_number":false}]}"""
        ) as TronClassPollResult.FoundCheckIn
        assertEquals("radar", radar.rollcalls[0].source)
        assertEquals(RollcallKind.RADAR, radar.rollcalls[0].kind)

        val number = TronClassPoller.parseOngoingRollcalls(
            """{"rollcalls":[{"id":669759,"source":"number","is_radar":false,"is_number":true}]}"""
        ) as TronClassPollResult.FoundCheckIn
        assertEquals("number", number.rollcalls[0].source)
        assertEquals(RollcallKind.NUMBER, number.rollcalls[0].kind)
    }

    @Test
    fun `kind matrix - reliable sources and flags`() {
        // 判据矩阵：is_number/is_radar 布尔标志与 source 字符串（大小写容忍）；
        // number 证据优先（误判 NUMBER=安全侧不提交，误判非 NUMBER=误打 answer 吃 404）
        assertEquals(RollcallKind.NUMBER, TronClassPoller.rollcallKind("number", null, null))
        assertEquals(RollcallKind.NUMBER, TronClassPoller.rollcallKind(null, true, null))
        assertEquals(RollcallKind.NUMBER, TronClassPoller.rollcallKind("NUMBER", false, false))
        assertEquals(RollcallKind.RADAR, TronClassPoller.rollcallKind("radar", null, null))
        assertEquals(RollcallKind.RADAR, TronClassPoller.rollcallKind(null, null, true))
        assertEquals(RollcallKind.RADAR, TronClassPoller.rollcallKind("Radar", false, false))
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind(null, null, null))
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind("bluetooth", false, false))
        // 冲突取 NUMBER（安全侧）：明确 is_number=true 或 source=number 压过雷达证据
        assertEquals(RollcallKind.NUMBER, TronClassPoller.rollcallKind("number", false, true))
        assertEquals(RollcallKind.NUMBER, TronClassPoller.rollcallKind("radar", true, false))
        // is_number=false 且 source 缺失 → 仅凭 is_radar=true 判雷达
        assertEquals(RollcallKind.RADAR, TronClassPoller.rollcallKind(null, false, true))
    }

    @Test
    fun `type another never participates in kind`() {
        // B5 §6.3 ④：CHD 列表响应 type 恒为 "another"——它不得把判型带偏（无 source/flags
        // 时仍 UNKNOWN 保守走雷达链，由 lite 的 useBeacon 兜底拦蓝牙）
        assertEquals(RollcallKind.UNKNOWN, TronClassPoller.rollcallKind(null, null, null))
        val json = """{"rollcalls":[{"id":1,"type":"another"}]}"""
        val found = TronClassPoller.parseOngoingRollcalls(json) as TronClassPollResult.FoundCheckIn
        assertEquals("another", found.rollcalls[0].type)
        assertEquals(RollcallKind.UNKNOWN, found.rollcalls[0].kind)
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

    // ================ [v148] v4 §2.7 自适应间隔两档 ================

    @Test
    fun `adaptive tick - found checkin speeds up to 15s`() {
        val found = TronClassPoller.parseOngoingRollcalls("""{"rollcalls":[{"id":1}]}""")
        assertEquals(TronClassPoller.ACTIVE_TICK_MS, TronClassPoller.adaptiveTickMs(found))
    }

    @Test
    fun `adaptive tick - no active falls back to 30s`() {
        assertEquals(TronClassPoller.BASE_TICK_MS, TronClassPoller.adaptiveTickMs(TronClassPollResult.NoActiveCheckIn))
    }

    @Test
    fun `adaptive tick - uncertain outcomes conservative 30s`() {
        // 判定不确定（网络错/解析错）保守回 30s（L1 §2.7）
        assertEquals(TronClassPoller.BASE_TICK_MS, TronClassPoller.adaptiveTickMs(TronClassPollResult.NetworkError("x")))
        assertEquals(TronClassPoller.BASE_TICK_MS, TronClassPoller.adaptiveTickMs(TronClassPollResult.ParseError("x", "raw")))
        assertEquals(TronClassPoller.BASE_TICK_MS, TronClassPoller.adaptiveTickMs(null))
    }

    @Test
    fun `adaptive tick - two tier values are 30s and 15s`() {
        assertEquals(30_000L, TronClassPoller.BASE_TICK_MS)
        assertEquals(15_000L, TronClassPoller.ACTIVE_TICK_MS)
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
