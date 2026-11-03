package com.example.course_schedule_for_chd_v002.service.checkin.qr

import com.example.course_schedule_for_chd_v002.service.checkin.polling.JsonScan
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * [v152] E2 二维码代提交器（L1 §3 契约）。[NumberCodeSubmitter] 同构范式：
 * cookie 通道 + application/json（[v149] 教训）+ 8s 超时 + 禁跟随重定向 + **单发不重试**
 * （QR data 秒级时效，过期 data 重试无意义——纪律对齐而非额度约束）。
 *
 * 端点：`PUT {base}/api/rollcall/{id}/answer_qr_rollcall`，body `{"deviceId","data"}`。
 * data 来自 [QrPayloadParser]（42 字符 token），提交动作由调用方（E3 QrSubmitScreen）
 * 在「确认并提交」对话框连带发出。
 *
 * 依赖全部函数注入（JVM 单测零 Android 依赖）；Android 侧组装见 di/AppModule。
 */
class QrCodeSubmitter(
    private val client: OkHttpClient = defaultClient(),
    private val baseUrl: () -> String?,
    private val token: () -> String?,
    private val deviceIdProvider: suspend () -> String
) {

    sealed interface Result {
        /** 提交成功（服务端 2xx） */
        data class Submitted(val data: String) : Result

        /** 二维码过期/无效（qr_code_expired / invalid_qr_create_time / invalid_create_time_hash）——屏内引导重拍，不自动重试 */
        data object QrExpired : Result

        /** 签到已结束（rollcall_already_closed） */
        data object AlreadyClosed : Result

        /** 其它服务端拒绝，附错误码（not_found_qr_rollcall / rollcall_device_already_in_use / rollcall_unknown_student 等） */
        data class Rejected(val code: String) : Result

        /** 网络异常 / 超时（单请求 8s，不重试） */
        data class Network(val message: String) : Result

        /** 登录态失效（302/401/403，[v137] 语义） */
        data object SessionExpired : Result
    }

    suspend fun submit(rollcallId: String, data: String): Result = withContext(Dispatchers.IO) {
        val base = baseUrl()?.trimEnd('/')
            ?: return@withContext Result.Network("未配置畅课域名")
        val tok = token()?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.SessionExpired
        val deviceId = deviceIdProvider()
        val body = """{"deviceId":"${escape(deviceId)}","data":"${escape(data)}"}"""
        val request = Request.Builder()
            .url("$base/api/rollcall/$rollcallId/answer_qr_rollcall")
            .header("Cookie", tok)
            .header("X-Requested-With", "XMLHttpRequest")
            // [v149] 教训沿用：必带 application/json（裸 body 疑致雷达 answer 500）
            .put(body.toRequestBody("application/json".toMediaType()))
            .build()
        return@withContext try {
            client.newCall(request).execute().use { resp ->
                val respBody = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                when {
                    resp.code == 302 || resp.code == 301 || resp.code == 401 || resp.code == 403 ->
                        Result.SessionExpired
                    resp.isSuccessful -> Result.Submitted(data)
                    else -> {
                        // 非 2xx 响应原文落 raw 日志（[v149] 观测缺口教训：短码丢原文，下次排错无据）
                        AppLogger.raw(TAG, "answer_qr失败响应: HTTP ${resp.code} ${respBody.take(200)}")
                        when (val code = extractErrorCode(respBody)) {
                            in QR_EXPIRED_CODES -> Result.QrExpired
                            ALREADY_CLOSED -> Result.AlreadyClosed
                            else -> Result.Rejected(code ?: "HTTP_${resp.code}")
                        }
                    }
                }
            }
        } catch (e: IOException) {
            Result.Network(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        private const val TAG = "QrSubmit"

        /** 二维码过期族（L1 §3：三码同判 QrExpired——data 时效秒级，用户显式重拍重试） */
        val QR_EXPIRED_CODES = setOf(
            "qr_code_expired",
            "invalid_qr_create_time",
            "invalid_create_time_hash"
        )

        /** 畅课错误码（bundle answer_qr_rollcall 错误族；与数字侧同码） */
        const val ALREADY_CLOSED = "rollcall_already_closed"

        /** goAsync / 提交窗口内留余量的单请求超时（同 NumberCodeSubmitter） */
        private const val REQUEST_TIMEOUT_S = 8L

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .readTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .writeTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .build()

        /** 错误响应里提取错误码（多候选键，与 NumberCodeSubmitter 同策略） */
        private fun extractErrorCode(body: String): String? =
            JsonScan.stringValue(body, listOf("error", "code", "errorCode", "error_code"))
                ?.takeIf { it.isNotBlank() }

        private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}

/** [v152] 结果短码（日志留痕用；文案族见 notificationTitle/notificationText） */
fun QrCodeSubmitter.Result.logCode(): String = when (this) {
    is QrCodeSubmitter.Result.Submitted -> "SUBMITTED"
    is QrCodeSubmitter.Result.QrExpired -> "QR_EXPIRED（重拍/重贴引导）"
    is QrCodeSubmitter.Result.AlreadyClosed -> "ALREADY_CLOSED"
    is QrCodeSubmitter.Result.Rejected -> "REJECTED($code)"
    is QrCodeSubmitter.Result.Network -> "NET(${message.take(40)})"
    is QrCodeSubmitter.Result.SessionExpired -> "SESSION_EXPIRED"
}

/**
 * [v152] 结果通知文案单源（L1 §3：QrExpired =「二维码已过期或无效」+ 引导重拍/重贴，
 * 用户显式重试不自动重发；两族纪律沿用 v148 D1——Submitted 不称「失败」、Rejected 如实「被拒」）。
 */
fun QrCodeSubmitter.Result.notificationTitle(): String = when (this) {
    is QrCodeSubmitter.Result.Submitted -> "✅ 二维码签到已代提交"
    is QrCodeSubmitter.Result.QrExpired -> "二维码已过期或无效"
    is QrCodeSubmitter.Result.AlreadyClosed -> "签到已结束"
    is QrCodeSubmitter.Result.Rejected -> "二维码签到提交被拒"
    is QrCodeSubmitter.Result.Network -> "二维码签到提交失败"
    is QrCodeSubmitter.Result.SessionExpired -> "畅课登录已失效"
}

fun QrCodeSubmitter.Result.notificationText(): String = when (this) {
    is QrCodeSubmitter.Result.Submitted -> "二维码口令 ${data.take(8)}… 已代提交成功"
    is QrCodeSubmitter.Result.QrExpired ->
        "二维码口令会秒级刷新，请重新拍摄或粘贴最新的二维码后再提交"
    is QrCodeSubmitter.Result.AlreadyClosed -> "本场签到已关闭，无法再提交"
    is QrCodeSubmitter.Result.Rejected -> "服务端拒绝（$code），本次未签上，请开畅课核实"
    is QrCodeSubmitter.Result.Network -> "网络异常或超时：${message.take(40)}，请重新拍码再试"
    is QrCodeSubmitter.Result.SessionExpired -> "请打开 App 重新连接畅课后再试"
}
