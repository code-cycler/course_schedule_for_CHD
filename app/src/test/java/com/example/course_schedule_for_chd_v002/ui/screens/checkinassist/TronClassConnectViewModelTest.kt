package com.example.course_schedule_for_chd_v002.ui.screens.checkinassist

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.service.checkin.polling.PollingRelauncher
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPollResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * [v178] 连接页「重连闭环」的单测（构建层 S3b「重连闭环」）。
 *
 * 连接成功以连接后的自检为准：自检通过才让闭环去拉起轮询；自检判失效就不拉起。
 * 自检请求换成替身，不联网。测试数据全是假的
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TronClassConnectViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val prefs = mockk<UserPreferences>(relaxed = true)
    private val relauncher = mockk<PollingRelauncher>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        // 已存着一份连接：初始化直接显示「已连接」，不去查学校域名（那是真实网络请求）
        coEvery { prefs.tronClassToken } returns flowOf("FAKE_STORED_CREDENTIAL")
        coEvery { prefs.tronClassBaseUrl } returns flowOf("https://course-online.example.invalid")
        coEvery { prefs.tronClassConnectedAt } returns flowOf(0L)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(selfTest: TronClassPollResult): TronClassConnectViewModel {
        coEvery { prefs.saveTronClassConnection(any(), any()) } returns Unit
        return TronClassConnectViewModel(
            prefs = prefs,
            relauncher = relauncher,
            selfTestPoll = { _, _ -> selfTest },
        )
    }

    @Test
    fun `a passed self check after capturing counts as connected and hands over to the loop`() = runTest {
        val vm = viewModel(TronClassPollResult.NoActiveCheckIn)

        vm.onTokenCaptured(signalToken = "FAKE_SIGNAL", originUrl = "https://course-online.example.invalid/x")

        coVerify(exactly = 1) { relauncher.onReconnected(selfTestPassed = true) }
        assertEquals(ConnectStage.Connected, vm.uiState.value.stage)
    }

    @Test
    fun `a found check-in also counts as connected`() = runTest {
        val vm = viewModel(TronClassPollResult.FoundCheckIn(emptyList(), "{}"))

        vm.onTokenCaptured("FAKE_SIGNAL", "https://course-online.example.invalid/x")

        coVerify(exactly = 1) { relauncher.onReconnected(selfTestPassed = true) }
    }

    @Test
    fun `an expired credential is saved but does not relaunch polling`() = runTest {
        val vm = viewModel(TronClassPollResult.SessionExpired)

        vm.onTokenCaptured("FAKE_SIGNAL", "https://course-online.example.invalid/x")

        coVerify(exactly = 1) { relauncher.onReconnected(selfTestPassed = false) }
    }

    @Test
    fun `a network error during the self check does not relaunch polling`() = runTest {
        val vm = viewModel(TronClassPollResult.NetworkError("FAKE"))

        vm.onTokenCaptured("FAKE_SIGNAL", "https://course-online.example.invalid/x")

        coVerify(exactly = 1) { relauncher.onReconnected(selfTestPassed = false) }
    }

    @Test
    fun `rerunning the self check by hand does not relaunch polling`() = runTest {
        // 手动「重新自检」不是一次连接，不触发闭环
        viewModel(TronClassPollResult.NoActiveCheckIn).rerunSelfTest()

        coVerify(exactly = 0) { relauncher.onReconnected(any()) }
    }

    @Test
    fun `auto connect succeeds on entry when unified auth is saved and disconnected`() = runTest {
        coEvery { prefs.tronClassToken } returns flowOf(null)
        coEvery { prefs.tronClassBaseUrl } returns flowOf("https://course-online.example.invalid")
        val vm = TronClassConnectViewModel(
            prefs = prefs,
            relauncher = relauncher,
            selfTestPoll = { _, _ -> TronClassPollResult.NoActiveCheckIn },
            hasSavedUnifiedAuth = { true },
            autoReconnect = { com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector.Outcome.Success },
        )

        assertEquals(ConnectStage.Connected, vm.uiState.value.stage)
        coVerify(exactly = 1) { relauncher.onReconnected(selfTestPassed = true) }
    }

    @Test
    fun `auto connect failure falls back cleanly with plain Chinese hint`() = runTest {
        coEvery { prefs.tronClassToken } returns flowOf(null)
        val vm = TronClassConnectViewModel(
            prefs = prefs,
            relauncher = relauncher,
            selfTestPoll = { _, _ -> TronClassPollResult.NoActiveCheckIn },
            hasSavedUnifiedAuth = { true },
            autoReconnect = {
                com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TronClassReconnector.Outcome.Failed(
                    com.example.course_schedule_for_chd_v002.data.local.trace.SyncTraceStore.ReconnectResult.OFFLINE
                )
            },
            orgLookup = { null },
        )

        assertEquals(true, vm.uiState.value.canAutoConnect)
        assertEquals("当前没有网络，联网后可再试，或在下方网页登录", vm.uiState.value.autoConnectMessage)
        coVerify(exactly = 0) { relauncher.onReconnected(any()) }
    }

    @Test
    fun `encryption failure on save surfaces friendly message without crashing`() = runTest {
        coEvery { prefs.saveTronClassConnection(any(), any()) } throws
            com.example.course_schedule_for_chd_v002.data.local.security.CredentialStoreException()
        val vm = TronClassConnectViewModel(
            prefs = prefs,
            relauncher = relauncher,
            selfTestPoll = { _, _ -> TronClassPollResult.NoActiveCheckIn },
        )

        vm.onTokenCaptured("FAKE_SIGNAL", "https://course-online.example.invalid/x")

        assertEquals("无法安全保存畅课登录状态，请重试", vm.uiState.value.autoConnectMessage)
        coVerify(exactly = 0) { relauncher.onReconnected(any()) }
    }
}
