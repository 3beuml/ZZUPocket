package com.zzupocket.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.FocusBackup
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.theme.AppTokens
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 学习记录 · 本地备份与恢复（P2-A）。
 *
 * 导出的 JSON 包含全部科目标签与全部学习记录（含补录/暂停/地点/备注/颜色/归档）。
 * 恢复是整体替换：先解析校验、再让用户确认；确认后先在内存里保留当前数据快照，
 * 再在单事务里写入——失败时原数据不动。不涉及云同步、不需要账号。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusBackupScreen(
    onBack: () -> Unit,
    vm: FocusBackupViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    FocusBackupSnackbars(ui, snackbar, vm)

    val files = rememberBackupFilePickers(
        context = context,
        vm = vm,
        scope = scope,
        snackbar = snackbar,
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("学习记录备份") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = AppTokens.SpacePage),
            verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
        ) {
            BackupExportCard(busy = ui.busy, modifier = Modifier.fillMaxWidth().padding(top = AppTokens.SpaceTiny), onExport = files.export)
            BackupImportCard(busy = ui.busy, modifier = Modifier.fillMaxWidth(), onImport = files.import)
            Text(
                "CSV 导出（学习统计页右上角）只用于表格分析，不包含科目标签的完整属性，不能用来恢复。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    ui.pendingRestore?.let { data ->
        RestoreConfirmDialog(data = data, busy = ui.busy, onConfirm = { vm.confirmRestore() }, onDismiss = { vm.cancelRestore() })
    }
}

/** 导出/导入的 SAF 文件选择器（与界面状态分离，便于阅读）。 */
private class BackupFilePickers(val export: () -> Unit, val import: () -> Unit)

@Composable
private fun rememberBackupFilePickers(
    context: android.content.Context,
    vm: FocusBackupViewModel,
    scope: kotlinx.coroutines.CoroutineScope,
    snackbar: SnackbarHostState,
): BackupFilePickers {
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(FocusBackup.MIME),
    ) { uri ->
        val text = pendingExportText
        if (uri != null && text != null) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            scope.launch { snackbar.showSnackbar(if (ok) "已保存备份文件" else "保存失败，未写入文件") }
        }
        pendingExportText = null
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            if (text == null) scope.launch { snackbar.showSnackbar("读取文件失败") } else vm.parseForRestore(text)
        }
    }
    return BackupFilePickers(
        export = {
            scope.launch {
                val text = vm.exportText()
                if (text != null) {
                    pendingExportText = text
                    val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm").format(
                        Instant.now().atZone(ZoneId.systemDefault()),
                    )
                    exportLauncher.launch("${FocusBackup.FILE_PREFIX}$stamp.json")
                }
            }
        },
        import = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
    )
}

@Composable
private fun FocusBackupSnackbars(ui: FocusBackupUi, snackbar: SnackbarHostState, vm: FocusBackupViewModel) {
    LaunchedEffect(ui.message) {
        ui.message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }
    LaunchedEffect(ui.error) {
        ui.error?.let {
            snackbar.showSnackbar(it)
            vm.clearError()
        }
    }
}

@Composable
private fun BackupExportCard(busy: Boolean, modifier: Modifier = Modifier, onExport: () -> Unit) {
    GlassCard(modifier) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            Text("备份到文件", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                "导出全部学习记录和科目标签（含颜色、归档、地点、备注、补录标记）为一个 JSON 文件，保存到你选的位置。不联网、不需要账号。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onExport, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("导出备份文件") }
        }
    }
}

@Composable
private fun BackupImportCard(busy: Boolean, modifier: Modifier = Modifier, onImport: () -> Unit) {
    GlassCard(modifier) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            Text("从文件恢复", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                "选择之前导出的备份文件。恢复会用备份内容整体替换当前的学习记录和标签，其他数据不受影响；写入前会先校验并让你确认。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onImport, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("选择备份文件恢复") }
        }
    }
}

@Composable
private fun RestoreConfirmDialog(
    data: FocusBackup.FocusBackupData,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("恢复这份备份？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("备份包含 ${data.records.size} 条学习记录、${data.tags.size} 个科目。")
                Text("恢复会替换当前的学习记录和标签。恢复前会自动在内存中保留当前数据的快照，失败时原数据不动。")
                Text(
                    "导出时间：${Instant.ofEpochMilli(data.exportedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) { Text(if (busy) "正在恢复…" else "确认恢复") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}
