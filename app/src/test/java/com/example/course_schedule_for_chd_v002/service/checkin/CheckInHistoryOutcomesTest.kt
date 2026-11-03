package com.example.course_schedule_for_chd_v002.service.checkin

import com.example.course_schedule_for_chd_v002.data.repository.CheckInChannel
import com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryEvent
import com.example.course_schedule_for_chd_v002.data.repository.CheckInHistoryRepository
import com.example.course_schedule_for_chd_v002.service.checkin.auto.AutoCheckInResult
import com.example.course_schedule_for_chd_v002.service.checkin.auto.NumberCodeSubmitter
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import com.example.course_schedule_for_chd_v002.service.checkin.qr.QrCodeSubmitter
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v152] E3 历史写入接线单测：三链终态 → outcome 短码闭集映射（channel=Auto/Guidance/
 * Manual/RemoteInput 四通道闭集的字段映射在 E2 CheckInHistoryRepositoryTest 已锚，
 * 此处锚「终态 → 短码」单源与 [RollcallHistoryRecorder] 会话级去重）。
 */
class CheckInHistoryOutcomesTest {

    // ================ 自动链终态映射（PollingService 写入点①/④） ================

    @Test
    fun `auto result maps to closed-set short outcomes`() {
        val cases: List<Pair<String, AutoCheckInResult>> = listOf(
            "SUBMITTED" to AutoCheckInResult.Submitted(
                submittedAt = 0L, courseHint = null, locationName = "WM2301",
                latitude = 0.0, longitude = 0.0, matchBasis = "唯一位置"
            ),
            "SKIP_SWITCH_OFF" to AutoCheckInResult.Skipped.SwitchOff,
            "SKIP_BEACON" to AutoCheckInResult.Skipped.BeaconNotSupported,
            "SKIP_NO_LOCATION" to AutoCheckInResult.Skipped.NoLocation,
            "SKIP_DEBOUNCED" to AutoCheckInResult.Skipped.DebouncedBySession,
            "SKIP_AMBIGUOUS" to AutoCheckInResult.Skipped.AmbiguousLocation(3),
            "SKIP_NUMBER_DETECTED" to AutoCheckInResult.Skipped.NumberDetected,
            "SKIP_QR_DETECTED" to AutoCheckInResult.Skipped.QrDetected,
            "FAIL_OUT_OF_SCOPE" to AutoCheckInResult.Failed.OutOfScope,
            "FAIL_REJECTED" to AutoCheckInResult.Failed.Rejected("rollcall_device_already_in_use"),
            "FAIL_NETWORK" to AutoCheckInResult.Failed.Network("timeout"),
            "FAIL_SESSION_EXPIRED" to AutoCheckInResult.Failed.SessionExpired
        )
        cases.forEach { (expected, result) ->
            assertEquals("[$result]", expected, result.historyOutcome())
        }
    }

    @Test
    fun `auto outcomes carry no parameter suffix`() {
        // 短码闭集纪律：与 code() 不同，历史列不得带括号参数（检索语义）
        val submitted = AutoCheckInResult.Submitted(
            submittedAt = 0L, courseHint = "高等数学", locationName = "WM2301",
            latitude = 1.0, longitude = 2.0, matchBasis = "记忆位置"
        )
        assertEquals("SUBMITTED", submitted.historyOutcome())
        assertFalse(submitted.historyOutcome().contains("("))
        assertEquals(
            "FAIL_REJECTED",
            AutoCheckInResult.Failed.Rejected("some_code").historyOutcome()
        )
    }

    // ================ 二维码代提交终态映射（写入点③ Manual） ================

    @Test
    fun `qr submitter result maps to closed-set short outcomes`() {
        val cases: List<Pair<String, QrCodeSubmitter.Result>> = listOf(
            "SUBMITTED" to QrCodeSubmitter.Result.Submitted("data-token"),
            "QR_EXPIRED" to QrCodeSubmitter.Result.QrExpired,
            "ALREADY_CLOSED" to QrCodeSubmitter.Result.AlreadyClosed,
            "REJECTED" to QrCodeSubmitter.Result.Rejected("not_found_qr_rollcall"),
            "NETWORK" to QrCodeSubmitter.Result.Network("timeout"),
            "SESSION_EXPIRED" to QrCodeSubmitter.Result.SessionExpired
        )
        cases.forEach { (expected, result) ->
            assertEquals("[$result]", expected, result.historyOutcome())
        }
    }

    // ================ 数字直输提交终态映射（写入点② RemoteInput） ================

    @Test
    fun `number submitter result maps to closed-set short outcomes`() {
        val cases: List<Pair<String, NumberCodeSubmitter.Result>> = listOf(
            "SUBMITTED" to NumberCodeSubmitter.Result.Submitted("1234"),
            "WRONG_NUMBER_CODE" to NumberCodeSubmitter.Result.WrongCode,
            "ALREADY_CLOSED" to NumberCodeSubmitter.Result.AlreadyClosed,
            "REJECTED" to NumberCodeSubmitter.Result.Rejected("rollcall_unknown_student"),
            "NETWORK" to NumberCodeSubmitter.Result.Network("timeout"),
            "SESSION_EXPIRED" to NumberCodeSubmitter.Result.SessionExpired
        )
        cases.forEach { (expected, result) ->
            assertEquals("[$result]", expected, result.historyOutcome())
        }
    }

    // ================ RollcallHistoryRecorder 会话级去重 ================

    private lateinit var repository: CheckInHistoryRepository
    private lateinit var recorder: RollcallHistoryRecorder

    @Before
    fun setup() {
        repository = mockk(relaxed = true)
        recorder = RollcallHistoryRecorder(repository)
    }

    private fun event(rollcallId: String, outcome: String) = CheckInHistoryEvent(
        rollcallId = rollcallId,
        kind = RollcallKind.QR,
        outcome = outcome,
        channel = CheckInChannel.AUTO
    )

    @Test
    fun `same rollcall and outcome records once`() = runTest {
        coEvery { repository.record(any()) } returns 1L
        assertTrue(recorder.recordOnce(event("800", "FAIL_NETWORK")))
        assertFalse("同 rollcall 同终态去重（防逐拍刷屏）", recorder.recordOnce(event("800", "FAIL_NETWORK")))
        coVerify(exactly = 1) { repository.record(any()) }
    }

    @Test
    fun `outcome change records again`() = runTest {
        coEvery { repository.record(any()) } returns 1L
        assertTrue(recorder.recordOnce(event("801", "FAIL_NETWORK")))
        assertTrue("换终态（失败→成功）照记", recorder.recordOnce(event("801", "SUBMITTED")))
        coVerify(exactly = 2) { repository.record(any()) }
    }

    @Test
    fun `different rollcalls record independently`() = runTest {
        coEvery { repository.record(any()) } returns 1L
        assertTrue(recorder.recordOnce(event("802", "SUBMITTED")))
        assertTrue(recorder.recordOnce(event("803", "SUBMITTED")))
        coVerify(exactly = 2) { repository.record(any()) }
    }
}
