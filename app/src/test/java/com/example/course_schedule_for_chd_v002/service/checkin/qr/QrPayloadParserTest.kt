package com.example.course_schedule_for_chd_v002.service.checkin.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

/**
 * [v152] E2 QrPayloadParser 全形态矩阵单测（L1 §2 / §7 契约）：
 * - 四形态按序：URL `_p=` JSON（/j 与 /scanner-jumper 两路径）→ URL `p=` 紧凑串 →
 *   裸 JSON → percent-encoded JSON → 裸紧凑串；
 * - 紧凑格式全值类型（\u0010 数字 / \u001A1/\u001A0 布尔 / 原字符串）；
 * - 转义往返：值内字面 `!`/`~` 经 \u001E/\u001F 还原（分段先于转义还原的顺序锚）；
 * - encode→decode 自造样例往返（测试内自写紧凑编码器）；
 * - data 前置闸：42 字符 token 正则（10 位数字 + 32 位小写 hex）；
 * - 垃圾输入族：null/空/非畅课 URL/缺参数/缺 rollcallId/缺 data/data 形态不符。
 */
class QrPayloadParserTest {

    /** 合法 data token：10 位 unix 秒 + 32 位小写 hex（42 字符） */
    private val token10 = "1751568000"
    private val tokenHex32 = "abcdef0123456789abcdef0123456789"
    private val data = token10 + tokenHex32

    // ================ 测试内紧凑编码器（encode→decode 往返矩阵用，自研对称实现） ================

    /** 编码一帧紧凑串：键=base36 索引；值按类型（数字/布尔/字符串）加前缀；值内 !/~ 转义 */
    private fun encodeCompact(fields: Map<String, String>): String {
        val indexByName = QrPayloadParser.QR_KEYS.withIndex().associate { (i, n) -> n to i }
        return fields.entries.joinToString("!") { (name, value) ->
            val key = indexByName.getValue(name).toString(36)
            "$key~${encodeValue(value)}"
        }
    }

    private fun encodeValue(value: String): String {
        val escaped = buildString {
            for (c in value) append(
                when (c) {
                    '!' -> '\u001E'
                    '~' -> '\u001F'
                    else -> c
                }
            )
        }
        return when {
            value == "true" -> "\u001A1"
            value == "false" -> "\u001A0"
            value.isNotEmpty() && value.all { it in '0'..'9' } -> "\u0010" + value.toLong().toString(36)
            else -> escaped
        }
    }

    /** URL `p=` 形态：紧凑串 percent-encode 后拼到 /scanner-jumper */
    private fun compactUrl(fields: Map<String, String>, path: String = "scanner-jumper"): String =
        "https://course-online.chd.edu.cn/$path?p=" + URLEncoder.encode(encodeCompact(fields), "UTF-8")

    /** URL `_p=` 形态：JSON percent-encode 后拼到指定路径 */
    private fun jsonUrl(json: String, path: String = "j"): String =
        "https://course-online.chd.edu.cn/$path?_p=" + URLEncoder.encode(json, "UTF-8")

    // ================ ① URL _p= JSON（两路径） ================

    @Test
    fun `url _p json on j path parses`() {
        val json = """{"courseId":"26311","activityId":"1091501","activityType":"another",""" +
            """"data":"$data","rollcallId":"664449","groupSetId":"7","accessCode":"",""" +
            """"action":"","enableGroupRollcall":false,"createUser":"张三","joinCourse":false}"""
        val result = QrPayloadParser.parse(jsonUrl(json, path = "j"))
        val parsed = result as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
        assertEquals("26311", parsed.extras["courseId"])
        assertEquals("1091501", parsed.extras["activityId"])
        assertEquals("another", parsed.extras["activityType"])
        assertEquals("7", parsed.extras["groupSetId"])
        assertEquals("false", parsed.extras["enableGroupRollcall"])
        assertEquals("张三", parsed.extras["createUser"])
        assertEquals("false", parsed.extras["joinCourse"])
    }

    @Test
    fun `url _p json on scanner-jumper path parses - thu real sample shape`() {
        val json = """{"courseId":"26311","data":"$data","rollcallId":"669759"}"""
        val parsed = QrPayloadParser.parse(jsonUrl(json, path = "scanner-jumper"))
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("669759", parsed.rollcallId)
        assertEquals(data, parsed.data)
    }

    @Test
    fun `url json numeric rollcallId tolerated as string`() {
        // rollcallId 宽松保留字符串形态：JSON 数字形态也收（JsonScan 非 quote 分支取原文）
        val json = """{"data":"$data","rollcallId":664449}"""
        val parsed = QrPayloadParser.parse(jsonUrl(json))
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
    }

    // ================ ① URL p= 紧凑串 ================

    @Test
    fun `url p compact parses all value types`() {
        val fields = mapOf(
            "courseId" to "26311",             // 数字 → \u0010+base36
            "activityId" to "1091501",         // 数字
            "data" to data,                    // 42 字符原字符串
            "rollcallId" to "664449",          // 数字
            "enableGroupRollcall" to "true",   // 布尔 \u001A1
            "joinCourse" to "false",           // 布尔 \u001A0
            "accessCode" to "AB-12"            // 原字符串（非纯数字不落数字前缀）
        )
        val parsed = QrPayloadParser.parse(compactUrl(fields))
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
        assertEquals("26311", parsed.extras["courseId"])
        assertEquals("1091501", parsed.extras["activityId"])
        assertEquals("true", parsed.extras["enableGroupRollcall"])
        assertEquals("false", parsed.extras["joinCourse"])
        assertEquals("AB-12", parsed.extras["accessCode"])
    }

    // ================ ② 裸 JSON / ③ percent-encoded JSON ================

    @Test
    fun `bare json parses`() {
        val json = """{"data":"$data","rollcallId":"664449","courseId":"26311"}"""
        val parsed = QrPayloadParser.parse(json)
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
        assertEquals("26311", parsed.extras["courseId"])
    }

    @Test
    fun `percent encoded json parses`() {
        val json = """{"data":"$data","rollcallId":"664449"}"""
        val encoded = URLEncoder.encode(json, "UTF-8")
        val parsed = QrPayloadParser.parse(encoded)
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
    }

    // ================ ④ 裸紧凑串 + 转义往返 ================

    @Test
    fun `bare compact string parses`() {
        // 裸形态：控制字符已在原文中（用户粘贴解码后的紧凑串）
        val compact = encodeCompact(mapOf("data" to data, "rollcallId" to "664449"))
        val parsed = QrPayloadParser.parse(compact)
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
    }

    @Test
    fun `escaped bang and tilde in values round trip`() {
        // 值内字面 '!' 与 '~'：编码为 \u001E/\u001F，解码分段后还原——
        // 且分段先于还原（还原后的 '!' 不得被误判为分隔符）
        val fields = mapOf(
            "accessCode" to "a!b~c",
            "data" to data,
            "rollcallId" to "664449"
        )
        val compact = encodeCompact(fields)
        val parsed = QrPayloadParser.parse(compact)
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("a!b~c", parsed.extras["accessCode"])
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
    }

    @Test
    fun `url p compact with escaped bang tilde round trips`() {
        val fields = mapOf(
            "accessCode" to "x!y~z",
            "data" to data,
            "rollcallId" to "1"
        )
        val parsed = QrPayloadParser.parse(compactUrl(fields))
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("x!y~z", parsed.extras["accessCode"])
    }

    // ================ encode→decode 自造样例往返（全十一键） ================

    @Test
    fun `full sample encode decode round trip - all eleven keys`() {
        val fields = linkedMapOf(
            "courseId" to "26311",
            "activityId" to "1091501",
            "activityType" to "another",
            "data" to data,
            "rollcallId" to "664449",
            "groupSetId" to "7",
            "accessCode" to "CODE!X",
            "action" to "open",
            "enableGroupRollcall" to "true",
            "createUser" to "u1",
            "joinCourse" to "false"
        )
        val parsed = QrPayloadParser.parse(encodeCompact(fields))
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals("664449", parsed.rollcallId)
        assertEquals(data, parsed.data)
        assertEquals("26311", parsed.extras["courseId"])
        assertEquals("1091501", parsed.extras["activityId"])
        assertEquals("another", parsed.extras["activityType"])
        assertEquals("7", parsed.extras["groupSetId"])
        assertEquals("CODE!X", parsed.extras["accessCode"])
        assertEquals("open", parsed.extras["action"])
        assertEquals("true", parsed.extras["enableGroupRollcall"])
        assertEquals("u1", parsed.extras["createUser"])
        assertEquals("false", parsed.extras["joinCourse"])
    }

    @Test
    fun `round trip via url p form`() {
        val fields = linkedMapOf(
            "courseId" to "123456",
            "data" to data,
            "rollcallId" to "42",
            "action" to "go!deep"
        )
        val parsed = QrPayloadParser.parse(compactUrl(fields))
            as QrPayloadParser.ParseResult.ParsedQrPayload
        assertEquals(fields["rollcallId"], parsed.rollcallId)
        assertEquals(fields["data"], parsed.data)
        assertEquals(fields["courseId"], parsed.extras["courseId"])
        assertEquals(fields["action"], parsed.extras["action"])
    }

    // ================ data 前置闸 ================

    @Test
    fun `data with wrong format rejected - not a chd qr token`() {
        val json = """{"data":"12345","rollcallId":"664449"}""" // 非 42 字符
        val result = QrPayloadParser.parse(json)
        assertEquals("data 格式非畅课二维码 token", (result as QrPayloadParser.ParseResult.Invalid).reason)
    }

    @Test
    fun `data with uppercase hex rejected`() {
        val bad = token10 + tokenHex32.uppercase()
        val result = QrPayloadParser.parse("""{"data":"$bad","rollcallId":"664449"}""")
        assertTrue(result is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `data with 41 chars rejected`() {
        val bad = token10 + tokenHex32.dropLast(1) // 41 字符
        val result = QrPayloadParser.parse("""{"data":"$bad","rollcallId":"664449"}""")
        assertTrue(result is QrPayloadParser.ParseResult.Invalid)
    }

    // ================ 垃圾输入族 ================

    @Test
    fun `null input invalid`() {
        assertTrue(QrPayloadParser.parse(null) is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `blank input invalid`() {
        assertTrue(QrPayloadParser.parse("") is QrPayloadParser.ParseResult.Invalid)
        assertTrue(QrPayloadParser.parse("   ") is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `foreign url invalid - wrong path`() {
        val result = QrPayloadParser.parse("https://example.com/some/path?_p=%7B%7D")
        assertTrue(result is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `url without payload params invalid`() {
        val result = QrPayloadParser.parse("https://course-online.chd.edu.cn/j?utm_source=x")
        assertTrue(result is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `missing rollcallId invalid`() {
        val json = """{"data":"$data","courseId":"26311"}"""
        val result = QrPayloadParser.parse(json)
        assertTrue(result is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `missing data invalid`() {
        val json = """{"rollcallId":"664449","courseId":"26311"}"""
        val result = QrPayloadParser.parse(json)
        assertTrue(result is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `compact missing rollcallId invalid`() {
        val compact = encodeCompact(mapOf("data" to data, "courseId" to "26311"))
        assertTrue(QrPayloadParser.parse(compact) is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `plain garbage text invalid`() {
        assertTrue(QrPayloadParser.parse("hello world 普通文本") is QrPayloadParser.ParseResult.Invalid)
        assertTrue(QrPayloadParser.parse("{\"not json\":") is QrPayloadParser.ParseResult.Invalid)
    }

    @Test
    fun `qr keys table has eleven entries in contract order`() {
        assertEquals(
            listOf(
                "courseId", "activityId", "activityType", "data", "rollcallId",
                "groupSetId", "accessCode", "action", "enableGroupRollcall", "createUser", "joinCourse"
            ),
            QrPayloadParser.QR_KEYS
        )
        // base36 索引锚：0..9 为数字位，10 = 'a'
        assertNull(QrPayloadParser.QR_KEYS.getOrNull(11))
    }
}
