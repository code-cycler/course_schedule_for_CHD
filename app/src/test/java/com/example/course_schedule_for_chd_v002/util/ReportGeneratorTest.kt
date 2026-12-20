package com.example.course_schedule_for_chd_v002.util

import android.content.Context
import com.example.course_schedule_for_chd_v002.domain.model.Course
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [v170] 错误报告的单测（构建层 S2 收尾第 3 条；打码范围由人在开工面板选定）
 *
 * - 「课表数据」一节带的是打码后的内容：课程名、教师名换成占位符，教室、周位图、下标原样；
 * - 原文不出报告；没有缓存、结构不认识、缓存被截断，三种情况都如实写明；
 * - 「问题课程」与「已解析课程」两节不打码（范围只到课表数据这一节，由人选定）；
 * - 报告头部写明打了什么码；报告里不再有「原始 HTML」的说法；
 * - 金丝雀：假课程名、假教师名在课表数据一节零出现。
 * 测试数据全是假的。
 */
class ReportGeneratorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = mockk<Context>(relaxed = true)
    private val semester = "2026-2027-1"
    private val course = TestDataFactory.createCourse(name = "高数甲班", teacher = "教师某某", location = "A101")

    /** 金丝雀：假课程名、假教师名 */
    private val fakeCourse = "FAKE_COURSE_高数甲班"
    private val fakeTeacher = "FAKE_TEACHER_王某某"

    @Before
    fun setUp() {
        HtmlCache.reset()
        HtmlCache.init(tmp.newFolder("files"))
        every { context.getExternalFilesDir(null) } returns tmp.newFolder("external")
    }

    @After
    fun tearDown() {
        HtmlCache.reset()
    }

    private fun fakeTable(vararg rooms: String): String {
        val cells = JSONArray()
        rooms.forEachIndexed { i, room ->
            cells.put(
                JSONObject().put("index", i)
                    .put("courseName", if (i % 2 == 0) fakeCourse else "课程乙")
                    .put("teacherName", fakeTeacher)
                    .put("roomName", room)
                    .put("vaildWeeks", "0101")
            )
        }
        return JSONObject().put("unitCount", 11).put("total", 77).put("cells", cells).toString()
    }

    private suspend fun report(
        includeCourses: Boolean = false,
        includeTableData: Boolean = true,
        targetCourse: Course? = null
    ): String {
        val config = ReportGenerator.ReportConfig(
            semester = semester,
            userDescription = "",
            targetCourse = targetCourse,
            includeCourses = includeCourses,
            includeTableData = includeTableData,
            includeLogs = false
        )
        val result = ReportGenerator.generateReport(context, listOf(course), config)
        assertTrue(result.error, result.success)
        return result.file!!.readText()
    }

    /** 「课表数据」一节的正文：标题之后、「解析日志」或文件末尾之前 */
    private fun tableDataSection(report: String): String {
        val start = report.indexOf("## 课表数据")
        assertTrue(report, start >= 0)
        val end = report.indexOf("## ", start + 1)
        return if (end < 0) report.substring(start) else report.substring(start, end)
    }

    @Test
    fun `the report carries the masked table data under the new heading`() = runTest {
        val raw = fakeTable("*WM1201", "逸夫楼")
        HtmlCache.save(semester, raw)

        val text = report()
        val section = tableDataSection(text)

        assertTrue(text, text.contains("## 课表数据 (课程名、教师名已替换为占位符)"))
        assertTrue(text, section.contains("原始长度: ${raw.length} 字符"))
        assertTrue(text, section.contains(TableDataMasker.mask(raw)!!))
        assertFalse(text, text.contains("HTML"))
        listOf(fakeCourse, fakeTeacher).forEach { assertFalse(it, section.contains(it)) }
    }

    @Test
    fun `the header states what was masked`() = runTest {
        HtmlCache.save(semester, fakeTable("A"))

        assertTrue(report().contains("[已自动脱敏] 课表数据里的课程名、教师名已替换为占位符；学号/手机号等敏感信息已替换"))
    }

    @Test
    fun `the table data keeps rooms and week bitmaps and renames course and teacher names`() = runTest {
        HtmlCache.save(semester, fakeTable("*WM1201", "逸夫楼"))

        val section = tableDataSection(report())

        assertTrue(section, section.contains("\"roomName\":\"*WM1201\""))
        assertTrue(section, section.contains("\"roomName\":\"逸夫楼\""))
        assertTrue(section, section.contains("\"vaildWeeks\":\"0101\""))
        assertTrue(section, section.contains("\"courseName\":\"COURSE_1\""))
        assertTrue(section, section.contains("\"courseName\":\"COURSE_2\""))
        assertTrue(section, section.contains("\"teacherName\":\"TEACHER_1\""))
    }

    @Test
    fun `a cached table data with an unknown structure is left out with a note`() = runTest {
        HtmlCache.save(semester, """{"error":true,"courseName":"$fakeCourse"}""")

        val text = report()

        assertTrue(text, text.contains("## 课表数据 (课程名、教师名已替换为占位符)"))
        assertTrue(text, text.contains("(课表数据不是预期的结构，找不到课程名与教师名所在的字段，未收录原文。)"))
        assertFalse(text, text.contains(fakeCourse))
    }

    @Test
    fun `an oversized cached table data is left out saying it was cut`() = runTest {
        HtmlCache.save(semester, """{"unitCount":11,"total":77,"cells":[{"index":0,"courseName":"$fakeCourse","roomName":"${"长".repeat(520_000)}"}]}""")

        val text = report()

        assertTrue(text, text.contains("(课表数据超过 500KB，缓存时被截断，结构不完整，未收录原文。)"))
        assertFalse(text, text.contains(fakeCourse))
    }

    @Test
    fun `without a cache the report says so`() = runTest {
        assertTrue(report().contains("(无缓存的课表数据。需要重新登录获取课表后才能包含。)"))
    }

    @Test
    fun `table data can be switched off`() = runTest {
        HtmlCache.save(semester, fakeTable("A"))

        assertFalse(report(includeTableData = false).contains("## 课表数据"))
    }

    @Test
    fun `phone and id patterns inside the table data are still replaced`() = runTest {
        HtmlCache.save(semester, fakeTable("逸夫楼13812345678", "教室2026123456号"))

        val section = tableDataSection(report())

        assertFalse(section, section.contains("13812345678"))
        assertFalse(section, section.contains("2026123456"))
        assertTrue(section, section.contains("逸夫楼[REDACTED_PHONE]"))
        assertTrue(section, section.contains("教室[REDACTED_ID]号"))
    }

    @Test
    fun `the problem course and the parsed courses section are not masked`() = runTest {
        HtmlCache.save(semester, fakeTable("A"))

        val text = report(includeCourses = true, targetCourse = course)

        // 范围由人在开工面板选定：两个出口指的是课表数据的出口。这两节照旧明文
        assertTrue(text, text.contains("## 问题课程"))
        assertTrue(text, text.contains("课程名: 高数甲班"))
        assertTrue(text, text.contains("教师: 教师某某"))
        assertTrue(text, text.contains("## 已解析课程 (1 门)"))
        assertTrue(text, text.contains("\"name\":\"高数甲班\""))
    }

    @Test
    fun `a long masked table data is cut at 100KB`() = runTest {
        val raw = fakeTable(*Array(600) { "长".repeat(200) })
        HtmlCache.save(semester, raw)
        val maskedLength = TableDataMasker.mask(raw)!!.length
        assertTrue(maskedLength > 100 * 1024)

        val section = tableDataSection(report())

        assertTrue(section, section.contains("... (截断，共 $maskedLength 字符)"))
        // 标题、原始长度、正文（最多 100KB）、截断说明，各一行
        assertEquals(4, section.trim().lines().size)
    }
}
