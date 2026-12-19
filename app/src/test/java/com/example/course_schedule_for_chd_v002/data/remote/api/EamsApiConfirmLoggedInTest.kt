package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi.Companion.CONFIRM_ATTEMPTS
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi.Companion.CONFIRM_FIRST_DELAY_MS
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi.Companion.CONFIRM_RETRY_DELAY_MS
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi.HomePageKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * [v166] 登录刚成功后确认教务登录态的单元测试（MockWebServer 假服务器）。
 *
 * 教务有「请不要过快点击」的防护：登录流程的最后一跳也是首页，紧接着再取会拿到提示页。
 * 所以这里先等一会儿再取，没确认时隔一会儿重取，最多三次。
 *
 * 等待换成不真等的：只记下「要求等多久」，测试里断言这个数。
 * 教务地址是常量，测试不改生产代码：给 OkHttpClient 加拦截器，把请求改道到假服务器。
 */
class EamsApiConfirmLoggedInTest {

    private companion object {
        const val LOGGED_IN = "<html><head></head><body><a href=\"/eams/logout.action\">退出</a></body></html>"
        const val TOO_FAST = "<html><head></head><body>请不要过快点击</body></html>"
        const val OTHER = "<html><head></head><body>别的页面</body></html>"
    }

    private lateinit var server: MockWebServer
    private val waits = mutableListOf<Long>()
    private lateinit var api: EamsApi

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        val base = server.url("")
        val reroutedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                chain.proceed(
                    original.newBuilder()
                        .url(original.url.newBuilder().scheme(base.scheme).host(base.host).port(base.port).build())
                        .build()
                )
            }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        api = EamsApi(reroutedClient, pacer = { waits += it })
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    // ---------------- 归类 ----------------

    @Test
    fun `the too fast notice is classified before login markers`() {
        // 提示页里就算碰巧有登录字样，也先按提示页算：它不是首页
        assertEquals(HomePageKind.TooFast, EamsApi.classifyHomePage("<html><body>请不要过快点击 退出</body></html>"))
        assertEquals(HomePageKind.TooFast, EamsApi.classifyHomePage(TOO_FAST))
    }

    @Test
    fun `a page with any login marker counts as logged in`() {
        for (marker in listOf("logout", "signOut", "courseTableForStd", "个人信息", "退出")) {
            assertEquals(marker, HomePageKind.LoggedIn, EamsApi.classifyHomePage("<html><body>$marker</body></html>"))
        }
    }

    @Test
    fun `anything else is not logged in`() {
        assertEquals(HomePageKind.NotLoggedIn, EamsApi.classifyHomePage(OTHER))
        assertEquals(HomePageKind.NotLoggedIn, EamsApi.classifyHomePage(""))
    }

    // ---------------- 等待与重试 ----------------

    @Test
    fun `waits once then confirms on the first request when the page shows logged in`() = runTest {
        server.enqueue(MockResponse().setBody(LOGGED_IN))

        assertTrue(api.confirmLoggedIn().getOrThrow())

        assertEquals(1, server.requestCount)
        assertEquals(listOf(CONFIRM_FIRST_DELAY_MS), waits)
    }

    @Test
    fun `retries after the retry delay when the first page is the too fast notice`() = runTest {
        server.enqueue(MockResponse().setBody(TOO_FAST))
        server.enqueue(MockResponse().setBody(LOGGED_IN))

        assertTrue(api.confirmLoggedIn().getOrThrow())

        assertEquals(2, server.requestCount)
        assertEquals(listOf(CONFIRM_FIRST_DELAY_MS, CONFIRM_RETRY_DELAY_MS), waits)
    }

    @Test
    fun `retries when the first page has no login marker at all`() = runTest {
        // 防护页的字样万一变了，也要靠重试兜住：没确认就再取，不急着判失败
        server.enqueue(MockResponse().setBody(OTHER))
        server.enqueue(MockResponse().setBody(LOGGED_IN))

        assertTrue(api.confirmLoggedIn().getOrThrow())

        assertEquals(2, server.requestCount)
    }

    @Test
    fun `gives up as not logged in after the attempt limit`() = runTest {
        repeat(CONFIRM_ATTEMPTS) { server.enqueue(MockResponse().setBody(TOO_FAST)) }

        assertEquals(false, api.confirmLoggedIn().getOrThrow())

        assertEquals(CONFIRM_ATTEMPTS, server.requestCount)
        assertEquals(
            listOf(CONFIRM_FIRST_DELAY_MS) + List(CONFIRM_ATTEMPTS - 1) { CONFIRM_RETRY_DELAY_MS },
            waits
        )
    }

    @Test
    fun `a server error counts as not confirmed and is retried`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("<html>出错了</html>"))
        server.enqueue(MockResponse().setBody(LOGGED_IN))

        assertTrue(api.confirmLoggedIn().getOrThrow())

        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a network failure is returned at once without retrying`() = runTest {
        server.shutdown()

        val result = api.confirmLoggedIn()

        assertTrue(result.isFailure)
        assertEquals(listOf(CONFIRM_FIRST_DELAY_MS), waits)
    }
}
