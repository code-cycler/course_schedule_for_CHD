package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

private const val TAG = "EamsApi"

/**
 * 教务系统 API
 * 处理长安大学教务系统（EAMS）的课表获取等功能
 *
 * 主要功能：
 * - 验证登录状态
 * - 获取学生ID
 * - 获取课表HTML
 * - 获取学生信息
 */
class EamsApi(
    private val client: OkHttpClient,
    /** [v166] 等待函数。平时是真等；测试里换成不真等的 */
    private val pacer: suspend (Long) -> Unit = { delay(it) }
) {

    /** [v166] 取回的教务首页属于哪一类 */
    enum class HomePageKind { LoggedIn, TooFast, NotLoggedIn }

    /**
     * 访问教务系统首页，验证登录状态
     * @return 是否已登录
     */
    suspend fun accessHomePage(): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            AppLogger.d(TAG, "=== accessHomePage 开始 ===")
            AppLogger.d(TAG, "请求 URL: ${Constants.EamsUrls.HOME_PAGE}")

            val request = Request.Builder()
                .url(Constants.EamsUrls.HOME_PAGE)
                .get()
                .build()

            val response = client.newCall(request).execute()
            AppLogger.d(TAG, "响应状态: ${response.code}")

            if (!response.isSuccessful) {
                AppLogger.w(TAG, "HTTP 错误: ${response.code}")
                return@withContext Result.success(false)
            }

            val html = response.body?.string() ?: return@withContext Result.success(false)
            AppLogger.d(TAG, "HTML 长度: ${html.length}")

            // 检查是否包含登录后的特征
            val checks = mapOf(
                "logout" to html.contains("logout"),
                "signOut" to html.contains("signOut"),
                "courseTableForStd" to html.contains("courseTableForStd"),
                "个人信息" to html.contains("个人信息"),
                "退出" to html.contains("退出")
            )
            AppLogger.d(TAG, "登录特征检查: $checks")

            val isLoggedIn = checks.values.any { it }
            AppLogger.i(TAG, "accessHomePage 结果: $isLoggedIn")

            Result.success(isLoggedIn)
        } catch (e: Exception) {
            AppLogger.e(TAG, "accessHomePage 异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * [v166] 登录刚成功后，确认教务登录态确实有效。登录流程的最后一步用它
     *
     * 教务有「请不要过快点击」的防护：同一个登录态下两次请求挨得太近，第二次拿回的是提示页，不是首页。
     * 登录流程的最后一跳刚好也是首页，所以第一次取之前先等一会儿；
     * 没确认已登录时，隔一会儿再取，最多 [CONFIRM_ATTEMPTS] 次。
     * 平时判断登录态仍用 [accessHomePage]：只取一次，不等待。
     *
     * 日志只记状态码、长度和类别，不记页面原文
     *
     * @return 是否已登录。网络异常按失败返回，不重试
     */
    suspend fun confirmLoggedIn(): Result<Boolean> {
        var result: Result<Boolean> = Result.success(false)
        for (attempt in 1..CONFIRM_ATTEMPTS) {
            pacer(if (attempt == 1) CONFIRM_FIRST_DELAY_MS else CONFIRM_RETRY_DELAY_MS)
            val kind = fetchHomePageKind()
            result = kind.map { it == HomePageKind.LoggedIn }
            if (kind.isFailure || result.getOrNull() == true) break
        }
        val error = result.exceptionOrNull()
        AppLogger.i(TAG, "confirmLoggedIn 结果: ${result.getOrNull() ?: "异常 ${error?.javaClass?.simpleName}"}")
        return result
    }

    /** [v166] 取一次首页并归类。只记状态码、长度和类别 */
    internal suspend fun fetchHomePageKind(): Result<HomePageKind> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(Constants.EamsUrls.HOME_PAGE)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                AppLogger.d(TAG, "取首页确认登录态：状态 ${response.code}")
                if (!response.isSuccessful) return@withContext Result.success(HomePageKind.NotLoggedIn)

                val html = response.body?.string()
                if (html == null) return@withContext Result.success(HomePageKind.NotLoggedIn)

                val kind = classifyHomePage(html)
                AppLogger.d(TAG, "取首页确认登录态：长度 ${html.length}，类别 ${kind.name}")
                Result.success(kind)
            }
        } catch (e: Exception) {
            // 只记异常的类型名。不记堆栈：个别网络异常的文字里会带完整地址
            AppLogger.e(TAG, "取首页确认登录态异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * [v211] 获取教务首页欢迎片段 HTML（Beangle 框架中「本周为第 X 教学周」可能由 AJAX 加载于此处）。
     */
    suspend fun getHomeWelcomeHtml(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("${Constants.EamsUrls.BASE_URL}eams/home!welcome.action")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val html = response.body?.string().orEmpty()
                AppLogger.d(TAG, "首页欢迎片段：状态 ${response.code}，最终路径 ${response.request.url.encodedPath}，长度 ${html.length}")
                if (!response.isSuccessful) Result.failure(Exception("HTTP ${response.code}"))
                else Result.success(html)
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "getHomeWelcomeHtml 异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * [v211] 获取学生全部批次考试安排 HTML（2026-12-28 真机实测：examBatch.id=0 一次返回全部批次）。
     */
    suspend fun getExamTableHtml(examBatchId: String = "0"): Result<String> = withContext(Dispatchers.IO) {
        try {
            val url = "${Constants.EamsUrls.BASE_URL}eams/stdExamTable!examTable.action?examBatch.id=$examBatchId"
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                val html = response.body?.string().orEmpty()
                AppLogger.i(TAG, "取考试表：状态 ${response.code}，最终路径 ${response.request.url.encodedPath}，长度 ${html.length}")
                when {
                    !response.isSuccessful -> Result.failure(Exception("HTTP ${response.code}"))
                    html.isBlank() -> Result.failure(Exception("Empty response"))
                    else -> Result.success(html)
                }
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "取考试表异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * 获取教务系统首页 HTML
     * 用于解析当前教学周信息
     * @return 首页 HTML
     */
    suspend fun getHomePageHtml(): Result<String> = withContext(Dispatchers.IO) {
        try {
            AppLogger.d(TAG, "=== getHomePageHtml 开始 ===")

            val request = Request.Builder()
                .url(Constants.EamsUrls.HOME_PAGE)
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val finalPath = response.request.url.encodedPath
                if (!response.isSuccessful) {
                    AppLogger.w(TAG, "首页 HTTP 错误: ${response.code}，路径 $finalPath")
                    return@withContext Result.failure(Exception("[X] HTTP ${response.code}"))
                }

                val html = response.body?.string()
                    ?: return@withContext Result.failure(Exception("[X] Empty response"))

                AppLogger.d(TAG, "首页 HTML 长度: ${html.length}，最终路径: $finalPath")
                Result.success(html)
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "getHomePageHtml 异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * 获取学生 ID（访问课表需要）
     * @return 学生ID，失败返回 null
     */
    suspend fun getStudentId(): Result<Long> = withContext(Dispatchers.IO) {
        try {
            AppLogger.d(TAG, "=== getStudentId 开始 ===")
            // [Bug1 修复 2026-07-13] 原 GET Constants.EamsUrls.COURSE_TABLE（= courseTableForStd!courseTable.action）
            // 必返回 500：!courseTable action 必须 POST + ids。改 GET 入口页 courseTableForStd.action（不带感叹号），
            // 返回的 HTML 含 <input name="ids" value="...">（MCP 实测 studentId=201702）。
            // 现有正则 4 name="ids"[^>]*value="(\d+)" 可直接匹配，无需改正则。
            AppLogger.d(TAG, "请求 URL: ${Constants.EamsUrls.BASE_URL}eams/courseTableForStd.action")

            val request = Request.Builder()
                .url("${Constants.EamsUrls.BASE_URL}eams/courseTableForStd.action")
                .get()
                .build()

            val response = client.newCall(request).execute()
            AppLogger.d(TAG, "响应状态: ${response.code}")

            val html = response.body?.string()
                ?: return@withContext Result.failure(Exception("[X] Empty response"))

            AppLogger.d(TAG, "HTML 长度: ${html.length}")

            // 打印 HTML 片段用于调试（查找 studentId 相关内容）
            val studentIdPatterns = listOf(
                "studentId", "ids", "student_id", "student"
            )
            for (keyword in studentIdPatterns) {
                val index = html.indexOf(keyword, ignoreCase = true)
                if (index >= 0) {
                    val start = maxOf(0, index - 50)
                    val end = minOf(html.length, index + 100)
                    AppLogger.d(TAG, "找到 '$keyword' 附近内容: ${html.substring(start, end)}")
                }
            }

            // 从页面中提取学生 ID
            // 格式通常类似: var studentId = 123456; 或 "ids","123456"
            val patterns = listOf(
                """var\s+studentId\s*=\s*(\d+)""".toRegex(),
                """"ids"\s*,\s*"?(\d+)"?""".toRegex(),
                """studentId\s*=\s*['"]?(\d+)['"]?""".toRegex(),
                """id="studentId"[^>]*value="(\d+)"""".toRegex(),
                // 新增: 查找 form 中的 ids input
                """name="ids"[^>]*value="(\d+)"""".toRegex(),
                """value="(\d+)"[^>]*name="ids"""".toRegex(),
                // 新增: 查找 jQuery grid 中的 ids
                """\bg\.ids\s*=\s*["']?(\d+)["']?""".toRegex()
            )

            for ((index, pattern) in patterns.withIndex()) {
                val match = pattern.find(html)
                AppLogger.d(TAG, "正则 $index (${pattern.pattern}): ${if (match != null) "匹配成功: ${match.groupValues[1]}" else "未匹配"}")
                if (match != null) {
                    val studentId = match.groupValues[1].toLong()
                    AppLogger.i(TAG, "[OK] 提取到 studentId: $studentId")
                    return@withContext Result.success(studentId)
                }
            }

            AppLogger.e(TAG, "[X] 所有正则都无法提取 studentId")
            Result.failure(Exception("[X] Cannot extract student ID from page"))
        } catch (e: Exception) {
            AppLogger.e(TAG, "getStudentId 异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 获取课程表 HTML
     * @param semester 学期ID（教务系统内部ID，非学期字符串）
     * @param studentId 学生ID
     * @return 课表页面的HTML
     */
    suspend fun getCourseTableHtml(
        semester: String? = null,
        studentId: Long? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            AppLogger.d(TAG, "=== getCourseTableHtml 开始 ===")
            AppLogger.d(TAG, "参数: semester=$semester, studentId=$studentId")

            // 如果没有提供学生ID，先获取
            AppLogger.d(TAG, "获取学生 ID...")
            val sid = studentId ?: getStudentId().getOrNull()
            AppLogger.d(TAG, "学生 ID 结果: sid=$sid")

            if (sid == null) {
                AppLogger.e(TAG, "[X] 无法获取学生 ID")
                return@withContext Result.failure(Exception("[X] Cannot get student ID"))
            }

            // 构建请求
            // [Bug1 修复 2026-07-14] 必须带 setting.kind=std（beangle resource type），
            // 否则 POST !courseTable.action 返回 500 "Resource type:null"（playwright XHR 实测确认：
            // 加 setting.kind=std 后 200 + TaskActivity/table0 课表数据齐全）。
            // 同步流程走 WebView 的 bg.form.submit 自动带全字段，OkHttp 这条路径漏了 setting.kind。
            val formBuilder = FormBody.Builder()
                .add("ids", sid.toString())
                .add("setting.kind", "std")

            // 如果提供了学期ID，添加到请求中
            if (semester != null) {
                formBuilder.add("semester.id", semester)
                AppLogger.d(TAG, "添加学期参数: semester.id=$semester")
            }

            AppLogger.d(TAG, "POST 请求 URL: ${Constants.EamsUrls.COURSE_TABLE}")
            AppLogger.d(TAG, "表单参数: ids=$sid, semester.id=$semester")

            val request = Request.Builder()
                .url(Constants.EamsUrls.COURSE_TABLE)
                .post(formBuilder.build())
                .build()

            val response = client.newCall(request).execute()
            AppLogger.d(TAG, "响应状态: ${response.code}")

            if (!response.isSuccessful) {
                AppLogger.e(TAG, "[X] HTTP 错误: ${response.code}")
                return@withContext Result.failure(Exception("[X] HTTP ${response.code}"))
            }

            val html = response.body?.string()
            AppLogger.d(TAG, "响应 HTML 长度: ${html?.length ?: "null"}")

            if (html == null) {
                AppLogger.e(TAG, "[X] 响应为空")
                return@withContext Result.failure(Exception("[X] Empty response"))
            }

            // 检查是否包含课表内容
            val hasCourseTable = html.contains("courseTable") || html.contains("课程表") || html.contains("周")
            AppLogger.d(TAG, "包含课表内容: $hasCourseTable")

            AppLogger.i(TAG, "[OK] getCourseTableHtml 成功")
            Result.success(html)
        } catch (e: Exception) {
            AppLogger.e(TAG, "getCourseTableHtml 异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 获取当前用户姓名
     * @return 学生姓名
     */
    suspend fun getStudentName(): Result<String> = withContext(Dispatchers.IO) {
        try {
            AppLogger.d(TAG, "=== getStudentName 开始 ===")

            val request = Request.Builder()
                .url(Constants.EamsUrls.HOME_PAGE)
                .get()
                .build()

            val response = client.newCall(request).execute()
            val html = response.body?.string()
                ?: return@withContext Result.failure(Exception("[X] Empty response"))

            AppLogger.d(TAG, "HTML 长度: ${html.length}")

            val doc = Jsoup.parse(html)

            // 尝试多种选择器查找学生姓名
            val nameSelectors = listOf(
                ".user-name",
                "#userName",
                "span[class*=name]",
                ".userinfo .name",
                ".navbar .username"
            )

            for (selector in nameSelectors) {
                val name = doc.select(selector).text()
                AppLogger.d(TAG, "选择器 '$selector': '$name'")
                if (name.isNotEmpty()) {
                    // 清理可能的前后缀
                    val cleanName = name.replace("欢迎您，", "")
                        .replace("同学", "")
                        .trim()
                    if (cleanName.isNotEmpty()) {
                        AppLogger.i(TAG, "[OK] 找到姓名: $cleanName")
                        return@withContext Result.success(cleanName)
                    }
                }
            }

            // 如果选择器都失败，打印 HTML 中可能包含姓名的部分
            val namePatterns = listOf("欢迎", "同学", "姓名", "user", "name")
            for (pattern in namePatterns) {
                val index = html.indexOf(pattern, ignoreCase = true)
                if (index >= 0) {
                    val start = maxOf(0, index - 30)
                    val end = minOf(html.length, index + 50)
                    AppLogger.d(TAG, "找到 '$pattern' 附近: ${html.substring(start, end)}")
                }
            }

            AppLogger.e(TAG, "[X] 无法提取学生姓名")
            Result.failure(Exception("[X] Cannot get student name"))
        } catch (e: Exception) {
            AppLogger.e(TAG, "getStudentName 异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * [获取新学期] 获取可用学期选项（含教务系统 semester.id + 显示文本）
     *
     * 2026-07-12 MCP 实测修正：课表页学期切换是 jQuery semesterCalendar 组件（非 <select>），
     * 学期列表经 POST /eams/dataQuery.action {dataType=semesterCalendar} AJAX 拉取，不在课表页静态 HTML。
     * 响应是 JS 对象字面量（key 无引号、yearDom/termDom 含 HTML 引号），用正则针对性提三元组。
     *
     * label 用长格式 "$schoolYear学年第${name}学期"（如 "2025-2026学年第2学期"），
     * 便于 ScheduleHtmlParser.parseSemesterString 转成本地短串 "2025-2026-2"，复用现有 filter/匹配链。
     *
     * @return 学期选项列表，失败返回 failure（通常是 Cookie 过期 / 未登录）
     */
    suspend fun getSemesterOptions(): Result<List<SemesterOption>> = withContext(Dispatchers.IO) {
        try {
            AppLogger.d(TAG, "=== [获取新学期] getSemesterOptions 开始（POST dataQuery.action）===")
            val formBody = FormBody.Builder()
                .add("dataType", "semesterCalendar")
                .build()
            val request = Request.Builder()
                .url("${Constants.EamsUrls.BASE_URL}eams/dataQuery.action")
                .post(formBody)
                .build()

            val response = client.newCall(request).execute()
            AppLogger.d(TAG, "[获取新学期] dataQuery 响应状态: ${response.code}")
            if (!response.isSuccessful) {
                AppLogger.e(TAG, "[获取新学期] [X] HTTP ${response.code}")
                return@withContext Result.failure(Exception("[X] HTTP ${response.code}"))
            }

            val body = response.body?.string()
                ?: return@withContext Result.failure(Exception("[X] Empty response"))
            AppLogger.d(TAG, "[获取新学期] 响应长度: ${body.length}")

            // 解析委托给纯函数 parseSemesterOptionsResponse（便于单测）
            val list = parseSemesterOptionsResponse(body)
            val currentId = CURRENT_SEMESTER_ID_REGEX.find(body)?.groupValues?.get(1)
            AppLogger.i(TAG, "[获取新学期] 解析出 ${list.size} 个学期，教务系统当前 semesterId=$currentId")

            if (list.isEmpty()) {
                // 不含 semesters = Cookie 过期返回了登录页/首页 HTML；含 semesters 但 0 条 = 异常
                if (!body.contains("semesters")) {
                    val preview = body.take(300).replace("\n", " ").replace("\r", "")
                    AppLogger.w(TAG, "[获取新学期] 响应不含 semesters（Cookie 可能已过期）。前300字: $preview")
                    // [v158] 带类型的过期失败，调用方按类型分支
                    return@withContext Result.failure(SessionExpiredException())
                }
                // [v174] 只记类别，不记响应原文
                val kind = if (body.contains(TOO_FAST_MARKER)) "操作过快的提示" else "空列表"
                AppLogger.w(TAG, "[获取新学期] 响应含 semesters 但解析出 0 条学期（异常）。类别: $kind")
            }

            Result.success(list)
        } catch (e: Exception) {
            AppLogger.e(TAG, "[获取新学期] getSemesterOptions 异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * [v175] 登录后让教务会话「认得」这个学生：访问一次课表入口页。
     *
     * 2026-12-21 真机：静默重登建立的新会话里，紧接着取学期列表返回空列表；
     * 访问一次课表入口页（网页登录后网页控件自己会跳到的那一页）之后就正常了。
     * 调用方在重登成功之后、重发原请求之前调一次。
     *
     * 日志只记状态码与长度，不记页面内容
     *
     * @return 状态码正常就算成功；状态码异常或网络异常按失败返回
     */
    suspend fun warmUpSession(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("${Constants.EamsUrls.BASE_URL}eams/courseTableForStd.action")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val length = response.body?.string()?.length ?: 0
                AppLogger.i(TAG, "访问课表入口页（让会话认得学生）：状态 ${response.code}，长度 $length")
                if (response.isSuccessful) Result.success(Unit) else Result.failure(Exception("HTTP ${response.code}"))
            }
        } catch (e: Exception) {
            // 只记异常的类型名，不记堆栈与文字
            AppLogger.e(TAG, "访问课表入口页异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * [v188] 课表入口页里的两个值（dual-table-drawer-onboarding 契约层 §2.1 第 4 条）。
     * 哪个没读到，哪个为 null
     */
    data class CourseTableEntryValues(val projectId: String?, val classTableId: String?)

    /**
     * [v188] 读课表入口页的两个值：培养层次编号与班级课表的编号。
     *
     * 两个值都是页面渲染时由教务写进去的，每个学生不同：
     * - 培养层次编号：名为 project.id 的下拉框当前选中的值。读不到时调用方用偏好里的旧值，再没有按本科。
     * - 班级课表的编号：内联脚本 searchTable 里，选班级课表那个分支塞进表单的值。取班级课表时 ids
     *   必须用它，发学号会被拒为「没有权限」（2026-12-26 实测，见调研记录 R2）。读不到时调用方按
     *   「班级课表取不到」处理，不要动偏好里的旧值。
     *
     * 解析委托给纯函数 [readCourseTableEntryValues]（便于单测）。
     * 登录过期不在这里判：沿用现有分工，由仓库层判定后交给静默重登。
     *
     * 日志只记状态码、长度与读到没读到，不记页面内容，也不记两个值的本身
     *
     * @return 两个值。状态码异常或网络异常按失败返回
     */
    suspend fun getCourseTableEntryValues(): Result<CourseTableEntryValues> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("${Constants.EamsUrls.BASE_URL}eams/courseTableForStd.action")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                val html = response.body?.string()
                if (!response.isSuccessful || html == null) {
                    AppLogger.e(TAG, "读课表入口页失败：状态 ${response.code}")
                    return@withContext Result.failure(Exception("HTTP ${response.code}"))
                }
                val values = readCourseTableEntryValues(html)
                AppLogger.i(
                    TAG,
                    "读课表入口页：长度 ${html.length}，培养层次编号${if (values.projectId != null) "读到" else "没读到"}，" +
                        "班级课表编号${if (values.classTableId != null) "读到" else "没读到"}"
                )
                Result.success(values)
            }
        } catch (e: Exception) {
            // 只记异常的类型名，不记堆栈与文字
            AppLogger.e(TAG, "读课表入口页异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    /**
     * [v188] 取班级课表，返回回应原文。
     *
     * 请求与学生课表同一个接口，表单照教务页面自己的六个字段，只有两处不同：课表类型填 class，
     * ids 用班级课表的编号（来自 [getCourseTableEntryValues]），不能用学号。
     * 请求头不另设：2026-12-26 实测，页面自己带的三样请求头都不是必需的（调研记录 R2）。
     *
     * 回应原文怎么归类由调用方判定（没有权限页、出错页、没有课表时，状态码都可能是 200）。
     * 登录过期也由调用方判，沿用现有分工。
     *
     * @param classTableId 班级课表的编号
     * @param projectId 培养层次编号
     * @param semester 学期编号。传 null 时请求不带学期，由教务按默认学期取。这一条没有单独验证过，
     *   能拿到编号时尽量传
     * @return 回应原文。状态码异常或网络异常按失败返回；空原文原样返回，由调用方归类
     */
    suspend fun getClassCourseTableHtml(
        classTableId: String,
        projectId: String,
        semester: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 字段与顺序照页面表单。ignoreHead、startWeek 两个能不能省没有验出，照带
            val formBuilder = FormBody.Builder()
                .add("ignoreHead", "1")
                .add("setting.kind", "class")
                .add("startWeek", "")
                .add("project.id", projectId)
            if (semester != null) formBuilder.add("semester.id", semester)
            formBuilder.add("ids", classTableId)

            val request = Request.Builder()
                .url(Constants.EamsUrls.COURSE_TABLE)
                .post(formBuilder.build())
                .build()

            val response = client.newCall(request).execute()
            val html = response.body?.string()
            AppLogger.i(TAG, "取班级课表：状态 ${response.code}，长度 ${html?.length ?: 0}")

            when {
                !response.isSuccessful -> Result.failure(Exception("HTTP ${response.code}"))
                html == null -> Result.failure(Exception("Empty response"))
                else -> Result.success(html)
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "取班级课表异常: ${e.javaClass.simpleName}")
            Result.failure(e)
        }
    }

    companion object {
        /** [v166] 首页里有这些字样之一，说明已登录。与 [accessHomePage] 的判据相同 */
        private val LOGIN_MARKERS = listOf("logout", "signOut", "courseTableForStd", "个人信息", "退出")

        /** [v211] 统一认证登录页特征：优先于已登录判据，防登录页 JS 内含 logout/退出 导致误判 */
        internal val CAS_LOGIN_PAGE_MARKERS = listOf(
            "pwdEncryptSalt",
            "authserver/login",
            "casLoginForm",
            "name=\"passwordText\""
        )

        /** [v166] 教务「请不要过快点击」提示页里一定有的字样 */
        private const val TOO_FAST_MARKER = "过快"

        /** [v166] 第一次取首页之前先等这么久（毫秒）。与登录页「1.5 秒后重载」取同一个数 */
        internal const val CONFIRM_FIRST_DELAY_MS = 1500L

        /** [v166] 没确认已登录时，隔这么久再取一次（毫秒） */
        internal const val CONFIRM_RETRY_DELAY_MS = 2000L

        /** [v166] 一共最多取几次 */
        internal const val CONFIRM_ATTEMPTS = 3

        /**
         * [v166] 判断取回的首页是哪一类。
         * [v211] 先排除统一认证登录页（防登录页内含 logout 等字样被误判已登录），再判过快提示页，最后判已登录。
         *
         * @param html 取回的首页源码
         * @return 已登录、操作过快的提示页、其它
         */
        internal fun classifyHomePage(html: String): HomePageKind = when {
            CAS_LOGIN_PAGE_MARKERS.any { html.contains(it) } -> HomePageKind.NotLoggedIn
            html.contains(TOO_FAST_MARKER) -> HomePageKind.TooFast
            LOGIN_MARKERS.any { html.contains(it) } -> HomePageKind.LoggedIn
            else -> HomePageKind.NotLoggedIn
        }

        /** [v188] 入口页里名为 project.id 的下拉框。只认这个 name，页面上别的下拉不算 */
        private val PROJECT_SELECT_REGEX = Regex(
            """<select\b[^>]*\bname\s*=\s*["']project\.id["'][^>]*>(.*?)</select>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )

        /** [v188] 下拉框里的一个 option 标签。捕获组是标签里的属性 */
        private val OPTION_TAG_REGEX = Regex("""<option\b([^>]*)>""", RegexOption.IGNORE_CASE)

        /** [v188] 属性里的 value。双引号、单引号都认，等号两边有空白也认 */
        private val VALUE_ATTR_REGEX = Regex("""(?:^|\s)value\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)

        /** [v188] selected 作为完整的属性出现，不是别的属性名的一部分 */
        private val SELECTED_ATTR_REGEX = Regex("""(?:^|\s)selected(?:\s|=|$)""", RegexOption.IGNORE_CASE)

        /**
         * [v188] 内联脚本 searchTable：if 分支给学生课表塞编号，else 分支给班级课表塞编号。
         * 捕获组是 else 分支里的编号，只认纯数字。if 体里出现嵌套的花括号就匹配不上，宁可读不到也不读错
         */
        private val CLASS_TABLE_ID_REGEX = Regex(
            """val\(\)\s*==\s*"std"\s*\)\s*\{[^{}]*\}\s*else\s*\{[^{}]*?addInput\(\s*form\s*,\s*"ids"\s*,\s*"(\d+)"\s*\)""",
            RegexOption.DOT_MATCHES_ALL
        )

        /**
         * [v188] 从课表入口页的源码里读两个值（纯函数，便于单测）。
         *
         * - 培养层次编号：名为 project.id 的下拉框里，带 selected 的那个选项的 value。
         * - 班级课表的编号：内联脚本 searchTable 的 else 分支里 addInput 塞进表单的值。
         *
         * 页面改了写法就读不到。读到什么由返回值的哪个字段为 null 来体现，不抛异常
         *
         * @param html 课表入口页的源码
         * @return 两个值，读不到的为 null
         */
        internal fun readCourseTableEntryValues(html: String): CourseTableEntryValues {
            val projectId = PROJECT_SELECT_REGEX.find(html)?.groupValues?.get(1)
                ?.let { options ->
                    OPTION_TAG_REGEX.findAll(options).firstOrNull { SELECTED_ATTR_REGEX.containsMatchIn(it.groupValues[1]) }
                }
                ?.let { selected ->
                    VALUE_ATTR_REGEX.find(selected.groupValues[1])?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                }
                ?.takeIf { it.isNotEmpty() }
            val classTableId = CLASS_TABLE_ID_REGEX.find(html)?.groupValues?.get(1)
            return CourseTableEntryValues(projectId, classTableId)
        }

        private val SEMESTER_TRIPLE_REGEX = Regex("""\{id:(\d+),schoolYear:"([^"]+)",name:"(\d+)"\}""")
        private val CURRENT_SEMESTER_ID_REGEX = Regex("""semesterId:"(\d+)"""")

        /**
         * [获取新学期] 解析 dataQuery.action 的 JS 对象字面量响应为学期列表（纯函数，便于单测）。
         *
         * 响应格式（key 无引号、yearDom/termDom 含 HTML 引号，非标准 JSON）：
         * `{yearDom:"...",termDom:"...",semesters:{y0:[{id,schoolYear,name},...]},semesterId:"242"}`
         *
         * @param body dataQuery.action 响应体
         * @return 学期列表（label 长格式 "$schoolYear学年第${name}学期"）；响应不含 semesters 返回空列表
         */
        fun parseSemesterOptionsResponse(body: String): List<SemesterOption> {
            if (!body.contains("semesters")) return emptyList()
            return SEMESTER_TRIPLE_REGEX.findAll(body).map { m ->
                val (id, schoolYear, name) = m.destructured
                SemesterOption(remoteId = id, label = "${schoolYear}学年第${name}学期")
            }.toList()
        }
    }
}
