package com.example.course_schedule_for_chd_v002.ui.screens.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * [v162] 静默重登的告知与输入框（构建层 S1 乙；契约层 §2.1「采集与同意」）。
 *
 * - 是应用自己的原生对话框：不向统一认证页面注入脚本，也不读页面里的输入。
 * - 告知写明三件事：保存什么、怎么存、做什么用。
 * - 学号与密码都不进可恢复的界面状态：屏幕旋转后要重输。
 * - 密码在点「保存并验证」时就从输入框清掉，明文只在内存里短暂存在。
 *
 * @param prompt 当前进度，[CredentialPrompt.None] 时不画任何东西
 * @param onAgree 用户同意保存
 * @param onDecline 用户明确拒绝
 * @param onClose 用户关掉输入框（没有保存）
 * @param onSubmit 用户提交学号与密码
 * @param inSettings [v177] 从设置抽屉打开开关时弹的。告知的第一句换成贴合设置场景的说法，其余相同
 */
@Composable
fun CredentialPromptDialog(
    prompt: CredentialPrompt,
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    onClose: () -> Unit,
    onSubmit: (username: String, password: String) -> Unit,
    inSettings: Boolean = false,
    isStartupPrompt: Boolean = false,
    onFallbackWebView: (() -> Unit)? = null
) {
    when (prompt) {
        is CredentialPrompt.None -> Unit
        is CredentialPrompt.Notice -> CredentialNoticeDialog(
            onAgree = onAgree,
            onDecline = onDecline,
            inSettings = inSettings,
            isStartupPrompt = isStartupPrompt,
            onFallbackWebView = onFallbackWebView
        )
        is CredentialPrompt.Input -> CredentialInputDialog(
            prompt = prompt,
            onClose = onClose,
            onSubmit = onSubmit,
            onFallbackWebView = onFallbackWebView
        )
    }
}

/** 告知的文案。契约层 §2.1 要求写明三件事：保存的是学号与密码；加密存在本机、不上传；用途与可随时关闭清除 */
internal val CREDENTIAL_NOTICE_TITLE = "记住学校统一账号？"
internal val CREDENTIAL_NOTICE_INTRO = "课表已同步。学校教务和畅课共用同一套账号，记住后以后不用反复登录。"
/** [v177] 从设置里打开开关时用的第一句：这里没有「课表已同步」可说 */
internal val CREDENTIAL_NOTICE_INTRO_IN_SETTINGS = "打开后，学校教务和畅课会共用已记住的账号，自动同步课表并保持畅课连接。"
/** [v210] 启动时主动申请本地保存统一账号 */
internal val CREDENTIAL_NOTICE_INTRO_STARTUP = "保存一次学校统一账号后，课表同步、畅课连接都能在后台自动完成，不用反复打开网页登录。"
internal val CREDENTIAL_NOTICE_POINTS = listOf(
    "保存什么：学校统一认证的学号和密码。",
    "怎么保存：密码和畅课登录状态都会加密存在本机，不上传到任何地方。",
    "能做什么：自动同步课表和畅课，登录过期后自动重登。随时可关闭并清除。"
)
internal val CREDENTIAL_NOTICE_OUTRO = "保存前会真实登录一次验证，通过后才保存，并自动完成同步。"

/**
 * 告知。必须二选一：同意，或明确拒绝。点外面、按返回键都不算回答，下次登录成功会再问
 */
@Composable
private fun CredentialNoticeDialog(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    inSettings: Boolean = false,
    isStartupPrompt: Boolean = false,
    onFallbackWebView: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = { },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = {
            Text(CREDENTIAL_NOTICE_TITLE)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        isStartupPrompt -> CREDENTIAL_NOTICE_INTRO_STARTUP
                        inSettings -> CREDENTIAL_NOTICE_INTRO_IN_SETTINGS
                        else -> CREDENTIAL_NOTICE_INTRO
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                CREDENTIAL_NOTICE_POINTS.forEach { point ->
                    Text(point, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    CREDENTIAL_NOTICE_OUTRO,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isStartupPrompt && onFallbackWebView != null) {
                    TextButton(onClick = onFallbackWebView) {
                        Text("暂时用网页登录")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onAgree) {
                Text("同意并输入")
            }
        },
        dismissButton = {
            TextButton(onClick = onDecline) {
                Text(if (isStartupPrompt) "暂不保存" else "不开启")
            }
        }
    )
}

/**
 * 输入框。校验进行中不能关闭
 */
@Composable
private fun CredentialInputDialog(
    prompt: CredentialPrompt.Input,
    onClose: () -> Unit,
    onSubmit: (username: String, password: String) -> Unit,
    onFallbackWebView: (() -> Unit)? = null
) {
    // 用 remember 而不是 rememberSaveable：不进可恢复的界面状态
    var username by remember(prompt.username) { mutableStateOf(prompt.username) }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!prompt.validating) onClose() },
        properties = DialogProperties(
            dismissOnBackPress = !prompt.validating,
            dismissOnClickOutside = !prompt.validating
        ),
        title = {
            Text("输入统一认证的学号与密码")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("学号") },
                    singleLine = true,
                    enabled = !prompt.validating
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !prompt.validating,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                if (prompt.validating) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text("正在验证…", style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    prompt.message?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    if (prompt.showWebViewFallback && onFallbackWebView != null) {
                        TextButton(onClick = onFallbackWebView) {
                            Text("改用网页登录")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val plain = password
                    // 一提交就从输入框清掉
                    password = ""
                    onSubmit(username, plain)
                },
                enabled = !prompt.validating && username.isNotBlank() && password.isNotEmpty()
            ) {
                Text("保存并验证")
            }
        },
        dismissButton = {
            if (!prompt.validating) {
                TextButton(onClick = onClose) {
                    Text("取消")
                }
            }
        }
    )
}
