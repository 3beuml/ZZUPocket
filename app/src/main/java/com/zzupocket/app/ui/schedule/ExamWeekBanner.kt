package com.zzupocket.app.ui.schedule

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.grouped
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 课表页的「本周考试」摘要条。
 *
 * 为什么做成一行而不是让考试进网格：考试是**一次性、精确时刻**的事件
 * （9:00–11:00 这种），和「按节次重复的课」不是同一维度；直接画进网格会与课程块重叠。
 * 这里只做「告知 + 入口」——告诉用户这周有几场考试，点开看详情。
 *
 * 宽度预算：一行文字（「本周 N 场考试」+ 最近一场的时间），课表列宽本来就很紧张，
 * 所以不放缩略信息，只留计数。
 */
@Composable
internal fun ExamWeekBanner(
    exams: List<Exam>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    if (exams.isEmpty()) return
    val nearest = exams.firstOrNull()
    val dateText = nearest?.date?.let { formatExamDate(it) }.orEmpty()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "本周 ${exams.size} 场考试",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
            if (dateText.isNotEmpty() && nearest?.startTime != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$dateText ${nearest.startTime} · ${nearest.courseName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = "查看",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 「本周考试」详情弹层：一次列全，含待排定分组。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExamListSheet(
    title: String,
    exams: List<Exam>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (exams.isEmpty()) {
                Text(
                    "暂无考试安排",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            val groups = exams.grouped()
            groups.scheduled.forEach { ExamRow(it) }
            if (groups.pending.isNotEmpty()) {
                Text(
                    "待排定",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                groups.pending.forEach { ExamRow(it) }
            }
        }
    }
}

@Composable
private fun ExamRow(exam: Exam) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = exam.displayTitle,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        val timeText = buildString {
            exam.date?.let { append(formatExamDate(it)) }
            if (exam.startTime != null && exam.endTime != null) {
                if (isNotEmpty()) append(" · ")
                append("${exam.startTime}-${exam.endTime}")
            } else if (isNotEmpty()) {
                append(" · 时间待定")
            } else {
                append("时间待定")
            }
        }
        Text(
            text = listOfNotNull(timeText, exam.placeAndSeat).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val ExamDateFormatter = DateTimeFormatter.ofPattern("M月d日")

internal fun formatExamDate(date: LocalDate): String = date.format(ExamDateFormatter)
