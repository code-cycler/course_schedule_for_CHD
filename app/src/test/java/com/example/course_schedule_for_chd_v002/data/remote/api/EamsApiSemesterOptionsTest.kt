package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.domain.model.SemesterOption
import com.example.course_schedule_for_chd_v002.domain.repository.SessionExpiredException
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * EamsApi.getSemesterOptions 的网络层单元测试（MockWebServer 假服务器）
 *
 * 重点测 [v158] 登录已过期类型：响应里没有学期列表 → 带过期类型的失败；
 * 有学期列表 → 成功；有列表标记但一条都没解析出来 → 仍是成功（不算过期）。
 * 纯函数解析见 [EamsApiTest]。
 *
 * 教务地址是常量，测试不改生产代码：给 OkHttpClient 加一个拦截器，把请求改道到假服务器。
 */
class EamsApiSemesterOptionsTest {

    private lateinit var mockServer: MockWebServer
    private lateinit var eamsApi: EamsApi

    @Before
    fun setup() {
        mockServer = MockWebServer()
        mockServer.start()
        val base = mockServer.url("")
        val reroutedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                val redirected = original.newBuilder()
                    .url(
                        original.url.newBuilder()
                            .scheme(base.scheme)
                            .host(base.host)
                            .port(base.port)
                            .build()
                    )
                    .build()
                chain.proceed(redirected)
            }
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        eamsApi = EamsApi(reroutedClient)
    }

    @After
    fun teardown() {
        mockServer.shutdown()
    }

    @Test
    fun `getSemesterOptions returns SessionExpiredException when response has no semester list`() = runTest {
        // Cookie 过期：教务返回登录页 HTML（不含 semesters）
        mockServer.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("<html><title>统一身份认证</title>请登录</html>")
        )

        val result = eamsApi.getSemesterOptions()

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SessionExpiredException)
        assertEquals(SessionExpiredException.MESSAGE, result.exceptionOrNull()!!.message)
    }

    @Test
    fun `getSemesterOptions succeeds and posts to dataQuery action`() = runTest {
        mockServer.enqueue(
            MockResponse().setResponseCode(200)
                .setBody("""{semesters:{y7:[{id:222,schoolYear:"2025-2026",name:"1"},{id:242,schoolYear:"2025-2026",name:"2"}]},semesterId:"242"}""")
        )

        val result = eamsApi.getSemesterOptions()

        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                SemesterOption("222", "2025-2026学年第1学期"),
                SemesterOption("242", "2025-2026学年第2学期")
            ),
            result.getOrThrow()
        )
        val recorded = mockServer.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/eams/dataQuery.action", recorded.path)
    }

    @Test
    fun `getSemesterOptions keeps success when semester marker present but nothing parsed`() = runTest {
        // 含 semesters 标记但一条三元组都没有：沿用既有口径（成功 + 空列表），不判成过期
        mockServer.enqueue(
            MockResponse().setResponseCode(200).setBody("""{semesters:{},semesterId:"242"}""")
        )

        val result = eamsApi.getSemesterOptions()

        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun `getSemesterOptions returns plain failure on http error`() = runTest {
        // HTTP 错误走普通失败，不是过期类型
        mockServer.enqueue(MockResponse().setResponseCode(500))

        val result = eamsApi.getSemesterOptions()

        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull() is SessionExpiredException)
    }
}
