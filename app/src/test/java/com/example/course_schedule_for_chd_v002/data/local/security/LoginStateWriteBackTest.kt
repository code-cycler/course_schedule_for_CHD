package com.example.course_schedule_for_chd_v002.data.local.security

import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import io.mockk.every
import io.mockk.mockk
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * [v173] 登录态回写的单测（构建层 S3a 第 7 条；契约层 §2.1「登录态回写」）。
 *
 * - 只写统一认证域、教务域两域，别的域不碰；
 * - 路径、域、有效期、Secure、HttpOnly 原样带过去；只属于本主机的登录态不带 Domain；
 * - 名或值里带会拆乱串的字符时不写；
 * - 在给定的主线程调度器上执行，写完立即落盘；
 * - 写失败不抛，日志只记条数与异常的类名。系统的写接口没有返回值，写了算数；
 * - 金丝雀：假登录态的值在日志里零出现。
 *
 * 测试数据全是假的。应用登录态存储用真对象，往网页控件写的那一步用替身接住
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginStateWriteBackTest {

    private val logs = StringBuilder()
    private val attempts = mutableListOf<Pair<String, String>>()
    private var flushed = 0
    private val cookieManager = CookieManager()

    /** 登录态。默认只属于本主机、路径根、会话期（不带有效期） */
    private fun cookie(
        name: String,
        value: String,
        host: String,
        path: String = "/",
        secure: Boolean = false,
        httpOnly: Boolean = false,
        hostOnly: Boolean = true,
        expiresAt: Long? = null,
    ): Cookie = Cookie.Builder().name(name).value(value).apply {
        if (hostOnly) hostOnlyDomain(host) else domain(host)
        path(path)
        if (secure) secure()
        if (httpOnly) httpOnly()
        if (expiresAt != null) expiresAt(expiresAt)
    }.build()

    private fun store(url: String, vararg cookies: Cookie) {
        cookieManager.saveFromResponse(url.toHttpUrl(), cookies.toList())
    }

    /** 被测对象。往网页控件写的那一步换成替身：记下每次尝试，按 [onWrite] 决定要不要抛 */
    private fun TestScope.writeBack(onWrite: (String, String) -> Unit = { _, _ -> }): LoginStateWriteBack =
        LoginStateWriteBack(
            cookieManager = cookieManager,
            mainDispatcher = StandardTestDispatcher(testScheduler),
            setCookie = { url, value ->
                attempts += url to value
                onWrite(url, value)
            },
            flush = { flushed++ },
            logger = { logs.appendLine(it) },
        )

    @Test
    fun `writes the two domains with every attribute kept`() = runTest {
        val tgcExpiry = 1_800_000_000_000L
        store(
            "https://ids.chd.edu.cn/authserver/login",
            cookie(
                "TGC", "FAKE_TGC_1", "ids.chd.edu.cn",
                path = "/authserver", secure = true, httpOnly = true, expiresAt = tgcExpiry,
            ),
        )
        store(
            "http://bkjw.chd.edu.cn/eams/home.action",
            cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn", httpOnly = true),
        )

        writeBack().writeBack()
        runCurrent()

        val expiry = Instant.ofEpochMilli(tgcExpiry).atZone(ZoneOffset.UTC)
            .format(DateTimeFormatter.RFC_1123_DATE_TIME)
        assertEquals(
            listOf(
                "https://ids.chd.edu.cn/authserver" to
                    "TGC=FAKE_TGC_1; Path=/authserver; Expires=$expiry; Secure; HttpOnly",
                "http://bkjw.chd.edu.cn/" to "JSESSIONID=FAKE_SESSION_1; Path=/; HttpOnly",
            ),
            attempts,
        )
        assertEquals(1, flushed)
    }

    @Test
    fun `other domains are never touched`() = runTest {
        store("https://tronclass.example.com/", cookie("FAKE_TRON_1", "x1", "tronclass.example.com"))
        store("https://example.com/", cookie("FAKE_OTHER_1", "x2", "example.com"))
        store("http://bkjw.chd.edu.cn/", cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn"))

        writeBack().writeBack()
        runCurrent()

        assertEquals(1, attempts.size)
        assertTrue(attempts.single().first.startsWith("http://bkjw.chd.edu.cn"))
        // 存储里别的域的登录态原样还在
        assertEquals(1, cookieManager.getCookiesForHost("tronclass.example.com").size)
        assertEquals(1, cookieManager.getCookiesForHost("example.com").size)
    }

    @Test
    fun `a login state shared across a domain keeps its Domain attribute`() = runTest {
        store("http://bkjw.chd.edu.cn/", cookie("FAKE_DOMAIN_1", "x1", "chd.edu.cn", path = "/eams", hostOnly = false))

        writeBack().writeBack()
        runCurrent()

        assertEquals("http://bkjw.chd.edu.cn/eams", attempts.single().first)
        assertEquals("FAKE_DOMAIN_1=x1; Path=/eams; Domain=chd.edu.cn", attempts.single().second)
    }

    @Test
    fun `a login state whose value would break the line is left out`() = runTest {
        store(
            "http://bkjw.chd.edu.cn/",
            cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn"),
            cookie("BROKEN_SEMI", "a;Path=/authserver", "bkjw.chd.edu.cn"),
            cookie("BROKEN_SPACE", "a b", "bkjw.chd.edu.cn"),
            cookie("", "x", "bkjw.chd.edu.cn"),
        )

        writeBack().writeBack()
        runCurrent()

        assertEquals(1, attempts.size)
        assertTrue(attempts.single().second.startsWith("JSESSIONID=FAKE_SESSION_1"))
        // 日志只记条数
        assertTrue(logs.toString().contains("共 4 条，可写 1 条，已写入"))
    }

    @Test
    fun `writes only when the given dispatcher runs and flushes right after`() = runTest {
        store("http://bkjw.chd.edu.cn/", cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn"))

        // 不经调度先起跑：跑到切主线程那一步停住
        val job = async(start = CoroutineStart.UNDISPATCHED) { writeBack().writeBack() }
        assertEquals(0, attempts.size)
        assertEquals(0, flushed)

        runCurrent()

        assertEquals(1, attempts.size)
        assertEquals(1, flushed)
        job.await()
    }

    @Test
    fun `a throwing write does not throw out and leaks nothing`() = runTest {
        store(
            "https://ids.chd.edu.cn/authserver/login",
            cookie("TGC", "FAKE_TGC_1", "ids.chd.edu.cn", path = "/authserver", secure = true),
        )

        writeBack(onWrite = { _, _ -> throw IllegalStateException("网页控件不可用 FAKE_TGC_1") }).writeBack()
        runCurrent()

        val text = logs.toString()
        assertTrue(text.contains("IllegalStateException"))
        assertFalse(text.contains("FAKE_TGC_1"))
    }

    @Test
    fun `an empty store still flushes and logs only counts`() = runTest {
        writeBack().writeBack()
        runCurrent()

        assertEquals(0, attempts.size)
        assertEquals(1, flushed)
        assertEquals("登录态回写：共 0 条，可写 0 条，已写入", logs.toString().trim())
    }

    @Test
    fun `v179 an already expired login state is left out and the others are still written`() = runTest {
        // 存储正常不会给出过期的条目；这里硬塞一条，验回写自己这道拦截
        // 2026-12-21 真机：服务器发来的删除指令（有效期是最小值）让整次回写一行都没写进去
        val expired = cookie("TGC", "", "ids.chd.edu.cn", path = "/authserver", secure = true, expiresAt = 1_000L)
        val live = cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn")
        val stubborn = mockk<CookieManager>()
        every { stubborn.getCookiesForHost("ids.chd.edu.cn") } returns listOf(expired)
        every { stubborn.getCookiesForHost("bkjw.chd.edu.cn") } returns listOf(live)

        LoginStateWriteBack(
            cookieManager = stubborn,
            mainDispatcher = StandardTestDispatcher(testScheduler),
            setCookie = { url, value -> attempts += url to value },
            flush = { flushed++ },
            logger = { logs.appendLine(it) },
        ).writeBack()
        runCurrent()

        assertEquals(1, attempts.size)
        assertTrue(attempts.single().second.startsWith("JSESSIONID=FAKE_SESSION_1"))
        assertEquals(1, flushed)
        assertTrue(logs.toString().contains("共 2 条，可写 1 条，已写入"))
    }

    @Test
    fun `v179 a login state expiring exactly now is left out`() = runTest {
        val expiry = 1_800_000_000_000L
        val live = cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn", expiresAt = expiry)
        val stubborn = mockk<CookieManager>()
        every { stubborn.getCookiesForHost("bkjw.chd.edu.cn") } returns listOf(live)
        every { stubborn.getCookiesForHost("ids.chd.edu.cn") } returns emptyList()

        LoginStateWriteBack(
            cookieManager = stubborn,
            mainDispatcher = StandardTestDispatcher(testScheduler),
            now = { expiry },
            setCookie = { url, value -> attempts += url to value },
            flush = { flushed++ },
            logger = { logs.appendLine(it) },
        ).writeBack()
        runCurrent()

        assertEquals(0, attempts.size)
        assertEquals("登录态回写：共 1 条，可写 0 条，已写入", logs.toString().trim())
    }

    @Test
    fun `the canary values never appear in the logs`() = runTest {
        store("https://ids.chd.edu.cn/authserver/login", cookie("TGC", "FAKE_TGC_1", "ids.chd.edu.cn", path = "/authserver"))
        store("http://bkjw.chd.edu.cn/", cookie("JSESSIONID", "FAKE_SESSION_1", "bkjw.chd.edu.cn"))

        writeBack().writeBack()
        runCurrent()

        val text = logs.toString()
        assertTrue(text.isNotBlank())
        listOf("FAKE_TGC_1", "FAKE_SESSION_1", "TGC", "JSESSIONID").forEach {
            assertFalse(it, text.contains(it))
        }
    }
}
