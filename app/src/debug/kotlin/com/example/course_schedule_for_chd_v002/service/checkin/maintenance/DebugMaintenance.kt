package com.example.course_schedule_for_chd_v002.service.checkin.maintenance

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.repository.SuspendReason
import com.example.course_schedule_for_chd_v002.service.checkin.CheckInGuidance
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

/** [v178] 改坏畅课凭据时写进去的固定假值。一看就是假的 */
internal const val BROKEN_TRONCLASS_CREDENTIAL = "session=FAKE-BROKEN-CREDENTIAL-ZZZ"

/**
 * [v168] 调试维护动作与换票链探测的编排（构建层 S1 丙、丁；只在调试包）。
 *
 * 边界（写死，不得越过）：三个维护动作只清凭据、制造过期现场，**不直接触发静默重登**。
 * [v177] 加的第四个「制造挂起现场」同属制造现场，只写挂起标记。
 * 重登只能由正常的同步链路自然触发。本类的依赖里没有凭据存储，也没有重登协调器，
 * 所以从构造上就触发不了。密码、静默重登开关、「已登录」标记都不归它管，一个都不动。
 *
 * - 清除教务登录态：清统一认证域与教务域的登录态。「已登录」标记不动，应用下次同步才会报过期。
 * - 清除畅课登录态：清偏好里的凭据与连接时间、网页控件里畅课域的登录态。域名保留，真实过期时域名也还在。
 * - 立即自检一次：复用连接页的单次轮询自检。
 * - [v177] 制造挂起现场：只写静默重登的挂起标记，课表页顶部的轻提示据此出现。同样不触发重登。
 * - [v178] 改坏畅课凭据：把偏好里的畅课凭据换成固定假值，域名保留。用来造「凭据还在、但已被拒」的现场，
 *   看畅课登录失效提醒。只改偏好里的凭据，不碰别的。
 * - [v184] 发一条测试失效提醒：走正式路径同一个发提醒函数，文案、通知号、目标页都一样。用来在真机上看
 *   「点开到连接页」的横幅与全屏两条路。系统只在发通知的那一刻息屏或锁屏才直接拉起全屏页，而点按钮必须亮屏，
 *   所以延后 15 秒发，留出按电源键息屏的时间。只发通知：不动凭据，不触发重登，也不碰「同一次失效只提醒一次」的标记。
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
    /** [v184] 发失效提醒的那一步，单测换成不碰系统通知的替身 */
    private val postExpiryReminder: (Context) -> Unit = { CheckInGuidance.postSessionExpired(it) },
    /** [v184] 延后做一件事，单测换成只记不跑的替身 */
    private val schedule: (delayMs: Long, action: () -> Unit) -> Unit =
        { delayMs, action -> Handler(Looper.getMainLooper()).postDelayed(action, delayMs) },
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    /** 网页控件登录态存储的抽象。实现里的读写都放在主线程做（构建层 S3c：读写在主线程执行） */
    interface WebViewCookieStore {
        /**
         * 读一个地址能带上的登录态，按 Cookie 请求头的写法。没有就返回空。
         * 登录态按路径匹配：路径挂在 /authserver 下的，用域根地址读不到。所以入参要给到会请求的路径
         */
        fun read(url: String): String?

        /**
         * 清掉一个域的登录态，返回实际清掉的键数。
         * 入参同样要给到该域登录态所在的路径，比如统一认证的登录页、教务的首页
         */
        fun clear(url: String): Int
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
            // 按统一认证登录页的路径读。它的登录态挂在 /authserver 路径下，用域根地址读不到
            // [v169] 2026-12-20 真机：用域根读，CASTGC 被漏掉，探测空手去了统一认证，被带到登录页
            webViewCookies.read("https://${TicketChainProbe.CAS_HOST}${TicketChainProbe.CAS_LOGIN_PATH}")
        }
        return withContext(ioDispatcher) { newProbe(base, casCookies, onHop).probe() }
    }

    /** 清除教务登录态。返回清掉的键数 */
    suspend fun clearEamsLoginState(): Int {
        val eamsHost = Constants.EamsUrls.BASE_URL.toHttpUrlOrNull()?.host ?: return 0
        cookieManager.clearForHost(TicketChainProbe.CAS_HOST)
        cookieManager.clearForHost(eamsHost)
        val removed = withContext(mainDispatcher) {
            // [v169] 地址要给到登录态所在的路径。用域根读不到键名，也就删不掉（统一认证在 /authserver 下，教务在 /eams 下）
            webViewCookies.clear("https://${TicketChainProbe.CAS_HOST}${TicketChainProbe.CAS_LOGIN_PATH}") +
                webViewCookies.clear(Constants.EamsUrls.HOME_PAGE)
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
        val removed = withContext(mainDispatcher) { webViewCookies.clear("$base/") }
        AppLogger.i(TAG, "清除畅课登录态 清掉 $removed 个。域名、身份服务域、轮询开关都没动")
        return removed
    }

    /**
     * [v177] 制造挂起现场（构建层 S3a 轻提示的真机验法，由人在开工面板选定）。
     *
     * 只写挂起标记，原因记「要验证码」。密码、开关、已登录标记都不动，也不触发重登：
     * 本类没有凭据存储，也没有重登协调器。之后同步报过期时，协调器看到挂起标记直接返回挂起。
     * 网页登录成功（比如从轻提示进去登录）、保存密码成功、关开关，都会清掉它
     */
    suspend fun stageReloginSuspension() {
        prefs.saveSilentReloginSuspended(SuspendReason.CAPTCHA_REQUIRED.wire)
        AppLogger.i(TAG, "制造挂起现场 已写挂起标记，原因记要验证码。密码、开关、已登录标记都没动")
    }

    /**
     * [v178] 改坏畅课凭据（构建层 S3b 真机验收 B3 的现场，由人在开工面板选定）。
     *
     * 把偏好里的畅课凭据换成固定假值，域名保留。之后课前自检、轮询主路径都会判失效，
     * 畅课登录失效提醒出现。没有域名时什么都不做（没地方可发请求）。
     * 到连接页重新连接即恢复。网页控件那份登录态不动
     *
     * @return 有没有改成
     */
    suspend fun breakTronClassCredential(): Boolean {
        val base = prefs.tronClassBaseUrl.first()?.trim()?.trimEnd('/')
        if (base.isNullOrBlank()) {
            AppLogger.i(TAG, "改坏畅课凭据 没配置畅课域名，没改")
            return false
        }
        prefs.saveTronClassConnection(BROKEN_TRONCLASS_CREDENTIAL, base)
        AppLogger.i(TAG, "改坏畅课凭据 已换成固定假值。域名、轮询开关、教务这边都没动")
        return true
    }

    /** 立即自检一次：用已存的凭据发一次畅课轮询请求，返回屏幕上显示的文案 */
    suspend fun selfCheckNow(): String {
        val result = withContext(ioDispatcher) { poller().pollOnce() }
        // 只记类别。文案里的请求失败详情可能带服务器的回应片段，不进日志
        AppLogger.i(TAG, "立即自检 ${result.javaClass.simpleName}")
        return result.selfTestText()
    }

    /**
     * [v184] 发一条测试失效提醒：走正式路径同一个函数，文案、通知号、目标页都一样。
     * 用来在真机上看「点开到连接页」的横幅与全屏两条路。
     * 延后 [TEST_REMINDER_DELAY_MS] 才发：系统只在发通知的那一刻息屏或锁屏才直接拉起全屏页，
     * 而点按钮必须亮屏，所以留出按电源键息屏的时间。
     * 只发通知。不动凭据，不触发重登，也不碰「同一次失效只提醒一次」的标记
     * @return 屏幕上显示的文案
     */
    fun postTestExpiryReminder(context: Context): String {
        schedule(TEST_REMINDER_DELAY_MS) {
            postExpiryReminder(context)
            AppLogger.i(TAG, "已发测试失效提醒")
        }
        return "${TEST_REMINDER_DELAY_MS / 1000} 秒后发一条测试用的「${CheckInGuidance.SESSION_EXPIRED_TITLE}」提醒。" +
            "点开应到畅课连接页；想看全屏页，这段时间内按电源键息屏。只发提醒，不动凭据，不改「已提醒」标记"
    }

    companion object {
        /** 测试失效提醒延后多久发，毫秒 */
        const val TEST_REMINDER_DELAY_MS = 15_000L
    }
}

/** 网页控件登录态存储的安卓实现 */
object AndroidWebViewCookieStore : DebugMaintenance.WebViewCookieStore {

    private val manager get() = android.webkit.CookieManager.getInstance()

    override fun read(url: String): String? = manager.getCookie(url)?.takeIf { it.isNotBlank() }

    override fun clear(url: String): Int {
        val parsed = android.net.Uri.parse(url)
        val host = parsed.host ?: return 0
        val root = "${parsed.scheme}://$host/"
        // [v169] 键名取两处的并集：传入的地址、域根。登录态按路径匹配，只读一处会漏
        val targets = listOf(url, root).distinct()
        val before = targets.flatMap(::names).distinct()
        if (before.isEmpty()) return 0
        val parent = host.substringAfter('.', missingDelimiterValue = host)
        // 系统接口不给出每个登录态自带的域属性，所以不带域、本域、带点本域、父域、带点父域各写一次
        val domainAttributes = listOf("", "; Domain=$host", "; Domain=.$host", "; Domain=$parent", "; Domain=.$parent")
        for (target in targets) {
            // 删除时路径必须与原登录态的相同才覆盖得掉，所以路径的各层前缀也都各写一次
            for (path in pathCandidates(android.net.Uri.parse(target).path.orEmpty())) {
                for (name in before) {
                    for (attribute in domainAttributes) {
                        manager.setCookie(target, "$name=; Max-Age=0; Path=$path$attribute")
                    }
                }
            }
        }
        manager.flush()
        return before.size - targets.flatMap(::names).distinct().size
    }

    /** 一个地址能带上的登录态的键名。不取值 */
    private fun names(url: String): List<String> =
        manager.getCookie(url).orEmpty()
            .split(';')
            .mapNotNull { it.trim().substringBefore('=').trim().takeIf(String::isNotEmpty) }
            .distinct()
}

/**
 * 一个地址路径的各层前缀，带尾斜杠的也算一层：/eams/home.action 给出
 * /eams/home.action、/eams/home.action/、/eams、/eams/、/
 */
internal fun pathCandidates(path: String): List<String> {
    val result = linkedSetOf<String>()
    var end = path.length
    while (end >= 0) {
        val prefix = path.substring(0, end)
        if (prefix.isNotEmpty()) {
            result += prefix
            if (prefix.length > 1 && !prefix.endsWith("/")) result += "$prefix/"
        }
        end = prefix.lastIndexOf('/')
    }
    result += "/"
    return result.toList()
}
