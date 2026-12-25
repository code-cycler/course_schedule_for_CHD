package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v186] 安排指纹单测（构建层 S0.4，至少四组）。测试数据全是编造值。
 */
class ArrangementFingerprintTest {

    // ================ 同一条安排，指纹相同 ================

    @Test
    fun `same arrangement gives the same fingerprint`() {
        val first = course()
        val second = course()

        assertEquals(ArrangementFingerprint.of(first), ArrangementFingerprint.of(second))
    }

    @Test
    fun `fields outside the seven do not affect the fingerprint`() {
        val base = course()
        val sameArrangement = base.copy(
            id = 42L,
            startWeek = 3,
            endWeek = 9,
            courseType = CourseType.ELECTIVE,
            credit = 2.5,
            semester = "2099-2100-2",
            source = CourseSource.BOTH
        )

        assertEquals(ArrangementFingerprint.of(base), ArrangementFingerprint.of(sameArrangement))
    }

    // ================ 任一字段不同，指纹不同 ================

    @Test
    fun `any of the seven fields differing changes the fingerprint`() {
        val base = ArrangementFingerprint.of(course())
        val variants = listOf(
            course(name = "别的课名"),
            course(teacher = "别的教师"),
            course(location = "别的教室"),
            course(dayOfWeek = DayOfWeek.TUESDAY),
            course(startNode = 3),
            course(endNode = 4),
            course(bitmap = "0101010101010101")
        )

        assertEquals(7, variants.size)
        variants.forEach { assertNotEquals(base, ArrangementFingerprint.of(it)) }
        // 七个变体两两之间也不同
        val all = variants.map { ArrangementFingerprint.of(it) }
        assertEquals(all.size, all.toSet().size)
    }

    // ================ 字段里带竖线或反斜杠 ================

    @Test
    fun `separator inside a field does not collide with the real separator`() {
        val pipeInName = course(name = "a|b", teacher = "c")
        val pipeInTeacher = course(name = "a", teacher = "b|c")
        val escapedPipeInName = course(name = "a\\|b", teacher = "c")

        val fingerprints = listOf(pipeInName, pipeInTeacher, escapedPipeInName).map { ArrangementFingerprint.of(it) }
        assertEquals(3, fingerprints.toSet().size)
    }

    @Test
    fun `backslash inside a field is escaped`() {
        val backslashInName = course(name = "c\\d", teacher = "e")
        val plainInName = course(name = "cd", teacher = "e")

        assertNotEquals(ArrangementFingerprint.of(backslashInName), ArrangementFingerprint.of(plainInName))
    }

    @Test
    fun `field order and escaping are fixed`() {
        val fingerprint = ArrangementFingerprint.of(
            course(name = "a|b", teacher = "c\\d", location = "L", dayOfWeek = DayOfWeek.WEDNESDAY, startNode = 5, endNode = 6, bitmap = "0101")
        )

        // 课程名、教师、教室、星期、起始节、结束节、周次位图；字段里的竖线与反斜杠前各加一个反斜杠
        assertEquals("a\\|b|c\\\\d|L|3|5|6|0101", fingerprint)
    }

    // ================ 周次位图原样保留 ================

    @Test
    fun `weeks bitmap is kept verbatim`() {
        val bitmap = "0111111111111111000000000000000000000000000000000000000"
        val fingerprint = ArrangementFingerprint.of(course(bitmap = bitmap))

        assertEquals(7, fingerprint.split(Regex("(?<!\\\\)\\|")).size)
        assertTrue(fingerprint, fingerprint.endsWith("|$bitmap"))
    }

    @Test
    fun `missing bitmap leaves the last field empty`() {
        val fingerprint = ArrangementFingerprint.of(course(bitmap = null))

        assertTrue(fingerprint, fingerprint.endsWith("|"))
        // 两条都没有位图、其余六字段相同，算同一条安排
        assertEquals(fingerprint, ArrangementFingerprint.of(course(bitmap = null)))
        assertNotEquals(fingerprint, ArrangementFingerprint.of(course(bitmap = "01")))
    }

    // ================ 辅助 ================

    private fun course(
        name: String = "示例课程",
        teacher: String = "教师甲",
        location: String = "教学楼A-101",
        dayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
        startNode: Int = 1,
        endNode: Int = 2,
        bitmap: String? = "0111111111111111"
    ) = Course(
        id = 0L,
        name = name,
        teacher = teacher,
        location = location,
        dayOfWeek = dayOfWeek,
        startWeek = 1,
        endWeek = 16,
        startNode = startNode,
        endNode = endNode,
        courseType = CourseType.REQUIRED,
        credit = 0.0,
        remark = bitmap?.let { "weeksBitmap:$it" } ?: "",
        semester = "2099-2100-1"
    )
}
