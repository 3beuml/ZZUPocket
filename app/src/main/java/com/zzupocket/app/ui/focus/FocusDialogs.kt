package com.zzupocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusStats
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ForgotStopDialog(
    startedAt: Long,
    elapsedSeconds: Int,
    onKeep: () -> Unit,
    onEdit: (Long) -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val startFmt = remember { DateTimeFormatter.ofPattern("M月d日 HH:mm") }
    val startText = remember(startedAt) {
        Instant.ofEpochMilli(startedAt).atZone(zone).format(startFmt)
    }
    var endText by remember {
        mutableStateOf(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")))
    }

    fun parsedEndMs(): Long? {
        val parts = endText.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        var ms = LocalDate.now().atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        if (ms <= startedAt) ms += 86_400_000L // 收尾时刻早于开始 → 跨午夜按次日算
        return ms
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("上次忘了结束？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "这段从 $startText 开始，已经学了 ${FocusStats.humanDuration(elapsedSeconds)}。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = endText,
                    onValueChange = { endText = it.filter { c -> c.isDigit() || c == ':' } },
                    label = { Text("结束时刻（HH:mm，可改）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text(
                    text = "预填的是你打开 App 的时刻；也可以先不管，计时继续走。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDiscard) {
                Text("丢弃", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDismiss) { Text("先不管") }
                TextButton(
                    onClick = { parsedEndMs()?.let { onEdit(it) } },
                    enabled = parsedEndMs() != null,
                ) { Text("改时间收尾") }
                Button(onClick = onKeep) { Text("就这样") }
            }
        },
    )
}

// ── 计时圆盘 ──────────────────────────────────────────────────────────────
