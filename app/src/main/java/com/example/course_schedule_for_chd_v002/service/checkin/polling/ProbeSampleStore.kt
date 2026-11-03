package com.example.course_schedule_for_chd_v002.service.checkin.polling

import com.example.course_schedule_for_chd_v002.util.AppLogger
import java.io.File

/**
 * [v152] E2 探针结构化样本存储（L1 §5.5 契约，grill W01 Q4 修订：完整响应）。
 *
 * JSONL 追加存储：每样本一行 JSON，文件位于构造注入的 [file]（生产路径 = filesDir/
 * probe_samples.jsonl，由 di/AppModule 传入；纯 JVM 单测注入临时目录——零 Android 依赖）。
 *
 * 纪律：
 * - 环形 cap [CAP]（100 条，超出删最旧）——cap 100 × ~4KB ≈ 400KB 可接受；
 * - 单样本 [ProbeSample.responseFull] 上限 [SAMPLE_MAX_CHARS]（对齐 [AppLogger.RAW_LINE_MAX]
 *   的 4KB 截断纪律，超限截断并附长度标记）；
 * - [ProbeSample.responseDigest] ≤ [DIGEST_MAX_CHARS]（256，仅列表摘要显示，导出 schema 用）。
 *
 * 本批只建 store + 单测；RollcallProbe 各请求完成处的采集接线留 E3
 * （PollingService/Probe 改造批做，避免本批触碰雷达链行为）。
 */
class ProbeSampleStore(private val file: File) {

    /** 一条探针样本（L1 §5.5 字段契约；endpoint ∈ lite|detail|student|list） */
    data class ProbeSample(
        val rollcallId: String,
        val endpoint: String,
        val httpStatus: Int,
        /** 完整响应原文（append 时超 4KB 截断，纪律对齐 logRaw） */
        val responseFull: String,
        /** ≤256 字符摘要（仅列表摘要显示） */
        val responseDigest: String,
        val occurredAt: Long
    )

    /** 环形容量上限（L1 §5.5 cap 100） */
    val cap: Int = CAP

    /** 追加一条样本（环形淘汰最旧；文件 IO 失败只留痕不抛——调用方多为 fire-and-forget 链） */
    @Synchronized
    fun append(sample: ProbeSample) {
        val effective = sample.copy(
            responseFull = AppLogger.capRawLine(sample.responseFull, SAMPLE_MAX_CHARS),
            responseDigest = sample.responseDigest.take(DIGEST_MAX_CHARS)
        )
        runCatching {
            val existing = readAll()
            val updated = (existing + effective).let { list ->
                if (list.size > CAP) list.subList(list.size - CAP, list.size) else list
            }
            file.parentFile?.mkdirs()
            file.writeText(updated.joinToString("\n") { encode(it) })
        }.onFailure {
            AppLogger.w(TAG, "探针样本落盘失败（纯留痕）: ${it.message ?: it.javaClass.simpleName}")
        }
    }

    /** 读取全部样本（写入顺序 = 发生顺序，最旧在前）；文件不存在/损坏行跳过 */
    @Synchronized
    fun readAll(): List<ProbeSample> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line -> line.trim().takeIf { it.isNotEmpty() } }
                .mapNotNull { runCatching { decode(it) }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    /** 清空样本（用户侧清理入口预留） */
    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }

    companion object {
        private const val TAG = "ProbeSampleStore"
        private const val CAP = 100

        /** 单样本 responseFull 上限（对齐 AppLogger.RAW_LINE_MAX 的 4KB 截断纪律） */
        const val SAMPLE_MAX_CHARS = AppLogger.RAW_LINE_MAX

        /** digest 上限（L1 §5.5：≤256 字符） */
        const val DIGEST_MAX_CHARS = 256

        // ================ JSONL 编解码（手写 JSON，项目范式） ================

        private fun encode(s: ProbeSample): String =
            buildString {
                append("{\"rollcallId\":\"${escape(s.rollcallId)}\"")
                append(",\"endpoint\":\"${escape(s.endpoint)}\"")
                append(",\"httpStatus\":${s.httpStatus}")
                append(",\"responseFull\":\"${escape(s.responseFull)}\"")
                append(",\"responseDigest\":\"${escape(s.responseDigest)}\"")
                append(",\"occurredAt\":${s.occurredAt}")
                append("}")
            }

        /** 解析单行（扁平 JSON 对象：字符串/数字六字段）；结构不符返回 null */
        private fun decode(line: String): ProbeSample? {
            val fields = parseFlatObject(line) ?: return null
            val rollcallId = fields.str("rollcallId") ?: return null
            val httpStatus = fields.num("httpStatus") ?: return null
            val occurredAt = fields.long("occurredAt") ?: return null
            return ProbeSample(
                rollcallId = rollcallId,
                endpoint = fields.str("endpoint") ?: "",
                httpStatus = httpStatus,
                responseFull = fields.str("responseFull") ?: "",
                responseDigest = fields.str("responseDigest") ?: "",
                occurredAt = occurredAt
            )
        }

        /** 扁平 JSON 对象解析（键 → 原始值文本；尊重字符串转义，值不跨对象边界） */
        private fun parseFlatObject(line: String): Map<String, String>? {
            val s = line.trim()
            if (!s.startsWith("{") || !s.endsWith("}")) return null
            val body = s.substring(1, s.length - 1)
            val result = mutableMapOf<String, String>()
            var i = 0
            while (i < body.length) {
                while (i < body.length && (body[i].isWhitespace() || body[i] == ',')) i++
                if (i >= body.length) break
                if (body[i] != '"') return null
                val key = readString(body, i) ?: return null
                i = key.second
                while (i < body.length && body[i].isWhitespace()) i++
                if (i >= body.length || body[i] != ':') return null
                i++
                while (i < body.length && body[i].isWhitespace()) i++
                if (i < body.length && body[i] == '"') {
                    val value = readString(body, i) ?: return null
                    result[key.first] = value.first
                    i = value.second
                } else {
                    // 数字/null 原文（到逗号或结尾）
                    val start = i
                    while (i < body.length && body[i] != ',') i++
                    result[key.first] = body.substring(start, i).trim()
                }
            }
            return result
        }

        /** 从 start（指向 '"'）读取一个 JSON 字符串，返回（值, 结束下标+1）；反转义 */
        private fun readString(s: String, start: Int): Pair<String, Int>? {
            if (start >= s.length || s[start] != '"') return null
            val sb = StringBuilder()
            var i = start + 1
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    val next = s[i + 1]
                    when (next) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            val code = if (i + 6 <= s.length) s.substring(i + 2, i + 6).toIntOrNull(16) else null
                            if (code != null) sb.append(code.toChar()) else sb.append(next)
                        }
                        else -> sb.append(next)
                    }
                    i += if (next == 'u') 6 else 2
                } else if (c == '"') {
                    return sb.toString() to (i + 1)
                } else {
                    sb.append(c)
                    i++
                }
            }
            return null // 未闭合
        }

        private fun Map<String, String>.str(key: String): String? {
            val raw = this[key] ?: return null
            return if (raw == "null") null else raw
        }

        private fun Map<String, String>.num(key: String): Int? = this[key]?.trim()?.toIntOrNull()

        /** epoch 毫秒需 Long 精度（13 位数字 Int 装不下） */
        private fun Map<String, String>.long(key: String): Long? = this[key]?.trim()?.toLongOrNull()

        private fun escape(s: String): String = buildString {
            for (c in s) when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }
}
