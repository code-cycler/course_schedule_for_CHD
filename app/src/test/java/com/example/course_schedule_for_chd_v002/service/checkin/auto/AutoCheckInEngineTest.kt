package com.example.course_schedule_for_chd_v002.service.checkin.auto

import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInDeduper
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerEvent
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerSource
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import com.example.course_schedule_for_chd_v002.service.mocklocation.LocationSelection
import com.example.course_schedule_for_chd_v002.util.geo.CoordinateConverter
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v139] C4 自动签到引擎 mockwebserver 全链单测（L2 C4 ⑤：三端点 rollcalls 不在此层——
 * 发现归轮询器；本层 = lite + answer 两端点的引擎链路全覆盖）。
 *
 * 覆盖：Submitted 全参数校验（路径/头/body GCJ-02 转换）、useBeacon 分叉、OutOfScope、
 * Rejected、SessionExpired（lite 与 answer 两处 302）、开关/去重/位置三闸、deviceID 一致性。
 */
class AutoCheckInEngineTest {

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
        selection: LocationSelection.Result = LocationSelection.Result.Auto(testLocation)
    ): AutoCheckInEngine = AutoCheckInEngine(
        baseUrl = { server.url("/").toString().trimEnd('/') },
        token = { "session=fake-cookie" },
        autoSubmitEnabled = { enabled },
        deviceIdProvider = { "test-device-id" },
        locationResolver = { hint ->
            AutoCheckInEngine.LocationResolution(hint ?: "高等数学", selection, "课程关联:高等数学")
        }
    )

    private fun liteResponse(useBeacon: Boolean) =
        MockResponse().setBody("""{"id":999,"useBeacon":$useBeacon}""")

    // ================ 全链 Submitted ================

    @Test
    fun `gps radar full chain submits with gcj02 body and cookie auth`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(MockResponse().setBody("""{"distance":12.3}"""))

        val result = engine().handle("999", "高等数学")

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Submitted)
        val submitted = result as AutoCheckInResult.Submitted

        // lite 请求：路径 + Cookie 鉴权（[v137] 通道）
        val lite = server.takeRequest()
        assertEquals("/api/rollcall/999/lite", lite.path)
        assertEquals("session=fake-cookie", lite.getHeader("Cookie"))
        assertEquals("XMLHttpRequest", lite.getHeader("X-Requested-With"))

        // PUT 请求：路径带 api_version、body 全参数、坐标 = WGS-84 → GCJ-02
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/rollcall/999/answer?api_version=1.76", put.path)
        // [v149] Content-Type 断言（真机 500 修复锚：裸 body 疑致服务端 500，见 B5 §6.3 补记；
        // OkHttp String.toRequestBody 会自动补 "; charset=utf-8"，断言用前缀匹配）
        assertTrue(
            "Content-Type 应为 application/json，得 ${put.getHeader("Content-Type")}",
            put.getHeader("Content-Type")?.startsWith("application/json") == true
        )
        val body = put.body.readUtf8()
        assertTrue(body.contains("\"deviceId\":\"test-device-id\""))
        val (gcjLat, gcjLng) = CoordinateConverter.wgs84ToGcj02(34.3821, 108.9321)
        assertTrue(
            "body 应含 GCJ 纬度 ${String.format("%.6f", gcjLat)}，得 $body",
            body.contains("\"latitude\":${String.format("%.6f", gcjLat)}")
        )
        assertTrue(
            "body 应含 GCJ 经度，得 $body",
            body.contains("\"longitude\":${String.format("%.6f", gcjLng)}")
        )
        listOf("speed", "accuracy", "altitude", "altitudeAccuracy", "heading").forEach {
            assertTrue("body 缺 $it: $body", body.contains("\"$it\":"))
        }
        // 结果字段（grill Q4 错配可追溯）
        assertEquals("高等数学", submitted.courseHint)
        assertEquals("WM2301", submitted.locationName)
        assertEquals("课程关联:高等数学", submitted.matchBasis)
        assertEquals(gcjLat, submitted.latitude!!, 1e-9)
        assertEquals(gcjLng, submitted.longitude!!, 1e-9)
    }

    // ================ useBeacon 分叉 ================

    @Test
    fun `beacon rollcall skipped without answer request`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = true))

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Skipped.BeaconNotSupported)
        assertEquals(1, server.requestCount) // 只有 lite，无 PUT
    }

    @Test
    fun `lite missing useBeacon key treated as beacon conservatively`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"id":999}"""))

        val result = engine().handle("999", null)

        // 无法证明非蓝牙 → 保守不提交（宁可降级不可乱试）
        assertTrue(result is AutoCheckInResult.Skipped.BeaconNotSupported)
        assertEquals(1, server.requestCount)
    }

    // ================ 提交失败分支 ================

    @Test
    fun `out of scope error code mapped to Failed-OutOfScope`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"radar_out_of_rollcall_scope"}"""))

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Failed.OutOfScope)
        assertEquals(2, server.requestCount) // OutOfScope 不换坐标重试
    }

    @Test
    fun `other error code mapped to Failed-Rejected with code`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(
            MockResponse().setResponseCode(409)
                .setBody("""{"error":"rollcall_device_already_in_use"}""")
        )

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Failed.Rejected)
        assertEquals("rollcall_device_already_in_use", (result as AutoCheckInResult.Failed.Rejected).code)
    }

    @Test
    fun `answer 302 mapped to Failed-SessionExpired`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(MockResponse().setResponseCode(302))

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Failed.SessionExpired)
    }

    @Test
    fun `lite 302 mapped to Failed-SessionExpired without answer`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302))

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Failed.SessionExpired)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `lite http 500 mapped to Failed-Network`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Failed.Network)
    }

    // ================ 三闸（开关/去重/位置）================

    @Test
    fun `switch off skips before any request`() = runBlocking {
        val result = engine(enabled = false).handle("999", null)

        assertTrue(result is AutoCheckInResult.Skipped.SwitchOff)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `dedup hit skips when same rollcall recently responded`() = runBlocking {
        // 旧管线刚响应过同一 rollcallId（去重键 = id:999）
        CheckInDeduper.shouldSuppress(
            CheckInTriggerEvent(source = CheckInTriggerSource.Polling, checkInId = "999")
        )

        val result = engine().handle("999", null)

        assertTrue(result is AutoCheckInResult.Skipped.DebouncedBySession)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `no saved location skips after lite`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))

        val result = engine(selection = LocationSelection.Result.Empty).handle("999", null)

        assertTrue(result is AutoCheckInResult.Skipped.NoLocation)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `ambiguous location skips with candidate count`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))

        val result = engine(
            selection = LocationSelection.Result.NeedManual(listOf(testLocation, testLocation.copy(id = 2)))
        ).handle("999", null)

        assertTrue(result is AutoCheckInResult.Skipped.AmbiguousLocation)
        assertEquals(2, (result as AutoCheckInResult.Skipped.AmbiguousLocation).candidates)
        assertEquals(1, server.requestCount) // 不盲选第一个提交
    }

    // ================ [v140] C5 去重闸只读语义（防回落拦截缺陷）================

    @Test
    fun `submitted marks session - next tick same rollcall skips without requests`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val first = engine().handle("997", null)
        assertTrue(first is AutoCheckInResult.Submitted)

        // 第二拍：闸只读命中（markSession 已写）→ 静默跳过，不发任何请求（防重复提交）
        val second = engine().handle("997", null)
        assertTrue("得 ${second.code()}", second is AutoCheckInResult.Skipped.DebouncedBySession)
        assertEquals(2, server.requestCount)
    }

    // ================ [v151] F2 分型分发（ADR-0013 决策 3，F019 step 3）================

    @Test
    fun `number kind skips without any request - 404 eradicated`() = runBlocking {
        // 11-03 669759 实录对照：number 类型误走雷达 answer → HTTP 404 + 误导横幅。
        // F2 后 number 判型零请求（不打 answer、不消耗 10 次提交额度）
        val result = engine().handle("999", null, RollcallKind.NUMBER)

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Skipped.NumberDetected)
        assertEquals("零请求（无 lite 无 PUT）", 0, server.requestCount)
    }

    @Test
    fun `number kind guides before token check - expired session still guided`() = runBlocking {
        // 分流在 base/token 检查之前：token 过期时数字引导仍应发出（用户去畅课输码，
        // 届时畅课自己会要求重登）——引导不依赖本 App 网络凭据
        val noToken = AutoCheckInEngine(
            baseUrl = { server.url("/").toString().trimEnd('/') },
            token = { null },
            autoSubmitEnabled = { true },
            deviceIdProvider = { "test-device-id" },
            locationResolver = { hint ->
                AutoCheckInEngine.LocationResolution(hint, LocationSelection.Result.Auto(testLocation), "唯一位置")
            }
        )
        val result = noToken.handle("999", null, RollcallKind.NUMBER)

        assertTrue(result is AutoCheckInResult.Skipped.NumberDetected)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `number detected marks session - next tick debounced without re-guiding`() = runBlocking {
        // 点名窗口 5 分钟 × 15s 一拍 ≈ 20 拍——markSession 保证引导通知只发一次，
        // 后续拍 DebouncedBySession 静默（与 Submitted 同去重键：同签到已响应过）
        val first = engine().handle("994", null, RollcallKind.NUMBER)
        assertTrue(first is AutoCheckInResult.Skipped.NumberDetected)

        val second = engine().handle("994", null, RollcallKind.NUMBER)
        assertTrue("得 ${second.code()}", second is AutoCheckInResult.Skipped.DebouncedBySession)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `switch off still wins before number dispatch`() = runBlocking {
        // 开关检查在分型之前（现状语义保持）：关 = 用户明确不要自动链，回落旧管线
        val result = engine(enabled = false).handle("999", null, RollcallKind.NUMBER)
        assertTrue(result is AutoCheckInResult.Skipped.SwitchOff)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `explicit radar kind keeps radar chain unregressed`() = runBlocking {
        // 显式 RADAR 判型 → 现状链零回归（lite + answer 全链照走）
        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))

        val result = engine().handle("993", null, RollcallKind.RADAR)

        assertTrue("得 ${result.code()}", result is AutoCheckInResult.Submitted)
        assertEquals(2, server.requestCount)
        assertEquals("/api/rollcall/993/lite", server.takeRequest().path)
        assertEquals("PUT", server.takeRequest().method)
    }

    @Test
    fun `unknown kind conservative radar chain same as default`() = runBlocking {
        // 判据缺失（source/flags 全 null）→ UNKNOWN 保守走雷达链（F019 step 3：
        // type=null 保守），lite 的 useBeacon 兜底仍拦蓝牙
        server.enqueue(liteResponse(useBeacon = true))
        server.enqueue(liteResponse(useBeacon = true))

        val explicit = engine().handle("992", null, RollcallKind.UNKNOWN)
        val defaulted = engine().handle("991", null)

        assertTrue(explicit is AutoCheckInResult.Skipped.BeaconNotSupported)
        assertTrue(defaulted is AutoCheckInResult.Skipped.BeaconNotSupported)
        assertEquals(2, server.requestCount) // 各一次 lite，零 PUT
    }

    @Test
    fun `skipped beacon does not pollute deduper - fallback pipeline stays alive`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = true))
        val result = engine().handle("996", null)
        assertTrue(result is AutoCheckInResult.Skipped.BeaconNotSupported)

        // 关键回归：引擎闸只读不写——Skipped 回落旧管线（onEvent→强通知+Mock）不被拦
        val event = CheckInTriggerEvent(source = CheckInTriggerSource.Polling, checkInId = "996")
        assertFalse(CheckInDeduper.hasRecentSession(event))
    }

    @Test
    fun `old pipeline responded first - engine reads and skips`() = runBlocking {
        // 旧管线已处理过同一 rollcall（记录型写入）→ 引擎闸只读命中静默跳过，零请求
        CheckInDeduper.shouldSuppress(
            CheckInTriggerEvent(source = CheckInTriggerSource.Polling, checkInId = "995")
        )
        val result = engine().handle("995", null)
        assertTrue(result is AutoCheckInResult.Skipped.DebouncedBySession)
        assertEquals(0, server.requestCount)
    }

    // ================ 结果码与通知文案素材 ================

    @Test
    fun `result codes are short and traceable`() = runBlocking {
        server.enqueue(liteResponse(useBeacon = true))
        val skipped = engine().handle("999", null)
        assertEquals("SKIP_BEACON", skipped.code())

        server.enqueue(liteResponse(useBeacon = false))
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val submitted = engine().handle("998", null)
        assertTrue(submitted.code().startsWith("SUBMITTED"))
        assertTrue(submitted.code().contains("WM2301"))
    }

    @Test
    fun `match basis helper priority room over course over memory over unique`() {
        val loc = testLocation
        // [v144] 教室级最优先：matchRooms 命中 selected 的教室 tag 时，即使课程也关联仍报教室
        assertEquals(
            "教室tag匹配",
            locationMatchBasis(
                listOf(loc, loc.copy(id = 2)), loc, "高等数学",
                rememberedLocationId = 1L, matchRooms = setOf("WM2301")
            )
        )
        assertEquals(
            "课程关联:高等数学",
            locationMatchBasis(listOf(loc, loc.copy(id = 2)), loc, "高等数学", rememberedLocationId = null)
        )
        assertEquals(
            "记忆位置",
            locationMatchBasis(listOf(loc, loc.copy(id = 2)), loc.copy(linkedCourseIds = emptyList()), null, rememberedLocationId = 1L)
        )
        assertEquals(
            "唯一位置",
            locationMatchBasis(listOf(loc), loc, null, rememberedLocationId = null)
        )
        assertNotNull(CoordinateConverter.wgs84ToGcj02(34.0, 108.0))
        assertFalse(CoordinateConverter.isOutOfChina(34.0, 108.0))
    }
}
