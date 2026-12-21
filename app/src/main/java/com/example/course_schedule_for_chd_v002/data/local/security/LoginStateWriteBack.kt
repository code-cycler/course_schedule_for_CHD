package com.example.course_schedule_for_chd_v002.data.local.security

import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException

/** 网页控件认的有效期写法，例如 `Mon, 21 Dec 2026 06:12:27 GMT` */
private val HTTP_DATE: DateTimeFormatter = DateTimeFormatter.RFC_1123_DATE_TIME

/**
 * [v173] 登录态回写（构建层 S3a 第 7 条；契约层 §2.1「登录态回写」）。
 *
 * 静默重登成功后，应用登录态存储（OkHttp 那份，[CookieManager]）里是新的登录态，
 * 系统网页控件那份还是旧的。这里把统一认证域、教务域两域的登录态写进网页控件那份，并立即落盘。
 * 目的：畅课连接页和下一次手动登录能复用新登录态。
 *
 * - 只写这两域。不读、不清其它域。
 * - 每条登录态的路径、域、有效期、Secure、HttpOnly 原样带过去。
 * - 名或值里带分号、逗号、空白、控制字符的登录态不写：拼出来的串会被网页控件拆成别的意思。
 * - [v179] 已经过期的登录态不写。2026-12-21 真机：服务器发来的删除指令（有效期是最小值）留在存储里，
 *   回写时给它拼日期抛了异常，整次回写一行都没写进去。现在存储那边不留过期的，这里再拦一道
 * - 写入在主线程执行（网页控件的登录态存储的要求）。
 * - 失败不抛：只记日志，重登结果不受影响。重发的原请求不经过网页控件那份登录态。
 * - 日志只写条数与异常的类名，不记任何登录态的内容。
 *
 * @param cookieManager 应用登录态存储
 * @param mainDispatcher 主线程调度器，单测可换
 * @param now 时钟，用来判断有没有过期，单测可换
 * @param setCookie 往网页控件写一条。给的是地址与「名=值; 属性」串。系统的接口没有返回值，写了算数
 * @param flush 让网页控件立即落盘
 * @param logger 日志器，可注入，金丝雀单测用
 */
class LoginStateWriteBack(
    private val cookieManager: CookieManager,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val now: () -> Long = System::currentTimeMillis,
    private val setCookie: (url: String, value: String) -> Unit,
    private val flush: () -> Unit,
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    /** 写回两域的登录态并落盘。失败不抛 */
    suspend fun writeBack() {
        try {
            var total = 0
            val clock = now()
            val lines = HOSTS.flatMap { host ->
                val cookies = cookieManager.getCookiesForHost(host)
                total += cookies.size
                cookies.mapNotNull { cookie ->
                    // 不安全的那几条不写，也不拼成串；已经过期的也不写
                    if (!cookie.isSafeToWrite() || cookie.expiresAt <= clock) return@mapNotNull null
                    urlFor(host, cookie) to cookie.toSetCookieString()
                }
            }
            withContext(mainDispatcher) {
                for ((url, line) in lines) setCookie(url, line)
                flush()
                // 条数之外什么都不记
                logger("登录态回写：共 $total 条，可写 ${lines.size} 条，已写入")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("登录态回写失败（${e.javaClass.simpleName}）")
        }
    }

    private companion object {
        const val TAG = "LoginStateWriteBack"

        /** 只写这两个域：统一认证、教务（契约层 §2.1「登录态回写」第 2 条）。与 [CookieManager] 认的两域相同 */
        val HOSTS = listOf("ids.chd.edu.cn", "bkjw.chd.edu.cn")

        /** 地址按登录态自己的协议拼：带 Secure 的登录态只能从 https 地址写入 */
        fun urlFor(host: String, cookie: Cookie): String {
            val scheme = if (cookie.secure) "https" else "http"
            return "$scheme://$host${cookie.path ?: "/"}"
        }
    }
}

/** 名与值都非空，且不含会把拼出来的串拆乱的字符 */
private fun Cookie.isSafeToWrite(): Boolean =
    name.isNotEmpty() && name.none(::isUnsafe) && value.none(::isUnsafe)

private fun isUnsafe(c: Char): Boolean =
    c == ';' || c == ',' || c.isWhitespace() || c.isISOControl()

/** 拼成网页控件认的「名=值; 属性」串。属性原样带，不带 SameSite */
internal fun Cookie.toSetCookieString(): String = buildString {
    append(name).append('=').append(value)
    append("; Path=").append(path ?: "/")
    // 只属于本主机的登录态不带 Domain 属性，带上去反而会变成整域可用
    if (!hostOnly) append("; Domain=").append(domain)
    if (persistent) {
        append("; Expires=").append(Instant.ofEpochMilli(expiresAt).atZone(ZoneOffset.UTC).format(HTTP_DATE))
    }
    if (secure) append("; Secure")
    if (httpOnly) append("; HttpOnly")
}
