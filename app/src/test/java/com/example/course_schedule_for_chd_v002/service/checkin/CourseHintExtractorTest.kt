package com.example.course_schedule_for_chd_v002.service.checkin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [v126] courseHint 提取单测（子串匹配 / 双向 contains / 多课程歧义取最长名）
 */
class CourseHintExtractorTest {

    private val courses = setOf("高等数学", "高等数学（下）", "大学英语", "人工智能导论")

    @Test
    fun `notification text containing course name matches`() {
        assertEquals(
            "高等数学",
            CourseHintExtractor.extract("高等数学 老师发起了一个签到，请及时参与", courses)
        )
    }

    @Test
    fun `no match returns null`() {
        assertNull(CourseHintExtractor.extract("老师发起了一个签到", courses))
    }

    @Test
    fun `multiple ambiguous matches pick longest name`() {
        // 「高等数学（下）」与「高等数学」同时命中 → 取更具体（更长）的
        assertEquals(
            "高等数学（下）",
            CourseHintExtractor.extract("高等数学（下）开始签到", courses)
        )
    }

    @Test
    fun `reverse containment also matches`() {
        // 通知文本是课程名的子串（如只发课程名本体）
        assertEquals(
            "大学英语",
            CourseHintExtractor.extract("大学英语", courses)
        )
    }

    @Test
    fun `blank content returns null`() {
        assertNull(CourseHintExtractor.extract("", courses))
        assertNull(CourseHintExtractor.extract("   ", courses))
    }

    // ================ [v148] v4 D1 收编后的 R1 回归锚 ================

    @Test
    fun `r1 regression - suffixed course name matched in notification text`() {
        // R1 实证（2026-10-29 14:00:12）：通知正文含课名但旧「原文双向 contains」对带课程号
        // 尾缀的教务名必然失配（courseHint=null）——收编 CourseTitleMatcher 后必命中
        val suffixedCourses = setOf(
            "模式识别与机器学习 (一) (双语)(24ZY1820.01)",
            "数电和模电（二）(24ZY1108.01)"
        )
        assertEquals(
            "模式识别与机器学习 (一) (双语)(24ZY1820.01)",
            CourseHintExtractor.extract(
                "雷达点名 课程 模式识别与机器学习 (一) (双语) 正在进行雷达点名",
                suffixedCourses
            )
        )
    }

    @Test
    fun `r1 regression - full width parens in course name matched`() {
        val suffixedCourses = setOf("数电和模电（二）(24ZY1108.01)")
        assertEquals(
            "数电和模电（二）(24ZY1108.01)",
            CourseHintExtractor.extract("数电和模电(二) 老师发起点名", suffixedCourses)
        )
    }
}
