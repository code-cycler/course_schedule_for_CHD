package com.example.course_schedule_for_chd_v002.data.remote.parser

import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.WebViewLogger
import org.jsoup.Jsoup
import org.json.JSONException
import org.json.JSONObject

/**
 * 周数类型枚举
 */
enum class WeekType {
    ALL,    // 每周（连续周）
    ODD,    // 单周
    EVEN;   // 双周

    fun toDisplayString(): String = when (this) {
        ALL -> ""
        ODD -> "单"
        EVEN -> "双"
    }
}

/**
 * 周数解析结果
 */
data class WeekParseResult(
    val startWeek: Int,
    val endWeek: Int,
    val weekType: WeekType
)

/**
 * [v164] 课表页的结构变了，读出来的数据对不上（构建层接口规格）。
 * 文案固定，不带页面内容
 */
class TableStructureException : Exception(MESSAGE) {
    companion object {
        const val MESSAGE = "页面结构变了"
    }
}

/**
 * [v164] 课表数据对象里的一条安排：四个字段加上它所在的格子（契约层 §2.4「转换口径」）。
 * 格子下标 = 星期（从 0 起）× 每天节数 + 节次（从 0 起）。数据对象里其余八个字段不读
 */
internal data class TableActivity(
    val courseName: String,
    val teacherName: String,
    val roomName: String,
    val validWeeks: String,
    val cellIndex: Int
)

/**
 * [v164] 只读脚本从课表页读出的内容
 * @param unitCount 页面自己声明的每天节数，页面没有这个变量时为空
 * @param total 总格数
 * @param activities 每格每条安排，按格子下标、格内顺序排列
 */
internal data class TableRead(
    val unitCount: Int?,
    val total: Int,
    val activities: List<TableActivity>
)

/**
 * 课程表 HTML 解析器 (v91)
 *
 * 解析长安大学教务系统课表页面的 JavaScript 数据
 *
 * v59: 修复合并逻辑 - 按 课程名+星期 分组，正确合并连续节次
 *      解决连续节次被分成独立卡片的问题
 *
 * v87: 新增单双周识别功能
 *      通过分析周数位图识别单周/双周模式
 *
 * v90: 新增同一位置多班合并功能
 *      当同一课程在同一时间位置有多条不同周类型的记录时（如C语言有多个教学班）
 *      合并所有活跃周，重新判断周类型，合并教室信息
 *
 * v91: 修复多教学班课程缺失问题
 *      修改 parseActivitiesJson 的分组 key：使用 教室+周次位图 替代 周次范围
 *      确保同一教学班的连续节次被正确合并，不同教学班分开处理
 *
 * v120: 修复多教室课程整卡丢失问题（用户报告：周四人工智能课消失）
 *      教务系统多教室时 TaskActivity 教室参数为逗号连接（如 "*WM2303机房,*WM2301机房"），
 *      原正则教室分组 [^",]* 不允许逗号 → 主/备正则双双失配 → 教室+周数位图一起丢失。
 *      修复：教室分组放宽为 [^"]*；合并阶段对无位图记录回退用 startWeek..endWeek 参与并集
 *      （与 Course.isWeekInRange 回退语义对齐），避免降级记录被静默丢弃。
 *
 * v121: 修复分周切换线上/线下课程被并卡问题（用户报告 2026-09-15，心理健康教育）
 *      同一教学班在同一时间位置挂多条周次【不相交】的记录（线上 N 周线下 M 周交替，或
 *      分周换教室）时，v90 无条件合并会把周次拉平成并集区间、教室拼接，丢失「哪周在哪」映射。
 *      修复：合并前按「活跃周是否相交」聚类——相交的照旧合并（多教学班/v120 降级回退场景），
 *      不相交的各自独立成卡（课表按周过滤显示，任何一周同槽最多显示一张卡，拆卡无副作用）。
 *
 * v164: 课表直读（构建层 S1 甲）。新增转换入口 [parseTableObject]：输入是只读脚本从课表页读出的数据对象，
 *      不再从页面源码里抠脚本文本。文本解析的后半段原样抽成 [buildCoursesForActivity]，两个入口共用；
 *      末尾的合并与去重原样抽成 [mergeAndDedup]。输出以旧的文本解析路径为准
 *
 * HTML 结构：
 * ```javascript
 * var teachers = [{id:3613,name:"朱依水",lab:false}];
 * var actTeachers = [{id:3613,name:"朱依水",lab:false}];
 * var actTeacherId = [];
 * var actTeacherName = [];
 * for (var i = 0; i < actTeachers.length; i++) {
 *     actTeacherId.push(actTeachers[i].id);
 *     actTeacherName.push(actTeachers[i].name);
 * }
 *
 * var courseName = "知识表征与推理(双语)(24ZY1816.01)";
 *
 * activity = new TaskActivity(
 *     actTeacherId.join(','),           // 参数0: 教师ID
 *     actTeacherName.join(','),         // 参数1: 教师名
 *     "59153(24ZY1816.01)",            // 参数2: 课程ID
 *     courseName,                       // 参数3: 课程名变量
 *     "24ZY1816.01",                    // 参数4: 课程代码
 *     "633",                            // 参数5: 教室ID
 *     "*WH2201",                        // 参数6: 教室名 (*普通 #实验室)
 *     "00000000111111111100000000000000000000000000000000000",  // 参数7: 周数位图(53字符)
 *     null,                             // 参数8
 *     "",                               // 参数9
 *     assistantName,                    // 参数10: 助教
 *     ""                                // 参数11
 * );
 *
 * index = 3*unitCount+4;  // dayOfWeek=3(周四), nodeIndex=4(第5节)
 * index = 3*unitCount+5;  // dayOfWeek=3(周四), nodeIndex=5(第6节)
 * table0.activities[index][table0.activities[index].length]=activity;
 * ```
 *
 * index 计算公式: index = dayOfWeek * unitCount + nodeIndex
 * - unitCount = 11 (每天11节课)
 * - dayOfWeek: 0=周一, 1=周二, ..., 6=周日
 * - nodeIndex: 0=第1节, 1=第2节, ..., 10=第11节
 *
 * 周数位图: 53个字符，每个字符代表一周，'1'表示有课，'0'表示无课
 */
class ScheduleHtmlParser {

    companion object {
        private const val TAG = "ScheduleHtmlParser"
        private const val UNIT_COUNT = 11  // 每天节次数

        /** 一周七天。每天节数读不到时，用总格数除以它来推 */
        private const val DAYS_PER_WEEK = 7

        /**
         * [v164] 合格的周数位图：53 位，只含 0 和 1。
         * 文本解析靠同一条正则取教室和位图，位图不合格时两者都取不到、都按空处理；
         * 数据对象路径照这个口径把关，两条路径的输出才一致
         */
        private val WEEKS_BITMAP_REGEX = Regex("""[01]{53}""")

        // [获取新学期] 学期标签正则：匹配教务系统 "2025-2026学年第2学期" 这类文本
        private val SEMESTER_LABEL_REGEX = """(\d{4})-(\d{4})学年第(\d)学期""".toRegex()

        /**
         * [获取新学期] 把教务系统学期文本（如 "2025-2026学年第2学期"）转为本地学期串（"2025-2026-2"）。
         * 供 EamsApi.getSemesterOptions 的 option 文本转换、parseCurrentWeek 共用。
         * @param label 教务系统学期文本
         * @return 本地学期串，解析失败返回 null
         */
        fun parseSemesterString(label: String): String? {
            val m = SEMESTER_LABEL_REGEX.find(label) ?: return null
            return "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
        }
    }

    /**
     * 解析课程表 HTML
     * @param html 课程表页面 HTML
     * @param semester 学期标识
     * @return 解析出的课程实体列表
     */
    fun parse(html: String, semester: String): List<CourseEntity> {
        WebViewLogger.logParseStart(html.length)

        val courses = mutableListOf<CourseEntity>()

        // 方法1：解析 TaskActivity JavaScript 数据
        val jsCourses = parseTaskActivityJs(html, semester)
        if (jsCourses.isNotEmpty()) {
            courses.addAll(jsCourses)
            WebViewLogger.logParseResult(jsCourses.size, "TaskActivity")
        } else {
            WebViewLogger.logParseDetail("TaskActivity 解析失败，尝试解析 infoTitle 单元格")
            // 方法2：解析 JavaScript 渲染后的 td.infoTitle 单元格
            val doc = Jsoup.parse(html)
            val infoTitleCells = doc.select("td.infoTitle")
            WebViewLogger.logParseDetail("找到 ${infoTitleCells.size} 个 infoTitle 单元格")

            for (cell in infoTitleCells) {
                val cellCourses = parseInfoTitleCell(cell, semester)
                courses.addAll(cellCourses)
            }
            WebViewLogger.logParseResult(courses.size, "infoTitle")
        }

        // [v164] 合并与去重抽成了共享函数 mergeAndDedup
        return mergeAndDedup(courses)
    }

    /**
     * [v164] 课表直读的转换入口（构建层 S1 甲；契约层 §2.4）。
     *
     * 输入是只读脚本从课表页读出的 JSON：`unitCount`（每天节数）、`total`（总格数）、
     * `cells[]`（每格每条安排的课程名、教师、教室、有效周位图，加上格子下标）。
     * 每条安排映射成中间记录 [TableActivity]。同一条安排（四个字段都相同）落在的格子归到一组，
     * 交给共享后半段 [buildCoursesForActivity]。
     * 输出以旧的文本解析路径（[parse]）为准，两者逐字段相同由单测保证。
     *
     * @param json 只读脚本的输出
     * @param semester 学期标识
     * @return 课程实体列表
     * @throws TableStructureException JSON 读不懂，或每天节数不是 11
     */
    fun parseTableObject(json: String, semester: String): List<CourseEntity> {
        WebViewLogger.logParseStart(json.length)
        val read = readTable(json)
        val unitCount = resolveUnitCount(read)
        WebViewLogger.logParseDetail("课表数据对象：每天节数=$unitCount，总格数=${read.total}，安排 ${read.activities.size} 条")

        // 同一条安排落在的格子归到一组，按第一次出现的顺序。格子下标超出范围的不要
        val groups = linkedMapOf<String, MutableList<TableActivity>>()
        for (activity in read.activities) {
            if (activity.cellIndex !in 0 until DAYS_PER_WEEK * unitCount) continue
            val key = listOf(activity.courseName, activity.teacherName, activity.roomName, activity.validWeeks)
                .joinToString("\u0000")
            groups.getOrPut(key) { mutableListOf() }.add(activity)
        }

        val courses = mutableListOf<CourseEntity>()
        for ((groupIndex, group) in groups.values.withIndex()) {
            val first = group.first()
            courses.addAll(
                buildCoursesForActivity(
                    courseName = first.courseName,
                    teacherNames = first.teacherName,
                    location = first.roomName,
                    weeksBitmap = first.validWeeks,
                    // 格子下标 = (星期 − 1) × 每天节数 + (节次 − 1)
                    indexList = group.map { Pair(it.cellIndex / unitCount + 1, it.cellIndex % unitCount + 1) },
                    semester = semester,
                    blockIndex = groupIndex.toString()
                )
            )
        }
        WebViewLogger.logParseResult(courses.size, "TableObject")
        return mergeAndDedup(courses)
    }

    /**
     * [v164] 读只读脚本的输出。读不懂就抛「页面结构变了」，异常不带 JSON 原文
     */
    internal fun readTable(json: String): TableRead {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw TableStructureException()
        }
        val cells = root.optJSONArray("cells") ?: throw TableStructureException()
        val total = root.optInt("total", -1)
        val unitCount = if (root.isNull("unitCount")) null else root.optInt("unitCount").takeIf { it > 0 }

        val activities = ArrayList<TableActivity>(cells.length())
        for (i in 0 until cells.length()) {
            val cell = cells.optJSONObject(i) ?: continue
            val index = cell.optInt("index", -1)
            if (index < 0 || (total >= 0 && index >= total)) continue
            val weeks = cell.optString("vaildWeeks", "")
            // 位图不合格时，位图与教室都按空处理。文本解析靠同一条正则同时取教室和位图，
            // 位图不合格则两者都取不到；照它的口径来，两条路径的输出才一致
            val bitmapUsable = WEEKS_BITMAP_REGEX.matches(weeks)
            activities.add(
                TableActivity(
                    courseName = cell.optString("courseName", ""),
                    teacherName = cell.optString("teacherName", ""),
                    roomName = if (bitmapUsable) cell.optString("roomName", "") else "",
                    validWeeks = if (bitmapUsable) weeks else "",
                    cellIndex = index
                )
            )
        }
        return TableRead(unitCount, total, activities)
    }

    /**
     * [v164] 每天节数：优先用页面自己声明的。它不是 11 时，退而用总格数除以 7。
     * 两种方式都得不到 11，就是页面结构变了
     */
    private fun resolveUnitCount(read: TableRead): Int {
        if (read.unitCount == UNIT_COUNT) return UNIT_COUNT
        val total = read.total
        if (total > 0 && total % DAYS_PER_WEEK == 0 && total / DAYS_PER_WEEK == UNIT_COUNT) return UNIT_COUNT
        WebViewLogger.logParseDetail(
            "[WARN] 每天节数不是 $UNIT_COUNT（页面声明=${read.unitCount}，总格数=$total），判页面结构变了"
        )
        throw TableStructureException()
    }

    /**
     * 共享的收尾（[v164] 从 parse 的末尾原样抽出，一行未动）：同位置合并、去重。
     * 文本解析与数据对象转换都走这里
     * @param courses 解析出、还没合并的课程记录
     * @return 合并去重后的课程记录
     */
    private fun mergeAndDedup(courses: List<CourseEntity>): List<CourseEntity> {
        // [v90] 合并同一位置的同名课程记录（处理多教学班情况）
        val mergedCourses = mergeSamePositionCourses(courses)

        // 去重：同一课程在同一时间只保留一个
        // [v89] 扩展去重 key，包含 endNode 和 endWeek，避免不同时长的课程被错误去重
        // [v121] 再加入教室：周次不相交拆开的记录周范围可能恰好相同（如 {3,5} 与 {4,6} 都是 3-5/3-6），
        //        不加教室会被 distinctBy 误吞
        val distinctCourses = mergedCourses.distinctBy {
            "${it.name}-${it.dayOfWeek}-${it.startNode}-${it.endNode}-${it.startWeek}-${it.endWeek}-${it.location}"
        }

        WebViewLogger.logParseDetail("原始: ${courses.size}, 合并后: ${mergedCourses.size}, 去重后: ${distinctCourses.size}")
        return distinctCourses
    }

    /**
     * 解析 TaskActivity JavaScript 数据
     */
    private fun parseTaskActivityJs(html: String, semester: String): List<CourseEntity> {
        val courses = mutableListOf<CourseEntity>()
        WebViewLogger.logParseDetail("开始解析 TaskActivity JavaScript 数据")

        // 查找所有 courseName 定义
        val courseNamePattern = """var\s+courseName\s*=\s*"([^"]+)"""".toRegex()
        val courseNames = courseNamePattern.findAll(html).map { it.groupValues[1] }.toList()
        WebViewLogger.logParseDetail("找到 ${courseNames.size} 个 courseName 定义")

        if (courseNames.isEmpty()) {
            WebViewLogger.logParseDetail("[WARN] 未找到 courseName 定义，可能 HTML 结构不同")
            // 打印 HTML 中包含 "courseName" 的部分用于调试
            val courseNameIndex = html.indexOf("courseName")
            if (courseNameIndex >= 0) {
                val start = maxOf(0, courseNameIndex - 50)
                val end = minOf(html.length, courseNameIndex + 100)
                WebViewLogger.logParseDetail("courseName 附近内容: ${html.substring(start, end)}")
            }
            return emptyList()
        }

        // 按课程块分割
        // 每个块以 "var teachers" 开始，包含教师、课程名、TaskActivity、index
        val courseBlockPattern = """var\s+teachers\s*=\s*\[([^\]]*)\][\s\S]*?var\s+courseName\s*=\s*"([^"]+)"([\s\S]*?)(?=var\s+teachers|$)""".toRegex()

        val courseBlocks = courseBlockPattern.findAll(html).toList()
        WebViewLogger.logParseDetail("找到 ${courseBlocks.size} 个课程块")

        for ((blockIndex, block) in courseBlocks.withIndex()) {
            try {
                val teachersJson = block.groupValues[1]  // 教师JSON
                val courseName = block.groupValues[2]    // 课程名称
                val activityBlock = block.groupValues[3] // 包含 TaskActivity 和 index 的部分

                WebViewLogger.logParseDetail("[$blockIndex] 解析课程块: $courseName")

                // 解析教师姓名
                val teacherNames = extractTeacherNames(teachersJson)

                // [v26] 提取教室名称和周数位图
                // 格式: "...,"教室名","周数位图","..."
                // 教室名可以以 * 或 # 开头（*普通教室 #实验室）
                // [v120] 教室分组放宽为 [^"]*：多教室时教务系统用逗号连接（"*WM2303机房,*WM2301机房"），
                //        原 [^",]* 不允许逗号导致整条正则失配，教室和位图一起丢失
                val roomAndWeeksPattern = ""","([*#]?[^"]*)","([01]{53})"""".toRegex()
                val roomWeeksMatch = roomAndWeeksPattern.find(activityBlock)

                // [v26] 使用 var 以便备用模式可以更新
                var location = roomWeeksMatch?.groupValues?.get(1) ?: ""
                var weeksBitmap = roomWeeksMatch?.groupValues?.get(2) ?: ""

                if (location.isEmpty() || weeksBitmap.isEmpty()) {
                    WebViewLogger.logParseDetail("[$blockIndex] 未找到教室或周数位图，尝试其他模式")
                    // [v26] 尝试另一种模式：直接在 activity 行中查找
                    val altPattern = """new\s+TaskActivity\([^)]+,\s*"([*#]?[^"]*)"\s*,\s*"([01]{53})""""".toRegex()
                    val altMatch = altPattern.find(activityBlock)
                    if (altMatch != null) {
                        location = altMatch.groupValues[1]
                        weeksBitmap = altMatch.groupValues[2]
                        WebViewLogger.logParseDetail("[$blockIndex] 使用备用模式找到: location=$location, bitmap长度=${weeksBitmap.length}")
                    }
                }

                // [v120] 双正则仍失败：打 WARN 带原始 TaskActivity 片段，方便远程排障
                if (location.isEmpty() || weeksBitmap.isEmpty()) {
                    val snippetStart = activityBlock.indexOf("new TaskActivity")
                    val snippet = if (snippetStart >= 0) {
                        activityBlock.substring(snippetStart, minOf(activityBlock.length, snippetStart + 150))
                    } else {
                        activityBlock.take(150)
                    }
                    AppLogger.w("CHD_WebView", "[v120] [WARN] [$blockIndex] $courseName 教室/位图提取失败，课程将按默认周1-16入库，原始片段: $snippet")
                }

                WebViewLogger.logParseDetail("[$blockIndex] 教师: $teacherNames, 教室: $location, 位图长度: ${weeksBitmap.length}")

                // 提取 index 计算
                // 格式: index = X*unitCount+Y
                val indexPattern = """index\s*=\s*(\d+)\s*\*\s*unitCount\s*\+\s*(\d+)""".toRegex()
                val indexMatches = indexPattern.findAll(activityBlock).toList()

                WebViewLogger.logParseDetail("[$blockIndex] 找到 ${indexMatches.size} 个 index 定义")

                // [v25] 收集所有 index 并按星期分组
                val indexList = indexMatches.map { match ->
                    val dayOfWeekMultiplier = match.groupValues[1].toIntOrNull() ?: 0
                    val nodeOffset = match.groupValues[2].toIntOrNull() ?: 0
                    Pair(dayOfWeekMultiplier + 1, nodeOffset + 1)  // (dayOfWeek, nodeIndex)
                }

                // [v164] 后半段抽成了共享函数：解析周次、按天分组、合并连续节次、生成记录
                courses.addAll(
                    buildCoursesForActivity(courseName, teacherNames, location, weeksBitmap, indexList, semester, blockIndex.toString())
                )
            } catch (e: Exception) {
                WebViewLogger.logParseDetail("[ERROR][$blockIndex] 解析课程块失败: ${e.message}")
            }
        }

        WebViewLogger.logParseDetail("TaskActivity 解析完成，共 ${courses.size} 门课程")
        return courses
    }

    /**
     * 共享后半段（[v164] 从 parseTaskActivityJs 里原样抽出，一行未动；构建层 S1 甲）。
     * 一条安排落在哪些格子上 → 解析周次 → 按天分组 → 连续节次合并成区间 → 每个区间生成一条课程记录。
     * 文本解析（parseTaskActivityJs）与数据对象转换（parseTableObject）都走这里
     *
     * 「一条安排」= 课程名、教师、教室、周位图都相同的一组格子
     * @param indexList 这条安排落在的格子：(星期, 节次)，都从 1 起
     * @param blockIndex 日志前缀
     * @return 这条安排生成的课程记录
     */
    private fun buildCoursesForActivity(
        courseName: String,
        teacherNames: String,
        location: String,
        weeksBitmap: String,
        indexList: List<Pair<Int, Int>>,
        semester: String,
        blockIndex: String
    ): List<CourseEntity> {
        val courses = mutableListOf<CourseEntity>()

        // 解析周数范围和类型
        val weekResult = parseWeeksBitmap(weeksBitmap)
        val startWeek = weekResult.startWeek
        val endWeek = weekResult.endWeek
        val weekTypeStr = weekResult.weekType.toDisplayString()

        // 按星期分组
        val groupedByDay = indexList.groupBy { it.first }

        // [v25] 对每个星期的节次进行合并（连续节次合并为一门课）
        for ((dayOfWeek, nodes) in groupedByDay) {
            val sortedNodes = nodes.map { it.second }.sorted().distinct()

            if (sortedNodes.isEmpty()) continue

            // 找出连续的节次区间
            val ranges = mutableListOf<Pair<Int, Int>>()
            var rangeStart = sortedNodes.first()
            var rangeEnd = rangeStart

            for (i in 1 until sortedNodes.size) {
                if (sortedNodes[i] == rangeEnd + 1) {
                    // 连续节次，扩展区间
                    rangeEnd = sortedNodes[i]
                } else {
                    // 不连续，保存当前区间，开始新区间
                    ranges.add(Pair(rangeStart, rangeEnd))
                    rangeStart = sortedNodes[i]
                    rangeEnd = rangeStart
                }
            }
            ranges.add(Pair(rangeStart, rangeEnd))

            // 为每个节次区间创建一门课程
            for ((startNode, endNode) in ranges) {
                if (courseName.isNotEmpty() && startWeek <= endWeek) {
                    // [v87] 构建备注信息，包含单双周标识
                    val remarkParts = mutableListOf<String>()
                    if (weekTypeStr.isNotEmpty()) {
                        remarkParts.add(weekTypeStr)
                    }
                    if (weeksBitmap.isNotEmpty()) {
                        remarkParts.add("weeksBitmap:$weeksBitmap")
                    }
                    val remark = remarkParts.joinToString(";")

                    val course = CourseEntity(
                        name = courseName,
                        teacher = teacherNames,
                        location = location,
                        dayOfWeek = dayOfWeek,
                        startWeek = startWeek,
                        endWeek = endWeek,
                        startNode = startNode,
                        endNode = endNode,  // [v25] 使用合并后的结束节次
                        courseType = determineCourseType(courseName),
                        credit = 0.0,
                        remark = remark,
                        semester = semester
                    )
                    courses.add(course)
                    val weekTypeLog = if (weekTypeStr.isNotEmpty()) " [$weekTypeStr]" else ""
                    WebViewLogger.logParseDetail("[$blockIndex] 添加课程: ${course.name}, 周:${course.startWeek}-${course.endWeek}$weekTypeLog, 周${course.dayOfWeek} 第${course.startNode}-${course.endNode}节")
                    // [v88] 使用专用日志方法记录单双周识别结果
                    WebViewLogger.logWeekTypeResult(courseName, startWeek, endWeek, weekTypeLog.trim(), remark)
                }
            }
        }

        return courses
    }

    /**
     * 从 JSON 字符串提取教师姓名
     * 输入: {id:3613,name:"朱依水",lab:false},{id:1234,name:"张三",lab:false}
     * 输出: "朱依水,张三"
     */
    private fun extractTeacherNames(json: String): String {
        if (json.isBlank()) return ""

        val namePattern = """name\s*:\s*"([^"]+)"""".toRegex()
        val names = namePattern.findAll(json).map { it.groupValues[1] }.toList()
        return names.joinToString(",")
    }

    /**
     * [v87] 解析周数位图（支持单双周识别）
     * [v88] 添加详细 debug log
     * @param bitmap 53个字符的位图，'1'表示有课，'0'表示无课
     * @return WeekParseResult 包含起始周、结束周和周类型（单周/双周/每周）
     */
    private fun parseWeeksBitmap(bitmap: String): WeekParseResult {
        // [v88] 打印原始位图（使用 Log.i 确保可见）
        AppLogger.i("CHD_WeekType", "========== 周数解析开始 ==========")
        AppLogger.i("CHD_WeekType", "原始位图: $bitmap")
        AppLogger.i("CHD_WeekType", "位图长度: ${bitmap.length}")
        // [v88] 使用专用方法显示分段位图
        WebViewLogger.logWeekBitmapDetail(bitmap)

        if (bitmap.isEmpty()) {
            AppLogger.w("CHD_WeekType", "[WARN] 位图为空，返回默认值")
            return WeekParseResult(1, 16, WeekType.ALL)
        }
        if (bitmap.length < 53) {
            AppLogger.w("CHD_WeekType", "[WARN] 周数位图长度不足: ${bitmap.length}")
            return WeekParseResult(1, 16, WeekType.ALL)
        }

        val activeWeeks = mutableListOf<Int>()

        for ((index, char) in bitmap.withIndex()) {
            if (char == '1') {
                // 位图语义：bitmap[index] = 第 index 周（bitmap[0]=第0周/预备周，bitmap[1]=第1周…）
                // 与 Course.getActiveWeeks / isWeekInRange 保持一致（master 9378374 修复，有单双周回归测试）
                activeWeeks.add(index)
                AppLogger.d("CHD_WeekType", "  index=$index, char='$char' -> 第${index}周")
            }
        }

        if (activeWeeks.isNotEmpty()) {
            val weekStr = activeWeeks.joinToString(",")
            AppLogger.i("CHD_WeekType", "活跃周列表: [$weekStr]")
            AppLogger.i("CHD_WeekType", "活跃周数量: ${activeWeeks.size}")
        }

        if (activeWeeks.isEmpty()) {
            AppLogger.w("CHD_WeekType", "[WARN] 周数位图全为0")
            return WeekParseResult(1, 16, WeekType.ALL)
        }

        val startWeek = activeWeeks.minOrNull()!!
        val endWeek = activeWeeks.maxOrNull()!!

        // 识别单双周模式（用实际周次 index 判断奇偶）
        val weekType = determineWeekType(activeWeeks)

        val typeStr = when (weekType) {
            WeekType.ODD -> "单周"
            WeekType.EVEN -> "双周"
            WeekType.ALL -> "每周"
        }
        AppLogger.i("CHD_WeekType", "最终结果: 第${startWeek}-${endWeek}周, 类型=$typeStr")
        AppLogger.i("CHD_WeekType", "========== 周数解析结束 ==========")

        return WeekParseResult(startWeek, endWeek, weekType)
    }

    /**
     * [v87] 判断周数类型（单周/双周/每周）
     * [v88] 添加详细 debug log
     * @param activeWeeks 有课的周数列表
     * @return WeekType 单周/双周/每周
     */
    private fun determineWeekType(activeWeeks: List<Int>): WeekType {
        WebViewLogger.logParseDetail("[单双周] ===== 开始判断 =====")

        if (activeWeeks.isEmpty()) {
            WebViewLogger.logParseDetail("[单双周] activeWeeks 为空，返回 ALL")
            return WeekType.ALL
        }

        // [v88] 打印活跃周列表（强制打印，使用 Log.i 确保可见）
        AppLogger.i("CHD_WeekType", "[单双周] 活跃周列表: $activeWeeks (共 ${activeWeeks.size} 周)")

        // 检查是否全是奇数周（单周）
        val allOdd = activeWeeks.all { it % 2 == 1 }
        // 检查是否全是偶数周（双周）
        val allEven = activeWeeks.all { it % 2 == 0 }

        // [v88] 逐个打印判断过程
        activeWeeks.forEach { week ->
            val isOdd = week % 2 == 1
            AppLogger.d("CHD_WeekType", "[单双周]   周$week % 2 = ${week % 2} -> ${if (isOdd) "奇数(单)" else "偶数(双)"}")
        }

        // [v88] 打印判断结果（使用 Log.i 确保可见）
        AppLogger.i("CHD_WeekType", "[单双周] 判断: allOdd=$allOdd, allEven=$allEven")

        val result = when {
            allOdd -> WeekType.ODD
            allEven -> WeekType.EVEN
            else -> WeekType.ALL
        }

        val resultStr = when (result) {
            WeekType.ODD -> "单周"
            WeekType.EVEN -> "双周"
            WeekType.ALL -> "每周"
        }
        AppLogger.i("CHD_WeekType", "[单双周] 最终结果: $resultStr")
        WebViewLogger.logParseDetail("[单双周] ===== 判断结束: $resultStr =====")

        return result
    }

    /**
     * [v90] 合并同一位置的同名课程记录
     *
     * 处理场景：同一课程在同一时间位置有多条不同周类型的记录
     * 例如：C语言程序设计在周2第5节有"双周机房"和"每周普通教室"两条记录
     * 这是因为课程有多个教学班，教务系统将所有教学班数据合并显示
     *
     * [v121] 组内不再无条件合并：先按「活跃周是否相交」聚类——
     * 相交的照旧合并（v90 多教学班 / v120 降级回退场景，行为不变）；
     * 不相交的各自独立成卡（同一教学班分周切换线上/线下或换教室，合并会丢失「哪周在哪」映射）。
     * 课表按周过滤显示（isWeekInRange），不相交的卡在任何一周同槽最多显示一张，拆卡无重叠副作用。
     *
     * @param courses 原始课程列表
     * @return 合并后的课程列表
     */
    private fun mergeSamePositionCourses(courses: List<CourseEntity>): List<CourseEntity> {
        if (courses.isEmpty()) return courses

        // 按 课程名+星期+开始节次+结束节次 分组
        // 这样可以识别同一位置的多条记录
        val groupedCourses = courses.groupBy {
            Triple(it.name, it.dayOfWeek, Pair(it.startNode, it.endNode))
        }

        val mergedList = mutableListOf<CourseEntity>()
        var mergeCount = 0
        var splitCount = 0

        for ((key, group) in groupedCourses) {
            if (group.size == 1) {
                // 只有一条记录，直接添加
                mergedList.add(group.first())
                continue
            }

            // [v121] 组内先按活跃周相交聚类
            val clusters = clusterByWeekOverlap(group)
            if (clusters.size > 1) {
                splitCount++
                val (courseName, dayOfWeek, nodes) = key
                val (startNode, endNode) = nodes
                WebViewLogger.logParseDetail(
                    "[v121] $courseName @ 周${dayOfWeek}第${startNode}-${endNode}节 " +
                        "组内活跃周不相交，保持 ${clusters.size} 条独立记录（分周切换线上/线下或换教室），不合并"
                )
            }

            for (cluster in clusters) {
                if (cluster.size == 1) {
                    mergedList.add(cluster.first())
                } else {
                    // 同一簇内多条记录，合并
                    val merged = mergeCourseGroup(cluster)
                    mergedList.add(merged)
                    mergeCount++

                    // 记录合并日志
                    val (courseName, dayOfWeek, nodes) = key
                    val (startNode, endNode) = nodes
                    val position = "周${dayOfWeek}第${startNode}-${endNode}节"

                    // 提取合并后的教室列表（[v120] 过滤空教室，避免出现 ", *WM3305" 这种显示）
                    val rooms = cluster.map { it.location }.filter { it.isNotBlank() }.distinct()
                    // 提取合并后的周次
                    val mergedWeeks = extractActiveWeeksFromRemark(merged.remark)

                    WebViewLogger.logCourseMerge(
                        courseName = courseName,
                        position = position,
                        originalCount = cluster.size,
                        mergedWeeks = mergedWeeks,
                        mergedRooms = rooms
                    )
                }
            }
        }

        if (mergeCount > 0) {
            WebViewLogger.logParseDetail("[v90] 共合并 $mergeCount 组课程记录")
        }
        if (splitCount > 0) {
            WebViewLogger.logParseDetail("[v121] 共 $splitCount 组因活跃周不相交保持独立")
        }

        return mergedList
    }

    /**
     * [v121] 按活跃周是否相交对同位置记录做聚类
     *
     * 相交 → 归入同一簇（后续 mergeCourseGroup 合并）；不相交 → 各自独立。
     * 传递性：簇合并后周集会增长（A∩B、B∪C 而 A∩C=∅ 时 C 也应并入），故循环重试直到稳定。
     *
     * @param courses 同一位置（课程名+星期+节次）的记录列表
     * @return 聚类结果，每个子列表内记录活跃周两两（传递）相交
     */
    private fun clusterByWeekOverlap(courses: List<CourseEntity>): List<List<CourseEntity>> {
        val weekSets = courses.map { activeWeeksOf(it) }
        // 初始每条记录自成一簇（存下标）
        val clusters = courses.indices.map { mutableListOf(it) }.toMutableList()

        var changed = true
        while (changed) {
            changed = false
            outer@ for (i in 0 until clusters.size) {
                for (j in i + 1 until clusters.size) {
                    val weeksI = clusters[i].flatMap { weekSets[it] }.toSet()
                    val weeksJ = clusters[j].flatMap { weekSets[it] }.toSet()
                    if (weeksI.intersect(weeksJ).isNotEmpty()) {
                        clusters[i].addAll(clusters[j])
                        clusters.removeAt(j)
                        changed = true
                        break@outer
                    }
                }
            }
        }
        return clusters.map { indexes -> indexes.map { courses[it] } }
    }

    /**
     * [v121] 取一条记录的活跃周集
     *
     * 优先 remark 里的 weeksBitmap（bitmap[index] = 第 index 周）；
     * 无位图回退 startWeek..endWeek（与 Course.isWeekInRange / v120 合并回退语义对齐）
     */
    private fun activeWeeksOf(course: CourseEntity): Set<Int> {
        val weeks = extractActiveWeeksFromRemark(course.remark)
        return if (weeks.isNotEmpty()) weeks.toSet() else (course.startWeek..course.endWeek).toSet()
    }

    /**
     * [v90] 合并一组同一位置的课程记录
     *
     * @param courses 同一位置的同名课程记录列表
     * @return 合并后的课程记录
     */
    private fun mergeCourseGroup(courses: List<CourseEntity>): CourseEntity {
        val first = courses.first()

        // 收集所有活跃周（从 remark 中的 weeksBitmap 提取）
        val allActiveWeeks = mutableSetOf<Int>()
        val allRooms = mutableSetOf<String>()

        for (course in courses) {
            // [v120] 过滤空教室，避免合并后出现 ", *WM3305" 这种首尾逗号
            if (course.location.isNotBlank()) {
                allRooms.add(course.location)
            }

            // 从 remark 中提取周数位图
            val weeks = extractActiveWeeksFromRemark(course.remark)
            if (weeks.isNotEmpty()) {
                allActiveWeeks.addAll(weeks)
            } else {
                // [v120] 无位图记录回退：用周次范围参与合并（与 Course.isWeekInRange 的回退语义对齐）。
                // 修复前：解析降级（位图丢失、按默认周1-16入库、remark 无 weeksBitmap）的记录
                // 在合并时贡献为空被静默丢弃，同位置另一记录的周次完全主导合并结果，
                // 曾致「周四人工智能」合并后只剩另一条记录的第13周、整卡近乎消失。
                allActiveWeeks.addAll(course.startWeek..course.endWeek)
                WebViewLogger.logParseDetail("[v120] 合并组内记录无位图，回退周次范围 ${course.startWeek}-${course.endWeek}: ${course.name}")
            }
        }

        // 如果没有提取到位图，使用原有的周范围
        if (allActiveWeeks.isEmpty()) {
            // 合并周范围
            val minWeek = courses.minOf { it.startWeek }
            val maxWeek = courses.maxOf { it.endWeek }
            return first.copy(
                startWeek = minWeek,
                endWeek = maxWeek,
                location = allRooms.joinToString(","),
                remark = "多班合并"
            )
        }

        // 合并后的周范围（活跃周即位图 index = 实际周次）
        val sortedWeeks = allActiveWeeks.sorted()
        val mergedStartWeek = sortedWeeks.first()
        val mergedEndWeek = sortedWeeks.last()

        // 重新判断周类型
        val weekType = determineWeekType(sortedWeeks)
        val weekTypeStr = when (weekType) {
            WeekType.ODD -> "单周"
            WeekType.EVEN -> "双周"
            WeekType.ALL -> ""
        }

        // 构建合并后的位图（bitmap[index] = 周次 index）
        val mergedBitmap = CharArray(53) { '0' }
        for (week in sortedWeeks) {
            if (week in 0..52) {
                mergedBitmap[week] = '1'
            }
        }

        // 合并教室信息
        val mergedLocation = allRooms.joinToString(",")

        // 构建备注
        val remarkParts = mutableListOf<String>()
        if (weekTypeStr.isNotEmpty()) {
            remarkParts.add(weekTypeStr)
        }
        remarkParts.add("多班合并")  // 标注这是合并后的记录
        remarkParts.add("weeksBitmap:${String(mergedBitmap)}")

        return first.copy(
            startWeek = mergedStartWeek,
            endWeek = mergedEndWeek,
            location = mergedLocation,
            remark = remarkParts.joinToString(";")
        )
    }

    /**
     * [v90] 从 remark 字段中提取活跃周列表
     *
     * @param remark 备注字段，格式如 "双周;weeksBitmap:000001010100000..."
     * @return 活跃周列表（1-indexed，未修正偏移）
     */
    private fun extractActiveWeeksFromRemark(remark: String): List<Int> {
        val activeWeeks = mutableListOf<Int>()

        // 查找 weeksBitmap:后面的位图
        val bitmapMatch = """weeksBitmap:([01]+)""".toRegex().find(remark)
        if (bitmapMatch != null) {
            val bitmap = bitmapMatch.groupValues[1]
            for ((index, char) in bitmap.withIndex()) {
                if (char == '1') {
                    activeWeeks.add(index)  // bitmap[index] = 第 index 周
                }
            }
        }

        return activeWeeks
    }

    /**
     * [v53] 解析 table0.activities JSON 数据
     * 直接从 WebView 提取的 JSON 数据解析课程
     *
     * @param json JSON 字符串，格式: {"unitCount": 11, "data": [...]}
     * @param semester 学期标识
     * @return 解析出的课程实体列表
     */
    fun parseActivitiesJson(json: String, semester: String): List<CourseEntity> {
        WebViewLogger.logParseDetail("Starting activities JSON parsing")
        val courses = mutableListOf<CourseEntity>()

        try {
            val jsonObject = JSONObject(json)
            val unitCount = jsonObject.optInt("unitCount", 11)
            val dataArray = jsonObject.optJSONArray("data")

            if (dataArray == null || dataArray.length() == 0) {
                WebViewLogger.logParseDetail("[WARN] JSON data array is empty")
                return emptyList()
            }

            WebViewLogger.logParseDetail("JSON contains ${dataArray.length()} activity items")

            // 临时存储：(courseName, dayOfWeek, startNode) -> list of courses
            val courseMap = mutableMapOf<String, MutableList<CourseEntity>>()

            for (i in 0 until dataArray.length()) {
                try {
                    val item = dataArray.getJSONObject(i)

                    val index = item.optInt("index", 0)
                    val courseName = item.optString("courseName", "")
                    val teacherName = item.optString("teacherName", "")
                    val roomName = item.optString("roomName", "")
                    val vaildWeeks = item.optString("vaildWeeks", "")

                    if (courseName.isEmpty()) continue

                    // 计算 dayOfWeek 和 nodeIndex
                    // index = dayOfWeek * unitCount + nodeIndex
                    val dayOfWeek = index / unitCount + 1
                    val nodeIndex = index % unitCount + 1

                    // 解析周数和类型
                    val weekResult = parseWeeksBitmap(vaildWeeks)
                    val startWeek = weekResult.startWeek
                    val endWeek = weekResult.endWeek
                    val weekTypeStr = weekResult.weekType.toDisplayString()

                    // [v87] 构建备注信息，包含单双周标识
                    val remarkParts = mutableListOf<String>()
                    if (weekTypeStr.isNotEmpty()) {
                        remarkParts.add(weekTypeStr)
                    }
                    if (vaildWeeks.isNotEmpty()) {
                        remarkParts.add("weeksBitmap:$vaildWeeks")
                    }
                    val remark = remarkParts.joinToString(";")

                    WebViewLogger.logParseDetail("[$i] $courseName: day=$dayOfWeek, node=$nodeIndex, weeks=$startWeek-$endWeek, type=$weekTypeStr")

                    val course = CourseEntity(
                        name = courseName,
                        teacher = teacherName,
                        location = roomName,
                        dayOfWeek = dayOfWeek,
                        startWeek = startWeek,
                        endWeek = endWeek,
                        startNode = nodeIndex,
                        endNode = nodeIndex,
                        courseType = determineCourseType(courseName),
                        credit = 0.0,
                        remark = remark,
                        semester = semester
                    )

                    // [v91] 修改分组逻辑：不再使用周次范围作为 key
                    // 问题：当同一位置有多条不同周次的记录（多教学班）时，
                    // 使用周次范围分组会导致连续节次无法正确合并
                    // 解决：使用 课程名+星期+教室+周次位图 作为 key
                    // 这样每个教学班的每段连续节次都能被独立处理
                    val key = "${courseName}_${dayOfWeek}_${roomName}_${vaildWeeks}"
                    courseMap.getOrPut(key) { mutableListOf() }.add(course)

                } catch (e: Exception) {
                    WebViewLogger.logParseDetail("[ERROR] Failed to parse item $i: ${e.message}")
                }
            }

            // [v59] 合并同一课程的连续节次
            for ((_, courseList) in courseMap) {
                if (courseList.isEmpty()) continue

                // 按节次排序
                val sorted = courseList.sortedBy { it.startNode }

                // 按节次分组，连续的节次放在一起
                val groups = mutableListOf<MutableList<CourseEntity>>()
                var currentGroup = mutableListOf(sorted[0])

                for (j in 1 until sorted.size) {
                    val prev = currentGroup.last()
                    val curr = sorted[j]

                    // 如果当前节次与前一个连续，加入同一组
                    if (curr.startNode == prev.endNode + 1) {
                        currentGroup.add(curr)
                    } else {
                        // 不连续，保存当前组，开始新组
                        groups.add(currentGroup)
                        currentGroup = mutableListOf(curr)
                    }
                }
                groups.add(currentGroup)

                // 为每组创建合并后的课程
                for (group in groups) {
                    val first = group.first()
                    val last = group.last()

                    // 合并周数：取所有周数的并集
                    val allWeeks = group.flatMap { (it.startWeek..it.endWeek).toList() }
                    val minWeek = allWeeks.minOrNull() ?: first.startWeek
                    val maxWeek = allWeeks.maxOrNull() ?: first.endWeek

                    val merged = first.copy(
                        startNode = first.startNode,
                        endNode = last.endNode,
                        startWeek = minWeek,
                        endWeek = maxWeek
                    )
                    courses.add(merged)
                }
            }

            WebViewLogger.logParseDetail("JSON parsing complete: ${courses.size} courses after merge")

        } catch (e: Exception) {
            WebViewLogger.logParseDetail("[ERROR] JSON parsing failed: ${e.message}")
        }

        return courses
    }

    /**
     * 解析 infoTitle 单元格（JavaScript 渲染后）
     */
    private fun parseInfoTitleCell(cell: org.jsoup.nodes.Element, semester: String): List<CourseEntity> {
        val courses = mutableListOf<CourseEntity>()
        val title = cell.attr("title")
        if (title.isBlank()) return emptyList()

        WebViewLogger.logParseDetail("解析 infoTitle: ${title.take(80)}...")

        // title 格式：课程名称(课程代码) (教师);;;(周数,地点);实践周：[]
        val parts = title.split(";;;")

        var currentCourseInfo: String? = null
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue

            if (trimmed.contains("(") && trimmed.contains(")") && !trimmed.startsWith("(")) {
                currentCourseInfo = trimmed
            } else if (trimmed.startsWith("(") && currentCourseInfo != null) {
                val course = parseCourseAndTime(currentCourseInfo, trimmed, cell, semester)
                if (course != null) {
                    courses.add(course)
                }
            }
        }

        return courses
    }

    private fun parseCourseAndTime(courseInfo: String, timeLocation: String, cell: org.jsoup.nodes.Element, semester: String): CourseEntity? {
        // 提取课程名称和教师
        val coursePattern = """^(.+?)\([^)]+\)\s*\(([^)]*)\)""".toRegex()
        val courseMatch = coursePattern.find(courseInfo)

        val (name, teacher) = if (courseMatch != null) {
            courseMatch.groupValues[1].trim() to courseMatch.groupValues[2].trim()
        } else {
            val simplePattern = """^(.+?)\s*\(([^)]*)\)""".toRegex()
            val simpleMatch = simplePattern.find(courseInfo)
            if (simpleMatch != null) {
                simpleMatch.groupValues[1].trim() to simpleMatch.groupValues[2].trim()
            } else {
                return null
            }
        }

        // 提取周数和地点
        val weekLocationPattern = """\((\d+)-(\d+),([^)]+)\)""".toRegex()
        val weekLocationMatch = weekLocationPattern.find(timeLocation)

        val startWeek: Int
        val endWeek: Int
        val location: String

        if (weekLocationMatch != null) {
            startWeek = weekLocationMatch.groupValues[1].toIntOrNull() ?: 1
            endWeek = weekLocationMatch.groupValues[2].toIntOrNull() ?: 16
            location = weekLocationMatch.groupValues[3].trim()
        } else {
            startWeek = 1
            endWeek = 16
            location = ""
        }

        // 从单元格 ID 获取节次和星期
        val (dayOfWeek, startNode, endNode) = parseCellPosition(cell)

        return CourseEntity(
            name = name,
            teacher = teacher,
            location = location,
            dayOfWeek = dayOfWeek,
            startWeek = startWeek,
            endWeek = endWeek,
            startNode = startNode,
            endNode = endNode,
            courseType = determineCourseType(name),
            credit = 0.0,
            remark = "",
            semester = semester
        )
    }

    /**
     * 从单元格 ID 解析节次和星期
     */
    private fun parseCellPosition(cell: org.jsoup.nodes.Element): Triple<Int, Int, Int> {
        val id = cell.id()

        // ID 格式：TDXY_0，其中 X 可能与行相关，Y 与列相关
        val pattern = """TD(\d)(\d)_\d+""".toRegex()
        val match = pattern.find(id)

        if (match != null) {
            val num1 = match.groupValues[1].toIntOrNull() ?: 0
            val num2 = match.groupValues[2].toIntOrNull() ?: 0

            // 分析：TD11_0 是周一第1-2节，TD22_0 是周二第1-2节
            val dayOfWeek = num2 + 1  // 星期几 (1-7)
            val startNode = num1 * 2 + 1  // 节次 (1, 3, 5, 7, 9, 11)
            val rowspan = cell.attr("rowspan").toIntOrNull() ?: 2
            val endNode = startNode + rowspan - 1

            return Triple(dayOfWeek, startNode, endNode)
        }

        return Triple(1, 1, 2)
    }

    /**
     * 根据课程名称判断课程类型
     */
    private fun determineCourseType(name: String): String {
        return when {
            name.contains("体育") -> CourseType.PHYSICAL_EDUCATION.displayName
            name.contains("实践") || name.contains("实验") -> CourseType.PRACTICE.displayName
            name.contains("选修") -> CourseType.ELECTIVE.displayName
            name.contains("必修") -> CourseType.REQUIRED.displayName
            name.contains("概论") || name.contains("思想") || name.contains("马克思") -> CourseType.REQUIRED.displayName
            else -> CourseType.OTHER.displayName
        }
    }

    /**
     * 从首页 HTML 解析当前教学周
     *
     * HTML 格式示例:
     * <td>本周为<font color="blue">2025-2026学年第2学期的</font>第<font color="red" size="5">1</font>教学周</td>
     *
     * @param html 首页 HTML
     * @return Pair<学期字符串, 当前教学周>，如 "2025-2026-2" to 1，解析失败返回 null
     */
    fun parseCurrentWeek(html: String): Pair<String, Int>? {
        AppLogger.i("CHD_CurrentWeek", "========== [Parser] parseCurrentWeek 开始 ==========")
        AppLogger.i("CHD_CurrentWeek", "HTML 长度: ${html.length}")

        try {
            val doc = Jsoup.parse(html)

            // 查找包含"本周为"的 td 元素
            val tdElements = doc.select("td")
            AppLogger.i("CHD_CurrentWeek", "找到 ${tdElements.size} 个 td 元素")

            for ((index, td) in tdElements.withIndex()) {
                val text = td.text()
                if (text.contains("本周为") && text.contains("教学周")) {
                    AppLogger.i("CHD_CurrentWeek", "在第 $index 个 td 找到教学周信息: $text")

                    // 提取学期信息（如 "2025-2026学年第2学期"）→ 复用 companion 的 parseSemesterString
                    val semester = parseSemesterString(text)
                    if (semester != null) {
                        AppLogger.i("CHD_CurrentWeek", "学期匹配成功: $semester")
                    } else {
                        AppLogger.w("CHD_CurrentWeek", "学期匹配失败，文本: $text")
                    }

                    // 提取周次（精确匹配 "第X教学周" 格式，避免匹配 "第X学期"）
                    // [v73 fix4] 修复正则：原来 `第.*?(\d+).*?教学周` 会错误匹配 "第2学期" 的 "2"
                    // 改为 `第(\d+)\s*教学周` 精确匹配 "第4教学周" 的 "4"
                    val weekPattern = """第(\d+)\s*教学周""".toRegex()
                    val weekMatch = weekPattern.find(text)
                    val week = weekMatch?.groupValues?.get(1)?.toIntOrNull() ?: 1
                    AppLogger.i("CHD_CurrentWeek", "周次匹配结果: $week (正则: ${weekPattern.pattern}, 匹配文本: ${weekMatch?.value})")

                    if (semester != null) {
                        AppLogger.i("CHD_CurrentWeek", "========== [Parser] parseCurrentWeek 成功: 学期=$semester, 周次=$week ==========")
                        return semester to week
                    }
                }
            }

            AppLogger.w("CHD_CurrentWeek", "未找到当前教学周信息")
            AppLogger.i("CHD_CurrentWeek", "========== [Parser] parseCurrentWeek 失败 ==========")
            return null
        } catch (e: Exception) {
            AppLogger.e("CHD_CurrentWeek", "解析当前教学周异常: ${e.message}", e)
            AppLogger.i("CHD_CurrentWeek", "========== [Parser] parseCurrentWeek 异常 ==========")
            return null
        }
    }
}
