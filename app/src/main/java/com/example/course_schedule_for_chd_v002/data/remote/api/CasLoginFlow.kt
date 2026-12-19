package com.example.course_schedule_for_chd_v002.data.remote.api

import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.Constants

/**
 * [v162] 用一组学号与密码登录统一认证，并确认教务登录态确实有效
 * （构建层 S1 乙；契约层 §2.1「触发、守卫与失败处置」第 9、10、11 条）。
 *
 * 流程：预判验证码 → 取登录页 → 按官方脚本加密密码 → 提交 → 用一次教务请求确认。
 * 采集时的校验（S1 乙）与之后的静默重登（S3a）共用这一段。
 *
 * 日志红线（契约层 §2.1）：只写每一步的结果分类与耗时。
 * 不写账号、密码、登录态、登录页与响应的原文。
 *
 * @param eamsApi 教务接口，只用来做最后一步的确认。用的是不记响应原文的那个请求（[EamsApi.confirmLoggedIn]）
 * @param serviceUrl 登录成功后要去的教务地址
 */
class CasLoginFlow(
    private val casApi: CasApi,
    private val eamsApi: EamsApi,
    private val serviceUrl: String = Constants.CasUrls.LOGIN_SERVICE,
    private val logger: (String) -> Unit = { AppLogger.i(TAG, it) }
) {

    companion object {
        private const val TAG = "CasLoginFlow"
    }

    /**
     * 登录并确认。每一步失败就结束，不自动重排
     * @return 六类结果之一。提交成功但教务登录态确认无效，按 Unknown 算
     */
    suspend fun login(username: String, password: String): CasLoginOutcome {
        // 1. 预判：需要验证码就不提交
        val needCaptcha = casApi.checkNeedCaptcha(username).getOrElse { return finish(it.toCasOutcome()) }
        if (needCaptcha) return finish(CasLoginOutcome.CaptchaRequired)

        // 2. 取登录页：页面自己带验证码标记也不提交
        val page = casApi.getLoginPage(serviceUrl).getOrElse { error ->
            // 统一认证的登录态还有效时会被直接带到教务域。不用再提交账号密码，直接做教务确认
            return if (error is CasAlreadySignedInException) {
                finish(confirmSession())
            } else {
                finish(error.toCasOutcome())
            }
        }
        if (page.needCaptcha) return finish(CasLoginOutcome.CaptchaRequired)

        // 3. 加密：盐的长度不对，说明登录页改版
        val encrypted = try {
            CasPasswordEncryptor.encrypt(password, page.salt)
        } catch (e: java.security.GeneralSecurityException) {
            return finish(CasLoginOutcome.PageChanged)
        }

        // 4. 提交
        val outcome = casApi.login(username, encrypted, page, serviceUrl)
        if (outcome != CasLoginOutcome.Success) return finish(outcome)

        // 5. 用教务请求确认新登录态确实有效。第一次没确认时，隔一会儿再取（见 [EamsApi.confirmLoggedIn]）
        return finish(confirmSession())
    }

    /** 用教务请求确认登录态确实有效。确认不了按 Unknown 算 */
    private suspend fun confirmSession(): CasLoginOutcome =
        eamsApi.confirmLoggedIn().fold(
            onSuccess = { isLoggedIn -> if (isLoggedIn) CasLoginOutcome.Success else CasLoginOutcome.Unknown },
            onFailure = { it.toCasOutcome() }
        )

    private fun finish(outcome: CasLoginOutcome): CasLoginOutcome {
        logger("登录流程结束：结果=$outcome")
        return outcome
    }
}
