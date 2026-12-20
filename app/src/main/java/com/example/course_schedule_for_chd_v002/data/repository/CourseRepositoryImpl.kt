package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.database.CourseDao
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.api.CasApi
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.data.remote.api.CasPasswordEncryptor
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.data.remote.parser.TableStructureException
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.LoginResult
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import com.example.course_schedule_for_chd_v002.util.HtmlCache
import com.example.course_schedule_for_chd_v002.util.JsonUtils
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import com.example.course_schedule_for_chd_v002.util.WebViewLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 课程仓库实现
 * 整合网络请求、HTML解析和本地存储
 *
 * 主要职责：
 * - 处理CAS统一认证登录流程
 * - 从教务系统获取课表数据
 * - 解析HTML并存储到本地数据库
 * - 提供本地课程数据访问
 */
private const val REPO_TAG = "CourseRepository"

class CourseRepositoryImpl(
    private val casApi: CasApi,
    private val eamsApi: EamsApi,
    private val cookieManager: CookieManager,
    private val htmlParser: ScheduleHtmlParser,
    private val userPreferences: UserPreferences,
    private val courseDao: CourseDao,
    // [v123] 注入式 IO 调度器：冲突缓存 JSON 序列化/写盘移出调用方线程（单测可换 TestDispatcher）
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ICourseRepository {

    /**
     * 用户登录
     * @param username 用户名（学号）
     * @param password 密码
     * @return 登录结果
     */
    override suspend fun login(
        username: String,
        password: String
    ): Result<LoginResult> {
        return try {
            // 1. 获取登录页面信息
            val loginPage = casApi.getLoginPage(Constants.CasUrls.LOGIN_SERVICE).getOrNull()
                ?: return Result.success(
                    LoginResult(
                        success = false,
                        errorMessage = "[X] Cannot get login page"
                    )
                )

            // 2. 提交登录
            // [v162] 登录客户端改造：密码先按登录页脚本加密，结果分六类。
            // 这个方法没有调用方，删除留到静默重登真机验证之后（构建层 S2）。这里只做让它继续编译的最小改动
            val encryptedPassword = CasPasswordEncryptor.encrypt(password, loginPage.salt)
            val loginOutcome = casApi.login(
                username = username,
                encryptedPassword = encryptedPassword,
                page = loginPage,
                serviceUrl = Constants.CasUrls.LOGIN_SERVICE
            )

            if (loginOutcome != CasLoginOutcome.Success) {
                return Result.success(
                    LoginResult(
                        success = false,
                        errorMessage = "[X] Login failed: $loginOutcome"
                    )
                )
            }

            // 3. 验证登录状态
            val isLoggedIn = eamsApi.accessHomePage().getOrDefault(false)

            if (!isLoggedIn) {
                return Result.success(
                    LoginResult(
                        success = false,
                        errorMessage = "[X] Login verification failed, please retry"
                    )
                )
            }

            // 4. 获取学生信息
            val studentName = eamsApi.getStudentName().getOrDefault("")
            val studentId = eamsApi.getStudentId().getOrDefault(0L)

            // 5. 保存登录状态
            userPreferences.saveLoginState(
                isLoggedIn = true,
                username = username,
                studentId = studentId.toString(),
                studentName = studentName
            )

            Result.success(
                LoginResult(
                    success = true,
                    studentName = studentName,
                    studentId = studentId.toString()
                )
            )
        } catch (e: Exception) {
            Result.success(
                LoginResult(
                    success = false,
                    errorMessage = e.message ?: "[X] Login error"
                )
            )
        }
    }

    /**
     * 检查登录状态
     * @return 是否已登录
     */
    override suspend fun isLoggedIn(): Boolean {
        AppLogger.d(REPO_TAG, "=== isLoggedIn 检查 ===")

        // 检查 DataStore 中的登录状态
        val savedLoginState = userPreferences.isLoggedIn.first()
        AppLogger.d(REPO_TAG, "DataStore 登录状态: $savedLoginState")
        if (!savedLoginState) {
            AppLogger.d(REPO_TAG, "isLoggedIn 返回 false (DataStore)")
            return false
        }

        // 检查 Cookie 是否有效
        val hasCookie = cookieManager.hasSessionCookie()
        AppLogger.d(REPO_TAG, "Cookie 状态: hasSessionCookie=$hasCookie")
        if (!hasCookie) {
            AppLogger.d(REPO_TAG, "isLoggedIn 返回 false (无 Cookie)")
            return false
        }

        // 验证服务器端会话
        val serverValid = eamsApi.accessHomePage().getOrDefault(false)
        AppLogger.d(REPO_TAG, "服务器验证: $serverValid")
        return serverValid
    }

    /**
     * 登出
     */
    override suspend fun logout() {
        // 清除 Cookie
        cookieManager.clearAll()

        // 清除保存的登录状态
        userPreferences.clear()
    }

    // ================ WebView 登录相关 ================

    /**
     * [v72] 从 WebView 同步 Cookie 到 OkHttp
     * 使用系统 WebView，直接从 Android CookieManager 同步
     */
    override fun syncCookiesFromWebView(url: String, cookies: String): Boolean {
        return try {
            // 使用系统 WebView 的 CookieManager 同步
            cookieManager.syncFromWebView(url)
            WebViewLogger.logSuccess("Cookie", "同步成功，Cookie 数量: ${cookieManager.getAllCookies().size}")
            true
        } catch (e: Exception) {
            WebViewLogger.logError("Cookie", "同步失败: ${e.message}")
            false
        }
    }

    /**
     * [v61] 用 OkHttp 获取课表
     * 在 CAS 登录成功后，用已同步的 Cookie 获取课表数据
     *
     * [v65] 修改：入口页面包含课表数据 table0.activities，直接解析即可
     */
    override suspend fun fetchCourseTableWithOkHttp(semester: String): Result<List<Course>> {
        WebViewLogger.logDebug(REPO_TAG, "=== fetchCourseTableWithOkHttp 开始 ===")

        return try {
            // [v65] 访问课表入口页面，直接获取包含课表数据的 HTML
            // 入口页面包含 table0.activities JavaScript 变量
            WebViewLogger.logNavigation("OkHttp", "访问课表入口页面...")
            val html = eamsApi.accessCourseTableEntry().getOrNull()
            if (html.isNullOrEmpty()) {
                WebViewLogger.logError("OkHttp", "访问课表入口失败")
                return Result.failure(Exception("Cannot access course table entry"))
            }
            WebViewLogger.logSuccess("OkHttp", "课表入口访问成功，HTML 长度: ${html.length}")

            // 检查 HTML 是否包含课表数据
            val hasTaskActivity = html.contains("TaskActivity")
            val hasTable0 = html.contains("table0.activities") || html.contains("table0 = new CourseTable")
            WebViewLogger.logParseDetail("HTML 包含 TaskActivity: $hasTaskActivity, table0: $hasTable0")

            // 直接解析 HTML（入口页面包含 table0.activities）
            WebViewLogger.logParseDetail("开始解析 HTML...")
            val entities = htmlParser.parse(html, semester)
            WebViewLogger.logParseDetail("解析完成，原始课程数: ${entities.size}")

            // 保存到数据库
            if (entities.isNotEmpty()) {
                courseDao.deleteBySemester(semester)
                courseDao.insertAll(entities)
                WebViewLogger.logDatabaseSave(entities.size, true)
            } else {
                WebViewLogger.logError("OkHttp", "解析结果为空，请检查 HTML 结构")
            }

            // [v117] 不在此设 currentSemester（同步语义归调用方，见 parseHtmlToCourses 注释 / ADR-0005）

            // 转换为领域模型
            val courses = entities.map { it.toDomainModel() }
            Result.success(courses)
        } catch (e: Exception) {
            WebViewLogger.logError("OkHttp", "获取课表异常: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * 验证 WebView 登录状态
     * 从 WebView 同步 Cookie 后验证登录状态
     *
     * 注意：GeckoView 和 OkHttp 有独立的 Cookie 存储，无法同步。
     * 对于 GeckoView 场景，我们假设用户已登录（因为他们已在 GeckoView 中看到课表页面）
     * 并直接尝试获取课表数据。
     */
    override suspend fun verifyWebViewLogin(): Boolean {
        AppLogger.d(REPO_TAG, "=== verifyWebViewLogin 开始 ===")

        // 对于 GeckoView 场景：
        // 由于 GeckoView 和 OkHttp 的 Cookie 存储完全隔离，
        // syncFromWebView 无法获取 GeckoView 的 Cookie。
        // 但是，用户已经通过 GeckoView 登录并看到了课表页面，
        // 所以我们假设用户已登录，直接尝试获取课表。

        // 尝试同步 Cookie（可能失败，但不影响后续操作）
        try {
            AppLogger.d(REPO_TAG, "尝试从 WebView 同步 Cookie...")
            cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE)
            AppLogger.d(REPO_TAG, "Cookie 同步完成，当前 Cookie 数量: ${cookieManager.getAllCookies().size}")
        } catch (e: Exception) {
            AppLogger.w(REPO_TAG, "同步 Cookie 失败: ${e.message}")
        }

        // 验证登录状态
        AppLogger.d(REPO_TAG, "调用 eamsApi.accessHomePage()...")
        val isLoggedIn = eamsApi.accessHomePage().getOrDefault(false)

        AppLogger.i(REPO_TAG, "verifyWebViewLogin 结果: isLoggedIn=$isLoggedIn, hasSessionCookie=${cookieManager.hasSessionCookie()}")

        if (isLoggedIn) {
            // 保存登录状态（不需要学生信息）
            userPreferences.saveLoginState(
                isLoggedIn = true,
                username = "",
                studentId = "",
                studentName = ""
            )
            AppLogger.i(REPO_TAG, "[OK] 登录状态已保存")
        } else {
            // GeckoView 场景：即使用 OkHttp 验证失败，用户也可能已在 GeckoView 中登录
            // 保存登录状态，允许用户继续操作
            AppLogger.w(REPO_TAG, "OkHttp 验证失败，但用户可能已在 GeckoView 中登录，保存登录状态")
            userPreferences.saveLoginState(
                isLoggedIn = true,
                username = "",
                studentId = "",
                studentName = ""
            )
        }

        return true  // GeckoView 场景下始终返回 true
    }

    /**
     * 获取学生姓名
     */
    override suspend fun getStudentName(): String? {
        return eamsApi.getStudentName().getOrNull()
    }

    /**
     * 获取学生 ID
     */
    override suspend fun getStudentId(): String? {
        return eamsApi.getStudentId().getOrNull()?.toString()
    }

    /**
     * 获取当前学期
     * @return 当前学期字符串，未设置返回 null
     */
    override suspend fun getCurrentSemester(): String? {
        val semester = userPreferences.currentSemester.first()
        return semester.ifBlank { null }
    }

    /**
     * 直接解析 HTML 或 JSON 内容为课程列表
     * [v53] 支持两种格式：
     * - HTML 格式：直接解析 HTML
     * - JSON 格式：以 "JSON:" 开头，直接从 table0.activities 提取
     *
     * @param html 渲染后的 HTML 内容或 JSON 数据
     * @param semester 学期标识
     * @return 解析出的课程列表
     */
    override suspend fun parseHtmlToCourses(html: String, semester: String): Result<List<Course>> {
        return try {
            WebViewLogger.logParseDetail("=== parseHtmlToCourses 开始 ===")

            // [v170] 不再往解析失败缓存里写：那里现在只存课表数据（构建层 S2 收尾第 3 条）。
            // 这个方法在应用里已经没有调用方，它的处置留到构建层 S2「删除一」按引用扫描定

            // [v53] 检测输入格式
            val entities = if (html.startsWith("JSON:")) {
                val json = html.removePrefix("JSON:")
                WebViewLogger.logParseDetail("[v53] Using JSON parsing method")
                htmlParser.parseActivitiesJson(json, semester)
            } else {
                WebViewLogger.logParseDetail("Using HTML parsing method")
                htmlParser.parse(html, semester)
            }

            WebViewLogger.logParseDetail("Parsing complete, course count: ${entities.size}")

            // 保存到数据库
            if (entities.isNotEmpty()) {
                courseDao.deleteBySemester(semester)
                courseDao.insertAll(entities)
                WebViewLogger.logDatabaseSave(entities.size, true)
            } else {
                WebViewLogger.logParseDetail("[WARN] Parsing result is empty, not saved to database")
            }

            // [v117] 不在此设 currentSemester：解析入库只写数据，「当前学期」由调用方决策
            // （onCasLoginSuccess 只升不降 / promoteCurrentSemester / 用户操作）。否则同步无条件
            // 覆盖 currentSemester，跨学期窗口会把用户切到的新学期打回旧学期（ADR-0005）。

            // 转换为领域模型
            val courses = entities.map { it.toDomainModel() }

            // [v74] 预计算并缓存所有周的冲突信息
            precomputeAndCacheConflicts(courses, semester)

            Result.success(courses)
        } catch (e: Exception) {
            WebViewLogger.logParseDetail("[ERROR] parseHtmlToCourses exception: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * [v164] 课表直读：把只读脚本读出的课表数据转换成课程并入库（构建层 S1 甲）
     *
     * 入库规则与 [parseHtmlToCourses] 相同：解析出课程才覆盖该学期，结果为空不写库。
     *
     * [v170] 读到的原文在解析之前存进解析失败缓存（构建层 S2 收尾第 3 条；时机由人在开工面板选定）。
     * 解析成功和失败都存：成功后课程数据导出用得上，失败时错误报告用得上。
     * 原文不脱敏，只写应用私有目录；带出应用之前由读它的两处先打码
     *
     * @param tableJson 只读脚本的输出
     * @param semester 学期标识
     * @return 解析出的课程列表；JSON 读不懂或每天节数不是 11 时失败
     */
    override suspend fun parseTableObjectToCourses(tableJson: String, semester: String): Result<List<Course>> {
        return try {
            WebViewLogger.logParseDetail("=== parseTableObjectToCourses 开始 ===")

            withContext(ioDispatcher) { HtmlCache.save(semester, tableJson) }

            val entities = htmlParser.parseTableObject(tableJson, semester)
            WebViewLogger.logParseDetail("Parsing complete, course count: ${entities.size}")

            // 保存到数据库
            if (entities.isNotEmpty()) {
                courseDao.deleteBySemester(semester)
                courseDao.insertAll(entities)
                WebViewLogger.logDatabaseSave(entities.size, true)
            } else {
                WebViewLogger.logParseDetail("[WARN] Parsing result is empty, not saved to database")
            }

            // 转换为领域模型
            val courses = entities.map { it.toDomainModel() }

            precomputeAndCacheConflicts(courses, semester)

            Result.success(courses)
        } catch (e: TableStructureException) {
            WebViewLogger.logParseDetail("[ERROR] 课表页结构变了，不入库")
            Result.failure(e)
        } catch (e: Exception) {
            WebViewLogger.logParseDetail("[ERROR] parseTableObjectToCourses exception: ${e.message}")
            Result.failure(e)
        }
    }

    /**
     * 获取远程课表
     * @param semester 学期标识
     * @return 课程列表
     */
    override suspend fun fetchRemoteSchedule(semester: String): Result<List<Course>> {
        AppLogger.d(REPO_TAG, "=== fetchRemoteSchedule 开始, semester=$semester ===")

        return try {
            // GeckoView 场景：跳过登录状态检查，直接尝试获取课表
            // 因为 GeckoView 的 Cookie 和 OkHttp 隔离，Cookie 检查会失败
            // 但用户可能已在 GeckoView 中登录，所以直接尝试获取

            // 获取课表 HTML - 使用 GET 请求直接获取课表页面
            AppLogger.d(REPO_TAG, "获取课表 HTML (GET)...")
            val html = eamsApi.getCourseTablePage().getOrNull()
            if (html == null) {
                AppLogger.e(REPO_TAG, "fetchRemoteSchedule 失败: 无法获取课表 HTML")
                return Result.failure(Exception("[X] Cannot get course table"))
            }
            AppLogger.d(REPO_TAG, "获取到 HTML，长度: ${html.length}")

            // 解析 HTML（支持原始 HTML 中的 TaskActivity 数据和渲染后的 infoTitle 单元格）
            AppLogger.d(REPO_TAG, "解析 HTML...")

            // [v170] 不再往解析失败缓存里写：那里现在只存课表数据（构建层 S2 收尾第 3 条）。
            // 这个方法在应用里已经没有调用方，它的处置留到构建层 S2「删除一」按引用扫描定

            val entities = htmlParser.parse(html, semester)

            // 转换为领域模型
            val courses = entities.map { it.toDomainModel() }
            AppLogger.i(REPO_TAG, "解析完成，课程数量: ${courses.size}")

            // 保存到本地数据库
            if (courses.isNotEmpty()) {
                // 先删除该学期的旧数据
                courseDao.deleteBySemester(semester)
                // 插入新数据
                courseDao.insertAll(entities)
                AppLogger.i(REPO_TAG, "已保存 ${courses.size} 门课程到数据库")

                // [v117] 不在此设 currentSemester（同步语义归调用方，见 parseHtmlToCourses 注释 / ADR-0005）
            }

            AppLogger.i(REPO_TAG, "[OK] fetchRemoteSchedule 成功")
            Result.success(courses)
        } catch (e: Exception) {
            AppLogger.e(REPO_TAG, "fetchRemoteSchedule 异常: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 获取本地课表
     * @param semester 学期标识
     * @return 课程列表
     */
    override suspend fun getLocalSchedule(semester: String): List<Course> {
        return courseDao.getBySemester(semester).map { it.toDomainModel() }
    }

    /**
     * 保存课表
     * @param courses 课程列表
     */
    override suspend fun saveSchedule(courses: List<Course>) {
        val entities = courses.map { CourseEntity.fromDomainModel(it) }
        courseDao.insertAll(entities)
    }

    /**
     * 删除课表
     * @param semester 学期标识
     */
    override suspend fun deleteSchedule(semester: String) {
        courseDao.deleteBySemester(semester)
    }

    /**
     * 获取所有学期
     * @return 学期列表
     */
    override suspend fun clearAllSchedules() {
        courseDao.deleteAll()
    }

    override suspend fun getAllSemesters(): List<String> {
        return courseDao.getAllSemesters()
    }

    // ================ [获取新学期] 远程学期抓取 ================

    override suspend fun getRemoteSemesterOptions(): Result<List<SemesterOption>> {
        return try {
            // [Cookie 懒同步] 防御：onCasLoginSuccess 已同步，此处兜底防 Cookie 过期/首次未同步
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            eamsApi.getSemesterOptions().map { options ->
                // 只保留 label 能解析为标准本地学期串的
                options.filter { ScheduleHtmlParser.parseSemesterString(it.label) != null }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchSpecifiedSemester(remoteId: String, localSemester: String): Result<Int> {
        return try {
            // [v113] 兜底同步 WebView cookie（与 getRemoteSemesterOptions 一致），防 OkHttp cookieStore 内存丢失
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            val htmlResult = eamsApi.getCourseTableHtml(remoteId, null)
            if (htmlResult.isFailure) {
                // [Bug1 配套 2026-07-13] 透传 EamsApi 失败原因（getStudentId 失败 / HTTP 错误 / 空响应），
                // 不再笼统报"Cookie 可能已过期"——原误报掩盖了 getStudentId 用错 URL 的真因。
                return Result.failure(htmlResult.exceptionOrNull() ?: Exception("无法获取课表"))
            }
            val html = htmlResult.getOrThrow()
            val entities = htmlParser.parse(html, localSemester)
            if (entities.isEmpty()) {
                val looksLikeLoginPage = html.contains("登录") || html.contains("cas")
                        || (!html.contains("TaskActivity") && !html.contains("table0"))
                // [v158] 登录页判定产出带类型的过期失败；给用户的提示由界面层按类型组织
                return if (looksLikeLoginPage) {
                    Result.failure(SessionExpiredException())
                } else {
                    Result.success(0)
                }
            }
            courseDao.deleteBySemester(localSemester)
            courseDao.insertAll(entities)
            val courses = entities.map { it.toDomainModel() }
            precomputeAndCacheConflicts(courses, localSemester)
            // [v113] 不调 saveCurrentSemester：抓指定学期不改"当前学期"（currentSemester 只在同步时设）。
            // 否则 ScheduleViewModel 的"semester == currentSemester"判断失效，非当前学期会误用当前学期开始日期算表头。
            // [跨学期] 例外：需要升级当前学期时由调用方显式调 promoteCurrentSemester（编码 ≥ 推断学期才升级）。
            Result.success(courses.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ================ [v125] 静默同步：只读拉取（L1 契约第 1 条） ================

    override suspend fun resolveRemoteSemesterId(semester: String): Result<String> {
        return try {
            // [R5] cookie 兜底同步（对齐 getRemoteSemesterOptions/fetchSpecifiedSemester 的前置动作）
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            // [v158] 失败原样透传（含登录已过期的类型），不再压成「无法获取学期列表」
            val options = eamsApi.getSemesterOptions().getOrElse { return Result.failure(it) }
            val remoteId = options.firstOrNull {
                ScheduleHtmlParser.parseSemesterString(it.label) == semester
            }?.remoteId
            if (remoteId != null) Result.success(remoteId)
            else Result.failure(Exception("教务未找到学期 $semester"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun fetchRemoteCoursesOnly(semester: String): Result<List<Course>> {
        return try {
            // [v158] 两处失败原样透传（含登录已过期的类型），不再压成「学期解析失败」「无法获取课表」
            val remoteId = resolveRemoteSemesterId(semester).getOrElse { return Result.failure(it) }
            val html = eamsApi.getCourseTableHtml(remoteId, null).getOrElse { return Result.failure(it) }
            val entities = htmlParser.parse(html, semester)
            if (entities.isEmpty()) {
                // 登录页判定（与 fetchSpecifiedSemester 一致）：cookie 过期时教务返回登录页而非课表
                val looksLikeLoginPage = html.contains("登录") || html.contains("cas")
                        || (!html.contains("TaskActivity") && !html.contains("table0"))
                // [v158] 登录页判定产出带类型的过期失败
                return if (looksLikeLoginPage) {
                    Result.failure(SessionExpiredException())
                } else {
                    Result.success(emptyList())
                }
            }
            // 零入库、零学期状态写入（契约硬约束：静默检查只读远端）
            Result.success(entities.map { it.toDomainModel() })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun promoteCurrentSemester(newSemester: String) {
        // 旧学期时间线对新学期无效：先清空，避免表头日期错（v113 同类坑）与周次错位
        userPreferences.clearSemesterTimeline()        // 尝试从教务首页拿教学周重算开学日期；拿不到（教务未切学期/网络失败）就留空，
        // 表头优雅降级为只显示周几，待下次顶栏同步（onCasLoginSuccess Step3）补全
        runCatching {
            val weekInfo = fetchCurrentWeek()
            if (weekInfo != null && weekInfo.first == newSemester) {
                val (_, week) = weekInfo
                val startDate = TimeUtils.calculateSemesterStartDate(week)
                userPreferences.saveSemesterStartDate(startDate)
                userPreferences.saveCurrentWeek(week)
                userPreferences.saveLastParsedWeek(week)
                AppLogger.i("CHD_Semester", "[跨学期] 升级当前学期: $newSemester, 开学日期=$startDate, 当前周=$week")
            } else {
                AppLogger.w("CHD_Semester", "[跨学期] 教务首页无 $newSemester 教学周（实际=${weekInfo?.first}），时间线留空待同步补全")
            }
        }.onFailure { e ->
            AppLogger.w("CHD_Semester", "[跨学期] 重算时间线失败（不影响升级）: ${e.message}")
        }
        userPreferences.saveCurrentSemester(newSemester)
    }

    /**
     * 导出课程为 JSON 字符串
     * @param semester 学期标识
     * @return JSON 字符串
     */
    override suspend fun exportScheduleToJson(semester: String): String {        val courses = getLocalSchedule(semester)
        return JsonUtils.exportCoursesToJson(courses)
    }

    /**
     * 从 JSON 字符串导入课程
     * @param jsonString JSON 字符串
     * @param semester 目标学期
     * @return 导入的课程数量
     */
    override suspend fun importScheduleFromJson(jsonString: String, semester: String): Int {
        val courses = JsonUtils.importCoursesFromJson(jsonString)
            .map { it.copy(semester = semester) }  // 确保学期一致

        if (courses.isNotEmpty()) {
            // 先删除旧数据
            courseDao.deleteBySemester(semester)
            // 插入新数据
            val entities = courses.map { CourseEntity.fromDomainModel(it) }
            courseDao.insertAll(entities)

            // [v74] 预计算并缓存所有周的冲突信息
            precomputeAndCacheConflicts(courses, semester)
        }

        return courses.size
    }

    /**
     * 从教务系统首页获取当前教学周
     * @return Pair<学期字符串, 当前教学周>，失败返回 null
     */
    override suspend fun fetchCurrentWeek(): Pair<String, Int>? {
        AppLogger.i("CHD_CurrentWeek", "========== [Repository] fetchCurrentWeek 开始 ==========")
        return try {
            AppLogger.i("CHD_CurrentWeek", "[Step1] 调用 eamsApi.getHomePageHtml()...")
            val html = eamsApi.getHomePageHtml().getOrNull()
            if (html == null) {
                AppLogger.e("CHD_CurrentWeek", "[Step1.1] 获取失败: eamsApi.getHomePageHtml() 返回 null")
                AppLogger.i("CHD_CurrentWeek", "========== [Repository] fetchCurrentWeek 失败 ==========")
                return null
            }
            AppLogger.i("CHD_CurrentWeek", "[Step1.1] 获取成功，HTML 长度: ${html.length}")

            AppLogger.i("CHD_CurrentWeek", "[Step2] 调用 htmlParser.parseCurrentWeek()...")
            val result = htmlParser.parseCurrentWeek(html)
            if (result != null) {
                AppLogger.i("CHD_CurrentWeek", "[Step2.1] 解析成功: 学期=${result.first}, 周次=${result.second}")
            } else {
                AppLogger.w("CHD_CurrentWeek", "[Step2.1] 解析失败: parseCurrentWeek 返回 null")
            }
            AppLogger.i("CHD_CurrentWeek", "========== [Repository] fetchCurrentWeek 结束 ==========")
            result
        } catch (e: Exception) {
            AppLogger.e("CHD_CurrentWeek", "[Exception] fetchCurrentWeek 异常: ${e.message}", e)
            AppLogger.i("CHD_CurrentWeek", "========== [Repository] fetchCurrentWeek 异常结束 ==========")
            null
        }
    }

    /**
     * [v73] 从首页 HTML 解析当前教学周（直接解析，不发起网络请求）
     * 用于 WebView 场景，从 JS 渲染后的首页 HTML 解析教学周信息
     */
    override fun parseCurrentWeekFromHtml(html: String): Pair<String, Int>? {
        AppLogger.i("CHD_CurrentWeek", "========== [Repository] parseCurrentWeekFromHtml 开始 ==========")
        AppLogger.i("CHD_CurrentWeek", "HTML 长度: ${html.length}")

        val result = htmlParser.parseCurrentWeek(html)

        if (result != null) {
            AppLogger.i("CHD_CurrentWeek", "解析成功: 学期=${result.first}, 周次=${result.second}")
        } else {
            AppLogger.w("CHD_CurrentWeek", "解析失败")
        }

        AppLogger.i("CHD_CurrentWeek", "========== [Repository] parseCurrentWeekFromHtml 结束 ==========")
        return result
    }

    // ================ [v74] 冲突预计算缓存相关 ================

    /**
     * [v74] 预计算并缓存所有周的冲突信息
     * 在导入课表后调用，一次性计算 1-25 周的所有课程冲突
     */
    override suspend fun precomputeAndCacheConflicts(courses: List<Course>, semester: String) {
        AppLogger.i(REPO_TAG, "========== [v74] 预计算冲突开始 ==========")
        AppLogger.i(REPO_TAG, "课程数: ${courses.size}, 学期: $semester")

        if (courses.isEmpty()) {
            AppLogger.w(REPO_TAG, "课程列表为空，跳过预计算")
            userPreferences.clearConflictCache(semester)
            return
        }

        val maxWeek = courses.maxOfOrNull { it.endWeek } ?: 25
        AppLogger.i(REPO_TAG, "最大周次: $maxWeek")

        val conflictCache = mutableMapOf<Int, Set<Long>>()
        var totalConflicts = 0

        for (week in 1..maxWeek) {
            val weekCourses = courses.filter { it.isWeekInRange(week) }
            if (weekCourses.size < 2) continue

            val conflicts = TimeUtils.findConflicts(weekCourses)
            if (conflicts.isNotEmpty()) {
                conflictCache[week] = conflicts.keys
                totalConflicts += conflicts.keys.size
            }
        }

        // [v123] JSON 序列化 + DataStore 写盘移到 IO 线程（CPU 循环部分由 ViewModel 层 withContext(Default) 覆盖）
        withContext(ioDispatcher) {
            userPreferences.saveConflictCache(semester, conflictCache)
        }

        AppLogger.i(REPO_TAG, "预计算完成: ${conflictCache.size} 周有冲突, 共 $totalConflicts 个冲突标记")
        AppLogger.i(REPO_TAG, "========== [v74] 预计算冲突结束 ==========")
    }

    /**
     * [v74] 获取指定周的冲突课程ID
     */
    override suspend fun getConflictsForWeek(semester: String, week: Int): Set<Long>? {
        val cache = userPreferences.getConflictCache(semester)
        return cache[week]
    }

    /**
     * [v74] 获取所有周的冲突缓存
     */
    override suspend fun getConflictCache(semester: String): Map<Int, Set<Long>> {
        return userPreferences.getConflictCache(semester)
    }

    // ================ 课程编辑相关 ================

    override suspend fun updateCourse(course: Course) {
        courseDao.update(CourseEntity.fromDomainModel(course))
    }

    override suspend fun deleteCourseById(id: Long) {
        courseDao.deleteById(id)
    }

    override suspend fun insertCourse(course: Course): Long {
        return courseDao.insertAndGetId(CourseEntity.fromDomainModel(course))
    }

    override suspend fun getCoursesByName(semester: String, name: String): List<Course> {
        return courseDao.getCoursesByName(semester, name).map { it.toDomainModel() }
    }

    override suspend fun getDistinctTeachers(semester: String): List<String> {
        return courseDao.getDistinctTeachers(semester)
    }

    override suspend fun getDistinctLocations(semester: String): List<String> {
        return courseDao.getDistinctLocations(semester)
    }

    /**
     * [v126] 课程名 → 教室并集（checkin-assist-v2 B1）。
     * v121 拆卡后同课程名多卡（周次不相交、各带各教室），并集即该课全部教室；
     * 供课程下拉预填（B4）与触发匹配回退（LocationSelection fallbackRooms）。
     */
    override suspend fun getCourseRoomUnion(semester: String): Map<String, Set<String>> {
        return courseDao.getBySemester(semester)
            .map { it.toDomainModel() }
            .groupBy({ it.name }, { it.rooms })
            .mapValues { (_, roomsList) -> roomsList.flatten().toSet() }
    }
}
