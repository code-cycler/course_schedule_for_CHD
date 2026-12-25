package com.example.course_schedule_for_chd_v002.data.local.trace

import com.example.course_schedule_for_chd_v002.util.AppLogger
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * [v159] 静默同步命中率留痕（契约层 §2.2 十条硬约束；构建层 S0.3）。
 *
 * 每条留痕只记五样：时间、触发来源、结果分类、原因档、耗时。落点是应用私有目录下的
 * [DIR_NAME]/，每天一个文件 `trace-YYYY-MM-DD.jsonl`，追加写，一行一条。不改数据库结构。
 *
 * 纪律：
 * - 来源、结果、原因档全是固定枚举。接口里没有任何自由文本参数，异常文字进不来。
 * - 写失败只记日志，不抛。日志只写固定的说明加异常的类名，不写异常文字
 *   （异常文字可能带路径；网络异常的文字还会带响应前 200 字）。
 * - 每次写入后删掉超过 [RETENTION_DAYS] 天的文件。只认 `trace-日期.jsonl` 这一种文件名。
 * - 目录、时钟、时区、日志器都可注入，单测指向临时目录。纯 JVM，零 Android 依赖。
 */
class SyncTraceStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val logger: (String) -> Unit = { AppLogger.w(TAG, it) },
) {

    /** 触发来源三种（契约层 §2.2 第 2 条） */
    enum class Source(val wire: String) {
        SYNC("sync"),
        PRECHECK("precheck"),
        RECONNECT("reconnect"),
    }

    /**
     * 原因档（构建层 S0.3 第 5 条）。一切正常时固定用 [NONE]。
     * [v189] 同步成功、但班级课表没取到时用 [CLASS_TABLE_UNAVAILABLE]：结果分类照常记有没有差异
     * （dual-table-drawer-onboarding 构建层 S2「班级课表取不到」）
     */
    enum class Reason(val wire: String) {
        NONE("none"),
        NOT_CONFIGURED("not_configured"),
        CAPTCHA_REQUIRED("captcha_required"),
        WRONG_PASSWORD("wrong_password"),
        PAGE_CHANGED("page_changed"),
        SUSPENDED("suspended"),
        COOLING("cooling"),
        NETWORK("network"),
        UNKNOWN("unknown"),
        CLASS_TABLE_UNAVAILABLE("class_table_unavailable"),
    }

    /** 静默同步的结果分类六种（契约层 §2.2 第 3 条） */
    enum class SyncResult(val wire: String) {
        NO_UPDATE("no_update"),
        UPDATE_FOUND("update_found"),
        RELOGIN_OK("relogin_ok"),
        RELOGIN_FAILED("relogin_failed"),
        OFFLINE("offline"),
        OTHER_ERROR("other_error"),
    }

    /** 课前自检的结果分类四种（契约层 §2.2 第 4 条） */
    enum class PrecheckResult(val wire: String) {
        OK("ok"),
        EXPIRED("expired"),
        OFFLINE("offline"),
        OTHER_ERROR("other_error"),
    }

    /** 自动重连的结果分类六种。构建层把契约层的「换票链走不通或超时」拆成了两类 */
    enum class ReconnectResult(val wire: String) {
        OK("ok"),
        OFFLINE("offline"),
        CAS_UNRECOVERABLE("cas_unrecoverable"),
        CHAIN_FAILED("chain_failed"),
        CHAIN_TIMEOUT("chain_timeout"),
        SELF_CHECK_FAILED("self_check_failed"),
    }

    /**
     * 一条留痕。三个子类各对应一种来源，结果只能取该来源自己的分类，搭配错在编译期就暴露。
     * 课前自检与自动重连的调用点分别在 S3b、S3c 才接上，在那之前只会产生 [Sync]。
     */
    sealed class Entry {
        abstract val source: Source
        abstract val result: String
        abstract val reason: Reason
        abstract val ms: Long

        /** 静默同步的一次尝试 */
        data class Sync(
            val outcome: SyncResult,
            override val reason: Reason,
            override val ms: Long,
        ) : Entry() {
            override val source: Source get() = Source.SYNC
            override val result: String get() = outcome.wire
        }

        /** 课前自检的一次尝试 */
        data class Precheck(
            val outcome: PrecheckResult,
            override val reason: Reason,
            override val ms: Long,
        ) : Entry() {
            override val source: Source get() = Source.PRECHECK
            override val result: String get() = outcome.wire
        }

        /** 自动重连的一次尝试 */
        data class Reconnect(
            val outcome: ReconnectResult,
            override val reason: Reason,
            override val ms: Long,
        ) : Entry() {
            override val source: Source get() = Source.RECONNECT
            override val result: String get() = outcome.wire
        }
    }

    /**
     * 追加一条留痕，然后清理过期文件。写失败只记日志，不抛。
     * 会读写文件，调用方放到 IO 线程调用。
     */
    @Synchronized
    fun record(entry: Entry) {
        val nowMs = now()
        runCatching {
            dir.mkdirs()
            File(dir, fileName(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()))
                .appendText(encode(entry, nowMs) + "\n")
        }.onFailure { logger("留痕写入失败（${it.javaClass.simpleName}）") }

        runCatching { deleteExpired(nowMs) }
            .onFailure { logger("留痕清理失败（${it.javaClass.simpleName}）") }
    }

    private fun deleteExpired(nowMs: Long) {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val oldestKept = today.minusDays(RETENTION_DAYS.toLong())
        for (file in dir.listFiles() ?: return) {
            // 不认识的文件名不碰：只清理本类自己写出来的文件
            val date = traceDate(file.name) ?: continue
            if (date.isBefore(oldestKept)) file.delete()
        }
    }

    private fun encode(entry: Entry, nowMs: Long): String =
        """{"t":$nowMs,"src":"${entry.source.wire}","result":"${entry.result}",""" +
            """"reason":"${entry.reason.wire}","ms":${entry.ms}}"""

    companion object {
        private const val TAG = "SyncTraceStore"

        /** 应用私有目录下的落点目录名 */
        const val DIR_NAME = "silent_sync_trace"

        /** 保留天数（构建层取 35；契约层下限是 35） */
        const val RETENTION_DAYS = 35

        private val FILE_NAME_REGEX = Regex("""trace-(\d{4}-\d{2}-\d{2})\.jsonl""")

        /** 一行留痕的白名单：五个字段、顺序固定、取值全是枚举里的名字、耗时不超过七位 */
        private val LINE_REGEX = Regex(
            """\{"t":\d{13},"src":"(sync|precheck|reconnect)",""" +
                """"result":"(no_update|update_found|relogin_ok|relogin_failed|offline|other_error|ok|expired|cas_unrecoverable|chain_failed|chain_timeout|self_check_failed)",""" +
                """"reason":"(none|not_configured|captcha_required|wrong_password|page_changed|suspended|cooling|network|unknown|class_table_unavailable)","ms":\d{1,7}\}"""
        )

        /** 每种来源允许的结果分类。导出时用来过滤搭配不当的行 */
        private val RESULTS_BY_SOURCE = mapOf(
            Source.SYNC.wire to SyncResult.entries.map { it.wire }.toSet(),
            Source.PRECHECK.wire to PrecheckResult.entries.map { it.wire }.toSet(),
            Source.RECONNECT.wire to ReconnectResult.entries.map { it.wire }.toSet(),
        )

        fun fileName(date: LocalDate): String = "trace-$date.jsonl"

        /** 从文件名里取日期。不是本类写的文件返回空 */
        fun traceDate(name: String): LocalDate? {
            val match = FILE_NAME_REGEX.matchEntire(name) ?: return null
            return runCatching { LocalDate.parse(match.groupValues[1]) }.getOrNull()
        }

        /**
         * 按日期升序列出目录下的留痕文件。目录不存在或没有留痕文件时返回空列表。
         * 导出留痕时用它，保证按日期顺序并入。
         */
        fun listTraceFiles(dir: File): List<Pair<LocalDate, File>> {
            val files = dir.listFiles() ?: return emptyList()
            return files
                .mapNotNull { file -> traceDate(file.name)?.let { date -> date to file } }
                .sortedBy { it.first }
        }

        /** 这一行是不是合格的留痕：格式对、取值在枚举里、来源与结果搭配得当 */
        fun isWellFormedLine(line: String): Boolean {
            val match = LINE_REGEX.matchEntire(line) ?: return false
            val (src, result) = match.destructured
            return RESULTS_BY_SOURCE[src]?.contains(result) == true
        }
    }
}
