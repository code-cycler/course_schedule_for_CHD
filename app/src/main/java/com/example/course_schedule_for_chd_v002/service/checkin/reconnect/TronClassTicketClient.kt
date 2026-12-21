package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "TronClassTicket"

/** 换一次票。包一层是为了执行器的单测能换成假的 */
interface TicketExchange {
    suspend fun exchange(): TronClassTicketClient.Result
}

/**
 * [v180] 换票客户端（构建层 S3c「换票客户端」；契约层 §2.7「机制」「日志红线」）。
 *
 * 用纯接口把「畅课、身份服务、统一认证、带票回跳、畅课」这条链走一遍，拿到新的畅课登录凭据。
 * 步骤形态由构建层 S1 丙的探测在真机上确认。探测类（调试源集的 TicketChainProbe）是本类的最小版。
 *
 * 纪律：
 * - 请求里不带账号密码。统一认证的登录态由调用方预置。
 * - 登录态按域名隔离：每个域一份，只发给自己的域名。不用应用的登录态存储。
 * - 禁止自动跟随跳转：每一跳自己发、自己看回应。去向的主机不在白名单，或不是 https，就停。
 *   这一条在类里自己强制，不靠调用方传进来的客户端配置。
 * - 白名单里的身份服务域以组织查询为准；查不到才认第一跳的去向。两个来源都必须以学校域名后缀结尾。
 * - 不带任何日志拦截器。日志只记每一跳的序号、域名、状态码，加终态。
 *   不记地址、参数、响应：地址里的票据相当于一次性凭据（契约层 §2.7 日志红线）。
 *
 * 走通了也只是拿到凭据。存下、自检、留痕在执行器 [TronClassReconnector] 里做。
 *
 * @param tronClassBaseUrl 畅课域名，来自偏好。为空表示还没配置
 * @param readCasCookies 统一认证域的登录态，按 Cookie 请求头的写法。调用方在主线程从网页控件的登录态存储里读，
 *   并且按会请求到的路径读：统一认证的登录态挂在 `/authserver` 下，用域根地址读不到
 * @param lookupIdentityAddress 查一次组织查询，返回身份服务地址（组织查询给的原样）；取不到返回空。
 *   只有第一跳去了白名单外的主机时才查。返回空就用第一跳的去向兜底
 * @param client 发请求用的客户端。不管调用方给的是什么配置，本类都按上面三条纪律改掉
 * @param onHop 每走完一跳回调一次
 * @param now 时钟，判断登录态有没有过期，单测可换
 * @param logger 日志器，可注入，金丝雀单测用
 */
class TronClassTicketClient(
    private val tronClassBaseUrl: suspend () -> String?,
    private val readCasCookies: suspend () -> String?,
    private val lookupIdentityAddress: suspend () -> String? = { null },
    client: OkHttpClient? = null,
    private val onHop: (Hop) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) : TicketExchange {

    /** 发请求用的客户端。不跟随跳转、不带登录态存储、没有日志拦截器 */
    private val client: OkHttpClient = hardened(client ?: defaultClient())

    /** 一跳的记录。code 为空表示这一跳没拿到回应 */
    data class Hop(val index: Int, val host: String, val code: Int?)

    /** 终态分类 */
    enum class Outcome {
        /** 畅课域回了 2xx，拿到了畅课域的登录凭据 */
        Success,

        /** 停在统一认证的登录页：统一认证不认现有的登录态，教务登录态也过期了 */
        CasLoginPage,

        /** 走不通，见 [FailReason] */
        ChainFailed,

        /** 畅课域名没配置 */
        NotConfigured,

        /** 网络异常，没拿到回应 */
        Offline,
    }

    /** 走不通的原因。名字会进日志，所以只描述类别，不带任何地址 */
    enum class FailReason { NoNextLocation, DomainNotAllowed, InsecureTarget, HopsExhausted }

    /**
     * 一次换票的结果。
     * [tronCookies] 是畅课域的登录凭据，按 Cookie 请求头的写法，只在 [Outcome.Success] 时有。
     * 它不进 [toString]，也就不会顺着别的日志漏出去
     */
    class Result(
        val outcome: Outcome,
        val reason: FailReason? = null,
        val tronCookies: String? = null,
        val hopCount: Int = 0,
    ) {
        override fun toString(): String = "Result(outcome=$outcome, reason=$reason, hopCount=$hopCount)"
    }

    /** 走一遍链路 */
    override suspend fun exchange(): Result {
        val tronBase = tronClassBaseUrl()?.trim()?.trimEnd('/')?.toHttpUrlOrNull()
            ?: return finish(Outcome.NotConfigured, hopCount = 0)
        val casCookies = readCasCookies()?.takeIf { it.isNotBlank() }
        return walk(tronBase, casCookies)
    }

    /**
     * 走链路。每一跳异步发，调用方取消时这一跳也跟着取消：
     * 阻塞式发请求的话，总超时到了也要等这一跳自己的超时才停
     */
    private suspend fun walk(tronBase: HttpUrl, casCookies: String?): Result {
        val tronHost = tronBase.host
        // 域名白名单：畅课域、统一认证域，外加第一跳去向里的身份服务域（要以学校域名后缀结尾才算）
        val allowedHosts = mutableSetOf(tronHost, CAS_HOST)
        // 登录态按域名隔离：键是主机名。起步前只预置统一认证域的
        val jars = mutableMapOf<String, MutableList<Cookie>>()
        casCookies?.let { header -> header.split(';').forEach { jars.seedCas(it) } }

        var next: HttpUrl? = tronBase.newBuilder()
            .addPathSegments(FIRST_HOP_PATH)
            .addQueryParameter("api_version", API_VERSION)
            .build()
        var hopCount = 0

        for (index in 1..MAX_HOPS) {
            val target = next ?: break
            val host = target.host
            // 请求发出之前先验：主机要在白名单里
            if (host !in allowedHosts) return finish(Outcome.ChainFailed, hopCount, FailReason.DomainNotAllowed)

            val clock = now()
            val request = Request.Builder()
                .url(target)
                .get()
                .apply {
                    // 首跳与轮询器相同，带这个请求头。后面的跳转不带
                    if (index == 1) header("X-Requested-With", "XMLHttpRequest")
                    jars.headerFor(target, clock)?.let { header("Cookie", it) }
                }
                .build()

            try {
                execute(request).use { response ->
                    hopCount = index
                    onHop(Hop(index, host, response.code))
                    logger("第${index}跳 $host ${response.code}")
                    // 这一跳的回应给本域设了什么，就记到本域。不读回应正文
                    jars.store(target, response.headers("Set-Cookie"), clock)

                    val location = response.header("Location")
                    next = when {
                        response.isSuccessful && host == tronHost -> {
                            // 畅课域认了：把它给这个接口的登录态收起来
                            val api = tronBase.newBuilder().addPathSegments(FIRST_HOP_PATH).build()
                            val collected = jars.headerFor(api, clock)
                            return finish(Outcome.Success, hopCount, tronCookies = collected)
                        }
                        host == CAS_HOST && response.code == 200 && target.encodedPath.contains(CAS_LOGIN_PATH) ->
                            return finish(Outcome.CasLoginPage, hopCount)
                        location == null ->
                            return finish(Outcome.ChainFailed, hopCount, FailReason.NoNextLocation)
                        else -> {
                            val redirect = target.resolve(location)
                                ?: return finish(Outcome.ChainFailed, hopCount, FailReason.NoNextLocation)
                            if (redirect.scheme != "https") {
                                return finish(Outcome.ChainFailed, hopCount, FailReason.InsecureTarget)
                            }
                            // 身份服务域只能从第一跳登记，且必须以学校域名后缀结尾。
                            // 以组织查询为准，查不到才认第一跳的去向
                            if (index == 1 && redirect.host !in allowedHosts && registerIdentityHost(redirect.host)) {
                                allowedHosts += redirect.host
                            }
                            if (redirect.host in allowedHosts) redirect
                            else return finish(Outcome.ChainFailed, hopCount, FailReason.DomainNotAllowed)
                        }
                    }
                }
            } catch (e: IOException) {
                // 只记异常的类型名。异常信息里可能带地址
                hopCount = index
                onHop(Hop(index, host, null))
                logger("第${index}跳 $host 无回应 ${e.javaClass.simpleName}")
                return finish(Outcome.Offline, hopCount)
            }
        }
        return finish(Outcome.ChainFailed, hopCount, FailReason.HopsExhausted)
    }

    /**
     * 第一跳去了白名单外的主机：看它是不是身份服务域。
     * 以组织查询为准；查不到才认第一跳的去向。两个来源都必须以学校域名后缀结尾。
     * 日志只记来源，不记地址
     */
    private suspend fun registerIdentityHost(host: String): Boolean {
        if (!host.endsWith(SCHOOL_DOMAIN_SUFFIX)) return false
        val fromOrg = try {
            lookupIdentityAddress()?.trim()?.trimEnd('/')?.toHttpUrlOrNull()?.host
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 只记异常的类型名。异常信息里可能带地址
            logger("组织查询没成功（${e.javaClass.simpleName}）")
            null
        }
        val allowed = fromOrg == null || fromOrg == host
        if (allowed) logger(if (fromOrg == null) "身份服务域取自第一跳去向" else "身份服务域取自组织查询")
        return allowed
    }

    /** 异步发一个请求并等回应。调用方取消时把请求也取消掉 */
    private suspend fun execute(request: Request): Response = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response)
            }
        })
    }

    /** 记终态日志并返回。日志里只有分类 */
    private fun finish(outcome: Outcome, hopCount: Int, reason: FailReason? = null, tronCookies: String? = null): Result {
        logger("终态 $outcome${reason?.let { " $it" } ?: ""}")
        return Result(outcome, reason, tronCookies, hopCount)
    }

    companion object {
        /** 统一认证域的主机名 */
        const val CAS_HOST = "ids.chd.edu.cn"

        /** 统一认证登录页的路径特征 */
        const val CAS_LOGIN_PATH = "/authserver/login"

        /** 统一认证的登录态挂在这个路径下。读登录态、给预置的登录态定路径，都按它 */
        const val CAS_LOGIN_URL = "https://$CAS_HOST$CAS_LOGIN_PATH"

        /** 学校域名后缀。身份服务域必须以它结尾 */
        const val SCHOOL_DOMAIN_SUFFIX = ".chd.edu.cn"

        /** 最多走多少跳（构建层 S3c） */
        const val MAX_HOPS = 12

        /** 查组织查询最多等多久。它只是登记身份服务域用的一步，不该挤占链路的时间 */
        const val ORG_LOOKUP_TIMEOUT_MS = 5_000L

        /**
         * 查一次组织查询，取身份服务地址，原样返回（解析主机名由登记身份服务域的那一处做）。
         * 取不到、出错、超时都返回空。
         *
         * [resolve] 是阻塞调用（请求厂商的服务器，平时传 TronClassOrgResolver 的查询）。
         * 阻塞调用不认取消：放到另一条协程里跑，等满 [timeoutMs] 就不再等，调用方的总超时不被它拖住。
         * 那次请求自己会在网络库的超时之后结束
         *
         * @param io 阻塞调用在哪个调度器上跑。单测换成测试调度器
         */
        suspend fun identityAddressFromOrg(
            resolve: () -> String?,
            timeoutMs: Long = ORG_LOOKUP_TIMEOUT_MS,
            io: CoroutineDispatcher = Dispatchers.IO,
        ): String? = withTimeoutOrNull(timeoutMs) {
            CoroutineScope(SupervisorJob() + io)
                .async { runCatching { resolve() }.getOrNull() }
                .await()
        }

        /** 首跳请求的接口，与轮询器请求的是同一个（TronClassPoller） */
        const val FIRST_HOP_PATH = "api/radar/rollcalls"
        const val API_VERSION = "1.1.0"

        /**
         * 把调用方给的客户端改成换票认的配置。这样做是因为应用层的改道拦截器只对第一个请求生效，
         * 自动跟随出去的请求不会再经过它；调用方要是留了自动跟随，链路就会走到不该去的地方
         */
        private fun hardened(source: OkHttpClient): OkHttpClient = source.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .apply {
                interceptors().removeAll { it is HttpLoggingInterceptor }
                networkInterceptors().removeAll { it is HttpLoggingInterceptor }
            }
            .build()

        /** 自建的客户端：不带登录态存储、不跟随跳转、没有日志拦截器。连接 10 秒、读取 15 秒（构建层 S3c） */
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(Constants.Network.CREDENTIAL_CONNECT_TIMEOUT, TimeUnit.SECONDS)
            .readTimeout(Constants.Network.CREDENTIAL_READ_TIMEOUT, TimeUnit.SECONDS)
            .build()
    }
}

/** 按域名隔离的登录态。键是主机名 */
private typealias CookieJars = MutableMap<String, MutableList<Cookie>>

/**
 * 把一条统一认证的登录态记到该域名下。入参是 Cookie 请求头里的一项。
 * 路径记成登录页所在的路径，身份服务回跳到统一认证时请求的正是这一片
 */
private fun CookieJars.seedCas(item: String) {
    val pair = item.trim()
    val eq = pair.indexOf('=')
    if (eq <= 0) return
    val name = pair.substring(0, eq).trim()
    val value = pair.substring(eq + 1).trim()
    if (name.isEmpty() || value.isEmpty()) return
    getOrPut(TronClassTicketClient.CAS_HOST) { mutableListOf() } += Cookie.Builder()
        .name(name)
        .value(value)
        .hostOnlyDomain(TronClassTicketClient.CAS_HOST)
        .path(TronClassTicketClient.CAS_LOGIN_PATH.substringBeforeLast('/'))
        .secure()
        .build()
}

/**
 * 把这一跳回应里给本域设的登录态记下来。用网络库自带的解析，各种过期写法都认。
 * 已经过期的是删除指令：删掉同名旧的，不留它
 */
private fun CookieJars.store(hostUrl: HttpUrl, setCookieHeaders: List<String>, clock: Long) {
    val jar = getOrPut(hostUrl.host) { mutableListOf() }
    for (header in setCookieHeaders) {
        val cookie = Cookie.parse(hostUrl, header) ?: continue
        jar.removeAll { it.name == cookie.name }
        if (cookie.expiresAt > clock) jar += cookie
    }
}

/** 发给这个地址该带的登录态，拼成 Cookie 请求头。没有就返回空 */
private fun CookieJars.headerFor(url: HttpUrl, clock: Long): String? =
    this[url.host]
        ?.filter { it.matches(url) && it.expiresAt > clock }
        ?.takeIf { it.isNotEmpty() }
        ?.joinToString("; ") { "${it.name}=${it.value}" }
