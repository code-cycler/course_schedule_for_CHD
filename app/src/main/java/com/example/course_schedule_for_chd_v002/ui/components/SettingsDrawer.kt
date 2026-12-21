package com.example.course_schedule_for_chd_v002.ui.components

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
import com.example.course_schedule_for_chd_v002.util.ScheduleStats
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.course_schedule_for_chd_v002.domain.model.ReminderSettings
import com.example.course_schedule_for_chd_v002.service.calendar.CalendarSyncService
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.CalendarSyncState

/**
 * 侧边栏设置抽屉组件
 *
 * 显示日历同步功能
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDrawer(
    drawerState: DrawerState,
    settings: ReminderSettings,
    calendarSyncState: CalendarSyncState = CalendarSyncState.Idle,
    deviceCalendars: List<CalendarSyncService.DeviceCalendarInfo> = emptyList(),
    onRefreshCalendars: () -> Unit = {},
    onSettingsChange: (ReminderSettings) -> Unit,
    onCalendarSyncClick: () -> Unit,
    onDeleteCalendarClick: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onClearData: () -> Unit = {},
    currentSemester: String = "",
    currentCampusName: String = "",
    onSemesterClick: () -> Unit = {},
    onCampusClick: () -> Unit = {},
    onExportLogsClick: () -> Unit = {},
    onExportCourseDataClick: () -> Unit = {},
    onCheckInAssistClick: () -> Unit = {},
    // [v124] 本学期课表统计（「课表统计」区数据）
    scheduleStats: ScheduleStats = ScheduleStats(0.0, 0, 0, 0),
    // [v125] 静默同步开关状态与回调
    silentSyncEnabled: Boolean = true,
    onSilentSyncChange: (Boolean) -> Unit = {},
    // [v177] 静默重登开关状态与回调（挨着静默同步开关）
    silentReloginEnabled: Boolean = false,
    onSilentReloginChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val scrollState = rememberScrollState()

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(320.dp)
            ) {
                SettingsDrawerContent(
                    settings = settings,
                    calendarSyncState = calendarSyncState,
                    deviceCalendars = deviceCalendars,
                    onRefreshCalendars = onRefreshCalendars,
                    onSettingsChange = onSettingsChange,
                    onCalendarSyncClick = onCalendarSyncClick,
                    onDeleteCalendarClick = onDeleteCalendarClick,
                    onRequestCalendarPermission = onRequestCalendarPermission,
                    onClearData = onClearData,
                    currentSemester = currentSemester,
                    currentCampusName = currentCampusName,
                    onSemesterClick = onSemesterClick,
                    onCampusClick = onCampusClick,
                    onExportLogsClick = onExportLogsClick,
                    onExportCourseDataClick = onExportCourseDataClick,
                    onCheckInAssistClick = onCheckInAssistClick,
                    scheduleStats = scheduleStats,
                    silentSyncEnabled = silentSyncEnabled,
                    onSilentSyncChange = onSilentSyncChange,
                    silentReloginEnabled = silentReloginEnabled,
                    onSilentReloginChange = onSilentReloginChange,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                )
            }
        },
        content = content
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDrawerContent(
    settings: ReminderSettings,
    calendarSyncState: CalendarSyncState,
    deviceCalendars: List<CalendarSyncService.DeviceCalendarInfo>,
    onRefreshCalendars: () -> Unit,
    onSettingsChange: (ReminderSettings) -> Unit,
    onCalendarSyncClick: () -> Unit,
    onDeleteCalendarClick: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onClearData: () -> Unit = {},
    currentSemester: String = "",
    currentCampusName: String = "",
    onSemesterClick: () -> Unit = {},
    onCampusClick: () -> Unit = {},
    onExportLogsClick: () -> Unit = {},
    onExportCourseDataClick: () -> Unit = {},
    onCheckInAssistClick: () -> Unit = {},
    // [v124] 本学期课表统计
    scheduleStats: ScheduleStats = ScheduleStats(0.0, 0, 0, 0),
    // [v125] 静默同步开关
    silentSyncEnabled: Boolean = true,
    onSilentSyncChange: (Boolean) -> Unit = {},
    // [v177] 静默重登开关（构建层 S3a「开关与清除」）
    silentReloginEnabled: Boolean = false,
    onSilentReloginChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(16.dp)
    ) {
        // 标题
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ===== 课表区 =====
        Text(
            text = "课表",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSemesterClick() }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "学期",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = currentSemester.ifBlank { "未选择" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCampusClick() }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "校区",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = currentCampusName.ifBlank { "未选择" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // [v114] 签到辅助入口
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckInAssistClick() }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.LocationOn,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "签到辅助",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.weight(1f))
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // [v124] ===== 课表统计区 =====（总学分 / 门数 / 总学时 / 水课，纯展示）
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StatCell(value = formatStatCredit(scheduleStats.totalCredits), label = "总学分")
            StatCell(value = scheduleStats.courseCount.toString(), label = "课程门数")
            StatCell(value = scheduleStats.totalNodes.toString(), label = "总学时")
            StatCell(value = scheduleStats.waterCourseCount.toString(), label = "水课")
        }

        // [v125] 静默同步开关（独立开关由用户控制；文案注明 cookie 窗口限制，grill-W01 Q2 预期管理）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSilentSyncChange(!silentSyncEnabled) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "进 App 自动检查课表更新",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "检测到变化时询问是否更新；需近期登录过教务系统后生效",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = silentSyncEnabled,
                onCheckedChange = { onSilentSyncChange(it) }
            )
        }

        // [v177] 静默重登开关（构建层 S3a「开关与清除」）：保存成功才开；关闭立即清除密码。
        // 打开时若没保存过密码，界面模型会弹告知与输入框，开关在保存成功后才变成开
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSilentReloginChange(!silentReloginEnabled) }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "登录过期后自动重新登录",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "保存教务密码后生效；关闭即清除",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = silentReloginEnabled,
                onCheckedChange = { onSilentReloginChange(it) }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Divider()
        Spacer(modifier = Modifier.height(16.dp))

        // ===== 日历同步区 =====
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Settings,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "日历同步",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 系统日历同步开关
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Settings,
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
                    if (enabled) {
                        onRequestCalendarPermission()
                    }
                    onSettingsChange(settings.copy(calendarSyncEnabled = enabled))
                }
            )
        }

        if (settings.calendarSyncEnabled) {
            Spacer(modifier = Modifier.height(16.dp))

            // ===== [v119] 同步目标日历 =====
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
                    imageVector = Icons.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (showCalendarPicker) {
                LaunchedEffect(Unit) { onRefreshCalendars() }
                AlertDialog(
                    onDismissRequest = { showCalendarPicker = false },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { showCalendarPicker = false }) {
                            Text("取消")
                        }
                    },
                    title = { Text("选择同步目标日历") },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState())
                        ) {
                            // 自动（默认）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSettingsChange(settings.copy(calendarId = null))
                                        showCalendarPicker = false
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.calendarId == null,
                                    onClick = {
                                        onSettingsChange(settings.copy(calendarId = null))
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
                            // 设备日历列表
                            deviceCalendars.forEach { cal ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onSettingsChange(settings.copy(calendarId = cal.id))
                                            showCalendarPicker = false
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = settings.calendarId == cal.id,
                                        onClick = {
                                            onSettingsChange(settings.copy(calendarId = cal.id))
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

            // ===== 日历课前提醒 =====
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
                        onSettingsChange(settings.copy(calendarBeforeClassReminderEnabled = enabled))
                    }
                )
            }

            // 课前提醒 -> 提前时间选择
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
                                onSettingsChange(settings.copy(beforeClassReminderMinutes = minutes))
                            },
                            label = { Text("${minutes}分钟") }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // ===== 日历早八提醒 =====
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
                        onSettingsChange(settings.copy(calendarEarlyMorningReminderEnabled = enabled))
                    }
                )
            }

            // 早八提醒 -> 时间选择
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
                        text = "${settings.earlyMorningReminderHour}:${String.format("%02d", settings.earlyMorningReminderMinute)}"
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
                                    onSettingsChange(
                                        settings.copy(
                                            earlyMorningReminderHour = timePickerState.hour,
                                            earlyMorningReminderMinute = timePickerState.minute
                                        )
                                    )
                                    showTimePicker = false
                                }
                            ) {
                                Text("确定")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showTimePicker = false }) {
                                Text("取消")
                            }
                        },
                        title = {
                            Text("选择早八提醒时间")
                        },
                        text = {
                            TimePicker(state = timePickerState)
                        }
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
                onClick = onCalendarSyncClick,
                modifier = Modifier.fillMaxWidth(),
                enabled = calendarSyncState !is CalendarSyncState.Syncing
            ) {
                when (calendarSyncState) {
                    is CalendarSyncState.Syncing -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("同步中...")
                    }
                    else -> {
                        Icon(Icons.Filled.Settings, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("同步课程到日历")
                    }
                }
            }

            // 同步状态提示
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

            // 删除日历按钮
            OutlinedButton(
                onClick = onDeleteCalendarClick,
                modifier = Modifier.fillMaxWidth(),
                enabled = calendarSyncState !is CalendarSyncState.Deleting
            ) {
                when (calendarSyncState) {
                    is CalendarSyncState.Deleting -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("删除中...")
                    }
                    else -> {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("删除日历事件")
                    }
                }
            }

            // 删除状态提示
            when (calendarSyncState) {
                is CalendarSyncState.Deleted -> {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "[OK] 已删除所有日历事件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                else -> {}
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "同步: 添加课程到系统日历\n删除: 移除所有已同步的课程",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(16.dp))
        }

        Spacer(modifier = Modifier.height(8.dp))
        Divider()
        Spacer(modifier = Modifier.height(16.dp))

        // ===== 数据区 =====
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "数据",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = onExportLogsClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Filled.Info, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("导出日志")
        }

        Spacer(modifier = Modifier.height(8.dp))

        // [v120] 导出课程数据（识别后 JSON + 课表数据，ZIP 打包）。[v170] 课表数据替换掉以前的教务原始页面
        OutlinedButton(
            onClick = onExportCourseDataClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Filled.Share, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("导出课程数据")
        }
        Text(
            text = "打包识别后课程(JSON)与课表数据(JSON，课程名与教师名已打码)，当前学期",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        // [清除数据] 清除所有本地课表（保留登录态/偏好）
        var showClearConfirm by remember { mutableStateOf(false) }
        OutlinedButton(
            onClick = { showClearConfirm = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(modifier = Modifier.width(8.dp))
            Text("清除所有课表数据", color = MaterialTheme.colorScheme.error)
        }
        Text(
            text = "删除所有已下载的课表（不影响登录状态和设置）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (showClearConfirm) {
            AlertDialog(
                onDismissRequest = { showClearConfirm = false },
                title = { Text("清除所有课表数据？") },
                text = { Text("将删除所有学期的课表，操作不可撤销。登录状态和设置保留。") },
                confirmButton = {
                    TextButton(onClick = {
                        showClearConfirm = false
                        onClearData()
                    }) { Text("清除", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
                }
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

/** [v124] 统计单元格：数值 + 标签纵向排列 */
@Composable
private fun StatCell(value: String, label: String) {
    Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** [v124] 学分展示：整数不带小数点（如 "18"），非整数保留一位（如 "18.5"） */
private fun formatStatCredit(credits: Double): String {
    return if (credits % 1.0 == 0.0) credits.toInt().toString() else String.format("%.1f", credits)
}
