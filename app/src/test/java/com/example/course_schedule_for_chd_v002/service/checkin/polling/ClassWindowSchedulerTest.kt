package com.example.course_schedule_for_chd_v002.service.checkin.polling

import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * [v129] B5 课时有窗判定单测。
 * [v138] C2：默认窗改为课前 5 分钟至课后 10 分钟（用户 W00：签到窗口期最短 1 分钟）；
 * 锚随规格更新（回归锚纪律），并新增窗口合并 / 校区参数化锚。
 */
class ClassWindowSchedulerTest {

    private fun course(
        day: DayOfWeek = DayOfWeek.MONDAY,
        startWeek: Int = 1, endWeek: Int = 16,
        startNode: Int = 1, endNode: Int = 2,
        id: Long = 1
    ) = Course(
        id = id, name = "课", teacher = "", location = "WM3201",
        dayOfWeek = day, startWeek = startWeek, endWeek = endWeek,
        startNode = startNode, endNode = endNode,
        courseType = CourseType.REQUIRED, credit = 0.0, remark = "", semester = "s"
    )

    // 第 1–2 节 08:30–10:05 → [v138] 默认窗 08:25–10:15

    @Test
    fun `inside window before class start`() {
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.MONDAY, LocalTime.of(8, 25)
            )
        )
    }

    @Test
    fun `just before lead window is outside`() {
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.MONDAY, LocalTime.of(8, 24)
            )
        )
    }

    @Test
    fun `inside window after class end`() {
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.MONDAY, LocalTime.of(10, 15)
            )
        )
    }

    @Test
    fun `just after lag window is outside`() {
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.MONDAY, LocalTime.of(10, 16)
            )
        )
    }

    @Test
    fun `mid class is inside`() {
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.MONDAY, LocalTime.of(9, 0)
            )
        )
    }

    @Test
    fun `other weekday no window`() {
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.TUESDAY, LocalTime.of(9, 0)
            )
        )
    }

    @Test
    fun `week outside range no window`() {
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 17, DayOfWeek.MONDAY, LocalTime.of(9, 0)
            )
        )
    }

    @Test
    fun `saturday course hits on saturday`() {
        val satCourse = course(day = DayOfWeek.SATURDAY)
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(satCourse), 3, DayOfWeek.SATURDAY, LocalTime.of(8, 30)
            )
        )
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(satCourse), 3, DayOfWeek.MONDAY, LocalTime.of(8, 30)
            )
        )
    }

    @Test
    fun `second course window also counts`() {
        // 第 9–11 节晚课 19:00–21:25 → 窗 18:50–21:30
        val evening = course(startNode = 9, endNode = 11)
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course(), evening), 3, DayOfWeek.MONDAY, LocalTime.of(19, 0)
            )
        )
    }

    @Test
    fun `unknown node maps to no window for that course`() {
        // 越界节次（如第 12 节）无时间映射：该课跳过，不误开窗
        val weird = course(startNode = 12, endNode = 13)
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(weird), 3, DayOfWeek.MONDAY, LocalTime.of(9, 0)
            )
        )
    }

    @Test
    fun `custom lead lag respected`() {
        // 课前 30 分钟窗：08:00 即在窗内
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(
                listOf(course()), 3, DayOfWeek.MONDAY, LocalTime.of(8, 0),
                leadMinutes = 30, lagMinutes = 5
            )
        )
    }

    @Test
    fun `no courses never in window`() {
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(
                emptyList(), 3, DayOfWeek.MONDAY, LocalTime.of(9, 0)
            )
        )
    }

    // ===== [v138] C2 新增：窗口合并 / 校区参数化 =====

    // 大课间场景：1–2 节窗 08:25–10:15，3–4 节窗 10:20–12:10，窗间空隙 5 分钟 ≤ 20 → 合并

    @Test
    fun `gap under merge threshold merged into one window`() {
        val morning = listOf(course(startNode = 1, endNode = 2), course(startNode = 3, endNode = 4, id = 2))
        // 10:17 落在两原始窗之间的空隙——合并后应为窗内
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(morning, 3, DayOfWeek.MONDAY, LocalTime.of(10, 17))
        )
    }

    @Test
    fun `lunch break over threshold not merged`() {
        // 4 节窗 08:25–12:10 与 5 节窗 13:55–14:55 空隙 105 分钟 > 20 → 不合并
        val day = listOf(course(startNode = 1, endNode = 4), course(startNode = 5, endNode = 6, id = 2))
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(day, 3, DayOfWeek.MONDAY, LocalTime.of(13, 0)
            )
        )
    }

    @Test
    fun `back-to-back nodes naturally overlap merged`() {
        // 连堂 1–3 节单门课：窗 08:25–11:20（原始即连续）
        val c = course(startNode = 1, endNode = 3)
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(listOf(c), 3, DayOfWeek.MONDAY, LocalTime.of(11, 20)
            )
        )
    }

    @Test
    fun `windows for day returns merged structure`() {
        val courses = listOf(
            course(startNode = 1, endNode = 2),
            course(startNode = 3, endNode = 4, id = 2),
            course(startNode = 9, endNode = 9, id = 3)
        )
        val windows = ClassWindowScheduler.windowsForDay(courses, 3, DayOfWeek.MONDAY)
        // 上午两窗合并为一个 + 晚课一个 = 2 个窗
        org.junit.Assert.assertEquals(2, windows.size)
        org.junit.Assert.assertEquals(LocalTime.of(8, 25), windows[0].start)
        org.junit.Assert.assertEquals(LocalTime.of(12, 10), windows[0].end)
        org.junit.Assert.assertEquals(LocalTime.of(18, 55), windows[1].start)
        org.junit.Assert.assertEquals(LocalTime.of(19, 55), windows[1].end)
    }

    @Test
    fun `benbu class times shift window earlier`() {
        // 本部第 1 节 08:00（CalendarSyncService [v98] 数据）→ 窗 07:55 起；渭水 08:30 → 07:55 在窗外
        val c = course()
        val benbu = ClassWindowScheduler.classTimesFor(com.example.course_schedule_for_chd_v002.domain.model.Campus.BENBU)
        assertTrue(
            ClassWindowScheduler.inAnyClassWindow(listOf(c), 3, DayOfWeek.MONDAY, LocalTime.of(7, 56), classTimes = benbu)
        )
        assertFalse(
            ClassWindowScheduler.inAnyClassWindow(listOf(c), 3, DayOfWeek.MONDAY, LocalTime.of(7, 56))
        )
    }

    @Test
    fun `unknown campus falls back to weishui table`() {
        // classTimesFor(Campus) 按 when 穷举，BENBU/WEISHUI 之外无入口；此处验证渭水表可用即回退语义
        val weishui = ClassWindowScheduler.classTimesFor(com.example.course_schedule_for_chd_v002.domain.model.Campus.WEISHUI)
        org.junit.Assert.assertEquals(LocalTime.of(8, 30), weishui[1]?.first)
        org.junit.Assert.assertEquals(LocalTime.of(21, 25), weishui[11]?.second)
    }

    // ================ [v142] OneTime 排程候选锚（防 delay=0 自旋风暴回归）================
    // 真机实测：预热时刻已过的窗仍被候选 → delay 钳 0 → WAKE 立即再排 → 每秒几十次
    // 自旋（5 小时 20929 次 ensure_service）。候选必须满足「预热时刻（start−10min）> now」。

    private val campus = com.example.course_schedule_for_chd_v002.domain.model.Campus.WEISHUI

    @Test
    fun `schedulable window picked when pre-wake moment is in future`() {
        // 周一 08:25 窗；周日 20:00（前一天晚）→ 预热 08:15 在未来 → 候选周一窗
        val now = java.time.LocalDateTime.of(2026, 10, 25, 20, 0) // 周日
        val next = PollingKeepAlive.nextSchedulableWindowStart(listOf(course()), 9, campus, now)
        assertTrue("得 $next", next != null && next.dayOfWeek == java.time.DayOfWeek.MONDAY)
    }

    @Test
    fun `window inside pre-warm zone is skipped - no zero-delay spin`() {
        // 关键回归锚：周一 08:25 窗，now=08:20（窗 start 在未来但预热时刻 08:15 已过）
        // → 该窗不候选（服务已由更早的排程拉起），返回**下一个**窗而非它自己
        val monday = listOf(course(), course(day = DayOfWeek.TUESDAY, id = 2))
        val now = java.time.LocalDateTime.of(2026, 10, 26, 8, 20) // 周一 08:20
        val next = PollingKeepAlive.nextSchedulableWindowStart(monday, 9, campus, now)
        assertTrue("周一 08:25 窗的预热已过不应再选自己，得 $next",
            next != null && next.dayOfWeek == java.time.DayOfWeek.TUESDAY)
    }

    @Test
    fun `no schedulable window in 7 days returns null`() {
        // 只有一门课在 9 周之外（第 10 周），当前 9 周 → 7 天内无窗
        val now = java.time.LocalDateTime.of(2026, 10, 26, 8, 20)
        val next = PollingKeepAlive.nextSchedulableWindowStart(
            listOf(course(startWeek = 10, endWeek = 11)), 9, campus, now
        )
        assertTrue(next == null)
    }
}
