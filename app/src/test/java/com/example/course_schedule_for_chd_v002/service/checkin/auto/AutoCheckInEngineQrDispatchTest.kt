package com.example.course_schedule_for_chd_v002.service.checkin.auto

import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInDeduper
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerEvent
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerSource
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import com.example.course_schedule_for_chd_v002.service.mocklocation.LocationSelection
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v152] E3 引擎 QR 分流矩阵（L1 §1：与 number 分流同位——会话去重后、baseUrl/token 检查前；
 * ADR-0014 决策 1）：
 * - 零请求（不打 lite/answer——QR data 学生端 API 不回传，404 误打根除）；
 * - 分流先于 base/token 检查（token 过期也该引导拍码）；
 * - markSession 防重拍（点名窗口 15s 一拍，引导通知恰一次）；
 * - 开关关闭先于分型（对齐 number 测试范式）；
 * - UNKNOWN 不回归（仍走雷达链）。
 */
class AutoCheckInEngineQrDispatchTest {

    private lateinit var server: MockWebServer

    private val testLocation = CheckInLocation(
        id = 1L,
        name = "WM2301",
        latitude = 34.3821,
        longitude = 108.9321,
        linkedCourseIds = listOf("高等数学"),
        linkedRoomNames = listOf("WM2301")
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        CheckInDeduper.reset()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun engine(
        enabled: Boolean = true,
        withToken: Boolean = true
    ): AutoCheckInEngine = AutoCheckInEngine(
        baseUrl = { server.url("/").toString().trimEnd('/') },
        token = { if (withToken) "session=fake-cookie" else null },
        autoSubmitEnabled = { enabled },
        deviceIdProvider = { "test-device-id" },
        locationResolver = { hint ->
            AutoCheckInEngine.LocationResolution(hint ?: "高等数学", LocationSelection.Result.Auto(testLocation), "唯一位置")
        }
    )

    // ================ 零请求分流 ================

    @Test
    fun `qr kind skips with zero requests - no lite no answer`() = runBlocking {
        val result = engine().handle("700", null, RollcallKind.QR)

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Skipped.QrDetected)
        assertEquals("零请求（无 lite 无 PUT）", 0, server.requestCount)
    }

    @Test
    fun `qr dispatch precedes base and token check - expired session still guided`() = runBlocking {
        // 分流在 base/token 检查之前：token 过期时拍码引导仍应发出（引导不依赖网络凭据，
        // number 分流同位语义）
        val noToken = engine(withToken = false)
        val result = noToken.handle("700", "高等数学", RollcallKind.QR)

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Skipped.QrDetected)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `qr detected marks session - next tick debounced without re-guiding`() = runBlocking {
        // 点名窗口 15s 一拍：markSession 保证引导只发一次，后续拍 DebouncedBySession 静默
        val first = engine().handle("701", null, RollcallKind.QR)
        assertTrue(first is AutoCheckInResult.Skipped.QrDetected)

        val second = engine().handle("701", null, RollcallKind.QR)
        assertTrue("得 ${second.code()}", second is AutoCheckInResult.Skipped.DebouncedBySession)
        assertEquals(0, server.requestCount)
    }

    // ================ 开关先于分型 ================

    @Test
    fun `switch off still wins before qr dispatch`() = runBlocking {
        // 对齐 number 测试范式：关 = 用户明确不要自动链，回落旧管线
        val result = engine(enabled = false).handle("700", null, RollcallKind.QR)
        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Skipped.SwitchOff)
        assertEquals(0, server.requestCount)
    }

    // ================ 邻链零回归 ================

    @Test
    fun `unknown kind still walks radar chain unregressed`() = runBlocking {
        // UNKNOWN 不回归：判据缺失保守走雷达链（lite 预检照发，useBeacon 兜底仍拦蓝牙）
        server.enqueue(MockResponse().setBody("""{"id":702,"useBeacon":true}"""))

        val result = engine().handle("702", null, RollcallKind.UNKNOWN)

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Skipped.BeaconNotSupported)
        assertEquals("仅 lite，无 PUT", 1, server.requestCount)
    }

    @Test
    fun `number kind still dispatched before qr branch - guidance family intact`() = runBlocking {
        // number 分流零改动回归：仍返回 NumberDetected 且零请求
        val result = engine().handle("703", null, RollcallKind.NUMBER)
        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Skipped.NumberDetected)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `explicit radar kind keeps radar full chain unregressed`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":704,"useBeacon":false}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))

        val result = engine().handle("704", null, RollcallKind.RADAR)

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Submitted)
        assertEquals(2, server.requestCount)
        assertEquals("/api/rollcall/704/lite", server.takeRequest().path)
        assertEquals("PUT", server.takeRequest().method)
    }

    @Test
    fun `qr skipped does not pollute fallback pipeline via deduper write-through`() = runBlocking {
        // 与 number 同语义：QrDetected 是 markSession 显式写入（防重拍引导），而非回落拦截——
        // 引擎闸对 QR 的 hasRecentSession 命中即跳过，不再发任何请求
        engine().handle("705", null, RollcallKind.QR)
        val event = CheckInTriggerEvent(source = CheckInTriggerSource.Polling, checkInId = "705")
        assertTrue(CheckInDeduper.hasRecentSession(event))
        assertFalse(
            "首拍引擎闸不写记录（去重后闸只读）——markSession 只在分流命中时发生",
            CheckInDeduper.hasRecentSession(
                CheckInTriggerEvent(source = CheckInTriggerSource.Polling, checkInId = "未处理过的id")
            )
        )
    }
}
