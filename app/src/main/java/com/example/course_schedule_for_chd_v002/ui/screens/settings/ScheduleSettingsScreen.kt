package com.example.course_schedule_for_chd_v002.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.course_schedule_for_chd_v002.R
import com.example.course_schedule_for_chd_v002.data.remote.parser.ScheduleHtmlParser
import com.example.course_schedule_for_chd_v002.domain.model.Campus
import com.example.course_schedule_for_chd_v002.ui.screens.login.CredentialPromptDialog
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel
import java.util.Locale

/**
 * [v195] 课表设置页（dual-table-drawer-onboarding 契约层 §2.7，构建层 S3）
 *
 * 承接从侧边栏迁出的五项内容：学期选择、校区选择、两个开关、课表统计四个数字。
 * 统计口径固定为合并视图里显示的课；「登录过期后自动重新登录」行为与原抽屉一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleSettingsScreen(
    semester: String,
    viewModel: ScheduleViewModel,
    onNavigateToSemester: (String) -> Unit,
    onNavigateToWebLogin: () -> Unit = {},
    onBack: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val silentSyncEnabled by viewModel.silentSyncEnabled.collectAsStateWithLifecycle()
    val accountSummary by viewModel.accountSummary.collectAsStateWithLifecycle()
    val accountMessage by viewModel.accountMessage.collectAsStateWithLifecycle()
    val credentialPrompt by viewModel.credentialPrompt.prompt.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showSemesterDialog by remember { mutableStateOf(false) }
    var showFetchSemesterDialog by remember { mutableStateOf(false) }
    var showCampusDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var showFullUsername by remember { mutableStateOf(false) }

    LaunchedEffect(accountMessage) {
        accountMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.consumeAccountMessage()
        }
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
                title = { Text("课表设置") }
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
            // 学期
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showSemesterDialog = true }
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
                        text = semester.ifBlank { "未选择" },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 校区
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showCampusDialog = true }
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
                        text = uiState.campus.displayName.ifBlank { "未选择" },
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            // 课表统计（口径：合并视图里显示的课）
            Text(
                text = "课表统计",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatCell(value = formatStatCredit(uiState.scheduleStats.totalCredits), label = "总学分")
                StatCell(value = uiState.scheduleStats.courseCount.toString(), label = "课程门数")
                StatCell(value = uiState.scheduleStats.totalNodes.toString(), label = "总学时")
                StatCell(value = uiState.scheduleStats.waterCourseCount.toString(), label = "水课")
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            // 打开应用时自动检查课表更新
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.setSilentSyncEnabled(!silentSyncEnabled) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "打开应用时自动检查课表",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "发现变化会先问你要不要更新；开启下方自动同步后长期生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = silentSyncEnabled,
                    onCheckedChange = { viewModel.setSilentSyncEnabled(it) }
                )
            }

            // [v209] 学校账号管理卡片（增 / 查 / 改 / 删）
            val statusText = when {
                !accountSummary.suspendedReason.isNullOrBlank() -> when (accountSummary.suspendedReason) {
                    "captcha_required" -> "待验证（需验证码）"
                    "wrong_password" -> "密码有误"
                    "page_changed" -> "登录页变化"
                    else -> "需要重新登录"
                }
                accountSummary.isConfigured -> "已开启自动同步"
                accountSummary.hasAnyResidue -> "有残留登录状态"
                else -> "未添加"
            }
            val statusError = !accountSummary.suspendedReason.isNullOrBlank()

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "学校账号（教务与畅课共用）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (statusError) MaterialTheme.colorScheme.error
                            else if (accountSummary.isConfigured) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // 查：展示学号（可切换遮蔽/明文）、密码加密状态、畅课连接状态
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val displayId = when {
                            accountSummary.username.isBlank() -> "未保存"
                            showFullUsername -> accountSummary.username
                            else -> maskAccountUsername(accountSummary.username)
                        }
                        Text(
                            text = "学号：$displayId",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (accountSummary.username.length > 4) {
                            TextButton(
                                onClick = { showFullUsername = !showFullUsername }
                            ) {
                                Text(if (showFullUsername) "隐藏" else "显示")
                            }
                        }
                    }
                    Text(
                        text = "密码：${if (accountSummary.hasPassword) "已加密保存在本机" else "未保存"} · 畅课：${if (accountSummary.tronClassConnected) "已连接" else "未连接"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 增 / 改 / 删 按钮区
                    if (!accountSummary.isConfigured) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { viewModel.addSchoolAccount() },
                                modifier = Modifier.weight(1.3f)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("添加学校账号")
                            }
                            if (accountSummary.hasAnyResidue) {
                                OutlinedButton(
                                    onClick = { showDeleteAccountDialog = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("清除残留", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.editSchoolAccount() },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("修改账密")
                            }
                            OutlinedButton(
                                onClick = { showDeleteAccountDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("清除账号", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    TextButton(
                        onClick = onNavigateToWebLogin,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("改用网页登录同步（兜底）")
                    }
                }
            }
        }
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text("清除学校账号与登录状态？") },
            text = {
                Text("将清除已保存的学号、加密密码、畅课连接与登录状态，并停止上课时自动查签到。已下载的课表、日历和闹钟设置会保留。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAccountDialog = false
                    showFullUsername = false
                    viewModel.deleteSchoolAccount()
                }) {
                    Text("确认清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) { Text("取消") }
            }
        )
    }

    // 校区选择对话框
    if (showCampusDialog) {
        AlertDialog(
            onDismissRequest = { showCampusDialog = false },
            title = { Text(stringResource(R.string.select_campus)) },
            text = {
                Column {
                    Campus.entries.forEach { campus ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.onCampusChanged(campus)
                                    showCampusDialog = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = campus == uiState.campus,
                                onClick = {
                                    viewModel.onCampusChanged(campus)
                                    showCampusDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(campus.displayName)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCampusDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // 学期选择对话框
    if (showSemesterDialog) {
        AlertDialog(
            onDismissRequest = { showSemesterDialog = false },
            title = { Text("选择学期") },
            text = {
                Column {
                    uiState.allSemesters.forEach { sem ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showSemesterDialog = false
                                    onNavigateToSemester(sem)
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = sem == semester,
                                onClick = {
                                    showSemesterDialog = false
                                    onNavigateToSemester(sem)
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(sem)
                        }
                    }
                    if (uiState.allSemesters.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        TextButton(
                            onClick = {
                                showSemesterDialog = false
                                showFetchSemesterDialog = true
                                viewModel.fetchRemoteSemesterOptions()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.fetch_other_semester))
                        }
                    }
                    if (uiState.allSemesters.isEmpty()) {
                        Text(
                            text = "暂无本地学期，请点「同步」获取当前学期课表",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSemesterDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // 获取其它学期二级对话框
    if (showFetchSemesterDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!uiState.isFetchingSemester) showFetchSemesterDialog = false
            },
            title = { Text(stringResource(R.string.fetch_other_semester)) },
            text = {
                Box {
                    if (uiState.isFetchingSemester && uiState.remoteSemesterOptions.isEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(stringResource(R.string.fetching_semester_list))
                        }
                    } else {
                        Column {
                            uiState.remoteSemesterOptions.forEach { opt ->
                                val localStr = ScheduleHtmlParser.parseSemesterString(opt.label) ?: opt.label
                                val isInDb = localStr in uiState.allSemesters
                                val isCurrent = localStr == semester
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isInDb || uiState.isFetchingSemester) Modifier
                                            else Modifier.clickable {
                                                viewModel.fetchSpecifiedSemester(opt.remoteId, localStr) { newSem, count ->
                                                    showFetchSemesterDialog = false
                                                    Toast.makeText(context, "已获取 $newSem，$count 门课程", Toast.LENGTH_SHORT).show()
                                                    onNavigateToSemester(newSem)
                                                }
                                            }
                                        )
                                        .padding(vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = opt.label,
                                        color = if (isInDb) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = when {
                                            isCurrent -> stringResource(R.string.current_label)
                                            isInDb -> stringResource(R.string.in_database)
                                            else -> ""
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                            }
                            if (uiState.isFetchingSemester && uiState.remoteSemesterOptions.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 12.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.fetching_course_table))
                                }
                            }
                            uiState.fetchSemesterError?.let { err ->
                                Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showFetchSemesterDialog = false },
                    enabled = !uiState.isFetchingSemester
                ) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // 登录过期后自动重新登录的告知与输入框（与登录页共用同一个控制器）
    CredentialPromptDialog(
        prompt = credentialPrompt,
        onAgree = viewModel.credentialPrompt::onNoticeAgreed,
        onDecline = viewModel.credentialPrompt::onNoticeDeclined,
        onClose = viewModel.credentialPrompt::onInputClosed,
        onSubmit = viewModel.credentialPrompt::onSubmitted,
        inSettings = true
    )
}

@Composable
private fun StatCell(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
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

private fun formatStatCredit(credits: Double): String {
    return if (credits % 1.0 == 0.0) credits.toInt().toString() else String.format(Locale.getDefault(), "%.1f", credits)
}

/** [v209] 默认遮蔽学号中间部分，避免截图或借机时直接暴露完整学号 */
internal fun maskAccountUsername(username: String): String {
    val clean = username.trim()
    if (clean.length <= 4) return clean
    if (clean.length <= 6) return clean.take(2) + "*".repeat(clean.length - 3) + clean.takeLast(1)
    return clean.take(4) + "*".repeat(clean.length - 6) + clean.takeLast(2)
}
