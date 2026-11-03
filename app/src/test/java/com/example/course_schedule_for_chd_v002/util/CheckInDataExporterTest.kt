package com.example.course_schedule_for_chd_v002.util

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.service.checkin.polling.ProbeSampleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v152] E4 CheckInDataExporter 单测（L1 §5.3–5.4 契约，L2 E4 DoD）。
 *
 * 两族：
 * - **脱敏矩阵**：坐标 3 位截断精度 / deviceId 8 位 / digest 256 上限 /
 *   凭据形态串零命中（Set-Cookie/Bearer/cookie=）/ 不脱敏清单原样保留；
 * - **schema 序列化**：三节齐全 / format 常量 / exportedAt / appVersion / 空列表形态 /
 *   大列表混合形态 / 九列字段名 / 转义往返 / 可解析性（测试内 mini parser 往返验证）。
 *
 * 纯 JVM 零 Android 依赖（文件写入通道不进单测——A5‴ 真机验）。
 */
class CheckInDataExporterTest {

    // ================ 脱敏矩阵 ================

    @Test
    fun `coordinates truncated to 3 decimals`() {
        assertEquals("34.123", CheckInDataExporter.sanitizeCoordinates("34.123456"))
        // 截断（非四舍五入）：34.123999 → 34.123
        assertEquals("34.123", CheckInDataExporter.sanitizeCoordinates("34.123999"))
        assertEquals("108.853", CheckInDataExporter.sanitizeCoordinates("108.85391"))
    }

    @Test
    fun `negative coordinate truncated keeping sign`() {
        assertEquals("-34.123", CheckInDataExporter.sanitizeCoordinates("-34.123456"))
        assertEquals("-108.853", CheckInDataExporter.sanitizeCoordinates("-108.853912"))
    }

    @Test
    fun `coordinates at most 3 decimals untouched`() {
        // [v154] 审查门修正：>3 位小数一律截断（4 位 ≈ 11m 精度同属坐标形态）；≤3 位不触碰
        assertEquals("34.123", CheckInDataExporter.sanitizeCoordinates("34.1234"))
        assertEquals("34.123", CheckInDataExporter.sanitizeCoordinates("34.123"))
        assertEquals("108", CheckInDataExporter.sanitizeCoordinates("108"))
    }

    @Test
    fun `coordinates in free text truncated keeping surrounding words`() {
        val input = "雷达命中 明远楼附近 (108.853912, 34.123456)"
        assertEquals(
            "雷达命中 明远楼附近 (108.853, 34.123)",
            CheckInDataExporter.sanitizeCoordinates(input)
        )
    }

    @Test
    fun `deviceId masked to first 8 chars`() {
        val masked = CheckInDataExporter.sanitizeDeviceIds("550e8400-e29b-41d4-a716-446655440000")
        assertEquals("550e8400…", masked)
        // 原 UUID 全文不再出现
        assertFalse(masked.contains("e29b"))
    }

    @Test
    fun `deviceId inside free text masked`() {
        val input = "{\"deviceId\":\"12345678-9abc-4def-a123-456789abcdef\",\"data\":\"x\"}"
        val masked = CheckInDataExporter.sanitizeFreeText(input)
        assertTrue(masked.contains("12345678…"))
        assertFalse(masked.contains("9abc-4def"))
    }

    @Test
    fun `non-uuid numbers untouched by deviceId sanitizer`() {
        // 纯数字 rollcallId 不是 UUID 形态，恒等
        assertEquals("664449", CheckInDataExporter.sanitizeDeviceIds("664449"))
    }

    @Test
    fun `digest capped at 256 chars`() {
        val long = "a".repeat(300)
        assertEquals(256, CheckInDataExporter.sanitizeDigest(long).length)
        assertEquals(256, CheckInDataExporter.DIGEST_MAX_CHARS)
    }

    @Test
    fun `credential patterns zero hit after sanitize`() {
        val dirty = listOf(
            "HTTP/1.1 200 OK",
            "Set-Cookie: JSESSIONID=abc123def456; Path=/; HttpOnly",
            "Set-Cookie: rememberMe=deleteMe; Path=/; Max-Age=0",
            "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NX0.abc_def-ghi",
            "\"cookie\":\"sessionid=xyz789; Path=/\"",
            "cookie=tok=plain-value; domain=example.com",
            "{\"ok\":true}"
        ).joinToString("\n")
        val clean = CheckInDataExporter.sanitizeResponseFull(dirty)
        assertFalse(clean.contains("set-cookie", ignoreCase = true))
        assertFalse(clean.contains("bearer", ignoreCase = true))
        assertFalse(clean.contains("cookie=", ignoreCase = true))
        assertFalse(clean.contains("JSESSIONID"))
        assertFalse(clean.contains("eyJ"))
        assertFalse(clean.contains("sessionid=xyz789"))
        assertTrue(clean.contains("{\"ok\":true}")) // 正常负载不受影响
    }

    @Test
    fun `redaction list items preserved verbatim`() {
        // ADR-0014 决策 4 补款：课程名/教室与位置名/老师名/rollcallId 原样保留
        val text = "高等数学 明远楼A栋301 张三 老师 664449"
        assertEquals(text, CheckInDataExporter.sanitizeFreeText(text))
        assertEquals(text, CheckInDataExporter.sanitizeCoordinates(text))
    }

    // ================ schema 序列化 ================

    private fun historyRow(
        id: Long = 1,
        rollcallId: String = "664449",
        kind: String = "QR",
        sourceRaw: String? = "qr",
        outcome: String = "SUBMITTED",
        courseHint: String? = "高等数学",
        channel: String = "Manual",
        errorCode: String? = null,
        occurredAt: Long = 1_700_000_000_000
    ) = CheckInHistoryEntity(
        id = id, rollcallId = rollcallId, kind = kind, sourceRaw = sourceRaw,
        outcome = outcome, courseHint = courseHint, channel = channel,
        errorCode = errorCode, occurredAt = occurredAt
    )

    private fun sample(
        rollcallId: String = "664449",
        endpoint: String = "lite",
        httpStatus: Int = 200,
        responseFull: String = "{\"id\":664449,\"useBeacon\":false}",
        responseDigest: String = "digest",
        occurredAt: Long = 1_700_000_000_000
    ) = ProbeSampleStore.ProbeSample(
        rollcallId = rollcallId, endpoint = endpoint, httpStatus = httpStatus,
        responseFull = responseFull, responseDigest = responseDigest, occurredAt = occurredAt
    )

    @Test
    fun `format constant matches schema`() {
        assertEquals("chd-checkin-export/1", CheckInDataExporter.FORMAT)
    }

    @Test
    fun `empty form has three empty sections and metadata`() {
        val json = CheckInDataExporter.buildExportJson(
            history = emptyList(),
            probeSamples = emptyList(),
            notificationLog = emptyList(),
            appVersion = "2.2",
            now = 1_700_000_000_000L
        )
        val parsed = MiniJson.parse(json) as Map<*, *>
        assertEquals(6, parsed.size) // format + exportedAt + appVersion + 三节
        assertEquals("chd-checkin-export/1", parsed["format"])
        assertEquals(1_700_000_000_000L, parsed["exportedAt"])
        assertEquals("2.2", parsed["appVersion"])
        assertTrue(parsed["history"] is List<*> && (parsed["history"] as List<*>).isEmpty())
        assertTrue(parsed["probeSamples"] is List<*> && (parsed["probeSamples"] as List<*>).isEmpty())
        assertTrue(parsed["notificationLog"] is List<*> && (parsed["notificationLog"] as List<*>).isEmpty())
    }

    @Test
    fun `history row carries all nine columns`() {
        val json = CheckInDataExporter.buildExportJson(
            history = listOf(historyRow()),
            probeSamples = emptyList(),
            notificationLog = emptyList(),
            appVersion = "2.2", now = 1L
        )
        val history = (MiniJson.parse(json) as Map<*, *>)["history"] as List<*>
        assertEquals(1, history.size)
        val row = history[0] as Map<*, *>
        assertEquals(
            setOf(
                "id", "rollcallId", "kind", "sourceRaw", "outcome",
                "courseHint", "channel", "errorCode", "occurredAt"
            ),
            row.keys
        )
        assertEquals("664449", row["rollcallId"])
        assertEquals("QR", row["kind"])
        assertEquals("qr", row["sourceRaw"])
        assertEquals("SUBMITTED", row["outcome"])
        assertEquals("高等数学", row["courseHint"])
        assertEquals("Manual", row["channel"])
        assertEquals(null, row["errorCode"])
        assertEquals(1_700_000_000_000L, row["occurredAt"])
    }

    @Test
    fun `mixed large form round trip preserves counts and values`() {
        val history = (1..10).map { i ->
            historyRow(
                id = i.toLong(), rollcallId = "rc$i",
                kind = if (i % 2 == 0) "NUMBER" else "QR", occurredAt = i.toLong()
            )
        }
        val samples = (1..3).map { i ->
            sample(rollcallId = "rc$i", endpoint = listOf("lite", "detail", "student")[i - 1])
        }
        val notifLog = listOf(
            TronClassNotificationRecord("JPush_4_7", "签到提醒", "高等数学 张三老师 发起签到", 1_700_000_000_100L),
            TronClassNotificationRecord(null, null, null, 1_700_000_000_200L)
        )
        val json = CheckInDataExporter.buildExportJson(history, samples, notifLog, appVersion = "2.2", now = 9_999L)
        val parsed = MiniJson.parse(json) as Map<*, *>

        val outHistory = parsed["history"] as List<*>
        val outSamples = parsed["probeSamples"] as List<*>
        val outLog = parsed["notificationLog"] as List<*>
        assertEquals(10, outHistory.size)
        assertEquals(3, outSamples.size)
        assertEquals(2, outLog.size)

        // 抽样字段往返一致（Long 精度：occurredAt 是 13 位 epoch millis）
        val first = outHistory[0] as Map<*, *>
        assertEquals("rc1", first["rollcallId"])
        assertEquals(1L, first["occurredAt"])
        val last = outHistory[9] as Map<*, *>
        assertEquals("NUMBER", last["kind"])
        val sample0 = outSamples[0] as Map<*, *>
        assertEquals("lite", sample0["endpoint"])
        assertEquals(200L, sample0["httpStatus"])
        assertEquals("{\"id\":664449,\"useBeacon\":false}", sample0["responseFull"])
        val log0 = outLog[0] as Map<*, *>
        assertEquals("签到提醒", log0["title"])
        assertEquals(1_700_000_000_100L, log0["timestamp"])
        val log1 = outLog[1] as Map<*, *>
        assertEquals(null, log1["channelId"])
    }

    @Test
    fun `json special chars survive round trip`() {
        val json = CheckInDataExporter.buildExportJson(
            history = listOf(
                historyRow(courseHint = "含\"引号\"与\\反斜杠\n第二行\t制表")
            ),
            probeSamples = emptyList(),
            notificationLog = emptyList(),
            appVersion = "2.2", now = 1L
        )
        val row = ((MiniJson.parse(json) as Map<*, *>)["history"] as List<*>)[0] as Map<*, *>
        assertEquals("含\"引号\"与\\反斜杠\n第二行\t制表", row["courseHint"])
    }

    @Test
    fun `probe sample responseFull sanitized in export`() {
        val dirtyFull = listOf(
            "{\"list\":[{",
            "\"lat\":34.123456,\"lng\":108.853912,\"deviceId\":\"aabbccdd-1122-3344-5566-778899aabbcc\",",
            "\"set-cookie\":\"JSESSIONID=leak123\",",
            "\"ok\":1}]}"
        ).joinToString("\n") // 分行：Set-Cookie 段按行清除，不吞后续行
        // 重复 5 次（约 750 字符）：digest 脱敏截断后应恰好 256
        val longDirty = dirtyFull.repeat(5)
        val json = CheckInDataExporter.buildExportJson(
            history = emptyList(),
            probeSamples = listOf(sample(responseFull = longDirty, responseDigest = longDirty)),
            notificationLog = emptyList(),
            appVersion = "2.2", now = 1L
        )
        val sampleOut = ((MiniJson.parse(json) as Map<*, *>)["probeSamples"] as List<*>)[0] as Map<*, *>
        val full = sampleOut["responseFull"] as String
        val digest = sampleOut["responseDigest"] as String
        for (text in listOf(full, digest)) {
            assertFalse(text.contains("set-cookie", ignoreCase = true))
            assertFalse(text.contains("JSESSIONID"))
            assertFalse(text.contains("aabbccdd-1122"))
            assertTrue(text.contains("34.123"))
            assertTrue(text.contains("108.853"))
            assertFalse(text.contains("34.123456"))
        }
        assertEquals(256, digest.length)
        // deviceId 段脱敏为前 8 位 + 省略号
        assertTrue(full.contains("aabbccdd…"))
    }

    @Test
    fun `notification log fields sanitized but words preserved`() {
        val json = CheckInDataExporter.buildExportJson(
            history = emptyList(),
            probeSamples = emptyList(),
            notificationLog = listOf(
                TronClassNotificationRecord(
                    channelId = "ch",
                    title = "位置更新 (34.123456, 108.85391)",
                    text = "明远楼A301 张三 发起签到，设备 aabbccdd-1122-3344-5566-778899aabbcc",
                    timestamp = 1_700_000_000_000L
                )
            ),
            appVersion = "2.2", now = 1L
        )
        val log0 = ((MiniJson.parse(json) as Map<*, *>)["notificationLog"] as List<*>)[0] as Map<*, *>
        assertEquals("位置更新 (34.123, 108.853)", log0["title"])
        // 不脱敏清单：教室名/老师名原样；deviceId 脱敏
        val text = log0["text"] as String
        assertTrue(text.contains("明远楼A301 张三 发起签到，设备 aabbccdd…"))
        assertFalse(text.contains("1122-3344"))
    }

    @Test
    fun `export json braces balanced and parseable at scale`() {
        val json = CheckInDataExporter.buildExportJson(
            history = (1..20).map { historyRow(id = it.toLong(), courseHint = "课\"程\"$it") },
            probeSamples = (1..5).map { sample(rollcallId = "r$it") },
            notificationLog = (1..3).map { TronClassNotificationRecord("ch", "t$it", "x{\"$it\"}", it.toLong()) },
            appVersion = "2.2", now = 1L
        )
        assertEquals(json.count { it == '{' }, json.count { it == '}' })
        assertEquals(json.count { it == '[' }, json.count { it == ']' })
        // 转义引号不影响 parser 完整解析（可解析性）
        val parsed = MiniJson.parse(json) as Map<*, *>
        assertEquals(20, (parsed["history"] as List<*>).size)
        assertEquals(5, (parsed["probeSamples"] as List<*>).size)
        assertEquals(3, (parsed["notificationLog"] as List<*>).size)
    }

    @Test
    fun `escape handles special chars`() {
        // 反斜杠/引号/换行 → JSON 转义形态
        assertEquals("a\\\\b\\\"c\\nd", CheckInDataExporter.escape("a\\b\"c\nd"))
        // 控制字符 → 8 位 unicode 转义形态
        assertEquals("\\u0001", CheckInDataExporter.escape("\u0001"))
        assertEquals("plain", CheckInDataExporter.escape("plain"))
    }
}

// ================ 测试内 mini JSON parser（往返 parse 验证；仅测试用） ================

/** 极简递归下降 JSON 解析器：object/array/string/long/bool/null；返回纯 Kotlin 结构 */
private object MiniJson {

    fun parse(json: String): Any? {
        val p = Parser(json)
        val v = p.parseValue()
        p.skipWs()
        if (p.i < json.length) throw IllegalStateException("trailing content at ${p.i}")
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun parseValue(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalStateException("unexpected end")
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> parseNumber()
            }
        }

        fun parseLiteral(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) throw IllegalStateException("bad literal at $i")
            i += word.length
            return value
        }

        fun parseObject(): Map<String, Any?> {
            i++ // opening brace
            val map = LinkedHashMap<String, Any?>()
            if (peek() == '}') { i++; return map }
            while (true) {
                val key = parseString()
                skipWs()
                if (i >= s.length || s[i] != ':') throw IllegalStateException("expected ':' at $i")
                i++
                map[key] = parseValue()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return map }
                    else -> throw IllegalStateException("expected ',' or '}' at $i")
                }
            }
        }

        fun parseArray(): List<Any?> {
            i++ // opening bracket
            val list = ArrayList<Any?>()
            if (peek() == ']') { i++; return list }
            while (true) {
                list.add(parseValue())
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; return list }
                    else -> throw IllegalStateException("expected ',' or ']' at $i")
                }
            }
        }

        fun parseString(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw IllegalStateException("bad escape")
                        val n = s[i++]
                        when (n) {
                            'n' -> sb.append('\n')
                            't' -> sb.append('\t')
                            'r' -> sb.append('\r')
                            'b' -> sb.append(0x08.toChar())
                            'f' -> sb.append(0x0C.toChar())
                            'u' -> {
                                if (i + 4 > s.length) throw IllegalStateException("bad unicode escape")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(n)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalStateException("unterminated string")
        }

        fun parseNumber(): Long {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '+')) i++
            return s.substring(start, i).toLongOrNull()
                ?: throw IllegalStateException("bad number at $start")
        }

        fun peek(): Char {
            skipWs()
            if (i >= s.length) throw IllegalStateException("unexpected end at $i")
            return s[i]
        }
    }
}
