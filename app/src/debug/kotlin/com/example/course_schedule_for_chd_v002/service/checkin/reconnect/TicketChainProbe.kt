package com.example.course_schedule_for_chd_v002.service.checkin.reconnect

import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * [v168] 换票链探测（构建层 S1 丙；只在调试包）。
 *
 * 带着现有登录态，用纯接口把「畅课、身份服务、统一认证、带票回跳、畅课」这条链走一遍，
 * 回答未验证假设台账里「换票链登录后的部分能走通」这一条。
 * 它是 S3c 换票客户端的最小版：只观察。走通了也不存拿到的畅课凭据，不做成功后的自检。
 * 探测通过才按纯接口实现正式客户端；不通过，本类随退路作废。
 * [v180] 正式客户端已按纯接口实现（TronClassTicketClient，主源集）。本类留着当对照与现场工具，
 * 共用的常量改引用它的。
 *
 * 纪律：
 * - 日志只记每一跳的序号、域名、状态码，加终态。不记地址、参数、响应（契约层 §2.7 日志红线）。
 * - 登录态按域名隔离。不用应用的登录态存储，它不分域名，会把统一认证与教务的登录态发给任何请求域。
 * - 禁止自动跟随跳转。每一跳自己发、自己看回应。去向的主机不在白名单，或不是 https，就停。
 *   这一条不靠调用方的客户端配置，本类自己强制。
 */
class TicketChainProbe(
    private val tronClassBaseUrl: String,
    /**
     * [v169] 统一认证域的登录态，按 Cookie 请求头的写法。由调用方在主线程从网页控件的登录态存储里读出来。
     * 读取时要用会请求到的路径：统一认证的登录态大多挂在 /authserver 路径下，用域根地址读不到
     */
    private val casCookies: String?,
    client: OkHttpClient? = null,
    /** 日志标签。测试里换成专属的，好把这一次的日志挑出来做金丝雀断言 */
    private val tag: String = TAG,
    /** 每走完一跳回调一次，给屏幕实时显示用 */
    private val onHop: (Hop) -> Unit = {}
) {

    /**
     * 发请求用的客户端。不管调用方给的是什么配置，探测自己认三条：
     * 不跟随跳转、不带登录态存储、没有日志拦截器
     */
    private val client: OkHttpClient = hardened(client ?: defaultClient())

    /** 一跳的记录。code 为空表示这一跳没拿到回应 */
    data class Hop(val index: Int, val host: String, val code: Int?)

    /** 终态分类 */
    enum class Outcome { ReachedTronClass, CasLoginPage, ChainFailed, NotConfigured }

    /** 走不通的原因。名字会进日志，所以只描述类别，不带任何地址 */
    enum class FailReason { NoNextLocation, DomainNotAllowed, InsecureTarget, HopsExhausted, NoResponse }

    data class Result(
        val hops: List<Hop>,
        val outcome: Outcome,
        val reason: FailReason? = null,
        /** 到统一认证域的那一跳有没有带着它的登录态。不进日志，只给屏幕上的终态文案用 */
        val casCookiesCarried: Boolean = false
    ) {
        /**
         * 屏幕上显示的终态一句话。
         * 停在统一认证登录页有两种原因，要分清：没带登录态去，是探测没取到；带了但统一认证不认，才是登录态真的过期
         */
        fun summary(): String = when (outcome) {
            Outcome.ReachedTronClass -> "终态：走通（${hops.size} 跳）"
            Outcome.CasLoginPage -> if (casCookiesCarried) {
                "终态：停在统一认证登录页。带了现有的登录态，但统一认证不认。先同步一次课表再探测"
            } else {
                "终态：停在统一认证登录页。这一跳没有带统一认证的登录态，是探测没取到，不是登录态过期"
            }
            Outcome.ChainFailed -> "终态：走不通（${reason?.let(::text) ?: "原因未知"}）"
            Outcome.NotConfigured -> "终态：未配置畅课域名，先到连接页连一次"
        }

        private fun text(reason: FailReason): String = when (reason) {
            FailReason.NoNextLocation -> "没有去向"
            FailReason.DomainNotAllowed -> "去向不在白名单"
            FailReason.InsecureTarget -> "去向不是 https"
            FailReason.HopsExhausted -> "跳数用完"
            FailReason.NoResponse -> "网络异常，没拿到回应"
        }
    }

    fun probe(): Result {
        val tronBase = tronClassBaseUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: return finish(emptyList(), Outcome.NotConfigured)
        val tronHost = tronBase.host
        // 域名白名单：畅课域、统一认证域，外加第一跳去向里的身份服务域（要以学校域名后缀结尾才算）
        val allowedHosts = mutableSetOf(tronHost, CAS_HOST)
        // 登录态按域名隔离：键是主机名。起步前只预置统一认证域的
        val jars = mutableMapOf<String, LinkedHashMap<String, String>>()
        casCookies?.let { header -> header.split(';').forEach { putCookie(jars, CAS_HOST, it) } }

        var next: HttpUrl? = tronBase.newBuilder()
            .addPathSegments(FIRST_HOP_PATH)
            .addQueryParameter("api_version", API_VERSION)
            .build()
        val hops = mutableListOf<Hop>()
        var casCookiesCarried = false

        for (index in 1..MAX_HOPS) {
            val target = next ?: break
            val host = target.host
            // 请求发出之前先验：主机要在白名单里
            if (host !in allowedHosts) return finish(hops, Outcome.ChainFailed, FailReason.DomainNotAllowed)

            val request = Request.Builder()
                .url(target)
                .get()
                .apply {
                    // 首跳与轮询器相同，带这个请求头。后面的跳转不带
                    if (index == 1) header("X-Requested-With", "XMLHttpRequest")
                    jars[host]?.takeIf { it.isNotEmpty() }?.let { jar ->
                        header("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
                        if (host == CAS_HOST) casCookiesCarried = true
                    }
                }
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    val hop = Hop(index, host, response.code)
                    hops += hop
                    onHop(hop)
                    AppLogger.i(tag, "第${index}跳 $host ${response.code}")
                    // 这一跳的回应给本域设了什么，就记到本域。不读回应正文
                    response.headers("Set-Cookie").forEach { putCookie(jars, host, it) }

                    val location = response.header("Location")
                    next = when {
                        response.isSuccessful && host == tronHost ->
                            return finish(hops, Outcome.ReachedTronClass)
                        host == CAS_HOST && response.code == 200 && target.encodedPath.contains(CAS_LOGIN_PATH) ->
                            return finish(hops, Outcome.CasLoginPage, casCookiesCarried = casCookiesCarried)
                        location == null ->
                            return finish(hops, Outcome.ChainFailed, FailReason.NoNextLocation)
                        else -> {
                            val redirect = target.resolve(location)
                                ?: return finish(hops, Outcome.ChainFailed, FailReason.NoNextLocation)
                            if (redirect.scheme != "https") {
                                return finish(hops, Outcome.ChainFailed, FailReason.InsecureTarget)
                            }
                            // 身份服务域没有别的来源，就认第一跳的去向，且必须以学校域名后缀结尾
                            if (index == 1 && redirect.host !in allowedHosts && redirect.host.endsWith(SCHOOL_DOMAIN_SUFFIX)) {
                                allowedHosts += redirect.host
                            }
                            if (redirect.host in allowedHosts) redirect
                            else return finish(hops, Outcome.ChainFailed, FailReason.DomainNotAllowed)
                        }
                    }
                }
            } catch (e: Exception) {
                // 只记异常的类型名。异常信息里可能带地址
                val hop = Hop(index, host, null)
                hops += hop
                onHop(hop)
                AppLogger.i(tag, "第${index}跳 $host 无回应 ${e.javaClass.simpleName}")
                return finish(hops, Outcome.ChainFailed, FailReason.NoResponse)
            }
        }
        return finish(hops, Outcome.ChainFailed, FailReason.HopsExhausted)
    }

    /** 记终态日志并返回 */
    private fun finish(
        hops: List<Hop>,
        outcome: Outcome,
        reason: FailReason? = null,
        casCookiesCarried: Boolean = false
    ): Result {
        AppLogger.i(tag, "终态 $outcome${reason?.let { " $it" } ?: ""}")
        return Result(hops, outcome, reason, casCookiesCarried)
    }

    /**
     * 把一条登录态记到该域名下。入参可以是一条 Set-Cookie，也可以是 Cookie 请求头里的一项。
     * 值为空、或带 Max-Age=0 的，当作删除。别的过期写法（Expires）不处理，这是最小版
     */
    private fun putCookie(
        jars: MutableMap<String, LinkedHashMap<String, String>>,
        host: String,
        setCookie: String
    ) {
        val pair = setCookie.substringBefore(';').trim()
        val eq = pair.indexOf('=')
        if (eq <= 0) return
        val name = pair.substring(0, eq).trim()
        val value = pair.substring(eq + 1).trim()
        val jar = jars.getOrPut(host) { LinkedHashMap() }
        if (value.isEmpty() || setCookie.contains("max-age=0", ignoreCase = true)) jar.remove(name) else jar[name] = value
    }

    companion object {
        private const val TAG = "TicketChainProbe"

        /**
         * 把调用方给的客户端改成探测认的配置。这样做是因为应用层的改道拦截器只对第一个请求生效，
         * 自动跟随出去的请求不会再经过它；调用方要是留了自动跟随，探测就会走到不该去的地方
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

        /** 自建的客户端：不带登录态存储、不跟随跳转、没有日志拦截器。超时与静默重登的专用客户端相同 */
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(Constants.Network.CREDENTIAL_CONNECT_TIMEOUT, TimeUnit.SECONDS)
            .readTimeout(Constants.Network.CREDENTIAL_READ_TIMEOUT, TimeUnit.SECONDS)
            .build()

        // [v180] 常量以正式客户端为准
        const val CAS_HOST = TronClassTicketClient.CAS_HOST
        const val CAS_LOGIN_PATH = TronClassTicketClient.CAS_LOGIN_PATH
        const val SCHOOL_DOMAIN_SUFFIX = TronClassTicketClient.SCHOOL_DOMAIN_SUFFIX
        const val MAX_HOPS = TronClassTicketClient.MAX_HOPS
        const val FIRST_HOP_PATH = TronClassTicketClient.FIRST_HOP_PATH
        const val API_VERSION = TronClassTicketClient.API_VERSION
    }
}
