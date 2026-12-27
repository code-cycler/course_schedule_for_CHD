package com.example.course_schedule_for_chd_v002.ui.screens.login

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.inferCurrentSemester
import app.cash.turbine.test
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/**
 * LoginViewModel 单元测试
 *
 * 重点测：
 * - [defaultSemester 修复]：onCasLoginSuccess 把课程存入首页解析出的真实学期，而非硬编码 "2024-2025-1"。
 * - [v117 只升不降，ADR-0005]：同步不把 currentSemester 打回旧学期——
 *   ① 教务学期 < 当前学期 → 不降级、时间线不动、课程按真实学期入库 + 过渡期 toast；
 *   ② 教务学期 > 当前学期 → 升级 currentSemester + 时间线 + Step3.5 自动 promote；
 *   ③ 首页解析失败/null → 中止同步（零写入 + toast + 无导航）。
 * - [v162 静默重登采集]：没问过时同步成功后先弹告知，答完再回课表页；见文件末尾一节。
 * - [v164 课表直读]：登录页回调带来的是读出的课表数据，走仓库层的 parseTableObjectToCourses，不再走解析网页源码的入口；
 *   读了两次仍读不到时走 onCourseTableReadFailed，不覆盖本地课表。见文件末尾一节。
 * - [v177 静默重登接线收尾]：网页登录成功先清挂起标记；换了账号清旧密码并重新告知；取不到学生编号不打断同步。见最后一节。
 *   告知与输入框的流程本体搬到了 CredentialPromptController，这里经登录页界面模型照旧测一遍
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var repository: ICourseRepository
    private lateinit var userPreferences: UserPreferences
    private lateinit var enrollment: SilentReloginEnrollment
    private lateinit var viewModel: LoginViewModel
    private val fakeUsername = "FAKE_STUDENT_0001"
    private val fakePassword = "FAKE_PLAIN_PASSWORD_XYZ"

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mockk(relaxed = true)
        userPreferences = mockk(relaxed = true)
        enrollment = mockk()
        coEvery { enrollment.decline() } just Runs
        // 默认：无当前学期（首次同步）；远程学期列表为空（Step3.5 不补抓、无额外 toast）
        coEvery { repository.getCurrentSemester() } returns null
        coEvery { repository.getRemoteSemesterOptions() } returns Result.success(emptyList())
        // [v162] 默认按「已经问过静默重登」：上面的既有用例验证的是问过之后的同步流程，行为不变。
        // 没问过时的告知与输入框流程在文件末尾一节单独测
        coEvery { userPreferences.getSilentReloginAskedOnce() } returns true
        // [v177] 默认按「没换账号」：换了账号时清旧密码、重新告知的用例在文件末尾一节单独测
        coEvery { enrollment.reconcileAccount(any()) } returns false
        viewModel = LoginViewModel(repository, userPreferences, enrollment)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `onCasLoginSuccess uses real semester from homePage for storage key`() = runTest {
        val courseHtml = "<html>课表</html>"
        val homeHtml = "<html>本周为第19教学周 2025-2026学年第2学期</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        viewModel.onCasLoginSuccess(courseHtml, homeHtml)
        advanceUntilIdle()

        // 关键：课程应存入真实学期 "2025-2026-2"，而非硬编码 "2024-2025-1"
        coVerify { repository.parseTableObjectToCourses(courseHtml, "2025-2026-2") }
        coVerify { userPreferences.saveCurrentSemester("2025-2026-2") }
        assertEquals("2025-2026-2", viewModel.uiState.first().currentSemester)
    }

    @Test
    fun `onCasLoginSuccess saves week and semesterStartDate when homePage parsed`() = runTest {
        val homeHtml = "<html>本周为第19教学周 2025-2026学年第2学期</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
        advanceUntilIdle()

        coVerify { userPreferences.saveCurrentWeek(19) }
        coVerify { userPreferences.saveCurrentSemester("2025-2026-2") }
        coVerify { userPreferences.saveLastParsedWeek(19) }
    }

    @Test
    fun `onCasLoginSuccess aborts when homePage null`() = runTest {
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        val (msgs, job) = startCollector(viewModel.uiMessage)
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)
        viewModel.onCasLoginSuccess("<html>课表</html>", null)
        job.cancel()
        navJob.cancel()

        assertEquals(listOf("未能识别教务学期，请重试"), msgs)   // toast + 零写入 + 无导航
        assertTrue(navs.isEmpty())
        coVerify(exactly = 0) { repository.parseTableObjectToCourses(any(), any()) }
        coVerify(exactly = 0) { userPreferences.saveCurrentSemester(any()) }
        coVerify(exactly = 0) { userPreferences.saveCurrentWeek(any()) }
        assertNotNull(viewModel.uiState.first().errorMessage)
    }

    @Test
    fun `onCasLoginSuccess aborts when homePage lacks week info`() = runTest {
        val homeHtml = "<html>无教学周信息</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns null
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
        advanceUntilIdle()

        coVerify(exactly = 0) { repository.parseTableObjectToCourses(any(), any()) }
        coVerify(exactly = 0) { userPreferences.saveCurrentSemester(any()) }
        assertNotNull(viewModel.uiState.first().errorMessage)
    }

    @Test
    fun `onCasLoginSuccess emits navigate event on success`() = runTest {
        every { repository.parseCurrentWeekFromHtml(any()) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        // turbine 先订阅，避免 SharedFlow(replay=0) 在订阅前 tryEmit 丢值
        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
            assertNotNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `onCasLoginSuccess parse failure shows error and no navigate`() = runTest {
        every { repository.parseCurrentWeekFromHtml(any()) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.failure(Exception("解析失败"))

        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>坏课表</html>", "<html>home</html>")
            expectNoEvents()
        }
        assertNotNull(viewModel.uiState.first().errorMessage)
    }

    // ================ [v117 只升不降，ADR-0005] ================

    @Test
    fun `教务学期落后于当前学期时同步不降级`() = runTest {
        // 用户已切到 2026-2027-1，教务首页仍显示 2025-2026-2（跨学期窗口）
        coEvery { repository.getCurrentSemester() } returns "2026-2027-1"
        val homeHtml = "<html>本周为第1教学周 2025-2026学年第2学期</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns ("2025-2026-2" to 1)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        val (msgs, job) = startCollector(viewModel.uiMessage)
        viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
        job.cancel()

        assertEquals(listOf("教务仍显示 2025-2026-2，已更新其课表；当前仍展示 2026-2027-1"), msgs)

        // 课程按真实学期入库，但 currentSemester/时间线不动（只升不降）
        coVerify { repository.parseTableObjectToCourses("<html>课表</html>", "2025-2026-2") }
        coVerify(exactly = 0) { userPreferences.saveCurrentSemester("2025-2026-2") }
        coVerify(exactly = 0) { userPreferences.saveCurrentSemester("2026-2027-1") }
        coVerify(exactly = 0) { userPreferences.saveCurrentWeek(any()) }
        coVerify(exactly = 0) { userPreferences.saveLastParsedWeek(any()) }
        // 同步仍完成：导航事件照发
        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
            assertNotNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `教务学期更新于当前时同步升级并自动promote`() = runTest {
        // 用户停在上上期 2014-2015-2，教务已切到 2015-2016-1 且新学期可抓 → 升级 + Step3.5 promote
        coEvery { repository.getCurrentSemester() } returns "2014-2015-2"
        val homeHtml = "<html>本周为第1教学周 2015-2016学年第1学期</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns ("2015-2016-1" to 1)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        // 推断学期随系统日期（robust，不写死）；remote label 用同一推断生成，必然匹配
        val today = LocalDate.now()
        val inferred = inferCurrentSemester(today.year, today.monthValue, today.dayOfMonth)
        val p = inferred.split("-")
        val inferredLabel = "${p[0]}-${p[1]}学年第${p[2]}学期"
        coEvery { repository.getRemoteSemesterOptions() } returns
            Result.success(listOf(SemesterOption(remoteId = "998", label = inferredLabel)))
        coEvery { repository.fetchSpecifiedSemester(any(), any()) } returns Result.success(5)

        viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
        advanceUntilIdle()

        // Step3 升级：currentSemester = 教务真实学期 + 时间线
        coVerify { userPreferences.saveCurrentSemester("2015-2016-1") }
        coVerify { userPreferences.saveCurrentWeek(1) }
        coVerify { userPreferences.saveLastParsedWeek(1) }
        // Step3.5 自动补抓推断学期并 promote（只升：inferred 新于当前）
        coVerify { repository.fetchSpecifiedSemester("998", inferred) }
        coVerify { repository.promoteCurrentSemester(inferred) }
    }

    @Test
    fun `Step3-5 补抓 0 门时给出提示且不升级`() = runTest {
        coEvery { repository.getCurrentSemester() } returns "2014-2015-2"
        val homeHtml = "<html>本周为第1教学周 2015-2016学年第1学期</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns ("2015-2016-1" to 1)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())

        val today = LocalDate.now()
        val inferred = inferCurrentSemester(today.year, today.monthValue, today.dayOfMonth)
        val p = inferred.split("-")
        val inferredLabel = "${p[0]}-${p[1]}学年第${p[2]}学期"
        coEvery { repository.getRemoteSemesterOptions() } returns
            Result.success(listOf(SemesterOption(remoteId = "998", label = inferredLabel)))
        coEvery { repository.fetchSpecifiedSemester(any(), any()) } returns Result.success(0)

        val (msgs, job) = startCollector(viewModel.uiMessage)
        viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
        job.cancel()

        assertEquals(listOf("教务尚未发布 $inferred 课表"), msgs)
        coVerify(exactly = 0) { repository.promoteCurrentSemester(any()) }
    }

    @Test
    fun `Step3-5 学期列表因登录已过期失败时跳过补抓且不打断主同步`() = runTest {
        coEvery { repository.getCurrentSemester() } returns "2014-2015-2"
        val homeHtml = "<html>本周为第1教学周 2015-2016学年第1学期</html>"
        every { repository.parseCurrentWeekFromHtml(homeHtml) } returns ("2015-2016-1" to 1)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())
        coEvery { repository.getRemoteSemesterOptions() } returns Result.failure(SessionExpiredException())

        val (msgs, job) = startCollector(viewModel.uiMessage)
        viewModel.onCasLoginSuccess("<html>课表</html>", homeHtml)
        job.cancel()

        // [v158] 主同步照常完成（Step3 升级）；补抓不发生、不升级推断学期、不弹补抓失败提示
        coVerify { userPreferences.saveCurrentSemester("2015-2016-1") }
        coVerify(exactly = 0) { repository.fetchSpecifiedSemester(any(), any()) }
        coVerify(exactly = 0) { repository.promoteCurrentSemester(any()) }
        assertFalse(msgs.any { it.startsWith("自动获取") })
    }

    // ================ [v162] 静默重登采集：告知与输入框 ================

    /** 没问过静默重登；已存学号作为预填值 */
    private fun notAskedYet(prefill: String = "") {
        coEvery { userPreferences.getSilentReloginAskedOnce() } returns false
        every { userPreferences.studentId } returns flowOf(prefill)
    }

    private fun syncSucceeds() {
        every { repository.parseCurrentWeekFromHtml(any()) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())
    }

    /** 走到输入框这一步 */
    private fun reachInput(prefill: String = "") {
        notAskedYet(prefill)
        syncSucceeds()
        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
        viewModel.onCredentialNoticeAgreed()
    }

    private suspend fun prompt() = viewModel.uiState.first().credentialPrompt

    @Test
    fun `v162 没问过时同步成功后弹告知而不是直接回课表页`() = runTest {
        notAskedYet()
        syncSucceeds()
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)

        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")

        navJob.cancel()
        assertEquals(CredentialPrompt.Notice, prompt())
        assertTrue(navs.isEmpty())
        // 课表照常入库，只是回课表页这一步先停住
        coVerify { repository.parseTableObjectToCourses("<html>课表</html>", "2025-2026-2") }
    }

    @Test
    fun `v162 同意后进输入框并预填已存的学号`() = runTest {
        reachInput(prefill = "FAKE_PREFILL_ID")

        assertEquals(CredentialPrompt.Input(username = "FAKE_PREFILL_ID"), prompt())
    }

    @Test
    fun `v162 明确拒绝记已问并回课表页`() = runTest {
        notAskedYet()
        syncSucceeds()
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)
        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")

        viewModel.onCredentialNoticeDeclined()

        navJob.cancel()
        coVerify(exactly = 1) { enrollment.decline() }
        assertEquals(CredentialPrompt.None, prompt())
        assertEquals(1, navs.size)
        assertTrue(viewModel.uiState.first().isLoggedIn)
    }

    @Test
    fun `v162 关掉输入框不记已问但仍回课表页`() = runTest {
        reachInput()
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)

        viewModel.onCredentialInputClosed()

        navJob.cancel()
        coVerify(exactly = 0) { enrollment.decline() }
        assertEquals(CredentialPrompt.None, prompt())
        assertEquals(1, navs.size)
    }

    @Test
    fun `v162 校验通过保存后提示已开启并回课表页`() = runTest {
        reachInput()
        coEvery { enrollment.saveWithValidation(fakeUsername, fakePassword) } returns SilentReloginEnrollment.SaveResult.Saved
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)
        val (msgs, msgJob) = startCollector(viewModel.uiMessage)

        viewModel.onCredentialSubmitted(fakeUsername, fakePassword)

        navJob.cancel()
        msgJob.cancel()
        coVerify(exactly = 1) { enrollment.saveWithValidation(fakeUsername, fakePassword) }
        assertEquals(CredentialPrompt.None, prompt())
        assertEquals(listOf(LoginViewModel.MESSAGE_SAVED), msgs)
        assertEquals(1, navs.size)
    }

    @Test
    fun `v162 密码错误留在输入框提示重输不导航`() = runTest {
        reachInput()
        coEvery { enrollment.saveWithValidation(fakeUsername, fakePassword) } returns SilentReloginEnrollment.SaveResult.WrongPassword
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)

        viewModel.onCredentialSubmitted(fakeUsername, fakePassword)

        navJob.cancel()
        assertEquals(
            CredentialPrompt.Input(username = fakeUsername, validating = false, message = LoginViewModel.MESSAGE_WRONG_PASSWORD),
            prompt()
        )
        assertTrue(navs.isEmpty())
        assertFalse(viewModel.uiState.first().isLoggedIn)
    }

    @Test
    fun `v162 暂时无法验证时提示密码未保存且不记已问`() = runTest {
        reachInput()
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)
        val outcomes = listOf(
            CasLoginOutcome.CaptchaRequired,
            CasLoginOutcome.PageChanged,
            CasLoginOutcome.Network,
            CasLoginOutcome.Unknown
        )
        for (outcome in outcomes) {
            coEvery { enrollment.saveWithValidation(fakeUsername, fakePassword) } returns
                SilentReloginEnrollment.SaveResult.NotVerified(outcome)

            viewModel.onCredentialSubmitted(fakeUsername, fakePassword)

            assertEquals(
                CredentialPrompt.Input(
                    username = fakeUsername,
                    validating = false,
                    message = LoginViewModel.MESSAGE_NOT_VERIFIED,
                    showWebViewFallback = true
                ),
                prompt()
            )
        }

        navJob.cancel()
        assertTrue(navs.isEmpty())
        coVerify(exactly = 0) { enrollment.decline() }
    }

    @Test
    fun `v162 密码未能保存时提示稍后重试`() = runTest {
        reachInput()
        coEvery { enrollment.saveWithValidation(fakeUsername, fakePassword) } returns SilentReloginEnrollment.SaveResult.SaveFailed

        viewModel.onCredentialSubmitted(fakeUsername, fakePassword)

        assertEquals(
            CredentialPrompt.Input(
                username = fakeUsername,
                validating = false,
                message = LoginViewModel.MESSAGE_SAVE_FAILED,
                showWebViewFallback = true
            ),
            prompt()
        )
    }

    @Test
    fun `v162 提交时学号去掉首尾空白`() = runTest {
        reachInput()
        coEvery { enrollment.saveWithValidation(fakeUsername, fakePassword) } returns SilentReloginEnrollment.SaveResult.Saved

        viewModel.onCredentialSubmitted("  $fakeUsername  ", fakePassword)

        coVerify(exactly = 1) { enrollment.saveWithValidation(fakeUsername, fakePassword) }
    }

    @Test
    fun `v162 空学号或空密码不提交`() = runTest {
        reachInput()

        viewModel.onCredentialSubmitted("   ", fakePassword)
        viewModel.onCredentialSubmitted(fakeUsername, "")

        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
        assertEquals(CredentialPrompt.Input(username = ""), prompt())
    }

    @Test
    fun `v162 校验进行中不能关掉输入框也不能重复提交`() = runTest {
        reachInput()
        val gate = CompletableDeferred<SilentReloginEnrollment.SaveResult>()
        coEvery { enrollment.saveWithValidation(fakeUsername, fakePassword) } coAnswers { gate.await() }
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)

        viewModel.onCredentialSubmitted(fakeUsername, fakePassword)
        viewModel.onCredentialInputClosed()
        viewModel.onCredentialSubmitted(fakeUsername, fakePassword)
        viewModel.onCredentialNoticeDeclined()

        assertEquals(
            CredentialPrompt.Input(username = fakeUsername, validating = true, message = null),
            prompt()
        )
        assertTrue(navs.isEmpty())
        coVerify(exactly = 1) { enrollment.saveWithValidation(any(), any()) }

        gate.complete(SilentReloginEnrollment.SaveResult.Saved)

        navJob.cancel()
        assertEquals(CredentialPrompt.None, prompt())
        assertEquals(1, navs.size)
    }

    @Test
    fun `v162 不在告知或输入框状态时处理函数都不起作用`() = runTest {
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)

        viewModel.onCredentialNoticeAgreed()
        viewModel.onCredentialNoticeDeclined()
        viewModel.onCredentialInputClosed()
        viewModel.onCredentialSubmitted(fakeUsername, fakePassword)

        navJob.cancel()
        assertEquals(CredentialPrompt.None, prompt())
        assertTrue(navs.isEmpty())
        coVerify(exactly = 0) { enrollment.decline() }
        coVerify(exactly = 0) { enrollment.saveWithValidation(any(), any()) }
    }

    // ================ [v164] 课表直读 ================

    @Test
    fun `onCasLoginSuccess hands the table json to the table object entry`() = runTest {
        every { repository.parseCurrentWeekFromHtml(any()) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.success(emptyList())
        val tableJson = """{"unitCount":11,"total":77,"cells":[]}"""

        viewModel.onCasLoginSuccess(tableJson, "<html>home</html>")
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.parseTableObjectToCourses(tableJson, "2025-2026-2") }
    }

    @Test
    fun `table read failure shows the message and touches nothing`() = runTest {
        val (msgs, job) = startCollector(viewModel.uiMessage)
        val (navs, navJob) = startCollector(viewModel.navigateBackEvent)

        viewModel.onCourseTableReadFailed()
        job.cancel()
        navJob.cancel()

        // 提示一次、不转圈、不导航、不解析、不动任何已存的学期信息
        assertEquals(listOf(LoginViewModel.MESSAGE_TABLE_READ_FAILED), msgs)
        assertEquals(LoginViewModel.MESSAGE_TABLE_READ_FAILED, viewModel.uiState.first().errorMessage)
        assertFalse(viewModel.uiState.first().isLoading)
        assertTrue(navs.isEmpty())
        coVerify(exactly = 0) { repository.parseTableObjectToCourses(any(), any()) }
        coVerify(exactly = 0) { userPreferences.saveCurrentSemester(any()) }
        coVerify(exactly = 0) { userPreferences.saveCurrentWeek(any()) }
    }

    /**
     * 手动收集 SharedFlow：Unconfined 收集器在调用前已订阅（inline 启动并悬挂在 collect 上），
     * 同步发射即时送达——规避 turbine 对「发射先于收集器调度」的时序脆弱（嵌套场景尤甚）。
     */
    private fun <T> TestScope.startCollector(flow: Flow<T>): Pair<MutableList<T>, Job> {
        val collected = mutableListOf<T>()
        val job = launch(UnconfinedTestDispatcher()) { flow.collect { collected += it } }
        return collected to job
    }

    // ================ [v177] 网页登录成功：清挂起标记、换账号重新告知（构建层 S3a） ================

    @Test
    fun `v177 网页登录成功先清挂起标记`() = runTest {
        syncSucceeds()

        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")

        coVerify(exactly = 1) { userPreferences.saveSilentReloginSuspended(null) }
    }

    @Test
    fun `v177 课表解析失败也算登录成功，挂起标记照样清`() = runTest {
        every { repository.parseCurrentWeekFromHtml(any()) } returns ("2025-2026-2" to 19)
        coEvery { repository.parseTableObjectToCourses(any(), any()) } returns Result.failure(Exception("解析失败"))

        viewModel.onCasLoginSuccess("<html>坏课表</html>", "<html>home</html>")

        coVerify(exactly = 1) { userPreferences.saveSilentReloginSuspended(null) }
        assertNotNull(viewModel.uiState.first().errorMessage)
    }

    @Test
    fun `v177 清挂起标记失败不打断同步`() = runTest {
        coEvery { userPreferences.saveSilentReloginSuspended(any()) } throws java.io.IOException("FAKE_STUDENT_0001")
        syncSucceeds()

        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
            assertNotNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `v177 换了账号：清旧密码并重新弹告知`() = runTest {
        coEvery { enrollment.reconcileAccount(any()) } returns true
        syncSucceeds()

        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")

        coVerify(exactly = 1) { enrollment.reconcileAccount(any()) }
        assertEquals(CredentialPrompt.Notice, prompt())
        coVerify(exactly = 0) { enrollment.decline() }
    }

    @Test
    fun `v177 换了账号时学号预填是空的`() = runTest {
        // 应用没存这次网页登录的学号：学号偏好是空的，不拿旧账号的学号预填
        coEvery { enrollment.reconcileAccount(any()) } returns true
        every { userPreferences.studentId } returns flowOf("")
        syncSucceeds()

        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
        viewModel.onCredentialNoticeAgreed()

        assertEquals(CredentialPrompt.Input(username = ""), prompt())
    }

    @Test
    fun `v177 同一个账号且问过：直接回课表页`() = runTest {
        coEvery { repository.getStudentId() } returns "2026001"
        syncSucceeds()

        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
            assertNotNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        coVerify(exactly = 1) { enrollment.reconcileAccount("2026001") }
        assertEquals(CredentialPrompt.None, prompt())
    }

    @Test
    fun `v177 取不到教务内部学生编号：原样交给采集，同步照常`() = runTest {
        coEvery { repository.getStudentId() } returns null
        syncSucceeds()

        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
            assertNotNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        coVerify(exactly = 1) { enrollment.reconcileAccount(null) }
    }

    @Test
    fun `v177 取教务内部学生编号抛异常：同步不受影响`() = runTest {
        coEvery { repository.getStudentId() } throws IllegalStateException("FAKE_STUDENT_0001")
        syncSucceeds()

        viewModel.navigateBackEvent.test {
            viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
            assertNotNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        coVerify(exactly = 1) { enrollment.reconcileAccount(null) }
    }

    @Test
    fun `v177 取教务内部学生编号在登录一成功就发出，不等课表解析`() = runTest {
        val release = CompletableDeferred<Unit>()
        coEvery { repository.getStudentId() } coAnswers {
            release.await()
            null
        }
        syncSucceeds()

        viewModel.onCasLoginSuccess("<html>课表</html>", "<html>home</html>")
        // 学生编号还没回来，课表解析已经做完；比对要等编号
        coVerify(exactly = 1) { repository.parseTableObjectToCourses(any(), any()) }
        coVerify(exactly = 0) { enrollment.reconcileAccount(any()) }

        release.complete(Unit)
        coVerify(exactly = 1) { enrollment.reconcileAccount(null) }
    }
}
