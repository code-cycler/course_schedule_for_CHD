package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.database.CourseDao
import com.example.course_schedule_for_chd_v002.data.local.database.entity.CourseEntity
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.api.CasApi
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.data.remote.parser.TableStructureException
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
 */
class CourseRepositoryImplTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var casApi: CasApi
    private lateinit var eamsApi: EamsApi
    private lateinit var cookieManager: CookieManager
    private lateinit var htmlParser: ScheduleHtmlParser
    private lateinit var userPreferences: UserPreferences
    private lateinit var courseDao: CourseDao
    private lateinit var reloginCoordinator: SilentReloginCoordinator
    private lateinit var repository: CourseRepositoryImpl

    @Before
    fun setup() {
        casApi = mockk(relaxed = true)
        eamsApi = mockk(relaxed = true)
        cookieManager = mockk(relaxed = true)
        htmlParser = mockk(relaxed = true)
        userPreferences = mockk(relaxed = true)
        courseDao = mockk(relaxed = true)
        reloginCoordinator = mockk()
        // 默认替身答「未配置」，等于没接重登。用到重登的用例单独设定
        coEvery { reloginCoordinator.ensureLoggedIn() } returns ReloginOutcome.NotConfigured
        repository = CourseRepositoryImpl(
            casApi, eamsApi, cookieManager, htmlParser, userPreferences, courseDao, reloginCoordinator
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
}
