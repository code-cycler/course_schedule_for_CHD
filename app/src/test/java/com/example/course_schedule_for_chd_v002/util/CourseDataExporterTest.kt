package com.example.course_schedule_for_chd_v002.util

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/**
 * [v170] 课程数据导出的单测（构建层 S2 收尾第 3 条；打码范围由人在开工面板选定）
 *
 * - ZIP 里带的是打码后的课表数据：课程名、教师名换成占位符，教室、周位图、下标原样；
 * - 没有缓存、缓存的结构不认识、缓存被截断，这三种情况都不带课表数据，README 如实写明原因；
 * - 识别后的 courses JSON 不打码（范围只到课表数据这一项，由人选定）；
 * - README 里不再有「原始 HTML」的说法；
 * - 金丝雀：假课程名、假教师名在课表数据文件和 README 里零出现。
 * 测试数据全是假的。
 */
class CourseDataExporterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = mockk<Context>(relaxed = true)
    private val semester = "2026-2027-1"
    private lateinit var externalDir: File

    /** 金丝雀：假课程名、假教师名 */
    private val fakeCourse = "FAKE_COURSE_高数甲班"
    private val fakeTeacher = "FAKE_TEACHER_王某某"

    private val courses = listOf(TestDataFactory.createCourse(name = "高数甲班", teacher = "教师某某", location = "A101"))

    @Before
    fun setUp() {
        HtmlCache.reset()
        HtmlCache.init(tmp.newFolder("files"))
        externalDir = tmp.newFolder("external")
        every { context.getExternalFilesDir(null) } returns externalDir
    }

    @After
    fun tearDown() {
        HtmlCache.reset()
    }

    /** 两格假课表：课程名与教师名里有金丝雀 */
    private fun fakeTable(): String = JSONObject()
        .put("unitCount", 11)
        .put("total", 77)
        .put(
            "cells",
            JSONArray()
                .put(JSONObject().put("index", 0).put("courseName", fakeCourse).put("teacherName", fakeTeacher).put("roomName", "*WM1201").put("vaildWeeks", "0101"))
                .put(JSONObject().put("index", 12).put("courseName", "课程乙").put("teacherName", "教师丁").put("roomName", "逸夫楼").put("vaildWeeks", "1010"))
        )
        .toString()

    private suspend fun export(): Pair<CourseDataExporter.ExportResult, File> {
        val result = CourseDataExporter.exportCourseData(context, semester, courses)
        assertTrue(result.error, result.success)
        return result to result.file!!
    }

    private fun entries(file: File): Map<String, String> = ZipFile(file).use { zip ->
        zip.entries().asSequence().associate { entry ->
            entry.name to zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
        }
    }

    @Test
    fun `the zip carries the courses the masked table data its meta and the readme`() = runTest {
        val raw = fakeTable()
        HtmlCache.save(semester, raw)

        val (result, file) = export()
        val zip = entries(file)

        assertEquals(
            setOf("courses_$semester.json", "course_table_$semester.json", "course_table_$semester.meta.txt", "README.txt"),
            zip.keys
        )
        assertTrue(result.hasTableData)
        assertEquals(TableDataMasker.mask(raw), zip["course_table_$semester.json"])
        assertTrue(zip["course_table_$semester.meta.txt"]!!.contains("originalLength=${raw.length}"))
        // 原文不进 ZIP
        listOf(fakeCourse, fakeTeacher).forEach {
            assertFalse(it, zip.values.any { text -> text.contains(it) })
        }
    }

    @Test
    fun `the table data in the zip keeps rooms and week bitmaps and renames the rest`() = runTest {
        HtmlCache.save(semester, fakeTable())

        val tableJson = JSONObject(entries(export().second)["course_table_$semester.json"]!!)
        val cells = tableJson.getJSONArray("cells")

        assertEquals("COURSE_1", cells.getJSONObject(0).getString("courseName"))
        assertEquals("TEACHER_1", cells.getJSONObject(0).getString("teacherName"))
        assertEquals("*WM1201", cells.getJSONObject(0).getString("roomName"))
        assertEquals("0101", cells.getJSONObject(0).getString("vaildWeeks"))
        assertEquals(12, cells.getJSONObject(1).getInt("index"))
        assertEquals("COURSE_2", cells.getJSONObject(1).getString("courseName"))
        assertEquals("逸夫楼", cells.getJSONObject(1).getString("roomName"))
    }

    @Test
    fun `the readme describes the table data and no longer speaks of raw html`() = runTest {
        HtmlCache.save(semester, fakeTable())

        val readme = entries(export().second)["README.txt"]!!

        assertTrue(readme, readme.contains("- course_table_$semester.json: 课表数据，即解析器的输入（读取时间: "))
        assertTrue(readme, readme.contains("原始长度: ${fakeTable().length} 字符）"))
        assertTrue(readme, readme.contains("- course_table_$semester.meta.txt: 课表数据的缓存元数据"))
        assertTrue(readme, readme.contains("已替换为占位符 COURSE_n / TEACHER_n，同名的占位符相同"))
        assertTrue(readme, readme.contains("## 课表数据 JSON 字段说明"))
        assertTrue(readme, readme.contains("- course_table_$semester.json: 课表数据只含上面列出的字段，课程名与教师名已替换为占位符。"))
        assertTrue(readme, readme.contains("- courses_$semester.json 未脱敏，含课程名、教师名、教室，请自行妥善保管。"))
        assertFalse(readme, readme.contains("HTML", ignoreCase = true))
        assertFalse(readme, readme.contains("抓取时间"))
        listOf(fakeCourse, fakeTeacher).forEach { assertFalse(it, readme.contains(it)) }
    }

    @Test
    fun `the courses json is not masked because the range covers only the table data`() = runTest {
        HtmlCache.save(semester, fakeTable())

        val zip = entries(export().second)

        // 范围由人在开工面板选定：两个出口指的是课表数据的出口。识别后的课程照旧明文
        assertTrue(zip["courses_$semester.json"]!!, zip["courses_$semester.json"]!!.contains("\"name\":\"高数甲班\""))
        assertTrue(zip["courses_$semester.json"]!!, zip["courses_$semester.json"]!!.contains("\"teacher\":\"教师某某\""))
        assertTrue(zip["courses_$semester.json"]!!, zip["courses_$semester.json"]!!.contains("\"location\":\"A101\""))
    }

    @Test
    fun `without a cache the zip has no table data and the readme says it is missing`() = runTest {
        val (result, file) = export()
        val zip = entries(file)

        assertEquals(setOf("courses_$semester.json", "README.txt"), zip.keys)
        assertFalse(result.hasTableData)
        assertTrue(zip["README.txt"]!!, zip["README.txt"]!!.contains("- course_table_$semester.json: 缺失（本学期没有缓存的课表数据，重新同步课表后再导出即可包含）"))
    }

    @Test
    fun `a cached table data with an unknown structure is left out and the readme says why`() = runTest {
        HtmlCache.save(semester, """{"error":true}""")

        val (result, file) = export()
        val zip = entries(file)

        assertEquals(setOf("courses_$semester.json", "README.txt"), zip.keys)
        assertFalse(result.hasTableData)
        assertTrue(zip["README.txt"]!!, zip["README.txt"]!!.contains("- course_table_$semester.json: 未收录（缓存里的课表数据不是预期的结构，找不到课程名与教师名所在的字段）"))
        assertFalse(zip["README.txt"]!!, zip["README.txt"]!!.contains("error"))
    }

    @Test
    fun `an oversized table data is cut by the cache and then left out with the reason`() = runTest {
        // 超过 500KB 的课表数据在缓存里被截断，截断后 JSON 不完整，打码器读不了。正常课表几 KB 到几十 KB，碰不到
        HtmlCache.save(semester, """{"unitCount":11,"total":77,"cells":[{"index":0,"courseName":"$fakeCourse","roomName":"${"长".repeat(520_000)}"}]}""")

        val (result, file) = export()
        val zip = entries(file)

        assertFalse(zip.keys.any { it.startsWith("course_table_") && it.endsWith(".json") })
        assertFalse(result.hasTableData)
        assertTrue(zip["README.txt"]!!, zip["README.txt"]!!.contains("- course_table_$semester.json: 未收录（课表数据超过 500KB，缓存时被截断，结构不完整）"))
        assertFalse(zip.values.any { it.contains(fakeCourse) })
    }

    @Test
    fun `an empty course list is refused without writing a file`() = runTest {
        val result = CourseDataExporter.exportCourseData(context, semester, emptyList())

        assertFalse(result.success)
        assertEquals("当前学期没有课程数据，请先同步课表", result.error)
        assertNull(result.file)
        assertFalse(File(externalDir, "exports").exists())
    }
}
