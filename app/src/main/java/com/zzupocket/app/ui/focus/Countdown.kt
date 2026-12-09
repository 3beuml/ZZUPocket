package com.zzupocket.app.ui.focus

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.Countdown
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
internal fun CountdownRow(countdowns: List<Countdown>, enabled: Boolean, onManage: () -> Unit) {
    if (!enabled) return
    val today0 = remember {
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
    val nearest = countdowns
        .filter { it.targetEpochMs >= today0 }
        .minByOrNull { it.targetEpochMs } ?: return
    val days = ((nearest.targetEpochMs - today0) / 86_400_000L).toInt()
    val dayText = if (days == 0) "就是今天" else "还有 $days 天"
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "距「${nearest.title}」",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = dayText,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        TextButton(onClick = onManage) { Text("管理") }
    }
}

/** 倒计时管理（D13）：增删 + 整体开关；日期用系统 DatePicker */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CountdownManageDialog(
    countdowns: List<Countdown>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onAdd: (String, Long) -> Unit,
    onRemove: (Long) -> Unit,
    onToggleAll: (Boolean) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var pickedDate by remember { mutableStateOf<LocalDate?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    val zone = remember { ZoneId.systemDefault() }
    val dateFmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("倒计时") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SwitchRow("显示倒计时", enabled) { onToggleAll(it) }
                if (countdowns.isEmpty()) {
                    Text(
                        text = "还没有倒计时。加一个期末、考研或四六级的日子吧。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                countdowns.sortedBy { it.targetEpochMs }.forEach { c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "目标 " + Instant.ofEpochMilli(c.targetEpochMs)
                                    .atZone(zone).toLocalDate().format(dateFmt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { onRemove(c.id) }) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(16) },
                    label = { Text("名称（如 期末考试）") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPicker = true }) {
                        Text(pickedDate?.format(dateFmt) ?: "选择日期")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            pickedDate?.let { d ->
                                onAdd(title, d.atStartOfDay(zone).toInstant().toEpochMilli())
                            }
                            title = ""
                            pickedDate = null
                        },
                        enabled = title.isNotBlank() && pickedDate != null,
                    ) { Text("添加") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )

    if (showPicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (pickedDate ?: LocalDate.now()).toEpochDay() * 86_400_000L,
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        pickedDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showPicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("取消") } },
        ) { DatePicker(state = state) }
    }
}

/** 忘停面板（D14/4.3）：就这样 / 改时间 / 丢弃；「先不管」= 计时照走，本轮不再打扰 */
