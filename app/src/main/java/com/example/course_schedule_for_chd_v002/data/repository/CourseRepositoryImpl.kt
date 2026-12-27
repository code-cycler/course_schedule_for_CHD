package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.database.CourseDao
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.remote.parser.EamsExamParser
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.data.remote.parser.TableStructureException
import com.example.course_schedule_for_chd_v002.domain.merge.AdjacentNodeMerger
import com.example.course_schedule_for_chd_v002.domain.merge.CourseMerger
import com.example.course_schedule_for_chd_v002.domain.merge.ScheduleViewFilter
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.CourseTableResponseClassifier
import com.example.course_schedule_for_chd_v002.domain.repository.CourseTableResponseKind
import com.example.course_schedule_for_chd_v002.domain.repository.HeadlessSyncResult
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import com.example.course_schedule_for_chd_v002.domain.repository.RemoteCourses
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import com.example.course_schedule_for_chd_v002.util.HtmlCache
import com.example.course_schedule_for_chd_v002.util.JsonUtils
import com.example.course_schedule_for_chd_v002.util.TimeUtils
import com.example.course_schedule_for_chd_v002.util.WebViewLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * 课程仓库实现
 * 整合网络请求、HTML解析和本地存储
 *
 * 主要职责：
 * - 从教务系统获取课表数据
 * - 解析HTML并存储到本地数据库
 * - 提供本地课程数据访问
 * - [v173] 取数入口收到「登录已过期」时交给静默重登，成功把原请求重发一次。
 *   [v176] 仓库层不再有登录方法：主登录走网页控件，过期后的后台恢复走静默重登协调器
 * - [v189] 四条取数链路都取两张课表：先学生课表，隔一会儿再班级课表，合并后入库
 *   （dual-table-drawer-onboarding 契约层 §2.1、§2.2，构建层 S2）
 */
private const val REPO_TAG = "CourseRepository"

/** [v189] 取学生课表与取班级课表之间的间隔（契约层 §2.1「两张表的先后」，不短于 1.5 秒） */
private const val CLASS_TABLE_GAP_MS = 1500L

/** [v189] 入口页没读到培养层次编号时按本科 */
private const val DEFAULT_PROJECT_ID = "1"

class CourseRepositoryImpl(
    private val eamsApi: EamsApi,
    private val cookieManager: CookieManager,
    private val htmlParser: ScheduleHtmlParser,
    private val userPreferences: UserPreferences,
    private val courseDao: CourseDao,
    // [v173] 静默重登协调器：取数入口收到「登录已过期」时交给它
    private val reloginCoordinator: SilentReloginCoordinator,
    // [v123] 注入式 IO 调度器：冲突缓存 JSON 序列化/写盘移出调用方线程（单测可换 TestDispatcher）
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    // [v189] 两张表之间的等待。平时真等；测试里换成不真等的
    private val classTableDelay: suspend () -> Unit = { delay(CLASS_TABLE_GAP_MS) }
) : ICourseRepository {

    /** [v189] 这次同步班级课表没取到的学期。只在内存里，见 [ICourseRepository.classTableUnavailable] */
    private val _classTableUnavailable = MutableStateFlow<Set<String>>(emptySet())
    override val classTableUnavailable: StateFlow<Set<String>> = _classTableUnavailable.asStateFlow()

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
     * [v164] 课表直读：把只读脚本读出的课表数据转换成课程并入库（构建层 S1 甲）
     *
     * 入库规则：解析出课程才覆盖该学期，结果为空不写库。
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
            // [v189] 最终入库的那份。读不出课表时保持解析结果，不覆盖本地课表
            var saved = entities
            if (entities.isNotEmpty()) {
                // [v189] 登录刚成功：先刷新课表入口页的两个值，再取班级课表，合并之后才覆盖本地。
                // 这条链路外面没有静默重登；真过期了，班级课表按取不到处理
                refreshCourseTableEntryValues()
                val remoteId = resolveRemoteSemesterIdOnce(semester).getOrNull()
                val (merged, _) = mergeClassTable(entities, semester, remoteId)
                    .recoverCatching {
                        markClassTable(semester, fetched = false)
                        keepLocalClassTable(entities, semester) to false
                    }
                    .getOrThrow()
                saved = merged
                courseDao.deleteBySemester(semester)
                courseDao.insertAll(merged)
                WebViewLogger.logDatabaseSave(merged.size, true)
            } else {
                WebViewLogger.logParseDetail("[WARN] Parsing result is empty, not saved to database")
            }

            // 转换为领域模型
            val courses = saved.map { it.toDomainModel() }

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
     * [v191] 获取本地课表，口径等于合并视图里显示的课（过滤掉标了「不上」的安排）
     * @param semester 学期标识
     * @return 课程列表
     */
    override suspend fun getLocalSchedule(semester: String): List<Course> {
        return getCoursesByView(semester, ScheduleView.MERGED)
    }

    /**
     * [v191] 按视图取本地课表（dual-table-drawer-onboarding 契约层 §2.4 第 2 条）
     * 只有合并视图读「不上」记录并过滤；单表视图不读偏好、不过滤
     */
    override suspend fun getCoursesByView(semester: String, view: ScheduleView): List<Course> {
        val all = getAllLocalCourses(semester)
        val skipped = if (view == ScheduleView.MERGED) {
            userPreferences.getSkippedArrangements(semester)
        } else {
            emptySet()
        }
        return ScheduleViewFilter.filter(all, view, skipped)
    }

    /**
     * [v191] 不过滤地取某学期全部本地课程记录，给差异比较与「班级课表取不到时本地顶上」用
     */
    override suspend fun getAllLocalCourses(semester: String): List<Course> {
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
     * 删除课表（[v192] 连带清掉该学期的「不上」记录，契约层 §2.3 第 5 条；待人逐行审查）
     * @param semester 学期标识
     */
    override suspend fun deleteSchedule(semester: String) {
        courseDao.deleteBySemester(semester)
        userPreferences.clearSkippedArrangements(semester)
    }

    /**
     * 清除所有课表数据（[v192] 清掉全部「不上」记录，[v197] 重置首次引导标记；待人逐行审查）
     */
    override suspend fun clearAllSchedules() {
        courseDao.deleteAll()
        userPreferences.clearAllSkippedArrangements()
        userPreferences.resetFirstLaunch()
    }

    override suspend fun getAllSemesters(): List<String> {
        return courseDao.getAllSemesters()
    }

    // ================ [获取新学期] 远程学期抓取 ================

    override suspend fun getRemoteSemesterOptions(): Result<List<SemesterOption>> {
        return try {
            // [Cookie 懒同步] 防御：onCasLoginSuccess 已同步，此处兜底防 Cookie 过期/首次未同步
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            // [v173] 收到「登录已过期」交给静默重登，成功把原请求重发一次
            withRelogin { getRemoteSemesterOptionsOnce() }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 取学期选项。[v173] 只做请求本身，「登录已过期」原样交给 [withRelogin] */
    private suspend fun getRemoteSemesterOptionsOnce(): Result<List<SemesterOption>> =
        eamsApi.getSemesterOptions().map { options ->
            // 只保留 label 能解析为标准本地学期串的
            options.filter { ScheduleHtmlParser.parseSemesterString(it.label) != null }
        }

    override suspend fun fetchSpecifiedSemester(remoteId: String, localSemester: String): Result<Int> {
        return try {
            // [v113] 兜底同步 WebView cookie（与 getRemoteSemesterOptions 一致），防 OkHttp cookieStore 内存丢失
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            // [v173] 收到「登录已过期」交给静默重登，成功把原请求重发一次
            withRelogin { fetchSpecifiedSemesterOnce(remoteId, localSemester) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** [v173] 抓一个学期并入库。只做请求、解析与入库，「登录已过期」原样交给 [withRelogin] */
    private suspend fun fetchSpecifiedSemesterOnce(remoteId: String, localSemester: String): Result<Int> {
        val htmlResult = eamsApi.getCourseTableHtml(remoteId, null)
        if (htmlResult.isFailure) {
            // [Bug1 配套 2026-07-13] 透传 EamsApi 失败原因（getStudentId 失败 / HTTP 错误 / 空响应），
            // 不再笼统报"Cookie 可能已过期"——原误报掩盖了 getStudentId 用错 URL 的真因。
            return Result.failure(htmlResult.exceptionOrNull() ?: Exception("无法获取课表"))
        }
        val html = htmlResult.getOrThrow()
        val entities = htmlParser.parse(html, localSemester)
        if (entities.isEmpty()) {
            // [v158] 登录页判定产出带类型的过期失败；给用户的提示由界面层按类型组织
            return if (looksLikeLoginPage(html)) {
                Result.failure(SessionExpiredException())
            } else {
                Result.success(0)
            }
        }
        // [v189] 取班级课表，合并之后才覆盖本地。登录已过期原样交给 withRelogin
        val (merged, _) = mergeClassTable(entities, localSemester, remoteId).getOrElse { return Result.failure(it) }
        courseDao.deleteBySemester(localSemester)
        courseDao.insertAll(merged)
        val courses = merged.map { it.toDomainModel() }
        precomputeAndCacheConflicts(courses, localSemester)
        // [v113] 不调 saveCurrentSemester：抓指定学期不改"当前学期"（currentSemester 只在同步时设）。
        // 否则 ScheduleViewModel 的"semester == currentSemester"判断失效，非当前学期会误用当前学期开始日期算表头。
        // [跨学期] 例外：需要升级当前学期时由调用方显式调 promoteCurrentSemester（编码 ≥ 推断学期才升级）。
        return Result.success(courses.size)
    }

    // ================ [v125] 静默同步：只读拉取（L1 契约第 1 条） ================

    override suspend fun resolveRemoteSemesterId(semester: String): Result<String> {
        return try {
            // [R5] cookie 兜底同步（对齐 getRemoteSemesterOptions/fetchSpecifiedSemester 的前置动作）
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            // [v173] 这个入口接不接重登由人在开工面板选定：用户点「确认更新」后界面层单独调它
            withRelogin { resolveRemoteSemesterIdOnce(semester) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** [v173] 按学期找编号。只做请求本身，「登录已过期」原样交给 [withRelogin] */
    private suspend fun resolveRemoteSemesterIdOnce(semester: String): Result<String> {
        // [v158] 失败原样透传（含登录已过期的类型），不再压成「无法获取学期列表」
        val options = eamsApi.getSemesterOptions().getOrElse { return Result.failure(it) }
        val remoteId = options.firstOrNull {
            ScheduleHtmlParser.parseSemesterString(it.label) == semester
        }?.remoteId
        return if (remoteId != null) Result.success(remoteId)
        else Result.failure(Exception("教务未找到学期 $semester"))
    }

    override suspend fun fetchRemoteCoursesOnly(semester: String): Result<RemoteCourses> {
        var relogined = false
        return try {
            runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            val (entities, classTableFetched) = withRelogin(onRelogined = { relogined = true }) { fetchRemoteCoursesOnce(semester) }
                .getOrElse { return Result.failure(it) }
            // 零入库、零学期状态写入（契约硬约束：静默检查只读远端）
            Result.success(RemoteCourses(entities.map { it.toDomainModel() }, relogined, classTableFetched))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * [v173] 只读拉取一个学期。零入库、零学期状态写入，「登录已过期」原样交给 [withRelogin]
     * [v189] 学生课表取到后隔一会儿再取班级课表；返回合并之后的一份，加「班级课表这次取到没有」
     */
    private suspend fun fetchRemoteCoursesOnce(semester: String): Result<Pair<List<CourseEntity>, Boolean>> {
        // 找编号这一步用不接重登的那个：外层已经接了，里层再接会多绕一圈
        val remoteId = resolveRemoteSemesterIdOnce(semester).getOrElse { return Result.failure(it) }
        val html = eamsApi.getCourseTableHtml(remoteId, null).getOrElse { return Result.failure(it) }
        val entities = htmlParser.parse(html, semester)
        if (entities.isEmpty()) {
            // 登录页判定（与 fetchSpecifiedSemester 一致）：cookie 过期时教务返回登录页而非课表
            // [v158] 登录页判定产出带类型的过期失败
            return if (looksLikeLoginPage(html)) {
                Result.failure(SessionExpiredException())
            } else {
                Result.success(emptyList<CourseEntity>() to true)
            }
        }
        // [v189] 取班级课表，合并之后返回。登录已过期原样交给 withRelogin
        return mergeClassTable(entities, semester, remoteId)
    }

    /**
     * [v210] 纯接口全链路同步当前学期（不经过网页控件）。
     *
     * 仅在内存 Cookie 缺失时才尝试从网页控件回补，避免旧的网页登录态覆盖刚验证通过的新会话。
     * 首页若触发「请不要过快点击」，自动等待一次后重试。
     * 解析到非空课程才覆盖该学期本地数据，避免空页面误清空课表。
     */
    override suspend fun syncCurrentSemesterHeadless(): Result<HeadlessSyncResult> {
        var relogined = false
        return try {
            if (!cookieManager.hasSessionCookie()) {
                runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            }
            withRelogin(onRelogined = { relogined = true }) {
                syncCurrentSemesterHeadlessOnce(relogined)
            }.map { it.copy(relogined = relogined) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun syncCurrentSemesterHeadlessOnce(reloginedSoFar: Boolean): Result<HeadlessSyncResult> {
        var homeHtml = eamsApi.getHomePageHtml().getOrElse { return Result.failure(it) }
        if (EamsApi.classifyHomePage(homeHtml) == EamsApi.HomePageKind.TooFast) {
            classTableDelay()
            homeHtml = eamsApi.getHomePageHtml().getOrElse { return Result.failure(it) }
        }
        val homeKind = EamsApi.classifyHomePage(homeHtml)
        if (homeKind != EamsApi.HomePageKind.LoggedIn) {
            return Result.failure(SessionExpiredException())
        }
        // [v211] 教务首页有时把教学周放在 AJAX 欢迎片段里，先看首页再看 home!welcome.action，
        // 仍取不到时回退本地/推断学期，避免教学周卡片缺席导致整次同步中止
        var detectedWeekInfo = htmlParser.parseCurrentWeek(homeHtml)
        if (detectedWeekInfo == null) {
            val welcomeHtml = eamsApi.getHomeWelcomeHtml().getOrNull()
            if (welcomeHtml != null) {
                if (EamsApi.classifyHomePage(welcomeHtml) == EamsApi.HomePageKind.NotLoggedIn &&
                    EamsApi.CAS_LOGIN_PAGE_MARKERS.any { welcomeHtml.contains(it) }
                ) {
                    return Result.failure(SessionExpiredException())
                }
                detectedWeekInfo = htmlParser.parseCurrentWeek(welcomeHtml)
            }
        }
        val weekDetectedFromRemote = detectedWeekInfo != null
        val (realSemester, currentWeek) = detectedWeekInfo ?: run {
            val storedSemester = userPreferences.currentSemester.first().takeIf { it.isNotBlank() }
            val today = java.time.LocalDate.now()
            val fallbackSemester = storedSemester
                ?: com.example.course_schedule_for_chd_v002.ui.screens.schedule.inferCurrentSemester(
                    today.year, today.monthValue, today.dayOfMonth
                )
            val fallbackWeek = userPreferences.getSemesterStartDateOnce()
                ?.let { TimeUtils.calculateCurrentWeek(it) }
                ?: userPreferences.getCurrentWeekOnce().coerceAtLeast(1)
            AppLogger.w(REPO_TAG, "[v211] 未从首页/欢迎片段解析出教学周，回退使用学期=$fallbackSemester，周次=$fallbackWeek")
            fallbackSemester to fallbackWeek
        }

        // 访问入口页刷新培养层次与班级课表编号，同时让教务会话认得学生
        refreshCourseTableEntryValues()

        val remoteId = resolveRemoteSemesterIdOnce(realSemester).getOrElse { return Result.failure(it) }
        val tableHtml = eamsApi.getCourseTableHtml(remoteId, null).getOrElse { return Result.failure(it) }
        val entities = htmlParser.parse(tableHtml, realSemester)
        if (entities.isEmpty()) {
            return if (looksLikeLoginPage(tableHtml)) {
                Result.failure(SessionExpiredException())
            } else {
                Result.failure(Exception("教务课表未返回课程数据"))
            }
        }

        withContext(ioDispatcher) { HtmlCache.save(realSemester, tableHtml) }
        val (merged, classTableFetched) = mergeClassTable(entities, realSemester, remoteId)
            .getOrElse { return Result.failure(it) }
        courseDao.deleteBySemester(realSemester)
        courseDao.insertAll(merged)
        val courses = merged.map { it.toDomainModel() }
        precomputeAndCacheConflicts(courses, realSemester)
        AppLogger.i(REPO_TAG, "[v210] 纯接口同步完成：学期=$realSemester，第${currentWeek}周，共${courses.size}条，班级表=$classTableFetched，远程周次=$weekDetectedFromRemote")
        return Result.success(
            HeadlessSyncResult(
                semester = realSemester,
                currentWeek = currentWeek,
                courseCount = courses.size,
                classTableFetched = classTableFetched,
                relogined = reloginedSoFar,
                weekDetectedFromRemote = weekDetectedFromRemote
            )
        )
    }

    /**
     * [v211] 纯接口抓取全部批次考试安排并解析（基于 2026-12-28 真机实测结构）。
     */
    override suspend fun fetchRemoteExams(semester: String): Result<EamsExamParser.ParseResult> {
        return try {
            if (!cookieManager.hasSessionCookie()) {
                runCatching { cookieManager.syncFromWebView(Constants.EamsUrls.HOME_PAGE) }
            }
            withRelogin { fetchRemoteExamsOnce(semester) }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun fetchRemoteExamsOnce(semester: String): Result<EamsExamParser.ParseResult> {
        val html = eamsApi.getExamTableHtml("0").getOrElse { return Result.failure(it) }
        if (EamsExamParser.looksLikeLoginPage(html)) {
            return Result.failure(SessionExpiredException())
        }
        val parsed = EamsExamParser.parse(html, semester)
        if (parsed.totalRows == 0 && !html.contains("gridtable")) {
            // 非表格页面通常是会话过期提示或频控
            if (html.contains("过快")) return Result.failure(Exception("操作过快，请稍后再试"))
            return Result.failure(SessionExpiredException())
        }
        return Result.success(parsed)
    }

    /**
     * [v173] 取数入口的公共外壳（构建层 S3a 触发点）：收到「登录已过期」就交给静默重登，
     * 成功后把原请求重发一次。
     *
     * - 别的失败原样返回，不调重登。
     * - 重登没成功：返回带原因的「登录已过期」，原因由协调器的结果映射。
     * - 重发又过期：按失败处理，原因记 [ReloginFailure.UNKNOWN]（构建层：再过期按失败处理）。
     * - 重发遇到别的失败（如网络异常）：原样返回，由调用方按异常类型分类。
     * - 只重发 [request] 本身。取数前从网页控件同步登录态那一步不在里面：
     *   重登成功后应用那份已是新的，重发时再同步，网页控件里的旧登录态可能把它盖掉。
     * - [onRelogined] 在重登成功后调一次，调用方据此留痕。
     */
    private suspend fun <T> withRelogin(
        onRelogined: () -> Unit = {},
        request: suspend () -> Result<T>,
    ): Result<T> {
        val first = request()
        val expired = first.exceptionOrNull() as? SessionExpiredException ?: return first
        val outcome = reloginCoordinator.ensureLoggedIn()
        if (outcome !is ReloginOutcome.Success) {
            return Result.failure(SessionExpiredException(outcome.toFailure() ?: ReloginFailure.UNKNOWN))
        }
        onRelogined()
        val second = request()
        val again = second.exceptionOrNull() as? SessionExpiredException ?: return second
        return Result.failure(SessionExpiredException(ReloginFailure.UNKNOWN))
    }

    // ================ [v189] 双课表：取班级课表并与学生课表合并（构建层 S2） ================

    /**
     * 取班级课表，与学生课表合并。四条取数链路在入库或返回之前都走这里。
     *
     * 学生课表在前、班级课表在后，中间隔 [CLASS_TABLE_GAP_MS]，两张表不并发。
     * 班级课表取不到不影响学生课表：本地原有的班级来源记录顶上，这一轮记成「没取到」，
     * 课表页据此给轻提示（见 [ICourseRepository.classTableUnavailable]）。
     *
     * @param studentEntities 这次取到的学生课表
     * @param semester 本地学期标识
     * @param remoteSemesterId 教务的学期编号，取班级课表时带上；拿不到传 null
     * @return 合并后的课程实体，加「班级课表这次取到没有」。
     *   失败只会是登录已过期，交给 [withRelogin]；别的取不到都转成「没取到」
     */
    private suspend fun mergeClassTable(
        studentEntities: List<CourseEntity>,
        semester: String,
        remoteSemesterId: String?,
    ): Result<Pair<List<CourseEntity>, Boolean>> {
        // 这轮按「没取到」收尾：记一笔，本地原有的班级来源记录顶上
        suspend fun unavailable(): Result<Pair<List<CourseEntity>, Boolean>> {
            markClassTable(semester, fetched = false)
            return Result.success(keepLocalClassTable(studentEntities, semester) to false)
        }

        // 本机没有班级课表的编号：请求发不出去，直接算取不到
        val classTableId = userPreferences.getClassTableIdOnce()?.takeIf { it.isNotBlank() }
            ?: return unavailable()
        val projectId = userPreferences.getProjectIdOnce()?.takeIf { it.isNotBlank() } ?: DEFAULT_PROJECT_ID

        classTableDelay()

        // 接口层只分成功与失败（HTTP 异常、回应为空）。失败算取不到，不是登录过期
        val html = eamsApi.getClassCourseTableHtml(classTableId, projectId, remoteSemesterId)
            .getOrElse { return unavailable() }

        val classEntities = when (CourseTableResponseClassifier.classify(html)) {
            CourseTableResponseKind.OK -> runCatching { htmlParser.parse(html, semester) }
                // 班级课表读不懂不该连累学生课表。日志只记异常类名，不记文字
                .getOrElse {
                    AppLogger.w(REPO_TAG, "[v189] 班级课表解析出错（${it.javaClass.simpleName}），按取不到处理")
                    return unavailable()
                }
            // 「没有权限」页和出错页是明确的取不到，不是登录过期
            CourseTableResponseKind.NO_PERMISSION, CourseTableResponseKind.ERROR_PAGE -> return unavailable()
            // 没有课表定义或空白：只凭「登录」「cas」判登录过期；
            // 缺 TaskActivity/table0 的提示页（如「请不要过快点击」）或空白页算取不到，不触发静默重登
            CourseTableResponseKind.NO_TABLE, CourseTableResponseKind.OTHER ->
                return if (looksLikeClassTableLoginPage(html)) Result.failure(SessionExpiredException()) else unavailable()
        }

        // [v199] 班级课表接口可能把连续两节拆成两个单节块，合并前先把相邻同业务字段的记录合成一张大卡
        val normalizedClassCourses = AdjacentNodeMerger.merge(
            classEntities.map { it.toDomainModel() }
        )
        val merged = CourseMerger.merge(
            studentEntities.map { it.toDomainModel() },
            normalizedClassCourses,
        ).map { CourseEntity.fromDomainModel(it) }
        AppLogger.i(
            REPO_TAG,
            "[v189] 班级课表取到：学生 ${studentEntities.size} 条，班级 ${classEntities.size} 条，合并后 ${merged.size} 条"
        )
        markClassTable(semester, fetched = true)
        return Result.success(merged to true)
    }

    /**
     * 班级课表没取到时：本地原有的、来源是班级课表或两张表都有的记录，顶替这次没取到的班级课表，
     * 与学生课表合并。本地一条都没有，就只剩学生课表
     */
    private suspend fun keepLocalClassTable(studentEntities: List<CourseEntity>, semester: String): List<CourseEntity> {
        // [v191] 用不过滤的取课函数：标了「不上」的班级来源记录同样要参与顶替，不能被滤掉
        val localClassSide = getAllLocalCourses(semester)
            .filter { it.source == CourseSource.CLASS || it.source == CourseSource.BOTH }
        if (localClassSide.isEmpty()) return studentEntities
        val merged = CourseMerger.merge(
            studentEntities.map { it.toDomainModel() },
            localClassSide,
        ).map { CourseEntity.fromDomainModel(it) }
        AppLogger.i(REPO_TAG, "[v189] 班级课表没取到：本地保留 ${localClassSide.size} 条班级来源的记录")
        return merged
    }

    /** 这一轮班级课表取到没有。取到了就从集合里移出，没取到就加进去 */
    private fun markClassTable(semester: String, fetched: Boolean) {
        _classTableUnavailable.update { if (fetched) it - semester else it + semester }
    }

    /**
     * 登录同步时刷新课表入口页的两个值（构建层 S2「每次登录同步时刷新」）。
     * 读不到就不动偏好里的旧值；请求失败不阻塞同步，后面自然按「班级课表取不到」处理
     */
    private suspend fun refreshCourseTableEntryValues() {
        val values = runCatching { eamsApi.getCourseTableEntryValues() }.getOrNull()?.getOrNull() ?: return
        values.projectId?.let { userPreferences.saveProjectId(it) }
        values.classTableId?.let { userPreferences.saveClassTableId(it) }
    }

    /** [v158] 登录页判定，学生课表链路共用：cookie 过期时教务返回登录页而非课表 */
    private fun looksLikeLoginPage(html: String): Boolean =
        html.contains("登录") || html.contains("cas") ||
            (!html.contains("TaskActivity") && !html.contains("table0"))

    /** [v190] 班级课表专用的登录页判定：仅凭明确登录关键词，避免空白页或频控提示页误判过期 */
    private fun looksLikeClassTableLoginPage(html: String): Boolean =
        html.contains("登录") || html.contains("cas")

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
    override suspend fun exportScheduleToJson(semester: String): String {
        // [v194] 导出使用不过滤的全部课程：避免标了「不上」的课在备份与比对里丢失（待人逐行审查）
        val courses = getAllLocalCourses(semester)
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
        // [v191] 经合并视图口径读课表，签到辅助不各自改（契约层 §2.4 第 4 条）
        return getLocalSchedule(semester)
            .groupBy({ it.name }, { it.rooms })
            .mapValues { (_, roomsList) -> roomsList.flatten().toSet() }
    }
}
