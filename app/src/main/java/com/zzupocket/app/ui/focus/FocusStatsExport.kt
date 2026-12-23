package com.zzupocket.app.ui.focus

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusCsv
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.domain.FocusStats
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExportDialog(onDismiss: () -> Unit, onConfirm: (ExportScope) -> Unit) {
    var scope by remember { mutableStateOf(ExportScope.ALL) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出 CSV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "选择导出范围，系统会弹出保存位置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ExportScope.entries.forEachIndexed { index, s ->
                        SegmentedButton(
                            selected = scope == s,
                            onClick = { scope = s },
                            shape = SegmentedButtonDefaults.itemShape(index, ExportScope.entries.size),
                        ) { Text(s.label, style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(scope) }) { Text("导出") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** CSV 导出控制器：SAF 保存对话框 + 生成内容。把 ActivityResult 与写文件从入口页拆出。 */
internal class StatsCsvExportController(val start: (ExportScope) -> Unit)

/**
 * CSV 导出（D20）：全量 / 本月 / 本周三档；SAF 系统保存对话框，用户自选位置；
 * BOM 保证 Excel 不乱码。
 */
@Composable
internal fun rememberStatsCsvExport(
    records: List<FocusRecord>,
    today: LocalDate,
    zone: ZoneId,
): StatsCsvExportController {
    val context = LocalContext.current
    var pendingCsv by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val content = pendingCsv
        if (uri != null && content != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    os.write(content.toByteArray(Charsets.UTF_8))
                }
            }
        }
        pendingCsv = null
    }
    return StatsCsvExportController { scope ->
        val range = when (scope) {
            ExportScope.ALL -> null
            ExportScope.MONTH -> FocusStats.dayStart(FocusStats.monthStart(today), zone) to
                FocusStats.dayEnd(today, zone)
            ExportScope.WEEK -> FocusStats.dayStart(FocusStats.weekStart(today), zone) to
                FocusStats.dayEnd(today, zone)
        }
        pendingCsv = FocusCsv.export(
            if (range == null) records
            else records.mapNotNull { FocusSegments.clipAcrossDay(it, range.first, range.second) },
            zone,
        )
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd").format(LocalDate.now())
        exportLauncher.launch("学习记录_${stamp}.csv")
    }
}
