package com.zzupocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.dp

@Composable
internal fun PlaceOptionsRow(
    currentKind: String,
    currentDetail: String,
    defaults: List<String>,
    customs: List<String>,
    onPick: (String, String) -> Unit,
    onAddCustom: (String) -> Unit,
    onRemoveCustom: (String) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "地点",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (currentKind.isBlank()) {
                    "地点未记"
                } else if (currentDetail.isNotBlank()) {
                    "${currentKind} · ${currentDetail}"
                } else {
                    currentKind
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { showPicker = true }) { Text("更改") }
        }
    }
    if (showPicker) {
        PlacePickerDialog(
            currentKind = currentKind,
            currentDetail = currentDetail,
            defaults = defaults,
            customs = customs,
            onDismiss = { showPicker = false },
            onConfirm = onPick,
            onAddCustom = onAddCustom,
            onRemoveCustom = onRemoveCustom,
        )
    }
}

/** 地点选择器（D10）：默认六类 + 自定义大类（可增删）+ 可选的具体位置 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlacePickerDialog(
    currentKind: String,
    currentDetail: String,
    defaults: List<String>,
    customs: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
    onAddCustom: (String) -> Unit,
    onRemoveCustom: (String) -> Unit,
) {
    var kind by remember { mutableStateOf(currentKind) }
    var detail by remember(currentDetail) { mutableStateOf(currentDetail) }
    var showAddCustom by remember { mutableStateOf(false) }
    var newCustom by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("地点") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    (defaults + customs).forEach { name ->
                        FilterChip(
                            selected = kind == name,
                            onClick = { kind = name },
                            label = { Text(name) },
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = { showAddCustom = true },
                        label = { Text("＋ 自定义") },
                    )
                }
                if (customs.isNotEmpty()) {
                    Text(
                        text = "自定义大类（删除不影响历史记录）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    customs.forEach { name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                onRemoveCustom(name)
                                if (kind == name) kind = ""
                            }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = detail,
                    onValueChange = { detail = it.take(40) },
                    label = { Text("具体位置（可选，如 北1 101）") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(kind, detail)
                    onDismiss()
                },
                enabled = kind.isNotBlank(),
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    if (showAddCustom) {
        AlertDialog(
            onDismissRequest = { showAddCustom = false },
            title = { Text("自定义地点大类") },
            text = {
                OutlinedTextField(
                    value = newCustom,
                    onValueChange = { newCustom = it.take(10) },
                    label = { Text("名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAddCustom(newCustom.trim())
                        kind = newCustom.trim()
                        newCustom = ""
                        showAddCustom = false
                    },
                    enabled = newCustom.trim().isNotEmpty(),
                ) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { showAddCustom = false }) { Text("取消") } },
        )
    }
}

// ── 标签 ──────────────────────────────────────────────────────────────────
