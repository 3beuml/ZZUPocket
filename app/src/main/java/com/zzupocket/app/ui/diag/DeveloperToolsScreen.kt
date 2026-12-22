package com.zzupocket.app.ui.diag

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.AppGraph
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.launch

/**
 * 开发者工具入口页。
 *
 * ## 为什么要有这一页
 *
 * 之前 8 个接口自检工具全部塞在「账号」页（那页其实是 [DiagnosticsScreen]），
 * 普通用户点「账号」会看到一堆「接口自检」卡片；而 release 包又把它们全隐藏了，
 * 用户报障时只能装 debug 包。
 *
 * 现在：**关于页连点版本号 7 次 → 开发者模式 → 这里**。
 * 任何包都能临时开启，用完可以关掉。
 *
 * ## 为什么自检用「跳转到诊断页的自检模式」而不是把代码搬过来
 *
 * 自检区段引用了 26 个 ViewModel 状态字段与 10 个方法。物理搬迁要改 1000+ 行、
 * 极易漏改（这个项目刚在考试场次的字段名上吃过"静默错"的亏）。
 * 用 [DiagnosticsScreen] 的 [DiagMode.PROBES] 模式分流，行为等价、风险为零。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperToolsScreen(
    onBack: () -> Unit,
    onOpenProbes: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val developerMode = prefs?.developerModeEnabled == true
    var showDisableConfirm by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("开发者工具") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("仅供排查问题", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "这里的工具会直接调用学校各系统的接口并把原始响应摊开。" +
                            "它们不改变任何数据、不产生费用，但输出内容可能包含账号相关信息，转发时请注意。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ── 接口自检 ──────────────────────────────────────────────
            GlassCard(Modifier.fillMaxWidth()) {
                EntryRow(
                    icon = Icons.Filled.BugReport,
                    title = "接口自检",
                    subtitle = "一卡通 / 教务 / 研究生 / 图书馆 等共 7 项",
                    onClick = onOpenProbes,
                )
            }

            // ── 诊断信息 ──────────────────────────────────────────────
            GlassCard(Modifier.fillMaxWidth()) {
                EntryRow(
                    icon = Icons.Filled.Info,
                    title = "登录状态与数据",
                    subtitle = "账号信息、本地数据概况（普通用户也看得到的那个页面）",
                    onClick = onOpenDiagnostics,
                )
            }

            // ── 危险操作 ──────────────────────────────────────────────
            if (developerMode) {
                Text(
                    "危险操作",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                )
                GlassCard(Modifier.fillMaxWidth()) {
                    EntryRow(
                        icon = Icons.Filled.CleaningServices,
                        title = "退出开发者模式",
                        subtitle = "隐藏本页入口（不影响账号与数据）",
                        danger = true,
                        onClick = { showDisableConfirm = true },
                    )
                }
            }
        }
    }

    if (showDisableConfirm) {
        AlertDialog(
            onDismissRequest = { showDisableConfirm = false },
            title = { Text("退出开发者模式？") },
            text = {
                Text(
                    "退出后「关于」页不再显示开发者工具入口，数据与登录状态都不受影响。" +
                        "想再进来：到关于页连点版本号 7 次。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisableConfirm = false
                    scope.launch { AppGraph.uiPrefsStore.setDeveloperModeEnabled(false) }
                }) { Text("退出", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDisableConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun EntryRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
