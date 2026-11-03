package com.example.course_schedule_for_chd_v002.service.checkin.qr

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CheckInHistoryEntity
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RecentRollcall
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v152] E3 手动提交入口双兜底数据源派生单测（L1 §4 grill Q8）：
 * - 进程内缓存优先（statusUnknown=false）；
 * - 缓存空 → 历史表近 2h 检出兜底（statusUnknown=true，条目标注「状态未知，可能已关闭」）；
 * - 两源皆空 → 空列表（UI 提示先连接畅课）；
 * - Submitted 终态排除（两源都排除）；NUMBER/RADAR 不进二维码代提交入口；
 * - 同 id 去重取最新检出。
 */
class ManualSubmitEntriesTest {

    private val now = 1_700_000_000_000L
    private val window = ManualSubmitEntries.FALLBACK_WINDOW_MS

    private fun cache(
        id: String,
        hint: String? = "高等数学",
        kind: RollcallKind = RollcallKind.QR,
        at: Long = now
    ) = RecentRollcall(
        rollcallId = id, courseHint = hint, kind = kind, detectedAt = at
    )

    private fun row(
        id: String,
        kind: String = "QR",
        outcome: String = "SKIP_QR_DETECTED",
        at: Long = now,
        hint: String? = "高等数学"
    ) = CheckInHistoryEntity(
        rollcallId = id, kind = kind, outcome = outcome,
        channel = "Guidance", courseHint = hint, occurredAt = at
    )

    // ================ 源 1：进程内缓存优先 ================

    @Test
    fun `cache wins when non-empty - status known`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = listOf(cache("A1", hint = "数据结构")),
            historyRows = listOf(row("A1")),
            now = now
        )
        assertEquals(1, entries.size)
        assertEquals("A1", entries[0].rollcallId)
        assertEquals("数据结构", entries[0].courseHint)
        assertFalse("缓存条目状态已知", entries[0].statusUnknown)
    }

    @Test
    fun `cache dedups by id keeping latest detection`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = listOf(cache("A2", at = now - 1_000), cache("A2", hint = " newest", at = now)),
            historyRows = emptyList(),
            now = now
        )
        assertEquals(1, entries.size)
        assertEquals(now, entries[0].detectedAt)
    }

    @Test
    fun `cache entries already submitted are excluded`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = listOf(cache("A3")),
            historyRows = listOf(row("A3", outcome = "SUBMITTED")),
            now = now
        )
        assertTrue("已提交终态不再列出", entries.isEmpty())
    }

    @Test
    fun `number and radar kinds never enter qr manual entry`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = listOf(
                cache("B1", kind = RollcallKind.NUMBER),
                cache("B2", kind = RollcallKind.RADAR),
                cache("B3", kind = RollcallKind.QR),
                cache("B4", kind = RollcallKind.UNKNOWN)
            ),
            historyRows = emptyList(),
            now = now
        )
        assertEquals(listOf("B3", "B4"), entries.map { it.rollcallId })
    }

    // ================ 源 2：历史兜底（缓存空时） ================

    @Test
    fun `history fallback when cache empty - status unknown flagged`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = emptyList(),
            historyRows = listOf(row("C1", at = now - 60_000)),
            now = now
        )
        assertEquals(1, entries.size)
        assertEquals("C1", entries[0].rollcallId)
        assertTrue("历史兜底条目须标注状态未知", entries[0].statusUnknown)
    }

    @Test
    fun `history fallback respects two hour window`() {
        val inWindow = row("C2", at = now - window + 1_000)
        val outOfWindow = row("C3", at = now - window - 1_000)
        val entries = ManualSubmitEntries.derive(
            recentCache = emptyList(),
            historyRows = listOf(inWindow, outOfWindow),
            now = now
        )
        assertEquals(listOf("C2"), entries.map { it.rollcallId })
    }

    @Test
    fun `history fallback excludes submitted outcomes`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = emptyList(),
            historyRows = listOf(
                row("C4", outcome = "SUBMITTED"),
                row("C5", outcome = "QR_EXPIRED")
            ),
            now = now
        )
        assertEquals(listOf("C5"), entries.map { it.rollcallId })
    }

    @Test
    fun `history fallback filters non eligible kinds`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = emptyList(),
            historyRows = listOf(
                row("C6", kind = "NUMBER", outcome = "SKIP_NUMBER_DETECTED"),
                row("C7", kind = "RADAR", outcome = "SUBMITTED"),
                row("C8", kind = "QR", outcome = "SKIP_QR_DETECTED")
            ),
            now = now
        )
        assertEquals(listOf("C8"), entries.map { it.rollcallId })
    }

    // ================ 两源皆空 ================

    @Test
    fun `both sources empty yields empty list`() {
        val entries = ManualSubmitEntries.derive(
            recentCache = emptyList(),
            historyRows = emptyList(),
            now = now
        )
        assertTrue("UI 侧据此提示「先连接畅课」", entries.isEmpty())
    }

    // ================ 排序与容量 ================

    @Test
    fun `entries sorted by detection desc and capped`() {
        val caches = (1..15).map { cache("D$it", at = now - it * 1_000L) }
        val entries = ManualSubmitEntries.derive(
            recentCache = caches,
            historyRows = emptyList(),
            now = now
        )
        assertEquals(ManualSubmitEntries.MAX_ENTRIES, entries.size)
        assertEquals("D1", entries.first().rollcallId) // 最新检出在前
        assertTrue(entries.zipWithNext().all { (a, b) -> a.detectedAt >= b.detectedAt })
    }
}
