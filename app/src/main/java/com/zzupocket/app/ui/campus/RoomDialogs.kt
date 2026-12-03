package com.zzupocket.app.ui.campus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.RoomRow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** 长按教室号：看接口原始字段（排查"显示成一串数字"这类问题时一眼定位） */
@Composable
internal fun RawRoomDialog(room: RoomRow, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("接口原始字段") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RawLine("教室 id", room.id.toString())
                RawLine("nameZh", room.rawNameZh.ifBlank { "（空）" })
                RawLine("code", room.rawCode.ifBlank { "（空）" })
                RawLine("buildingId", room.buildingId.toString())
                RawLine("楼栋（字典）", room.buildingName)
                RawLine("校区", room.campusName.ifBlank { "（空）" })
                RawLine("当天占用条数", room.occupiedCount.toString())
                RawLine("显示的房间号", room.code)
                // 「nameZh 优先、code 兜底」是解析口径的备忘，写给开发者看的，不进用户界面
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
internal fun RawLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(96.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            ),
        )
    }
}

/** 日历：只允许在当前学期内选（翻到假期会看到空表，容易误以为坏了） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoomDatePickerDialog(
    initial: LocalDate,
    range: Pair<LocalDate, LocalDate>?,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectable = remember(range) {
        if (range == null) {
            DatePickerDefaults.AllDates
        } else {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val day = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    return !day.isBefore(range.first) && !day.isAfter(range.second)
                }

                override fun isSelectableYear(year: Int): Boolean =
                    year >= range.first.year && year <= range.second.year
            }
        }
    }
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = selectable,
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    onDismiss()
                },
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) {
        DatePicker(state = pickerState, title = null)
    }
}
