package com.example.course_schedule_for_chd_v002.data.remote.parser

import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import org.jsoup.Jsoup
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * [v211] 长安大学教务考试安排表解析器（基于 2026-12-28 真机探测样本实测结构）。
 *
 * 真实样本来源：`GET /eams/stdExamTable!examTable.action?examBatch.id=0`
 * 表格：`<table class="gridtable">`，9 列表头：
 * `课程序号 | 课程名称 | 考试类别 | 考试日期 | 考试安排 | 考试地点 | 考场座位号 | 考试情况 | 其它说明`
 * - 未排考行：`时间未安排` / `地点未安排` → 自动跳过（返回数量另记 `unscheduledCount`）。
 * - 时间范围格式：`14:30~16:30`（兼容 `~`、`～`、`-`、`–`）。
 * - 教室前缀：去掉 `*`、`#` 等教务内部符号（如 `*WT1203` → `WT1203`）。
 */
object EamsExamParser {

    data class ParseResult(
        val exams: List<Exam>,
        val unscheduledCount: Int,
        val totalRows: Int
    )

    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    private val TIME_RANGE_REGEX = Regex("""(\d{1,2}:\d{2})\s*[~～\-–]\s*(\d{1,2}:\d{2})""")

    fun parse(html: String, semester: String = ""): ParseResult {
        if (html.isBlank()) return ParseResult(emptyList(), 0, 0)
        val doc = Jsoup.parse(html)
        val table = doc.select("table.gridtable").firstOrNull { t ->
            val header = t.select("tr").firstOrNull()?.text().orEmpty()
            header.contains("课程名称") && header.contains("考试日期")
        } ?: doc.select("table").firstOrNull { t ->
            val header = t.select("tr").firstOrNull()?.text().orEmpty()
            header.contains("课程名称") && header.contains("考试日期")
        } ?: return ParseResult(emptyList(), 0, 0)

        val allRows = table.select("tr")
        if (allRows.size <= 1) return ParseResult(emptyList(), 0, 0)

        val headerCells = allRows.firstOrNull()?.select("th, td")?.map { it.text().trim() }.orEmpty()
        val colCode = indexOfHeader(headerCells, "课程序号")
        val colName = indexOfHeader(headerCells, "课程名称").takeIf { it >= 0 } ?: 1
        val colType = indexOfHeader(headerCells, "考试类别")
        val colDate = indexOfHeader(headerCells, "考试日期")
        val colTime = indexOfHeader(headerCells, "考试安排")
        val colLocation = indexOfHeader(headerCells, "考试地点")
        val colSeat = indexOfHeader(headerCells, "考场座位号")
        val colStatus = indexOfHeader(headerCells, "考试情况")
        val colNote = indexOfHeader(headerCells, "其它说明")

        val exams = mutableListOf<Exam>()
        var unscheduled = 0
        var totalRows = 0

        for (row in allRows.drop(1)) {
            val cells = row.select("td").map { it.text().trim() }
            if (cells.isEmpty()) continue
            totalRows++

            val courseName = cells.getOrNull(colName).orEmpty()
            if (courseName.isBlank()) continue

            val rawDate = cells.getOrNull(colDate).orEmpty()
            val rawTime = cells.getOrNull(colTime).orEmpty()
            if (rawDate.isBlank() || rawDate.contains("未安排") || rawTime.contains("未安排")) {
                unscheduled++
                continue
            }

            val date = runCatching { LocalDate.parse(rawDate, DATE_FMT) }.getOrNull() ?: run {
                unscheduled++
                continue
            }
            val (startTime, endTime) = parseTimeRange(rawTime) ?: run {
                unscheduled++
                continue
            }

            val examType = cells.getOrNull(colType).orEmpty()
            val rawLoc = cells.getOrNull(colLocation).orEmpty()
            val location = cleanLocation(rawLoc)
            val rawSeat = cells.getOrNull(colSeat).orEmpty()
            val seat = if (rawSeat.contains("未安排")) "" else rawSeat
            val status = cells.getOrNull(colStatus).orEmpty()
            val extraNote = cells.getOrNull(colNote).orEmpty()
            val note = buildList {
                if (status.isNotBlank() && status != "正常") add("情况：$status")
                if (extraNote.isNotBlank()) add(extraNote)
            }.joinToString("；")

            val codeOrName = cells.getOrNull(colCode)?.takeIf { it.isNotBlank() } ?: courseName
            val id = buildStableId(codeOrName, examType, date, startTime)

            exams.add(
                Exam(
                    id = id,
                    courseName = courseName,
                    examDate = date,
                    startTime = startTime,
                    endTime = endTime,
                    location = location,
                    seatNumber = seat,
                    examType = examType,
                    semester = semester,
                    note = note,
                    source = Exam.SOURCE_EAMS
                )
            )
        }

        return ParseResult(
            exams = exams.distinctBy { it.id }.sortedWith(compareBy({ it.examDate }, { it.startTime }, { it.courseName })),
            unscheduledCount = unscheduled,
            totalRows = totalRows
        )
    }

    /** 是否为统一认证登录页（用于决定是否触发静默重登重试） */
    fun looksLikeLoginPage(html: String): Boolean =
        EamsApi.CAS_LOGIN_PAGE_MARKERS.any { html.contains(it) }

    internal fun parseTimeRange(raw: String): Pair<LocalTime, LocalTime>? {
        val m = TIME_RANGE_REGEX.find(raw) ?: return null
        val start = parseTime(m.groupValues[1]) ?: return null
        val end = parseTime(m.groupValues[2]) ?: return null
        if (!end.isAfter(start)) return null
        return start to end
    }

    private fun parseTime(raw: String): LocalTime? {
        val parts = raw.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return runCatching { LocalTime.of(h, m) }.getOrNull()
    }

    private fun cleanLocation(raw: String): String {
        if (raw.isBlank() || raw.contains("未安排")) return ""
        return raw.trim().trimStart('*', '#').trim()
    }

    private fun indexOfHeader(headers: List<String>, keyword: String): Int =
        headers.indexOfFirst { it.contains(keyword) }

    internal fun buildStableId(codeOrName: String, examType: String, date: LocalDate, startTime: LocalTime): String {
        val raw = "${codeOrName.trim()}|${examType.trim()}|$date|$startTime"
        val hash = raw.hashCode().toUInt().toString(16)
        return "eams_${date}_${startTime.hour.toString().padStart(2, '0')}${startTime.minute.toString().padStart(2, '0')}_$hash"
    }
}
