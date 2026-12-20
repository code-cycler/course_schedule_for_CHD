package com.example.course_schedule_for_chd_v002.data.remote.parser

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

/**
 * [v164] 课表直读转换入口的单元测试（构建层 S1 甲；契约层 §2.4「转换口径」）
 *
 * 同一份假课表写成两种输入：课表页脚本的源码（旧路径 [ScheduleHtmlParser.parse] 的输入）
 * 和只读脚本读出的 JSON（新路径 [ScheduleHtmlParser.parseTableObject] 的输入）。
 * 断言两条路径的输出逐字段相同。真实课表的样本对拍在构建层 S1 的取证一步另做。
 * 测试数据全是假的。
 */
class ScheduleHtmlParserTableObjectTest {

    /** 一条假安排：课程、教师、教室、周位图，落在哪些格子（下标 = 星期 × 11 + 节次，都从 0 起） */
    private data class FakeActivity(
        val name: String,
        val teachers: List<String>,
        val room: String,
        val weeks: String,
        val cells: List<Int>
    )

    private companion object {
        const val SEMESTER = "2026-2027-1"
        const val UNIT_COUNT = 11
        const val TOTAL = UNIT_COUNT * 7

        /** 53 位位图，只有给出的这些周（下标即周次）是 1 */
        fun bitmap(weeks: Iterable<Int>): String =
            CharArray(53) { if (it in weeks) '1' else '0' }.concatToString()

        /** 第 week 个星期、第 node 节对应的格子下标（都从 1 起） */
        fun cell(week: Int, node: Int): Int = (week - 1) * UNIT_COUNT + (node - 1)
    }

    private lateinit var parser: ScheduleHtmlParser

    @Before
    fun setup() {
        parser = ScheduleHtmlParser()
    }

    // ================ 两条路径逐字段相同 ================

    @Test
    fun `table object path and text path give the same courses field by field`() {
        val activities = sampleActivities()

        val fromText = parser.parse(pageScript(activities), SEMESTER)
        val fromObject = parser.parseTableObject(tableJson(activities), SEMESTER)

        // 样例要先证明自己够用：覆盖连续节次合并、同位置多班合并、周次不相交拆卡、单双周
        assertEquals(11, fromText.size)
        assertTrue(fromText.any { it.remark.contains("多班合并") })
        // 没合并的记录，单双周前缀是「单」「双」；合并过的记录是「单周」「双周」加「多班合并」
        assertTrue(fromText.any { it.remark.startsWith("单;weeksBitmap:") })
        assertTrue(fromText.any { it.remark.startsWith("双周;多班合并;") })
        assertEquals(
            2,
            fromText.count { it.name == "课程丁" && it.dayOfWeek == 4 && it.startNode == 5 && it.endNode == 6 }
        )
        assertEquals(fields(fromText), fields(fromObject))
    }

    @Test
    fun `the order of cells in the json does not change the courses`() {
        val activities = sampleActivities()
        val expected = fields(parser.parseTableObject(tableJson(activities), SEMESTER))

        val shuffled = parser.parseTableObject(tableJson(activities, Random(20261219)), SEMESTER)

        assertEquals(expected, fields(shuffled))
    }

    @Test
    fun `two activities with the same four fields give the same records on both paths`() {
        // 同一门课同一教师同一教室同一些周，在页面脚本里写成两段：周一两节、周三两节。
        // 新路径把四个字段相同的安排归成一组再按天分组，结果和旧路径一段一段处理相同
        val activities = listOf(
            FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1), cell(1, 2))),
            FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(3, 1), cell(3, 2)))
        )

        val fromObject = parser.parseTableObject(tableJson(activities), SEMESTER)

        assertEquals(fields(parser.parse(pageScript(activities), SEMESTER)), fields(fromObject))
        assertEquals(listOf(1 to 2, 3 to 2), fromObject.sortedBy { it.dayOfWeek }.map { it.dayOfWeek to it.endNode })
    }

    // ================ 照旧路径的口径把关 ================

    @Test
    fun `a bitmap that is not 53 bits drops both the bitmap and the room like the text path`() {
        // 旧路径靠一条正则同时取教室和位图，位图不合格就两者都取不到：按默认周 1 至 16 入库，备注里没有位图，教室为空
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", "0".repeat(52), listOf(cell(1, 1), cell(1, 2))))

        val fromObject = parser.parseTableObject(tableJson(activities), SEMESTER)

        assertEquals(fields(parser.parse(pageScript(activities), SEMESTER)), fields(fromObject))
        val course = fromObject.single()
        assertEquals("", course.location)
        assertEquals("", course.remark)
        assertEquals(1, course.startWeek)
        assertEquals(16, course.endWeek)
    }

    @Test
    fun `an empty room with a good bitmap keeps the bitmap`() {
        val activities = listOf(FakeActivity("课程己", listOf("T_G"), "", bitmap(3..10), listOf(cell(7, 11))))

        val fromObject = parser.parseTableObject(tableJson(activities), SEMESTER)

        assertEquals(fields(parser.parse(pageScript(activities), SEMESTER)), fields(fromObject))
        val course = fromObject.single()
        assertEquals("", course.location)
        assertEquals("weeksBitmap:${bitmap(3..10)}", course.remark)
    }

    @Test
    fun `an activity with an empty course name gives nothing`() {
        // 空课程名在真实课表里没见过。旧路径遇到它会错配后一段的教师，所以这里不拿它对拍，只看新路径：不产出记录，也不报错
        val activities = listOf(
            FakeActivity("", listOf("T_X"), "*RM-X", bitmap(1..8), listOf(cell(2, 3))),
            FakeActivity("课程乙", listOf("T_B"), "*WM-B", bitmap(1..8), listOf(cell(2, 3)))
        )

        val fromObject = parser.parseTableObject(tableJson(activities), SEMESTER)

        assertEquals(listOf("课程乙"), fromObject.map { it.name })
        assertEquals("T_B", fromObject.single().teacher)
    }

    // ================ 每天节数与结构把关 ================

    @Test
    fun `unit count falls back to total divided by seven when the page does not declare it`() {
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1))))
        val json = tableJsonObj(activities).put("unitCount", JSONObject.NULL)

        assertEquals(1, parser.parseTableObject(json.toString(), SEMESTER).size)
    }

    @Test
    fun `a unit count other than 11 is a structure change`() {
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(0, 1)))
        val cases = listOf(
            tableJsonObj(activities).put("unitCount", 12).put("total", 84),      // 页面说是 12，总格数也说明是 12
            tableJsonObj(activities).put("unitCount", JSONObject.NULL).put("total", 70),  // 页面没说，总格数推出 10
            tableJsonObj(activities).put("unitCount", "eleven").put("total", 70)  // 页面说的不是数字，总格数推出 10
        )
        for (json in cases) {
            try {
                parser.parseTableObject(json.toString(), SEMESTER)
                fail("应判页面结构变了：$json")
            } catch (e: TableStructureException) {
                assertEquals(TableStructureException.MESSAGE, e.message)
            }
        }
    }

    @Test
    fun `the page declared unit count wins when the total is unusable`() {
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(0, 1)))
        val json = tableJsonObj(activities).put("unitCount", 11).put("total", -1)

        assertEquals(1, parser.parseTableObject(json.toString(), SEMESTER).size)
    }

    // [v170] 每天节数两种来源的组合（构建层 S2 收尾第 2 条）

    @Test
    fun `a declared unit count other than 11 is overruled when the total gives 11`() {
        // 页面说的与总格数说的对不上。总格数除以 7 得到 11，就不算结构变了
        // （契约层 §2.4：两种方式得到的都不是 11 才判失败）
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1))))
        val json = tableJsonObj(activities).put("unitCount", 12).put("total", TOTAL)

        assertEquals(1, parser.parseTableObject(json.toString(), SEMESTER).size)
    }

    @Test
    fun `a missing unit count key falls back to the total`() {
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1))))
        val json = tableJsonObj(activities)
        json.remove("unitCount")

        assertEquals(1, parser.parseTableObject(json.toString(), SEMESTER).size)
    }

    @Test
    fun `a missing unit count key with a total that does not give 11 is a structure change`() {
        val activities = listOf(FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1))))
        val json = tableJsonObj(activities).put("total", 70)
        json.remove("unitCount")

        try {
            parser.parseTableObject(json.toString(), SEMESTER)
            fail("应判页面结构变了")
        } catch (e: TableStructureException) {
            assertEquals(TableStructureException.MESSAGE, e.message)
        }
    }

    @Test
    fun `cells outside the grid are dropped`() {
        val activities = listOf(
            FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1))),
            FakeActivity("课程越界", listOf("T_Z"), "*RM-Z", bitmap(1..16), listOf(TOTAL, TOTAL + 5))
        )

        val fromObject = parser.parseTableObject(tableJson(activities), SEMESTER)

        assertEquals(listOf("课程甲"), fromObject.map { it.name })
    }

    @Test
    fun `unreadable input is a structure change with the fixed message`() {
        val cases = listOf(
            "not json at all",
            "[]",
            """{"unitCount":11,"total":77}""",
            """{"error":true}""",
            """{"unitCount":11,"total":77,"cells":"nope"}"""
        )
        for (json in cases) {
            try {
                parser.parseTableObject(json, SEMESTER)
                fail("应判页面结构变了：$json")
            } catch (e: TableStructureException) {
                assertEquals(TableStructureException.MESSAGE, e.message)
            }
        }
    }

    @Test
    fun `no activities at all gives an empty list instead of an error`() {
        assertEquals(0, parser.parseTableObject("""{"unitCount":11,"total":77,"cells":[]}""", SEMESTER).size)
        assertEquals(0, parser.parseTableObject("""{"unitCount":11,"total":77,"cells":[{"index":"x"}]}""", SEMESTER).size)
    }

    @Test
    fun `readTable keeps null strings as empty and reports what the page declared`() {
        val json = """{"unitCount":null,"total":77,"cells":[
            {"index":1,"courseName":null,"teacherName":null,"roomName":null,"vaildWeeks":null},
            {"index":9,"courseName":"课程甲","teacherName":"T_A","roomName":"*RM-A","vaildWeeks":"${bitmap(1..4)}"},
            {"index":-1,"courseName":"坏下标"}
        ]}"""

        val read = parser.readTable(json)

        assertEquals(null, read.unitCount)
        assertEquals(77, read.total)
        assertEquals(
            listOf(
                TableActivity("", "", "", "", 1),
                TableActivity("课程甲", "T_A", "*RM-A", bitmap(1..4), 9)
            ),
            read.activities
        )
    }

    // ================ 假数据 ================

    /**
     * 覆盖各种形态的假课表：
     * - 课程甲：同一门课周一、周三各两节连续
     * - 课程乙：多教师、多教室（逗号连接）、单周、周二连续三节
     * - 课程丙：同一位置两个教学班、周次相交（同位置合并）
     * - 课程丁：同一位置周次不相交的两段（拆卡，不合并）
     * - 课程戊：实践课，周六两节不连续
     * - 课程己：没有教室
     * - 课程辛、课程壬：同一个格子里两门课，周次错开
     */
    private fun sampleActivities(): List<FakeActivity> {
        return listOf(
            FakeActivity("课程甲", listOf("T_A"), "*RM-A", bitmap(1..16), listOf(cell(1, 1), cell(1, 2), cell(3, 1), cell(3, 2))),
            FakeActivity("课程乙(双语)(24ZY0001.01)", listOf("T_B1", "T_B2"), "WM-B1,WM-B2", bitmap(1..15 step 2), listOf(cell(2, 3), cell(2, 4), cell(2, 5))),
            FakeActivity("课程丙", listOf("T_C1"), "RM-C1", bitmap(2..16 step 2), listOf(cell(5, 1), cell(5, 2))),
            FakeActivity("课程丙", listOf("T_C2"), "RM-C2", bitmap(2..16 step 2), listOf(cell(5, 1), cell(5, 2))),
            FakeActivity("课程丁", listOf("T_D"), "RM-D", bitmap(1..8), listOf(cell(4, 5), cell(4, 6))),
            FakeActivity("课程丁", listOf("T_D"), "RM-D", bitmap(9..16), listOf(cell(4, 5), cell(4, 6))),
            FakeActivity("实践课戊", listOf("T_E"), "#LAB-E", bitmap(1..16), listOf(cell(6, 1), cell(6, 3))),
            FakeActivity("课程己", listOf("T_G"), "", bitmap(3..10), listOf(cell(7, 11))),
            FakeActivity("课程辛", listOf("T_H"), "RM-H", bitmap(1..8), listOf(cell(1, 11))),
            FakeActivity("课程壬", listOf("T_I"), "RM-I", bitmap(9..16), listOf(cell(1, 11)))
        )
    }

    /** 照课表页脚本的书写格式，把假课表写成页面源码（旧路径的输入） */
    private fun pageScript(activities: List<FakeActivity>): String = buildString {
        append("<html><body><script>\n")
        append("var table0 = new CourseTable(2026,$TOTAL);\n")
        append("\tvar unitCount = $UNIT_COUNT;\n\tvar index=0;\n\tvar activity=null;\n")
        for (a in activities) {
            val teacherJson = a.teachers.joinToString(",") { """{id:1,name:"$it",lab:false}""" }
            append("\t\tvar teachers = [").append(teacherJson).append("];\n")
            append("\t\tvar actTeachers = [").append(teacherJson).append("];\n")
            append("\t\tvar actTeacherId = [];\n\t\tvar actTeacherName = [];\n")
            append("\t\tfor (var i = 0; i < actTeachers.length; i++) {\n")
            append("\t\t\tactTeacherId.push(actTeachers[i].id);\n\t\t\tactTeacherName.push(actTeachers[i].name);\n\t\t}\n\n")
            append("\t\tvar courseName = \"").append(a.name).append("\";\n\n")
            append("\t\t\tactivity = new TaskActivity(actTeacherId.join(','),actTeacherName.join(','),\"1(CODE)\",courseName,\"CODE\",\"633\",\"")
                .append(a.room).append("\",\"").append(a.weeks).append("\",null,\"\",\"\");\n")
            for (index in a.cells) {
                append("\t\t\tindex =").append(index / UNIT_COUNT).append("*unitCount+").append(index % UNIT_COUNT).append(";\n")
                append("\t\t\ttable0.activities[index][table0.activities[index].length]=activity;\n")
            }
            append("\n")
        }
        append("</script></body></html>")
    }

    /** 照只读脚本的输出，把同一份假课表写成 JSON（新路径的输入）。给了随机源就把格子的顺序打乱 */
    /** 同上，直接给文本。转换入口吃的是文本 */
    private fun tableJson(activities: List<FakeActivity>, shuffle: Random? = null): String =
        tableJsonObj(activities, shuffle).toString()

    /** 同上，给对象，便于个别用例改动里面的字段 */
    private fun tableJsonObj(activities: List<FakeActivity>, shuffle: Random? = null): JSONObject {
        val cells = JSONArray()
        val items = activities.flatMap { a ->
            a.cells.map { index ->
                JSONObject()
                    .put("index", index)
                    .put("courseName", a.name)
                    .put("teacherName", a.teachers.joinToString(","))
                    .put("roomName", a.room)
                    .put("vaildWeeks", a.weeks)
            }
        }.let { list -> if (shuffle != null) list.shuffled(shuffle) else list }
        items.forEach(cells::put)
        return JSONObject()
            .put("unitCount", UNIT_COUNT)
            .put("total", TOTAL)
            .put("cells", cells)
    }

    /** 逐字段比较用的投影：不含自增主键与创建时间 */
    private fun fields(courses: List<CourseEntity>): List<List<Any>> =
        courses.map {
            listOf(it.name, it.teacher, it.location, it.dayOfWeek, it.startWeek, it.endWeek, it.startNode, it.endNode, it.courseType, it.credit, it.remark, it.semester)
        }.sortedBy { it.joinToString("\u0000") }
}
