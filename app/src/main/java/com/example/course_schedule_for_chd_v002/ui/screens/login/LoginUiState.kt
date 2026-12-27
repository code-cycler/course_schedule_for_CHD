package com.example.course_schedule_for_chd_v002.ui.screens.login

/**
 * [v162] 静默重登的告知与输入框进度（构建层 S1 乙；契约层 §2.1「采集与同意」）。
 *
 * 密码不进这里：它只在输入框里短暂存在，提交时直接交给采集流程。
 */
sealed interface CredentialPrompt {
    /** 不显示 */
    object None : CredentialPrompt

    /** 告知：问用户要不要保存学号与密码 */
    object Notice : CredentialPrompt

    /**
     * 输入框
     * @property username 预填的学号
     * @property validating 正在校验，此时不能关闭
     * @property message 给用户看的提示，没有就是空
     */
    data class Input(
        val username: String,
        val validating: Boolean = false,
        val message: String? = null,
        val showWebViewFallback: Boolean = false
    ) : CredentialPrompt
}

/**
 * 登录界面 UI 状态
 * 使用单向数据流管理状态
 *
 * v117: 表单登录死代码清理——用户名/密码/验证字段/学生信息/showWebView 全删（登录只走 WebView），
 *      仅保留同步流程所需状态；currentSemester 默认置空（不再硬编码 "2024-2025-1"）。
 * v162: 加静默重登的告知与输入框进度。密码不进界面状态
 */
data class LoginUiState(
    // 登录状态
    val isLoading: Boolean = false,
    val isLoggedIn: Boolean = false,
    val errorMessage: String? = null,

    // 登录成功后的当前学期（按需展示用）
    val currentSemester: String = "",

    // [v162] 静默重登的告知与输入框进度
    val credentialPrompt: CredentialPrompt = CredentialPrompt.None
)
