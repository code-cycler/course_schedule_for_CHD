package com.example.course_schedule_for_chd_v002.data.repository

import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.data.local.security.CredentialStore
import com.example.course_schedule_for_chd_v002.data.local.security.LoginStateWriteBack
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginFlow
import com.example.course_schedule_for_chd_v002.data.remote.api.CasLoginOutcome
import com.example.course_schedule_for_chd_v002.data.remote.api.EamsApi
import com.example.course_schedule_for_chd_v002.domain.repository.ReloginFailure
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** [v173] 挂起原因三种。线上写法与留痕的原因档相同 */
enum class SuspendReason(val wire: String) {
    CAPTCHA_REQUIRED("captcha_required"),
    WRONG_PASSWORD("wrong_password"),
    PAGE_CHANGED("page_changed");

    companion object {
        /** 从偏好里存的写法还原。认不出返回空 */
        fun fromWire(wire: String?): SuspendReason? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * [v173] 静默重登的结果六类（构建层接口规格）。
 * 类型本身就是全部信息：不带账号、密码、登录态、页面或响应的任何内容
 */
sealed class ReloginOutcome {
    /** 重登成功。[recent] 为真表示 60 秒内刚成功过，这次没发请求 */
    data class Success(val recent: Boolean) : ReloginOutcome()

    /** 开关关、没存密码或学号，或密码读不出来（读不出来时凭据存储已清密文并关开关） */
    object NotConfigured : ReloginOutcome()

    /** 挂起中。[reason] 为空表示存的原因认不出 */
    data class Suspended(val reason: SuspendReason?) : ReloginOutcome()

    /** 冷却中，带截止时刻（epoch 毫秒） */
    data class Cooling(val until: Long) : ReloginOutcome()

    /** 网络不通。已进入冷却 */
    object Network : ReloginOutcome()

    /** 未分类。已进入冷却 */
    object Unknown : ReloginOutcome()
}

/** 没重登成功的原因。重登成功返回空 */
internal fun ReloginOutcome.toFailure(): ReloginFailure? = when (this) {
    is ReloginOutcome.Success -> null
    ReloginOutcome.NotConfigured -> ReloginFailure.NOT_CONFIGURED
    is ReloginOutcome.Suspended -> when (reason) {
        SuspendReason.CAPTCHA_REQUIRED -> ReloginFailure.CAPTCHA_REQUIRED
        SuspendReason.WRONG_PASSWORD -> ReloginFailure.WRONG_PASSWORD
        SuspendReason.PAGE_CHANGED -> ReloginFailure.PAGE_CHANGED
        null -> ReloginFailure.SUSPENDED
    }
    is ReloginOutcome.Cooling -> ReloginFailure.COOLING
    ReloginOutcome.Network -> ReloginFailure.NETWORK
    ReloginOutcome.Unknown -> ReloginFailure.UNKNOWN
}

/**
 * [v173] 静默重登协调器（构建层 S3a；契约层 §2.1「触发、守卫与失败处置」）。
 *
 * 仓库层的取数入口收到「登录已过期」时调 [ensureLoggedIn]。它用存好的学号与密码重新登录统一认证
 * （流程复用 [CasLoginFlow]），成功后把新登录态回写进网页控件那份。
 *
 * 守卫的顺序：
 * 1. 挂起标记在，返回挂起并带原因。挂起最先看：判定密码错误时密码已清、开关已关，
 *    先看开关会让之后的过期只报「未配置」。先后由人在开工面板选定
 * 2. 开关关或没存密码，返回未配置，不发请求。这里只看密文在不在，不解密
 * 3. 冷却没到，返回冷却并带截止时刻
 * 4. 拿到锁之后再查一遍上面三样；然后看 60 秒内刚成功过没有，刚成功过直接返回成功
 *
 * 单飞：同一时间只放一个重登。后到的等锁，等到后沿用结果。
 * 每次调用最多登录一次，不自动重排。
 *
 * 失败处置：
 * - 要验证码、登录页改版：挂起
 * - 密码错误：清密码、开关置关、挂起
 * - 网络不通或未分类：冷却 15 分钟
 *
 * 登录成功后依次做三件事才返回：回写登录态、等 [RESEND_DELAY_MS]、访问一次课表入口页（[warmUpSession]）。
 * 第三件不能省：新会话不访问课表入口页，随后取学期列表是空的（2026-12-21 真机诊断）。
 *
 * 日志红线（契约层 §2.1）：只写结果分类、耗时与异常的类名。
 * 不写账号、密码、登录态、登录页与响应的原文。
 *
 * @param now 时钟，单测可换
 * @param logger 日志器，可注入，金丝雀单测用
 */
class SilentReloginCoordinator(
    private val loginFlow: CasLoginFlow,
    /** 只在登录成功后用来访问一次课表入口页（[EamsApi.warmUpSession]） */
    private val eamsApi: EamsApi,
    private val credentialStore: CredentialStore,
    private val preferences: UserPreferences,
    private val writeBack: LoginStateWriteBack,
    private val now: () -> Long = System::currentTimeMillis,
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) },
) {

    /** 重登与换票共用的一把锁 */
    private val mutex = Mutex()

    /** 最近一次登录成功的时刻（epoch 毫秒）。只在持锁时读写 */
    private var lastSuccessAt: Long? = null

    /**
     * 确保已登录。登录已过期时才调，平时不调
     * @return 六类结果之一。成功就把原请求重发一次；其余按失败处理
     */
    suspend fun ensureLoggedIn(): ReloginOutcome {
        checkGates()?.let { return it }
        return mutex.withLock {
            // 等锁期间，前一个调用可能已经写下了挂起或冷却
            checkGates()?.let { return it }
            val last = lastSuccessAt
            if (last != null && now() - last < RECENT_WINDOW_MS) {
                return ReloginOutcome.Success(recent = true)
            }
            login()
        }
    }

    /**
     * 持锁执行。换票链执行期间持这把锁，期间来的重登请求会等它结束。
     * 不要在里面调 [ensureLoggedIn]：这把锁不可重入，会死等
     */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    /** 入口三查：挂起、开关与密文、冷却。都不挡时返回空 */
    private suspend fun checkGates(): ReloginOutcome? {
        val suspended = preferences.getSilentReloginSuspendedOnce()
        if (!suspended.isNullOrBlank()) return ReloginOutcome.Suspended(SuspendReason.fromWire(suspended))
        if (!preferences.getSilentReloginEnabledOnce()) return ReloginOutcome.NotConfigured
        if (preferences.getPasswordCipher().isNullOrBlank()) return ReloginOutcome.NotConfigured
        val coolUntil = preferences.getSilentReloginCoolUntilOnce()
        if (coolUntil > now()) return ReloginOutcome.Cooling(coolUntil)
        return null
    }

    /** 登录一次，并按结果处置。只在持锁时调 */
    private suspend fun login(): ReloginOutcome {
        val username = preferences.getSilentReloginUsernameOnce()
        if (username.isBlank()) return ReloginOutcome.NotConfigured
        // 解密失败时凭据存储自己会清密文、关开关，这里按未配置算
        val password = credentialStore.readPassword() ?: return ReloginOutcome.NotConfigured
        val startedAt = now()
        val outcome = try {
            loginFlow.login(username, password)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 登录流程自己会把认得的失败归成六类。走到这里的是没预料到的异常，按未分类处置
            logger("静默重登抛出了没预料到的异常（${e.javaClass.simpleName}）")
            CasLoginOutcome.Unknown
        }
        logger("静默重登结束：结果=${outcome::class.simpleName}，耗时${now() - startedAt}毫秒")
        return when (outcome) {
            CasLoginOutcome.Success -> {
                lastSuccessAt = now()
                writeLoginStateBack()
                // [v174] 交回控制权之前等一会儿。教务有「请不要过快点击」的防护，登录确认重试之间也隔 2 秒，
                // 这里留同样的间隔。是否必需没有单独验证过（2026-12-21 真机：登录确认之后 2 秒与 4 秒发的请求都正常）。
                // 〔订正〕当初加这段等待，以为重发拿不到学期列表是撞上了过快防护；真机诊断证明不是，真正的原因见 [warmUpSession]
                delay(RESEND_DELAY_MS)
                warmUpSession()
                ReloginOutcome.Success(recent = false)
            }
            CasLoginOutcome.CaptchaRequired -> suspendWith(SuspendReason.CAPTCHA_REQUIRED)
            CasLoginOutcome.WrongPassword -> {
                persist("清除密码") { credentialStore.clearPassword() }
                persist("关闭开关") { preferences.saveSilentReloginEnabled(false) }
                suspendWith(SuspendReason.WRONG_PASSWORD)
            }
            CasLoginOutcome.PageChanged -> suspendWith(SuspendReason.PAGE_CHANGED)
            CasLoginOutcome.Network -> coolDown(ReloginOutcome.Network)
            CasLoginOutcome.Unknown -> coolDown(ReloginOutcome.Unknown)
        }
    }

    /**
     * 让新会话认得这个学生：访问一次课表入口页。
     *
     * 2026-12-21 真机诊断：重登后的新会话里，取学期列表是空的（82 个字符）；
     * 访问一次课表入口页之后是 19 个学期。网页登录后网页控件自己会跳到这一页，静默重登原先只访问了首页。
     * 失败只记日志：重登本身是成功的，重发拿不到数据会按各自的失败分类留痕
     */
    private suspend fun warmUpSession() {
        eamsApi.warmUpSession().onFailure { logger("访问课表入口页没成功（${it.javaClass.simpleName}）") }
    }

    /** 登录态回写。失败只记日志，不影响重登结果：重发的原请求不经过网页控件那份登录态 */
    private suspend fun writeLoginStateBack() {
        try {
            writeBack.writeBack()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("登录态回写失败（${e.javaClass.simpleName}）")
        }
    }

    private suspend fun suspendWith(reason: SuspendReason): ReloginOutcome {
        persist("挂起标记") { preferences.saveSilentReloginSuspended(reason.wire) }
        return ReloginOutcome.Suspended(reason)
    }

    private suspend fun coolDown(outcome: ReloginOutcome): ReloginOutcome {
        persist("冷却截止时刻") { preferences.saveSilentReloginCoolUntil(now() + COOL_DOWN_MS) }
        return outcome
    }

    /** 写偏好。写失败只记日志：这次调用的结果照常返回，下次调用会再试一遍 */
    private suspend fun persist(what: String, write: suspend () -> Unit) {
        try {
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger("${what}没写成功（${e.javaClass.simpleName}）")
        }
    }

    companion object {
        private const val TAG = "SilentReloginCoordinator"

        /** 刚成功过的窗口（构建层：60 秒） */
        const val RECENT_WINDOW_MS = 60_000L

        /** 冷却时长（构建层：15 分钟，下限是静默同步的节流间隔） */
        const val COOL_DOWN_MS = 15 * 60_000L

        /** 登录成功后、交回控制权之前等这么久。与 [EamsApi] 登录确认重试的间隔取同一个数 */
        const val RESEND_DELAY_MS = EamsApi.CONFIRM_RETRY_DELAY_MS
    }
}
