package com.example.course_schedule_for_chd_v002.service.checkin.polling

import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * [v148] v4 D1 监听探针（L1 §2.1 契约）：发现新 rollcall 后追发三只读探针并全量落日志，
 * 为假设 J（number_code 学生端可见性）/ K（QR data 可获取性）/ O（lite 对 number/qr 响应
 * 形态）/ P（提交后列表形态）采集一手数据（L0 A1''）。
 *
 * 契约（全部硬约束）：
 * - 端点三连**恰好 3 次**（用满 L0 ≤3 上限）：lite / 详情 / student_rollcalls；只读 GET 永不 PUT；
 * - 每 rollcall **生命周期一轮**（grill W01 Q5）：仅首次发现该 id 发三连（进程内存去重表），
 *   后续拍零探针——R1 实证同 rollcall 连续 6 拍 FOUND，按拍触发会击穿 ≤3 承诺；
 * - fire-and-forget：[launchProbe] 立即返回不阻塞轮询主链与自动链；每探针 10s 超时不重试，
 *   探针失败不补发（去重在发之前，成败都算已探）；
 * - **错误纯留痕不分类**（grill W01 Q8）：任何失败（404/403/超时）只写日志，不触发任何
 *   状态迁移；SessionExpired 唯一判定来源 = 轮询主端点，探针永不污染；
 * - **纯观察不驱动动作**（grill W01 Q2）：number/qr 自动链的码值走引擎内详情预检（D4），
 *   不经探针；
 * - 留痕：每探针一条请求行（端点+状态码+耗时，常规通道）+ 一条响应行（全文走 [AppLogger.raw]
 *   4KB 截断）；TAG `Probe`；cookie/凭据永不入日志（只记路径与响应体）。
 */
class RollcallProbe(
    private val client: OkHttpClient = defaultClient(),
    private val baseUrl: () -> String?,
    private val token: () -> String?,
    // [v152] E3 白名单接线（构造签名纯增量，默认 null 保持既有调用兼容）：
    // ProbeSampleStore 采集点（L1 §5.5——各请求完成处同步 append；E2 留的活）
    private val sampleStore: ProbeSampleStore? = null
) {

    companion object {
        private const val TAG = "Probe"
        private const val REQUEST_TIMEOUT_S = 10L

        /** [v148] 禁跟随重定向：302 原样留痕（探针只观察，不跟登录跳转）+ 10s 单请求超时 */
        fun defaultClient(): OkHttpClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .readTimeout(java.time.Duration.ofSeconds(REQUEST_TIMEOUT_S))
                .build()
    }

    /** 生命周期去重表（进程内存；进程重启重置——「生命周期一轮」以进程为界） */
    private val probedIds = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * fire-and-forget 入口（调用方在 [FoundCheckIn][TronClassPollResult.FoundCheckIn] 处理链内调用）：
     * 首次发现该 rollcallId 才 launch 三连探针；已在去重表内本拍零探针（仅 debug 留痕）。
     */
    fun launchProbe(scope: CoroutineScope, rollcallId: String) {
        if (!markProbed(rollcallId)) {
            AppLogger.d(TAG, "rollcall=$rollcallId 已探针过（生命周期一轮），本拍零探针")
            return
        }
        scope.launch(Dispatchers.IO) { probeOnce(rollcallId) }
    }

    /** check-and-mark（internal 供单测直接验证去重语义）：首次返回 true 并登记，重复返回 false */
    internal fun markProbed(rollcallId: String): Boolean = probedIds.add(rollcallId)

    /**
     * 三连探针本体（IO 调度器内同步执行）：lite → 详情 → student_rollcalls 顺序各一次，
     * 任何失败纯留痕后继续下一个（探针间互不阻塞语义：单个失败不影响后续探针发出）。
     */
    internal fun probeOnce(rollcallId: String) {
        val base = baseUrl()?.trimEnd('/')
        val tok = token()?.takeIf { it.isNotBlank() }
        if (base == null || tok == null) {
            AppLogger.w(TAG, "rollcall=$rollcallId 探针跳过：畅课未连接（baseUrl/token 缺失）")
            return
        }
        probeOne(base, tok, rollcallId, "lite", "/api/rollcall/$rollcallId/lite")
        probeOne(base, tok, rollcallId, "detail", "/api/rollcall/$rollcallId")
        probeOne(base, tok, rollcallId, "student", "/api/rollcall/$rollcallId/student_rollcalls")
    }

    private fun probeOne(base: String, token: String, rollcallId: String, label: String, path: String) {
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url("$base$path")
            .header("Cookie", token)
            .header("X-Requested-With", "XMLHttpRequest")
            .get()
            .build()
        var httpStatus = -1
        var responseFull = ""
        try {
            client.newCall(request).execute().use { resp ->
                httpStatus = resp.code
                responseFull = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                val ms = System.currentTimeMillis() - start
                AppLogger.i(TAG, "[$label] rollcall=$rollcallId GET $path → HTTP ${resp.code} ${ms}ms")
                AppLogger.raw(TAG, "[$label] rollcall=$rollcallId 响应: ${responseFull.ifEmpty { "<空body>" }}")
            }
        } catch (e: IOException) {
            // 纯留痕不分类：探针失败永不触发状态迁移（SessionExpired 判定唯一来源 = 轮询主端点）
            responseFull = "IO_ERROR: ${e.message ?: e.javaClass.simpleName}"
            AppLogger.w(TAG, "[$label] rollcall=$rollcallId 探针失败（纯留痕）: ${e.message ?: e.javaClass.simpleName}")
        }
        // [v152] E3 采集点接线（L1 §5.5）：请求完成处同步 append（成功/失败都记，
        // 失败 httpStatus=-1 且 responseFull=异常摘要；截断/digest 上限在 store 侧纪律内）
        sampleStore?.append(
            ProbeSampleStore.ProbeSample(
                rollcallId = rollcallId,
                endpoint = label,
                httpStatus = httpStatus,
                responseFull = responseFull,
                responseDigest = responseFull.take(ProbeSampleStore.DIGEST_MAX_CHARS),
                occurredAt = System.currentTimeMillis()
            )
        )
    }
}
