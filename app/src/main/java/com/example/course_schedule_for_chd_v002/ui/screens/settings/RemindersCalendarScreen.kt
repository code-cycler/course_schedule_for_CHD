package com.example.course_schedule_for_chd_v002.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.CalendarSyncState
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel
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
    val calendarSyncState = uiState.calendarSyncState
    val context = LocalContext.current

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
                            text = "Google 日历等不显示本地日历，选账户日历即可见",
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
                            text = "[OK] 已同步 ${calendarSyncState.count} 节课程",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    is CalendarSyncState.Error -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "[X] ${calendarSyncState.message}",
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
                        text = "[OK] 已删除所有日历事件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "同步: 添加课程到系统日历\n删除: 移除所有已同步的课程",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
