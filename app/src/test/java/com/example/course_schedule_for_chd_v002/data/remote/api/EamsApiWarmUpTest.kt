package com.example.course_schedule_for_chd_v002.data.remote.api

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * [v175] 登录后访问一次课表入口页的单元测试（假服务器）。
 *
 * 2026-12-21 真机诊断：静默重登建立的新会话里取学期列表是空的，访问一次课表入口页之后就正常了。
 *
 * 教务地址是常量，测试不改生产代码：给 OkHttpClient 加拦截器，把请求改道到假服务器。
 */
class EamsApiWarmUpTest {

    private lateinit var server: MockWebServer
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
        api = EamsApi(reroutedClient)
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun `visits the course table entry page once`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>课表入口页</html>"))

        val result = api.warmUpSession()

        assertTrue(result.isSuccess)
        val recorded = server.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/eams/courseTableForStd.action", recorded.path)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `an error status is a failure carrying only the status code`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("<html>内部错误 FAKE_PAGE_TEXT</html>"))

        val result = api.warmUpSession()

        val error = result.exceptionOrNull()!!
        assertEquals("HTTP 500", error.message)
    }

    @Test
    fun `a network failure is returned as is`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        val result = api.warmUpSession()

        assertTrue(result.exceptionOrNull() is IOException)
    }
}
