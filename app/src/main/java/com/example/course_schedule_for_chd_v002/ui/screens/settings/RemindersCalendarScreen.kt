package com.example.course_schedule_for_chd_v002.ui.screens.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmCalculator
import com.example.course_schedule_for_chd_v002.service.alarm.MorningAlarmScheduler
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.CalendarSyncState
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel
import com.example.course_schedule_for_chd_v002.util.AutoStartLauncher
import com.example.course_schedule_for_chd_v002.util.PowerSaveWhitelist
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [v196] 提醒与日历页（dual-table-drawer-onboarding 契约层 §2.7，构建层 S3）
 *
 * 完整承接原侧边栏「日历同步」一整段：开关、同步目标日历、课前提醒、早八提醒、
 * 同步与删除两个按钮、状态提示。参数、回调、状态全部沿用共享的 [ScheduleViewModel]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersCalendarScreen(
    viewModel: ScheduleViewModel,
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.reminderSettings.collectAsStateWithLifecycle()
    val deviceCalendars by viewModel.deviceCalendars.collectAsStateWithLifecycle()
    val nextMorningAlarm by viewModel.nextMorningAlarm.collectAsStateWithLifecycle()
    val systemClockAlarmItems by viewModel.systemClockAlarmItems.collectAsStateWithLifecycle()
    val systemClockAlarmSignature by viewModel.systemClockAlarmSignature.collectAsStateWithLifecycle()
    val systemClockAlarmSynced by viewModel.systemClockAlarmSynced.collectAsStateWithLifecycle()
    val calendarSyncState = uiState.calendarSyncState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var compatCheckTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        viewModel.refreshMorningAlarmPreview()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                compatCheckTick++
                viewModel.refreshMorningAlarmPreview()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        compatCheckTick++
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val hasCalendar = permissions[Manifest.permission.READ_CALENDAR] == true &&
            permissions[Manifest.permission.WRITE_CALENDAR] == true
        viewModel.onCalendarPermissionResult(hasCalendar)
    }

    fun hasCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun requestCalendarPermission() {
        calendarPermissionLauncher.launch(
            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                title = { Text("提醒与日历") }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            // 系统日历同步开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.DateRange,
                        contentDescription = null,
                        tint = if (settings.calendarSyncEnabled)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "同步到系统日历",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "将课程添加到手机日历",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = settings.calendarSyncEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled) requestCalendarPermission()
                        viewModel.updateReminderSettings(settings.copy(calendarSyncEnabled = enabled))
                    }
                )
            }

            if (settings.calendarSyncEnabled) {
                Spacer(modifier = Modifier.height(16.dp))

                // 同步目标日历
                var showCalendarPicker by remember { mutableStateOf(false) }
                val targetCalendarLabel = if (settings.calendarId == null) {
                    "自动（推荐）"
                } else {
                    deviceCalendars.find { it.id == settings.calendarId }?.displayName
                        ?: "日历 #${settings.calendarId}"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showCalendarPicker = true }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "同步目标日历",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = targetCalendarLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "有些日历应用只显示账户日历，看不到课程时换一个日历试试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (showCalendarPicker) {
                    LaunchedEffect(Unit) { viewModel.loadDeviceCalendars() }
                    AlertDialog(
                        onDismissRequest = { showCalendarPicker = false },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { showCalendarPicker = false }) { Text("取消") }
                        },
                        title = { Text("选择同步目标日历") },
                        text = {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.updateReminderSettings(settings.copy(calendarId = null))
                                            showCalendarPicker = false
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = settings.calendarId == null,
                                        onClick = {
                                            viewModel.updateReminderSettings(settings.copy(calendarId = null))
                                            showCalendarPicker = false
                                        }
                                    )
                                    Column {
                                        Text("自动（推荐）", fontWeight = FontWeight.Medium)
                                        Text(
                                            "优先 Google 主日历，无则用本地日历",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                deviceCalendars.forEach { cal ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.updateReminderSettings(settings.copy(calendarId = cal.id))
                                                showCalendarPicker = false
                                            }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = settings.calendarId == cal.id,
                                            onClick = {
                                                viewModel.updateReminderSettings(settings.copy(calendarId = cal.id))
                                                showCalendarPicker = false
                                            }
                                        )
                                        Column {
                                            Text(
                                                text = cal.displayName + if (cal.isPrimary) " · 主日历" else "",
                                                fontWeight = FontWeight.Medium
                                            )
                                            Text(
                                                text = if (cal.isAppLocal) "本应用本地日历" else cal.accountName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                if (deviceCalendars.isEmpty()) {
                                    Text(
                                        text = "正在加载日历列表…（若无反应请检查日历权限）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // 日历课前提醒
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("日历课前提醒")
                    }
                    Switch(
                        checked = settings.calendarBeforeClassReminderEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateReminderSettings(settings.copy(calendarBeforeClassReminderEnabled = enabled))
                        }
                    )
                }

                if (settings.calendarBeforeClassReminderEnabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "提前提醒时间",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        listOf(5, 10, 15, 30, 60).forEach { minutes ->
                            FilterChip(
                                selected = settings.beforeClassReminderMinutes == minutes,
                                onClick = {
                                    viewModel.updateReminderSettings(settings.copy(beforeClassReminderMinutes = minutes))
                                },
                                label = { Text("${minutes}分钟") }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 日历早八提醒
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("日历早八提醒")
                    }
                    Switch(
                        checked = settings.calendarEarlyMorningReminderEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateReminderSettings(settings.copy(calendarEarlyMorningReminderEnabled = enabled))
                        }
                    )
                }

                if (settings.calendarEarlyMorningReminderEnabled) {
                    var showTimePicker by remember { mutableStateOf(false) }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "提醒时间（前一天晚上）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showTimePicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = String.format(
                                Locale.getDefault(),
                                "%d:%02d",
                                settings.earlyMorningReminderHour,
                                settings.earlyMorningReminderMinute
                            )
                        )
                    }

                    if (showTimePicker) {
                        val timePickerState = rememberTimePickerState(
                            initialHour = settings.earlyMorningReminderHour,
                            initialMinute = settings.earlyMorningReminderMinute,
                            is24Hour = true
                        )
                        AlertDialog(
                            onDismissRequest = { showTimePicker = false },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        viewModel.updateReminderSettings(
                                            settings.copy(
                                                earlyMorningReminderHour = timePickerState.hour,
                                                earlyMorningReminderMinute = timePickerState.minute
                                            )
                                        )
                                        showTimePicker = false
                                    }
                                ) { Text("确定") }
                            },
                            dismissButton = {
                                TextButton(onClick = { showTimePicker = false }) { Text("取消") }
                            },
                            title = { Text("选择早八提醒时间") },
                            text = { TimePicker(state = timePickerState) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "开关变更后需点击同步才会生效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 同步按钮
                OutlinedButton(
                    onClick = {
                        if (!hasCalendarPermission()) requestCalendarPermission()
                        else viewModel.syncToCalendar()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = calendarSyncState !is CalendarSyncState.Syncing
                ) {
                    if (calendarSyncState is CalendarSyncState.Syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("同步中...")
                    } else {
                        Icon(Icons.Filled.Settings, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("同步课程到日历")
                    }
                }

                when (calendarSyncState) {
                    is CalendarSyncState.Synced -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "✓ 已同步 ${calendarSyncState.count} 节课程",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    is CalendarSyncState.Error -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "⚠ ${calendarSyncState.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    else -> {}
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 删除日历事件按钮
                OutlinedButton(
                    onClick = { viewModel.deleteCalendarEvents() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = calendarSyncState !is CalendarSyncState.Deleting
                ) {
                    if (calendarSyncState is CalendarSyncState.Deleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("删除中...")
                    } else {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("删除日历事件")
                    }
                }

                if (calendarSyncState is CalendarSyncState.Deleted) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "✓ 已删除所有日历事件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "提示：同步后可在手机桌面添加系统「日历日程」小组件查看课程",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(16.dp))

            // ============ [v204] 早课起床闹钟 ============
            val exactAlarmGranted = remember(compatCheckTick) {
                MorningAlarmScheduler.canScheduleExactAlarms(context)
            }
            val notificationsEnabled = remember(compatCheckTick) {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
            val alarmChannelDegraded = remember(compatCheckTick) {
                MorningAlarmScheduler.isAlarmChannelDegraded(context)
            }
            val batteryIgnored = remember(compatCheckTick) {
                PowerSaveWhitelist.isIgnored(context)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Notifications,
                        contentDescription = null,
                        tint = if (settings.morningAlarmEnabled)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "早课起床闹钟",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "当天上午（第 1–4 节）最早一节课前响铃，每天最多 1 个",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = settings.morningAlarmEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && settings.morningAlarmMode == ReminderSettings.MODE_APP_ALARM &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        viewModel.updateReminderSettings(settings.copy(morningAlarmEnabled = enabled))
                    }
                )
            }

            if (settings.morningAlarmEnabled) {
                Spacer(modifier = Modifier.height(12.dp))

                // 闹钟方式二选一：手机自带时钟（推荐）/ 本应用精确闹钟
                Text(
                    text = "响铃方式",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    FilterChip(
                        selected = settings.morningAlarmMode == ReminderSettings.MODE_SYSTEM_CLOCK,
                        onClick = {
                            viewModel.updateReminderSettings(
                                settings.copy(morningAlarmMode = ReminderSettings.MODE_SYSTEM_CLOCK)
                            )
                        },
                        label = { Text("手机自带时钟（推荐）") }
                    )
                    FilterChip(
                        selected = settings.morningAlarmMode == ReminderSettings.MODE_APP_ALARM,
                        onClick = {
                            viewModel.updateReminderSettings(
                                settings.copy(morningAlarmMode = ReminderSettings.MODE_APP_ALARM)
                            )
                        },
                        label = { Text("本应用精确闹钟") }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "提前多久起床",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    listOf(10, 15, 20, 30, 45, 60).forEach { minutes ->
                        FilterChip(
                            selected = settings.morningAlarmAdvanceMinutes == minutes,
                            onClick = {
                                viewModel.updateReminderSettings(settings.copy(morningAlarmAdvanceMinutes = minutes))
                            },
                            label = { Text("${minutes}分钟") }
                        )
                    }
                }

                if (settings.morningAlarmMode == ReminderSettings.MODE_SYSTEM_CLOCK) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "添加到手机时钟的范围",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        FilterChip(
                            selected = settings.morningAlarmClockScope == ReminderSettings.SCOPE_TOMORROW_ONCE,
                            onClick = {
                                viewModel.updateReminderSettings(
                                    settings.copy(morningAlarmClockScope = ReminderSettings.SCOPE_TOMORROW_ONCE)
                                )
                            },
                            label = { Text("只加明天（只响一次）") }
                        )
                        FilterChip(
                            selected = settings.morningAlarmClockScope == ReminderSettings.SCOPE_NEXT_WEEK,
                            onClick = {
                                viewModel.updateReminderSettings(
                                    settings.copy(morningAlarmClockScope = ReminderSettings.SCOPE_NEXT_WEEK)
                                )
                            },
                            label = { Text("只添加下一周") }
                        )
                        FilterChip(
                            selected = settings.morningAlarmClockScope == ReminderSettings.SCOPE_FULL_SEMESTER,
                            onClick = {
                                viewModel.updateReminderSettings(
                                    settings.copy(morningAlarmClockScope = ReminderSettings.SCOPE_FULL_SEMESTER)
                                )
                            },
                            label = { Text("本学期全部早课") }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = if (settings.morningAlarmClockScope == ReminderSettings.SCOPE_TOMORROW_ONCE) {
                            "说明：不传星期几，添加后在手机时钟里只响一次、不重复；受系统限制，只能在响铃前 24 小时内添加（如前一天晚上或当天）。"
                        } else {
                            "说明：手机时钟按「星期几」循环响铃，不能指定具体日期、也无法自动删除旧闹钟。停课或换单双周时，可在手机时钟里手动关闭。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm") }
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            when {
                                systemClockAlarmItems.isEmpty() -> {
                                    Text(
                                        text = when (settings.morningAlarmClockScope) {
                                            ReminderSettings.SCOPE_FULL_SEMESTER ->
                                                "当前学期暂无上午课程（同步课表后自动更新）"
                                            ReminderSettings.SCOPE_TOMORROW_ONCE ->
                                                "未来 24 小时内暂无早课闹钟（响铃前 24 小时内打开应用会自动提醒）"
                                            else ->
                                                "未来 7 天内暂无上午课程（同步课表后自动更新）"
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                else -> {
                                    Text(
                                        text = if (systemClockAlarmSynced) {
                                            "✓ 已按当前课表记录为已添加（共 ${systemClockAlarmItems.size} 条）"
                                        } else {
                                            "⚠ 待添加到手机时钟（共 ${systemClockAlarmItems.size} 条）"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = if (systemClockAlarmSynced)
                                            MaterialTheme.colorScheme.primary
                                        else
                                            MaterialTheme.colorScheme.error
                                    )
                                    systemClockAlarmItems.forEach { item ->
                                        Text(
                                            text = "${item.dayLabel} ${item.alarmTime.format(timeFormatter)} · ${item.label}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        var addingClockAlarms by remember { mutableStateOf(false) }
                        OutlinedButton(
                            onClick = {
                                if (addingClockAlarms) return@OutlinedButton
                                addingClockAlarms = true
                                scope.launch {
                                    val res = MorningAlarmScheduler.addAlarmsToSystemClock(
                                        context = context,
                                        items = systemClockAlarmItems,
                                        skipUi = true
                                    )
                                    addingClockAlarms = false
                                    if (res.succeeded > 0) {
                                        viewModel.markSystemClockAlarmsAdded(systemClockAlarmSignature)
                                        Toast.makeText(
                                            context,
                                            "已向手机时钟发送 ${res.succeeded} 条闹钟，可点右侧打开时钟核对",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.error ?: "未能添加到手机时钟",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            enabled = systemClockAlarmItems.isNotEmpty() && !addingClockAlarms,
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Text(
                                when {
                                    addingClockAlarms -> "正在添加…"
                                    systemClockAlarmItems.isEmpty() -> "暂无可添加"
                                    else -> "一键添加（${systemClockAlarmItems.size}条）"
                                }
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (!MorningAlarmScheduler.openSystemClockAlarms(context)) {
                                    Toast.makeText(context, "未找到可用的手机时钟应用", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("打开时钟")
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "提示：下次打开应用时，若发现「未添加」或早课时间变化，会在课表页顶部轻提醒你更新。重复次数与响铃时长在手机时钟内统一设置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Spacer(modifier = Modifier.height(12.dp))

                    // 下次闹钟预览卡片
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val previewText = when {
                            !exactAlarmGranted -> "⚠ 尚未允许精确闹钟，请在下方「兼容性检查」开启"
                            nextMorningAlarm != null ->
                                "下次响铃：" + MorningAlarmCalculator.formatPreview(
                                    nextMorningAlarm!!,
                                    ZonedDateTime.now()
                                )
                            else -> "未来 30 天内暂无上午课程（同步课表后自动更新）"
                        }
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "重复响铃次数（间隔 5 分钟再响）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        listOf(1, 2, 3, 4, 5).forEach { rounds ->
                            FilterChip(
                                selected = settings.morningAlarmRepeatCount == rounds,
                                onClick = {
                                    viewModel.updateReminderSettings(settings.copy(morningAlarmRepeatCount = rounds))
                                },
                                label = { Text(if (rounds == 1) "只响1次" else "${rounds}轮") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "单次响铃时长",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        listOf(30, 60, 90, 120).forEach { seconds ->
                            FilterChip(
                                selected = settings.morningAlarmRingSeconds == seconds,
                                onClick = {
                                    viewModel.updateReminderSettings(settings.copy(morningAlarmRingSeconds = seconds))
                                },
                                label = { Text("${seconds}秒") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // 试响与手机时钟兜底
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                when (val outcome = MorningAlarmScheduler.scheduleTestAlarm(context)) {
                                    is MorningAlarmScheduler.ScheduleOutcome.Scheduled ->
                                        Toast.makeText(context, "2 秒后试响 10 秒，可检查声音与亮屏", Toast.LENGTH_SHORT).show()
                                    MorningAlarmScheduler.ScheduleOutcome.ExactAlarmPermissionDenied -> {
                                        Toast.makeText(context, "请先开启精确闹钟权限", Toast.LENGTH_SHORT).show()
                                        MorningAlarmScheduler.openExactAlarmSettings(context)
                                    }
                                    else ->
                                        Toast.makeText(context, "未能发起试响，请检查权限", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("试响 10 秒")
                        }
                        OutlinedButton(
                            onClick = {
                                val plan = nextMorningAlarm
                                if (plan == null) {
                                    Toast.makeText(context, "近期暂无早课可添加到时钟", Toast.LENGTH_SHORT).show()
                                } else {
                                    val intent = MorningAlarmScheduler.buildSystemClockIntent(plan)
                                    runCatching { context.startActivity(intent) }.onFailure {
                                        Toast.makeText(context, "未找到可用的手机时钟应用", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("加到手机时钟")
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "不同机型兼容性检查（确保锁屏准时响铃）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    AlarmCompatRow(
                        label = "精确闹钟权限",
                        status = if (exactAlarmGranted) "已允许" else "未允许（必开）",
                        ok = exactAlarmGranted,
                        onClick = { MorningAlarmScheduler.openExactAlarmSettings(context) }
                    )
                    AlarmCompatRow(
                        label = "通知权限",
                        status = if (notificationsEnabled) "已允许" else "未允许（建议开）",
                        ok = notificationsEnabled,
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                    )
                                }
                            }
                        }
                    )
                    if (alarmChannelDegraded) {
                        AlarmCompatRow(
                            label = "闹钟提醒级别",
                            status = "已被系统降级，点此改为紧急/高",
                            ok = false,
                            onClick = { MorningAlarmScheduler.openAlarmChannelSettings(context) }
                        )
                    }
                    AlarmCompatRow(
                        label = "省电白名单（防杀后台）",
                        status = if (batteryIgnored) "已加入" else "建议设为不限制",
                        ok = batteryIgnored,
                        onClick = {
                            if (!PowerSaveWhitelist.request(context)) {
                                PowerSaveWhitelist.openSettings(context)
                            }
                        }
                    )
                    AlarmCompatRow(
                        label = "自启动与后台管理",
                        status = "荣耀/小米/OPPO/vivo 建议开启",
                        ok = true,
                        onClick = {
                            if (!AutoStartLauncher.openSettings(context)) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.parse("package:${context.packageName}")
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AlarmCompatRow(
    label: String,
    status: String,
    ok: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
