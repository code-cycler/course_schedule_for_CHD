package com.example.course_schedule_for_chd_v002.data.local.exam

import com.example.course_schedule_for_chd_v002.domain.model.Exam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * [v210] 考试信息私有 JSON 文件存储（零 Room 迁移，纯 Kotlin 序列化可直接在 JVM 单测）。
 *
 * 使用「写临时文件再原子改名」避免写入中途断电/崩溃破坏原数据。
 */
class ExamStore(
    private val file: File
) {
    private val mutex = Mutex()
    private val _examsFlow = MutableStateFlow<List<Exam>>(emptyList())
    val examsFlow: StateFlow<List<Exam>> = _examsFlow.asStateFlow()

    @Volatile
    private var loaded = false

    suspend fun getAll(): List<Exam> = mutex.withLock {
        ensureLoadedLocked()
        _examsFlow.value
    }

    suspend fun upsert(exam: Exam): List<Exam> = mutex.withLock {
        ensureLoadedLocked()
        val updated = (_examsFlow.value.filterNot { it.id == exam.id } + exam).sortedExams()
        writeLocked(updated)
        updated
    }

    suspend fun deleteById(id: String): List<Exam> = mutex.withLock {
        ensureLoadedLocked()
        val updated = _examsFlow.value.filterNot { it.id == id }.sortedExams()
        writeLocked(updated)
        updated
    }

    suspend fun replaceAll(exams: List<Exam>): List<Exam> = mutex.withLock {
        val sorted = exams.sortedExams()
        writeLocked(sorted)
        loaded = true
        sorted
    }

    /**
     * [v211] 合并从教务抓回的考试：
     * 用新的 `source == "eams"` 记录替换旧的教务考试，同时完整保留用户手动添加的 `source == "manual"` 考试。
     */
    suspend fun mergeEamsExams(eamsExams: List<Exam>): List<Exam> = mutex.withLock {
        ensureLoadedLocked()
        val manuals = _examsFlow.value.filter { it.source != Exam.SOURCE_EAMS }
        val updated = (manuals + eamsExams).sortedExams()
        writeLocked(updated)
        updated
    }

    suspend fun clear(): List<Exam> = replaceAll(emptyList())

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        val items = withContext(Dispatchers.IO) {
            if (!file.exists()) emptyList()
            else runCatching { decodeExams(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
        }.sortedExams()
        _examsFlow.value = items
        loaded = true
    }

    private suspend fun writeLocked(exams: List<Exam>) {
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(encodeExams(exams), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.writeText(encodeExams(exams), Charsets.UTF_8)
                temp.delete()
            }
        }
        _examsFlow.value = exams
    }

    private fun List<Exam>.sortedExams(): List<Exam> =
        sortedWith(compareBy({ it.examDate }, { it.startTime }, { it.courseName }))

    companion object {
        const val DIR_NAME = "exams"
        const val FILE_NAME = "exams_v1.json"

        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        fun encodeExams(exams: List<Exam>): String {
            if (exams.isEmpty()) return "[]"
            val items = exams.joinToString(",") { exam ->
                buildString {
                    append("{")
                    append(""""id":"${esc(exam.id)}",""")
                    append(""""courseName":"${esc(exam.courseName)}",""")
                    append(""""examDate":"${exam.examDate.format(DATE_FMT)}",""")
                    append(""""startTime":"${exam.startTime.format(TIME_FMT)}",""")
                    append(""""endTime":"${exam.endTime.format(TIME_FMT)}",""")
                    append(""""location":"${esc(exam.location)}",""")
                    append(""""seatNumber":"${esc(exam.seatNumber)}",""")
                    append(""""examType":"${esc(exam.examType)}",""")
                    append(""""semester":"${esc(exam.semester)}",""")
                    append(""""note":"${esc(exam.note)}",""")
                    append(""""source":"${esc(exam.source)}"""")
                    append("}")
                }
            }
            return "[$items]"
        }

        fun decodeExams(json: String): List<Exam> {
            val trimmed = json.trim()
            if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) return emptyList()
            val body = trimmed.substring(1, trimmed.length - 1).trim()
            if (body.isEmpty()) return emptyList()
            return splitObjects(body).mapNotNull { obj -> decodeSingleExam(obj) }
        }

        private fun decodeSingleExam(obj: String): Exam? {
            val courseName = extractString(obj, "courseName")?.takeIf { it.isNotBlank() } ?: return null
            val dateStr = extractString(obj, "examDate") ?: return null
            val startStr = extractString(obj, "startTime") ?: return null
            val endStr = extractString(obj, "endTime") ?: return null
            val date = runCatching { LocalDate.parse(dateStr, DATE_FMT) }.getOrNull() ?: return null
            val start = runCatching { LocalTime.parse(startStr, TIME_FMT) }.getOrNull() ?: return null
            val end = runCatching { LocalTime.parse(endStr, TIME_FMT) }.getOrNull() ?: return null
            return Exam(
                id = extractString(obj, "id")?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString(),
                courseName = courseName,
                examDate = date,
                startTime = start,
                endTime = end,
                location = extractString(obj, "location").orEmpty(),
                seatNumber = extractString(obj, "seatNumber").orEmpty(),
                examType = extractString(obj, "examType").orEmpty(),
                semester = extractString(obj, "semester").orEmpty(),
                note = extractString(obj, "note").orEmpty(),
                source = extractString(obj, "source")?.takeIf { it.isNotBlank() } ?: Exam.SOURCE_MANUAL
            )
        }

        private fun splitObjects(content: String): List<String> {
            val result = mutableListOf<String>()
            var inString = false
            var escaped = false
            var depth = 0
            var start = -1
            for (i in content.indices) {
                val c = content[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (c == '\\' && inString) {
                    escaped = true
                    continue
                }
                if (c == '"') {
                    inString = !inString
                    continue
                }
                if (inString) continue
                when (c) {
                    '{' -> {
                        if (depth == 0) start = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && start != -1) {
                            result.add(content.substring(start, i + 1))
                            start = -1
                        }
                    }
                }
            }
            return result
        }

        private fun extractString(obj: String, key: String): String? {
            val pattern = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
            val match = pattern.find(obj) ?: return null
            return unesc(match.groupValues[1])
        }

        private fun esc(value: String): String = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")

        private fun unesc(value: String): String = buildString(value.length) {
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (val next = value[i + 1]) {
                        '\\' -> append('\\')
                        '"' -> append('"')
                        'n' -> append('\n')
                        'r' -> append('\r')
                        't' -> append('\t')
                        else -> append(next)
                    }
                    i += 2
                } else {
                    append(c)
                    i++
                }
            }
        }
    }
}
