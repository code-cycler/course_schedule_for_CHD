package com.example.course_schedule_for_chd_v002.service.checkin.auto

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
 * [v151] F3 数字码代提交器（ADR-0013 决策 3；ADR-0010 决策 2「不下发」分支的兜底链载体）。
 *
 * 职责：单发 `PUT /api/rollcall/{id}/answer_number_rollcall`（body `{deviceId, numberCode}`）
 * 并映射错误族。**绝不重试**——厂商补丁后同账号同场仅 10 次提交额度（ADR-0013 决策 2 假设 L
 * 实证），每次错误提交都消耗手动输入额度；[Result.WrongCode] 由调用方提示重输，引擎侧零自动重试。
 *
 * 鉴权与 Content-Type 沿用 [v149] 收敛：httpOnly session cookie 通道 + `application/json`
 * （裸 body 是 10-30 雷达 answer 500 的首要嫌疑，教训不重蹈）。
 *
 * 依赖全部函数注入（JVM 单测零 Android 依赖）；Android 侧组装见 di/AppModule。
 * 单请求 8s 超时（receiver goAsync 的 ~10s ANR 窗口内留余量）。
 */
class NumberCodeSubmitter(
    private val client: OkHttpClient = defaultClient(),
    private val baseUrl: () -> String?,
    private val token: () -> String?,
    private val deviceIdProvider: suspend () -> String
) {

    sealed interface Result {
        /** 提交成功（服务端 2xx） */
        data class Submitted(val numberCode: String) : Result

        /** 数字码错误（wrong_number_code）——额度宝贵，提示重输但**不自动重试**（ADR-0013 决策 4 硬约束） */
        data object WrongCode : Result

        /** 签到已结束（rollcall_already_closed） */
        data object AlreadyClosed : Result

        /** 其它服务端拒绝，附错误码 */
        data class Rejected(val code: String) : Result

        /** 网络异常 / 超时（单请求 8s，不重试） */
        data class Network(val message: String) : Result

        /** 登录态失效（302/401/403，[v137] 语义） */
        data object SessionExpired : Result
    }

    suspend fun submit(rollcallId: String, numberCode: String): Result = withContext(Dispatchers.IO) {
        val base = baseUrl()?.trimEnd('/')
            ?: return@withContext Result.Network("未配置畅课域名")
        val tok = token()?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.SessionExpired
        val deviceId = deviceIdProvider()
        val body = """{"deviceId":"${escape(deviceId)}","numberCode":"${escape(numberCode)}"}"""
        val request = Request.Builder()
            .url("$base/api/rollcall/$rollcallId/answer_number_rollcall")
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
                    resp.isSuccessful -> Result.Submitted(numberCode)
                    else -> {
                        // 非 2xx 响应原文落 raw 日志（[v149] 观测缺口教训：短码丢原文，下次排错无据）
                        AppLogger.raw(TAG, "answer_number失败响应: HTTP ${resp.code} ${respBody.take(200)}")
                        when (extractErrorCode(respBody)) {
                            WRONG_NUMBER_CODE -> Result.WrongCode
                            ALREADY_CLOSED -> Result.AlreadyClosed
                            else -> Result.Rejected(extractErrorCode(respBody) ?: "HTTP_${resp.code}")
                        }
                    }
                }
            }
        } catch (e: IOException) {
            Result.Network(e.message ?: e.javaClass.simpleName)
        }
    }

    companion object {
        private const val TAG = "NumberSubmit"

        /** 畅课错误码（B5 §6.1 / bundle NUMBER_ROLLCALL_WRONG_NUMBER_CODE） */
        const val WRONG_NUMBER_CODE = "wrong_number_code"
        const val ALREADY_CLOSED = "rollcall_already_closed"

        /** goAsync ~10s ANR 窗口内留余量的单请求超时 */
        private const val REQUEST_TIMEOUT_S = 8L

        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .readTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .writeTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .build()

        /**
         * 用户直输文本归一 + 校验（纯函数，JVM 可测）：全角数字转半角、去空白；
         * 非 4 位数字返回 null（调用方发格式提示重输通知——不发请求不消耗额度）。
         * 全角容错依据：中文输入法数字态偶发全角输出，码值本身是对的，不该被格式拦下。
         */
        fun normalizeInput(raw: String?): String? {
            if (raw.isNullOrEmpty()) return null
            val normalized = buildString {
                for (c in raw) {
                    when {
                        c.isWhitespace() -> Unit // 丢弃所有空白（"12 34" → "1234"）
                        c in '０'..'９' -> append('0' + (c - '０'))
                        else -> append(c)
                    }
                }
            }
            return normalized.takeIf { it.length == 4 && it.all { ch -> ch in '0'..'9' } }
        }

        /** 错误响应里提取错误码（多候选键，与引擎同策略） */
        private fun extractErrorCode(body: String): String? =
            JsonScan.stringValue(body, listOf("error", "code", "errorCode", "error_code"))
                ?.takeIf { it.isNotBlank() }

        private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}

/**
 * [v151] F3 结果通知文案单源（WordingTest 同模式）：
 * WrongCode 文案必须含额度提示（ADR-0013 决策 4——首错即附「剩余额度宝贵」）。
 */
fun NumberCodeSubmitter.Result.notificationTitle(): String = when (this) {
    is NumberCodeSubmitter.Result.Submitted -> "✅ 数字签到已代提交"
    is NumberCodeSubmitter.Result.WrongCode -> "数字码不正确"
    is NumberCodeSubmitter.Result.AlreadyClosed -> "签到已结束"
    is NumberCodeSubmitter.Result.Rejected -> "数字签到提交被拒"
    is NumberCodeSubmitter.Result.Network -> "数字签到提交失败"
    is NumberCodeSubmitter.Result.SessionExpired -> "畅课登录已失效"
}

fun NumberCodeSubmitter.Result.notificationText(): String = when (this) {
    is NumberCodeSubmitter.Result.Submitted -> "数字码 $numberCode 已代提交成功"
    is NumberCodeSubmitter.Result.WrongCode ->
        "剩余提交额度宝贵（同场签到限 10 次），建议核对老师公布的数字码后再重新输入"
    is NumberCodeSubmitter.Result.AlreadyClosed -> "本场签到已关闭，无法再提交"
    is NumberCodeSubmitter.Result.Rejected -> "服务端拒绝（$code），本次未签上，请开畅课核实"
    is NumberCodeSubmitter.Result.Network -> "网络异常或超时：${message.take(40)}，可重新输入再试"
    is NumberCodeSubmitter.Result.SessionExpired -> "请打开 App 重新连接畅课后再试"
}
