package com.example.course_schedule_for_chd_v002.ui.screens.login

import com.example.course_schedule_for_chd_v002.util.WebViewLogger
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * [v165] 代网页控件取教务页面（契约层 §2.4 的退路；构建层 S1 甲）。
 *
 * 网页控件自己发请求时会带一个 X-Requested-With 请求头（安卓网页控件自动加的，值是应用包名）。
 * 教务服务器一看到这个头，就按「局部刷新」处理：只给页面主体，不给 <head>。
 * 脚本库的引用全在 <head> 里，页面因此报「jQuery 未定义」，渲染不出来。
 * 应用自己取页面时不带这个头，拿到的是完整页面。
 *
 * 取回的页面原样交给网页控件，不改一个字，也不注入任何东西。
 * 日志只记路径、长度和状态码，不记地址里的参数、登录态和页面内容。
 */
class EamsPageFetcher(private val client: OkHttpClient = defaultClient()) {

    companion object {
        private const val TAG = "EamsPageFetcher"

        private const val EAMS_HOST = "bkjw.chd.edu.cn"

        private const val METHOD_GET = "GET"

        /** 要代取的两个页面：首页、课表页 */
        private val PAGE_PATHS = setOf("/eams/home.action", "/eams/courseTableForStd.action")

        private const val CONNECT_TIMEOUT_SECONDS = 10L
        private const val READ_TIMEOUT_SECONDS = 10L

        private const val ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        private const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.8"

        /** 取回的内容里有这些，说明登录态已失效、拿到的是登录页 */
        private val LOGIN_MARKERS = listOf("authserver/login", "ids.chd.edu.cn")

        /** 只用来取这两个页面：不记请求与回应原文，不存登录态（登录态由调用方每次随请求带上） */
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        /** 地址解不出来（非法地址）时返回空 */
        internal fun parse(url: String): URI? = runCatching { URI(url) }.getOrNull()
    }

    /**
     * 这个请求要不要代取：教务的首页与课表页，且是主框架的 GET
     *
     * 局部刷新的数据请求（例如课表页取表格数据的 courseTableForStd!courseTable.action）不带 <head> 是正常的，
     * 它们不是主框架请求，不在此列
     */
    fun shouldFetch(url: String, method: String, isForMainFrame: Boolean): Boolean {
        if (!isForMainFrame || !method.equals(METHOD_GET, ignoreCase = true)) return false
        val uri = parse(url) ?: return false
        return uri.host.equals(EAMS_HOST, ignoreCase = true) && uri.path in PAGE_PATHS
    }

    /**
     * 取页面，原样返回源码
     *
     * @param cookie 网页控件里这个地址对应的登录态，随请求带过去。只在这里用一次，不保存
     * @param userAgent 与网页控件一致的 User-Agent
     * @return 页面源码；拿不到可用的页面时返回空，由调用方放行原请求
     */
    fun fetch(url: String, cookie: String, userAgent: String): String? {
        val path = parse(url)?.path ?: return null
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", ACCEPT)
                .header("Accept-Language", ACCEPT_LANGUAGE)
                .header("User-Agent", userAgent)
                .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    WebViewLogger.logError(TAG, "代取 $path 没成功，回应状态 ${response.code}，交回网页控件自己加载")
                    return null
                }
                val html = response.body?.string()
                when {
                    html.isNullOrBlank() -> {
                        WebViewLogger.logError(TAG, "代取 $path 拿到的是空页面，交回网页控件自己加载")
                        return null
                    }
                    LOGIN_MARKERS.any { html.contains(it) } -> {
                        WebViewLogger.logError(TAG, "代取 $path 拿到的是登录页，登录态可能已失效，交回网页控件自己加载")
                        return null
                    }
                    !html.contains("<head", ignoreCase = true) ->
                        WebViewLogger.logError(TAG, "代取 $path 拿到的页面没有 <head>，脚本库不会加载")
                    else -> WebViewLogger.logDebug(TAG, "代取 $path 完成，长度 ${html.length}")
                }
                html
            }
        } catch (_: IllegalArgumentException) {
            // 网络库不接受这个地址，或不接受要带的请求头（例如登录态里混进了非法字符）
            WebViewLogger.logError(TAG, "代取 $path 的地址或请求头不合法，交回网页控件自己加载")
            null
        } catch (e: IOException) {
            // 只记异常的类型名。不记堆栈：个别网络异常的文字里会带完整地址
            WebViewLogger.logError(TAG, "代取 $path 出错（${e.javaClass.simpleName}），交回网页控件自己加载")
            null
        }
    }
}
