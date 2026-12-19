package com.example.course_schedule_for_chd_v002.data.remote.parser

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.util.JsonUtils
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v167] 真实课表样本对的对拍测试（构建层 S1「AI 的取证」第 2 至 4 步）
 *
 * 样本对取自真机：同一次登录里，课表页脚本的源码（旧路径 [ScheduleHtmlParser.parse] 的输入）
 * 和只读脚本读出的数据对象（新路径 [ScheduleHtmlParser.parseTableObject] 的输入）。
 * 入库前做了脱敏：课程名、教师、教室换成占位符，教师工号与课程编号置零。
 * 周位图、格子下标、每天节数原样保留，课表的结构没动。
 *
 * 期望文件由旧路径在脱敏页面脚本上生成，经人核对后冻结，不能出自新路径。
 * 旧路径将来删除后，它就是新路径的固定参照。
 *
 * 顺序怎么比：三条来源各自按「数据库读取课表的顺序」排好再逐位置比，也就是星期、起始节。
 * 两条路径的天然顺序不同（旧路径按页面里的课程分组，新路径按格子），
 * 而应用读课表一律按星期、起始节排序（CourseDao 四处查询），所以不比天然顺序。
 *
 * 三个文件在 `app/src/test/resources/table0_pair/`。
 */
class ScheduleHtmlParserPairTest {

    /** 逐字段比较时用到的业务字段。主键与入库时间戳不是解析产物，不比 */
    private val fields: List<Pair<String, (Course) -> Any?>> = listOf(
        "name" to { it.name },
        "teacher" to { it.teacher },
        "location" to { it.location },
        "dayOfWeek" to { it.dayOfWeek },
        "startWeek" to { it.startWeek },
        "endWeek" to { it.endWeek },
        "startNode" to { it.startNode },
        "endNode" to { it.endNode },
        "courseType" to { it.courseType },
        "credit" to { it.credit },
        "remark" to { it.remark },
        "semester" to { it.semester }
    )

    private lateinit var parser: ScheduleHtmlParser

    private companion object {
        const val SEMESTER = "2026-2027-1"
        const val DIR = "/table0_pair/"

        /** 期望文件冻结时的记录数。导入函数读不出来时给空列表，靠它挡住 */
        const val EXPECTED_COUNT = 21

        /** 样本取自真机时的结构：每天节数、总格数、格子里的安排条数、页面里的课程分组数 */
        const val UNIT_COUNT = 11
        const val TOTAL = UNIT_COUNT * 7
        const val CELL_ENTRIES = 43
        const val PAGE_ACTIVITIES = 21

        const val WEEKS_BITMAP_LENGTH = 53

        /** 数据库读取课表时的顺序：星期，再起始节。同一格里并列的，再按结束节、课程名、起始周定先后 */
        val readingOrder: Comparator<Course> = compareBy<Course> { it.dayOfWeek.value }
            .thenBy { it.startNode }
            .thenBy { it.endNode }
            .thenBy { it.name }
            .thenBy { it.startWeek }

        fun load(name: String): String = checkNotNull(javaClass.getResourceAsStream("$DIR$name")) {
            "测试资源缺失: $DIR$name"
        }.bufferedReader().use { it.readText() }

        /** 期望文件按应用导出课表的格式存，用导入函数读回 */
        fun expectedCourses(): List<Course> =
            JsonUtils.importCoursesFromJson(load("expected_courses.json")).sortedWith(readingOrder)
    }

    @Before
    fun setup() {
        parser = ScheduleHtmlParser()
    }

    // ================ 期望文件与样本自身 ================

    @Test
    fun `expected file parses and holds the frozen record count`() {
        assertEquals(EXPECTED_COUNT, expectedCourses().size)
    }

    @Test
    fun `sample pair keeps the structure of the real course table`() {
        val tableJson = load("table0.json")
        val table = JSONObject(tableJson)
        val cells = table.getJSONArray("cells")

        assertEquals(UNIT_COUNT, table.getInt("unitCount"))
        assertEquals(TOTAL, table.getInt("total"))
        assertEquals(CELL_ENTRIES, cells.length())
        // 格子下标 = 星期 × 每天节数 + 节次，不能越界
        assertTrue((0 until cells.length()).all { cells.getJSONObject(it).getInt("index") in 0 until TOTAL })
        // 周位图 53 位，下标即周次
        assertTrue((0 until cells.length()).all { cells.getJSONObject(it).getString("vaildWeeks").length == WEEKS_BITMAP_LENGTH })
        // 脱敏后不应残留任何非 ASCII 字符：课程名、教师、教室都是占位符
        val script = load("page_script.txt")
        assertTrue(script.all { it.code < 128 })
        assertTrue(tableJson.all { it.code < 128 })
        assertEquals(PAGE_ACTIVITIES, Regex("new TaskActivity\\(").findAll(script).count())
    }

    // ================ 旧路径、新路径、期望文件三者逐字段相同 ================

    @Test
    fun `text path on the masked page script matches the expected file field by field`() {
        val courses = parser.parse(load("page_script.txt"), SEMESTER).map(CourseEntity::toDomainModel)

        assertSameAsExpected(courses)
    }

    @Test
    fun `table object path on the masked data object matches the expected file field by field`() {
        val courses = parser.parseTableObject(load("table0.json"), SEMESTER).map(CourseEntity::toDomainModel)

        assertSameAsExpected(courses)
    }

    /** 两边各自按读取顺序排好，逐位置、逐字段比，把不同之处一次列全 */
    private fun assertSameAsExpected(actual: List<Course>) {
        val expected = expectedCourses()
        val sorted = actual.sortedWith(readingOrder)

        val differences = mutableListOf<String>()
        if (expected.size != sorted.size) {
            differences += "条数不同：期望文件 ${expected.size} 条，实际 ${sorted.size} 条"
        }
        expected.zip(sorted).forEachIndexed { i, (e, a) ->
            for ((name, get) in fields) {
                if (get(e) != get(a)) differences += "第 ${i + 1} 条 $name：期望文件 ${get(e)}，实际 ${get(a)}"
            }
        }

        assertEquals(emptyList<String>(), differences)
    }
}
