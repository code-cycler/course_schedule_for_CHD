package com.example.course_schedule_for_chd_v002.util

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import com.example.course_schedule_for_chd_v002.domain.model.Course
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 课程数据导出工具类 [v120]
 *
 * 把指定学期的课程数据打包成 ZIP，供用户备份/分享/远程排障：
 * - courses_<semester>.json          识别后课程数据（全字段，含 remark/weeksBitmap，可用 JsonUtils 导回）
 * - course_table_<semester>.json     课表数据，即解析器的输入（课程名与教师名已替换为占位符）
 * - course_table_<semester>.meta.txt 缓存元数据（读取时间/原始长度/是否截断）
 * - README.txt                       导出信息与字段说明
 *
 * 存储位置：优先公共下载目录 Download/CHD课程表/，回退应用外部私有目录 exports/。
 * 注意：ZIP 内的 courses JSON 未脱敏，含课程名、教师名、教室，仅限自行保管或主动分享。
 *
 * [v170] 改口径（构建层 S2 收尾第 3 条）：ZIP 里不再带整页源码，改带课表数据。
 * 缓存里的课表数据原文不出应用私有目录，带出之前先过 [TableDataMasker]
 */
object CourseDataExporter {

    private const val TAG = "CourseDataExporter"
    private const val FILE_PREFIX = "chd_course_data"
    private const val EXPORT_DIR_NAME = "CHD课程表"

    /** ZIP 里课表数据的文件名前缀，后接学期 */
    internal const val TABLE_FILE_PREFIX = "course_table_"

    /**
     * 导出结果
     */
    data class ExportResult(
        val success: Boolean,
        val file: File? = null,
        val error: String? = null,
        val semester: String = "",
        val courseCount: Int = 0,
        /** [v170] ZIP 里带了打码后的课表数据。有缓存但结构不认识时不带，这里是 false */
        val hasTableData: Boolean = false,
        val fileSize: Long = 0
    ) {
        val formattedSize: String
            get() = when {
                fileSize < 1024 -> "$fileSize B"
                fileSize < 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f KB", fileSize / 1024.0)
                else -> String.format(Locale.getDefault(), "%.1f MB", fileSize / (1024.0 * 1024.0))
            }
    }

    /**
     * 导出指定学期的课程数据（识别后 JSON + 课表数据 + 元数据 + README）为 ZIP
     *
     * @param context Context
     * @param semester 学期标识（如 "2026-2027-1"）
     * @param courses 已识别入库的课程列表（当前学期）
     */
    suspend fun exportCourseData(
        context: Context,
        semester: String,
        courses: List<Course>
    ): ExportResult {
        return try {
            Log.i(TAG, "开始导出课程数据: semester=$semester, 课程数=${courses.size}")

            if (courses.isEmpty()) {
                return ExportResult(
                    success = false,
                    error = "当前学期没有课程数据，请先同步课表",
                    semester = semester
                )
            }

            // [v170] 缓存里是课表数据原文，带出之前先打码。结构不认识的原文不带出去
            val cachedTableData = HtmlCache.getTableData(semester)
            val tableMeta = HtmlCache.getMeta(semester)
            val maskedTableData = cachedTableData?.let(TableDataMasker::mask)

            val coursesJson = JsonUtils.exportCoursesToJson(courses)
            val readme = buildReadme(context, semester, courses.size, cachedTableData != null, maskedTableData != null, tableMeta)

            val file = getExportFile(context, semester)
            file.parentFile?.mkdirs()

            ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
                fun writeEntry(name: String, content: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }

                writeEntry("courses_$semester.json", coursesJson)

                if (maskedTableData != null) {
                    writeEntry("${TABLE_FILE_PREFIX}$semester.json", maskedTableData)

                    val metaText = tableMeta?.entries
                        ?.joinToString("\n") { "${it.key}=${it.value}" }
                        .orEmpty()
                    if (metaText.isNotBlank()) {
                        writeEntry("${TABLE_FILE_PREFIX}$semester.meta.txt", metaText)
                    }
                }

                writeEntry("README.txt", readme)
            }

            val fileSize = file.length()
            Log.i(
                TAG,
                "课程数据导出成功: ${file.absolutePath}, 大小=$fileSize, 课程数=${courses.size}, 含课表数据=${maskedTableData != null}"
            )

            ExportResult(
                success = true,
                file = file,
                semester = semester,
                courseCount = courses.size,
                hasTableData = maskedTableData != null,
                fileSize = fileSize
            )
        } catch (e: Exception) {
            Log.e(TAG, "导出课程数据失败", e)
            ExportResult(
                success = false,
                error = "导出失败: ${e.message}",
                semester = semester
            )
        }
    }

    /**
     * 构建 README 内容（导出信息 + 字段/位图语义说明）
     *
     * @param hasCachedTableData 本学期有课表数据缓存
     * @param includesTableData ZIP 里带了打码后的课表数据（有缓存，且结构认识）
     */
    private fun buildReadme(
        context: Context,
        semester: String,
        courseCount: Int,
        hasCachedTableData: Boolean,
        includesTableData: Boolean,
        tableMeta: Map<String, String>?
    ): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        var versionName = "未知"
        var versionCode = 0L
        try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            versionName = packageInfo.versionName ?: "未知"
            versionCode = packageInfo.longVersionCode
        } catch (_: Exception) {
        }
        val deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"
        val tableFile = "${TABLE_FILE_PREFIX}$semester.json"

        return buildString {
            appendLine("========================================")
            appendLine("CHD 课程表 - 课程数据导出")
            appendLine("导出时间: ${dateFormat.format(Date())}")
            appendLine("应用版本: $versionName ($versionCode)")
            appendLine("设备: $deviceInfo")
            appendLine("学期: $semester")
            appendLine("课程数: $courseCount")
            appendLine("========================================")
            appendLine()
            appendLine("## 文件说明")
            appendLine("- courses_$semester.json: 识别后的课程数据（App 解析教务系统并入库的结果）")
            when {
                includesTableData -> {
                    val metaText = tableMeta?.let {
                        "（读取时间: ${it["timestamp"] ?: "?"}, 原始长度: ${it["originalLength"] ?: "?"} 字符）"
                    }.orEmpty()
                    appendLine("- $tableFile: 课表数据，即解析器的输入$metaText")
                    appendLine("- ${TABLE_FILE_PREFIX}$semester.meta.txt: 课表数据的缓存元数据")
                }
                // 课表数据超过 500KB 时缓存会截断，截断后结构不完整，打码器读不了
                tableMeta?.get("truncated") == "true" -> appendLine("- $tableFile: 未收录（课表数据超过 500KB，缓存时被截断，结构不完整）")
                hasCachedTableData -> appendLine("- $tableFile: 未收录（缓存里的课表数据不是预期的结构，找不到课程名与教师名所在的字段）")
                else -> appendLine("- $tableFile: 缺失（本学期没有缓存的课表数据，重新同步课表后再导出即可包含）")
            }
            appendLine()
            appendLine("## courses JSON 字段说明")
            appendLine("- dayOfWeek: 1=周一 ... 7=周日")
            appendLine("- startWeek/endWeek: 起止教学周；startNode/endNode: 起止节次")
            appendLine("- remark: 备注串。weeksBitmap: 后跟 53 位 0/1 位图，bitmap[i] = 第 i 周（i=0 为预备周），'1' 表示该周有课；")
            appendLine("  单双周标记（单/双）与「多班合并」标记以分号分隔")
            appendLine("- source: 课程来源（student=学生课表，class=班级课表，both=两张表都有；导入旧文件缺此字段时按 student）")
            appendLine("- 该 JSON 可通过 App 的导入功能（importScheduleFromJson）恢复课程")
            appendLine()
            appendLine("## 课表数据 JSON 字段说明")
            appendLine("- unitCount: 每天节数；total: 总格数")
            appendLine("- cells[]: 每格每条安排。index 是格子下标，= (星期 − 1) × 每天节数 + (节次 − 1)")
            appendLine("- courseName、teacherName: 已替换为占位符 COURSE_n / TEACHER_n，同名的占位符相同")
            appendLine("- roomName: 教室；vaildWeeks: 有效周位图，0/1 串，下标即周次（i=0 为预备周），与上面 weeksBitmap 的口径相同")
            appendLine()
            appendLine("## 隐私提示")
            appendLine("- $tableFile: 课表数据只含上面列出的字段，课程名与教师名已替换为占位符。")
            appendLine("- courses_$semester.json 未脱敏，含课程名、教师名、教室，请自行妥善保管。")
        }
    }

    /**
     * 获取导出文件路径
     *
     * 优先使用公共下载目录 Download/CHD课程表/，失败回退应用外部私有目录 exports/
     */
    private fun getExportFile(context: Context, semester: String): File {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val fileName = "${FILE_PREFIX}_${semester}_$timestamp.zip"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                )
                val exportDir = File(downloadsDir, EXPORT_DIR_NAME)
                if (exportDir.exists() || exportDir.mkdirs()) {
                    return File(exportDir, fileName)
                }
            } catch (e: Exception) {
                Log.e(TAG, "创建公共导出目录失败", e)
            }
        }

        val privateDir = File(context.getExternalFilesDir(null), "exports")
        privateDir.mkdirs()
        return File(privateDir, fileName)
    }

    /**
     * 创建分享课程数据 ZIP 的 Intent
     */
    fun shareCourseDataFile(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )

        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "CHD课程表课程数据")
            putExtra(Intent.EXTRA_TEXT, "请查看附件中的课程数据 ZIP（含识别后 JSON 与课表数据）")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
