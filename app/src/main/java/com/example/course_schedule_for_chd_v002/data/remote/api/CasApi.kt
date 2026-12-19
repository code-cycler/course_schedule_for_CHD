package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.data.remote.dto.CasLoginPage
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * [v162] 登录结果六类（构建层接口规格）。
 * 类型本身就是全部信息：不带页面、响应或登录态的任何内容。
 */
sealed class CasLoginOutcome {
    /** 跟随后落在教务域 */
    object Success : CasLoginOutcome() {
        override fun toString() = "Success"
    }

    /** 仍停在登录页，且页面有错误提示元素 */
    object WrongPassword : CasLoginOutcome() {
        override fun toString() = "WrongPassword"
    }

    /** 登录页出现验证码标记，或预判接口说需要 */
    object CaptchaRequired : CasLoginOutcome() {
        override fun toString() = "CaptchaRequired"
    }

    /** 解析不到隐藏字段或盐 */
    object PageChanged : CasLoginOutcome() {
        override fun toString() = "PageChanged"
    }

    /** 超时、域名解析失败等输入输出异常 */
    object Network : CasLoginOutcome() {
        override fun toString() = "Network"
    }

    /** 其它 */
    object Unknown : CasLoginOutcome() {
        override fun toString() = "Unknown"
    }
}

/** 登录页改版：解析不到隐藏字段或盐，或预判接口返回了读不懂的内容。文案固定，不带页面内容 */
class CasPageChangedException : Exception(MESSAGE) {
    companion object {
        const val MESSAGE = "登录页改版"
    }
}

/** 统一认证返回了非正常的状态码。只带状态码，不带响应内容 */
class CasHttpStatusException(val code: Int) : Exception("HTTP $code")

/**
 * 取登录页时直接被带到了教务域：统一认证那边的登录态还有效，不用再提交账号密码。
 * 比如刚登录成功过一次，随后重试。文案固定
 */
class CasAlreadySignedInException : Exception(MESSAGE) {
    companion object {
        const val MESSAGE = "统一认证已登录"
    }
}

/** 把取登录页、预判这两步的失败原因归入六类 */
internal fun Throwable.toCasOutcome(): CasLoginOutcome = when (this) {
    is CasPageChangedException -> CasLoginOutcome.PageChanged
    is IOException -> CasLoginOutcome.Network
    else -> CasLoginOutcome.Unknown
}

/**
 * CAS 统一认证 API（[v162] 改造：补密码加密、验证码预判、失败分类；构建层 S1 乙与接口规格）
 *
 * 三个步骤：
 * 1. 取登录页，解析隐藏字段与加密盐（[getLoginPage]）
 * 2. 预判要不要验证码（[checkNeedCaptcha]）
 * 3. 提交登录表单，结果分六类（[login]）。密码由调用方先用 [CasPasswordEncryptor] 加密
 *
 * 日志红线（契约层 §2.1）：日志只写每一步的结果分类与耗时。
 * 不写账号、密码、登录态、登录页与响应的原文。
 *
 * @param client OkHttp 客户端。生产环境传静默重登专用的那个：不带记请求体的日志拦截器
 * @param baseUrl 统一认证的根地址（测试时注入别的地址）
 * @param logger 日志器，可注入，金丝雀单测用
 * @param clock 计时器，可注入
 */
class CasApi(
    private val client: OkHttpClient,
    private val baseUrl: String = CAS_BASE_URL_DEFAULT,
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
    private val clock: () -> Long = System::nanoTime
) {

    companion object {
        private const val TAG = "CasApi"
        private const val CAS_BASE_URL_DEFAULT = "https://ids.chd.edu.cn/authserver"
        private const val LOGIN_PATH = "/login"
        private const val CHECK_CAPTCHA_PATH = "/checkNeedCaptcha.htl"
        private const val DEFAULT_EVENT_ID = "submit"

        /**
         * 登录页的验证码标记：内嵌脚本里由服务端渲染的变量 needCaptcha 为真。
         * 公开登录页未登录时是空串（2026-12-19 只读核实）。只认变量声明，不认脚本代码里的赋值
         */
        private val NEED_CAPTCHA_REGEX = Regex("""\bvar\s+needCaptcha\s*=\s*"?true"?\s*;""")

        /**
         * 登录页的错误提示元素。它们平时都在、但没有文字，出错时才由服务端填入。
         * 标识取自公开登录页（2026-12-19 只读核实）；真实的失败页还没见过，真机验证时核对
         */
        private val ERROR_TIP_SELECTORS = listOf(
            "#showErrorTip", "#pwdErrorTip", "#nameErrorTip",
            "#formErrorTip", "#captchaErrorTip", "#dynamicErrorTip"
        )

        /** 预判接口的返回形如 {"isNeed":false}。项目里没有 JSON 库，形状又固定，所以用正则读 */
        private val IS_NEED_REGEX = Regex(""""isNeed"\s*:\s*(true|false)""")
    }

    /**
     * 取登录页并解析隐藏字段与加密盐
     * @param serviceUrl 登录成功后要去的教务地址
     * @return 成功：隐藏字段与盐。缺 `execution` 或盐 → 失败，原因是 [CasPageChangedException]；
     *         统一认证的登录态还有效、被直接带到教务域 → 失败，原因是 [CasAlreadySignedInException]；
     *         网络异常 → 失败，原因是输入输出异常；其它（如非正常状态码）→ [CasHttpStatusException]
     */
    suspend fun getLoginPage(serviceUrl: String): Result<CasLoginPage> = withContext(Dispatchers.IO) {
        val started = clock()
        val result = try {
            val request = Request.Builder().url(loginUrl(serviceUrl)).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw CasHttpStatusException(response.code)
                // 带着还有效的统一认证登录态来取登录页，会被直接带到教务域，拿不到登录表单
                if (response.request.url.host == serviceUrl.toHttpUrl().host) throw CasAlreadySignedInException()
                val html = response.body?.string().orEmpty()
                Result.success(parseLoginPage(html) ?: throw CasPageChangedException())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        logger("取登录页：${result.fold({ "成功" }, { it.toLogName() })}，耗时 ${elapsedMs(started)} 毫秒")
        result
    }

    /** 取登录页这一步的日志用名：已登录单独记，其余按六类归 */
    private fun Throwable.toLogName(): String =
        if (this is CasAlreadySignedInException) "已登录" else toCasOutcome().toString()

    /**
     * 预判这个学号现在要不要验证码。只传学号
     * @return 是否需要验证码。网络异常 → 失败，原因是输入输出异常；
     *         返回读不懂 → 失败，原因是 [CasPageChangedException]；其它 → [CasHttpStatusException]
     */
    suspend fun checkNeedCaptcha(username: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val started = clock()
        val result = try {
            val url = (baseUrl.trimEnd('/') + CHECK_CAPTCHA_PATH).toHttpUrl().newBuilder()
                .addQueryParameter("username", username)
                .build()
            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw CasHttpStatusException(response.code)
                val body = response.body?.string().orEmpty()
                Result.success(parseIsNeed(body) ?: throw CasPageChangedException())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        logger(
            "预判验证码：${result.fold({ if (it) "需要" else "不需要" }, { it.toCasOutcome() })}，" +
                "耗时 ${elapsedMs(started)} 毫秒"
        )
        result
    }

    /**
     * 提交登录表单
     * @param username 学号
     * @param encryptedPassword 已加密的密码（[CasPasswordEncryptor.encrypt] 的输出）
     * @param page 取登录页拿到的隐藏字段与盐
     * @param serviceUrl 登录成功后要去的教务地址
     * @return 六类结果之一。跟随后落在教务域算成功；仍停在登录页就按页面分类
     */
    suspend fun login(
        username: String,
        encryptedPassword: String,
        page: CasLoginPage,
        serviceUrl: String
    ): CasLoginOutcome = withContext(Dispatchers.IO) {
        val started = clock()
        val outcome = try {
            val formBody = FormBody.Builder()
                .add("username", username)
                .add("password", encryptedPassword)
                .add("lt", page.lt.orEmpty())
                .add("execution", page.execution)
                .add("_eventId", page.eventId)
                .add("cllt", page.cllt)
                .add("dllt", page.dllt)
                .add("rmShown", page.rmShown)
                .build()
            val request = Request.Builder().url(loginUrl(serviceUrl)).post(formBody).build()
            client.newCall(request).execute().use { response ->
                val finalUrl = response.request.url
                when {
                    // 跟随后落在教务域
                    finalUrl.host == serviceUrl.toHttpUrl().host -> CasLoginOutcome.Success
                    // 仍停在登录页：按页面上的标记分类
                    isOnLoginPage(finalUrl) -> classifyLoginPage(response.body?.string().orEmpty())
                    else -> CasLoginOutcome.Unknown
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.toCasOutcome()
        }
        logger("提交登录：结果=$outcome，耗时 ${elapsedMs(started)} 毫秒")
        outcome
    }

    private fun loginUrl(serviceUrl: String): HttpUrl =
        (baseUrl.trimEnd('/') + LOGIN_PATH).toHttpUrl().newBuilder()
            .addQueryParameter("service", serviceUrl)
            .build()

    /** 是不是停在统一认证的登录页上：主机与路径都对得上才算 */
    private fun isOnLoginPage(url: HttpUrl): Boolean = runCatching {
        val base = baseUrl.trimEnd('/').toHttpUrl()
        url.host == base.host && url.encodedPath.startsWith(base.encodedPath + LOGIN_PATH)
    }.getOrDefault(false)

    private fun elapsedMs(started: Long): Long = (clock() - started) / 1_000_000

    /**
     * 解析登录页：隐藏字段与盐只从含加密盐的那个表单里取。
     * 页面上还有别的登录表单（比如通行密钥登录），它们的取值不能混进来
     * @return 缺 `execution` 或盐时返回空
     */
    internal fun parseLoginPage(html: String): CasLoginPage? {
        val doc = Jsoup.parse(html)
        val saltInput = doc.select("input#pwdEncryptSalt").first() ?: return null
        val salt = saltInput.attr("value").trim()
        if (salt.isEmpty()) return null
        // 加密盐所在的表单；它不在任何表单里时才看全页
        val scope: Element = saltInput.parents().firstOrNull { it.tagName() == "form" } ?: doc

        fun hidden(name: String): String =
            scope.select("input[name=$name]").firstOrNull { it.hasAttr("value") }?.attr("value")?.trim().orEmpty()

        val execution = hidden("execution")
        if (execution.isEmpty()) return null
        return CasLoginPage(
            lt = hidden("lt").ifEmpty { null },
            execution = execution,
            eventId = hidden("_eventId").ifEmpty { DEFAULT_EVENT_ID },
            cllt = hidden("cllt"),
            dllt = hidden("dllt"),
            rmShown = hidden("rmShown"),
            salt = salt,
            needCaptcha = NEED_CAPTCHA_REGEX.containsMatchIn(html)
        )
    }

    /**
     * 仍停在登录页时的失败分类：先看验证码标记，再看错误提示有没有文字
     */
    internal fun classifyLoginPage(html: String): CasLoginOutcome {
        if (NEED_CAPTCHA_REGEX.containsMatchIn(html)) return CasLoginOutcome.CaptchaRequired
        val doc = Jsoup.parse(html)
        val hasErrorText = ERROR_TIP_SELECTORS.any { selector ->
            doc.select(selector).any { it.text().isNotBlank() }
        }
        return if (hasErrorText) CasLoginOutcome.WrongPassword else CasLoginOutcome.Unknown
    }

    /** 读预判接口的返回。读不懂返回空 */
    internal fun parseIsNeed(body: String): Boolean? =
        IS_NEED_REGEX.find(body)?.groupValues?.get(1)?.toBooleanStrictOrNull()
}
