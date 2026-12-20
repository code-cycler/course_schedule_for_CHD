package com.example.course_schedule_for_chd_v002.util

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 课表数据缓存（解析失败缓存）
 *
 * 课表直读取到课表数据之后、解析之前存进来，所以解析成功和失败都有一份。读它的只有两处：
 * - 错误报告：解析失败时把它打码后收录（[ReportGenerator]）
 * - 课程数据导出：把它打码后打进 ZIP（[CourseDataExporter]）
 * 每学期保留最新一份，覆盖写入。
 *
 * 原文不脱敏，只存在应用私有目录里。带出应用之前一律先过 [TableDataMasker]。
 *
 * [v170] 改口径（构建层 S2 收尾第 3 条）：以前存的是整页源码，现在存只读脚本读出的课表数据原文。
 * 旧版本的整页源码缓存在 html_cache 目录里，含姓名、学号，新版本不再读它，初始化时整个删掉。
 *
 * 存储位置: filesDir/table_cache/{semester}.json
 * 元数据: filesDir/table_cache/{semester}.meta
 */
object HtmlCache {

    private const val TAG = "HtmlCache"
    private const val CACHE_DIR = "table_cache"

    /** [v170] 旧版缓存目录（整页源码）。只为清理而留，不再读写 */
    internal const val LEGACY_CACHE_DIR = "html_cache"

    private const val MAX_DATA_SIZE = 500 * 1024 // 500KB

    private var filesDir: File? = null
    private var isInitialized: Boolean = false

    /**
     * 初始化，传入 Application context
     * 应在 CourseRepositoryImpl 首次使用前调用
     */
    fun init(context: Context) {
        init(context.filesDir)
    }

    /**
     * [v170] 按目录初始化。目录与安卓的 Context 分开给，单测用临时目录
     */
    internal fun init(dir: File) {
        if (isInitialized) {
            Log.d(TAG, "HtmlCache 已经初始化，跳过")
            return
        }
        filesDir = dir
        isInitialized = true
        deleteLegacyCache(dir)
        Log.d(TAG, "HtmlCache 初始化完成, filesDir=${dir.absolutePath}")
        AppLogger.d("ScheduleViewModel", "[HtmlCache] 初始化完成, filesDir=${dir.absolutePath}")
    }

    /** [v170] 单测里换目录之前先清掉初始化状态 */
    internal fun reset() {
        filesDir = null
        isInitialized = false
    }

    /**
     * [v170] 删掉旧版本留下的整页源码缓存。只删这一个目录。
     * 没删干净也只记日志，下次启动再试
     */
    private fun deleteLegacyCache(dir: File) {
        val legacy = File(dir, LEGACY_CACHE_DIR)
        if (!legacy.exists()) return
        if (legacy.deleteRecursively()) {
            AppLogger.i(TAG, "[HtmlCache] 旧版的整页源码缓存已清理")
        } else {
            AppLogger.e(TAG, "[HtmlCache] 旧版的整页源码缓存没删干净，下次启动再试")
        }
    }

    /**
     * 保存课表数据原文
     *
     * @param semester 学期标识（如 "2025-2026-2"）
     * @param tableData 只读脚本读出的课表数据（JSON 原文），不脱敏
     */
    fun save(semester: String, tableData: String) {
        if (!isInitialized) {
            Log.w(TAG, "HtmlCache 未初始化，跳过保存")
            AppLogger.e("ScheduleViewModel", "[HtmlCache] save() 失败: 未初始化! semester=$semester, 长度=${tableData.length}")
            return
        }

        AppLogger.d("ScheduleViewModel", "[HtmlCache] save() 开始: semester=$semester, 长度=${tableData.length}")

        val dir = File(filesDir, CACHE_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }

        try {
            // 保存课表数据（超长截断）
            val dataFile = File(dir, "${semester}.json")
            val content = if (tableData.length > MAX_DATA_SIZE) {
                Log.w(TAG, "课表数据超过 ${MAX_DATA_SIZE / 1024}KB，截断保存")
                tableData.substring(0, MAX_DATA_SIZE)
            } else {
                tableData
            }
            dataFile.writeText(content)

            // 保存元数据
            val metaFile = File(dir, "${semester}.meta")
            val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            metaFile.writeText(buildString {
                appendLine("timestamp=${dateFormat.format(Date())}")
                appendLine("originalLength=${tableData.length}")
                appendLine("savedLength=${content.length}")
                appendLine("truncated=${tableData.length > MAX_DATA_SIZE}")
            })

            Log.d(TAG, "课表数据已缓存: semester=$semester, 长度=${tableData.length}")
            AppLogger.d("ScheduleViewModel", "[HtmlCache] save() 成功: semester=$semester, 长度=${tableData.length}, 文件=${dataFile.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "缓存课表数据失败", e)
        }
    }

    /**
     * 读取缓存的课表数据原文
     *
     * @param semester 学期标识
     * @return 课表数据（JSON 原文），不存在返回 null
     */
    fun getTableData(semester: String): String? {
        if (!isInitialized) return null

        val dir = File(filesDir, CACHE_DIR)
        val file = File(dir, "${semester}.json")
        return if (file.exists()) {
            try {
                file.readText()
            } catch (e: Exception) {
                Log.e(TAG, "读取缓存的课表数据失败", e)
                null
            }
        } else {
            null
        }
    }

    /**
     * 读取缓存元数据
     *
     * @param semester 学期标识
     * @return 元数据 Map，不存在返回 null
     */
    fun getMeta(semester: String): Map<String, String>? {
        if (!isInitialized) return null

        val dir = File(filesDir, CACHE_DIR)
        val file = File(dir, "${semester}.meta")
        return if (file.exists()) {
            try {
                file.readLines()
                    .filter { it.contains("=") }
                    .associate {
                        val parts = it.split("=", limit = 2)
                        parts[0] to parts.getOrElse(1) { "" }
                    }
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
    }

    /**
     * 检查是否存在缓存
     */
    fun hasTableData(semester: String): Boolean {
        if (!isInitialized) {
            AppLogger.d("ScheduleViewModel", "[HtmlCache] hasTableData() 返回 false: 未初始化")
            return false
        }
        val dir = File(filesDir, CACHE_DIR)
        val exists = File(dir, "${semester}.json").exists()
        AppLogger.d("ScheduleViewModel", "[HtmlCache] hasTableData($semester) = $exists")
        return exists
    }

    /**
     * 获取缓存的课表数据的大小（字节）
     */
    fun getTableDataSize(semester: String): Long {
        if (!isInitialized) return 0L
        val dir = File(filesDir, CACHE_DIR)
        val file = File(dir, "${semester}.json")
        return if (file.exists()) file.length() else 0L
    }

    /**
     * 清理指定学期的缓存
     */
    fun delete(semester: String) {
        if (!isInitialized) return

        val dir = File(filesDir, CACHE_DIR)
        File(dir, "${semester}.json").delete()
        File(dir, "${semester}.meta").delete()
        Log.d(TAG, "已清理缓存: $semester")
    }

    /**
     * 清理所有缓存
     */
    fun deleteAll() {
        if (!isInitialized) return

        val dir = File(filesDir, CACHE_DIR)
        dir.listFiles()?.forEach { it.delete() }
        Log.d(TAG, "已清理所有课表数据缓存")
    }
}
