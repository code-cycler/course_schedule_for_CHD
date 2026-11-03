package com.example.course_schedule_for_chd_v002.service.checkin.qr

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingService
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RecentRollcall
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind

/**
 * [v152] E3 手动提交入口条目（L1 §4 手动入口组）：「手动提交」列出的可提交签到。
 *
 * @param statusUnknown true = 来自历史表兜底（进程内缓存无该条目——服务可能已重启，
 *   签到关闭无服务端推送），条目须标注「状态未知，可能已关闭」管理过期预期
 */
data class ManualSubmitEntry(
    val rollcallId: String,
    val courseHint: String?,
    val kind: RollcallKind,
    val detectedAt: Long,
    val statusUnknown: Boolean
)

/**
 * 手动入口双兜底数据源派生（L1 §4 grill Q8 修订；纯函数可单测）：
 *
 * 1. **进程内缓存优先**：[PollingService.recentDiscoveries] 最近发现列表（kind ∈ QR/UNKNOWN
 *    ——NUMBER 有通知直输路径、RADAR 有自动链，不进二维码代提交入口）；
 * 2. **缓存空 → 历史表兜底**：近 [windowMs]（默认 2h）内检出且无 Submitted 终态的
 *    rollcall（statusUnknown=true）；
 * 3. **两源皆空** → 返回空列表（UI 提示先连接畅课）。
 *
 * 提交终态排除对两源都生效：已 Submitted 的 rollcall 不再列出（换条目取每 id 最新一条）。
 */
object ManualSubmitEntries {

    /** 历史兜底时间窗（L1 §4：近 2h 内检出） */
    const val FALLBACK_WINDOW_MS: Long = 2 * 60 * 60 * 1000L

    /** 列表容量上限（轻量缓存与兜底列表同上限，防卡片刷屏） */
    const val MAX_ENTRIES: Int = 10

    /** 二维码代提交入口可列的 kind 闭集 */
    private val MANUAL_ELIGIBLE_KINDS = setOf(RollcallKind.QR, RollcallKind.UNKNOWN)

    private const val OUTCOME_SUBMITTED = "SUBMITTED"

    fun derive(
        recentCache: List<RecentRollcall>,
        historyRows: List<CheckInHistoryEntity>,
        now: Long,
        windowMs: Long = FALLBACK_WINDOW_MS
    ): List<ManualSubmitEntry> {
        val submittedIds = historyRows
            .filter { it.outcome == OUTCOME_SUBMITTED }
            .map { it.rollcallId }
            .toSet()
        // 源 1：进程内缓存（同 id 去重取最新检出；已 Submitted 的条目剔除）
        val fromCache = recentCache
            .filter { it.kind in MANUAL_ELIGIBLE_KINDS && it.rollcallId !in submittedIds }
            .groupBy { it.rollcallId }
            .map { (_, items) -> items.maxByOrNull { it.detectedAt }!! }
            .map {
                ManualSubmitEntry(
                    rollcallId = it.rollcallId,
                    courseHint = it.courseHint,
                    kind = it.kind,
                    detectedAt = it.detectedAt,
                    statusUnknown = false
                )
            }
            .sortedByDescending { it.detectedAt }
        if (fromCache.isNotEmpty()) return fromCache.take(MAX_ENTRIES)

        // 源 2：近 2h 历史兜底（无 Submitted 终态 + kind 可列；每 id 取最新一条）
        val windowStart = now - windowMs
        return historyRows
            .filter { it.occurredAt >= windowStart && it.rollcallId !in submittedIds }
            .filter { kindOf(it.kind) in MANUAL_ELIGIBLE_KINDS }
            .groupBy { it.rollcallId }
            .map { (_, rows) -> rows.maxByOrNull { it.occurredAt }!! }
            .map {
                ManualSubmitEntry(
                    rollcallId = it.rollcallId,
                    courseHint = it.courseHint,
                    kind = kindOf(it.kind),
                    detectedAt = it.occurredAt,
                    statusUnknown = true
                )
            }
            .sortedByDescending { it.detectedAt }
            .take(MAX_ENTRIES)
    }

    /** 历史列 kind 字符串 → RollcallKind（闭集外保守归 UNKNOWN） */
    private fun kindOf(name: String): RollcallKind =
        RollcallKind.entries.firstOrNull { it.name == name } ?: RollcallKind.UNKNOWN
}
