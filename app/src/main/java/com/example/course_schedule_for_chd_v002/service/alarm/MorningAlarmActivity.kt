package com.example.course_schedule_for_chd_v002.service.alarm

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * [v204] 早课起床闹钟全屏响铃界面。
 * 锁屏可显示、自动点亮屏幕，并保持屏幕常亮直到用户处理或单次响铃结束。
 */
class MorningAlarmActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val courseName = intent?.getStringExtra(MorningAlarmScheduler.EXTRA_COURSE_NAME) ?: "早课提醒"
        val location = intent?.getStringExtra(MorningAlarmScheduler.EXTRA_LOCATION).orEmpty()
        val classTime = intent?.getStringExtra(MorningAlarmScheduler.EXTRA_CLASS_TIME).orEmpty()
        val round = intent?.getIntExtra(MorningAlarmScheduler.EXTRA_ROUND, 1) ?: 1
        val totalRounds = intent?.getIntExtra(MorningAlarmScheduler.EXTRA_TOTAL_ROUNDS, 1) ?: 1
        val isTest = intent?.getBooleanExtra(MorningAlarmScheduler.EXTRA_IS_TEST, false) ?: false

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AlarmRingingContent(
                        courseName = courseName,
                        location = location,
                        classTime = classTime,
                        round = round,
                        totalRounds = totalRounds,
                        isTest = isTest,
                        onDismiss = {
                            startService(MorningAlarmService.actionIntent(this, MorningAlarmService.ACTION_DISMISS))
                            finish()
                        },
                        onSnooze = {
                            startService(MorningAlarmService.actionIntent(this, MorningAlarmService.ACTION_SNOOZE))
                            finish()
                        }
                    )
                }
            }
        }
    }

    @Composable
    private fun AlarmRingingContent(
        courseName: String,
        location: String,
        classTime: String,
        round: Int,
        totalRounds: Int,
        isTest: Boolean,
        onDismiss: () -> Unit,
        onSnooze: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 40.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (isTest) "闹钟试响" else "该起床啦",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = courseName,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(8.dp))
            val detail = buildString {
                if (classTime.isNotBlank() && !isTest) append("$classTime 上课")
                if (location.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(location)
                }
            }
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            if (!isTest) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "第 $round / $totalRounds 轮",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(48.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isTest) "停止试响" else "我起床了（关闭闹钟）")
            }
            if (!isTest && round < totalRounds) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onSnooze,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("再睡 5 分钟")
                }
            }
        }
    }

    companion object {
        fun intent(context: Context, plan: MorningAlarmPlan): Intent =
            Intent(context, MorningAlarmActivity::class.java).apply {
                putExtra(MorningAlarmScheduler.EXTRA_COURSE_NAME, plan.courseName)
                putExtra(MorningAlarmScheduler.EXTRA_LOCATION, plan.location)
                putExtra(MorningAlarmScheduler.EXTRA_CLASS_TIME, plan.classStartTime.toString().take(5))
                putExtra(MorningAlarmScheduler.EXTRA_ROUND, plan.round)
                putExtra(MorningAlarmScheduler.EXTRA_TOTAL_ROUNDS, plan.totalRounds)
                putExtra(MorningAlarmScheduler.EXTRA_IS_TEST, plan.isTest)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }
}
