package com.example.course_schedule_for_chd_v002.service.checkin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v126] 签到会话级去重单测（ADR-0006：归一化课程名 + 2 分钟窗 + ID 优先 + 无键退化纯时间窗）
 */
class CheckInDeduperTest {

    private val t0 = 1_000_000L
    /** 与 CheckInDeduper.DEFAULT_WINDOW_MS 同值（默认 2 分钟窗） */
    private val window = 2 * 60 * 1000L

    @Before
    fun reset() = CheckInDeduper.reset()

    private fun notification(courseHint: String? = null, checkInId: String? = null, at: Long = t0) =
        CheckInTriggerEvent(
            source = CheckInTriggerSource.Notification,
            timestamp = at,
            courseHint = courseHint,
            checkInId = checkInId
        )

    @Test
    fun `same course within window is suppressed`() {
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0))
        assertTrue(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0 + 30_000))
    }

    @Test
    fun `different courses are not suppressed`() {
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0))
        assertFalse(CheckInDeduper.shouldSuppress(notification("大学英语"), now = t0 + 30_000))
    }

    @Test
    fun `course name normalization ignores case and whitespace`() {
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0))
        assertTrue(CheckInDeduper.shouldSuppress(notification("  高等数学 "), now = t0 + 10_000))
    }

    @Test
    fun `outside window not suppressed`() {
        val window = 2 * 60 * 1000L
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0))
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0 + window + 1))
    }

    @Test
    fun `no courseHint degrades to pure time window`() {
        // 无 ID 无 courseHint：共享占位键，同窗内相互抑制（接受误并权衡）
        assertFalse(CheckInDeduper.shouldSuppress(notification(), now = t0))
        assertTrue(CheckInDeduper.shouldSuppress(notification(), now = t0 + 30_000))
    }

    @Test
    fun `checkInId takes precedence over courseHint`() {
        // 同一签到 ID 但课程名不同（轮询与通知两源）→ 抑制；不同 ID 同课程名 → 不抑制
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学", checkInId = "sig-1"), now = t0))
        assertTrue(CheckInDeduper.shouldSuppress(notification("大学英语", checkInId = "sig-1"), now = t0 + 5_000))
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学", checkInId = "sig-2"), now = t0 + 6_000))
    }

    @Test
    fun `polling source shares session with notification source`() {
        // 多源并存语义：通知源先触发，轮询源同课程同窗命中 → 抑制（同一签到只响应一次）
        assertFalse(CheckInDeduper.shouldSuppress(notification("高等数学"), now = t0))
        val polling = CheckInTriggerEvent(
            source = CheckInTriggerSource.Polling,
            timestamp = t0 + 10_000,
            courseHint = "高等数学"
        )
        assertTrue(CheckInDeduper.shouldSuppress(polling, now = t0 + 10_000))
    }

    // ================ [v140] C5 只读查询与显式写入拆分 ================

    @Test
    fun `hasRecentSession is read-only - repeated queries do not extend window`() {
        // 只读不写：反复查询不刷新记录时刻（记录型 shouldSuppress 查一次就刷新一次）
        assertFalse(CheckInDeduper.hasRecentSession(notification("高数", checkInId = "rc-1"), now = t0))
        assertTrue(CheckInDeduper.markAndQuery("rc-1", t0))
        // 多次只读查询后，原记录时刻不变——过窗后查询即失效
        repeat(3) {
            assertTrue(CheckInDeduper.hasRecentSession(notification(checkInId = "rc-1"), now = t0 + 30_000))
        }
        assertFalse(CheckInDeduper.hasRecentSession(notification(checkInId = "rc-1"), now = t0 + window + 1))
    }

    @Test
    fun `markSession writes and hasRecentSession sees it`() {
        val e = notification(checkInId = "rc-2")
        CheckInDeduper.markSession(e, now = t0)
        assertTrue(CheckInDeduper.hasRecentSession(e, now = t0 + 60_000))
        assertFalse(CheckInDeduper.hasRecentSession(e, now = t0 + window + 1))
    }

    /** 辅助：写入后立即查询（模拟引擎 Submitted 后 markSession 的场景） */
    private fun CheckInDeduper.markAndQuery(id: String, now: Long): Boolean {
        markSession(notification(checkInId = id), now = now)
        return hasRecentSession(notification(checkInId = id), now = now)
    }
}
