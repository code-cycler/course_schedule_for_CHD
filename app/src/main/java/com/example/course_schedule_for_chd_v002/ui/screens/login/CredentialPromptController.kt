package com.example.course_schedule_for_chd_v002.ui.screens.login

import com.example.course_schedule_for_chd_v002.data.repository.SilentReloginEnrollment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * [v177] 告知与输入框的进度控制（构建层 S3a「开关与清除」第 1 条；契约层 §2.1「采集与同意」）。
 *
 * 两个地方走同一套流程：
 * - 登录页：登录成功且课表入库后，还没问过就弹（[LoginViewModel]）；
 * - 课表页：设置抽屉里打开静默重登开关时弹（[com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel]）。
 *
 * - 「已问」只在两种情况置位：用户明确拒绝；保存成功（契约层 §2.1 第 6 条）。
 * - 关掉输入框不算回答：不记「已问」，下次还会问。
 * - 密码只在提交时经过一次，不进状态，不进日志。
 * - 校验进行中不能关掉输入框，也不能重复提交。
 *
 * @param enrollment 采集：校验、保存、记「已问」
 * @param scope 调用方的协程范围，一般是界面模型的
 * @param prefill 进输入框时取预填的学号
 * @param onSaved 保存成功之后调。登录页在这里提示「已开启」
 * @param onLeft 流程结束之后调：拒绝、关掉输入框、保存成功。登录页在这里回课表页
 */
class CredentialPromptController(
    private val enrollment: SilentReloginEnrollment,
    private val scope: CoroutineScope,
    private val prefill: suspend () -> String = { "" },
    private val onSaved: suspend () -> Unit = {},
    private val onLeft: suspend () -> Unit = {},
) {

    private val _prompt = MutableStateFlow<CredentialPrompt>(CredentialPrompt.None)

    /** 当前进度。[CredentialPrompt.None] 时不显示 */
    val prompt: StateFlow<CredentialPrompt> = _prompt.asStateFlow()

    /** 弹告知。设置里打开开关时用；登录页在登录成功后自己决定弹不弹。已经在流程里就不重复弹 */
    fun showNotice() {
        if (_prompt.value is CredentialPrompt.None) _prompt.value = CredentialPrompt.Notice
    }

    /** [v209] 直接打开输入框（修改已保存的账密或换账号时使用），预填当前学号 */
    fun showInput() {
        if (_prompt.value !is CredentialPrompt.None) return
        scope.launch {
            _prompt.value = CredentialPrompt.Input(username = prefill())
        }
    }

    /** 用户同意保存：进输入框，学号用预填值 */
    fun onNoticeAgreed() {
        if (_prompt.value !is CredentialPrompt.Notice) return
        scope.launch {
            _prompt.value = CredentialPrompt.Input(username = prefill())
        }
    }

    /** 用户明确拒绝：记「已问」，以后不再自动弹 */
    fun onNoticeDeclined() {
        if (_prompt.value !is CredentialPrompt.Notice) return
        scope.launch {
            enrollment.decline()
            leave()
        }
    }

    /** 关掉输入框（取消、返回键、点外面）：没保存就不记「已问」，下次还会问 */
    fun onInputClosed() {
        val current = _prompt.value as? CredentialPrompt.Input ?: return
        if (current.validating) return
        scope.launch { leave() }
    }

    /** [v210] 临时收起告知或未在校验中的输入框（不记「已问」，供「暂时用网页登录」使用） */
    fun dismissTemporarily() {
        val current = _prompt.value
        if (current is CredentialPrompt.None) return
        if (current is CredentialPrompt.Input && current.validating) return
        scope.launch { leave() }
    }

    /**
     * 提交学号与密码：真实登录校验一次，成功才保存并开启
     * 密码只在这个调用里经过一次，不存成状态，也不进日志
     */
    fun onSubmitted(username: String, password: String) {
        val current = _prompt.value as? CredentialPrompt.Input ?: return
        if (current.validating) return
        val name = username.trim()
        if (name.isEmpty() || password.isEmpty()) return

        _prompt.value = CredentialPrompt.Input(username = name, validating = true)
        scope.launch {
            val result = enrollment.saveWithValidation(name, password)
            val (message, showFallback) = when (result) {
                SilentReloginEnrollment.SaveResult.Saved -> {
                    onSaved()
                    leave()
                    return@launch
                }
                SilentReloginEnrollment.SaveResult.WrongPassword -> MESSAGE_WRONG_PASSWORD to false
                is SilentReloginEnrollment.SaveResult.NotVerified -> MESSAGE_NOT_VERIFIED to true
                SilentReloginEnrollment.SaveResult.SaveFailed -> MESSAGE_SAVE_FAILED to true
            }
            _prompt.value = CredentialPrompt.Input(
                username = name,
                message = message,
                showWebViewFallback = showFallback
            )
        }
    }

    /** 流程结束：收起 */
    private suspend fun leave() {
        _prompt.value = CredentialPrompt.None
        onLeft()
    }

    companion object {
        /** 校验没通过时留在输入框里的提示。文案固定，不含学号 */
        internal const val MESSAGE_WRONG_PASSWORD = "密码错误，请重新输入"
        internal const val MESSAGE_NOT_VERIFIED = "暂时无法验证，密码未保存"
        internal const val MESSAGE_SAVE_FAILED = "密码未能保存，请稍后重试"
    }
}
