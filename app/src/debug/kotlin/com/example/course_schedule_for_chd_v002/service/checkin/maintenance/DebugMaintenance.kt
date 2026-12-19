package com.example.course_schedule_for_chd_v002.service.checkin.maintenance

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.service.checkin.polling.TronClassPoller
import com.example.course_schedule_for_chd_v002.service.checkin.polling.selfTestText
import com.example.course_schedule_for_chd_v002.service.checkin.reconnect.TicketChainProbe
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val TAG = "DebugMaintenance"

/**
 * [v168] 调试维护动作与换票链探测的编排（构建层 S1 丙、丁；只在调试包）。
 *
 * 边界（写死，不得越过）：三个维护动作只清凭据、制造过期现场，**不直接触发静默重登**。
 * 重登只能由正常的同步链路自然触发。本类的依赖里没有凭据存储，也没有重登协调器，
 * 所以从构造上就触发不了。密码、静默重登开关、「已登录」标记都不归它管，一个都不动。
 *
 * - 清除教务登录态：清统一认证域与教务域的登录态。「已登录」标记不动，应用下次同步才会报过期。
 * - 清除畅课登录态：清偏好里的凭据与连接时间、网页控件里畅课域的登录态。域名保留，真实过期时域名也还在。
 * - 立即自检一次：复用连接页的单次轮询自检。
 *
 * 日志只记数量与类别，不记任何登录态的内容。
 */
class DebugMaintenance(
    private val prefs: UserPreferences,
    /** 应用内存里的登录态存储 */
    private val cookieManager: CookieManager,
    /** 网页控件的登录态存储 */
    private val webViewCookies: WebViewCookieStore,
    private val poller: () -> TronClassPoller,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    /** 网页控件登录态存储的抽象。实现里的读写都放在主线程做（构建层 S3c：读写在主线程执行） */
    interface WebViewCookieStore {
        /** 读一个域的登录态，按 Cookie 请求头的写法。没有就返回空 */
        fun read(origin: String): String?

        /** 清掉一个域的登录态，返回实际清掉的键数 */
        fun clear(origin: String): Int
    }

    /**
     * 探测实例的工厂。入参依次是畅课域名、统一认证域的登录态、每跳的回调。
     * 测试里换成不联网的假货。平时用真的，它的网络配置由探测类自己强制
     */
    internal var newProbe: (String?, String?, (TicketChainProbe.Hop) -> Unit) -> TicketChainProbe =
        { base, casCookies, onHop -> TicketChainProbe(base.orEmpty(), casCookies, tag = TAG, onHop = onHop) }

    /** 换票链探测：带着统一认证域的现有登录态走一遍。只观察，不存拿到的畅课凭据 */
    suspend fun probeTicketChain(onHop: (TicketChainProbe.Hop) -> Unit): TicketChainProbe.Result {
        val base = prefs.tronClassBaseUrl.first()
        val casCookies = withContext(mainDispatcher) {
            webViewCookies.read("https://${TicketChainProbe.CAS_HOST}")
        }
        return withContext(ioDispatcher) { newProbe(base, casCookies, onHop).probe() }
    }

    /** 清除教务登录态。返回清掉的键数 */
    suspend fun clearEamsLoginState(): Int {
        val eamsOrigin = Constants.EamsUrls.BASE_URL
        val eamsHost = eamsOrigin.toHttpUrlOrNull()?.host ?: return 0
        cookieManager.clearForHost(TicketChainProbe.CAS_HOST)
        cookieManager.clearForHost(eamsHost)
        val removed = withContext(mainDispatcher) {
            webViewCookies.clear("https://${TicketChainProbe.CAS_HOST}") + webViewCookies.clear(eamsOrigin)
        }
        AppLogger.i(TAG, "清除教务登录态 清掉 $removed 个。已登录标记、密码、开关都没动")
        return removed
    }

    /** 清除畅课登录态。返回清掉的键数。没配置畅课域名时什么都不清 */
    suspend fun clearTronClassLoginState(): Int {
        val base = prefs.tronClassBaseUrl.first()?.trim()?.trimEnd('/')
        if (base.isNullOrBlank()) {
            AppLogger.i(TAG, "清除畅课登录态 没配置畅课域名，没清")
            return 0
        }
        prefs.clearTronClassCredential()
        val removed = withContext(mainDispatcher) { webViewCookies.clear(base) }
        AppLogger.i(TAG, "清除畅课登录态 清掉 $removed 个。域名、身份服务域、轮询开关都没动")
        return removed
    }

    /** 立即自检一次：用已存的凭据发一次畅课轮询请求，返回屏幕上显示的文案 */
    suspend fun selfCheckNow(): String {
        val result = withContext(ioDispatcher) { poller().pollOnce() }
        // 只记类别。文案里的请求失败详情可能带服务器的回应片段，不进日志
        AppLogger.i(TAG, "立即自检 ${result.javaClass.simpleName}")
        return result.selfTestText()
    }
}

/** 网页控件登录态存储的安卓实现 */
object AndroidWebViewCookieStore : DebugMaintenance.WebViewCookieStore {

    private val manager get() = android.webkit.CookieManager.getInstance()

    override fun read(origin: String): String? = manager.getCookie(origin)?.takeIf { it.isNotBlank() }

    override fun clear(origin: String): Int {
        val before = names(origin)
        if (before.isEmpty()) return 0
        val host = android.net.Uri.parse(origin).host ?: return 0
        val parent = host.substringAfter('.', missingDelimiterValue = host)
        for (name in before) {
            // 系统接口不给出每个登录态自带的域属性。所以不带域、本域、带点本域、父域、带点父域各写一次过期
            val domainAttributes = listOf("", "; Domain=$host", "; Domain=.$host", "; Domain=$parent", "; Domain=.$parent")
            for (attribute in domainAttributes) {
                manager.setCookie(origin, "$name=; Max-Age=0; Path=/$attribute")
            }
        }
        manager.flush()
        return before.size - names(origin).size
    }

    /** 一个域下现有登录态的键名。不取值 */
    private fun names(origin: String): List<String> =
        manager.getCookie(origin).orEmpty()
            .split(';')
            .mapNotNull { it.trim().substringBefore('=').trim().takeIf(String::isNotEmpty) }
            .distinct()
}
