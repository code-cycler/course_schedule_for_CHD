package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView
import com.example.course_schedule_for_chd_v002.util.TestDataFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v191] 三种视图过滤口径单元测试（dual-table-drawer-onboarding 契约层 §2.3 第 3 条、§2.4 第 2 条）
 */
class ScheduleViewFilterTest {

    private val studentOnly = TestDataFactory.createCourse(
        id = 1, name = "高等数学", location = "A101", dayOfWeek = DayOfWeek.MONDAY,
    ).copy(source = CourseSource.STUDENT)
    private val bothSources = TestDataFactory.createCourse(
        id = 2, name = "大学物理", location = "B202", dayOfWeek = DayOfWeek.TUESDAY,
    ).copy(source = CourseSource.BOTH)
    private val classOnly = TestDataFactory.createCourse(
        id = 3, name = "专业导论", location = "C303", dayOfWeek = DayOfWeek.WEDNESDAY,
    ).copy(source = CourseSource.CLASS)
    private val all = listOf(studentOnly, bothSources, classOnly)

    @Test
    fun `merged view keeps all sources and excludes skipped arrangements`() {
        val skipped = setOf(ArrangementFingerprint.of(classOnly), ArrangementFingerprint.of(bothSources))

        assertEquals(all, ScheduleViewFilter.filter(all, ScheduleView.MERGED, emptySet()))
        assertEquals(listOf(studentOnly), ScheduleViewFilter.filter(all, ScheduleView.MERGED, skipped))
    }

    @Test
    fun `student view keeps student and both sources and ignores skipped markers`() {
        val skipped = setOf(ArrangementFingerprint.of(studentOnly), ArrangementFingerprint.of(bothSources))

        val filtered = ScheduleViewFilter.filter(all, ScheduleView.STUDENT, skipped)

        assertEquals(listOf(studentOnly, bothSources), filtered)
    }

    @Test
    fun `class view keeps class and both sources and ignores skipped markers`() {
        val skipped = setOf(ArrangementFingerprint.of(classOnly), ArrangementFingerprint.of(bothSources))

        val filtered = ScheduleViewFilter.filter(all, ScheduleView.CLASS, skipped)

        assertEquals(listOf(bothSources, classOnly), filtered)
    }

    @Test
    fun `skipping one arrangement does not hide another arrangement of the same course`() {
        val roomA = TestDataFactory.createCourse(
            id = 10, name = "实验课", location = "D101", dayOfWeek = DayOfWeek.THURSDAY,
        ).copy(source = CourseSource.CLASS)
        val roomB = roomA.copy(id = 11, location = "D102")
        val skipped = setOf(ArrangementFingerprint.of(roomA))

        val merged = ScheduleViewFilter.filter(listOf(roomA, roomB), ScheduleView.MERGED, skipped)

        assertEquals(listOf(roomB), merged)
    }

    @Test
    fun `empty input returns empty list for all views`() {
        for (view in ScheduleView.entries) {
            assertTrue(ScheduleViewFilter.filter(emptyList(), view, setOf("any")).isEmpty())
        }
    }

    @Test
    fun `v192 only class-only courses show the class badge`() {
        assertEquals(false, studentOnly.showClassBadge)
        assertEquals(false, bothSources.showClassBadge)
        assertEquals(true, classOnly.showClassBadge)
    }
}
