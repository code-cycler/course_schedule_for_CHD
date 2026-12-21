package com.example.course_schedule_for_chd_v002.data.remote.client

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * [v175] 应用登录态存储按域名隔离的单元测试。
 *
 * 2026-12-21 真机诊断：此前不管发往哪个域，都会把统一认证域与教务域的登录态一起带上。
 * 静默重登接上之后，统一认证的通行凭据随每个教务请求明文发出。
 * 测试数据全是假的
 */
class CookieManagerTest {

    private val casLogin = "https://ids.chd.edu.cn/authserver/login".toHttpUrl()
    private val eamsHome = "http://bkjw.chd.edu.cn/eams/home.action".toHttpUrl()
    private val tronClass = "https://tronclass.example.com/".toHttpUrl()

    private fun cookie(name: String, value: String, host: String): Cookie =
        Cookie.Builder().name(name).value(value).hostOnlyDomain(host).path("/").build()

    private fun managerWithBothDomains(): CookieManager = CookieManager().apply {
        saveFromResponse(casLogin, listOf(cookie("CASTGC", "FAKE_TGC_1", "ids.chd.edu.cn"), cookie("route", "FAKE_ROUTE_1", "ids.chd.edu.cn")))
        saveFromResponse(eamsHome, listOf(cookie("JSESSIONID", "FAKE_EAMS_SESSION_1", "bkjw.chd.edu.cn")))
    }

    private fun List<Cookie>.names() = map { it.name }

    @Test
    fun `the unified login cookies never travel to the academic system`() {
        val manager = managerWithBothDomains()

        val sent = manager.loadForRequest(eamsHome)

        assertEquals(listOf("JSESSIONID"), sent.names())
    }

    @Test
    fun `the academic system cookies never travel to the unified login`() {
        val manager = managerWithBothDomains()

        val sent = manager.loadForRequest(casLogin)

        assertEquals(listOf("CASTGC", "route"), sent.names())
    }

    @Test
    fun `each host keeps its own cookie of the same name`() {
        val manager = CookieManager().apply {
            saveFromResponse(casLogin, listOf(cookie("JSESSIONID", "FAKE_CAS_SESSION", "ids.chd.edu.cn")))
            saveFromResponse(eamsHome, listOf(cookie("JSESSIONID", "FAKE_EAMS_SESSION", "bkjw.chd.edu.cn")))
        }

        assertEquals(listOf("FAKE_EAMS_SESSION"), manager.loadForRequest(eamsHome).map { it.value })
        assertEquals(listOf("FAKE_CAS_SESSION"), manager.loadForRequest(casLogin).map { it.value })
    }

    @Test
    fun `v179 a deletion cookie removes the stored one instead of being kept`() {
        val manager = managerWithBothDomains()
        // 服务器让删掉这条：有效期已经过去
        val deletion = Cookie.Builder().name("CASTGC").value("").hostOnlyDomain("ids.chd.edu.cn").path("/")
            .expiresAt(System.currentTimeMillis() - 60_000).build()

        manager.saveFromResponse(casLogin, listOf(deletion))

        assertEquals(listOf("route"), manager.loadForRequest(casLogin).names())
        assertEquals(listOf("route"), manager.getCookiesForHost("ids.chd.edu.cn").names())
        // 统一认证域里不再有通行凭据（教务域自己的会话登录态不受影响）
        assertFalse(manager.getCookiesForHost("ids.chd.edu.cn").names().any { it.contains("TGC") })
    }

    @Test
    fun `v179 a cookie that expires while stored is no longer sent`() {
        val manager = managerWithBothDomains()
        val soon = Cookie.Builder().name("short").value("FAKE_SHORT_1").hostOnlyDomain("ids.chd.edu.cn").path("/")
            .expiresAt(System.currentTimeMillis() + 400).build()
        manager.saveFromResponse(casLogin, listOf(soon))
        assertEquals(listOf("CASTGC", "route", "short"), manager.loadForRequest(casLogin).names())

        Thread.sleep(600)

        assertEquals(listOf("CASTGC", "route"), manager.loadForRequest(casLogin).names())
    }

    @Test
    fun `a host with no cookies of its own sends nothing`() {
        val manager = managerWithBothDomains()

        assertEquals(0, manager.loadForRequest(tronClass).size)
    }

    @Test
    fun `a new value replaces the old one of the same name on the same host`() {
        val manager = CookieManager()
        manager.saveFromResponse(eamsHome, listOf(cookie("JSESSIONID", "FAKE_OLD", "bkjw.chd.edu.cn")))

        manager.saveFromResponse(eamsHome, listOf(cookie("JSESSIONID", "FAKE_NEW", "bkjw.chd.edu.cn")))

        assertEquals(listOf("FAKE_NEW"), manager.loadForRequest(eamsHome).map { it.value })
    }
}
