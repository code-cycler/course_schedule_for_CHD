package com.example.course_schedule_for_chd_v002.util

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v170] 课表数据打码的单测（构建层 S2 收尾第 3 条；打码范围由人在开工面板选定）
 *
 * - 课程名、教师名按第一次出现的先后换成 COURSE_n / TEACHER_n，同名的占位符相同；
 * - 教室、周位图、格子下标、每天节数、总格数原样；
 * - 结构不认识的输入返回 null，调用方不得输出原文；
 * - 金丝雀：假课程名、假教师名塞进输入，输出里零出现。
 * 测试数据全是假的。
 */
class TableDataMaskerTest {

    /** 53 位位图，只有给出的这些周是 1 */
    private fun bitmap(weeks: Iterable<Int>): String =
        CharArray(53) { if (it in weeks) '1' else '0' }.concatToString()

    private fun cell(
        index: Int,
        course: String,
        teacher: String,
        room: String,
        weeks: String = bitmap(1..16)
    ): JSONObject = JSONObject()
        .put("index", index)
        .put("courseName", course)
        .put("teacherName", teacher)
        .put("roomName", room)
        .put("vaildWeeks", weeks)

    private fun table(vararg cells: JSONObject): JSONObject =
        JSONObject().put("unitCount", 11).put("total", 77).put("cells", JSONArray(cells.toList()))

    /** 金丝雀：假课程名、假教师名。打码后的输出里一个都不该出现 */
    private val canaries = listOf("FAKE_COURSE_高数甲班", "FAKE_COURSE_英语乙班", "FAKE_TEACHER_王某某", "FAKE_TEACHER_李某某")

    @Test
    fun `course names and teacher names become numbered placeholders in order of first appearance`() {
        val raw = table(
            cell(0, "FAKE_COURSE_高数甲班", "FAKE_TEACHER_王某某", "*WM1201"),
            cell(1, "FAKE_COURSE_英语乙班", "FAKE_TEACHER_王某某", "*WM1202"),
            cell(2, "FAKE_COURSE_高数甲班", "FAKE_TEACHER_李某某,FAKE_TEACHER_王某某", "")
        ).toString()

        val masked = TableDataMasker.mask(raw)!!

        assertEquals(
            """{"unitCount":11,"total":77,"cells":[""" +
                """{"index":0,"courseName":"COURSE_1","teacherName":"TEACHER_1","roomName":"*WM1201","vaildWeeks":"${bitmap(1..16)}"},""" +
                """{"index":1,"courseName":"COURSE_2","teacherName":"TEACHER_1","roomName":"*WM1202","vaildWeeks":"${bitmap(1..16)}"},""" +
                """{"index":2,"courseName":"COURSE_1","teacherName":"TEACHER_2","roomName":"","vaildWeeks":"${bitmap(1..16)}"}]}""",
            masked
        )
        canaries.forEach { assertFalse(it, masked.contains(it)) }
    }

    @Test
    fun `the same name keeps the same placeholder and a name used as both course and teacher is numbered separately`() {
        val raw = table(
            cell(0, "同名", "同名", "A"),
            cell(1, "同名", "别的", "B"),
            cell(2, "再一个", "同名", "C")
        ).toString()

        val masked = JSONObject(TableDataMasker.mask(raw)!!)
        val cells = masked.getJSONArray("cells")

        assertEquals("COURSE_1", cells.getJSONObject(0).getString("courseName"))
        assertEquals("TEACHER_1", cells.getJSONObject(0).getString("teacherName"))
        assertEquals("COURSE_1", cells.getJSONObject(1).getString("courseName"))
        assertEquals("TEACHER_2", cells.getJSONObject(1).getString("teacherName"))
        assertEquals("COURSE_2", cells.getJSONObject(2).getString("courseName"))
        assertEquals("TEACHER_1", cells.getJSONObject(2).getString("teacherName"))
    }

    @Test
    fun `rooms week bitmaps cell indexes unit count and total are kept as they are`() {
        val odd = bitmap(listOf(1, 52))
        val raw = table(
            cell(0, "课程", "教师", "*WM1201#附楼", odd),
            cell(76, "课程", "教师", "逸夫楼-西", bitmap(listOf(3)))
        ).toString()

        val cells = JSONObject(TableDataMasker.mask(raw)!!).getJSONArray("cells")

        assertEquals(76, cells.getJSONObject(1).getInt("index"))
        assertEquals("*WM1201#附楼", cells.getJSONObject(0).getString("roomName"))
        assertEquals("逸夫楼-西", cells.getJSONObject(1).getString("roomName"))
        assertEquals(odd, cells.getJSONObject(0).getString("vaildWeeks"))
        assertEquals(bitmap(listOf(3)), cells.getJSONObject(1).getString("vaildWeeks"))
    }

    @Test
    fun `a room name with quotes and backslashes comes out as proper json`() {
        val room = """逸夫楼"西"\南区""" + "\n" + "二楼"
        val raw = table(cell(0, "课程", "教师", room)).toString()

        val maskedJson = TableDataMasker.mask(raw)!!

        assertEquals(room, JSONObject(maskedJson).getJSONArray("cells").getJSONObject(0).getString("roomName"))
    }

    @Test
    fun `unknown fields are not carried out`() {
        val raw = JSONObject()
            .put("unitCount", 11)
            .put("total", 77)
            .put("studentName", "FAKE_STUDENT_某某")
            .put(
                "cells",
                JSONArray().put(
                    JSONObject()
                        .put("index", 0)
                        .put("courseName", "课程")
                        .put("teacherName", "教师")
                        .put("roomName", "A")
                        .put("vaildWeeks", bitmap(1..16))
                        .put("remark", "FAKE_REMARK_某某")
                        .put("lab", false)
                )
            )
            .toString()

        val maskedJson = TableDataMasker.mask(raw)!!

        assertEquals("cells,total,unitCount", JSONObject(maskedJson).keys().asSequence().sorted().joinToString(","))
        assertFalse(maskedJson, maskedJson.contains("FAKE_STUDENT_某某"))
        assertFalse(maskedJson, maskedJson.contains("FAKE_REMARK_某某"))
        assertFalse(maskedJson, maskedJson.contains("lab"))
    }

    @Test
    fun `empty names stay empty`() {
        val raw = table(cell(0, "", "", "A"), cell(1, "课程", "", "B")).toString()

        val cells = JSONObject(TableDataMasker.mask(raw)!!).getJSONArray("cells")

        assertEquals("", cells.getJSONObject(0).getString("courseName"))
        assertEquals("", cells.getJSONObject(0).getString("teacherName"))
        assertEquals("COURSE_1", cells.getJSONObject(1).getString("courseName"))
        assertEquals("", cells.getJSONObject(1).getString("teacherName"))
    }

    @Test
    fun `unreadable input gives null so the caller never prints the original`() {
        val cases = listOf("", "not json at all", "[]", "[{\"courseName\":\"FAKE_COURSE_高数甲班\"}]", "\"just a string\"", "42", "null")

        cases.forEach { assertNull(it, TableDataMasker.mask(it)) }
    }

    @Test
    fun `input without a cells array gives null`() {
        val cases = listOf(
            """{"unitCount":11,"total":77}""",
            """{"error":true}""",
            """{"unitCount":11,"total":77,"cells":"nope"}""",
            """{"unitCount":11,"total":77,"cells":{"courseName":"FAKE_COURSE_高数甲班"}}"""
        )

        cases.forEach { assertNull(it, TableDataMasker.mask(it)) }
    }

    @Test
    fun `a non numeric unit count or total is left out while null is kept`() {
        val raw = JSONObject()
            .put("unitCount", "eleven")
            .put("total", JSONObject.NULL)
            .put("cells", JSONArray().put(cell(0, "课程", "教师", "A")))
            .toString()

        val masked = TableDataMasker.mask(raw)!!

        assertTrue(masked, masked.startsWith("""{"total":null,"cells":["""))
        assertFalse(masked, masked.contains("unitCount"))
        assertFalse(masked, masked.contains("eleven"))
    }

    @Test
    fun `a cells entry that is not an object becomes null so the cell positions line up`() {
        val raw = JSONObject()
            .put("unitCount", 11)
            .put("total", 77)
            .put(
                "cells",
                JSONArray()
                    .put(cell(0, "课程", "教师", "A"))
                    .put(JSONObject.NULL)
                    .put("FAKE_CELL_TEXT_某某")
                    .put(cell(3, "课程", "教师", "B"))
            )
            .toString()

        val masked = TableDataMasker.mask(raw)!!

        assertEquals("null", JSONObject(masked).getJSONArray("cells").get(1).toString())
        assertEquals("null", JSONObject(masked).getJSONArray("cells").get(2).toString())
        assertEquals(3, JSONObject(masked).getJSONArray("cells").getJSONObject(3).getInt("index"))
        assertFalse(masked, masked.contains("FAKE_CELL_TEXT_某某"))
    }

    @Test
    fun `a missing cell index is written as minus one like the parser reads it`() {
        val raw = JSONObject()
            .put("unitCount", 11)
            .put("total", 77)
            .put("cells", JSONArray().put(JSONObject().put("courseName", "课程").put("teacherName", "教师")))
            .toString()

        assertEquals(-1, JSONObject(TableDataMasker.mask(raw)!!).getJSONArray("cells").getJSONObject(0).getInt("index"))
    }

    @Test
    fun `masking the frozen real sample keeps its structure and only renames`() {
        // 样本对里的名字入库前已经换成占位符（F035）。这里验证打码在真实结构上不出错：
        // 格子数、每个格子的教室、位图、下标原样，名字一一对应
        val stream = javaClass.getResourceAsStream("/table0_pair/table0.json")!!
        val original = JSONObject(stream.readBytes().toString(Charsets.UTF_8))

        val masked = JSONObject(TableDataMasker.mask(original.toString())!!)

        val before = original.getJSONArray("cells")
        val after = masked.getJSONArray("cells")
        assertEquals(before.length(), after.length())
        val courses = mutableSetOf<String>()
        val teachers = mutableSetOf<String>()
        for (i in 0 until before.length()) {
            val b = before.getJSONObject(i)
            val a = after.getJSONObject(i)
            assertEquals(b.optInt("index", -1), a.getInt("index"))
            assertEquals(b.optString("roomName", ""), a.getString("roomName"))
            assertEquals(b.optString("vaildWeeks", ""), a.getString("vaildWeeks"))
            courses += b.optString("courseName", "")
            teachers += b.optString("teacherName", "")
            assertTrue(a.getString("courseName"), Regex("COURSE_\\d+").matches(a.getString("courseName")))
            assertTrue(a.getString("teacherName"), a.getString("teacherName").isEmpty() || Regex("TEACHER_\\d+").matches(a.getString("teacherName")))
        }
        // 同名同号、异名异号：占位符的种数等于原名字的种数
        val maskedCourses = mutableSetOf<String>()
        val maskedTeachers = mutableSetOf<String>()
        for (i in 0 until after.length()) {
            maskedCourses += after.getJSONObject(i).getString("courseName")
            maskedTeachers += after.getJSONObject(i).getString("teacherName")
        }
        assertEquals(courses.size, maskedCourses.size)
        assertEquals(teachers.count { it.isNotEmpty() } + if (teachers.any { it.isEmpty() }) 1 else 0, maskedTeachers.size)
    }
}
