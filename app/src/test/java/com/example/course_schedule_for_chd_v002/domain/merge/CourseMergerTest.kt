package com.example.course_schedule_for_chd_v002.domain.merge

import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v186] 合并器单测（构建层 S0.3，至少五组）。测试数据全是编造值。
 */
class CourseMergerTest {

    // ================ 逐字段相同只出一条，来源是两张表都有 ================

    @Test
    fun `identical records in both tables come out once as both`() {
        val merged = CourseMerger.merge(
            studentCourses = listOf(course(name = "示例课程甲"), course(name = "示例课程乙")),
            classCourses = listOf(course(name = "示例课程乙"), course(name = "示例课程丙"))
        )

        assertEquals(listOf("示例课程甲", "示例课程乙", "示例课程丙"), merged.map { it.name })
        assertEquals(
            listOf(CourseSource.STUDENT, CourseSource.BOTH, CourseSource.CLASS),
            merged.map { it.source }
        )
    }

    @Test
    fun `record only in student table keeps student source`() {
        val merged = CourseMerger.merge(listOf(course()), classCourses = emptyList())

        assertEquals(1, merged.size)
        assertEquals(CourseSource.STUDENT, merged.single().source)
    }

    @Test
    fun `record only in class table is appended as class source`() {
        val merged = CourseMerger.merge(studentCourses = emptyList(), classCourses = listOf(course()))

        assertEquals(1, merged.size)
        assertEquals(CourseSource.CLASS, merged.single().source)
    }

    // ================ 同课同格但教室或周次不同，各出各的 ================

    @Test
    fun `same course same slot but different room or weeks stay as two records`() {
        val student = course(name = "示例课程", location = "教学楼A-101", bitmap = "0111111111111111")
        val differentRoom = student.copy(location = "教学楼B-202")
        val differentWeeks = student.copy(remark = "weeksBitmap:0101010101010101")

        val byRoom = CourseMerger.merge(listOf(student), listOf(differentRoom))
        assertEquals(2, byRoom.size)
        assertEquals(listOf(CourseSource.STUDENT, CourseSource.CLASS), byRoom.map { it.source })

        val byWeeks = CourseMerger.merge(listOf(student), listOf(differentWeeks))
        assertEquals(2, byWeeks.size)
        assertEquals(listOf(CourseSource.STUDENT, CourseSource.CLASS), byWeeks.map { it.source })
    }

    // ================ 一边为空 ================

    @Test
    fun `either side empty or both empty`() {
        val students = listOf(course(name = "甲"), course(name = "乙"))
        val classes = listOf(course(name = "丙"), course(name = "丁"))

        val noClass = CourseMerger.merge(students, emptyList())
        assertEquals(listOf("甲", "乙"), noClass.map { it.name })
        assertTrue(noClass.all { it.source == CourseSource.STUDENT })

        val noStudent = CourseMerger.merge(emptyList(), classes)
        assertEquals(listOf("丙", "丁"), noStudent.map { it.name })
        assertTrue(noStudent.all { it.source == CourseSource.CLASS })

        assertTrue(CourseMerger.merge(emptyList(), emptyList()).isEmpty())
    }

    // ================ 顺序稳定 ================

    @Test
    fun `order is students first then class only, each in original order`() {
        val students = listOf(course(name = "乙"), course(name = "甲"), course(name = "共有"))
        val classes = listOf(course(name = "丁"), course(name = "共有"), course(name = "丙"))

        val merged = CourseMerger.merge(students, classes)

        assertEquals(listOf("乙", "甲", "共有", "丁", "丙"), merged.map { it.name })
        // 再合一次，结果逐条相同
        assertEquals(merged, CourseMerger.merge(students, classes))
        assertEquals(listOf(CourseSource.STUDENT, CourseSource.STUDENT, CourseSource.BOTH, CourseSource.CLASS, CourseSource.CLASS), merged.map { it.source })
    }

    // ================ 比较口径 ================

    @Test
    fun `teacher is compared as the raw string`() {
        val merged = CourseMerger.merge(
            listOf(course(teacher = "教师甲,教师乙")),
            listOf(course(teacher = "教师乙,教师甲"))
        )

        // 已知边界：多教师的课，两张表里教师先后不同就算两条
        assertEquals(2, merged.size)
    }

    @Test
    fun `input sources are rejudged from the two tables`() {
        val merged = CourseMerger.merge(
            listOf(course(name = "甲").copy(source = CourseSource.CLASS), course(name = "共有").copy(source = CourseSource.CLASS)),
            listOf(course(name = "乙").copy(source = CourseSource.BOTH), course(name = "共有").copy(source = CourseSource.STUDENT))
        )

        assertEquals(
            listOf("甲" to CourseSource.STUDENT, "共有" to CourseSource.BOTH, "乙" to CourseSource.CLASS),
            merged.map { it.name to it.source }
        )
    }

    @Test
    fun `duplicates inside one table are not deduplicated`() {
        val studentsTwice = listOf(course(name = "甲"), course(name = "甲"))
        val classesTwice = listOf(course(name = "乙"), course(name = "乙"))

        assertEquals(2, CourseMerger.merge(studentsTwice, emptyList()).size)
        assertEquals(2, CourseMerger.merge(emptyList(), classesTwice).size)
    }

    @Test
    fun `every other field of the records is untouched`() {
        val student = course(id = 7L, credit = 3.5, semester = "2099-2100-2", courseType = CourseType.ELECTIVE)

        val merged = CourseMerger.merge(listOf(student), emptyList()).single()

        assertEquals(student.copy(source = CourseSource.STUDENT), merged)
        assertEquals(7L, merged.id)
        assertEquals(3.5, merged.credit, 0.0)
        assertEquals("2099-2100-2", merged.semester)
        assertEquals(CourseType.ELECTIVE, merged.courseType)
    }

    // ================ 辅助 ================

    private fun course(
        name: String = "示例课程",
        teacher: String = "教师甲",
        location: String = "教学楼A-101",
        bitmap: String = "0111111111111111",
        id: Long = 0L,
        credit: Double = 0.0,
        semester: String = "2099-2100-1",
        courseType: CourseType = CourseType.REQUIRED
    ) = Course(
        id = id,
        name = name,
        teacher = teacher,
        location = location,
        dayOfWeek = DayOfWeek.MONDAY,
        startWeek = 1,
        endWeek = 16,
        startNode = 1,
        endNode = 2,
        courseType = courseType,
        credit = credit,
        remark = "weeksBitmap:$bitmap",
        semester = semester
    )
}
