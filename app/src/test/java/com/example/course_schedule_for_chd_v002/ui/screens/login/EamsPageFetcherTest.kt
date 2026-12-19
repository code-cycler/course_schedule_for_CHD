package com.example.course_schedule_for_chd_v002.ui.screens.login

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [v165] 代取教务页面的单元测试（契约层 §2.4 的退路；构建层 S1 甲）。
 *
 * 两部分：哪些请求要代取；取的时候带什么、什么情况下放弃。
 * 取页面用假服务器（MockWebServer）。代取不认主机名，所以假服务器的地址也能走真实的默认客户端。
 */
class EamsPageFetcherTest {

    private val fetcher = EamsPageFetcher()

    private lateinit var server: MockWebServer

    // 请求头里只能有英文字符：网络库拒绝非 ASCII 的请求头，真实应用里这两样也都是英文数字
    private val userAgent = "Test User-Agent/1.0"
    private val cookie = "JSESSIONID=fake-value; other=1"

    private val fullPage = "<html><head><title>t</title></head><body>页面</body></html>"

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun home(): String = server.url("/eams/home.action").toString()

    /** 取下一个收到的请求。3 秒内没收到就判失败：代取如果没把请求发出去，测试不该干等 */
    private fun takeRequest() = server.takeRequest(3, java.util.concurrent.TimeUnit.SECONDS).also {
        assertTrue("假服务器 3 秒内没有收到请求", it != null)
    }!!

    // ---------------- 哪些请求要代取 ----------------

    @Test
    fun `fetches the home page and the course table page`() {
        assertTrue(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/home.action", "GET", true))
        assertTrue(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/courseTableForStd.action", "GET", true))
    }

    @Test
    fun `query strings and https do not change the decision`() {
        assertTrue(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/home.action?x=1", "GET", true))
        assertTrue(fetcher.shouldFetch("https://bkjw.chd.edu.cn/eams/courseTableForStd.action", "get", true))
    }

    @Test
    fun `leaves partial data requests and static files alone`() {
        // 这些请求本来就不该带 <head>，或者根本不是页面
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/home!welcome.action", "GET", true))
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/home!submenus.action", "GET", true))
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/courseTableForStd!courseTable.action", "GET", true))
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/static/scripts/jquery/jquery,jquery.ui.core.js", "GET", true))
    }

    @Test
    fun `never touches the cas site or lookalike hosts`() {
        assertFalse(fetcher.shouldFetch("https://ids.chd.edu.cn/authserver/login", "GET", true))
        assertFalse(fetcher.shouldFetch("https://ids.chd.edu.cn/eams/home.action", "GET", true))
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn.example.com/eams/home.action", "GET", true))
        assertFalse(fetcher.shouldFetch("http://xbkjw.chd.edu.cn/eams/home.action", "GET", true))
    }

    @Test
    fun `only main frame GET requests are fetched`() {
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/home.action", "POST", true))
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/home.action", "GET", false))
        assertFalse(fetcher.shouldFetch("http://bkjw.chd.edu.cn/eams/courseTableForStd.action", "HEAD", true))
    }

    @Test
    fun `malformed and empty urls are left alone`() {
        assertFalse(fetcher.shouldFetch("", "GET", true))
        assertFalse(fetcher.shouldFetch("不是地址", "GET", true))
        assertFalse(fetcher.shouldFetch("http://a b/eams/home.action", "GET", true))
        assertNull(fetcher.fetch("不是地址", "", userAgent))
    }

    // ---------------- 怎么取 ----------------

    @Test
    fun `carries cookie user agent and accept but never the X-Requested-With header`() {
        server.enqueue(MockResponse().setBody(fullPage))

        val page = fetcher.fetch(home(), cookie, userAgent)

        assertEquals(fullPage, page)
        val request = takeRequest()
        assertEquals("GET", request.method)
        assertEquals(cookie, request.getHeader("Cookie"))
        assertEquals(userAgent, request.getHeader("User-Agent"))
        assertTrue(request.getHeader("Accept")!!.startsWith("text/html"))
        assertFalse(request.headers.names().any { it.equals("X-Requested-With", ignoreCase = true) })
    }

    @Test
    fun `sends no cookie header when there is no cookie`() {
        server.enqueue(MockResponse().setBody(fullPage))

        fetcher.fetch(home(), "  ", userAgent)

        val request = takeRequest()
        assertFalse(request.headers.names().any { it.equals("Cookie", ignoreCase = true) })
    }

    @Test
    fun `returns the page exactly as received without touching it`() {
        // 取回的页面一个字都不改：没有 <head> 也原样交回去，只是记一条错误日志
        val bare = "<div class=\"banner\">页面主体</div>"
        server.enqueue(MockResponse().setBody(bare))

        assertEquals(bare, fetcher.fetch(home(), "", userAgent))
    }

    @Test
    fun `gives up on error status and hands the request back`() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("<html>出错了</html>"))
        assertNull(fetcher.fetch(home(), "", userAgent))

        server.enqueue(MockResponse().setResponseCode(404).setBody("<html>没有</html>"))
        assertNull(fetcher.fetch(home(), "", userAgent))
    }

    @Test
    fun `gives up on an empty page`() {
        server.enqueue(MockResponse().setBody(""))
        assertNull(fetcher.fetch(home(), "", userAgent))

        server.enqueue(MockResponse().setBody("   \n "))
        assertNull(fetcher.fetch(home(), "", userAgent))
    }

    @Test
    fun `gives up when what came back is a login page`() {
        server.enqueue(MockResponse().setBody("<html><head></head><body><form action=\"/authserver/login\" method=\"post\"></form></body></html>"))
        assertNull(fetcher.fetch(home(), "", userAgent))

        server.enqueue(MockResponse().setBody("<html><head></head><body>去 https://ids.chd.edu.cn 登录</body></html>"))
        assertNull(fetcher.fetch(home(), "", userAgent))
    }

    @Test
    fun `follows redirects that end on a full page`() {
        // 跳到同站的课表页：跟着走，拿到完整页面
        server.enqueue(
            MockResponse().setResponseCode(302).setHeader("Location", server.url("/eams/courseTableForStd.action"))
        )
        server.enqueue(MockResponse().setBody(fullPage))

        assertEquals(fullPage, fetcher.fetch(home(), "a=b", userAgent))
        takeRequest()
        val second = takeRequest()
        assertEquals("/eams/courseTableForStd.action", second.path)
        assertEquals("a=b", second.getHeader("Cookie"))
    }

    @Test
    fun `gives up when a redirect ends on a login page`() {
        // 登录态失效时服务器会跳到登录页：不把登录页当课表页交出去
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/authserver/login")))
        // 统一认证登录页的样子：表单提交到 authserver/login
        server.enqueue(
            MockResponse().setBody("<html><head></head><body><form action=\"/authserver/login\" method=\"post\"></form></body></html>")
        )

        assertNull(fetcher.fetch(home(), "", userAgent))
    }

    @Test
    fun `keeps no cookies of its own`() {
        // 登录态只由调用方每次随请求带来：服务器这次给的 cookie，下次请求不会自己带上
        server.enqueue(MockResponse().setHeader("Set-Cookie", "fromServer=1").setBody(fullPage))
        server.enqueue(MockResponse().setBody(fullPage))

        fetcher.fetch(home(), "fromCaller=1", userAgent)
        fetcher.fetch(home(), "", userAgent)

        assertEquals("fromCaller=1", takeRequest().getHeader("Cookie"))
        assertNull(takeRequest().getHeader("Cookie"))
    }
}
