package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.database.CourseDao
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi.CourseTableEntryValues
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.data.remote.parser.TableStructureException
import com.example.course_schedule_for_chd_v002.domain.merge.ArrangementFingerprint
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.util.HtmlCache
import com.example.course_schedule_for_chd_v002.util.TestDataFactory
import io.mockk.Ordering
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.just
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * CourseRepositoryImpl 单元测试
 *
 * 重点测 [获取新学期] 链路：
 * - getRemoteSemesterOptions（label 过滤、failure 传播）
 * - fetchSpecifiedSemester（成功入库 / Cookie 过期 / 真无课 / eamsApi 失败）
 * - clearAllSchedules
 * - [v170] 解析失败缓存：课表直读入口读到就存，旧的两个入口不再写
 * - [v173] 取数入口的外壳：收到「登录已过期」交给静默重登，成功把原请求重发一次
 * - [v176] 仓库层登录方法已删，构造不再需要登录客户端
 * - [v189] 双课表：四条链路都取两张表，班级课表取不到的分流
 */
class CourseRepositoryImplTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var eamsApi: EamsApi
    private lateinit var cookieManager: CookieManager
    private lateinit var htmlParser: ScheduleHtmlParser
    private lateinit var userPreferences: UserPreferences
    private lateinit var courseDao: CourseDao
    private lateinit var reloginCoordinator: SilentReloginCoordinator
    private lateinit var repository: CourseRepositoryImpl

    @Before
    fun setup() {
        eamsApi = mockk(relaxed = true)
        cookieManager = mockk(relaxed = true)
        htmlParser = mockk(relaxed = true)
        userPreferences = mockk(relaxed = true)
        courseDao = mockk(relaxed = true)
        reloginCoordinator = mockk()
        // 默认替身答「未配置」，等于没接重登。用到重登的用例单独设定
        coEvery { reloginCoordinator.ensureLoggedIn() } returns ReloginOutcome.NotConfigured
        // [v189] 默认替身：本机没有班级课表的编号，取班级课表直接算取不到；两张表之间不真等。
        // 用到班级课表的用例单独设定
        coEvery { userPreferences.getClassTableIdOnce() } returns null
        coEvery { userPreferences.getProjectIdOnce() } returns null
        coEvery { eamsApi.getCourseTableEntryValues() } returns Result.success(CourseTableEntryValues(null, null))
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(emptyList())
        repository = CourseRepositoryImpl(
            eamsApi, cookieManager, htmlParser, userPreferences, courseDao, reloginCoordinator,
            classTableDelay = {},
        )
        HtmlCache.reset()
        HtmlCache.init(tmp.newFolder("files"))
    }

    @After
    fun tearDown() {
        HtmlCache.reset()
    }

    // ================ getRemoteSemesterOptions ================

    @Test
    fun `getRemoteSemesterOptions filters out non-parseable labels`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(listOf(
            SemesterOption("222", "2025-2026学年第1学期"),  // 标准学期，保留
            SemesterOption("202", "2024-2025学年第2学期"),  // 标准学期，保留
            SemesterOption("99", "小学期"),                  // 非标准，过滤
            SemesterOption("100", "暑期学校")               // 非标准，过滤
        ))
        val result = repository.getRemoteSemesterOptions()
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrNull()!!.size)
    }

    @Test
    fun `getRemoteSemesterOptions propagates eamsApi failure`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(Exception("登录已过期"))
        val result = repository.getRemoteSemesterOptions()
        assertTrue(result.isFailure)
        assertEquals("登录已过期", result.exceptionOrNull()!!.message)
    }

    @Test
    fun `getRemoteSemesterOptions returns empty when eamsApi returns empty`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(emptyList())
        val result = repository.getRemoteSemesterOptions()
        assertTrue(result.isSuccess)
        assertTrue(result.getOrNull()!!.isEmpty())
    }

    // ================ clearAllSchedules ================

    @Test
    fun `clearAllSchedules calls courseDao deleteAll`() = runTest {
        repository.clearAllSchedules()
        coVerify(exactly = 1) { courseDao.deleteAll() }
    }

    // ================ fetchSpecifiedSemester ================

    @Test
    fun `fetchSpecifiedSemester success parses html, replaces and returns count`() = runTest {
        val html = "<html>课表 TaskActivity table0 内容</html>"
        val local = "2025-2026-1"
        coEvery { eamsApi.getCourseTableHtml("222", null) } returns Result.success(html)
        val entity = CourseEntity.fromDomainModel(
            TestDataFactory.createCourse(name = "Math", semester = local)
        )
        every { htmlParser.parse(html, local) } returns listOf(entity)
        coEvery { courseDao.deleteBySemester(local) } just Runs
        coEvery { courseDao.insertAll(any()) } just Runs

        val result = repository.fetchSpecifiedSemester("222", local)

        assertTrue(result.isSuccess)
        assertEquals(1, result.getOrNull())
        coVerify(ordering = Ordering.ORDERED) {
            courseDao.deleteBySemester(local)
            courseDao.insertAll(any())
        }
        // [v113] fetchSpecifiedSemester 不再调 saveCurrentSemester（抓指定学期不改当前学期，
        // 否则 ScheduleViewModel 的"semester == currentSemester"判断失效，非当前学期会误用当前学期开始日期算表头）
        coVerify(exactly = 0) { userPreferences.saveCurrentSemester(local) }
    }

    @Test
    fun `fetchSpecifiedSemester returns failure when cookie expired (login page)`() = runTest {
        val html = "<html>请登录 cas 统一身份认证</html>"
        coEvery { eamsApi.getCourseTableHtml("222", null) } returns Result.success(html)
        every { htmlParser.parse(html, any()) } returns emptyList()

        val result = repository.fetchSpecifiedSemester("222", "2025-2026-1")

        assertTrue(result.isFailure)
        // [v158] 不再只看报错文字：必须是带类型的过期失败
        assertTrue(result.exceptionOrNull() is SessionExpiredException)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("登录已过期"))
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    @Test
    fun `fetchSpecifiedSemester returns success 0 when semester genuinely has no courses`() = runTest {
        // 课表页结构正常（含 TaskActivity/table0），但该学期确实无课
        val html = "<html>课表 TaskActivity table0 空课表</html>"
        coEvery { eamsApi.getCourseTableHtml("222", null) } returns Result.success(html)
        every { htmlParser.parse(html, any()) } returns emptyList()

        val result = repository.fetchSpecifiedSemester("222", "2025-2026-1")

        assertTrue(result.isSuccess)
        assertEquals(0, result.getOrNull())
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    @Test
    fun `fetchSpecifiedSemester returns failure when eamsApi fails`() = runTest {
        coEvery { eamsApi.getCourseTableHtml(any(), any()) } returns Result.failure(Exception("网络错误"))

        val result = repository.fetchSpecifiedSemester("222", "2025-2026-1")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    // ================ [v158] 登录已过期类型：产出与透传 ================
    //
    // 过期类型要穿过三处不被压扁：学期列表失败、课表页失败、学期编号解析失败。
    // 两处登录页判定改成产出这个类型。

    private val spring2026 = "2025-2026-2"
    private val spring2026Options = listOf(SemesterOption("242", "2025-2026学年第2学期"))

    @Test
    fun `getRemoteSemesterOptions propagates SessionExpiredException`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(SessionExpiredException())

        val result = repository.getRemoteSemesterOptions()

        // 类型不变；原因档是协调器的答复（默认替身答「未配置」）
        val expired = result.exceptionOrNull() as SessionExpiredException
        assertEquals(ReloginFailure.NOT_CONFIGURED, expired.failure)
    }

    @Test
    fun `resolveRemoteSemesterId propagates SessionExpiredException from semester list`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(SessionExpiredException())

        val result = repository.resolveRemoteSemesterId(spring2026)

        // 没有被换成「无法获取学期列表」
        val expired = result.exceptionOrNull() as SessionExpiredException
        assertEquals(ReloginFailure.NOT_CONFIGURED, expired.failure)
    }

    @Test
    fun `resolveRemoteSemesterId passes through other failures unchanged`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(java.io.IOException("网络错误"))

        val result = repository.resolveRemoteSemesterId(spring2026)

        assertEquals("网络错误", result.exceptionOrNull()!!.message)
    }

    @Test
    fun `fetchRemoteCoursesOnly propagates SessionExpiredException from semester list`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(SessionExpiredException())

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        assertTrue(result.exceptionOrNull() is SessionExpiredException)
        coVerify(exactly = 0) { eamsApi.getCourseTableHtml(any(), any()) }
    }

    @Test
    fun `fetchRemoteCoursesOnly propagates SessionExpiredException from course table html`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.failure(SessionExpiredException())

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        // 没有被换成「无法获取课表」
        val expired = result.exceptionOrNull() as SessionExpiredException
        assertEquals(ReloginFailure.NOT_CONFIGURED, expired.failure)
    }

    @Test
    fun `fetchRemoteCoursesOnly passes through other failures from course table html`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.failure(java.io.IOException("网络错误"))

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        assertEquals("网络错误", result.exceptionOrNull()!!.message)
    }

    @Test
    fun `fetchRemoteCoursesOnly returns SessionExpiredException when login page`() = runTest {
        val html = "<html>请登录 cas 统一身份认证</html>"
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.success(html)
        every { htmlParser.parse(html, spring2026) } returns emptyList()

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        assertTrue(result.exceptionOrNull() is SessionExpiredException)
    }

    @Test
    fun `fetchRemoteCoursesOnly returns empty list when semester genuinely has no courses`() = runTest {
        val html = "<html>课表 TaskActivity table0 空课表</html>"
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.success(html)
        every { htmlParser.parse(html, spring2026) } returns emptyList()

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        // 课表页结构正常只是没课：不能误判成登录过期
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().courses.isEmpty())
    }

    // ================ [v173] 取数入口的外壳（构建层 S3a 触发点） ================
    //
    // 四个入口收到「登录已过期」：交给协调器，成功就把原请求重发一次，再过期按失败处理。
    // 别的失败不调协调器。重发不再从网页控件同步登录态。

    private val loginPageHtml = "<html>请登录 cas 统一身份认证</html>"

    private fun stubReloginSuccess() {
        coEvery { reloginCoordinator.ensureLoggedIn() } returns ReloginOutcome.Success(recent = false)
    }

    @Test
    fun `semester options are requested again after a successful relogin`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returnsMany listOf(
            Result.failure(SessionExpiredException()),
            Result.success(spring2026Options),
        )
        stubReloginSuccess()

        val result = repository.getRemoteSemesterOptions()

        assertEquals(spring2026Options, result.getOrThrow())
        coVerify(exactly = 1) { reloginCoordinator.ensureLoggedIn() }
        coVerify(exactly = 2) { eamsApi.getSemesterOptions() }
        // 从网页控件同步登录态只在第一次取数前做一次
        coVerify(exactly = 1) { cookieManager.syncFromWebView(any()) }
    }

    @Test
    fun `a specified semester is fetched again after a successful relogin and stored once`() = runTest {
        val html = "<html>课表 TaskActivity table0 内容</html>"
        val entity = CourseEntity.fromDomainModel(TestDataFactory.createCourse(name = "Math", semester = spring2026))
        coEvery { eamsApi.getCourseTableHtml("242", null) } returnsMany listOf(
            Result.success(loginPageHtml),
            Result.success(html),
        )
        every { htmlParser.parse(loginPageHtml, spring2026) } returns emptyList()
        every { htmlParser.parse(html, spring2026) } returns listOf(entity)
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(any()) } just Runs
        stubReloginSuccess()

        val result = repository.fetchSpecifiedSemester("242", spring2026)

        assertEquals(1, result.getOrThrow())
        coVerify(exactly = 1) { courseDao.insertAll(any()) }
        coVerify(exactly = 2) { eamsApi.getCourseTableHtml("242", null) }
    }

    @Test
    fun `the remote semester id is resolved again after a successful relogin`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returnsMany listOf(
            Result.failure(SessionExpiredException()),
            Result.success(spring2026Options),
        )
        stubReloginSuccess()

        val result = repository.resolveRemoteSemesterId(spring2026)

        assertEquals("242", result.getOrThrow())
        coVerify(exactly = 1) { reloginCoordinator.ensureLoggedIn() }
    }

    @Test
    fun `read only fetch marks the relogin and never writes the database`() = runTest {
        val html = "<html>课表 TaskActivity table0 内容</html>"
        val entity = CourseEntity.fromDomainModel(TestDataFactory.createCourse(name = "Math", semester = spring2026))
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } returnsMany listOf(
            Result.success(loginPageHtml),
            Result.success(html),
        )
        every { htmlParser.parse(loginPageHtml, spring2026) } returns emptyList()
        every { htmlParser.parse(html, spring2026) } returns listOf(entity)
        stubReloginSuccess()

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        val remote = result.getOrThrow()
        assertTrue(remote.relogined)
        assertEquals(1, remote.courses.size)
        coVerify(exactly = 0) { courseDao.deleteBySemester(any()) }
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    @Test
    fun `read only fetch does not mark a relogin when none happened`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.success("<html>课表 TaskActivity table0 空课表</html>")
        every { htmlParser.parse(any(), spring2026) } returns emptyList()

        val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()

        assertFalse(remote.relogined)
        coVerify(exactly = 0) { reloginCoordinator.ensureLoggedIn() }
    }

    @Test
    fun `a failed relogin is returned as session expired carrying its reason and nothing is resent`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(SessionExpiredException())
        coEvery { reloginCoordinator.ensureLoggedIn() } returns ReloginOutcome.Suspended(SuspendReason.WRONG_PASSWORD)

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        val expired = result.exceptionOrNull() as SessionExpiredException
        assertEquals(ReloginFailure.WRONG_PASSWORD, expired.failure)
        coVerify(exactly = 1) { eamsApi.getSemesterOptions() }
        coVerify(exactly = 0) { eamsApi.getCourseTableHtml(any(), any()) }
    }

    @Test
    fun `every failed relogin outcome maps to its own reason`() = runTest {
        val cases = listOf(
            ReloginOutcome.NotConfigured to ReloginFailure.NOT_CONFIGURED,
            ReloginOutcome.Suspended(SuspendReason.CAPTCHA_REQUIRED) to ReloginFailure.CAPTCHA_REQUIRED,
            ReloginOutcome.Suspended(SuspendReason.PAGE_CHANGED) to ReloginFailure.PAGE_CHANGED,
            ReloginOutcome.Suspended(null) to ReloginFailure.SUSPENDED,
            ReloginOutcome.Cooling(until = 1L) to ReloginFailure.COOLING,
            ReloginOutcome.Network to ReloginFailure.NETWORK,
            ReloginOutcome.Unknown to ReloginFailure.UNKNOWN,
        )
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(SessionExpiredException())

        cases.forEach { (outcome, failure) ->
            coEvery { reloginCoordinator.ensureLoggedIn() } returns outcome
            val expired = repository.getRemoteSemesterOptions().exceptionOrNull() as SessionExpiredException
            assertEquals(outcome.toString(), failure, expired.failure)
        }
    }

    @Test
    fun `a second expiry after a successful relogin is a failure with reason unknown`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(SessionExpiredException())
        stubReloginSuccess()

        val result = repository.getRemoteSemesterOptions()

        val expired = result.exceptionOrNull() as SessionExpiredException
        assertEquals(ReloginFailure.UNKNOWN, expired.failure)
        // 每次取数最多重登一次、最多请求两次
        coVerify(exactly = 1) { reloginCoordinator.ensureLoggedIn() }
        coVerify(exactly = 2) { eamsApi.getSemesterOptions() }
    }

    @Test
    fun `a network error on the resent request is returned as is`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returnsMany listOf(
            Result.failure(SessionExpiredException()),
            Result.failure(java.io.IOException("网络错误")),
        )
        stubReloginSuccess()

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        assertTrue(result.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun `other failures never reach the coordinator`() = runTest {
        coEvery { eamsApi.getSemesterOptions() } returns Result.failure(java.io.IOException("网络错误"))

        val result = repository.fetchRemoteCoursesOnly(spring2026)

        assertTrue(result.exceptionOrNull() is java.io.IOException)
        coVerify(exactly = 0) { reloginCoordinator.ensureLoggedIn() }
    }

    // ================ [v170] 解析失败缓存：课表直读入口读到就存（构建层 S2 收尾第 3 条） ================

    private val tableJson = """{"unitCount":11,"total":77,"cells":[]}"""

    private fun stubSaveOk() {
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(any()) } just Runs
    }

    @Test
    fun `table object entry saves the raw table data before parsing`() = runTest {
        val entity = CourseEntity.fromDomainModel(TestDataFactory.createCourse(name = "课程甲", semester = spring2026))
        every { htmlParser.parseTableObject(tableJson, spring2026) } returns listOf(entity)
        stubSaveOk()

        val result = repository.parseTableObjectToCourses(tableJson, spring2026)

        assertTrue(result.isSuccess)
        // 存的是原文，不打码
        assertEquals(tableJson, HtmlCache.getTableData(spring2026))
    }

    @Test
    fun `the raw table data is still cached when parsing fails and the database is untouched`() = runTest {
        every { htmlParser.parseTableObject(tableJson, spring2026) } throws TableStructureException()

        val result = repository.parseTableObjectToCourses(tableJson, spring2026)

        assertTrue(result.exceptionOrNull() is TableStructureException)
        assertEquals(tableJson, HtmlCache.getTableData(spring2026))
        coVerify(exactly = 0) { courseDao.deleteBySemester(any()) }
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    // ================ [v189] 双课表：四条链路都取两张表，班级课表取不到的分流（构建层 S2） ================
    //
    // 编造的编号：班级课表 4321，培养层次 1。学生课表在前，隔一会儿再取班级课表，合并之后才入库或返回。
    // 班级课表取不到时学生课表照常：本地原有的班级来源记录顶上，这一轮记成「没取到」。

    /** 学生课表的回应（非空课表） */
    private val studentTableHtml = "<html>课表 TaskActivity table0 内容</html>"
    /** 班级课表的回应：有课表定义 */
    private val classTableHtml = """<html>课表 TaskActivity table0 <script>new CourseTable("x");</script></html>"""
    /** 明确的取不到：「没有权限」页、出错页 */
    private val refusedHtmls = listOf("<html>没有权限</html>", "<html>Error happened</html>")
    /** 有课表的壳，没有课表定义，也不像登录页 */
    private val noTableHtml = "<html>table0 别的内容</html>"

    private val classTableId = "4321"
    private val projectId = "1"

    private val studentCourse = CourseEntity.fromDomainModel(
        TestDataFactory.createCourse(id = 1, name = "高等数学", semester = spring2026)
    )
    /** 只在班级课表里的一门：名字、教师、教室、星期都与学生那门不同 */
    private val classOnlyCourse = CourseEntity.fromDomainModel(
        TestDataFactory.createCourse(
            id = 2, name = "专业导论", teacher = "李老师", location = "B202",
            dayOfWeek = DayOfWeek.TUESDAY, semester = spring2026,
        )
    )

    /** 本机存着班级课表的编号，学期列表答得上来 */
    private fun stubClassTableLookup() {
        coEvery { userPreferences.getClassTableIdOnce() } returns classTableId
        coEvery { userPreferences.getProjectIdOnce() } returns projectId
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
    }

    /** 学生课表取得到：接口与解析都备好 */
    private fun stubStudentTableOk() {
        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.success(studentTableHtml)
        every { htmlParser.parse(studentTableHtml, spring2026) } returns listOf(studentCourse)
    }

    private fun storedSource(entity: CourseEntity): CourseSource = CourseSource.fromStoredValue(entity.source)

    @Test
    fun `login sync fetches the class table, stores the merged schedule and refreshes the two values`() = runTest {
        stubClassTableLookup()
        every { htmlParser.parseTableObject(tableJson, spring2026) } returns listOf(studentCourse)
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returns Result.success(classTableHtml)
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(classOnlyCourse)
        coEvery { eamsApi.getCourseTableEntryValues() } returns Result.success(CourseTableEntryValues(projectId, classTableId))
        val stored = slot<List<CourseEntity>>()
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(capture(stored)) } just Runs

        val result = repository.parseTableObjectToCourses(tableJson, spring2026)

        assertEquals(listOf("高等数学", "专业导论"), result.getOrThrow().map { it.name })
        assertEquals(listOf(CourseSource.STUDENT, CourseSource.CLASS), stored.captured.map(::storedSource))
        coVerify(exactly = 1) { userPreferences.saveProjectId(projectId) }
        coVerify(exactly = 1) { userPreferences.saveClassTableId(classTableId) }
        assertTrue(repository.classTableUnavailable.value.isEmpty())
    }

    @Test
    fun `login sync stores the student schedule alone when no class table id is saved`() = runTest {
        every { htmlParser.parseTableObject(tableJson, spring2026) } returns listOf(studentCourse)
        val stored = slot<List<CourseEntity>>()
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(capture(stored)) } just Runs

        val result = repository.parseTableObjectToCourses(tableJson, spring2026)

        assertEquals(listOf("高等数学"), result.getOrThrow().map { it.name })
        assertEquals(listOf(studentCourse), stored.captured)
        // 没有编号就不发请求
        coVerify(exactly = 0) { eamsApi.getClassCourseTableHtml(any(), any(), any()) }
        assertEquals(setOf(spring2026), repository.classTableUnavailable.value)
    }

    @Test
    fun `login sync keeps the saved values when the entry page cannot be read`() = runTest {
        every { htmlParser.parseTableObject(tableJson, spring2026) } returns listOf(studentCourse)
        coEvery { eamsApi.getCourseTableEntryValues() } returns Result.failure(java.io.IOException("boom"))
        stubSaveOk()

        val result = repository.parseTableObjectToCourses(tableJson, spring2026)

        // 入口页读不到不阻塞同步
        assertEquals(1, result.getOrThrow().size)
        coVerify(exactly = 0) { userPreferences.saveProjectId(any()) }
        coVerify(exactly = 0) { userPreferences.saveClassTableId(any()) }
    }

    @Test
    fun `a course on both tables is stored once and marked as from both`() = runTest {
        stubClassTableLookup()
        every { htmlParser.parseTableObject(tableJson, spring2026) } returns listOf(studentCourse)
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returns Result.success(classTableHtml)
        // 班级课表里也有同一门：编号不同，其余七样全同
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(
            CourseEntity.fromDomainModel(studentCourse.toDomainModel().copy(id = 9))
        )
        val stored = slot<List<CourseEntity>>()
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(capture(stored)) } just Runs

        repository.parseTableObjectToCourses(tableJson, spring2026).getOrThrow()

        assertEquals(1, stored.captured.size)
        assertEquals(CourseSource.BOTH, stored.captured.single().let(::storedSource))
    }

    @Test
    fun `a class table that cannot be parsed means not fetched and the student schedule is still stored`() = runTest {
        stubClassTableLookup()
        every { htmlParser.parseTableObject(tableJson, spring2026) } returns listOf(studentCourse)
        coEvery { eamsApi.getClassCourseTableHtml(any(), any(), any()) } returns Result.success(classTableHtml)
        every { htmlParser.parse(classTableHtml, spring2026) } throws TableStructureException()
        val stored = slot<List<CourseEntity>>()
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(capture(stored)) } just Runs

        val result = repository.parseTableObjectToCourses(tableJson, spring2026)

        assertEquals(listOf("高等数学"), result.getOrThrow().map { it.name })
        assertEquals(listOf(studentCourse), stored.captured)
        assertEquals(setOf(spring2026), repository.classTableUnavailable.value)
    }

    @Test
    fun `a specified semester is merged with the class table before the local schedule is replaced`() = runTest {
        stubClassTableLookup()
        stubStudentTableOk()
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returns Result.success(classTableHtml)
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(classOnlyCourse)
        val stored = slot<List<CourseEntity>>()
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs
        coEvery { courseDao.insertAll(capture(stored)) } just Runs

        val result = repository.fetchSpecifiedSemester("242", spring2026)

        assertEquals(2, result.getOrThrow())
        assertEquals(listOf("高等数学", "专业导论"), stored.captured.map { it.name })
        assertEquals(listOf(CourseSource.STUDENT, CourseSource.CLASS), stored.captured.map(::storedSource))
        // 覆盖本地一定在取到班级课表之后
        coVerify(ordering = Ordering.ORDERED) {
            eamsApi.getClassCourseTableHtml(classTableId, projectId, "242")
            courseDao.deleteBySemester(spring2026)
        }
        assertTrue(repository.classTableUnavailable.value.isEmpty())
    }

    @Test
    fun `read only fetch returns the merged schedule, marks the class table fetched and writes nothing`() = runTest {
        stubClassTableLookup()
        stubStudentTableOk()
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returns Result.success(classTableHtml)
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(classOnlyCourse)

        val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()

        assertEquals(listOf("高等数学", "专业导论"), remote.courses.map { it.name })
        assertTrue(remote.classTableFetched)
        assertFalse(remote.relogined)
        assertTrue(repository.classTableUnavailable.value.isEmpty())
        coVerify(exactly = 0) { courseDao.deleteBySemester(any()) }
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    @Test
    fun `a refusal, an error page, a failed request or a page without a table all mean not fetched`() = runTest {
        stubClassTableLookup()
        stubStudentTableOk()
        // 本地原有的班级来源记录：取不到时顶上
        coEvery { courseDao.getBySemester(spring2026) } returns listOf(
            CourseEntity.fromDomainModel(classOnlyCourse.toDomainModel().copy(source = CourseSource.CLASS))
        )
        val answers: List<Result<String>> = listOf(
            Result.success(refusedHtmls[0]),
            Result.success(refusedHtmls[1]),
            Result.failure(java.io.IOException("boom")),
            Result.success(noTableHtml),
            Result.success(""),
            Result.success("<html>请不要过快点击</html>"),
        )
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returnsMany answers

        repeat(answers.size) {
            val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()
            assertFalse(remote.classTableFetched)
            // 学生课表照常，本地班级那门顶上
            assertEquals(listOf("高等数学", "专业导论"), remote.courses.map { it.name })
            assertEquals(listOf(CourseSource.STUDENT, CourseSource.CLASS), remote.courses.map { it.source })
            assertEquals(setOf(spring2026), repository.classTableUnavailable.value)
        }
        // 这些都不是登录过期：不调静默重登
        coVerify(exactly = 0) { reloginCoordinator.ensureLoggedIn() }
        coVerify(exactly = 0) { courseDao.deleteBySemester(any()) }
        coVerify(exactly = 0) { courseDao.insertAll(any()) }
    }

    @Test
    fun `a login page from the class table request goes through relogin and the request is resent`() = runTest {
        stubClassTableLookup()
        stubStudentTableOk()
        stubReloginSuccess()
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returnsMany listOf(
            Result.success(loginPageHtml),
            Result.success(classTableHtml),
        )
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(classOnlyCourse)

        val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()

        assertTrue(remote.relogined)
        assertTrue(remote.classTableFetched)
        assertEquals(2, remote.courses.size)
        coVerify(exactly = 2) { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") }
        coVerify(exactly = 1) { reloginCoordinator.ensureLoggedIn() }
    }

    @Test
    fun `the class table request waits once after the student schedule and does not wait without a class table id`() = runTest {
        val order = mutableListOf<String>()
        coEvery { eamsApi.getSemesterOptions() } returns Result.success(spring2026Options)
        coEvery { eamsApi.getCourseTableHtml("242", null) } answers {
            order += "学生课表"
            Result.success(studentTableHtml)
        }
        every { htmlParser.parse(studentTableHtml, spring2026) } returns listOf(studentCourse)
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } answers {
            order += "班级课表"
            Result.success(classTableHtml)
        }
        every { htmlParser.parse(classTableHtml, spring2026) } returns emptyList()
        repository = CourseRepositoryImpl(
            eamsApi, cookieManager, htmlParser, userPreferences, courseDao, reloginCoordinator,
            classTableDelay = { order += "等" },
        )

        coEvery { userPreferences.getClassTableIdOnce() } returns classTableId
        repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()
        assertEquals(listOf("学生课表", "等", "班级课表"), order)

        order.clear()
        coEvery { userPreferences.getClassTableIdOnce() } returns null
        val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()
        assertEquals(listOf("学生课表"), order)
        assertFalse(remote.classTableFetched)
    }

    @Test
    fun `the not fetched set of a semester clears once the class table is fetched again`() = runTest {
        stubClassTableLookup()
        stubStudentTableOk()
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returnsMany listOf(
            Result.success(refusedHtmls[0]),
            Result.success(classTableHtml),
        )
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(classOnlyCourse)

        repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()
        assertEquals(setOf(spring2026), repository.classTableUnavailable.value)

        repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()
        assertTrue(repository.classTableUnavailable.value.isEmpty())
    }

    // ================ [v191] 三种视图与取课口径（构建层 S2） ================

    @Test
    fun `getLocalSchedule and getCoursesByView enforce view rules and skip filtering`() = runTest {
        val studentEntity = CourseEntity.fromDomainModel(studentCourse.toDomainModel().copy(source = CourseSource.STUDENT))
        val bothEntity = CourseEntity.fromDomainModel(
            TestDataFactory.createCourse(
                id = 3, name = "大学物理", location = "C303", dayOfWeek = DayOfWeek.WEDNESDAY,
                semester = spring2026,
            ).copy(source = CourseSource.BOTH)
        )
        val classEntity = CourseEntity.fromDomainModel(classOnlyCourse.toDomainModel().copy(source = CourseSource.CLASS))
        coEvery { courseDao.getBySemester(spring2026) } returns listOf(studentEntity, bothEntity, classEntity)
        val skippedFp = ArrangementFingerprint.of(classEntity.toDomainModel())
        coEvery { userPreferences.getSkippedArrangements(spring2026) } returns setOf(skippedFp)

        assertEquals(listOf("高等数学", "大学物理"), repository.getLocalSchedule(spring2026).map { it.name })
        assertEquals(listOf("高等数学", "大学物理"), repository.getCoursesByView(spring2026, ScheduleView.STUDENT).map { it.name })
        assertEquals(listOf("大学物理", "专业导论"), repository.getCoursesByView(spring2026, ScheduleView.CLASS).map { it.name })
        assertEquals(listOf("高等数学", "大学物理", "专业导论"), repository.getAllLocalCourses(spring2026).map { it.name })
        assertEquals(
            mapOf("高等数学" to setOf("A101"), "大学物理" to setOf("C303")),
            repository.getCourseRoomUnion(spring2026)
        )
    }

    @Test
    fun `single table views do not read skipped preferences`() = runTest {
        val classEntity = CourseEntity.fromDomainModel(classOnlyCourse.toDomainModel().copy(source = CourseSource.CLASS))
        coEvery { courseDao.getBySemester(spring2026) } returns listOf(classEntity)

        repository.getCoursesByView(spring2026, ScheduleView.STUDENT)
        repository.getCoursesByView(spring2026, ScheduleView.CLASS)

        coVerify(exactly = 0) { userPreferences.getSkippedArrangements(spring2026) }
    }

    @Test
    fun `class table fallback still keeps a skipped local class course`() = runTest {
        stubClassTableLookup()
        stubStudentTableOk()
        val classDomain = classOnlyCourse.toDomainModel().copy(source = CourseSource.CLASS)
        coEvery { courseDao.getBySemester(spring2026) } returns listOf(CourseEntity.fromDomainModel(classDomain))
        coEvery { userPreferences.getSkippedArrangements(spring2026) } returns setOf(ArrangementFingerprint.of(classDomain))
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returns Result.success(refusedHtmls[0])

        val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()

        assertFalse(remote.classTableFetched)
        assertEquals(listOf("高等数学", "专业导论"), remote.courses.map { it.name })
    }

    // ================ [v192] 「不上」记录的两处清除（构建层 S2，待人逐行审查） ================

    @Test
    fun `deleteSchedule clears skipped arrangements for that semester only`() = runTest {
        coEvery { courseDao.deleteBySemester(spring2026) } just Runs

        repository.deleteSchedule(spring2026)

        coVerify(exactly = 1) { courseDao.deleteBySemester(spring2026) }
        coVerify(exactly = 1) { userPreferences.clearSkippedArrangements(spring2026) }
        coVerify(exactly = 0) { userPreferences.clearAllSkippedArrangements() }
    }

    @Test
    fun `clearAllSchedules clears all skipped arrangements and resets first launch`() = runTest {
        coEvery { courseDao.deleteAll() } just Runs

        repository.clearAllSchedules()

        coVerify(exactly = 1) { courseDao.deleteAll() }
        coVerify(exactly = 1) { userPreferences.clearAllSkippedArrangements() }
        coVerify(exactly = 1) { userPreferences.resetFirstLaunch() }
    }

    // ================ [v194] 导出全量课程与 source 字段 ================

    @Test
    fun `exportScheduleToJson includes skipped courses and writes source field`() = runTest {
        val skippedClass = CourseEntity.fromDomainModel(classOnlyCourse.toDomainModel().copy(source = CourseSource.CLASS))
        coEvery { courseDao.getBySemester(spring2026) } returns listOf(studentCourse, skippedClass)
        coEvery { userPreferences.getSkippedArrangements(spring2026) } returns setOf(ArrangementFingerprint.of(skippedClass.toDomainModel()))

        val json = repository.exportScheduleToJson(spring2026)

        assertTrue(json.contains("\"name\":\"高等数学\""))
        assertTrue(json.contains("\"source\":\"student\""))
        assertTrue(json.contains("\"name\":\"专业导论\""))
        assertTrue(json.contains("\"source\":\"class\""))
    }

    // ================ [v199] 班级课表相邻单节合并后再与学生课表合并 ================

    @Test
    fun `adjacent single-node class courses merge before deduplicating with student schedule`() = runTest {
        stubClassTableLookup()
        val stuTwoNode = CourseEntity.fromDomainModel(
            TestDataFactory.createCourse(
                id = 1, name = "高等数学", teacher = "张老师", location = "A101",
                dayOfWeek = DayOfWeek.TUESDAY, startNode = 5, endNode = 6, semester = spring2026,
            )
        )
        val clsNode5 = CourseEntity.fromDomainModel(
            TestDataFactory.createCourse(
                id = 2, name = "高等数学", teacher = "张老师", location = "A101",
                dayOfWeek = DayOfWeek.TUESDAY, startNode = 5, endNode = 5, semester = spring2026,
            )
        )
        val clsNode6 = clsNode5.copy(id = 3, startNode = 6, endNode = 6)
        val clsOnly5 = CourseEntity.fromDomainModel(
            TestDataFactory.createCourse(
                id = 4, name = "专业导论", teacher = "李老师", location = "B202",
                dayOfWeek = DayOfWeek.THURSDAY, startNode = 3, endNode = 3, semester = spring2026,
            )
        )
        val clsOnly6 = clsOnly5.copy(id = 5, startNode = 4, endNode = 4)

        coEvery { eamsApi.getCourseTableHtml("242", null) } returns Result.success(studentTableHtml)
        every { htmlParser.parse(studentTableHtml, spring2026) } returns listOf(stuTwoNode)
        coEvery { eamsApi.getClassCourseTableHtml(classTableId, projectId, "242") } returns Result.success(classTableHtml)
        every { htmlParser.parse(classTableHtml, spring2026) } returns listOf(clsNode5, clsNode6, clsOnly5, clsOnly6)

        val remote = repository.fetchRemoteCoursesOnly(spring2026).getOrThrow()

        assertEquals(2, remote.courses.size)
        assertEquals(CourseSource.BOTH, remote.courses[0].source)
        assertEquals(5 to 6, remote.courses[0].startNode to remote.courses[0].endNode)
        assertEquals(CourseSource.CLASS, remote.courses[1].source)
        assertEquals(3 to 4, remote.courses[1].startNode to remote.courses[1].endNode)
    }
}
