package com.zzupocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.zzupocket.app.data.db.FocusSessionEntity
import com.zzupocket.app.domain.DEFAULT_PLACE_KINDS
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 撤销载荷：被删/被并段的整行快照，点撤销原样写回（D15） */
data class RecordUndo(val rows: List<FocusSessionEntity>, val message: String)

/**
 * 找 id 的可合并相邻段：时间排序后的前/后一条，且墙钟间隙 ≤ 2 分钟（D7 折叠同口径）。
 */
fun adjacentMergeTargets(records: List<FocusRecord>, id: Long): Pair<FocusRecord?, FocusRecord?> {
    val sorted = records.filter { it.endedAt > 0 }.sortedBy { it.startedAt }
    val idx = sorted.indexOfFirst { it.id == id }
    if (idx < 0) return null to null
    val prev = sorted.getOrNull(idx - 1)
        ?.takeIf { sorted[idx].startedAt - it.endedAt in 0..120_000L }
    val next = sorted.getOrNull(idx + 1)
        ?.takeIf { it.startedAt - sorted[idx].endedAt in 0..120_000L }
    return prev to next
}

/**
 * 记录编辑面板（D15/4.4，就地弹层）：起止时刻、科目、地点、备注；
 * 拆分（选时刻）与合并（相邻段）按钮在面板内（手势已确认），删除带撤销由调用方做。
 */
@Composable
fun RecordEditDialog(
    record: FocusRecord,
    prev: FocusRecord?,
    next: FocusRecord?,
    placeCustoms: List<String>,
    onDismiss: () -> Unit,
    onSaveTimes: (startMs: Long, endMs: Long) -> Unit,
    onSaveMeta: (tagName: String, placeKind: String, placeDetail: String, note: String) -> Unit,
    onSplit: (atMs: Long) -> Unit,
    onMerge: (absorbId: Long) -> Unit,
    onDelete: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val startBase = remember(record.id) {
        Instant.ofEpochMilli(record.startedAt).atZone(zone).toLocalDate()
    }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val startText = remember(record.id) {
        Instant.ofEpochMilli(record.startedAt).atZone(zone).format(fmt)
    }
    val endText = remember(record.id) {
        if (record.endedAt > 0) Instant.ofEpochMilli(record.endedAt).atZone(zone).format(fmt) else ""
    }

    var times by remember(record.id) { mutableStateOf(startText to endText) }
    var subject by remember(record.id) { mutableStateOf(record.tagName) }
    var placeKind by remember(record.id) { mutableStateOf(record.placeKind) }
    var placeDetail by remember(record.id) { mutableStateOf(record.placeDetail) }
    var note by remember(record.id) { mutableStateOf(record.note) }
    var splitAtText by remember(record.id) { mutableStateOf("") }

    fun parseHm(hhmm: String): Long? {
        val parts = hhmm.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return startBase.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    }

    val startMs = parseHm(times.first)
    var endMs = parseHm(times.second)
    if (endMs != null && startMs != null && endMs <= startMs) endMs += 86_400_000L // 跨午夜
    val timesValid = startMs != null && endMs != null && endMs - startMs >= 60_000L

    val splitMs = parseHm(splitAtText)?.let {
        if (it <= (startMs ?: 0L)) it + 86_400_000L else it // 拆分时刻跨午夜按次日算
    }
    val splitValid = splitMs != null && record.endedAt > 0 &&
        splitMs > record.startedAt && splitMs < record.endedAt

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑记录") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "${FocusStats.humanDuration(record.actualSeconds)} · " +
                        if (record.isBackfilled) "补录" else if (record.completed) "已走完" else "提前结束",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("起止（当天 HH:mm；结束早于开始按次日算）", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = times.first,
                        onValueChange = { times = it.filter { c -> c.isDigit() || c == ':' } to times.second },
                        label = { Text("开始") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = times.second,
                        onValueChange = { times = times.first to it.filter { c -> c.isDigit() || c == ':' } },
                        label = { Text("结束") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Button(
                    onClick = { onSaveTimes(startMs!!, endMs!!) },
                    enabled = timesValid && (startMs != record.startedAt || endMs != record.endedAt),
                ) { Text("保存起止") }

                HorizontalDivider()
                Text("科目 / 地点 / 备注", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = subject,
                    onValueChange = { subject = it.take(16) },
                    label = { Text("科目") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = placeKind,
                    onValueChange = { placeKind = it.take(10) },
                    label = { Text("地点大类（默认：${DEFAULT_PLACE_KINDS.joinToString("/")}）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = placeDetail,
                    onValueChange = { placeDetail = it.take(40) },
                    label = { Text("具体位置（可选）") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(100) },
                    label = { Text("备注") },
                    singleLine = true,
                )
                Button(
                    onClick = { onSaveMeta(subject, placeKind, placeDetail, note) },
                    enabled = subject.isNotBlank(),
                ) { Text("保存科目/地点/备注") }

                HorizontalDivider()
                Text("拆分", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = splitAtText,
                        onValueChange = { splitAtText = it.filter { c -> c.isDigit() || c == ':' } },
                        label = { Text("拆分时刻") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { onSplit(splitMs!!) },
                        enabled = splitValid,
                    ) { Text("拆成两段") }
                }
                if (record.endedAt <= 0) {
                    Text(
                        text = "进行中的记录不支持拆分。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider()
                Text("合并", style = MaterialTheme.typography.labelLarge)
                if (prev == null && next == null) {
                    Text(
                        text = "没有可合并的相邻段（需首尾相接 ≤ 2 分钟）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                prev?.let { p ->
                    TextButton(onClick = { onMerge(p.id) }) {
                        Text("与上一段合并（" + Instant.ofEpochMilli(p.startedAt).atZone(zone).format(fmt) + " " + p.tagName + "）")
                    }
                }
                next?.let { n ->
                    TextButton(onClick = { onMerge(n.id) }) {
                        Text("与下一段合并（" + Instant.ofEpochMilli(n.startedAt).atZone(zone).format(fmt) + " " + n.tagName + "）")
                    }
                }

                HorizontalDivider()
                TextButton(onClick = onDelete) {
                    Text("删除这条记录（可撤销）", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
