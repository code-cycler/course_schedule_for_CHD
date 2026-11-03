package com.example.course_schedule_for_chd_v002.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.service.checkin.polling.ProbeSampleStore
import java.io.File

/**
 * [v152] E4 签到数据导出器（L1 §5.3–5.4 契约 + ADR-0014 决策 4 脱敏红线单向门）。
 *
 * schema `chd-checkin-export/1`：
 * ```
 * { "format": "chd-checkin-export/1", "exportedAt": 0, "appVersion": "…",
 *   "history": [ …checkin_history 行（九列）… ],
 *   "probeSamples": [ …ProbeSample 全字段（含 responseFull）… ],
 *   "notificationLog": [ …TronClassNotificationRecord… ] }
 * ```
 *
 * 脱敏五规则（L1 §5.4，在组装层**结构性**生效）：
 * 1. cookie/token：结构性零字段——本文件不 import/引用任何凭据设施（CookieManager/token
 *    提供者等），导出数据源（history 表 / probe_samples.jsonl / 通知记录）本身不含凭据；
 *    responseFull 再过凭据形态串清除（Set-Cookie / Bearer / cookie= → [REDACTED]）兜底；
 * 2. 坐标：>3 位小数的数字一律截断至小数 3 位（约百米级；[sanitizeCoordinates] 正则处理，
 *    对 courseHint/通知文本等自由文本语义字段防御性生效）；
 * 3. deviceId：UUID v4 形态串替换为前 8 位 + "…"（[sanitizeDeviceIds]）；
 * 4. **不脱敏清单（grill W01 Q5 用户裁决，ADR-0014 决策 4 补款）**：课程名/教室与位置名/
 *    老师名/rollcallId 原样保留——规则 2/3 的正则对中文与纯数字 id 是恒等变换，不触碰；
 * 5. responseDigest ≤256 字符且过凭据形态清除。
 *
 * 通道：SAF `CreateDocument("application/json")` 另存（UI 侧持 launcher，本类提供
 * [writeToUri]）+ FileProvider `ACTION_SEND` 分享（[buildShareIntent]，临时文件在
 * cacheDir，对齐 LogExporter/CourseDataExporter 既有范式）。
 */
object CheckInDataExporter {

    /** schema 版本常量（L1 §5.3 硬约束） */
    const val FORMAT = "chd-checkin-export/1"

    /** 坐标保留小数位数（L1 §5.4 规则 2：约百米级） */
    const val COORDINATE_DECIMALS = 3

    /** deviceId 保留前缀长度（L1 §5.4 规则 3：前 8 位 + "…"） */
    const val DEVICE_ID_KEEP_CHARS = 8

    /** responseDigest 上限（L1 §5.4 规则 5：≤256；与 ProbeSampleStore.DIGEST_MAX_CHARS 同值双保险） */
    const val DIGEST_MAX_CHARS = 256

    private const val REDACTED = "[REDACTED]"

    /** 分享临时文件子目录（cacheDir 下；file_paths.xml 的 cache-path "." 已覆盖） */
    private const val SHARE_DIR = "shared_checkin_export"

    // ================ 脱敏纯函数（单测矩阵锚点） ================

    /** 坐标形态：小数点后 ≥5 位的数字（含负号）；4 位及以下不触碰（见类注释规则 2） */
    private val COORDINATE_REGEX = Regex("""-?\d+\.\d{4,}""")

    /** deviceId 形态：UUID v4（8-4-4-4-12 hex，与 UserPreferences.getOrCreateCheckInDeviceId 生成形态一致） */
    private val DEVICE_ID_REGEX =
        Regex("""[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""")

    /** 凭据形态串（有序替换）：Set-Cookie 段 / Bearer token / cookie 键值——命中即整段 [REDACTED] */
    private val CREDENTIAL_PATTERNS = listOf(
        // Set-Cookie（header 行或 JSON 键值形态）：从关键词吃到行尾（长度上限防灾难回溯）
        Regex("""(?i)set\s*-\s*cookie[^\r\n]{0,2048}"""),
        // Bearer token（Authorization: Bearer xxx / 裸 Bearer xxx）
        Regex("""(?i)bearer\s+[A-Za-z0-9._~+/\-]+=*"""),
        // cookie 键值：cookie=xxx / Cookie: xxx / "cookie":"xxx"（键名引号可选；lookbehind 防误伤普通单词）
        Regex("""(?i)(?<![A-Za-z0-9_])"?cookie"?\s*[=:]\s*(?:"[^"]*"|[^\r\n,;}"]+)""")
    )

    /**
     * 坐标脱敏（L1 §5.4 规则 2，[v154] 审查门修正）：**>3 位小数**的数字一律**截断**至 3 位
     * （非四舍五入；4 位小数 ≈ 11m 精度同样属需模糊的坐标形态）。
     * 例：34.123456 → 34.123；-108.85391 → -108.853；34.1234 → 34.123。
     */
    fun sanitizeCoordinates(text: String): String =
        COORDINATE_REGEX.replace(text) { m -> truncateCoordinate(m.value) }

    /** 单个坐标串截断（整数部分 + 小数前 [COORDINATE_DECIMALS] 位，截断不舍入） */
    private fun truncateCoordinate(raw: String): String {
        val negative = raw.startsWith("-")
        val body = if (negative) raw.substring(1) else raw
        val dot = body.indexOf('.')
        val intPart = body.substring(0, dot)
        val frac = body.substring(dot + 1).take(COORDINATE_DECIMALS)
        return (if (negative) "-" else "") + intPart + "." + frac
    }

    /**
     * deviceId 脱敏（L1 §5.4 规则 3）：UUID v4 形态串 → 前 [DEVICE_ID_KEEP_CHARS] 位 + "…"。
     * 例：550e8400-e29b-41d4-a716-446655440000 → 550e8400…
     */
    fun sanitizeDeviceIds(text: String): String =
        DEVICE_ID_REGEX.replace(text) { m -> m.value.take(DEVICE_ID_KEEP_CHARS) + "…" }

    /** 凭据形态串清除（L1 §5.4 规则 1/5 兜底）：Set-Cookie / Bearer / cookie= 命中段 → [REDACTED] */
    fun sanitizeCredentialPatterns(text: String): String {
        var result = text
        for (pattern in CREDENTIAL_PATTERNS) {
            result = pattern.replace(result, REDACTED)
        }
        return result
    }

    /**
     * 探针完整响应脱敏（L1 §5.5：响应体本就不含凭据，此处为导出面兜底）：
     * 凭据形态清除 → deviceId 脱敏 → 坐标截断（顺序无耦合，先删凭据段防其内容被坐标正则部分保留）。
     */
    fun sanitizeResponseFull(text: String): String =
        sanitizeCoordinates(sanitizeDeviceIds(sanitizeCredentialPatterns(text)))

    /** responseDigest 脱敏（L1 §5.4 规则 5）：同 [sanitizeResponseFull] + 256 上限截断 */
    fun sanitizeDigest(digest: String): String =
        sanitizeResponseFull(digest).take(DIGEST_MAX_CHARS)

    /**
     * 自由文本字段防御性脱敏（courseHint / 通知 title/text 等）：坐标截断 + deviceId 脱敏。
     * 不脱敏清单保护：正则对课程名/教室名/老师名/纯数字 rollcallId 是恒等变换。
     */
    fun sanitizeFreeText(text: String): String = sanitizeCoordinates(sanitizeDeviceIds(text))

    // ================ 导出组装（纯函数，JVM 可测） ================

    /**
     * 组装导出 JSON（L1 §5.3 schema）。纯函数：输入三数据源 + 版本 + 时刻，输出 JSON 串，
     * 脱敏在组装时结构性生效（见类注释五规则）。
     */
    fun buildExportJson(
        history: List<CheckInHistoryEntity>,
        probeSamples: List<ProbeSampleStore.ProbeSample>,
        notificationLog: List<TronClassNotificationRecord>,
        appVersion: String,
        now: Long
    ): String = buildString {
        append("{\"format\":\"$FORMAT\"")
        append(",\"exportedAt\":$now")
        append(",\"appVersion\":\"")
        append(escape(appVersion))
        append("\"")

        // ---- history 节：checkin_history 行（L1 §5.1 九列） ----
        append(",\"history\":[")
        append(
            history.joinToString(",") { h ->
                buildString {
                    append("{\"id\":${h.id}")
                    append(",\"rollcallId\":\"").append(escape(h.rollcallId)).append("\"")
                    append(",\"kind\":\"").append(escape(h.kind)).append("\"")
                    append(",\"sourceRaw\":").append(nullableString(h.sourceRaw))
                    append(",\"outcome\":\"").append(escape(h.outcome)).append("\"")
                    append(",\"courseHint\":").append(nullableString(h.courseHint))
                    append(",\"channel\":\"").append(escape(h.channel)).append("\"")
                    append(",\"errorCode\":").append(nullableString(h.errorCode))
                    append(",\"occurredAt\":").append(h.occurredAt)
                    append("}")
                }
            }
        )
        append("]")

        // ---- probeSamples 节：ProbeSample 全字段（含 responseFull，L1 §5.5「完整数据」） ----
        append(",\"probeSamples\":[")
        append(
            probeSamples.joinToString(",") { p ->
                buildString {
                    append("{\"rollcallId\":\"").append(escape(p.rollcallId)).append("\"")
                    append(",\"endpoint\":\"").append(escape(p.endpoint)).append("\"")
                    append(",\"httpStatus\":").append(p.httpStatus)
                    append(",\"responseFull\":\"")
                    append(escape(sanitizeResponseFull(p.responseFull)))
                    append("\",\"responseDigest\":\"")
                    append(escape(sanitizeDigest(p.responseDigest)))
                    append("\",\"occurredAt\":").append(p.occurredAt)
                    append("}")
                }
            }
        )
        append("]")

        // ---- notificationLog 节：TronClassNotificationRecord（脱敏同自由文本规则） ----
        append(",\"notificationLog\":[")
        append(
            notificationLog.joinToString(",") { r ->
                buildString {
                    append("{\"channelId\":").append(nullableString(r.channelId))
                    append(",\"title\":").append(nullableString(r.title))
                    append(",\"text\":").append(nullableString(r.text))
                    append(",\"timestamp\":").append(r.timestamp)
                    append("}")
                }
            }
        )
        append("]")

        append("}")
    }

    /** nullable 字符串字段：null → JSON null；非 null → sanitizeFreeText + escape + 引号包裹 */
    private fun nullableString(raw: String?): String =
        raw?.let { "\"${escape(sanitizeFreeText(it))}\"" } ?: "null"

    /** JSON 字符串转义（对齐 ProbeSampleStore.escape：引号/反斜杠/控制字符全处理） */
    internal fun escape(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }

    // ================ Android 通道（不进单测；A5‴ 真机验） ================

    /**
     * SAF 另存通道：把导出 JSON 写入用户选定的 Uri（对齐 CheckInAssistViewModel
     * exportLocationsTo 的 contentResolver 写法）。成功返回写入字节数。
     */
    fun writeToUri(context: Context, uri: android.net.Uri, json: String): Result<Int> =
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                val bytes = json.toByteArray(Charsets.UTF_8)
                out.write(bytes)
                out.flush()
                bytes.size
            } ?: throw IllegalStateException("无法打开所选保存位置")
        }

    /**
     * 分享通道：导出 JSON 写 cacheDir 临时文件 → FileProvider contentUri → ACTION_SEND Intent
     * （FLAG_GRANT_READ_URI_PERMISSION；对齐 LogExporter.shareLogFile 范式）。
     * 失败返回 null（调用方提示）。
     */
    fun buildShareIntent(context: Context, json: String): Intent? = runCatching {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
            .format(java.util.Date())
        val dir = File(context.cacheDir, SHARE_DIR)
        dir.mkdirs()
        val file = File(dir, "chd_checkin_export_$stamp.json")
        file.writeText(json, Charsets.UTF_8)

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CHD课程表签到数据")
            putExtra(Intent.EXTRA_TEXT, "请查看附件中的签到数据 JSON（chd-checkin-export/1，已脱敏）")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }.getOrNull()

    /** 读取应用版本名（导出 schema appVersion 字段；查询失败退化 "unknown"） */
    fun readAppVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    }.getOrDefault("unknown")
}
