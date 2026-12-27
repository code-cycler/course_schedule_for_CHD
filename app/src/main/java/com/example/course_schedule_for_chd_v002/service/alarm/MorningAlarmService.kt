package com.example.course_schedule_for_chd_v002.service.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.data.local.preferences.UserPreferences
import com.example.course_schedule_for_chd_v002.domain.repository.ICourseRepository
import com.example.course_schedule_for_chd_v002.util.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * [v204] 早课起床闹钟响铃前台服务。
 *
 * - 使用 `mediaPlayback` 前台服务类型（避开 Android 15+ `dataSync` 6 小时配额）。
 * - `START_NOT_STICKY` + 覆写 `onTimeout`，防止被系统杀死后循环拉起。
 * - 使用 `USAGE_ALARM` 音频通道循环播放系统默认闹钟铃声，尽量确保静音/震动模式下仍能响铃。
 * - 铃声时长到点自动停止：有剩余轮数就排 5 分钟后再响，否则排下一节早课闹钟。
 */
class MorningAlarmService : Service(), KoinComponent {

    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaPlayer: MediaPlayer? = null
    private var fallbackRingtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var currentPlan: MorningAlarmPlan? = null
    private var autoStopRunnable: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISMISS -> {
                handleDismiss()
                return START_NOT_STICKY
            }
            ACTION_SNOOZE -> {
                handleSnooze()
                return START_NOT_STICKY
            }
            else -> {
                val plan = intent?.toPlan() ?: run {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startRinging(plan)
                return START_NOT_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLogger.w(TAG, "闹钟前台服务收到超时通知，自动停止")
        stopMediaAndVibration()
        stopSelf()
    }

    override fun onDestroy() {
        cancelAutoStop()
        stopMediaAndVibration()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startRinging(plan: MorningAlarmPlan) {
        // 先取消之前的计时与音频，避免连点或重入叠加响铃
        cancelAutoStop()
        stopMediaAndVibration()
        currentPlan = plan

        acquireWakeLock(plan.ringSeconds)
        val notification = buildNotification(plan)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrElse {
            AppLogger.e(TAG, "启动闹钟前台服务失败（${it.javaClass.simpleName}），改为普通高优通知")
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFICATION_ID, notification)
            false
        }

        startAlarmSound()
        startVibration()

        // 达到设定单次响铃时长后自动停铃并安排下一轮或明天
        val runnable = Runnable {
            val active = currentPlan
            stopMediaAndVibration()
            if (active != null && !active.isTest) {
                val nextSnooze = MorningAlarmCalculator.nextSnoozePlan(active, ZonedDateTime.now())
                if (nextSnooze != null) {
                    MorningAlarmScheduler.scheduleSnooze(this, nextSnooze)
                } else {
                    rescheduleNextDay()
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        autoStopRunnable = runnable
        handler.postDelayed(runnable, plan.ringSeconds * 1000L)

        // 某些国产系统若前台启动被拦截，至少保证尝试点亮提醒页
        if (!started) {
            runCatching {
                startActivity(
                    MorningAlarmActivity.intent(this, plan)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    private fun handleDismiss() {
        val active = currentPlan
        cancelAutoStop()
        stopMediaAndVibration()
        MorningAlarmScheduler.cancelSnooze(this)
        if (active == null || !active.isTest) {
            rescheduleNextDay()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun handleSnooze() {
        val active = currentPlan
        cancelAutoStop()
        stopMediaAndVibration()
        if (active != null) {
            val next = MorningAlarmCalculator.nextSnoozePlan(active, ZonedDateTime.now())
            if (next != null) {
                MorningAlarmScheduler.scheduleSnooze(this, next)
            } else if (!active.isTest) {
                rescheduleNextDay()
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun rescheduleNextDay() {
        val appContext = applicationContext
        serviceScope.launch {
            runCatching {
                MorningAlarmScheduler.rescheduleFromLocal(
                    context = appContext,
                    repository = get<ICourseRepository>(),
                    prefs = get<UserPreferences>()
                )
            }.onFailure {
                AppLogger.w(TAG, "闹钟结束后重排下次闹钟失败（${it.javaClass.simpleName}）")
            }
        }
    }

    private fun startAlarmSound() {
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val mpStarted = runCatching {
            MediaPlayer().apply {
                setDataSource(this@MorningAlarmService, alarmUri)
                setAudioAttributes(audioAttributes)
                isLooping = true
                prepare()
                start()
                mediaPlayer = this
            }
            true
        }.getOrElse {
            AppLogger.w(TAG, "MediaPlayer 播放闹钟失败，回退 Ringtone（${it.javaClass.simpleName}）")
            false
        }
        if (!mpStarted) {
            runCatching {
                val rt = RingtoneManager.getRingtone(this, alarmUri)
                rt?.audioAttributes = audioAttributes
                rt?.play()
                fallbackRingtone = rt
            }
        }
    }

    private fun startVibration() {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!vib.hasVibrator()) return
            vibrator = vib
            val pattern = longArrayOf(0, 600, 400)
            vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
        }
    }

    private fun stopMediaAndVibration() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching { fallbackRingtone?.stop() }
        fallbackRingtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }

    private fun cancelAutoStop() {
        autoStopRunnable?.let { handler.removeCallbacks(it) }
        autoStopRunnable = null
    }

    private fun acquireWakeLock(ringSeconds: Int) {
        releaseWakeLock()
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "$packageName:MorningAlarmWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire((ringSeconds + 15) * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun buildNotification(plan: MorningAlarmPlan): Notification {
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            30401,
            MorningAlarmActivity.intent(this, plan),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val dismissPendingIntent = PendingIntent.getService(
            this,
            30402,
            actionIntent(this, ACTION_DISMISS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(
                if (plan.isTest) "早课闹钟试响"
                else "该起床啦 · ${plan.courseName}"
            )
            .setContentText(
                buildString {
                    if (plan.location.isNotBlank()) append(plan.location).append(" · ")
                    if (!plan.isTest) {
                        append("上课 ${plan.classStartTime.toString().take(5)}")
                        append(" · 第 ${plan.round}/${plan.totalRounds} 轮")
                    } else {
                        append("测试铃声，${plan.ringSeconds} 秒后自动停止")
                    }
                }
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .addAction(0, "我起床了", dismissPendingIntent)

        if (!plan.isTest && plan.round < plan.totalRounds) {
            val snoozePendingIntent = PendingIntent.getService(
                this,
                30403,
                actionIntent(this, ACTION_SNOOZE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "再睡5分钟", snoozePendingIntent)
        }
        return builder.build()
    }

    private fun Intent.toPlan(): MorningAlarmPlan? {
        val courseName = getStringExtra(MorningAlarmScheduler.EXTRA_COURSE_NAME) ?: return null
        val location = getStringExtra(MorningAlarmScheduler.EXTRA_LOCATION).orEmpty()
        val classTimeRaw = getStringExtra(MorningAlarmScheduler.EXTRA_CLASS_TIME) ?: "08:30"
        val classStart = runCatching { LocalTime.parse(classTimeRaw) }.getOrDefault(LocalTime.of(8, 30))
        val round = getIntExtra(MorningAlarmScheduler.EXTRA_ROUND, 1).coerceAtLeast(1)
        val total = getIntExtra(MorningAlarmScheduler.EXTRA_TOTAL_ROUNDS, 1).coerceAtLeast(1)
        val ringSeconds = getIntExtra(MorningAlarmScheduler.EXTRA_RING_SECONDS, 60).coerceIn(5, 180)
        val isTest = getBooleanExtra(MorningAlarmScheduler.EXTRA_IS_TEST, false)
        return MorningAlarmPlan(
            courseName = courseName,
            location = location,
            classDate = LocalDate.now(),
            classStartTime = classStart,
            alarmDateTime = ZonedDateTime.now(),
            round = round,
            totalRounds = total,
            ringSeconds = ringSeconds,
            isTest = isTest
        )
    }

    companion object {
        private const val TAG = "MorningAlarmService"
        const val CHANNEL_ID = "morning_alarm_channel"
        private const val NOTIFICATION_ID = 20400

        const val ACTION_START = "com.example.course_schedule_for_chd_v002.alarm.START"
        const val ACTION_DISMISS = "com.example.course_schedule_for_chd_v002.alarm.DISMISS"
        const val ACTION_SNOOZE = "com.example.course_schedule_for_chd_v002.alarm.SNOOZE"

        fun actionIntent(context: Context, action: String): Intent =
            Intent(context, MorningAlarmService::class.java).apply { this.action = action }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "早课起床闹钟",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "早上有课时提前响铃提醒起床，建议设为最高优先级"
                // 铃声与震动由服务直接按闹钟通道驱动，避免与通知音效重叠
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }
}
