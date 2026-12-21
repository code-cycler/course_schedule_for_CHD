package com.example.course_schedule_for_chd_v002.service.checkin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.course_schedule_for_chd_v002.MainActivity
import com.example.course_schedule_for_chd_v002.util.AppLogger

/**
 * [v140] C5 签到全屏强提醒 Activity（L1 §2.8）。
 *
 * 由 [CheckInGuidance.postFullScreen] 的 full-screen intent 拉起（息屏时点亮屏幕全屏展示）；
 * 两按钮 = 「进 App 手动处理」/「本次忽略」。showWhenLocked + turnScreenOn（API 27+，
 * minSdk 28 满足）是息屏弹出的关键 flag；excludeFromRecents 防止残留在最近任务。
 *
 * [v178] 目标页（构建层 S3b）：意图里带了目标页时，「进 App 手动处理」直达那一页；不带时维持原样。
 */
class FullScreenAlertActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 息屏锁屏状态下仍显示 + 点亮屏幕；熄屏进入时保持屏幕常亮直至用户操作
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "检测到签到"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: ""
        // [v178] 点「进 App 手动处理」要去的页；没有就是原样打开主界面
        val targetScreen = intent?.getStringExtra(EXTRA_TARGET)?.takeIf { it.isNotBlank() }
        AppLogger.i(TAG, "[v140] 全屏强提醒展示: $title")

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AlertContent(
                        title = title,
                        text = text,
                        onOpenApp = {
                            // [v178] 带目标页就把它带给主界面，做法照搬二维码通知
                            startActivity(
                                MainActivity.targetIntent(this, targetScreen)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            finish()
                        },
                        onDismiss = { finish() }
                    )
                }
            }
        }
    }

    @Composable
    private fun AlertContent(title: String, text: String, onOpenApp: () -> Unit, onDismiss: () -> Unit) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (text.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(32.dp))
            Button(onClick = onOpenApp, modifier = Modifier.fillMaxWidth()) {
                Text("进 App 手动处理")
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("本次忽略")
            }
        }
    }

    companion object {
        private const val TAG = "FullScreenAlert"
        private const val EXTRA_TITLE = "fullscreen_title"
        private const val EXTRA_TEXT = "fullscreen_text"
        /** [v178] 点「进 App 手动处理」要去的页 */
        private const val EXTRA_TARGET = "fullscreen_target"

        fun intent(context: Context, title: String, text: String, targetScreen: String? = null): Intent =
            Intent(context, FullScreenAlertActivity::class.java)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_TARGET, targetScreen)
    }
}
