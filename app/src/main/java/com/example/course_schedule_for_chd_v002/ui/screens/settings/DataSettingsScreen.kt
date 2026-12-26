package com.example.course_schedule_for_chd_v002.ui.screens.settings

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.course_schedule_for_chd_v002.ui.components.CourseDataExportDialog
import com.example.course_schedule_for_chd_v002.ui.components.LogExportDialog
import com.example.course_schedule_for_chd_v002.ui.screens.schedule.ScheduleViewModel
import com.example.course_schedule_for_chd_v002.util.AppLogger
import com.example.course_schedule_for_chd_v002.util.CourseDataExporter
import com.example.course_schedule_for_chd_v002.util.LogExporter
import kotlinx.coroutines.launch
import java.io.File

/**
 * [v196] 数据页（dual-table-drawer-onboarding 契约层 §2.7，构建层 S3）
 *
 * 只放三个按钮：导出日志、导出课程数据、清除所有课表数据。
 * 不放版本号和隐私说明。清除确认框与导出对话框沿用既有组件与行为。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataSettingsScreen(
    semester: String,
    viewModel: ScheduleViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showLogExportDialog by remember { mutableStateOf(false) }
    var logExportResult by remember { mutableStateOf<LogExporter.ExportResult?>(null) }
    var isExportingLogs by remember { mutableStateOf(false) }

    var showCourseDataExportDialog by remember { mutableStateOf(false) }
    var courseDataExportResult by remember { mutableStateOf<CourseDataExporter.ExportResult?>(null) }
    var isExportingCourseData by remember { mutableStateOf(false) }

    var showClearConfirm by remember { mutableStateOf(false) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }

    val logSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        uri?.let {
            val file = pendingSaveFile
            if (file != null && file.exists()) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    }
                    AppLogger.i("DataSettingsScreen", "[保存] 日志已保存到: $uri")
                } catch (e: Exception) {
                    AppLogger.e("DataSettingsScreen", "[保存] 保存日志失败", e)
                }
            }
            pendingSaveFile = null
        }
    }

    val courseDataSaveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        uri?.let {
            val file = pendingSaveFile
            if (file != null && file.exists()) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        file.inputStream().use { input -> input.copyTo(output) }
                    }
                    AppLogger.i("DataSettingsScreen", "[保存] 课程数据已保存到: $uri")
                } catch (e: Exception) {
                    AppLogger.e("DataSettingsScreen", "[保存] 保存课程数据失败", e)
                }
            }
            pendingSaveFile = null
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
                title = { Text("数据") }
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
            OutlinedButton(
                onClick = { showLogExportDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Info, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("导出日志")
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = { showCourseDataExportDialog = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("导出课程数据")
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "打包识别后课程(JSON)与课表数据(JSON，课程名与教师名已打码)，当前学期",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = { showClearConfirm = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.width(8.dp))
                Text("清除所有课表数据", color = MaterialTheme.colorScheme.error)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "删除所有已下载的课表（不影响登录状态和设置）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清除所有课表数据？") },
            text = { Text("将删除所有学期的课表，操作不可撤销。登录状态和设置保留。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearAllSchedules()
                    Toast.makeText(context, "课表已清除", Toast.LENGTH_SHORT).show()
                }) {
                    Text("清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            }
        )
    }

    if (showLogExportDialog) {
        LogExportDialog(
            isExporting = isExportingLogs,
            result = logExportResult,
            onExport = {
                isExportingLogs = true
                logExportResult = null
                scope.launch {
                    logExportResult = LogExporter.exportLogs(context)
                    isExportingLogs = false
                }
            },
            onShare = { file ->
                try {
                    val shareIntent = LogExporter.shareLogFile(context, file)
                    context.startActivity(Intent.createChooser(shareIntent, "分享日志"))
                } catch (e: Exception) {
                    AppLogger.e("DataSettingsScreen", "分享日志失败", e)
                }
            },
            onSave = { file ->
                pendingSaveFile = file
                logSaveLauncher.launch(file.name)
            },
            onDismiss = {
                showLogExportDialog = false
                logExportResult = null
            }
        )
    }

    if (showCourseDataExportDialog) {
        CourseDataExportDialog(
            semester = semester,
            isExporting = isExportingCourseData,
            result = courseDataExportResult,
            onExport = {
                isExportingCourseData = true
                courseDataExportResult = null
                scope.launch {
                    // [v194] 导出全量记录（不过滤「不上」，不受当前视图影响）
                    courseDataExportResult = CourseDataExporter.exportCourseData(
                        context, semester, viewModel.getAllCoursesForExport()
                    )
                    isExportingCourseData = false
                }
            },
            onShare = { file ->
                try {
                    val shareIntent = CourseDataExporter.shareCourseDataFile(context, file)
                    context.startActivity(Intent.createChooser(shareIntent, "分享课程数据"))
                } catch (e: Exception) {
                    AppLogger.e("DataSettingsScreen", "分享课程数据失败", e)
                }
            },
            onSave = { file ->
                pendingSaveFile = file
                courseDataSaveLauncher.launch(file.name)
            },
            onDismiss = {
                showCourseDataExportDialog = false
                courseDataExportResult = null
            }
        )
    }
}
