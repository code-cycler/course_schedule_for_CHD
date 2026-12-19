package com.example.course_schedule_for_chd_v002.data.remote.client

import okhttp3.logging.HttpLoggingInterceptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [v162] 静默重登专用网络客户端的断言（构建层 S1 乙）
 *
 * 契约：从全局客户端派生，同一个登录态存储，去掉记完整请求体的日志拦截器，超时改成连接 10 秒、读取 15 秒。
 * 学号与密码只经它发出，所以「没有记请求体的拦截器」要有可执行的断言，不能只靠人看代码。
 */
class EamsClientCredentialClientTest {

    @Test
    fun `credential client has no logging interceptor shares the cookie store and uses short timeouts`() {
        val cookieManager = CookieManager()
        val eamsClient = EamsClient(cookieManager)

        val global = eamsClient.okHttpClient
        val credential = eamsClient.credentialClient

        // 全局客户端照旧带日志拦截器；专用客户端一个都没有
        assertTrue(global.interceptors.any { it is HttpLoggingInterceptor })
        assertFalse(credential.interceptors.any { it is HttpLoggingInterceptor })
        assertFalse(credential.networkInterceptors.any { it is HttpLoggingInterceptor })

        // 沿用同一个登录态存储
        assertSame(cookieManager, credential.cookieJar)
        assertSame(global.cookieJar, credential.cookieJar)

        // 超时：专用客户端连接 10 秒、读取 15 秒；全局客户端不变
        assertEquals(10_000, credential.connectTimeoutMillis)
        assertEquals(15_000, credential.readTimeoutMillis)
        assertEquals(30_000, global.connectTimeoutMillis)
        assertEquals(30_000, global.readTimeoutMillis)

        // 派生不改动全局客户端
        assertEquals(1, global.interceptors.size)
        assertTrue(global.followRedirects)
        assertTrue(credential.followRedirects)
    }

    @Test
    fun `credential client is derived once and stays the same instance`() {
        val eamsClient = EamsClient(CookieManager())

        assertSame(eamsClient.credentialClient, eamsClient.credentialClient)
    }
}
