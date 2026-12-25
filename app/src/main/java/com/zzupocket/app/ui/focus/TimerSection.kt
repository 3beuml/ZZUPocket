package com.zzupocket.app.ui.focus

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.DEFAULT_PLACE_KINDS
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.PomodoroClock
import com.zzupocket.app.ui.theme.AppSemanticColors
import com.zzupocket.app.ui.theme.AppMotion

@Composable
internal fun TimerDial(ui: FocusUiState) {
    val phase = ui.timer.phase
    val showRing = !ui.timer.idle && !ui.timer.endless && ui.timer.snapshot.plannedSeconds > 0
    val progress = if (showRing) ui.timer.progress else 0f
    // 进度平滑（功能与工具清单 C4「保留番茄钟进度动画」的原始意图）：
    // 每秒 tick 不再跳格；不限时/空闲时恒 0，不产生动画。
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = AppMotion.normal(),
        label = "focus-ring-progress",
    )

    val ringColor = when (phase) {
        Phase.FOCUS -> MaterialTheme.colorScheme.primary
        Phase.SHORT_BREAK -> MaterialTheme.colorScheme.tertiary
        Phase.LONG_BREAK -> MaterialTheme.colorScheme.secondary
    }
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (showRing) {
            // 限时长才有环（进度 = 已过/计划）；不限时（记录模式）无环，只有大字（C7）
            Canvas(Modifier.size(232.dp)) {
                val strokeWidth = 14.dp.toPx()
                val inset = strokeWidth / 2f
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                if (animatedProgress > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedProgress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // 空闲态不放状态行——大数字就是主角（Toggl/系统秒表的通用做法）；
            // 计时中一行小状态字，取代旧番茄钟残留的「下一个：X」
            if (!ui.timer.idle) {
                Text(
                    text = when {
                        ui.timer.phase.isBreak -> "休息中"
                        ui.timer.paused -> "已暂停"
                        else -> "学习中"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = ringColor,
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                // 正计时：大字显示已用时间（4.1）；displayLarge + 等宽数字，跑动不抖
                text = if (ui.timer.idle) "00:00" else PomodoroClock.formatElapsed(ui.timer.elapsedSeconds),
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                // 空闲时压成次要色：让「开始记录」按钮成为唯一视觉焦点（用户反馈"不知道能干什么"，
                // 根因之一是空闲态大字与计时态同样重，页面没有主次）。
                color = if (ui.timer.idle) {
                    AppSemanticColors.idleTimerText()
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    append(ui.tagName.ifBlank { "未分类" })
                    if (ui.timer.snapshot.placeKind.isNotBlank()) {
                        append(" · ${ui.timer.snapshot.placeKind}")
                        if (ui.timer.snapshot.placeDetail.isNotBlank()) {
                            append("（${ui.timer.snapshot.placeDetail}）")
                        }
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ui.timer.snapshot.endNotified && !ui.timer.endless) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "已到点 · 继续计时中",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

// ── 控制按钮 ──────────────────────────────────────────────────────────────


@Composable
internal fun Controls(
    ui: FocusUiState,
    vm: FocusViewModel,
    onBeforeStart: () -> Unit = {},
    onChangeSubject: () -> Unit = {},
) {
    val idle = ui.timer.idle
    // A1b 之后休息段不可达（阶段机已删），inBreak 恒为 false，相关分支一并清掉。
    // 老数据里若有休息段，只可能在"今天的记录"里被看到，不会出现在正在计时的那一段。
    val inBreak = false
    val label = when {
        idle -> "开始记录"
        ui.timer.paused -> "继续"
        else -> "暂停"
    }

    // 「本次设置」展开/收起加高度过渡（动效统一）
    Column(
        Modifier.animateContentSize(animationSpec = AppMotion.normal()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = {
                when {
                    idle -> {
                        // 第一次点开始才申请通知权限（4.6）；申请不阻塞计时
                        onBeforeStart()
                        vm.start()
                    }
                    ui.timer.paused -> vm.resume()
                    else -> vm.pause()
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            Icon(
                if (ui.timer.running) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
            )
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }

        if (!idle) {
            // 空闲态没有可用操作，不渲染这一行（批次 5 验收：按钮不竖排）
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onChangeSubject,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("换科目", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { vm.extend(5) },
                    enabled = !ui.timer.endless,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("+5 分钟", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = vm::stop,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("结束", maxLines = 1)
                }
            }
        }
    }
}

/**
 * 计时中的「本次设置」折叠区：时长 / 到点提醒 / 地点 / 到点轻震收在一起，
 * 默认只显示一行摘要（时长 · 提醒 · 地点 · 轻震）。展开后是原来的各选项行，行为不变。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimerSettingsSection(
    ui: FocusUiState,
    expanded: Boolean,
    actions: TimerSettingsActions,
) {
    val onToggle = actions.onToggle
    val onPickDuration = actions.onPickDuration
    val onPickAlert = actions.onPickAlert
    val onPickPlace = actions.onPickPlace
    val onAddCustomPlace = actions.onAddCustomPlace
    val onRemoveCustomPlace = actions.onRemoveCustomPlace
    val onVibrateChange = actions.onVibrateChange
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "本次设置",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onToggle) {
                Text(if (expanded) "收起" else "修改")
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Text(
            text = timerSettingsSummary(ui),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (expanded) {
            TimerSettingsOptions(ui, actions)
        }
    }
}

/** 折叠时的摘要行：时长 · 提醒 · 地点 · 轻震。 */
private fun timerSettingsSummary(ui: FocusUiState): String {
    val duration = if (ui.timer.endless) "不限" else "${ui.timer.snapshot.plannedSeconds / 60} 分钟"
    val alert = if (ui.timer.endless) "静音" else if (ui.timer.snapshot.endAlertSound) "响一声" else "静音"
    val place = ui.timer.snapshot.placeKind.ifBlank { "地点未记" }
    val vibrate = if (ui.prefs.vibrateOnDone) "轻震开" else "轻震关"
    return "$duration · $alert · $place · $vibrate"
}

/** 展开后的各选项行：时长 / 提醒 / 地点 / 轻震。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimerSettingsOptions(ui: FocusUiState, actions: TimerSettingsActions) {
    DurationOptionsRow(
        endless = ui.timer.endless,
        plannedMinutes = if (ui.timer.endless) null else ui.timer.snapshot.plannedSeconds / 60,
        onPick = actions.onPickDuration,
    )
    if (!ui.timer.endless) {
        EndAlertRow(
            current = ui.timer.snapshot.endAlertSound,
            onPick = actions.onPickAlert,
        )
    }
    if (ui.timer.phase == Phase.FOCUS) {
        PlaceOptionsRow(
            currentKind = ui.timer.snapshot.placeKind,
            currentDetail = ui.timer.snapshot.placeDetail,
            defaults = DEFAULT_PLACE_KINDS,
            customs = ui.prefs.customPlaceKinds,
            onPick = actions.onPickPlace,
            onAddCustom = actions.onAddCustomPlace,
            onRemoveCustom = actions.onRemoveCustomPlace,
        )
    }
    VibrateOnDoneRow(enabled = ui.prefs.vibrateOnDone, onChange = actions.onVibrateChange)
}

/** 「本次设置」折叠区的回调集合（打包后避免超长参数列表）。 */
internal data class TimerSettingsActions(
    val onToggle: () -> Unit,
    val onPickDuration: (Int?) -> Unit,
    val onPickAlert: (Boolean) -> Unit,
    val onPickPlace: (String, String) -> Unit,
    val onAddCustomPlace: (String) -> Unit,
    val onRemoveCustomPlace: (String) -> Unit,
    val onVibrateChange: (Boolean) -> Unit,
)

/** 通知权限被拒时的常驻提示：计时照常，只是通知栏看不到进度（4.6）。 */

@Composable
internal fun NotificationPermissionHint(onOpenSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "通知权限未开启：计时照常进行，只是通知栏看不到进度。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onOpenSettings) { Text("去设置") }
    }
}

/** 时长选项（D2）：不限/15/25/45/90/自定义；先以默认开跑，中途可调（分叉 C） */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DurationOptionsRow(
    endless: Boolean,
    plannedMinutes: Int?,
    onPick: (Int?) -> Unit,
) {
    val presets = listOf(15, 25, 45, 90)
    var showCustom by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "时长",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FilterChip(selected = endless, onClick = { onPick(null) }, label = { Text("不限") })
            presets.forEach { min ->
                FilterChip(
                    selected = !endless && plannedMinutes == min,
                    onClick = { onPick(min) },
                    label = { Text("$min") },
                )
            }
            val isCustom = !endless && plannedMinutes != null && plannedMinutes !in presets
            FilterChip(
                selected = isCustom,
                onClick = { showCustom = true },
                label = { Text(if (isCustom) "$plannedMinutes 分" else "自定义") },
            )
        }
        Text(
            text = "不限 = 记录模式，永不到点。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (showCustom) {
        AlertDialog(
            onDismissRequest = { showCustom = false },
            title = { Text("自定义时长（分钟）") },
            text = {
                OutlinedTextField(
                    value = custom,
                    onValueChange = { custom = it.filter(Char::isDigit).take(3) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        custom.toIntOrNull()?.let { onPick(it) }
                        showCustom = false
                    },
                    enabled = (custom.toIntOrNull() ?: 0) > 0,
                ) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showCustom = false }) { Text("取消") } },
        )
    }
}


/**
 * 到点轻震（D11）。A1 之前它挂在「计时设置」对话框里，那个对话框随番茄设置一起删了；
 * 但它本身是**记录器还在用的正规设置**（段落结束时短震一下、不出声），所以挪到
 * 计时区的选项行，不能跟着对话框一起消失。
 */

@Composable
internal fun VibrateOnDoneRow(
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "到点轻震",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "段落结束时短震一下（约 150 毫秒），不出声。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = enabled, onCheckedChange = onChange)
    }
}

/** 地点行（D10）：当前地点 + 显式「更改」动作（防误触，与换科目同款） */

@Composable
internal fun EndAlertRow(current: Boolean, onPick: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "本次提醒",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !current,
                onClick = { onPick(false) },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("静音", style = MaterialTheme.typography.labelSmall) }
            SegmentedButton(
                selected = current,
                onClick = { onPick(true) },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("响一声", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

/** 换科目选择（D8）：显式动作，选中即当秒分段、计时不停 */
