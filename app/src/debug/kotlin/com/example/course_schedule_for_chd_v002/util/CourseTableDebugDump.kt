package com.example.course_schedule_for_chd_v002.util

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [v164] 课表直读的诊断输出（这一份是调试包）。正式包那份是同名空实现，见 release 源集。
 *
 * 登录页同步课表后，把只读脚本读出的课表数据 JSON 与整页源码成对写进应用私有目录 `debug_dump/`，
 * 供 AI 用 adb 取样（构建层 S1 甲第 5 条）。两者用同一个时间戳配对。
 *
 * 源码和课表数据里有个人信息：只进私有目录，不进日志，也不在应用日志的导出范围里。
 * 目录里最多留最近 [KEEP_PAIRS] 对，多出的删掉。
 */
object CourseTableDebugDump {

    private const val TAG = "CourseTableDebugDump"

    /** 目录名，在应用私有目录（files）下 */
    const val DIR_NAME = "debug_dump"

    /** 最多留几对 */
    const val KEEP_PAIRS = 3

    /** 课表数据文件的后缀 */
    internal const val TABLE_SUFFIX = ".table.json"

    /** 整页源码文件的后缀 */
    internal const val PAGE_SUFFIX = ".page.html"

    /**
     * 写一对文件。在后台线程做，不占界面线程；写失败只记异常类名
     *
     * @param context 用来取应用私有目录
     * @param tableJson 只读脚本读出的课表数据
     * @param pageHtml 课表页的整页源码
     */
    fun save(context: Context, tableJson: String, pageHtml: String) {
        val dir = File(context.filesDir, DIR_NAME)
        Thread({
            runCatching { saveToDir(dir, tableJson, pageHtml, System.currentTimeMillis()) }
                .onSuccess { AppLogger.i(TAG, "课表诊断输出已写入私有目录，现有 $it 对") }
                .onFailure { AppLogger.w(TAG, "课表诊断输出写失败：${it.javaClass.simpleName}") }
        }, "CourseTableDebugDump").start()
    }

    /**
     * 往指定目录写一对文件，再清理旧的
     *
     * @param dir 目标目录，不存在就建
     * @param nowMillis 用来起文件名里的时间戳
     * @return 清理后目录里的对数
     */
    internal fun saveToDir(dir: File, tableJson: String, pageHtml: String, nowMillis: Long): Int {
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(nowMillis))
        // 先写临时文件再改名，免得取样时读到写了一半的文件
        writeAtomically(File(dir, stamp + TABLE_SUFFIX), tableJson)
        writeAtomically(File(dir, stamp + PAGE_SUFFIX), pageHtml)
        return prune(dir)
    }

    /** 只留最近 [keep] 对。没配对的半个文件和临时文件一并删掉 */
    internal fun prune(dir: File, keep: Int = KEEP_PAIRS): Int {
        val tables = dir.listFiles { f -> f.isFile && f.name.endsWith(TABLE_SUFFIX) }
            ?.map { it.name.removeSuffix(TABLE_SUFFIX) }
            ?.toSet()
            .orEmpty()
        val pages = dir.listFiles { f -> f.isFile && f.name.endsWith(PAGE_SUFFIX) }
            ?.map { it.name.removeSuffix(PAGE_SUFFIX) }
            ?.toSet()
            .orEmpty()
        val stems = (tables intersect pages).sortedDescending()
        val keepStems = stems.take(keep).toSet()

        dir.listFiles { f -> f.isFile }?.forEach { file ->
            val name = file.name
            val stem = when {
                name.endsWith(TABLE_SUFFIX) -> name.removeSuffix(TABLE_SUFFIX)
                name.endsWith(PAGE_SUFFIX) -> name.removeSuffix(PAGE_SUFFIX)
                else -> null
            }
            val isPairFile = stem != null && stem in keepStems
            if (!isPairFile) {
                file.delete()
            }
        }
        return minOf(stems.size, keep)
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            // 改名不成就直接写目标文件，再删临时文件
            target.writeText(text)
            tmp.delete()
        }
    }
}
