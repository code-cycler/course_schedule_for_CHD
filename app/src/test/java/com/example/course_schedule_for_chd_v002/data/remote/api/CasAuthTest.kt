package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.data.remote.client.CookieManager
import com.example.course_schedule_for_chd_v002.data.remote.dto.CasLoginPage
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * 登录客户端单元测试（[v162] 按新实现重写；构建层 S1 乙）
 *
 * 用假服务器编排：登录页、预判、成功跳转、密码错误、要验证码、页面改版、网络不通。
 * 统一认证与教务两个域名都用真名，靠自定义域名解析把请求引到本机的假服务器。
 * 这样生产代码比对的还是真实域名，测试也一个包都不会发到真服务器。
 * 测试数据全是假的。
 */
class CasAuthTest {

    private companion object {
        const val CAS_HOST = "ids.chd.edu.cn"
        const val EAMS_HOST = "bkjw.chd.edu.cn"

        const val USERNAME = "FAKE_STUDENT_0001"
        const val ENCRYPTED = "FAKE_ENCRYPTED_PASSWORD_XYZ"
        const val SALT = "ABCDEFGHJKMNPQRS"
        const val PHONE_SALT = "SRQPNMKJHGFEDCBA"
        const val EXECUTION = "e1s1FAKE"
        const val PHONE_EXECUTION = "e2s2PHONE"
        const val LT = "LT-FAKE"
        const val LOGIN_STATE = "FAKE_COOKIE_VALUE"
        const val PASSWORD_LOGIN = "userNameLogin"

        // 真实失败页上的两句提示（2026-12-19 用不存在的假账号测得；[v163]）
        const val WRONG_PASSWORD_TEXT = "该账号非常用账号或用户名密码有误"
        const val CAPTCHA_ERROR_TEXT = "验证码错误"
    }

    private lateinit var mockServer: MockWebServer
    private lateinit var cookieManager: CookieManager
    private lateinit var client: OkHttpClient
    private lateinit var logs: MutableList<String>
    private lateinit var casApi: CasApi
    private lateinit var baseUrl: String
    private lateinit var serviceUrl: String

    @Before
    fun setup() {
        val loopback = InetAddress.getByName("127.0.0.1")
        mockServer = MockWebServer()
        mockServer.start(loopback, 0)
        val port = mockServer.url("").port
        cookieManager = CookieManager()
        // 任何域名都解析到假服务器
        client = OkHttpClient.Builder()
            .cookieJar(cookieManager)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = listOf(loopback)
            })
            // 明确不走代理：本机若开着系统代理，真域名的请求会被引到代理上，出不到假服务器也回不来
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
        logs = mutableListOf()
        baseUrl = "http://$CAS_HOST:$port/authserver"
        casApi = CasApi(client = client, baseUrl = baseUrl, logger = { logs += it }, clock = { 0L })
        serviceUrl = "http://$EAMS_HOST:$port/eams/home.action"
    }

    @After
    fun teardown() {
        mockServer.shutdown()
    }

    // ================ 工具 ================

    /**
     * 仿公开登录页的结构（[v163] 按真页面重排）：依次是通行密钥、手机验证码、账号密码、扫码四个登录表单。
     * 手机验证码表单排在账号密码表单前面，也带一份盐，取错了就会提交成别的登录方式。
     * 各表单的执行标识与盐互不相同，取错立刻能看出来。
     * 最后是平时没文字的错误提示元素（真实失败页的文字同时填在前两个里），和一段内嵌脚本
     */
    private fun loginPageHtml(
        execution: String? = EXECUTION,
        salt: String? = SALT,
        lt: String? = LT,
        cllt: String? = PASSWORD_LOGIN,
        needCaptcha: String = "\"\"",
        errorTip: String = "",
        extraScript: String = "",
        passwordBoxName: String? = "passwordText",
        rmShown: String? = null
    ): String = buildString {
        append("<html><body>")
        append("""<form method="post" id="loginFromId" action="/authserver/login">""")
        append("""<input type="hidden" name="_eventId" value="submit"/>""")
        append("""<input type="hidden" name="cllt" value="fidoLogin"/>""")
        append("""<input type="hidden" name="dllt" value="generalLogin"/>""")
        append("""<input type="hidden" name="lt" value=""/>""")
        append("""<input type="hidden" name="execution" value="FIDO_EXECUTION"/></form>""")
        append("""<form method="post" id="phoneFromId" action="/authserver/login">""")
        append("""<input type="text" name="username" id="username"/>""")
        append("""<input type="text" name="captcha" id="captcha"/>""")
        append("""<input type="hidden" name="_eventId" value="submit"/>""")
        append("""<input type="hidden" name="cllt" value="dynamicLogin"/>""")
        append("""<input type="hidden" name="dllt" value="generalLogin"/>""")
        append("""<input type="hidden" name="lt" value=""/>""")
        append("""<input type="hidden" id="pwdEncryptSalt" value="$PHONE_SALT"/>""")
        append("""<input type="hidden" name="execution" value="$PHONE_EXECUTION"/></form>""")
        append("""<form method="post" id="pwdFromId" action="/authserver/login">""")
        append("""<input type="text" name="username" id="username"/>""")
        if (passwordBoxName != null) {
            append("""<input type="password" name="$passwordBoxName" id="password" maxlength="32"/>""")
        }
        append("""<input type="hidden" name="password" id="saltPassword"/>""")
        append("""<input type="text" name="captcha" id="captcha" maxlength="10"/>""")
        append("""<input type="hidden" name="_eventId" value="submit"/>""")
        if (cllt != null) append("""<input type="hidden" name="cllt" value="$cllt"/>""")
        append("""<input type="hidden" name="dllt" value="generalLogin"/>""")
        if (lt != null) append("""<input type="hidden" name="lt" value="$lt"/>""")
        if (salt != null) append("""<input type="hidden" id="pwdEncryptSalt" value="$salt"/>""")
        if (execution != null) append("""<input type="hidden" name="execution" value="$execution"/>""")
        if (rmShown != null) append("""<input type="hidden" name="rmShown" value="$rmShown"/>""")
        append("</form>")
        append("""<form method="post" id="qrLoginForm" action="/authserver/login">""")
        append("""<input type="hidden" name="lt" value=""/>""")
        append("""<input type="hidden" name="uuid" value=""/>""")
        append("""<input type="hidden" name="cllt" value="qrLogin"/>""")
        append("""<input type="hidden" name="dllt" value="generalLogin"/>""")
        append("""<input type="hidden" name="execution" value="QR_EXECUTION"/>""")
        append("""<input type="hidden" name="_eventId" value="submit"/>""")
        append("""<input type="hidden" name="rmShown" value="QR_RM_SHOWN"/></form>""")
        append("""<span id="showErrorTip">$errorTip</span>""")
        append("""<div id="formErrorTip" class="form-errorTip">$errorTip&nbsp;</div>""")
        append("""<div id="pwdErrorTip" class="item-error-tip"></div>""")
        append("""<div id="nameErrorTip" class="item-error-tip"></div>""")
        append("""<div id="captchaErrorTip" class="item-error-tip"></div>""")
        append("""<div id="dynamicErrorTip" class="item-error-tip"></div>""")
        append("<script>var captchaSwitch = \"2\"; var needCaptcha = $needCaptcha; $extraScript</script>")
        append("</body></html>")
    }

    private fun page(needCaptcha: Boolean = false, rmShown: String? = null) = CasLoginPage(
        lt = LT,
        execution = EXECUTION,
        eventId = "submit",
        cllt = PASSWORD_LOGIN,
        dllt = "generalLogin",
        rmShown = rmShown,
        salt = SALT,
        needCaptcha = needCaptcha
    )

    /** 排一次失败登录：提交后停在登录页（真实失败页的状态码是 401），页面带着给定的提示 */
    private fun enqueueFailedLogin(errorTip: String) {
        mockServer.enqueue(MockResponse().setResponseCode(401).setBody(loginPageHtml(errorTip = errorTip)))
    }

    /** 排一次成功登录：提交后跳到教务域 */
    private fun enqueueSuccessfulLogin() {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "$serviceUrl?ticket=ST-FAKE")
                .setHeader("Set-Cookie", "CASTGC=$LOGIN_STATE; Path=/")
        )
        mockServer.enqueue(MockResponse().setBody("<html>eams home</html>"))
    }

    /** 把请求体里的表单读成键值对 */
    private fun formOf(request: RecordedRequest): Map<String, String> =
        request.body.readUtf8().split("&").associate { pair ->
            val eq = pair.indexOf('=')
            URLDecoder.decode(pair.substring(0, eq), "UTF-8") to
                URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
        }

    private fun urlOf(request: RecordedRequest): okhttp3.HttpUrl =
        "http://query.invalid${request.path!!}".toHttpUrl()

    /** 取下一条收到的请求。等不到就让用例失败，而不是一直挂着 */
    private fun takeRequest(): RecordedRequest {
        val recorded = mockServer.takeRequest(5, TimeUnit.SECONDS)
        assertNotNull("假服务器没有收到预期的请求", recorded)
        return recorded!!
    }

    /** 一个没人监听的端口：连上去会被拒绝 */
    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    private fun assertNoSecretsInLogs() {
        assertTrue("日志不应为空", logs.isNotEmpty())
        val forbidden = listOf(
            USERNAME, ENCRYPTED, SALT, PHONE_SALT, EXECUTION, PHONE_EXECUTION, LT, LOGIN_STATE,
            PASSWORD_LOGIN, WRONG_PASSWORD_TEXT, CAPTCHA_ERROR_TEXT, "ST-FAKE"
        )
        logs.forEach { line ->
            forbidden.forEach { secret ->
                assertFalse("日志里出现了不该出现的内容", line.contains(secret))
            }
        }
    }

    // ================ 取登录页 ================

    @Test
    fun `getLoginPage reads hidden fields and salt from the password form even though the phone form comes first`() = runTest {
        mockServer.enqueue(MockResponse().setBody(loginPageHtml()))

        val page = casApi.getLoginPage(serviceUrl).getOrThrow()

        // 取的是密码登录表单里的值。手机验证码表单排在前面、也带盐，它的值一个都不能来
        assertEquals(EXECUTION, page.execution)
        assertEquals("submit", page.eventId)
        assertEquals(PASSWORD_LOGIN, page.cllt)
        assertEquals("generalLogin", page.dllt)
        assertEquals(LT, page.lt)
        assertNull(page.rmShown)
        assertEquals(SALT, page.salt)
        assertFalse(page.needCaptcha)

        val recorded = takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/authserver/login", urlOf(recorded).encodedPath)
        assertEquals(setOf("service"), urlOf(recorded).queryParameterNames)
        assertEquals(serviceUrl, urlOf(recorded).queryParameter("service"))
        assertEquals(1, mockServer.requestCount)
    }

    @Test
    fun `getLoginPage keeps lt null when the password form has no lt`() = runTest {
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(lt = null)))

        val page = casApi.getLoginPage(serviceUrl).getOrThrow()

        // 密码表单里没有令牌就是空；不能拿别的表单的
        assertNull(page.lt)
    }

    @Test
    fun `getLoginPage reports PageChanged when the password form declares another login type or none`() = runTest {
        // [v163] 真机实录的病根：取到了手机验证码表单，登录方式成了 dynamicLogin。
        // 现在登录方式不是「账号密码」就宁可判改版，也不提交
        for (cllt in listOf<String?>(null, "dynamicLogin", "qrLogin")) {
            mockServer.enqueue(MockResponse().setBody(loginPageHtml(cllt = cllt)))

            val error = casApi.getLoginPage(serviceUrl).exceptionOrNull()

            assertTrue("登录方式=$cllt 时应判登录页改版", error is CasPageChangedException)
        }
    }

    @Test
    fun `getLoginPage reports PageChanged when no form has both a password box and a salt`() = runTest {
        // 可见密码框改了名：认不出密码登录表单
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(passwordBoxName = null)))
        assertTrue(casApi.getLoginPage(serviceUrl).exceptionOrNull() is CasPageChangedException)

        // 密码表单里没有盐，只有手机验证码表单带盐：不能拿它的盐来用
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(salt = null)))
        assertTrue(casApi.getLoginPage(serviceUrl).exceptionOrNull() is CasPageChangedException)
    }

    @Test
    fun `getLoginPage takes rmShown only from the password form`() = runTest {
        // 扫码表单里有一项 rmShown，密码表单里没有：不取
        mockServer.enqueue(MockResponse().setBody(loginPageHtml()))
        assertNull(casApi.getLoginPage(serviceUrl).getOrThrow().rmShown)

        // 密码表单里有了才取
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(rmShown = "1")))
        assertEquals("1", casApi.getLoginPage(serviceUrl).getOrThrow().rmShown)
    }

    @Test
    fun `getLoginPage reports PageChanged when execution is missing`() = runTest {
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(execution = null)))

        val error = casApi.getLoginPage(serviceUrl).exceptionOrNull()

        assertTrue(error is CasPageChangedException)
        assertEquals(CasLoginOutcome.PageChanged, error!!.toCasOutcome())
        assertEquals(CasPageChangedException.MESSAGE, error.message)
    }

    @Test
    fun `getLoginPage reports PageChanged when salt is missing`() = runTest {
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(salt = null)))

        val error = casApi.getLoginPage(serviceUrl).exceptionOrNull()

        assertTrue(error is CasPageChangedException)
    }

    @Test
    fun `getLoginPage reports Unknown on an unexpected status code without the response body`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(500).setBody("<html>FAKE_SERVER_ERROR_TEXT</html>"))

        val error = casApi.getLoginPage(serviceUrl).exceptionOrNull()

        assertTrue(error is CasHttpStatusException)
        assertEquals(500, (error as CasHttpStatusException).code)
        assertEquals(CasLoginOutcome.Unknown, error.toCasOutcome())
        assertFalse(error.message!!.contains("FAKE_SERVER_ERROR_TEXT"))
    }

    @Test
    fun `getLoginPage reports Network when the server is unreachable`() = runTest {
        val dead = CasApi(
            client = client,
            baseUrl = "http://$CAS_HOST:${closedPort()}/authserver",
            logger = { logs += it }
        )

        val error = dead.getLoginPage(serviceUrl).exceptionOrNull()

        assertEquals(CasLoginOutcome.Network, error!!.toCasOutcome())
    }

    @Test
    fun `getLoginPage flags the captcha marker only when the page variable is set to true`() = runTest {
        val marked = CasApi(client = client, logger = {})
        assertTrue(marked.parseLoginPage(loginPageHtml(needCaptcha = "true"))!!.needCaptcha)
        assertTrue(marked.parseLoginPage(loginPageHtml(needCaptcha = "\"true\""))!!.needCaptcha)
        assertFalse(marked.parseLoginPage(loginPageHtml())!!.needCaptcha)
        // 脚本代码里的赋值不算
        assertFalse(
            marked.parseLoginPage(
                loginPageHtml(extraScript = "function reloadCaptcha(isNeed) { needCaptcha = isNeed; }")
            )!!.needCaptcha
        )
    }

    @Test
    fun `getLoginPage reports already signed in when CAS sends the request straight to the eams domain`() = runTest {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", serviceUrl)
        )
        mockServer.enqueue(MockResponse().setBody("<html>eams home</html>"))

        val error = casApi.getLoginPage(serviceUrl).exceptionOrNull()

        // 这是「已经登录」，不能混成「登录页改版」
        assertTrue(error is CasAlreadySignedInException)
        assertFalse(error is CasPageChangedException)
        assertEquals(CasAlreadySignedInException.MESSAGE, error!!.message)
        assertEquals(2, mockServer.requestCount)
    }

    // ================ 预判验证码 ================

    @Test
    fun `checkNeedCaptcha reads isNeed and sends only the username`() = runTest {
        mockServer.enqueue(MockResponse().setBody("""{"isNeed":true}"""))

        assertTrue(casApi.checkNeedCaptcha(USERNAME).getOrThrow())

        val recorded = takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/authserver/checkNeedCaptcha.htl", urlOf(recorded).encodedPath)
        assertEquals(setOf("username"), urlOf(recorded).queryParameterNames)
        assertEquals(USERNAME, urlOf(recorded).queryParameter("username"))
    }

    @Test
    fun `checkNeedCaptcha reads false`() = runTest {
        mockServer.enqueue(MockResponse().setBody("""{"isNeed":false,"other":1}"""))

        assertFalse(casApi.checkNeedCaptcha(USERNAME).getOrThrow())
    }

    @Test
    fun `checkNeedCaptcha reports PageChanged when the response cannot be read`() = runTest {
        mockServer.enqueue(MockResponse().setBody("""{"somethingElse":true}"""))

        val error = casApi.checkNeedCaptcha(USERNAME).exceptionOrNull()

        assertTrue(error is CasPageChangedException)
    }

    @Test
    fun `checkNeedCaptcha reports Unknown on an unexpected status code`() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(403))

        assertEquals(CasLoginOutcome.Unknown, casApi.checkNeedCaptcha(USERNAME).exceptionOrNull()!!.toCasOutcome())
    }

    @Test
    fun `checkNeedCaptcha reports Network when the server is unreachable`() = runTest {
        val dead = CasApi(
            client = client,
            baseUrl = "http://$CAS_HOST:${closedPort()}/authserver",
            logger = { logs += it }
        )

        assertEquals(CasLoginOutcome.Network, dead.checkNeedCaptcha(USERNAME).exceptionOrNull()!!.toCasOutcome())
    }

    // ================ 提交登录 ================

    @Test
    fun `login succeeds when the redirect lands on the eams domain`() = runTest {
        enqueueSuccessfulLogin()

        assertEquals(CasLoginOutcome.Success, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))

        // 提交一次，跟到教务一次，都落在假服务器上
        assertEquals(2, mockServer.requestCount)
        // 新登录态落在应用现有的登录态存储里
        assertTrue(cookieManager.hasSessionCookie())
    }

    @Test
    fun `login submits exactly the fields a browser sends for the password form`() = runTest {
        enqueueSuccessfulLogin()

        casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl)

        val post = takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/authserver/login", urlOf(post).encodedPath)
        assertEquals(serviceUrl, urlOf(post).queryParameter("service"))
        // 照浏览器提交密码表单的样子：带一个空的验证码框，不带密码表单里没有的 rmShown
        assertEquals(
            mapOf(
                "username" to USERNAME,
                "password" to ENCRYPTED,
                "captcha" to "",
                "_eventId" to "submit",
                "cllt" to PASSWORD_LOGIN,
                "dllt" to "generalLogin",
                "lt" to LT,
                "execution" to EXECUTION
            ),
            formOf(post)
        )
        // 跟过去的第二条是教务域上的 GET
        val followUp = takeRequest()
        assertEquals("GET", followUp.method)
        assertEquals("/eams/home.action", urlOf(followUp).encodedPath)
        assertEquals("ST-FAKE", urlOf(followUp).queryParameter("ticket"))
        assertEquals(2, mockServer.requestCount)
    }

    @Test
    fun `login sends rmShown only when the password form has it`() = runTest {
        enqueueSuccessfulLogin()

        casApi.login(USERNAME, ENCRYPTED, page(rmShown = "1"), serviceUrl)

        assertEquals("1", formOf(takeRequest())["rmShown"])
    }

    @Test
    fun `login reports WrongPassword when the login page shows an error tip with text`() = runTest {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "$baseUrl/login?service=$serviceUrl")
        )
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(errorTip = WRONG_PASSWORD_TEXT)))

        assertEquals(CasLoginOutcome.WrongPassword, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
        assertEquals(2, mockServer.requestCount)
    }

    @Test
    fun `login reports WrongPassword on the real failure page shape`() = runTest {
        // [v163] 真实失败页：状态码 401，停在登录页，两个提示元素里是同一句账号或密码有误
        enqueueFailedLogin(WRONG_PASSWORD_TEXT)

        assertEquals(CasLoginOutcome.WrongPassword, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
        assertEquals(1, mockServer.requestCount)
    }

    @Test
    fun `login reports CaptchaRequired when the error tip is about the captcha`() = runTest {
        // 验证码不对时服务器回的也是 401 加登录页，只有文字不同。这种错改密码没有用，不能报成密码错误
        enqueueFailedLogin(CAPTCHA_ERROR_TEXT)

        assertEquals(CasLoginOutcome.CaptchaRequired, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
    }

    @Test
    fun `login reports CaptchaRequired when the page carries the captcha marker even with an error tip`() = runTest {
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(needCaptcha = "true", errorTip = WRONG_PASSWORD_TEXT)))

        assertEquals(CasLoginOutcome.CaptchaRequired, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
    }

    @Test
    fun `login reports Unknown when the page has tip elements but no text and no marker`() = runTest {
        mockServer.enqueue(MockResponse().setBody(loginPageHtml()))

        assertEquals(CasLoginOutcome.Unknown, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
    }

    @Test
    fun `login reports Unknown when it lands on some other host even if the page looks like an error`() = runTest {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "http://other.invalid:${mockServer.url("").port}/somewhere")
        )
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(errorTip = WRONG_PASSWORD_TEXT)))

        assertEquals(CasLoginOutcome.Unknown, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
    }

    @Test
    fun `login reports Network when the server is unreachable`() = runTest {
        val dead = CasApi(
            client = client,
            baseUrl = "http://$CAS_HOST:${closedPort()}/authserver",
            logger = { logs += it }
        )

        assertEquals(CasLoginOutcome.Network, dead.login(USERNAME, ENCRYPTED, page(), serviceUrl))
    }

    // ================ 日志红线（金丝雀） ================

    @Test
    fun `logs never contain the account the password the page or the login state`() = runTest {
        // 第一轮：取登录页、预判、提交后密码错误
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(errorTip = "")))
        mockServer.enqueue(MockResponse().setBody("""{"isNeed":false}"""))
        mockServer.enqueue(MockResponse().setBody(loginPageHtml(errorTip = WRONG_PASSWORD_TEXT)))
        // 第二轮：取登录页、预判、提交后成功落到教务域
        mockServer.enqueue(MockResponse().setBody(loginPageHtml()))
        mockServer.enqueue(MockResponse().setBody("""{"isNeed":true}"""))
        enqueueSuccessfulLogin()

        casApi.getLoginPage(serviceUrl).getOrThrow()
        casApi.checkNeedCaptcha(USERNAME).getOrThrow()
        assertEquals(CasLoginOutcome.WrongPassword, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
        casApi.getLoginPage(serviceUrl).getOrThrow()
        assertTrue(casApi.checkNeedCaptcha(USERNAME).getOrThrow())
        assertEquals(CasLoginOutcome.Success, casApi.login(USERNAME, ENCRYPTED, page(), serviceUrl))
        // 第三轮：提交后验证码错误
        mockServer.enqueue(MockResponse().setResponseCode(401).setBody(loginPageHtml(errorTip = CAPTCHA_ERROR_TEXT)))
        assertEquals(CasLoginOutcome.CaptchaRequired, casApi.login(USERNAME, ENCRYPTED, page(rmShown = "1"), serviceUrl))

        assertNoSecretsInLogs()
    }

    @Test
    fun `page class never prints hidden fields or salt`() {
        val page = page()

        assertFalse(page.toString().contains(EXECUTION))
        assertFalse(page.toString().contains(SALT))
    }

    @Test
    fun `outcome mapping puts each failure in its class`() {
        assertEquals(CasLoginOutcome.PageChanged, CasPageChangedException().toCasOutcome())
        assertEquals(CasLoginOutcome.Network, java.io.IOException("timeout").toCasOutcome())
        assertEquals(CasLoginOutcome.Unknown, CasHttpStatusException(500).toCasOutcome())
        assertEquals(CasLoginOutcome.Unknown, IllegalStateException("x").toCasOutcome())
    }

    @Test
    fun `outcome names are plain class names for logs`() {
        assertEquals("Success", CasLoginOutcome.Success.toString())
        assertEquals("WrongPassword", CasLoginOutcome.WrongPassword.toString())
        assertEquals("CaptchaRequired", CasLoginOutcome.CaptchaRequired.toString())
        assertEquals("PageChanged", CasLoginOutcome.PageChanged.toString())
        assertEquals("Network", CasLoginOutcome.Network.toString())
        assertEquals("Unknown", CasLoginOutcome.Unknown.toString())
        // 日志里只会出现这些名字
        listOf(CasLoginOutcome.Success, CasLoginOutcome.WrongPassword).forEach { outcome ->
            assertFalse(outcome.toString().contains("CasLoginOutcome"))
        }
    }
}
