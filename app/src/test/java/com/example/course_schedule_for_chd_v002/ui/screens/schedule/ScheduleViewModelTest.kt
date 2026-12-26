package com.example.course_schedule_for_chd_v002.ui.screens.schedule

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.Reason
import com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.SyncResult
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import com.example.course_schedule_for_chd_v002.domain.merge.ArrangementFingerprint
import com.example.course_schedule_for_chd_v002.domain.model.Course
import com.example.course_schedule_for_chd_v002.domain.model.CourseSource
import com.example.course_schedule_for_chd_v002.domain.model.CourseType
import com.example.course_schedule_for_chd_v002.domain.model.DayOfWeek
import com.example.course_schedule_for_chd_v002.domain.model.ScheduleView
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import com.example.course_schedule_for_chd_v002.domain.repository.RemoteCourses
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.ui.screens.login.CredentialPrompt
import com.example.course_schedule_for_chd_v002.util.TestDataFactory
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

/**
 * ScheduleViewModel 单元测试
 *
 * 重点测 [获取新学期] 链路：fetchRemoteSemesterOptions（筛候选 + 错误传播）、
 * fetchSpecifiedSemester（onDone 回调 + 0 课程 + 失败）、clearAllSchedules。
 *
 * 候选筛选的纯函数逻辑（inferCurrentSemester/candidateSemesters）见 SemesterInferenceTest。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var repository: ICourseRepository
    private lateinit var userPreferences: UserPreferences
    private lateinit var calendarSyncService: CalendarSyncService
    private lateinit var traceStore: SyncTraceStore
    private lateinit var enrollment: SilentReloginEnrollment
    private lateinit var viewModel: ScheduleViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mockk(relaxed = true)
        userPreferences = mockk(relaxed = true)
        calendarSyncService = mockk(relaxed = true)
        // [v159] 静默同步留痕（默认 relaxed：记录调用走空；留痕分类用例里单独捕获）
        traceStore = mockk(relaxed = true)
        // [v177] 静默重登的采集：关开关时清除、设置里走告知流程都交给它
        enrollment = mockk(relaxed = true)
        // [v189] 仓库层的「哪些学期没取到班级课表」：默认空集合，课表页不显示轻提示。用到它的用例单独设定
        every { repository.classTableUnavailable } returns MutableStateFlow(emptySet())
        // init 会跑 loadCampus/loadSchedule/loadReminderSettings；relaxed mock 让它们跑空不崩
        // [v123] 显式传 TestDispatcher：loadSchedule 内 withContext(defaultDispatcher) 若用真实
        // Dispatchers.Default，advanceUntilIdle 等不到真实线程恢复（经典 runTest 竞态），故注入替换
        viewModel = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher
        )
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    // ================ fetchRemoteSemesterOptions ================

    @Test
    fun `fetchRemoteSemesterOptions success updates state and clears error`() = runTest {
        coEvery { repository.getRemoteSemesterOptions() } returns Result.success(
            listOf(SemesterOption("242", "2025-2026学年第2学期"))
        )
        viewModel.fetchRemoteSemesterOptions()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isFetchingSemester)
        assertNull(state.fetchSemesterError)
        // candidateSemesters 上限 4
        assertTrue("候选数应 <= 4", state.remoteSemesterOptions.size <= 4)
    }

    @Test
    fun `fetchRemoteSemesterOptions filters out history semesters beyond candidate window`() = runTest {
        // 教务返回全部学期（含远历史）；候选只取当前±2学年，远历史不应出现
        coEvery { repository.getRemoteSemesterOptions() } returns Result.success(listOf(
            SemesterOption("80", "2019-2020学年第1学期"),   // 远历史
            SemesterOption("82", "2020-2021学年第1学期"),   // 远历史
            SemesterOption("242", "2025-2026学年第2学期"),  // 当前附近
            SemesterOption("262", "2026-2027学年第1学期")   // 当前附近
        ))
        viewModel.fetchRemoteSemesterOptions()
        advanceUntilIdle()

        val labels = viewModel.uiState.value.remoteSemesterOptions.map { it.label }
        assertTrue(
            "远历史学期不应出现在候选",
            labels.none { it.contains("2019-2020") || it.contains("2020-2021") }
        )
    }

    @Test
    fun `fetchRemoteSemesterOptions failure sets error`() = runTest {
        coEvery { repository.getRemoteSemesterOptions() } returns Result.failure(Exception("登录已过期"))
        viewModel.fetchRemoteSemesterOptions()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isFetchingSemester)
        assertEquals("登录已过期", state.fetchSemesterError)
    }

    // ================ fetchSpecifiedSemester ================

    @Test
    fun `fetchSpecifiedSemester success triggers onDone with count`() = runTest {
        coEvery { repository.fetchSpecifiedSemester("222", "2025-2026-1") } returns Result.success(5)

        var doneSemester: String? = null
        var doneCount: Int? = null
        viewModel.fetchSpecifiedSemester("222", "2025-2026-1") { sem, count ->
            doneSemester = sem; doneCount = count
        }
        advanceUntilIdle()

        assertEquals("2025-2026-1", doneSemester)
        assertEquals(5, doneCount)
    }

    @Test
    fun `fetchSpecifiedSemester zero courses sets error and skips onDone`() = runTest {
        coEvery { repository.fetchSpecifiedSemester(any(), any()) } returns Result.success(0)

        var called = false
        viewModel.fetchSpecifiedSemester("222", "2025-2026-1") { _, _ -> called = true }
        advanceUntilIdle()

        assertFalse(called)
        assertEquals("该学期暂无课程", viewModel.uiState.value.fetchSemesterError)
    }

    @Test
    fun `fetchSpecifiedSemester failure sets error and skips onDone`() = runTest {
        coEvery { repository.fetchSpecifiedSemester(any(), any()) } returns Result.failure(Exception("登录已过期"))

        var called = false
        viewModel.fetchSpecifiedSemester("222", "2025-2026-1") { _, _ -> called = true }
        advanceUntilIdle()

        assertFalse(called)
        assertEquals("登录已过期", viewModel.uiState.value.fetchSemesterError)
    }

    // ================ [v158] 登录已过期类型：界面层按类型给固定提示 ================
    //
    // 上面两条用例用的是普通异常带「登录已过期」文字：文字原样显示（既有行为不变）。
    // 下面换成带类型的过期失败：显示带操作提示的固定文案。

    private val expiredHint = "登录已过期，请点右上角「同步」重新登录"

    @Test
    fun `fetchRemoteSemesterOptions session expired shows re-login hint`() = runTest {
        coEvery { repository.getRemoteSemesterOptions() } returns Result.failure(SessionExpiredException())
        viewModel.fetchRemoteSemesterOptions()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isFetchingSemester)
        assertEquals(expiredHint, state.fetchSemesterError)
    }

    @Test
    fun `fetchSpecifiedSemester session expired shows re-login hint and skips onDone`() = runTest {
        coEvery { repository.fetchSpecifiedSemester(any(), any()) } returns Result.failure(SessionExpiredException())

        var called = false
        viewModel.fetchSpecifiedSemester("222", "2025-2026-1") { _, _ -> called = true }
        advanceUntilIdle()

        assertFalse(called)
        assertEquals(expiredHint, viewModel.uiState.value.fetchSemesterError)
    }

    @Test
    fun `acquireNewSemester session expired shows re-login hint`() = runTest {
        // 先让「学期过期」横幅出现：本地停在很旧的学期，且今天已不在该学期
        coEvery { repository.getCurrentSemester() } returns "2014-2015-2"
        coEvery { userPreferences.getSemesterBannerDismissedDateOnce() } returns null
        coEvery { repository.getAllSemesters() } returns emptyList()
        viewModel.refreshCurrentTimeInfo()
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.newSemesterBanner)

        coEvery { repository.getRemoteSemesterOptions() } returns Result.failure(SessionExpiredException())
        viewModel.acquireNewSemester {}
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isFetchingNewSemester)
        assertEquals(expiredHint, state.newSemesterError)
        coVerify(exactly = 0) { repository.fetchSpecifiedSemester(any(), any()) }
    }

    @Test
    fun `acquireNewSemester keeps no-data hint when semester absent from list`() = runTest {
        // 同一路径的另一半：请求成功但列表里没有该学期 → 仍提示「暂无数据」，不算登录过期
        coEvery { repository.getCurrentSemester() } returns "2014-2015-2"
        coEvery { userPreferences.getSemesterBannerDismissedDateOnce() } returns null
        coEvery { repository.getAllSemesters() } returns emptyList()
        viewModel.refreshCurrentTimeInfo()
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.newSemesterBanner)

        coEvery { repository.getRemoteSemesterOptions() } returns Result.success(emptyList())
        viewModel.acquireNewSemester {}
        advanceUntilIdle()

        assertEquals("教务系统暂无该学期数据，请稍后再试", viewModel.uiState.value.newSemesterError)
        coVerify(exactly = 0) { repository.fetchSpecifiedSemester(any(), any()) }
    }

    // ================ [v159] 静默同步留痕（契约层 §2.2） ================
    //
    // 每次真正发起的静默同步尝试记一条：成功看有没有差异，失败按异常类型分类，不看报错文字。
    // 没发起尝试的分支（开关关、节流期内）不记。

    /** 静默同步开关打开、当前学期对得上、不在节流期内的界面模型 */
    private fun silentSyncViewModel(enabled: Boolean = true, lastSyncAt: Long = 0L): ScheduleViewModel {
        coEvery { userPreferences.getSilentSyncEnabledOnce() } returns enabled
        coEvery { repository.getCurrentSemester() } returns "2025-2026-2"
        coEvery { userPreferences.getLastSilentSyncAtOnce() } returns lastSyncAt
        coEvery { repository.getLocalSchedule(any()) } returns emptyList()
        return ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher
        )
    }

    private fun recordedSyncEntry(): SyncTraceStore.Entry.Sync {
        val captured = slot<SyncTraceStore.Entry>()
        verify(exactly = 1) { traceStore.record(capture(captured)) }
        return captured.captured as SyncTraceStore.Entry.Sync
    }

    @Test
    fun `silent sync records no update when remote matches local`() = runTest {
        val vm = silentSyncViewModel()
        coEvery { repository.fetchRemoteCoursesOnly("2025-2026-2") } returns
            Result.success(RemoteCourses(emptyList(), relogined = false))

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.NO_UPDATE, entry.outcome)
        assertEquals(Reason.NONE, entry.reason)
        assertTrue(entry.ms >= 0)
    }

    @Test
    fun `silent sync records update found when remote has a course local lacks`() = runTest {
        val vm = silentSyncViewModel()
        coEvery { repository.fetchRemoteCoursesOnly("2025-2026-2") } returns Result.success(
            RemoteCourses(listOf(TestDataFactory.createCourse(name = "Math", semester = "2025-2026-2")), relogined = false)
        )

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.UPDATE_FOUND, entry.outcome)
        assertEquals(Reason.NONE, entry.reason)
    }

    @Test
    fun `silent sync records relogin failed with not configured when the relogin was not configured`() = runTest {
        val vm = silentSyncViewModel()
        // [v173] 原因档由仓库层随异常带回，界面层只做映射
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns
            Result.failure(SessionExpiredException(ReloginFailure.NOT_CONFIGURED))

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.RELOGIN_FAILED, entry.outcome)
        assertEquals(Reason.NOT_CONFIGURED, entry.reason)
    }

    @Test
    fun `silent sync records the reason the relogin failed with`() = runTest {
        val vm = silentSyncViewModel()
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns
            Result.failure(SessionExpiredException(ReloginFailure.WRONG_PASSWORD))

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.RELOGIN_FAILED, entry.outcome)
        assertEquals(Reason.WRONG_PASSWORD, entry.reason)
    }

    @Test
    fun `silent sync records unknown when session expired without a known reason`() = runTest {
        val vm = silentSyncViewModel()
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns Result.failure(SessionExpiredException())

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.RELOGIN_FAILED, entry.outcome)
        assertEquals(Reason.UNKNOWN, entry.reason)
    }

    @Test
    fun `silent sync records relogin ok when the repository relogged in and fetched`() = runTest {
        val vm = silentSyncViewModel()
        // [v173] 重登过且有差异：留痕记「过期后重登成功」，差异照常交给界面（取舍由人在开工面板选定）
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns Result.success(
            RemoteCourses(
                listOf(TestDataFactory.createCourse(name = "Math", semester = "2025-2026-2")),
                relogined = true,
            )
        )

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.RELOGIN_OK, entry.outcome)
        assertEquals(Reason.NONE, entry.reason)
        assertTrue(vm.silentSyncState.value is SilentSyncState.HasUpdate)
    }

    @Test
    fun `silent sync records offline for io exceptions whatever the message says`() = runTest {
        val vm = silentSyncViewModel()
        // 报错文字故意写得像登录过期：分类只看异常类型，不看文字
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns
            Result.failure(IOException("登录已过期"))

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.OFFLINE, entry.outcome)
        assertEquals(Reason.NETWORK, entry.reason)
    }

    @Test
    fun `silent sync records other error for exceptions of any other type`() = runTest {
        val vm = silentSyncViewModel()
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns Result.failure(IllegalStateException("boom"))

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.OTHER_ERROR, entry.outcome)
        assertEquals(Reason.UNKNOWN, entry.reason)
    }

    @Test
    fun `silent sync records nothing when the switch is off or throttled`() = runTest {
        // 开关关：不发起尝试，不记
        val off = silentSyncViewModel(enabled = false)
        coEvery { repository.fetchRemoteCoursesOnly(any()) } returns
            Result.success(RemoteCourses(emptyList(), relogined = false))
        off.checkForUpdatesSilently()
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.fetchRemoteCoursesOnly(any()) }
        verify(exactly = 0) { traceStore.record(any()) }

        // 节流期内：不发起尝试，不记
        val throttled = silentSyncViewModel(lastSyncAt = System.currentTimeMillis())
        throttled.checkForUpdatesSilently()
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.fetchRemoteCoursesOnly(any()) }
        verify(exactly = 0) { traceStore.record(any()) }
    }

    @Test
    fun `silent sync records the class table as unavailable in the reason while the result still tells the diff`() = runTest {
        // [v189] 班级课表没取到：差异照常记，原因档单独记一笔。
        // 〔偏离构建层字面〕构建层写的是「结果分类里加一个」；两者会同时发生，放进结果分类会丢掉差异
        val vm = silentSyncViewModel()
        coEvery { repository.fetchRemoteCoursesOnly("2025-2026-2") } returns Result.success(
            RemoteCourses(
                listOf(TestDataFactory.createCourse(name = "Math", semester = "2025-2026-2")),
                relogined = false, classTableFetched = false,
            )
        )

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        val entry = recordedSyncEntry()
        assertEquals(SyncResult.UPDATE_FOUND, entry.outcome)
        assertEquals(Reason.CLASS_TABLE_UNAVAILABLE, entry.reason)
        assertTrue(vm.silentSyncState.value is SilentSyncState.HasUpdate)
    }

    // ================ [v189] 班级课表没取到时的轻提示（构建层 S2） ================

    @Test
    fun `the class table banner follows the repository for this semester and a dismissal lasts until the table is fetched`() = runTest {
        val unavailable = MutableStateFlow<Set<String>>(emptySet())
        every { repository.classTableUnavailable } returns unavailable
        val vm = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher
        )
        assertFalse(vm.uiState.value.classTableUnavailable)

        // 这个学期没取到：显示
        unavailable.value = setOf("2025-2026-2")
        assertTrue(vm.uiState.value.classTableUnavailable)

        // 只是别的学期没取到：与本页无关
        unavailable.value = setOf("2024-2025-1")
        assertFalse(vm.uiState.value.classTableUnavailable)

        // 用户关了：一直没取到，关一次管到取到为止
        unavailable.value = setOf("2025-2026-2")
        vm.dismissClassTableBanner()
        assertFalse(vm.uiState.value.classTableUnavailable)
        unavailable.value = setOf("2025-2026-2", "2024-2025-1")
        assertFalse(vm.uiState.value.classTableUnavailable)

        // 取到了：关过的记录作废。下次再没取到，是新的一次
        unavailable.value = emptySet()
        unavailable.value = setOf("2025-2026-2")
        assertTrue(vm.uiState.value.classTableUnavailable)
    }

    // ================ clearAllSchedules ================

    @Test
    fun `clearAllSchedules calls repository clearAllSchedules`() = runTest {
        viewModel.clearAllSchedules()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.clearAllSchedules() }
    }

    // ================ [v123] B 批回归锚：coursesByWeek 派生与切周行为（线程迁移前快照） ================
    // 迁移 withContext(Dispatchers.Default/IO) 后这些测试必须不加修改地保持全绿（L2-build B 批 ⓪ 步）。

    private fun anchorCourse(
        id: Long, name: String, day: DayOfWeek,
        startWeek: Int, endWeek: Int,
        startNode: Int = 1, endNode: Int = 2, remark: String = ""
    ) = Course(
        id = id, name = name, teacher = "T$id", location = "WM-$id", dayOfWeek = day,
        startWeek = startWeek, endWeek = endWeek, startNode = startNode, endNode = endNode,
        courseType = CourseType.REQUIRED, credit = 2.0, remark = remark, semester = "2025-2026-2"
    )

    private suspend fun stubNeutralPreferences() {
        // 中性偏好：无学期开始日期 / 无保存周次 / 无水课，让锚断言不受 relaxed mock 默认值影响
        coEvery { userPreferences.getSemesterStartDateOnce() } returns null
        coEvery { userPreferences.getLastParsedWeekOnce() } returns null
        coEvery { userPreferences.getCurrentWeekOnce() } returns 0
        coEvery { userPreferences.getWaterCoursesForSemester(any()) } returns emptySet()
        coEvery { repository.getCurrentSemester() } returns "2025-2026-2"
        coEvery { repository.getConflictCache(any()) } returns emptyMap()
    }

    @Test
    fun `loadSchedule builds coursesByWeek per week and picks first week with course`() = runTest {
        val c1 = anchorCourse(1, "高数", DayOfWeek.MONDAY, 1, 16)
        val c2 = anchorCourse(2, "英语", DayOfWeek.TUESDAY, 1, 8)
        val c3 = anchorCourse(3, "实训", DayOfWeek.WEDNESDAY, 17, 18)
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns listOf(c1, c2, c3)
        stubNeutralPreferences()

        viewModel.reload()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(18, state.maxWeeks)
        assertEquals(setOf(1L, 2L), state.coursesByWeek[1]!!.map { it.id }.toSet())
        assertEquals(listOf(1L), state.coursesByWeek[9]!!.map { it.id })   // 第 9 周：英语已结束
        assertEquals(listOf(3L), state.coursesByWeek[17]!!.map { it.id })
        assertFalse(state.coursesByWeek.containsKey(19))
        assertEquals(1, state.currentWeek)                                 // 无日期/保存周 → 回退第一个有课周
        assertEquals(setOf(1L, 2L), state.displayCourses.map { it.id }.toSet())
        // 冲突缓存为空 → 必须触发预计算
        coVerify(exactly = 1) { repository.precomputeAndCacheConflicts(listOf(c1, c2, c3), "2025-2026-2") }
    }

    @Test
    fun `loadSchedule honors weeksBitmap semantics in weekly split`() = runTest {
        // 位图 "0101"：bitmap 下标=周次（bitmap[0]=预备周）→ 第 1、3 周有课，第 2 周无课
        val bitmapCourse = anchorCourse(1, "单双周课", DayOfWeek.MONDAY, 1, 3, remark = "weeksBitmap:0101")
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns listOf(bitmapCourse)
        stubNeutralPreferences()

        viewModel.reload()
        advanceUntilIdle()

        val byWeek = viewModel.uiState.value.coursesByWeek
        assertEquals(listOf(1L), byWeek[1]!!.map { it.id })
        assertTrue("第 2 周不应有课（位图[2]=0）", byWeek[2]!!.isEmpty())
        assertEquals(listOf(1L), byWeek[3]!!.map { it.id })
    }

    @Test
    fun `onWeekSelected switches displayCourses from weekly index and refresh conflicts`() = runTest {
        val c1 = anchorCourse(1, "高数", DayOfWeek.MONDAY, 1, 16)
        val c2 = anchorCourse(2, "英语", DayOfWeek.TUESDAY, 1, 8)
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns listOf(c1, c2)
        stubNeutralPreferences()
        coEvery { repository.getConflictsForWeek("2025-2026-2", 9) } returns setOf(1L)

        viewModel.reload()
        advanceUntilIdle()

        viewModel.onWeekSelected(9)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(9, state.currentWeek)
        assertEquals(listOf(1L), state.displayCourses.map { it.id })      // 第 9 周只剩高数
        assertEquals(setOf(1L), state.conflictingCourseIds)
    }

    @Test
    fun `onWeekSelected clamps out-of-range week into maxWeeks`() = runTest {
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns listOf(
            anchorCourse(1, "高数", DayOfWeek.MONDAY, 1, 18)
        )
        stubNeutralPreferences()
        viewModel.reload()
        advanceUntilIdle()

        viewModel.onWeekSelected(99)
        advanceUntilIdle()
        assertEquals(18, viewModel.uiState.value.currentWeek)

        viewModel.onWeekSelected(0)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.currentWeek)
    }

    // ================ [v177] 静默重登：设置开关与课表页轻提示（构建层 S3a「轻提示」「开关与清除」） ================
    //
    // 横幅跟着偏好里的挂起标记走：标记在就显示；点关闭后同一个原因不再显示，换了原因会再出现；标记清掉就撤下。
    // 开关：关，交给采集清除；开，先清残留密文再弹告知，开关不自己置开。

    private val fakeReloginUsername = "FAKE_STUDENT_0001"
    private val fakeReloginPassword = "FAKE_PLAIN_PASSWORD_XYZ"

    /** 挂起原因与开关跟着两个可变的流走的界面模型 */
    private fun reloginViewModel(
        suspensions: MutableSharedFlow<String?>,
        enabled: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ): ScheduleViewModel {
        every { userPreferences.silentReloginSuspended } returns suspensions
        every { userPreferences.silentReloginEnabled } returns enabled
        return ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher
        )
    }

    private fun suspensionsWith(vararg reasons: String?): MutableSharedFlow<String?> =
        MutableSharedFlow<String?>(replay = 1).also { flow -> reasons.forEach { flow.tryEmit(it) } }

    @Test
    fun `v177 挂起标记在就显示登录过期横幅`() = runTest {
        for (reason in listOf("captcha_required", "wrong_password", "page_changed")) {
            val vm = reloginViewModel(suspensionsWith(reason))

            assertTrue("原因是 $reason", vm.uiState.value.reloginBannerVisible)
        }
    }

    @Test
    fun `v177 没有挂起标记不显示（网络不通只冷却、不提示）`() = runTest {
        val vm = reloginViewModel(suspensionsWith(null))

        assertFalse(vm.uiState.value.reloginBannerVisible)
    }

    @Test
    fun `v177 点关闭后同一个原因不再显示，连再写一遍也不显示`() = runTest {
        val suspensions = suspensionsWith("captcha_required")
        val vm = reloginViewModel(suspensions)

        vm.dismissReloginBanner()
        suspensions.tryEmit("captcha_required")

        assertFalse(vm.uiState.value.reloginBannerVisible)
    }

    @Test
    fun `v177 点关闭后换了原因会再出现`() = runTest {
        val suspensions = suspensionsWith("captcha_required")
        val vm = reloginViewModel(suspensions)
        vm.dismissReloginBanner()

        suspensions.tryEmit("wrong_password")

        assertTrue(vm.uiState.value.reloginBannerVisible)
    }

    @Test
    fun `v177 网页登录成功清掉挂起标记，横幅撤下；之后再挂起会再出现`() = runTest {
        val suspensions = suspensionsWith("captcha_required")
        val vm = reloginViewModel(suspensions)
        vm.dismissReloginBanner()

        suspensions.tryEmit(null)
        assertFalse(vm.uiState.value.reloginBannerVisible)

        // 关闭的记录不该把之后的挂起一起压掉：清掉之后同原因再来，是新的一次
        suspensions.tryEmit("captcha_required")
        assertTrue(vm.uiState.value.reloginBannerVisible)
    }

    @Test
    fun `v177 没显示横幅时点关闭不记任何东西`() = runTest {
        val suspensions = suspensionsWith(null)
        val vm = reloginViewModel(suspensions)

        vm.dismissReloginBanner()
        suspensions.tryEmit("captcha_required")

        assertTrue(vm.uiState.value.reloginBannerVisible)
    }

    @Test
    fun `v177 设置里关开关：交给采集清除，界面不动别的`() = runTest {
        val vm = reloginViewModel(suspensionsWith(null))

        vm.setSilentReloginEnabled(false)

        coVerify(exactly = 1) { enrollment.disable() }
        coVerify(exactly = 0) { enrollment.forgetPassword() }
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
        assertEquals(CredentialPrompt.None, vm.credentialPrompt.prompt.value)
    }

    @Test
    fun `v177 设置里打开开关：先清残留密文，清完才弹告知，开关不自己置开`() = runTest {
        val release = CompletableDeferred<Unit>()
        coEvery { enrollment.forgetPassword() } coAnswers { release.await() }
        val vm = reloginViewModel(suspensionsWith(null))

        vm.setSilentReloginEnabled(true)
        assertEquals(CredentialPrompt.None, vm.credentialPrompt.prompt.value)

        release.complete(Unit)
        assertEquals(CredentialPrompt.Notice, vm.credentialPrompt.prompt.value)
        coVerify(exactly = 1) { enrollment.forgetPassword() }
        coVerify(exactly = 0) { userPreferences.saveSilentReloginEnabled(any()) }
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
        assertFalse(vm.silentReloginEnabled.value)
    }

    @Test
    fun `v177 设置里的流程：同意后进输入框，学号预填上次保存过的`() = runTest {
        coEvery { userPreferences.getSilentReloginUsernameOnce() } returns fakeReloginUsername
        val vm = reloginViewModel(suspensionsWith(null))
        vm.setSilentReloginEnabled(true)

        vm.credentialPrompt.onNoticeAgreed()

        assertEquals(CredentialPrompt.Input(username = fakeReloginUsername), vm.credentialPrompt.prompt.value)
    }

    @Test
    fun `v177 设置里的流程：保存成功后开关跟着偏好变成开，提示收起`() = runTest {
        val enabled = MutableStateFlow(false)
        coEvery { enrollment.saveWithValidation(fakeReloginUsername, fakeReloginPassword) } returns
            SilentReloginEnrollment.SaveResult.Saved
        val vm = reloginViewModel(suspensionsWith(null), enabled)
        vm.setSilentReloginEnabled(true)
        vm.credentialPrompt.onNoticeAgreed()

        vm.credentialPrompt.onSubmitted(fakeReloginUsername, fakeReloginPassword)
        assertEquals(CredentialPrompt.None, vm.credentialPrompt.prompt.value)
        assertFalse("保存由采集完成，界面模型不替它置开", vm.silentReloginEnabled.value)

        enabled.value = true
        assertTrue(vm.silentReloginEnabled.value)
    }

    @Test
    fun `v177 设置里的流程：取消就收起，不提交也不记已问，开关保持关`() = runTest {
        val vm = reloginViewModel(suspensionsWith(null))
        vm.setSilentReloginEnabled(true)
        vm.credentialPrompt.onNoticeAgreed()

        vm.credentialPrompt.onInputClosed()

        assertEquals(CredentialPrompt.None, vm.credentialPrompt.prompt.value)
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
        coVerify(exactly = 0) { enrollment.decline() }
        assertFalse(vm.silentReloginEnabled.value)
    }

    @Test
    fun `v177 设置里的流程：拒绝记已问，开关保持关`() = runTest {
        val vm = reloginViewModel(suspensionsWith(null))
        vm.setSilentReloginEnabled(true)

        vm.credentialPrompt.onNoticeDeclined()

        assertEquals(CredentialPrompt.None, vm.credentialPrompt.prompt.value)
        coVerify(exactly = 1) { enrollment.decline() }
        assertFalse(vm.silentReloginEnabled.value)
    }

    // ================ [v191] 三种视图（构建层 S2） ================

    @Test
    fun `v191 默认合并视图；切到单表视图更新展示与副行，但不改统计与冲突缓存`() = runTest {
        val studentCourse = TestDataFactory.createCourse(id = 1, name = "高等数学", credit = 4.0).copy(source = CourseSource.STUDENT)
        val classCourse = TestDataFactory.createCourse(id = 2, name = "专业导论", credit = 2.0).copy(source = CourseSource.CLASS)
        val merged = listOf(studentCourse, classCourse)
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns merged
        coEvery { repository.getCoursesByView("2025-2026-2", ScheduleView.STUDENT) } returns listOf(studentCourse)
        coEvery { repository.getCoursesByView("2025-2026-2", ScheduleView.CLASS) } returns listOf(classCourse)
        val vm = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher,
        )
        advanceUntilIdle()

        assertEquals(ScheduleView.MERGED, vm.uiState.value.scheduleView)
        assertEquals(2, vm.uiState.value.courses.size)
        assertEquals(6.0, vm.uiState.value.scheduleStats.totalCredits, 0.001)
        assertNull(vm.uiState.value.getSubtitleText())

        vm.onScheduleViewSelected(ScheduleView.CLASS)
        advanceUntilIdle()

        assertEquals(ScheduleView.CLASS, vm.uiState.value.scheduleView)
        assertEquals(listOf("专业导论"), vm.uiState.value.courses.map { it.name })
        assertEquals("班级课表", vm.uiState.value.getSubtitleText())
        assertEquals(6.0, vm.uiState.value.scheduleStats.totalCredits, 0.001)
        // 冲突缓存只应算在初始化合并视图时，切视图不能用单表课程覆写冲突缓存
        coVerify(exactly = 1) { repository.precomputeAndCacheConflicts(merged, "2025-2026-2") }
    }

    @Test
    fun `v191 副行在非当前周且非合并视图时同时显示周次与视图名`() {
        val state = ScheduleUiState(
            actualCurrentWeek = 5,
            currentWeek = 3,
            scheduleView = ScheduleView.STUDENT,
        )
        assertEquals("查看第3周 · 学生课表", state.getSubtitleText())
    }

    @Test
    fun `v191 单表视图下同步系统日历仍使用合并视图口径`() = runTest {
        val studentCourse = TestDataFactory.createCourse(id = 1, name = "高等数学").copy(source = CourseSource.STUDENT)
        val classCourse = TestDataFactory.createCourse(id = 2, name = "专业导论").copy(source = CourseSource.CLASS)
        val merged = listOf(studentCourse, classCourse)
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns merged
        coEvery { repository.getCoursesByView("2025-2026-2", ScheduleView.STUDENT) } returns listOf(studentCourse)
        coEvery { userPreferences.getSemesterStartDateOnce() } returns "2026-02-23"
        coEvery { calendarSyncService.syncCoursesToCalendar(any(), any(), any(), any()) } returns
            CalendarSyncService.Companion.SyncResult(successCount = 2, failCount = 0, reminderCount = 0, earlyMorningCount = 0)
        val vm = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher,
        )
        advanceUntilIdle()

        vm.onScheduleViewSelected(ScheduleView.STUDENT)
        advanceUntilIdle()
        vm.syncToCalendar()
        advanceUntilIdle()

        coVerify(exactly = 1) {
            calendarSyncService.syncCoursesToCalendar(merged, "2026-02-23", any(), any())
        }
    }

    // ================ [v192] 「不上」开关（构建层 S2） ================

    @Test
    fun `v192 标「不上」存入指纹并刷新合并视图，再点一次取消并恢复`() = runTest {
        val studentCourse = TestDataFactory.createCourse(id = 1, name = "高等数学", credit = 4.0).copy(source = CourseSource.STUDENT)
        val classCourse = TestDataFactory.createCourse(id = 2, name = "专业导论", credit = 2.0).copy(source = CourseSource.CLASS)
        val fp = ArrangementFingerprint.of(classCourse)
        coEvery { userPreferences.getSkippedArrangements("2025-2026-2") } returns emptySet()
        coEvery { repository.getLocalSchedule("2025-2026-2") } returnsMany listOf(
            listOf(studentCourse, classCourse),
            listOf(studentCourse),
            listOf(studentCourse, classCourse),
        )
        val vm = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher,
        )
        advanceUntilIdle()

        vm.toggleSkippedArrangement(classCourse)
        advanceUntilIdle()

        coVerify(exactly = 1) { userPreferences.addSkippedArrangement(fp, "2025-2026-2") }
        assertTrue(vm.uiState.value.isSkippedArrangement(classCourse))
        assertEquals(listOf("高等数学"), vm.uiState.value.courses.map { it.name })
        assertEquals(4.0, vm.uiState.value.scheduleStats.totalCredits, 0.001)

        vm.toggleSkippedArrangement(classCourse)
        advanceUntilIdle()

        coVerify(exactly = 1) { userPreferences.removeSkippedArrangement(fp, "2025-2026-2") }
        assertFalse(vm.uiState.value.isSkippedArrangement(classCourse))
        assertEquals(listOf("高等数学", "专业导论"), vm.uiState.value.courses.map { it.name })
    }

    // ================ [v193] 差异清单两边过滤「不上」+ 确认/取消（构建层 S2） ================

    @Test
    fun `v193 静默同步差异比较两边都过滤「不上」，远端被标「不上」的课不报新增`() = runTest {
        val studentCourse = TestDataFactory.createCourse(id = 1, name = "高等数学").copy(source = CourseSource.STUDENT)
        val skippedClassCourse = TestDataFactory.createCourse(id = 0, name = "专业导论").copy(source = CourseSource.CLASS)
        val skippedFp = ArrangementFingerprint.of(skippedClassCourse)
        coEvery { repository.getCurrentSemester() } returns "2025-2026-2"
        coEvery { userPreferences.getSilentSyncEnabledOnce() } returns true
        coEvery { userPreferences.getLastSilentSyncAtOnce() } returns 0L
        coEvery { userPreferences.getSkippedArrangements("2025-2026-2") } returns setOf(skippedFp)
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns listOf(studentCourse)
        coEvery { repository.fetchRemoteCoursesOnly("2025-2026-2") } returns Result.success(
            RemoteCourses(listOf(studentCourse.copy(id = 0), skippedClassCourse), relogined = false)
        )
        val vm = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher,
        )
        advanceUntilIdle()

        vm.checkForUpdatesSilently()
        advanceUntilIdle()

        assertTrue(vm.silentSyncState.value is SilentSyncState.NoUpdate)
    }

    @Test
    fun `v193 差异确认调一次入库，取消则不动本地数据`() = runTest {
        val studentCourse = TestDataFactory.createCourse(id = 1, name = "高等数学").copy(source = CourseSource.STUDENT)
        val addedClassCourse = TestDataFactory.createCourse(id = 0, name = "新班级课").copy(source = CourseSource.CLASS)
        coEvery { repository.getCurrentSemester() } returns "2025-2026-2"
        coEvery { userPreferences.getSilentSyncEnabledOnce() } returns true
        coEvery { userPreferences.getLastSilentSyncAtOnce() } returns 0L
        coEvery { userPreferences.getSkippedArrangements("2025-2026-2") } returns emptySet()
        coEvery { repository.getLocalSchedule("2025-2026-2") } returns listOf(studentCourse)
        coEvery { repository.fetchRemoteCoursesOnly("2025-2026-2") } returns Result.success(
            RemoteCourses(listOf(studentCourse.copy(id = 0), addedClassCourse), relogined = false)
        )
        coEvery { repository.resolveRemoteSemesterId("2025-2026-2") } returns Result.success("242")
        coEvery { repository.fetchSpecifiedSemester("242", "2025-2026-2") } returns Result.success(2)

        val vm = ScheduleViewModel(
            repository, userPreferences, "2025-2026-2", calendarSyncService,
            traceStore = traceStore,
            enrollment = enrollment,
            defaultDispatcher = testDispatcher, ioDispatcher = testDispatcher,
        )
        advanceUntilIdle()

        // 取消：回 Idle，不调入库
        vm.checkForUpdatesSilently()
        advanceUntilIdle()
        assertTrue(vm.silentSyncState.value is SilentSyncState.HasUpdate)
        vm.cancelSilentUpdate()
        assertTrue(vm.silentSyncState.value is SilentSyncState.Idle)
        coVerify(exactly = 0) { repository.fetchSpecifiedSemester(any(), any()) }

        // 确认：调一次入库（两张合并入库）
        coEvery { userPreferences.getLastSilentSyncAtOnce() } returns 0L
        vm.checkForUpdatesSilently()
        advanceUntilIdle()
        vm.confirmSilentUpdate()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.fetchSpecifiedSemester("242", "2025-2026-2") }
    }

    // ================ [v194] 导出课表图片标题（契约层 §2.4 第 6 条） ================

    @Test
    fun `v194 导出图片标题在合并视图不标视图名，单表视图带上视图名`() {
        assertEquals(
            "2025-2026 第2学期 第5周·渭水校区",
            exportImageTitle("2025-2026-2", 5, "渭水校区", ScheduleView.MERGED)
        )
        assertEquals(
            "2025-2026 第2学期 第5周·渭水校区·学生课表",
            exportImageTitle("2025-2026-2", 5, "渭水校区", ScheduleView.STUDENT)
        )
        assertEquals(
            "2025-2026 第2学期 第5周·渭水校区·班级课表",
            exportImageTitle("2025-2026-2", 5, "渭水校区", ScheduleView.CLASS)
        )
    }
}
