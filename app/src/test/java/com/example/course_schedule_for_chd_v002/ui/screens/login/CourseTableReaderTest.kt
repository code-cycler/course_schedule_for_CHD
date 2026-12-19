package com.example.course_schedule_for_chd_v002.ui.screens.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v164] 课表直读只读脚本的单元测试（构建层 S1 甲）
 *
 * 脚本本身要靠网页控件执行，电脑上的单元测试跑不了。这里测两样能在电脑上测的：
 * 脚本返回值的解码；脚本「只读、只带四个字段」的静态自查。
 */
class CourseTableReaderTest {

    // ================ 返回值解码 ================

    @Test
    fun `decodes the json string literal that evaluateJavascript hands back`() {
        // 脚本返回一个字符串时，网页控件回传的是「这个字符串的 JSON 写法」
        val raw = "\"{\\\"unitCount\\\":11,\\\"cells\\\":[{\\\"courseName\\\":\\\"课程甲\\\"}]}\""

        assertEquals(
            """{"unitCount":11,"cells":[{"courseName":"课程甲"}]}""",
            CourseTableReader.decodeScriptResult(raw)
        )
    }

    @Test
    fun `decodes the escapes javascript uses`() {
        val raw = "\"第一行\\n第二行 \\u4e2d <b> \\\"引号\\\" \\\\ 反斜杠 \\t\\r\""

        assertEquals("第一行\n第二行 中 <b> \"引号\" \\ 反斜杠 \t\r", CourseTableReader.decodeScriptResult(raw))
    }

    @Test
    fun `a lone backslash sequence that is not valid json gives null instead of throwing`() {
        assertNull(CourseTableReader.decodeScriptResult(""""坏掉的\x转义""""))
        assertNull(CourseTableReader.decodeScriptResult("没有引号包着"))
    }

    @Test
    fun `returns null for null and for results that are not strings`() {
        assertNull(CourseTableReader.decodeScriptResult(null))
        assertNull(CourseTableReader.decodeScriptResult("null"))
        assertNull(CourseTableReader.decodeScriptResult("true"))
        assertNull(CourseTableReader.decodeScriptResult("42"))
        // 脚本返回对象时回传的是对象本身，不是字符串
        assertNull(CourseTableReader.decodeScriptResult("""{"ready":true}"""))
    }

    // ================ 脚本只读、只带四个字段 ================

    @Test
    fun `the read script never touches the eight fields it should not read`() {
        val unusedFields = listOf(
            "teacherId", "courseId", "lessonNo", "roomId", "taskId", "remark", "assistantName", "experiItemName"
        )

        unusedFields.forEach { field ->
            assertFalse("读脚本不应提到 $field", CourseTableReader.READ_SCRIPT.contains(field))
        }
        listOf("courseName", "teacherName", "roomName", "vaildWeeks").forEach { field ->
            assertTrue("读脚本应读 $field", CourseTableReader.READ_SCRIPT.contains(field))
        }
    }

    @Test
    fun `the scripts do not write to the page`() {
        val scripts = listOf(
            CourseTableReader.READY_SCRIPT,
            CourseTableReader.READ_SCRIPT,
            CourseTableReader.PAGE_HTML_SCRIPT
        )

        scripts.forEach { script ->
            // 注入的写法是往数据对象的格子里塞东西、改页面变量。只读脚本里不能有
            assertFalse(script.contains("activities["))
            assertFalse(Regex("""\btable0\s*(=[^=]|\.)""").containsMatchIn(script.replace("table0.activities", "")))
            assertFalse(script.contains("createElement"))
            assertFalse(script.contains("document.write"))
        }
    }

    @Test
    fun `the read script reads the unit count without shadowing it`() {
        // 函数里再声明一个同名局部变量会遮住页面上的变量，读到的永远是空。2026-12-19 写码时自己踩过
        assertFalse(CourseTableReader.READ_SCRIPT.contains("var unitCount"))
        assertTrue(CourseTableReader.READ_SCRIPT.contains("typeof unitCount"))
    }
}
