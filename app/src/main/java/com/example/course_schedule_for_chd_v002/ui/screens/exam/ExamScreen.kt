package com.example.course_schedule_for_chd_v002.ui.screens.exam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import com.example.course_schedule_for_chd_v002.domain.model.ExamReminderSettings
import com.example.course_schedule_for_chd_v002.service.exam.ExamReminderScheduler
import org.koin.androidx.compose.koinViewModel
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * [v210] 考试安排页：
 * - 真机只读探测教务考试页结构（先抓真实样本，再写解析器）
 * - 手动增删改考试信息（立即驱动顶部倒计时卡、课表时间刻度卡、本地提醒、日历同步）
 * - 考前提醒配置（应用内本地通知 + 系统日历同步 + 24 小时内临考手机时钟）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamScreen(
    onBack: () -> Unit,
    onNavigateToLogin: () -> Unit,
    viewModel: ExamViewModel = koinViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val now = LocalDateTime.now()

    var editingExam by remember { mutableStateOf<Exam?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showShareConfirm by remember { mutableStateOf<File?>(null) }
    var deletingExam by remember { mutableStateOf<Exam?>(null) }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.READ_CALENDAR] == true &&
            result[Manifest.permission.WRITE_CALENDAR] == true
        if (granted) {
            viewModel.syncExamsToCalendar()
        } else {
            Toast.makeText(context, "未授予日历权限，无法同步考试到系统日历", Toast.LENGTH_SHORT).show()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(context, "未授予通知权限，考前提醒可能无法弹出", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(uiState.message) {
        uiState.message?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.consumeMessage()
        }
    }

    val upcoming = uiState.exams.filterNot { it.isFinished(now) }
    val finished = uiState.exams.filter { it.isFinished(now) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = { Text("考试安排") },
                actions = {
                    IconButton(
                        onClick = { viewModel.runExamPageProbe() },
                        enabled = !uiState.isProbing
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = "探测教务考试页")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editingExam = null
                showEditor = true
            }) {
                Icon(Icons.Filled.Add, contentDescription = "添加考试")
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. 从教务抓取考试卡片（附只读结构探测备查）
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "同步教务考试安排",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "自动抓取期末/期中全部已排考科目，更新不会删除你手动添加的考试。时间未安排的科目会自动跳过。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        Button(
                            onClick = { viewModel.syncExamsFromEams() },
                            enabled = !uiState.isSyncingFromEams
                        ) {
                            if (uiState.isSyncingFromEams) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("同步中…")
                            } else {
                                Text("从教务同步考试")
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.runExamPageProbe() },
                            enabled = !uiState.isProbing
                        ) {
                            Text(if (uiState.isProbing) "探测中…" else "探测结构")
                        }
                        val report = uiState.probeReport
                        if (report?.summaryFile != null) {
                            OutlinedButton(onClick = { showShareConfirm = report.summaryFile }) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("导出摘要")
                            }
                        }
                        if (report?.needsLogin == true || uiState.needsLogin) {
                            TextButton(onClick = onNavigateToLogin) {
                                Text("去网页登录")
                            }
                        }
                    }

                    uiState.probeReport?.let { report ->
                        HorizontalDivider()
                        Text(
                            text = report.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        report.steps.forEach { step ->
                            Text(
                                text = "• ${step.label}：HTTP ${step.httpCode ?: "失败"}，长度 ${step.htmlLength}，" +
                                    "表格 ${step.tableHeaders.size} 个（行 ${step.tableRowCounts.joinToString("/")}）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (step.tableHeaders.isNotEmpty()) {
                                Text(
                                    text = "  表头：${step.tableHeaders.first().joinToString(" | ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (step.selectSummary.isNotEmpty()) {
                                Text(
                                    text = "  下拉框：${step.selectSummary.joinToString("；")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 2. 考前提醒设置卡片
            val settings = uiState.reminderSettings
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "应用内考前提醒",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "到点发本地通知提醒，点开直达本页",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.localNotifyEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                viewModel.updateReminderSettings(settings.copy(localNotifyEnabled = enabled))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ExamReminderSettings.AVAILABLE_LEADS.forEach { (minutes, label) ->
                            FilterChip(
                                selected = minutes in settings.leadMinutes,
                                onClick = { viewModel.toggleLeadMinute(minutes) },
                                label = { Text(label) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                val hasCal = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                                if (hasCal) {
                                    viewModel.syncExamsToCalendar()
                                } else {
                                    calendarPermissionLauncher.launch(
                                        arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                                    )
                                }
                            },
                            enabled = !uiState.isSyncingCalendar
                        ) {
                            Text(if (uiState.isSyncingCalendar) "同步中…" else "同步考试到系统日历")
                        }
                    }
                    Text(
                        text = "同步到系统日历后，桌面日程小组件会一起显示考试。临考 24 小时内的场次可点下方「设闹钟」加入手机时钟。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 3. 即将考试列表
            Text(
                text = "即将考试（${upcoming.size}）",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (upcoming.isEmpty()) {
                Text(
                    text = "暂无待考记录。可点右下角「+」先添加一场，体验倒计时卡片、课表时间刻度映射与考前提醒。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                upcoming.forEach { exam ->
                    ExamListCard(
                        exam = exam,
                        now = now,
                        onEdit = {
                            editingExam = exam
                            showEditor = true
                        },
                        onDelete = { deletingExam = exam },
                        onSetClockAlarm = {
                            val intent = ExamReminderScheduler.buildOneTimeClockIntent(
                                exam = exam,
                                advanceMinutes = settings.clockAlarmAdvanceMinutes
                            )
                            if (intent == null) {
                                Toast.makeText(context, "距离闹钟时间超过 24 小时或已过，暂无法加入手机时钟", Toast.LENGTH_SHORT).show()
                            } else {
                                runCatching { context.startActivity(intent) }.onFailure {
                                    Toast.makeText(context, "未找到可用的手机时钟应用", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                }
            }

            if (finished.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "已结束（${finished.size}）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                finished.forEach { exam ->
                    ExamListCard(
                        exam = exam,
                        now = now,
                        onEdit = {
                            editingExam = exam
                            showEditor = true
                        },
                        onDelete = { deletingExam = exam },
                        onSetClockAlarm = {}
                    )
                }
            }
            Spacer(modifier = Modifier.height(64.dp))
        }
    }

    if (showEditor) {
        ExamEditorDialog(
            initial = editingExam,
            defaultSemester = uiState.currentSemester,
            onDismiss = { showEditor = false },
            onSave = { exam ->
                showEditor = false
                viewModel.saveExam(exam)
            }
        )
    }

    deletingExam?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingExam = null },
            title = { Text("删除这场考试？") },
            text = { Text("将删除「${target.courseName}」，并取消它对应的本地考前提醒。") },
            confirmButton = {
                TextButton(onClick = {
                    deletingExam = null
                    viewModel.deleteExam(target.id)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingExam = null }) { Text("取消") }
            }
        )
    }

    showShareConfirm?.let { file ->
        AlertDialog(
            onDismissRequest = { showShareConfirm = null },
            title = { Text("导出探测摘要？") },
            text = { Text("摘要不含密码与登录态，仅含接口状态、表头与下拉框名。确认后再分享。") },
            confirmButton = {
                TextButton(onClick = {
                    showShareConfirm = null
                    runCatching {
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "分享考试页探测摘要"))
                    }.onFailure {
                        Toast.makeText(context, "导出失败", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("确认导出") }
            },
            dismissButton = {
                TextButton(onClick = { showShareConfirm = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ExamListCard(
    exam: Exam,
    now: LocalDateTime,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onSetClockAlarm: () -> Unit
) {
    val finished = exam.isFinished(now)
    val urgent = exam.isWithinDays(7, now)
    val within24h = exam.isWithin24Hours(now)
    val container = when {
        finished -> MaterialTheme.colorScheme.surfaceContainerLowest
        within24h -> MaterialTheme.colorScheme.errorContainer
        urgent -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = container,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = exam.courseName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Row {
                    IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Text(
                text = "${exam.examDate}  ${exam.timeRangeText()}",
                style = MaterialTheme.typography.bodySmall
            )
            val detail = buildList {
                if (exam.location.isNotBlank()) add("地点：${exam.location}")
                if (exam.seatNumber.isNotBlank()) add("座位：${exam.seatNumber}")
                if (exam.examType.isNotBlank()) add(exam.examType)
            }.joinToString(" · ")
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (within24h) {
                TextButton(onClick = onSetClockAlarm) {
                    Icon(Icons.Filled.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("24 小时内临考：一键加手机时钟")
                }
            }
        }
    }
}

@Composable
private fun ExamEditorDialog(
    initial: Exam?,
    defaultSemester: String,
    onDismiss: () -> Unit,
    onSave: (Exam) -> Unit
) {
    val dateFmt = remember { DateTimeFormatter.ISO_LOCAL_DATE }
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }

    var courseName by remember(initial) { mutableStateOf(initial?.courseName.orEmpty()) }
    var dateText by remember(initial) { mutableStateOf((initial?.examDate ?: LocalDate.now().plusDays(1)).format(dateFmt)) }
    var startText by remember(initial) { mutableStateOf((initial?.startTime ?: LocalTime.of(9, 0)).format(timeFmt)) }
    var endText by remember(initial) { mutableStateOf((initial?.endTime ?: LocalTime.of(11, 0)).format(timeFmt)) }
    var location by remember(initial) { mutableStateOf(initial?.location.orEmpty()) }
    var seat by remember(initial) { mutableStateOf(initial?.seatNumber.orEmpty()) }
    var examType by remember(initial) { mutableStateOf(initial?.examType.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加考试" else "编辑考试") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = courseName,
                    onValueChange = { courseName = it },
                    label = { Text("课程名称") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("日期（如 2027-01-05）") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = { startText = it },
                        label = { Text("开始 09:00") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = { endText = it },
                        label = { Text("结束 11:00") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("考场地点（选填）") },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = seat,
                        onValueChange = { seat = it },
                        label = { Text("座位号") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = examType,
                        onValueChange = { examType = it },
                        label = { Text("类型(期末)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val name = courseName.trim()
                val date = runCatching { LocalDate.parse(dateText.trim(), dateFmt) }.getOrNull()
                val start = runCatching { LocalTime.parse(startText.trim(), timeFmt) }.getOrNull()
                val end = runCatching { LocalTime.parse(endText.trim(), timeFmt) }.getOrNull()
                when {
                    name.isEmpty() -> error = "请填写课程名称"
                    date == null -> error = "日期格式应为 YYYY-MM-DD"
                    start == null || end == null -> error = "时间格式应为 HH:mm"
                    !end.isAfter(start) -> error = "结束时间需晚于开始时间"
                    else -> onSave(
                        Exam(
                            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                            courseName = name,
                            examDate = date,
                            startTime = start,
                            endTime = end,
                            location = location.trim(),
                            seatNumber = seat.trim(),
                            examType = examType.trim(),
                            semester = initial?.semester?.ifBlank { defaultSemester } ?: defaultSemester,
                            source = initial?.source ?: Exam.SOURCE_MANUAL
                        )
                    )
                }
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
