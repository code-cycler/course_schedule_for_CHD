package com.example.course_schedule_for_chd_v002.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * [v195] 侧边栏目录项（dual-table-drawer-onboarding 契约层 §2.7，构建层 S3）
 *
 * S3 阶段目录只有四项：课表设置、提醒与日历、签到辅助、数据；
 * S4 接入引导页后补「上手引导」，排在签到辅助之后、数据之前。
 */
enum class SettingsMenuEntry(val label: String) {
    SCHEDULE_SETTINGS("课表设置"),
    EXAMS("考试安排"),
    REMINDERS_CALENDAR("提醒与日历"),
    CHECK_IN_ASSIST("签到辅助"),
    ONBOARDING("上手引导"),
    DATA("数据"),
}

/** [v195] 按当前阶段返回固定顺序的目录项 */
fun settingsMenuEntries(includeOnboarding: Boolean = false): List<SettingsMenuEntry> = buildList {
    add(SettingsMenuEntry.SCHEDULE_SETTINGS)
    add(SettingsMenuEntry.EXAMS)
    add(SettingsMenuEntry.REMINDERS_CALENDAR)
    add(SettingsMenuEntry.CHECK_IN_ASSIST)
    if (includeOnboarding) add(SettingsMenuEntry.ONBOARDING)
    add(SettingsMenuEntry.DATA)
}

/**
 * [v195] 侧边栏目录抽屉（原 882 行设置抽屉已瘦身为纯目录）
 *
 * 侧边栏里不再放开关、按钮、统计数字和状态文字。
 * 「课表设置」右侧用灰字显示当前学期和校区。
 */
@Composable
fun SettingsDrawer(
    drawerState: DrawerState,
    currentSemester: String = "",
    currentCampusName: String = "",
    onScheduleSettingsClick: () -> Unit = {},
    onExamsClick: () -> Unit = {},
    onRemindersCalendarClick: () -> Unit = {},
    onCheckInAssistClick: () -> Unit = {},
    onOnboardingClick: (() -> Unit)? = null,
    onDataClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val entries = settingsMenuEntries(includeOnboarding = onOnboardingClick != null)
    val drawerScope = rememberCoroutineScope()
    val summary = listOfNotNull(
        currentSemester.takeIf { it.isNotBlank() },
        currentCampusName.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    // [v212] 抽屉展开时拦截系统返回键，先收起抽屉而不是退出应用或弹空导航栈
    BackHandler(enabled = drawerState.isOpen) {
        drawerScope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(300.dp)
            ) {
                Column(modifier = Modifier.padding(vertical = 16.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "目录",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    entries.forEach { entry ->
                        val (icon, onClick, trailingText) = when (entry) {
                            SettingsMenuEntry.SCHEDULE_SETTINGS -> Triple(
                                Icons.Filled.Settings,
                                onScheduleSettingsClick,
                                summary.ifBlank { null },
                            )
                            SettingsMenuEntry.EXAMS -> Triple(
                                Icons.Filled.DateRange,
                                onExamsClick,
                                null,
                            )
                            SettingsMenuEntry.REMINDERS_CALENDAR -> Triple(
                                Icons.Filled.DateRange,
                                onRemindersCalendarClick,
                                null,
                            )
                            SettingsMenuEntry.CHECK_IN_ASSIST -> Triple(
                                Icons.Filled.LocationOn,
                                onCheckInAssistClick,
                                null,
                            )
                            SettingsMenuEntry.ONBOARDING -> Triple(
                                Icons.Filled.Info,
                                onOnboardingClick ?: {},
                                null,
                            )
                            SettingsMenuEntry.DATA -> Triple(
                                Icons.Filled.Info,
                                onDataClick,
                                null,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onClick)
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = if (trailingText != null) Modifier else Modifier.weight(1f)
                            )
                            if (trailingText != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = trailingText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        content = content
    )
}
