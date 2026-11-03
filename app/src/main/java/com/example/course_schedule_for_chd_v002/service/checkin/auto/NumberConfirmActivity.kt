package com.example.course_schedule_for_chd_v002.service.checkin.auto

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * [v151] F3 首次数字码代提交风险确认页（ADR-0013 决策 5 = ADR-0010 决策 3 沿用，
 * 文案补额度机制明示）。
 *
 * 由 [NumberCodeActionReceiver] 的 full-screen intent 通知拉起（息屏可点亮，[v140] 全屏
 * 强提醒同机制）；续传已输数字码——「确认并代提交」一键完成（数字窗口 5 分钟，不给用户
 * 第二次输码负担）；确认态一次性落 DataStore（此后通知直输直接提交，不再提示）。
 */
class NumberConfirmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val rollcallId = intent?.getStringExtra(EXTRA_ROLLCALL_ID) ?: ""
        val numberCode = intent?.getStringExtra(EXTRA_NUMBER_CODE) ?: ""
        val courseHint = intent?.getStringExtra(EXTRA_COURSE_HINT)
        var submitting by mutableStateOf(false)

        AppLogger.i("NumberSubmit", "[v151] 风险确认页展示 rollcall=$rollcallId")

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ConfirmContent(
                        numberCode = numberCode,
                        courseHint = courseHint,
                        submitting = submitting,
                        onConfirm = {
                            if (submitting) return@ConfirmContent
                            submitting = true
                            lifecycleScope.launch {
                                val prefs = GlobalContext.get()
                                    .get<com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences>()
                                prefs.saveNumberSubmitConfirmed()
                                NumberCodeActionReceiver.performSubmitAndNotify(
                                    this@NumberConfirmActivity, rollcallId, numberCode, courseHint
                                )
                                finish()
                            }
                        },
                        onDismiss = { finish() }
                    )
                }
            }
        }
    }

    @Composable
    private fun ConfirmContent(
        numberCode: String,
        courseHint: String?,
        submitting: Boolean,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "首次数字码代提交确认",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(12.dp))
            Text(
                buildString {
                    append("将用数字码 $numberCode 代你提交")
                    courseHint?.let { append("（$it）") }
                    append("。")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "代提交由本 App 替你完成签到，产生的签到记录与风险由你本人承担；" +
                    "同一场数字签到限提交 10 次，码错会消耗额度，请核对老师公布的数字码。" +
                    "确认一次后不再提示。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
                enabled = !submitting
            ) {
                Text(if (submitting) "正在代提交…" else "确认并代提交")
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                enabled = !submitting
            ) {
                Text("本次不提交")
            }
        }
    }

    companion object {
        private const val EXTRA_ROLLCALL_ID = NumberCodeActionReceiver.EXTRA_ROLLCALL_ID
        private const val EXTRA_NUMBER_CODE = NumberCodeActionReceiver.EXTRA_NUMBER_CODE
        private const val EXTRA_COURSE_HINT = NumberCodeActionReceiver.EXTRA_COURSE_HINT

        fun intent(context: Context, rollcallId: String, numberCode: String, courseHint: String?): Intent =
            Intent(context, NumberConfirmActivity::class.java)
                .putExtra(EXTRA_ROLLCALL_ID, rollcallId)
                .putExtra(EXTRA_NUMBER_CODE, numberCode)
                .putExtra(EXTRA_COURSE_HINT, courseHint)
    }
}
