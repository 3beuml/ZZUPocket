package com.zzupocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** 周期切换：日 / 周 / 月 / 年 / 全部 / 自定。 */
@Composable
internal fun PeriodTabs(current: StatsPeriod, onPick: (StatsPeriod) -> Unit) {
    val entries = StatsPeriod.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, p ->
            SegmentedButton(
                selected = current == p,
                onClick = { onPick(p) },
                shape = SegmentedButtonDefaults.itemShape(index, entries.size),
            ) { Text(p.label, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

/** 周期导航：上一周期 / 周期标签 / 下一周期 / 「今天」。 */
@Composable
internal fun PeriodNavigator(
    period: StatsPeriod,
    anchor: LocalDate,
    today: LocalDate,
    onShift: (Int) -> Unit,
    onToday: () -> Unit,
) {
    val fmt = remember { DateTimeFormatter.ofPattern("M月d日") }
    val label = remember(period, anchor) {
        when (period) {
            StatsPeriod.DAY -> "${anchor.monthValue}月${anchor.dayOfMonth}日 ${anchor.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)}"
            StatsPeriod.WEEK -> {
                val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val end = start.plusDays(6)
                "${start.format(fmt)}–${end.format(fmt)}"
            }
            StatsPeriod.MONTH -> "${anchor.year}年${anchor.monthValue}月"
            StatsPeriod.YEAR -> "${anchor.year}年"
            StatsPeriod.ALL -> ""
            StatsPeriod.CUSTOM -> ""
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onShift(-1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一周期")
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        IconButton(onClick = { onShift(1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一周期")
        }
        if (anchor != today) {
            TextButton(onClick = onToday) { Text("今天") }
        }
    }
}

/** 自定义范围的起止日期行。 */
@Composable
internal fun CustomRangeRow(
    start: LocalDate,
    end: LocalDate,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit,
) {
    val fmt = remember { DateTimeFormatter.ofPattern("M月d日") }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = onPickStart) { Text(start.format(fmt)) }
        Text("至", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onPickEnd) { Text(end.format(fmt)) }
    }
}

/** 单日选择弹窗（M3 DatePicker）。返回本地日期（按 UTC 解析 DatePicker 的毫秒值，与补录日期选择一致）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toEpochDay() * 86_400_000L,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { ms ->
                    onPick(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate())
                } ?: onDismiss()
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) { DatePicker(state = state) }
}
