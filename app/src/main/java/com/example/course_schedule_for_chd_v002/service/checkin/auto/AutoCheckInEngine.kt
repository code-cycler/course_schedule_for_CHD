package com.example.course_schedule_for_chd_v002.service.checkin.auto

import com.example.course_schedule_for_chd_v002.domain.model.CheckInLocation
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInDeduper
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerEvent
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerSource
import com.example.course_schedule_for_chd_v002.service.checkin.polling.JsonScan
import com.example.course_schedule_for_chd_v002.service.checkin.polling.RollcallKind
import com.example.course_schedule_for_chd_v002.service.mocklocation.LocationSelection
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.geo.CoordinateConverter
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

/**
 * [v139] C4 自动签到引擎（L1 §2.1 契约）：单次签到「预检 lite → 闸 → 提交 PUT」同步状态机。
 * 不做发现（轮询器职责）、不做通知/Mock（回调给 PollingService 分发）。
 *
 * 顺序：①总开关 ②会话去重（与旧管线共用 [CheckInDeduper]，键=rollcallId 优先——同一签到
 * 引擎与旧管线天然互斥不双响应）③ GET /api/rollcall/{id}/lite 预检（useBeacon 分叉，
 * B5 §6.2）④位置匹配闸 ⑤ PUT /api/rollcall/{id}/answer?api_version=1.76（B5 §6.1 全参数）。
 *
 * 纪律（L1 §2.1）：单请求 10s；全链 30s 上限（超时按 Failed.Network 处理）；**不重试提交**，
 * OutOfScope 不换坐标重试——宁可降级不可乱试。
 *
 * 鉴权（[v137] 实测收敛，B5 §6.3）：CHD 自建部署 /api 靠 httpOnly session cookie，
 * token 字段语义 = CookieManager 抓取的完整 cookie 串；302/301 与 401/403 同判 SessionExpired。
 * PUT 端点同通道为当前最优推断，待 A2' 真机复验。
 *
 * 依赖全部函数注入（JVM 单测零 Android 依赖）；Android 侧组装见 di/AppModule。
 */
class AutoCheckInEngine(
    private val client: OkHttpClient = defaultClient(),
    private val baseUrl: () -> String?,
    private val token: () -> String?,
    private val autoSubmitEnabled: suspend () -> Boolean,
    private val deviceIdProvider: suspend () -> String,
    private val locationResolver: suspend (courseHint: String?) -> LocationResolution,
    private val now: () -> Long = System::currentTimeMillis
) {

    companion object {
        private const val TAG = "AutoCheckIn"

        /** 单请求超时（秒） */
        private const val REQUEST_TIMEOUT_S = 10L

        /** 全链超时（毫秒）：lite + PUT 两次请求 + 解析余量 */
        private const val TOTAL_CHAIN_TIMEOUT_MS = 30_000L

        /** [v137] 禁跟随重定向 + 10s 单请求超时（超时按 Network 处理） */
        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .readTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .writeTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .build()

        /** 雷达提交 body 的静息定位参数（静止状态合理值；altitude≈西安海拔） */
        private const val BODY_SPEED = "0"
        private const val BODY_ACCURACY = "10"
        private const val BODY_ALTITUDE = "400"
        private const val BODY_ALTITUDE_ACCURACY = "10"
        private const val BODY_HEADING = "0"

        /** lite 预检响应缺 useBeacon 键时的保守判定（无法证明非蓝牙 → 不提交） */
        const val OUT_OF_SCOPE_CODE = "radar_out_of_rollcall_scope"
    }

    /**
     * 位置闸解析结果（Android 侧组装）：补全后的课程提示 + 位置匹配结果 + 匹配依据摘要。
     * courseHint 补全与活跃卡/并集教室计算复用 [com.example.course_schedule_for_chd_v002.service.checkin.CheckInTriggerCoordinator]
     * 的单源逻辑（resolveLocationFor）。
     */
    data class LocationResolution(
        val courseHint: String?,
        val selection: LocationSelection.Result,
        val matchBasis: String
    )

    /**
     * 主入口（调用方放 IO 调度器）。rollcallId = 签到会话 id；courseIdHint = 教务课程名提示
     * （可空——v4 D1 起轮询源先过 CourseTitleMatcher 匹配 course_title（权威信息优先），
     * 未命中才传 null 由位置闸节次推断兜底）；
     * kind = [v151] F2 分型判定（[RollcallKind]；判据 source/is_number/is_radar 单源见
     * [TronClassPoller.rollcallKind]，type 字段恒 "another" 已弃用）。
     *
     * [v151] F2 分型分发（ADR-0013 决策 3）：NUMBER → 不打雷达 answer（number 类型无该
     * 端点，11-03 669759 误打 404 实录）+ 不消耗 10 次提交额度，直接返回引导终态；
     * RADAR/UNKNOWN → 现状链（UNKNOWN = 判据缺失保守侧，lite 的 useBeacon 兜底仍拦蓝牙，
     * 假设 O 风险窗口注记沿用）。
     */
    suspend fun handle(
        rollcallId: String,
        courseIdHint: String?,
        kind: RollcallKind = RollcallKind.UNKNOWN
    ): AutoCheckInResult {
        AppLogger.i(
            TAG,
            "[v151] rollcall=$rollcallId kind=${kind.name} hint=${courseIdHint ?: "无"} 开始处理"
        )
        // ① 总开关（关时不消耗任何网络/位置资源，静默回落旧管线）
        if (!autoSubmitEnabled()) {
            return log(AutoCheckInResult.Skipped.SwitchOff, rollcallId)
        }

        // ② 会话去重（[v140] 改只读查询：记录型查询会把回落旧管线拦成 DebouncedBySession——
        // 蓝牙雷达 Skipped 回落场景将收不到任何提醒；提交成功后才显式写记录防下拍重复提交）
        val event = CheckInTriggerEvent(
            source = CheckInTriggerSource.ReservedAuto,
            timestamp = now(),
            courseHint = courseIdHint,
            checkInId = rollcallId
        )
        if (CheckInDeduper.hasRecentSession(event)) {
            return log(AutoCheckInResult.Skipped.DebouncedBySession, rollcallId)
        }

        // ②' [v151] F2 number 分流（token 检查之前——引导不依赖网络凭据，token 过期也该提醒）：
        // 不发任何请求（404 根除 + 额度零消耗）；markSession 防下一拍重发引导通知
        // （点名窗口内 15s 一拍，不写则同一场点名重复打扰）——「已引导」与「已提交」
        // 共用去重键语义（同签到已响应过）
        if (kind == RollcallKind.NUMBER) {
            CheckInDeduper.markSession(event)
            return log(AutoCheckInResult.Skipped.NumberDetected, rollcallId)
        }

        // ②'' [v152] E3 QR 分流（L1 §1：与 number 分流同位——会话去重后、baseUrl/token 检查前，
        // 引导不依赖网络凭据）：QR data 是服务器生成的秒级时效 token，学生端 API 不回传，
        // 纯软件无法自动获取——零请求（不打 lite/answer，根除 404 误打），markSession 防下一拍
        // 重复引导，返回 Skipped.QrDetected 交 PollingService 发拍码引导通知（E3 接线）
        if (kind == RollcallKind.QR) {
            CheckInDeduper.markSession(event)
            return log(AutoCheckInResult.Skipped.QrDetected, rollcallId)
        }

        val base = baseUrl()?.trimEnd('/')
            ?: return log(AutoCheckInResult.Failed.Network("未配置畅课域名"), rollcallId)
        val tok = token()?.takeIf { it.isNotBlank() }
            ?: return log(AutoCheckInResult.Failed.SessionExpired, rollcallId)

        // ③④⑤ 全链 30s 上限；超时按 Network 处理，不重试
        return try {
            withTimeout(TOTAL_CHAIN_TIMEOUT_MS) { runChain(base, tok, rollcallId, event) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            log(AutoCheckInResult.Failed.Network("全链超时(30s)"), rollcallId)
        } catch (e: Exception) {
            // IOException / 未知异常统一 Network（引擎不做提交重试）
            log(AutoCheckInResult.Failed.Network(e.message ?: e.javaClass.simpleName), rollcallId)
        }
    }

    private suspend fun runChain(
        base: String,
        token: String,
        rollcallId: String,
        event: CheckInTriggerEvent
    ): AutoCheckInResult {
        // ③ lite 预检：useBeacon 分叉（B5 §6.2——学生端 lite 仅返回 {id, useBeacon}）
        val liteResult = fetchLite(base, token, rollcallId)
        when (liteResult) {
            is LiteOutcome.Error -> return log(liteResult.failure, rollcallId)
            is LiteOutcome.Beacon -> return log(AutoCheckInResult.Skipped.BeaconNotSupported, rollcallId)
            is LiteOutcome.GpsRadar -> Unit // 继续提交
        }

        // ④ 位置匹配闸
        val resolution = locationResolver(event.courseHint)
        val location = when (val sel = resolution.selection) {
            is LocationSelection.Result.Empty ->
                return log(AutoCheckInResult.Skipped.NoLocation, rollcallId)
            is LocationSelection.Result.NeedManual ->
                return log(AutoCheckInResult.Skipped.AmbiguousLocation(sel.candidates.size), rollcallId)
            is LocationSelection.Result.Auto -> sel.location
        }

        // ⑤ PUT 提交（库存 WGS-84 → GCJ-02；body 全参数 B5 §6.1）
        val (gcjLat, gcjLng) = CoordinateConverter.wgs84ToGcj02(location.latitude, location.longitude)
        val deviceId = deviceIdProvider()
        val body = """
            {"deviceId":"${escape(deviceId)}","latitude":${fmt(gcjLat)},"longitude":${fmt(gcjLng)},"speed":$BODY_SPEED,"accuracy":$BODY_ACCURACY,"altitude":$BODY_ALTITUDE,"altitudeAccuracy":$BODY_ALTITUDE_ACCURACY,"heading":$BODY_HEADING}
        """.trimIndent().trim()
        val request = Request.Builder()
            .url("$base/api/rollcall/$rollcallId/answer?api_version=1.76")
            .header("Cookie", token)
            .header("X-Requested-With", "XMLHttpRequest")
            // [v149] 补 Content-Type：原 toRequestBody() 不带类型头（OkHttp 默认裸发），
            // 而畅课 Web 端 axios 提交必带 application/json——2026-10-30 首次真机 answer 即
            // HTTP 500（真实课堂、他人可签、发现端点同日 200 正常），裸 body 为首要嫌疑
            .put(body.toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                val respBody = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                when {
                    resp.code == 302 || resp.code == 301 || resp.code == 401 || resp.code == 403 ->
                        log(AutoCheckInResult.Failed.SessionExpired, rollcallId)
                    resp.isSuccessful -> {
                        // [v140] 提交成功显式写去重记录——下一拍同一 rollcall 引擎闸只读命中即跳过，
                        // 防重复提交（不依赖服务端幂等）
                        CheckInDeduper.markSession(event)
                        log(
                            AutoCheckInResult.Submitted(
                                submittedAt = now(),
                                courseHint = resolution.courseHint,
                                locationName = location.name,
                                latitude = gcjLat,
                                longitude = gcjLng,
                                matchBasis = resolution.matchBasis
                            ),
                            rollcallId
                        )
                    }
                    else -> {
                        // [v149] 非 2xx 响应原文落日志：Rejected 只留短码丢原文——周五真机 500
                        // 整场证据随 session_logs 轮转丢失，下次再 500 必须当场有据可查
                        AppLogger.raw(TAG, "answer失败响应: HTTP ${resp.code} ${respBody.take(200)}")
                        val errCode = extractErrorCode(respBody)
                        if (errCode == OUT_OF_SCOPE_CODE) {
                            log(AutoCheckInResult.Failed.OutOfScope, rollcallId)
                        } else {
                            log(
                                AutoCheckInResult.Failed.Rejected(errCode ?: "HTTP_${resp.code}"),
                                rollcallId
                            )
                        }
                    }
                }
            }
        } catch (e: IOException) {
            log(AutoCheckInResult.Failed.Network(e.message ?: e.javaClass.simpleName), rollcallId)
        }
    }

    /** lite 预检结果：GPS 雷达可继续 / beacon 拦截 / 错误终止 */
    private sealed interface LiteOutcome {
        data object GpsRadar : LiteOutcome
        data object Beacon : LiteOutcome
        data class Error(val failure: AutoCheckInResult.Failed) : LiteOutcome
    }

    private fun fetchLite(base: String, token: String, rollcallId: String): LiteOutcome {
        val request = Request.Builder()
            .url("$base/api/rollcall/$rollcallId/lite")
            .header("Cookie", token)
            .header("X-Requested-With", "XMLHttpRequest")
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                when {
                    resp.code == 302 || resp.code == 301 || resp.code == 401 || resp.code == 403 ->
                        LiteOutcome.Error(AutoCheckInResult.Failed.SessionExpired)
                    !resp.isSuccessful -> LiteOutcome.Error(
                        AutoCheckInResult.Failed.Network("lite HTTP ${resp.code} ${respBodySnippet(resp)}")
                    )
                    else -> {
                        val body = resp.body?.string().orEmpty()
                        // useBeacon 键缺失（改版/异常结构）→ 保守按 beacon 不可自动化处理
                        val useBeacon = JsonScan.stringValue(body, listOf("useBeacon", "use_beacon"))
                        if (useBeacon == null || useBeacon.equals("true", ignoreCase = true)) {
                            LiteOutcome.Beacon
                        } else {
                            LiteOutcome.GpsRadar
                        }
                    }
                }
            }
        } catch (e: IOException) {
            LiteOutcome.Error(AutoCheckInResult.Failed.Network("lite ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    private fun respBodySnippet(resp: okhttp3.Response): String =
        runCatching { resp.body?.string()?.take(100) }.getOrNull().orEmpty()

    /** 错误响应里提取错误码（多候选键——B5 记录了码名未记录键名，按常见形态尝试并留痕原文） */
    private fun extractErrorCode(body: String): String? =
        JsonScan.stringValue(body, listOf("error", "code", "errorCode", "error_code"))
            ?.takeIf { it.isNotBlank() }

    /** 坐标序列化：定 6 位小数（≈0.1m 精度），禁科学计数法 */
    private fun fmt(v: Double): String = String.format(Locale.US, "%.6f", v)

    private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun log(result: AutoCheckInResult, rollcallId: String): AutoCheckInResult {
        AppLogger.i(TAG, "[v139] rollcall=$rollcallId ${result.code()}")
        return result
    }
}

/**
 * [v139] 匹配依据推导（位置闸组装方与 Submitted 通知共用文案单源）
 * [v144] 优先级对齐 LocationSelection 两级匹配：教室 tag > 课程关联 > 记忆 > 唯一。
 * 教室级判断用与选择时同一份归一化 matchRooms（由 resolveLocationFor 统一计算传入）。
 */
fun locationMatchBasis(
    locations: List<CheckInLocation>,
    selected: CheckInLocation,
    courseHint: String?,
    rememberedLocationId: Long?,
    matchRooms: Set<String> = emptySet()
): String = when {
    matchRooms.isNotEmpty() && selected.linkedRoomNames.any {
        LocationSelection.normalizeRoom(it) in matchRooms
    } -> "教室tag匹配"
    courseHint != null && courseHint in selected.linkedCourseIds -> "课程关联:$courseHint"
    rememberedLocationId != null && rememberedLocationId == selected.id -> "记忆位置"
    locations.size == 1 -> "唯一位置"
    else -> "教室tag匹配"
}
