package com.example.course_schedule_for_chd_v002.service.checkin.polling

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * [v129] 畅课轮询结果（L2-build B5 规格 + 实现期细化 ParseError）。
 */
sealed interface TronClassPollResult {
    /** 请求成功且无进行中签到 */
    data object NoActiveCheckIn : TronClassPollResult

    /** 发现进行中签到（courseId 为畅课课程 id，与教务课程名不同源——courseHint 由管线按当前时间推断） */
    data class FoundCheckIn(val rollcalls: List<OngoingRollcall>, val rawJson: String) : TronClassPollResult

    /** 401/403：token 失效，需用户重新连接畅课 */
    data object SessionExpired : TronClassPollResult

    data class NetworkError(val message: String) : TronClassPollResult

    /** 2xx 但结构不认识（畅课改版）：保留原文供日志排查 */
    data class ParseError(val message: String, val rawJson: String) : TronClassPollResult
}

/**
 * [v151] F2 分型（ADR-0013 决策 3）：签到类型判定结果。
 * [v152] E2 增 QR（ADR-0014 决策 1：分型分发先行，根除 QR 场景 404 误打雷达 answer）。
 * 判据单源 [TronClassPoller.rollcallKind]（B5 §6.3 v150 补记④实锤：`source`（"radar"/"number"/"qr"）
 * + `is_number`/`is_radar` 可靠；**`type` 字段恒为 "another" 弃用不参与判型**）。
 */
enum class RollcallKind { NUMBER, RADAR, QR, UNKNOWN }

/** 进行中签到项（仅提取轮询所需的最小字段） */
data class OngoingRollcall(
    val rollcallId: String?,
    val courseId: String?,
    val rawFields: String,
    /**
     * [v148] v4 §2.2 签到类型（number/radar/bluetooth/qr/manual/self_registration 枚举原文）。
     * 服务端不下发即 null——**不猜测不默认**（分型分发由 D4 裁决假设 J/K 后实现，当前仅留痕）。
     * [v151] F2 修订：CHD 实测 `type` 恒为 "another" 不可用（B5 §6.3 ④），仅留痕。
     */
    val type: String? = null,
    /** [v151] F2 判据（B5 §6.3 ④：source 取值 "radar"/"number"）；不下发即 null */
    val source: String? = null,
    /** [v148] v4 §2.2 is_radar 标志；不下发即 null */
    val isRadar: Boolean? = null,
    /** [v148] v4 §2.2 is_number 标志；不下发即 null */
    val isNumber: Boolean? = null,
    /**
     * [v148] v4 §2.3 匹配桥输入：签到事件自带的权威课程名（R1 实证列表下发 course_title）。
     * 不下发即 null（调用方落节次推断兜底，不劣化现状）。
     */
    val courseTitle: String? = null
) {
    /** [v151] F2 判型（单源 [TronClassPoller.rollcallKind]） */
    val kind: RollcallKind
        get() = TronClassPoller.rollcallKind(source, isNumber, isRadar)
}

/**
 * [v129] 畅课「进行中签到」轮询器（B5；端点与鉴权依据 B5-trpc-api-research.md）。
 *
 * `GET {baseUrl}/api/radar/rollcalls?api_version=1.1.0`，鉴权 `Authorization: Bearer <token>`。
 * baseUrl/token 以函数注入（DataStore 持有），SessionExpired 由 UI 引导重连。
 */
class TronClassPoller(
    private val client: OkHttpClient = defaultClient(),
    private val baseUrl: () -> String?,
    private val token: () -> String?
) {

    /** 同步请求（调用方放 IO 调度器） */
    fun pollOnce(): TronClassPollResult {
        val base = baseUrl()?.trimEnd('/')
            ?: return TronClassPollResult.NetworkError("未配置畅课域名")
        val tok = token()?.takeIf { it.isNotBlank() }
            ?: return TronClassPollResult.SessionExpired
        val request = Request.Builder()
            .url("$base/api/radar/rollcalls?api_version=1.1.0")
            // [v137] 鉴权头收敛（B5 §6.3 实测回写）：CHD 自建部署 /api 靠 httpOnly `session`
            // cookie 鉴权（curl 实证 200），x-session-id/Bearer 头均 302 跳登录（SaaS 版静态
            // 分析行为，本部署不适用）。token 字段语义 = CookieManager 抓取的完整 cookie 串。
            .header("Cookie", tok)
            .header("X-Requested-With", "XMLHttpRequest")
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                when {
                    // [v137] 302 = 服务器踢去 identity 登录 = 凭据失效（禁跟随重定向后直达此分支）
                    resp.code == 302 || resp.code == 301 -> TronClassPollResult.SessionExpired
                    resp.code == 401 || resp.code == 403 -> TronClassPollResult.SessionExpired
                    !resp.isSuccessful -> {
                        // 非 2xx 留 body 前 200 字符（校准期排错：鉴权头形态/参数形态）
                        val body = runCatching { resp.body?.string()?.take(200) }.getOrNull().orEmpty()
                        TronClassPollResult.NetworkError("HTTP ${resp.code} $body")
                    }
                    else -> parseOngoingRollcalls(resp.body?.string().orEmpty())
                }
            }
        } catch (e: IOException) {
            TronClassPollResult.NetworkError(e.message ?: e.javaClass.simpleName)
        } catch (e: Exception) {
            TronClassPollResult.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        /** [v148] v4 §2.7 自适应间隔两档：常态 30s（v138 契约值），点名进行中加密 15s */
        const val BASE_TICK_MS = 30_000L
        const val ACTIVE_TICK_MS = 15_000L

        /**
         * [v148] v4 §2.7 自适应间隔（L0 W01 Q1 定稿）：上一拍列表存在未结束 rollcall → 15s
         * （点名进行中，1 分钟级窗口的响应时延减半）；无 → 30s；判定不确定（网络错/解析错/
         * 未请求）保守回 30s。
         */
        fun adaptiveTickMs(lastResult: TronClassPollResult?): Long = when (lastResult) {
            is TronClassPollResult.FoundCheckIn -> ACTIVE_TICK_MS
            else -> BASE_TICK_MS
        }

        /**
         * [v151] F2 分型判据单源（ADR-0013 决策 3；B5 §6.3 v150 补记④ 11-03 两场实测）：
         * `source`（"radar"/"number"）与 `is_number`/`is_radar` 为可靠判据，`type` 恒
         * "another" 弃用。优先级：**number 证据优先**——误判 NUMBER = 不提交（安全侧，
         * 引导用户手输），误判非 NUMBER = 误打雷达 answer 端点吃 404（11-03 669759 实录）；
         * [v152] E2（ADR-0014 决策 1 / L1 §1）：QR 分支插第二位（number 安全侧不变），
         * 判据 `source=="qr"`（ignoreCase，CHD bundle qrCode→"qr" source 映射静态证据）；
         * 判据缺失 → UNKNOWN（调用方保守走雷达链，lite 的 useBeacon 兜底仍拦截蓝牙）。
         */
        fun rollcallKind(source: String?, isNumber: Boolean?, isRadar: Boolean?): RollcallKind =
            when {
                isNumber == true || source.equals("number", ignoreCase = true) -> RollcallKind.NUMBER
                source.equals("qr", ignoreCase = true) -> RollcallKind.QR // [v152] E2 纯增量分支
                isRadar == true || source.equals("radar", ignoreCase = true) -> RollcallKind.RADAR
                else -> RollcallKind.UNKNOWN
            }

        /** [v137] 禁跟随重定向：API 端点 302 = 登录态失效，跟到 identity 会把形态污染成 400 */
        private fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        /**
         * 解析 `{"rollcalls":[{...}]}`（顶层直接是数组也兼容——api 1.1.0 实际形态未实测）。
         * 手写字符串解析（org.json 在 JVM 单测不可用，项目惯例见 RoomsJson/NotificationLogJson）。
         */
        fun parseOngoingRollcalls(json: String): TronClassPollResult {
            val s = json.trim()
            if (s.isEmpty()) return TronClassPollResult.ParseError("空响应", json)
            // 找 "rollcalls" 键后的数组段；顶层裸数组直接整体当数组段
            val arrayRaw = if (s.startsWith("[")) {
                s
            } else {
                val keyIdx = JsonScan.findKey(s, listOf("rollcalls"))
                    ?: return if (JsonScan.findKey(s, listOf("error", "message")) != null) {
                        TronClassPollResult.ParseError("响应含 error/message 键：${s.take(200)}", s)
                    } else {
                        TronClassPollResult.NoActiveCheckIn
                    }
                val open = s.indexOf('[', keyIdx)
                if (open < 0) return TronClassPollResult.ParseError("rollcalls 键后无数组", s)
                val close = JsonScan.matchBracket(s, open)
                    ?: return TronClassPollResult.ParseError("数组未闭合", s)
                s.substring(open + 1, close)
            }
            val items = JsonScan.splitObjects(arrayRaw).map { obj ->
                OngoingRollcall(
                    rollcallId = JsonScan.stringValue(obj, listOf("id", "rollcallId", "rollcall_id")),
                    courseId = JsonScan.stringValue(obj, listOf("courseId", "course_id")),
                    rawFields = obj,
                    type = JsonScan.stringValue(obj, listOf("type")),
                    source = JsonScan.stringValue(obj, listOf("source")),
                    isRadar = JsonScan.boolValue(obj, listOf("isRadar", "is_radar")),
                    isNumber = JsonScan.boolValue(obj, listOf("isNumber", "is_number")),
                    courseTitle = JsonScan.stringValue(obj, listOf("courseTitle", "course_title"))
                )
            }
            return if (items.isEmpty()) TronClassPollResult.NoActiveCheckIn
            else TronClassPollResult.FoundCheckIn(items, s)
        }

        /**
         * [v136] 结构化结果码（C1 每拍留痕 L1 §2.9）：留痕行用短码，不用 toString 整串——
         * FoundCheckIn 的 rawJson 可达数千字符，刷爆会话日志。
         */
        fun resultCode(result: TronClassPollResult): String = when (result) {
            is TronClassPollResult.NoActiveCheckIn -> "NO_ACTIVE"
            is TronClassPollResult.FoundCheckIn ->
                "FOUND n=${result.rollcalls.size} ids=[${result.rollcalls.mapNotNull { it.rollcallId }.joinToString(",")}]"
            is TronClassPollResult.SessionExpired -> "SESSION_EXPIRED"
            is TronClassPollResult.NetworkError -> "NET_ERR(${result.message.take(80)})"
            is TronClassPollResult.ParseError -> "PARSE_ERR(${result.message.take(80)})"
        }

        /**
         * [v136] 从单个 rollcall 原文提取签到发起时间（epoch 毫秒）——发现延迟对账字段用
         * （L1 §2.9 / grill Q5：`now − rollcall 开始时间`）。开始时间字段名未实测（B5 只确认
         * courseId），多候选键尝试；值形态支持 epoch 毫秒 / epoch 秒 / ISO 8601（含偏移或 Z）。
         * 认不出返回 null（契约「若响应含开始时间」——尽力而为，不阻塞留痕）。
         */
        fun rollcallStartMillis(rawFields: String): Long? {
            val raw = JsonScan.stringValue(
                rawFields,
                listOf("createdAt", "created_at", "startAt", "start_at", "startTime", "start_time", "beginAt", "begin_at")
            ) ?: return null
            raw.toLongOrNull()?.let { num ->
                return when {
                    num >= 1_000_000_000_000L -> num      // 13 位：epoch 毫秒（2001 年之后）
                    num >= 1_000_000_000L -> num * 1000L   // 10 位：epoch 秒（2001 年之后）
                    else -> null
                }
            }
            return parseIsoToMillis(raw)
        }

        private fun parseIsoToMillis(s: String): Long? {
            val t = s.trim()
            return runCatching { java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull()
                ?: runCatching {
                    java.time.LocalDateTime.parse(t.removeSuffix("Z"))
                        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.getOrNull()
        }
    }
}

/** [v136] 自检/测试连接五态文案（C1：连接页自检与签到辅助页「测试连接」共用，文案单源） */
fun TronClassPollResult.selfTestText(): String = when (this) {
    is TronClassPollResult.NoActiveCheckIn -> "✅ 自检通过：连接正常，当前无进行中签到"
    is TronClassPollResult.FoundCheckIn -> "✅ 自检通过：发现 ${rollcalls.size} 个进行中签到"
    is TronClassPollResult.SessionExpired -> "⚠ token 无效（401/403）：请断开连接后重新登录"
    is TronClassPollResult.NetworkError -> "⚠ 请求失败：${message.take(120)}"
    is TronClassPollResult.ParseError -> "⚠ 响应结构异常（畅课可能改版）：${message.take(120)}"
}

/**
 * [v129] 畅课 org（学校租户）查询：`GET https://api-org.tronclass.com.cn/orgs?keywords=<校名>`，
 * 需带客户端固定头 X-LC-Id/X-LC-Key（APK 公开硬编码）。
 *
 * 字段结构 2026-10-15 实测（CHD）：`{"results":[{orgName, apiUrl, ntfUrl, identityConfig:{auth-server-url, realm}, area, keywords}]}`。
 * CHD 无 webUrl/casApi——API 域名 = apiUrl（course-online.chd.edu.cn），登录走 identity 服务
 * （浏览器跳转 auth-server-url，OAuth 风格 realm=chd），WebView 连接页加载 apiUrl 即可。
 */
object TronClassOrgResolver {

    data class OrgInfo(
        val orgName: String?,
        /** API 与 Web 共用域名（轮询 baseUrl 与 WebView 入口） */
        val apiUrl: String?,
        /** identity 服务地址（登录跳转用，仅展示；实际跳转由 Web 自己完成） */
        val authServerUrl: String?
    )

    fun resolve(
        client: OkHttpClient = OkHttpClient(),
        keywords: String = "长安大学"
    ): OrgInfo? {
        val request = Request.Builder()
            .url("https://api-org.tronclass.com.cn/orgs?keywords=$keywords")
            .header("X-LC-Id", "s0QbLDG5u6IrBSx9dC4yFiLr-gzGzoHsz")
            .header("X-LC-Key", "jEivEsoel0KxBdX4gDuO5Sak")
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                parseOrg(resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 从 results（兼容 orgs）数组提取第一个含 apiUrl 的组织；结构不符返回 null */
    fun parseOrg(json: String): OrgInfo? {
        val arrBody = extractArrayBody(json, listOf("results", "orgs")) ?: return null
        for (obj in JsonScan.splitObjects(arrBody)) {
            val apiUrl = JsonScan.stringValue(obj, listOf("apiUrl", "api_url"))
            if (!apiUrl.isNullOrBlank()) {
                val identity = JsonScan.objectValue(obj, listOf("identityConfig", "identity_config"))
                    ?.let { JsonScan.stringValue(it, listOf("auth-server-url", "authServerUrl")) }
                return OrgInfo(
                    orgName = JsonScan.stringValue(obj, listOf("orgName", "org_name", "name")),
                    apiUrl = apiUrl,
                    authServerUrl = identity
                )
            }
        }
        return null
    }

    /** 找到键后的数组体（不含外层 []）；找不到返回 null */
    private fun extractArrayBody(json: String, keys: List<String>): String? {
        val idx = JsonScan.findKey(json, keys) ?: return null
        val open = json.indexOf('[', idx)
        if (open < 0) return null
        val close = JsonScan.matchBracket(json, open) ?: return null
        return json.substring(open + 1, close)
    }
}

/**
 * [v129] 手写 JSON 最小扫描工具（只做「键定位 / 数组切分 / 字符串值提取」，
 * 不构造树；转义处理覆盖 \ 与 "，供轮询解析与单测共用）。
 */
object JsonScan {

    /** 返回 `"key"` 冒号后值的起始下标；找不到返回 null */
    fun findKey(json: String, keys: List<String>): Int? {
        for (key in keys) {
            var from = 0
            while (true) {
                val idx = json.indexOf("\"$key\"", from)
                if (idx < 0) break
                // 必须形如 "key": 才算键（值内出现同词跳过）
                var i = idx + key.length + 2
                while (i < json.length && json[i].isWhitespace()) i++
                if (i < json.length && json[i] == ':') return i + 1
                from = idx + 1
            }
        }
        return null
    }

    /** openIdx 为 '[' 或 '{' 下标，返回配对闭合下标（考虑字符串内转义）；不配对返回 null */
    fun matchBracket(json: String, openIdx: Int): Int? {
        val open = json[openIdx]
        val close = if (open == '[') ']' else '}'
        var depth = 0
        var inString = false
        var i = openIdx
        while (i < json.length) {
            val c = json[i]
            if (inString) {
                when (c) {
                    '\\' -> i++ // 跳过转义字符
                    '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '[', '{' -> depth++
                    ']', '}' -> {
                        depth--
                        if (depth == 0) return if (c == close) i else null
                    }
                }
            }
            i++
        }
        return null
    }

    /** 数组原文（不含外层 []）内切分顶层对象块；空数组返回空列表 */
    fun splitObjects(arrayBody: String): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < arrayBody.length) {
            if (arrayBody[i] == '{') {
                val close = matchBracket(arrayBody, i) ?: break
                result.add(arrayBody.substring(i, close + 1))
                i = close + 1
            } else {
                i++
            }
        }
        return result
    }

    /** 对象块内提取字符串/数字值（unquote + 常见反转义）；键不存在返回 null */
    fun stringValue(obj: String, keys: List<String>): String? {
        val valueStart = findKey(obj, keys) ?: return null
        var i = valueStart
        while (i < obj.length && obj[i].isWhitespace()) i++
        if (i >= obj.length) return null
        return when (obj[i]) {
            '"' -> {
                val sb = StringBuilder()
                i++
                while (i < obj.length) {
                    val c = obj[i]
                    if (c == '\\' && i + 1 < obj.length) {
                        when (val next = obj[i + 1]) {
                            'n' -> { sb.append('\n'); i += 2 }
                            't' -> { sb.append('\t'); i += 2 }
                            'r' -> { sb.append('\r'); i += 2 }
                            // [v150] \uXXXX 解码：畅课列表响应的中文值（course_title/source 等）全转义，
                            // 原实现丢 '\' 保留十六进制 → 匹配桥拿到 "u6a21u5f0f…" 必然未命中
                            // （11-03 两场日志实锤，全靠节次推断兜底救回）。代理对（emoji 等）由
                            // 连续两个 \uXXXX 各自 append 原生拼出；非法/截断转义按原样保留。
                            // 注意：成功解码须推进 6（\u+4hex），否则十六进制位会被再当正文追加
                            'u' -> {
                                val code = if (i + 6 <= obj.length) {
                                    obj.substring(i + 2, i + 6).toIntOrNull(16)
                                } else null
                                if (code != null) { sb.append(code.toChar()); i += 6 }
                                else { sb.append(next); i += 2 }
                            }
                            else -> { sb.append(next); i += 2 }
                        }
                    } else if (c == '"') break
                    else { sb.append(c); i++ }
                }
                sb.toString()
            }
            else -> {
                val end = obj.indexOfFirst(i) { it == ',' || it == '}' || it == ']' }
                val raw = if (end < 0) obj.substring(i) else obj.substring(i, end)
                raw.trim().takeIf { it.isNotEmpty() && it != "null" }
            }
        }
    }

    /** 对象块内提取嵌套对象原文（含外层 {}）；键不存在或值非对象返回 null */
    fun objectValue(obj: String, keys: List<String>): String? {
        val valueStart = findKey(obj, keys) ?: return null
        var i = valueStart
        while (i < obj.length && obj[i].isWhitespace()) i++
        if (i >= obj.length || obj[i] != '{') return null
        val close = matchBracket(obj, i) ?: return null
        return obj.substring(i, close + 1)
    }

    /**
     * [v148] v4 §2.2 布尔值提取：JSON true/false 原文（带引号的 "true"/"false" 也容忍）；
     * 键不存在或值非布尔返回 null（null 容忍契约——不下发不猜测不默认）
     */
    fun boolValue(obj: String, keys: List<String>): Boolean? =
        when (stringValue(obj, keys)?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }

    private inline fun String.indexOfFirst(from: Int, predicate: (Char) -> Boolean): Int {
        for (j in from until length) if (predicate(this[j])) return j
        return -1
    }
}
