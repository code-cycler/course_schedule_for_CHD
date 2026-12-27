package com.example.course_schedule_for_chd_v002.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.course_schedule_for_chd_v002.domain.model.Exam
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * [v210] 课表页顶部醒目考试倒计时卡片（最近一场未结束考试）。
 * 临考 7 天内使用高亮配色，24 小时内额外提供一键「设闹钟」按钮。
 */
@Composable
fun ExamCountdownCard(
    exams: List<Exam>,
    onOpenExams: () -> Unit,
    onSetClockAlarm: (Exam) -> Unit,
    modifier: Modifier = Modifier,
    now: LocalDateTime = LocalDateTime.now()
) {
    val upcoming = exams
        .filterNot { it.isFinished(now) }
        .sortedWith(compareBy({ it.examDate }, { it.startTime }))
    val next = upcoming.firstOrNull() ?: return

    val urgent = next.isWithinDays(7, now)
    val within24h = next.isWithin24Hours(now)
    val containerColor = when {
        within24h -> MaterialTheme.colorScheme.errorContainer
        urgent -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = when {
        within24h -> MaterialTheme.colorScheme.onErrorContainer
        urgent -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val borderColor = when {
        within24h -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
        urgent -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    }

    val countdownText = formatExamCountdown(next, now)
    val dateLabel = next.examDate.format(DateTimeFormatter.ofPattern("M/d")) + " " + dayOfWeekShort(next.examDate)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clickable(onClick = onOpenExams)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.DateRange,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = countdownText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                    if (upcoming.size > 1) {
                        Text(
                            text = "共 ${upcoming.size} 场待考",
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.75f)
                        )
                    }
                }
                Text(
                    text = next.courseName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildList {
                    add("$dateLabel ${next.timeRangeText()}")
                    val loc = next.shortLocationText()
                    if (loc.isNotBlank()) add(loc)
                }.joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (within24h) {
                Spacer(modifier = Modifier.width(6.dp))
                AssistChip(
                    onClick = { onSetClockAlarm(next) },
                    label = { Text("设闹钟", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Notifications,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                )
            }
        }
    }
}

private fun formatExamCountdown(exam: Exam, now: LocalDateTime): String {
    if (!exam.startDateTime.isAfter(now)) return "正在考试"
    val hoursLeft = ChronoUnit.HOURS.between(now, exam.startDateTime)
    val daysDiff = ChronoUnit.DAYS.between(now.toLocalDate(), exam.examDate)
    return when {
        hoursLeft < 1 -> {
            val mins = ChronoUnit.MINUTES.between(now, exam.startDateTime).coerceAtLeast(1)
            "${mins} 分钟后开考"
        }
        daysDiff == 0L -> "今天 ${exam.startTime.toString().take(5)} 开考"
        daysDiff == 1L -> "明天 ${exam.startTime.toString().take(5)} 开考"
        else -> "还有 $daysDiff 天"
    }
}

private fun dayOfWeekShort(date: LocalDate): String = when (date.dayOfWeek.value) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    else -> "周日"
}
