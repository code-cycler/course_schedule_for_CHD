package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.repository.ReloginOutcome
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginCoordinator
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * [v210] 教务考试页面只读真机探测器（按用户拍板：先探测拿到真实结构，再写解析器）。
 *
 * 只做只读 GET 请求；若登录过期则交静默重登重试一次。
 * 日志仅输出状态码、长度、路径与标签结构摘要，严禁记录 Cookie、学号、账号密码或页面原文。
 * 完整 HTML 仅落盘在应用私有目录 `exam_probe/` 供用户自行查看或导出排查。
 */
class ExamPageProbe(
    private val client: OkHttpClient,
    private val cookieManager: CookieManager,
    private val reloginCoordinator: SilentReloginCoordinator,
    private val outputDir: File
) {

    data class ProbeStep(
        val label: String,
        val path: String,
        val httpCode: Int?,
        val finalPath: String,
        val htmlLength: Int,
        val title: String,
        val looksLikeLoginPage: Boolean,
        val formActions: List<String>,
        val selectSummary: List<String>,
        val examLinks: List<String>,
        val tableHeaders: List<List<String>>,
        val tableRowCounts: List<Int>,
        val savedHtmlFile: String?
    )

    data class ProbeReport(
        val probedAt: String,
        val steps: List<ProbeStep>,
        val summaryFile: File?,
        val statusMessage: String,
        val needsLogin: Boolean = false
    )

    suspend fun probe(): ProbeReport = withContext(Dispatchers.IO) {
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        outputDir.mkdirs()

        if (!cookieManager.hasSessionCookie()) {
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
        }

        val entryUrl = "${Constants.EamsUrls.BASE_URL}eams/stdExamTable.action"
        var entry = fetchAndAnalyze("入口页", entryUrl, "exam_entry_$timestamp.html")

        // 登录过期则尝试静默重登一次后再探
        if (entry.looksLikeLoginPage || (entry.httpCode == null && !cookieManager.hasSessionCookie())) {
            val outcome = reloginCoordinator.ensureLoggedIn()
            if (outcome !is ReloginOutcome.Success) {
                val reportText = buildSummaryText(timestamp, listOf(entry), "会话已过期且未能自动重登：$outcome")
                val summaryFile = saveText("probe_summary_$timestamp.txt", reportText)
                return@withContext ProbeReport(
                    probedAt = timestamp,
                    steps = listOf(entry),
                    summaryFile = summaryFile,
                    statusMessage = "教务登录已过期，请先同步或打开网页登录后再探测",
                    needsLogin = true
                )
            }
            entry = fetchAndAnalyze("入口页(重登后)", entryUrl, "exam_entry_${timestamp}_retry.html")
        }

        val steps = mutableListOf(entry)

        // 从入口页提取首个 examBatch.id / 表单指向的考试表地址，再只读 GET 一次（不盲猜未证实参数）
        val batchValue = entry.savedHtmlFile?.let { fileName ->
            runCatching {
                val html = File(outputDir, fileName).readText(Charsets.UTF_8)
                val doc = Jsoup.parse(html)
                doc.select("select[name*=examBatch] option, select[name*=batch] option")
                    .map { it.attr("value").trim() }
                    .firstOrNull { it.isNotBlank() }
            }.getOrNull()
        }

        if (!entry.looksLikeLoginPage) {
            val detailUrl = if (!batchValue.isNullOrBlank()) {
                "${Constants.EamsUrls.BASE_URL}eams/stdExamTable!examTable.action?examBatch.id=$batchValue"
            } else {
                "${Constants.EamsUrls.BASE_URL}eams/stdExamTable!examTable.action"
            }
            val detail = fetchAndAnalyze("考试表页", detailUrl, "exam_table_$timestamp.html")
            steps.add(detail)

            // 顺手探测一次首页里是否还有其它含 exam / 考试 的菜单链接
            val homeUrl = Constants.EamsUrls.HOME_PAGE
            val home = fetchAndAnalyze("教务首页菜单线索", homeUrl, null)
            steps.add(home)
        }

        val message = when {
            steps.any { it.tableRowCounts.any { count -> count > 0 } } ->
                "探测完成，已捕获表格结构，可导出摘要或查看详情"
            steps.first().httpCode == 200 && !steps.first().looksLikeLoginPage ->
                "已访问考试入口页（暂未检测到带数据行的表格，可能当前无排考或路径不同），请查看摘要"
            else ->
                "探测完成，请查看摘要了解 HTTP 状态与页面路径"
        }

        val summaryText = buildSummaryText(timestamp, steps, message)
        val summaryFile = saveText("probe_summary_$timestamp.txt", summaryText)
        AppLogger.i(TAG, "考试页探测完成：${steps.size} 步，状态=${steps.map { it.httpCode }}")

        ProbeReport(
            probedAt = timestamp,
            steps = steps,
            summaryFile = summaryFile,
            statusMessage = message
        )
    }

    private fun fetchAndAnalyze(label: String, url: String, saveHtmlAs: String?): ProbeStep {
        val path = url.removePrefix(Constants.EamsUrls.BASE_URL).substringBefore('?')
        return try {
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                val finalPath = response.request.url.encodedPath
                val html = response.body?.string().orEmpty()
                val looksLogin = finalPath.contains("authserver") ||
                    html.contains("authserver/login") ||
                    html.contains("pwdEncryptSalt")
                val savedName = if (saveHtmlAs != null && html.isNotBlank() && !looksLogin) {
                    saveText(saveHtmlAs, html)?.name
                } else {
                    null
                }
                analyzeHtml(
                    label = label,
                    path = path,
                    httpCode = response.code,
                    finalPath = finalPath,
                    html = html,
                    looksLikeLoginPage = looksLogin,
                    savedHtmlFile = savedName
                )
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "考试页探测异常($label)：${e.javaClass.simpleName}")
            ProbeStep(
                label = label,
                path = path,
                httpCode = null,
                finalPath = "异常:${e.javaClass.simpleName}",
                htmlLength = 0,
                title = "",
                looksLikeLoginPage = false,
                formActions = emptyList(),
                selectSummary = emptyList(),
                examLinks = emptyList(),
                tableHeaders = emptyList(),
                tableRowCounts = emptyList(),
                savedHtmlFile = null
            )
        }
    }

    private fun saveText(fileName: String, content: String): File? = runCatching {
        outputDir.mkdirs()
        File(outputDir, fileName).apply { writeText(content, Charsets.UTF_8) }
    }.getOrNull()

    private fun buildSummaryText(timestamp: String, steps: List<ProbeStep>, message: String): String = buildString {
        appendLine("长安大学教务考试页结构探测摘要")
        appendLine("时间：$timestamp")
        appendLine("结论：$message")
        appendLine()
        steps.forEachIndexed { idx, s ->
            appendLine("[${idx + 1}] ${s.label}")
            appendLine("  请求路径：${s.path}")
            appendLine("  HTTP 状态：${s.httpCode ?: "失败"}")
            appendLine("  最终路径：${s.finalPath}")
            appendLine("  HTML 长度：${s.htmlLength} 字符")
            appendLine("  页面标题：${s.title.ifBlank { "(空)" }}")
            appendLine("  是否登录页：${if (s.looksLikeLoginPage) "是" else "否"}")
            if (s.formActions.isNotEmpty()) {
                appendLine("  表单 action：${s.formActions.joinToString(", ")}")
            }
            if (s.selectSummary.isNotEmpty()) {
                appendLine("  下拉框：${s.selectSummary.joinToString(" | ")}")
            }
            if (s.examLinks.isNotEmpty()) {
                appendLine("  考试相关链接：${s.examLinks.joinToString(", ")}")
            }
            if (s.tableHeaders.isNotEmpty()) {
                s.tableHeaders.forEachIndexed { tIdx, headers ->
                    val rows = s.tableRowCounts.getOrNull(tIdx) ?: 0
                    appendLine("  表格#${tIdx + 1}：表头=[${headers.joinToString(" | ")}]，数据行数≈$rows")
                }
            }
            if (s.savedHtmlFile != null) {
                appendLine("  已存私有快照：exam_probe/${s.savedHtmlFile}")
            }
            appendLine()
        }
    }

    companion object {
        private const val TAG = "ExamPageProbe"
        const val DIR_NAME = "exam_probe"

        /** 纯函数解析 HTML 结构摘要，方便 JVM 单测校验 */
        fun analyzeHtml(
            label: String,
            path: String,
            httpCode: Int?,
            finalPath: String,
            html: String,
            looksLikeLoginPage: Boolean,
            savedHtmlFile: String?
        ): ProbeStep {
            val doc = Jsoup.parse(html)
            val title = doc.title().trim().take(80)
            val formActions = doc.select("form[action]")
                .map { it.attr("action").trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(8)
            val selectSummary = doc.select("select").map { select ->
                val name = select.attr("name").ifBlank { select.attr("id") }.ifBlank { "未命名" }
                val opts = select.select("option").map { it.text().trim() }.filter { it.isNotBlank() }
                "$name(${opts.size}项: ${opts.take(3).joinToString("/")})"
            }.take(8)
            val examLinks = doc.select("a[href]")
                .filter { a ->
                    val href = a.attr("href")
                    val text = a.text()
                    href.contains("exam", ignoreCase = true) || text.contains("考试") || text.contains("考场")
                }
                .map { a -> "${a.text().trim().take(16)}->${a.attr("href").trim().substringBefore('?').take(60)}" }
                .distinct()
                .take(10)
            val tables = doc.select("table")
            val tableHeaders = tables.map { table ->
                table.select("tr").firstOrNull()?.select("th, td")
                    ?.map { it.text().trim().take(20) }
                    ?.filter { it.isNotBlank() }
                    .orEmpty()
            }.filter { it.isNotEmpty() }.take(6)
            val tableRowCounts = tables.map { table ->
                (table.select("tbody tr").ifEmpty { table.select("tr") }.size - 1).coerceAtLeast(0)
            }.take(6)

            return ProbeStep(
                label = label,
                path = path,
                httpCode = httpCode,
                finalPath = finalPath,
                htmlLength = html.length,
                title = title,
                looksLikeLoginPage = looksLikeLoginPage,
                formActions = formActions,
                selectSummary = selectSummary,
                examLinks = examLinks,
                tableHeaders = tableHeaders,
                tableRowCounts = tableRowCounts,
                savedHtmlFile = savedHtmlFile
            )
        }
    }
}
