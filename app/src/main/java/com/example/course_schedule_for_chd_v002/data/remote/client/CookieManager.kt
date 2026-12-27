package com.example.course_schedule_for_chd_v002.data.remote.client

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Cookie 管理器
 * 用于管理 CAS 登录后的会话 Cookie，按主机分组存放
 * [v175] 发请求时只带要发往那个主机的登录态，不再跨域共享（CAS 和教务系统各带各的）
 * [v179] 已经过期的条目不存、不发。服务器发来的过期条目是「删掉同名那条」的指令，
 * 留着它会让后面按有效期拼日期的地方出错（2026-12-21 真机：静默重登成功后登录态回写整个失败）
 */
class CookieManager : CookieJar {

    // Cookie 存储，按 host 分组
    private val cookieStore: MutableMap<String, MutableList<Cookie>> = mutableMapOf()

    /**
     * 从响应中保存 Cookie
     */
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val existingCookies = cookieStore.getOrPut(host) { mutableListOf() }

        for (cookie in cookies) {
            // 移除同名旧 Cookie，避免重复
            existingCookies.removeAll { it.name == cookie.name }
            // [v179] 已经过期的是删除指令：旧的删掉了，这条不留。会话型的有效期是极大值，不受影响
            if (cookie.expiresAt <= System.currentTimeMillis()) continue
            existingCookies.add(cookie)
        }
    }

    /**
     * 为请求加载登录态：只带请求要发往的那个主机的
     *
     * [v175] 此前不管发往哪个域，都会把统一认证域与教务域的登录态一起带上，教务域自己的还带了两遍。
     * 静默重登接上之后，存储里有了统一认证域的凭据，它们随每个教务请求明文发出
     * （2026-12-21 真机诊断所见：发给教务的请求头里有统一认证的通行凭据）。
     * 现在按域名隔离：发给教务的只带教务域的，发给统一认证的只带统一认证域的
     */
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        // [v179] 存着放久了会过期，发之前再筛一遍
        val now = System.currentTimeMillis()
        return cookieStore[url.host]?.filter { it.expiresAt > now } ?: emptyList()
    }

    /**
     * 清除所有 Cookie（用于登出）
     */
    fun clearAll() {
        cookieStore.clear()
    }

    /**
     * 清除指定域名的 Cookie
     */
    fun clearForHost(host: String) {
        cookieStore.remove(host)
    }

    /**
     * 检查是否存在有效的会话 Cookie
     */
    fun hasSessionCookie(): Boolean {
        return cookieStore.values.flatten().any { cookie ->
            cookie.name.contains("JSESSIONID", ignoreCase = true) ||
            cookie.name.contains("CASTGC", ignoreCase = true) ||
            cookie.name.contains("TGC", ignoreCase = true)
        }
    }

    /**
     * 获取所有 Cookie（用于调试）
     */
    fun getAllCookies(): List<Cookie> {
        return cookieStore.values.flatten()
    }

    /**
     * 获取指定域名的 Cookie
     */
    fun getCookiesForHost(host: String): List<Cookie> {
        // [v179] 同上，过期的不给
        val now = System.currentTimeMillis()
        return cookieStore[host]?.filter { it.expiresAt > now } ?: emptyList()
    }

    /**
     * [v210] 把指定域名未过期的 Cookie 拼成请求头字符串（供畅课换票优先读内存 Cookie，免依赖网页控件）。
     * 返回值可能含登录凭据，严禁写入日志。
     */
    fun getCookieHeaderForHost(host: String): String? {
        return getCookiesForHost(host)
            .takeIf { it.isNotEmpty() }
            ?.joinToString("; ") { "${it.name}=${it.value}" }
    }

    /**
     * 从 Android WebView CookieManager 同步 Cookie 到 OkHttp
     * 在 WebView 登录成功后调用
     *
     * @param url 登录成功后的 URL（通常是教务系统首页）
     */
    fun syncFromWebView(url: String) {
        try {
            val webViewCookieManager = android.webkit.CookieManager.getInstance()
            val cookiesString = webViewCookieManager.getCookie(url) ?: return
            // [v113] 强制写盘，确保 App 重启后 cookie 可读
            // （修"重启后获取其他学期提示登录已过期"：cookieStore 纯内存重启丢，需 WebView cookie 落盘后启动同步）
            webViewCookieManager.flush()

            // 解析 URL
            val httpUrl = url.toHttpUrlOrNull() ?: return

            // 解析 Cookie 字符串并保存
            cookiesString.split(";").forEach { cookiePair ->
                val parts = cookiePair.trim().split("=", limit = 2)
                if (parts.size == 2) {
                    val name = parts[0].trim()
                    val value = parts[1].trim()

                    // 构建 OkHttp Cookie
                    val cookie = Cookie.Builder()
                        .name(name)
                        .value(value)
                        .domain(httpUrl.host)
                        .path("/")
                        .build()

                    // 保存到 store
                    val host = httpUrl.host
                    val existingCookies = cookieStore.getOrPut(host) { mutableListOf() }
                    existingCookies.removeAll { it.name == name }
                    existingCookies.add(cookie)
                }
            }
        } catch (e: Exception) {
            // 忽略解析错误
            e.printStackTrace()
        }
    }
}
