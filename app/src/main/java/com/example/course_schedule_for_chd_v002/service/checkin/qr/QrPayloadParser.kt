package com.example.course_schedule_for_chd_v002.service.checkin.qr

import com.example.course_schedule_for_chd_v002.service.checkin.polling.JsonScan

/**
 * [v152] E2 二维码内容解析器（L1 §2 契约；ADR-0014 决策 6 AGPL 隔离——**全部自研**，
 * 参考项目仅提供协议事实知识：URL 形态 / 紧凑格式语法 / QR_KEYS 键表，零代码文本复制）。
 *
 * 纯 JVM（零 Android 依赖），容错集四形态按序尝试（L1 §2）：
 * ① 完整 URL（任意 host，路径 `/j` 或 `/scanner-jumper`；query `_p=` → URL-encoded JSON，
 *    `p=` → 紧凑串）→ ② 裸 JSON → ③ percent-encoded JSON → ④ 裸紧凑串。
 *
 * 紧凑格式语法（协议事实的自研表达）：
 * - 字段以 `!` 分段，每段 `键~值`；键 = base36 索引查 [QR_KEYS] 十一键表；
 * - 值前缀 `\u0010`+base36 数字 → 十进制数字串还原；`\u001A1`/`\u001A0` → "true"/"false"；
 *   其余按原字符串；
 * - 值内字面 `!` / `~` 以控制字符 `\u001E` / `\u001F` 转义——**先按真实分隔符分段、段内
 *   再还原转义**（先还原后分段会把值内字面 `!` 误判为分隔符，单测往返矩阵锚定此序）。
 *
 * data 前置闸：必须匹配 `^[0-9]{10}[0-9a-f]{32}$`（42 字符，10 位 unix 秒 + 32 位 hex，
 * ADR-0014 背景 1 协议事实）——不符即 [ParseResult.Invalid]，零请求。
 */
object QrPayloadParser {

    /** 解析结果（L1 §2 契约签名，全链硬约束） */
    sealed interface ParseResult {
        /** 解析成功：rollcallId 与 data（畅课二维码 token）必备，其余键入 extras */
        data class ParsedQrPayload(
            val rollcallId: String,
            val data: String,
            val extras: Map<String, String>
        ) : ParseResult

        /** 解析失败：reason 即时报「不是畅课二维码内容」用 */
        data class Invalid(val reason: String) : ParseResult
    }

    /** 十一键表（base36 索引 → 字段名；ADR-0014 决策 6 协议事实） */
    val QR_KEYS: List<String> = listOf(
        "courseId",            // 0
        "activityId",          // 1
        "activityType",        // 2
        "data",                // 3
        "rollcallId",          // 4
        "groupSetId",          // 5
        "accessCode",          // 6
        "action",              // 7
        "enableGroupRollcall", // 8
        "createUser",          // 9
        "joinCourse"           // 10（base36 'a'）
    )

    /** data token 形态：10 位数字 + 32 位小写 hex（42 字符，L1 §2 硬闸） */
    private val DATA_PATTERN = Regex("^[0-9]{10}[0-9a-f]{32}$")

    // 紧凑格式控制字符（协议事实：值前缀与转义皆用 C0 控制位）
    private const val C_NUMBER = '\u0010'      // \x10 数字前缀
    private const val C_BOOL = '\u001A'        // \x1A 布尔前缀（后随 '1'/'0'）
    private const val C_ESC_BANG = '\u001E'    // \x1E 值内字面 '!' 的转义
    private const val C_ESC_TILDE = '\u001F'   // \x1F 值内字面 '~' 的转义

    /** 二维码 URL 合法路径（任意 host；L1 §2 ①） */
    private const val PATH_J = "j"
    private const val PATH_SCANNER_JUMPER = "scanner-jumper"

    fun parse(raw: String?): ParseResult {
        if (raw.isNullOrBlank()) return ParseResult.Invalid("内容为空")
        val trimmed = raw.trim()
        // ① 完整 URL（任意 host）
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return parseUrl(trimmed)
        }
        // ② 裸 JSON
        if (trimmed.startsWith("{")) return fromJson(trimmed)
        // ③ percent-encoded JSON（解码后为 JSON 才认）
        if (trimmed.contains('%')) {
            val decoded = percentDecode(trimmed)
            if (decoded.trim().startsWith("{")) return fromJson(decoded.trim())
        }
        // ④ 裸紧凑串
        return fromCompact(trimmed)
    }

    // ================ ① 完整 URL ================

    private fun parseUrl(url: String): ParseResult {
        val qIdx = url.indexOf('?')
        val pathPart = if (qIdx >= 0) url.substring(0, qIdx) else url
        val query = if (qIdx >= 0) url.substring(qIdx + 1) else ""
        // 任意 host：取 "://host/path" 的 path 段（手写解析，避免 java.net.URI 对宽松输入抛异常）
        val path = pathPart.substringAfter("://", "").substringAfter('/', "").trimEnd('/')
        if (!path.equals(PATH_J, ignoreCase = true) &&
            !path.equals(PATH_SCANNER_JUMPER, ignoreCase = true)
        ) {
            return ParseResult.Invalid("URL 路径非畅课二维码跳转路径（/j 或 /scanner-jumper）")
        }
        // query 参数提取（键名 percent-decode；值按需解码）
        var payloadJson: String? = null
        var payloadCompact: String? = null
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val name = if (eq < 0) pair else pair.substring(0, eq)
            val value = if (eq < 0) "" else pair.substring(eq + 1)
            when (percentDecode(name)) {
                "_p" -> if (payloadJson == null) payloadJson = percentDecode(value)
                "p" -> if (payloadCompact == null) payloadCompact = percentDecode(value)
            }
        }
        // _p（URL-encoded JSON）优先于 p（紧凑串）——JSON 形态信息量更全
        payloadJson?.let { return fromJson(it.trim()) }
        payloadCompact?.let { return fromCompact(it) }
        return ParseResult.Invalid("URL query 缺少 _p/p 载荷参数")
    }

    // ================ ②③ JSON 形态 ================

    /** 裸 JSON / percent-encoded JSON / URL _p= 解码后的 JSON（键名 camelCase，snake 容错） */
    private fun fromJson(json: String): ParseResult {
        val extras = mutableMapOf<String, String>()
        for (key in QR_KEYS) {
            if (key == "data" || key == "rollcallId") continue
            JsonScan.stringValue(json, listOf(key, snakeOf(key)))?.let { extras[key] = it }
        }
        val rollcallId = JsonScan.stringValue(json, listOf("rollcallId", "rollcall_id"))
        val data = JsonScan.stringValue(json, listOf("data"))
        return assemble(rollcallId, data, extras)
    }

    private fun snakeOf(camel: String): String =
        camel.replace(Regex("([a-z])([A-Z])")) { m -> "${m.groupValues[1]}_${m.groupValues[2].lowercase()}" }

    // ================ ④ 紧凑串形态 ================

    /**
     * 紧凑串解码（自研）：输入可能是裸控制字符形态或仍带 %XX 编码——含 '%' 先尝试
     * percent-decode（QR 内容是严格 percent 编码而非表单编码，'+' 按字面 '+' 保护），
     * 再按 `!` 分段 → 段内首个 `~` 分键值 → 键 base36 查表 → 值还原转义与前缀类型。
     */
    private fun fromCompact(raw: String): ParseResult {
        val s = if (raw.contains('%')) percentDecode(raw) else raw
        val fields = mutableMapOf<String, String>()
        for (segment in s.split('!')) {
            if (segment.isEmpty()) continue
            val tilde = segment.indexOf('~')
            if (tilde <= 0) continue // 无键或空键段：跳过（宽松容错，最终由必备字段闸兜底）
            val index = segment.substring(0, tilde).toIntOrNull(36) ?: continue
            val key = QR_KEYS.getOrNull(index) ?: continue // 超出十一键表：跳过（前向兼容）
            val value = decodeCompactValue(restoreEscapes(segment.substring(tilde + 1)))
            fields[key] = value
        }
        return assemble(fields["rollcallId"], fields["data"], fields - "rollcallId" - "data")
    }

    /** 值转义还原：段内 \u001E→'!'、\u001F→'~'（分段后才还原——顺序即正确性，L1 §2） */
    private fun restoreEscapes(v: String): String =
        if (v.contains(C_ESC_BANG) || v.contains(C_ESC_TILDE)) {
            buildString {
                for (c in v) append(
                    when (c) {
                        C_ESC_BANG -> '!'
                        C_ESC_TILDE -> '~'
                        else -> c
                    }
                )
            }
        } else v

    /** 值前缀类型还原：\u0010+base36 → 十进制串；\u001A1/\u001A0 → true/false；其余原样 */
    private fun decodeCompactValue(v: String): String = when {
        v.isNotEmpty() && v[0] == C_NUMBER ->
            v.substring(1).toLongOrNull(36)?.toString() ?: v.substring(1)
        v.length >= 2 && v[0] == C_BOOL && v[1] == '1' -> "true"
        v.length >= 2 && v[0] == C_BOOL && v[1] == '0' -> "false"
        else -> v
    }

    // ================ 必备字段与 data 前置闸（四形态共用出口） ================

    private fun assemble(
        rollcallId: String?,
        data: String?,
        extras: Map<String, String>
    ): ParseResult {
        // data 前置闸：在场的 data 必须是 42 字符 token（L1 §2 硬约束，不符即 Invalid 零请求）
        if (data != null && !DATA_PATTERN.matches(data)) {
            return ParseResult.Invalid("data 格式非畅课二维码 token")
        }
        if (rollcallId.isNullOrBlank()) return ParseResult.Invalid("缺少 rollcallId")
        if (data.isNullOrBlank()) return ParseResult.Invalid("缺少 data")
        return ParseResult.ParsedQrPayload(rollcallId = rollcallId, data = data, extras = extras)
    }

    /**
     * percent-decode：严格 percent 编码语义——先把字面 '+' 保护为 "%2B" 再解码
     * （java.net.URLDecoder 按表单语义把 '+' 变空格，会损坏紧凑串里可能的 '+' 字面值）；
     * 非法 % 序列回退原文（宽松容错，垃圾输入由字段闸拒绝）。
     */
    private fun percentDecode(s: String): String =
        runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }
            .getOrDefault(s)
}
