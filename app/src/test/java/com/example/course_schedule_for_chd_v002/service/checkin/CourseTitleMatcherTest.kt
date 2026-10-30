package com.example.course_schedule_for_chd_v002.service.checkin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [v148] v4 D1 CourseTitleMatcher 单测（L1 §2.3 契约，R1 三对实证名为锚）。
 *
 * R1 场景（2026-10-29 14:00 雷达点名）：畅课 course_title「模式识别与机器学习 (一) (双语)」
 * ↔ 本地教务名/位置 tag「模式识别与机器学习 (一) (双语)(24ZY1820.01)」（前缀扩展带课程号尾缀）。
 */
class CourseTitleMatcherTest {

    // R1 位置库/课表实证名（wh 位置 tag 原文体系）
    private val localCourses = setOf(
        "模式识别与机器学习 (一) (双语)(24ZY1820.01)",
        "数电和模电（二）(24ZY1108.01)",
        "Digital Electronics(24EN1101.01)",
        "Digital Electronics Laboratory(24EN1102.01)"
    )

    // ================ R1 三对锚 ================

    @Test
    fun `r1 anchor - course title without suffix exactly hits suffixed local name`() {
        // R1 主锚：title 无尾缀、教务名带尾缀 → 剥尾缀后精确命中；返回**原文**（含尾缀，
        // 供 LocationSelection 第二级 linkedCourseIds 精确命中）
        assertEquals(
            "模式识别与机器学习 (一) (双语)(24ZY1820.01)",
            CourseTitleMatcher.match("模式识别与机器学习 (一) (双语)", localCourses)
        )
    }

    @Test
    fun `r1 anchor - full width parens normalized`() {
        // R1 锚 2：畅课 title 半角 (二)、教务名全角 （二）→ 规范化统一后精确命中
        assertEquals(
            "数电和模电（二）(24ZY1108.01)",
            CourseTitleMatcher.match("数电和模电(二)", localCourses)
        )
    }

    @Test
    fun `r1 anchor - english exact wins over prefix sibling`() {
        // R1 锚 3：精确命中优先于前缀兄弟课名——「Digital Electronics」不得误命中更长的
        // 「Digital Electronics Laboratory」（前缀匹配是兜底，精确存在时永不触发）
        assertEquals(
            "Digital Electronics(24EN1101.01)",
            CourseTitleMatcher.match("Digital Electronics", localCourses)
        )
    }

    @Test
    fun `english courses without cross match`() {
        // 无前缀关系的英文课名不互相命中
        assertNull(CourseTitleMatcher.match("Model Recognition", localCourses))
    }

    // ================ 规则细节 ================

    @Test
    fun `returns original local name with suffix intact`() {
        val result = CourseTitleMatcher.match("数电和模电（二）", localCourses)
        assertEquals("数电和模电（二）(24ZY1108.01)", result)
        // 原文含全角括号与尾缀（教务原文体系，未做任何改写）
        org.junit.Assert.assertTrue(result!!.contains("（二）") && result.contains("(24ZY1108.01)"))
    }

    @Test
    fun `prefix fallback picks longest when only prefix siblings exist`() {
        // 精确不存在、仅前缀兄弟存在 → 前缀兜底取最长（最具体）
        val only = setOf("人工智能导论(实践)(24AI1103.01)", "人工智能导论实验(24AI1104.01)")
        assertEquals(
            "人工智能导论(实践)(24AI1103.01)",
            CourseTitleMatcher.match("人工智能导论", only)
        )
    }

    @Test
    fun `no match returns null`() {
        assertNull(CourseTitleMatcher.match("不存在的课程", localCourses))
    }

    @Test
    fun `too short title returns null conservatively`() {
        // 1 字符前缀会大面积误命中 → 保守不匹配
        assertNull(CourseTitleMatcher.match("D", localCourses))
        assertNull(CourseTitleMatcher.match("", localCourses))
        assertNull(CourseTitleMatcher.match("   ", localCourses))
    }

    @Test
    fun `whitespace inside title tolerated`() {
        // 畅课 title 空格形态差异（多空格/无空格）不影响命中
        assertEquals(
            "模式识别与机器学习 (一) (双语)(24ZY1820.01)",
            CourseTitleMatcher.match("模式识别与机器学习(一)(双语)", localCourses)
        )
    }

    @Test
    fun `normalize strips all whitespace and unifies parens`() {
        assertEquals("高等数学(下)", CourseTitleMatcher.normalize("高等数学　（下） "))
    }

    @Test
    fun `strip suffix only matches course number pattern`() {
        assertEquals("高等数学(下)", CourseTitleMatcher.stripCourseNumberSuffix("高等数学(下)"))
        assertEquals("模式识别", CourseTitleMatcher.stripCourseNumberSuffix("模式识别(24ZY1820.01)"))
        // 尾缀必须在结尾（中间出现不剥）
        assertEquals("a(24ZY1.01)b", CourseTitleMatcher.stripCourseNumberSuffix("a(24ZY1.01)b"))
    }

    // ================ 通知文本壳（matchInText） ================

    @Test
    fun `r1 notification regression - suffixed course name matched in notification text`() {
        // R1 实证通知正文（旧双向 contains 对此必然失配 → courseHint=null；新核心必命中）
        val content = "雷达点名 课程 模式识别与机器学习 (一) (双语) 正在进行雷达点名"
        assertEquals(
            "模式识别与机器学习 (一) (双语)(24ZY1820.01)",
            CourseTitleMatcher.matchInText(content, localCourses)
        )
    }

    @Test
    fun `matchInText longest wins on ambiguity`() {
        assertEquals(
            "数电和模电（二）(24ZY1108.01)",
            CourseTitleMatcher.matchInText("数电和模电（二）开始点名", localCourses)
        )
    }

    @Test
    fun `matchInText no hit and blank return null`() {
        assertNull(CourseTitleMatcher.matchInText("老师发起了一个签到", localCourses))
        assertNull(CourseTitleMatcher.matchInText("", localCourses))
        assertNull(CourseTitleMatcher.matchInText("   ", localCourses))
    }
}
