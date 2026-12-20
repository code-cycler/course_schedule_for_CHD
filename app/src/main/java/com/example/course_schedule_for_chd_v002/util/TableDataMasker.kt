package com.example.course_schedule_for_chd_v002.util

import org.json.JSONException
import org.json.JSONObject

/**
 * 课表数据打码 [v170]（构建层 S2 收尾第 3 条；打码范围由人在开工面板选定）
 *
 * 缓存里的课表数据是只读脚本读出的原文：每格每条安排的课程名、教师、教室、周位图。
 * 它带出应用之前（课程数据导出、错误报告）先在这里把课程名与教师名换成占位符：
 * - 课程名换成 COURSE_1、COURSE_2 …，教师名换成 TEACHER_1、TEACHER_2 …。
 *   按第一次出现的先后编号，同名的占位符相同。
 * - 教室、周位图、格子下标、每天节数、总格数原样。
 * - 只输出上面这几个已知字段，别的字段一律不带出去。
 * - 空的课程名、教师名保持为空。
 *
 * 输入不是只读脚本输出的那种结构（读不懂的 JSON、没有 cells 数组）时返回 null。
 * 这时不知道哪些字段是人名，调用方不得输出原文。
 *
 * 字段的读法与解析器 [com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser.readTable] 相同，
 * 打码后的数据就是解析器看到的数据，只是名字换了。
 */
object TableDataMasker {

    private const val COURSE_PREFIX = "COURSE_"
    private const val TEACHER_PREFIX = "TEACHER_"

    /**
     * @param raw 缓存里的课表数据原文
     * @return 打码后的课表数据（紧凑的 JSON 文本，字段顺序固定）；结构不认识时返回 null
     */
    fun mask(raw: String): String? {
        val root = try {
            JSONObject(raw)
        } catch (e: JSONException) {
            return null
        }
        val cells = root.optJSONArray("cells") ?: return null

        val courseIds = LinkedHashMap<String, String>()
        val teacherIds = LinkedHashMap<String, String>()

        val out = StringBuilder()
        out.append('{')
        var firstField = true
        for (key in listOf("unitCount", "total")) {
            val line = numberField(root, key) ?: continue
            if (!firstField) out.append(',')
            out.append(line)
            firstField = false
        }
        if (!firstField) out.append(',')
        out.append("\"cells\":[")
        var firstCell = true
        for (i in 0 until cells.length()) {
            if (!firstCell) out.append(',')
            firstCell = false
            val cell = cells.optJSONObject(i)
            if (cell == null) {
                // 解析器会跳过这种格子。这里留一个 null，格子的位置才对得上
                out.append("null")
                continue
            }
            out.append("{\"index\":").append(cell.optInt("index", -1))
            out.append(",\"courseName\":").append(JSONObject.quote(placeholder(courseIds, COURSE_PREFIX, cell.optString("courseName", ""))))
            out.append(",\"teacherName\":").append(JSONObject.quote(placeholder(teacherIds, TEACHER_PREFIX, cell.optString("teacherName", ""))))
            out.append(",\"roomName\":").append(JSONObject.quote(cell.optString("roomName", "")))
            out.append(",\"vaildWeeks\":").append(JSONObject.quote(cell.optString("vaildWeeks", "")))
            out.append('}')
        }
        out.append("]}")
        return out.toString()
    }

    /** 空的保持为空；其余按第一次出现的先后编号 */
    private fun placeholder(ids: MutableMap<String, String>, prefix: String, name: String): String {
        if (name.isEmpty()) return ""
        return ids.getOrPut(name) { "$prefix${ids.size + 1}" }
    }

    /**
     * 每天节数与总格数：是数字或 null 就原样输出，别的类型不带出去
     *
     * @return 形如 `"unitCount":11` 的一段；这个字段不该输出时返回 null
     */
    private fun numberField(root: JSONObject, key: String): String? {
        val value = root.opt(key) ?: return null
        return if (value == JSONObject.NULL) "\"$key\":null" else (value as? Number)?.let { "\"$key\":$it" }
    }
}
