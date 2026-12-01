package com.zzupocket.app.ui.focus

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.data.db.FocusTagEntity
import com.zzupocket.app.data.prefs.TimerPreset
import com.zzupocket.app.domain.AfterEnd
import com.zzupocket.app.domain.Countdown
import com.zzupocket.app.domain.DEFAULT_PLACE_KINDS
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.PomodoroClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FocusScreen(
    onOpenStats: () -> Unit = {},
    vm: FocusViewModel = viewModel(),
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val countdowns by vm.countdowns.collectAsStateWithLifecycle()
    val countdownsEnabled by vm.countdownsEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showSettings by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }
    var showNewTag by remember { mutableStateOf(false) }
    var showManageTags by remember { mutableStateOf(false) }
    var showSubjectPicker by remember { mutableStateOf(false) }
    var showPlacePicker by remember { mutableStateOf(false) }
    var showCountdownManager by remember { mutableStateOf(false) }
    var editingRecordId by remember { mutableStateOf<Long?>(null) }
    var forgotDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(ui.timer.forgotStop) { if (!ui.timer.forgotStop) forgotDismissed = false }

    // 通知栏「换科目」→ 拉起本页并展开选择器（4.7）
    LaunchedEffect(Unit) {
        SubjectPickerBus.openRequest.collect { showSubjectPicker = true }
    }

    // 编辑/删除/合并的撤销（D15）
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.undo.collect { undo ->
            val result = snackbarHostState.showSnackbar(
                message = undo.message,
                actionLabel = "撤销",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                vm.restoreSessions(undo.rows)
            }
        }
    }

    // 通知栏「换科目」→ 拉起本页并展开选择器（4.7）
    LaunchedEffect(Unit) {
        SubjectPickerBus.openRequest.collect { showSubjectPicker = true }
    }

    // Android 13+ 的通知权限：进页面**不**弹（4.6），第一次点开始时才申请。
    // 不给也能计时（时间用墙钟算），只是看不到常驻通知——顶部给一行提示 + 去设置。
    var notifyGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> notifyGranted = granted }
    val ensureNotificationPermission = {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        Unit
    }
    val openNotificationSettings = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        }
        Unit
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("学习记录") },
                actions = {
                    IconButton(onClick = onOpenStats) {
                        Icon(Icons.Filled.Insights, contentDescription = "学习统计")
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Filled.Tune, contentDescription = "计时设置")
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
                .padding(horizontal = 20.dp)
                // 悬浮 dock 是覆盖层：垫出尾部余量，「今天」统计卡能完整滚出胶囊
                .padding(bottom = DOCK_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(2.dp))

            CountdownRow(
                countdowns = countdowns,
                enabled = countdownsEnabled,
                onManage = { showCountdownManager = true },
            )

            if (!notifyGranted) {
                NotificationPermissionHint(onOpenSettings = openNotificationSettings)
            }

            TimerDial(ui)

            Controls(
                ui = ui,
                vm = vm,
                onBeforeStart = ensureNotificationPermission,
                onChangeSubject = { showSubjectPicker = true },
            )

            if (!ui.timer.idle) {
                // 点开始才出现（D19）；先以默认（不限+停住）开跑，中途可调（分叉 C）
                DurationOptionsRow(
                    endless = ui.timer.endless,
                    plannedMinutes = if (ui.timer.endless) null else ui.timer.snapshot.plannedSeconds / 60,
                    onPick = vm::setDuration,
                )
                AfterEndOptionsRow(
                    enabled = !ui.timer.endless && !ui.timer.snapshot.endNotified,
                    current = ui.timer.snapshot.afterEnd,
                    onPick = vm::setAfterEnd,
                )
                if (!ui.timer.endless) {
                    EndAlertRow(
                        current = ui.timer.snapshot.endAlertSound,
                        onPick = vm::setEndAlertSound,
                    )
                }
                if (ui.timer.phase == Phase.FOCUS) {
                    PlaceOptionsRow(
                        currentKind = ui.timer.snapshot.placeKind,
                        currentDetail = ui.timer.snapshot.placeDetail,
                        defaults = DEFAULT_PLACE_KINDS,
                        customs = ui.prefs.customPlaceKinds,
                        onPick = vm::changePlace,
                        onAddCustom = vm::addCustomPlaceKind,
                        onRemoveCustom = vm::removeCustomPlaceKind,
                    )
                }
            }

            TagSection(
                ui = ui,
                // 空闲态点 chip = "下一段用哪个科目"（不改已发生的段）
                onPickForNext = vm::toggleTag,
                // 计时中（专注段）点 chip = 换科目：当前段当秒封口、新科目无缝接上、
                // 计时不停——与「换科目」按钮完全同一个动作（B2）。选"统一到
                // changeSubject"而不是"计时中藏起 chip"：换科目是学习记录的高频动作
                // （D8 唯一支持的中途改分类方式），chip 本来就摆在那儿，藏起来反而
                // 要多点一次「换科目」再选。具体分支见 TagChipAction。
                onChangeSubject = vm::changeSubject,
                onNew = { showNewTag = true },
                onManage = { showManageTags = true },
            )

            TodayCard(ui, onManual = { showManual = true })

            TodayRecords(
                records = ui.todayRecords,
                onDelete = vm::deleteRecordWithUndo,
                onEdit = { editingRecordId = it },
            )

            // 首日冷启动引导（空态）：一句话讲清"坐下就能开始"
            if (ui.timer.idle && ui.todayRecords.isEmpty()) {
                Text(
                    text = "坐下就能开始：点「开始专注」直接计时（不限时），科目和地点随时可改。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSettings) {
        TimerSettingsDialog(
            ui = ui,
            onDismiss = { showSettings = false },
            onPreset = vm::applyPreset,
            onSave = { f, s, l, e, vib ->
                vm.saveDurations(f, s, l, e)
                vm.setVibrateOnDone(vib)
                showSettings = false
            },
        )
    }

    if (showNewTag) {
        NewTagDialog(
            existing = ui.tags.map { it.name } + ui.courseCandidates,
            onDismiss = { showNewTag = false },
            onConfirm = { name ->
                vm.createTag(name)
                showNewTag = false
            },
        )
    }

    if (showManageTags) {
        TagManageDialog(
            tags = ui.tags,
            onRename = vm::renameTag,
            onDelete = vm::archiveTag,
            onDismiss = { showManageTags = false },
        )
    }

    if (showSubjectPicker) {
        SubjectPickerDialog(
            candidates = (ui.tags.map { it.name } + ui.courseCandidates).distinct(),
            onDismiss = { showSubjectPicker = false },
            onPick = { name ->
                vm.changeSubject(name)
                showSubjectPicker = false
            },
        )
    }

    if (showPlacePicker) {
        PlacePickerDialog(
            currentKind = ui.timer.snapshot.placeKind,
            currentDetail = ui.timer.snapshot.placeDetail,
            defaults = DEFAULT_PLACE_KINDS,
            customs = ui.prefs.customPlaceKinds,
            onDismiss = { showPlacePicker = false },
            onConfirm = { kind, detail ->
                vm.changePlace(kind, detail)
                showPlacePicker = false
            },
            onAddCustom = vm::addCustomPlaceKind,
            onRemoveCustom = vm::removeCustomPlaceKind,
        )
    }

    if (showCountdownManager) {
        CountdownManageDialog(
            countdowns = countdowns,
            enabled = countdownsEnabled,
            onDismiss = { showCountdownManager = false },
            onAdd = vm::addCountdown,
            onRemove = vm::removeCountdown,
            onToggleAll = vm::setCountdownsEnabled,
        )
    }

    if (ui.timer.forgotStop && !forgotDismissed) {
        ForgotStopDialog(
            startedAt = ui.timer.snapshot.startedAt,
            elapsedSeconds = ui.timer.elapsedSeconds,
            onKeep = { vm.forgotKeep() },
            onEdit = { vm.forgotEdit(it) },
            onDiscard = { vm.forgotDiscard() },
            onDismiss = { forgotDismissed = true },
        )
    }

    editingRecordId?.let { id ->
        val record = ui.todayRecords.firstOrNull { it.id == id }
        if (record == null) {
            editingRecordId = null
        } else {
            val (prev, next) = adjacentMergeTargets(ui.todayRecords, id)
            RecordEditDialog(
                record = record,
                prev = prev,
                next = next,
                placeCustoms = ui.prefs.customPlaceKinds,
                onDismiss = { editingRecordId = null },
                onSaveTimes = { s, e ->
                    vm.updateRecordTimes(id, s, e)
                    editingRecordId = null
                },
                onSaveMeta = { name, pk, pd, note ->
                    vm.updateRecordMeta(id, name, pk, pd, note)
                    editingRecordId = null
                },
                onSplit = { at ->
                    vm.splitRecord(id, at)
                    editingRecordId = null
                },
                onMerge = { absorb ->
                    vm.mergeRecords(id, absorb)
                    editingRecordId = null
                },
                onDelete = {
                    vm.deleteRecordWithUndo(id)
                    editingRecordId = null
                },
            )
        }
    }

    if (showManual) {
        ManualRecordDialog(
            onDismiss = { showManual = false },
            onConfirm = { startedAt, endedAt ->
                vm.addManualRecordSpan(startedAt = startedAt, endedAt = endedAt)
                showManual = false
            },
        )
    }
}

/** 倒计时一行（D13）：显示最近的未来目标；整体关闭或无未来目标则隐藏 */
@Composable
private fun CountdownRow(countdowns: List<Countdown>, enabled: Boolean, onManage: () -> Unit) {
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
private fun CountdownManageDialog(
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
                        pickedDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
                    }
                    showPicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("取消") } },
        ) { DatePicker(state = state) }
    }
}

/** 忘停面板（D14/4.3）：就这样 / 改时间 / 丢弃；「先不管」= 计时照走，本轮不再打扰 */
@Composable
private fun ForgotStopDialog(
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

@Composable
private fun TimerDial(ui: FocusUiState) {
    val phase = ui.timer.phase
    val showRing = !ui.timer.idle && !ui.timer.endless && ui.timer.snapshot.plannedSeconds > 0
    val progress = if (showRing) ui.timer.progress else 0f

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
                if (progress > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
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
            if (ui.timer.snapshot.focusRound > 0 && ui.prefs.longBreakEvery > 0 && !ui.timer.endless) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "长休息前已专注 ${ui.timer.snapshot.focusRound % ui.prefs.longBreakEvery}" +
                        "/${ui.prefs.longBreakEvery} 个",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ── 控制按钮 ──────────────────────────────────────────────────────────────

@Composable
private fun Controls(
    ui: FocusUiState,
    vm: FocusViewModel,
    onBeforeStart: () -> Unit = {},
    onChangeSubject: () -> Unit = {},
) {
    val idle = ui.timer.idle
    val inBreak = !idle && ui.timer.phase.isBreak
    // 空闲态相位恒为 FOCUS（引擎钉住，见 PomodoroEngine.goIdle），所以文案恒为
    // 「开始专注」；第二个分支只是防御性兜底，正常永远走不到。
    // 休息中走的是「继续学习」→ resumeFromBreak()，不经过空闲态。
    val label = when {
        idle && ui.timer.phase == Phase.FOCUS -> "开始专注"
        idle -> "开始${ui.timer.phase.label}"
        inBreak -> "继续学习"
        ui.timer.paused -> "继续"
        else -> "暂停"
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                when {
                    idle -> {
                        // 第一次点开始才申请通知权限（4.6）；申请不阻塞计时
                        onBeforeStart()
                        vm.start()
                    }
                    inBreak -> vm.resumeFromBreak()
                    ui.timer.paused -> vm.resume()
                    else -> vm.pause()
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            Icon(
                if (ui.timer.running && !inBreak) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = null,
            )
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }

        if (inBreak) {
            // 休息中：不提供暂停/跳过/加时（4.7），只有结束
            OutlinedButton(
                onClick = vm::stop,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Stop, contentDescription = null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("结束休息", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else if (!idle) {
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

/** 通知权限被拒时的常驻提示：计时照常，只是通知栏看不到进度（4.6）。 */
@Composable
private fun NotificationPermissionHint(onOpenSettings: () -> Unit) {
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
private fun DurationOptionsRow(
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

/** 到点后选项（D2）：停住/进休息；不限时长时整组置灰锁定 */
@Composable
private fun AfterEndOptionsRow(
    enabled: Boolean,
    current: AfterEnd,
    onPick: (AfterEnd) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "到点后",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            AfterEnd.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = current == option,
                    enabled = enabled,
                    onClick = { onPick(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, AfterEnd.entries.size),
                ) { Text(option.label, style = MaterialTheme.typography.labelSmall) }
            }
        }
        if (!enabled) {
            Text(
                text = "不限时长没有「到点」，此选项不可用（D2）。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 地点行（D10）：当前地点 + 显式「更改」动作（防误触，与换科目同款） */
@Composable
private fun PlaceOptionsRow(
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
private fun PlacePickerDialog(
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagSection(
    ui: FocusUiState,
    onPickForNext: (String) -> Unit,
    onChangeSubject: (String) -> Unit,
    onNew: () -> Unit,
    onManage: () -> Unit,
) {
    val tags = ui.tags.map { it.name }
    // 课名候选默认收起：一次性铺 30 个芯片只会让人找不到重点
    var showCourseNames by remember { mutableStateOf(false) }
    // 休息中不提供换科目（4.7）：引擎的 changeSubject 会直接忽略，chip 也就跟着置灰，
    // 免得点了没反应。要换科目先点「继续学习」回到专注段。
    val chipsEnabled = ui.timer.idle || ui.timer.phase == Phase.FOCUS
    // 「当前科目」的权威来源：计时中的专注段看快照（从课表直接开的段、通知栏换的段
    // 都可能没经过 ui.tagName），空闲态才看预选值。选中态一律跟它走，否则计时盘
    // 副标题写着新科目、chip 还高亮着旧科目。
    val currentName = currentSubjectName(
        idle = ui.timer.idle,
        phase = ui.timer.phase,
        snapshotTagName = ui.timer.snapshot.tagName,
        preselected = ui.tagName,
    )
    val onPick: (String) -> Unit = { name ->
        when (tagChipAction(ui.timer.idle, ui.timer.phase, currentName, name)) {
            TagChipAction.PICK_ONLY -> onPickForNext(name)
            TagChipAction.CHANGE_SUBJECT -> onChangeSubject(name)
            TagChipAction.IGNORED -> Unit
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "标签",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onManage) { Text("管理") }
        }
        // 空态：一张标签都没有时给一句引导，不让人对着空芯片区发呆
        if (tags.isEmpty() && ui.courseCandidates.isEmpty()) {
            Text(
                text = "还没有科目标签。点「＋ 新建」建一个，或从课表选课名。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tags.forEach { name ->
                FilterChip(
                    selected = currentName == name,
                    onClick = { onPick(name) },
                    enabled = chipsEnabled,
                    label = { Text(name) },
                )
            }
            // 选中的是课名（不在标签表里）时也画出来，否则看不出自己选了什么
            if (currentName.isNotBlank() && currentName !in tags) {
                FilterChip(
                    selected = true,
                    onClick = { onPick(currentName) },
                    enabled = chipsEnabled,
                    label = { Text(currentName) },
                )
            }
            FilterChip(
                selected = false,
                onClick = onNew,
                label = { Text("＋ 新建") },
                leadingIcon = {
                    Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(16.dp))
                },
            )
            if (ui.courseCandidates.isNotEmpty()) {
                FilterChip(
                    selected = showCourseNames,
                    onClick = { showCourseNames = !showCourseNames },
                    label = { Text(if (showCourseNames) "收起课名" else "从课表选") },
                )
            }
        }
        if (showCourseNames) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ui.courseCandidates.forEach { name ->
                    FilterChip(
                        selected = currentName == name,
                        onClick = { onPick(name) },
                        enabled = chipsEnabled,
                        label = { Text(name) },
                    )
                }
            }
        }
        if (!chipsEnabled) {
            Text(
                text = "休息中不能换科目，点「继续学习」回到专注后可选。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (currentName.isNotBlank()) {
            Text(
                // 计时中换了科目，这句说的是"接下来这段"；空闲时是"下一次记录"
                text = if (ui.timer.idle) {
                    "本次记录会记到「$currentName」"
                } else {
                    "当前这段记到「$currentName」，点其他科目当秒切换"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 标签管理：改名 / 删除。删除是归档 —— 历史记录里的标签名照旧显示 */
@Composable
private fun TagManageDialog(
    tags: List<FocusTagEntity>,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var editingId by remember { mutableStateOf<Long?>(null) }
    var editingText by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<FocusTagEntity?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理标签") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (tags.isEmpty()) {
                    Text("还没有标签，先新建一个。", style = MaterialTheme.typography.bodyMedium)
                }
                tags.forEach { tag ->
                    if (editingId == tag.id) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedTextField(
                                value = editingText,
                                onValueChange = { editingText = it.take(16) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = {
                                    onRename(tag.id, editingText)
                                    editingId = null
                                },
                                enabled = editingText.trim().isNotEmpty(),
                            ) { Text("保存") }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = tag.name,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                editingId = tag.id
                                editingText = tag.name
                            }) { Text("改名") }
                            TextButton(onClick = { pendingDelete = tag }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )

    pendingDelete?.let { tag ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除标签「${tag.name}」？") },
            text = {
                Text(
                    text = "以后不再出现在选择列表里。已经记下的专注记录不受影响，" +
                        "那些记录里还会显示这个名字。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(tag.id)
                    pendingDelete = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }
}

// ── 今日统计 ──────────────────────────────────────────────────────────────

@Composable
private fun TodayCard(ui: FocusUiState, onManual: () -> Unit) {
    // D19：今天摘要按"一次学习"折叠计次数；净学习不含休息
    val chains = remember(ui.todayRecords) {
        FocusSegments.groupAdjacent(ui.todayRecords, { it.isBackfilled })
    }
    val todayNet = remember(chains) { chains.sumOf { FocusSegments.chainTotals(it).studySeconds } }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("今天", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onManual) {
                    Icon(Icons.Filled.EditNote, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("补录")
                }
            }
            Row(Modifier.fillMaxWidth()) {
                StatCell("次数", "${chains.size} 次", Modifier.weight(1f))
                StatCell("净学习", FocusStats.humanDuration(todayNet), Modifier.weight(1f))
                StatCell("本周", FocusStats.humanDuration(ui.summary.week.seconds), Modifier.weight(1f))
            }
            Text(
                text = "本月净学习 ${FocusStats.humanDuration(ui.summary.month.seconds)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "统计按凌晨 4 点划分一天：学到凌晨 1 点算前一天晚上。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}

// ── 今天的记录 ────────────────────────────────────────────────────────────

@Composable
private fun TodayRecords(
    records: List<FocusRecord>,
    onDelete: (Long) -> Unit,
    onEdit: (Long) -> Unit,
) {
    if (records.isEmpty()) {
        Text(
            text = "今天还没有记录。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    // D7/D17：相邻段自动折叠成"一次学习"；补录独行；进行中单链
    val chains = remember(records) {
        FocusSegments.groupAdjacent(records, { it.isBackfilled })
    }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val zone = remember { ZoneId.systemDefault() }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "今天的记录",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        chains.forEach { chain ->
            FoldedChainRow(chain, fmt, zone, onDelete, onEdit)
        }
    }
}

/** 折叠行：时间跨度 + 净学习/含休息；多段可展开看各段，单段直接给删除 */
@Composable
private fun FoldedChainRow(
    chain: FocusSegments.FocusChain,
    fmt: DateTimeFormatter,
    zone: ZoneId,
    onDelete: (Long) -> Unit,
    onEdit: (Long) -> Unit,
) {
    val totals = remember(chain) { FocusSegments.chainTotals(chain) }
    var expanded by remember(chain) { mutableStateOf(false) }
    val first = chain.records.first()
    val running = chain.records.any { it.endedAt == 0L }
    val span = buildString {
        append(Instant.ofEpochMilli(totals.spanStart).atZone(zone).format(fmt))
        append("–")
        append(Instant.ofEpochMilli(totals.spanEnd).atZone(zone).format(fmt))
    }

    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                // 单段折叠行：整行点击进编辑面板（多段走展开图标）
                .then(if (chain.records.size == 1) Modifier.clickable { onEdit(first.id) } else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = span,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(min = 88.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = buildString {
                        append(totals.perTag.firstOrNull()?.tagName ?: "学习")
                        append(" · 净 ")
                        append(FocusStats.humanDuration(totals.studySeconds))
                        if (totals.restSeconds > 0) {
                            append(" · 含休息 ${totals.restSeconds / 60} 分")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = when {
                        running -> "进行中"
                        chain.records.size == 1 && first.isBackfilled -> "补录"
                        else -> "${chain.records.size} 段 · 点按展开"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (chain.records.size > 1) {
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Filled.Close else Icons.Filled.Add,
                        contentDescription = "展开/收起分段",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                IconButton(onClick = { onDelete(first.id) }) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "删除这条记录",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (expanded && chain.records.size > 1) {
            chain.records.sortedBy { it.startedAt }.forEach { r ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onEdit(r.id) }
                        .padding(start = 96.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = r.tagName.ifBlank { FocusStats.UNTAGGED } +
                                if (r.phase.isBreak) "（休息）" else "",
                            style = MaterialTheme.typography.bodySmall,
                            // 休息段浅色（D5）
                            color = if (r.phase.isBreak) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = FocusStats.humanDuration(r.actualSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(r.id) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "删除这条记录",
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

/** 本次提醒（D11）：只影响当前这一段的到点提示，不落库不进统计 */
@Composable
private fun EndAlertRow(current: Boolean, onPick: (Boolean) -> Unit) {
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectPickerDialog(
    candidates: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("换科目") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "选中后当前段在这一秒封口、新科目无缝接上，计时不停。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    candidates.forEach { name ->
                        FilterChip(
                            selected = false,
                            onClick = { onPick(name) },
                            label = { Text(name) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ── 弹窗 ──────────────────────────────────────────────────────────────────

@Composable
private fun TimerSettingsDialog(
    ui: FocusUiState,
    onDismiss: () -> Unit,
    onPreset: (TimerPreset) -> Unit,
    onSave: (Int, Int, Int, Int, Boolean) -> Unit,
) {
    var focus by remember(ui.prefs.focusMinutes) { mutableStateOf(ui.prefs.focusMinutes.toString()) }
    var short by remember(ui.prefs.shortBreakMinutes) { mutableStateOf(ui.prefs.shortBreakMinutes.toString()) }
    var long by remember(ui.prefs.longBreakMinutes) { mutableStateOf(ui.prefs.longBreakMinutes.toString()) }
    var every by remember(ui.prefs.longBreakEvery) { mutableStateOf(ui.prefs.longBreakEvery.toString()) }
    var vibrateOnDone by remember(ui.prefs.vibrateOnDone) { mutableStateOf(ui.prefs.vibrateOnDone) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("计时设置") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("预设", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    TimerPreset.entries.forEachIndexed { index, preset ->
                        SegmentedButton(
                            selected = ui.prefs.preset == preset,
                            onClick = { onPreset(preset) },
                            shape = SegmentedButtonDefaults.itemShape(index, TimerPreset.entries.size),
                        ) { Text(preset.label.substringBefore(' '), style = MaterialTheme.typography.labelSmall) }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("专注", focus, Modifier.weight(1f)) { focus = it }
                    NumberField("短休", short, Modifier.weight(1f)) { short = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("长休", long, Modifier.weight(1f)) { long = it }
                    NumberField("长休间隔", every, Modifier.weight(1f)) { every = it }
                }
                Text(
                    text = "单位：分钟。长休间隔 = 每完成几个番茄进一次长休息。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                SwitchRow("到点轻震一次", vibrateOnDone) { vibrateOnDone = it }
                Text(
                    text = "段落结束时短震一下（约 150 毫秒），不出声。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    focus.toIntOrNull() ?: ui.prefs.focusMinutes,
                    short.toIntOrNull() ?: ui.prefs.shortBreakMinutes,
                    long.toIntOrNull() ?: ui.prefs.longBreakMinutes,
                    every.toIntOrNull() ?: ui.prefs.longBreakEvery,
                    vibrateOnDone,
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { raw -> onChange(raw.filter(Char::isDigit).take(3)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun NewTagDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val duplicate = name.trim().isNotEmpty() && existing.any { it.equals(name.trim(), ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建标签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(16) },
                    label = { Text("标签名") },
                    singleLine = true,
                    isError = duplicate,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (duplicate) {
                    Text(
                        text = "已经有同名标签了，直接在上面选它就行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty() && !duplicate,
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 补录（D16 改版）：日历选日期 + 填起止时刻（废弃"倒推 N 分钟"） */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ManualRecordDialog(
    onDismiss: () -> Unit,
    onConfirm: (startedAt: Long, endedAt: Long) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val dayLabels = listOf("今天", "昨天", "前天")
    var dayOffset by remember { mutableStateOf(0) }
    var pickedDate by remember { mutableStateOf<LocalDate?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var startText by remember { mutableStateOf("20:00") }
    var endText by remember { mutableStateOf("21:00") }

    val baseDate = pickedDate ?: LocalDate.now().minusDays(dayOffset.toLong())

    fun parseHm(hhmm: String): Long? {
        val parts = hhmm.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return baseDate.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    }

    val startMs = parseHm(startText)
    val endMs = parseHm(endText)?.let { if (startMs != null && it <= startMs) it + 86_400_000L else it }
    val valid = startMs != null && endMs != null && endMs - startMs >= 60_000L

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("补录专注") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("哪一天", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    dayLabels.forEachIndexed { index, label ->
                        SegmentedButton(
                            selected = pickedDate == null && dayOffset == index,
                            onClick = { dayOffset = index; pickedDate = null },
                            shape = SegmentedButtonDefaults.itemShape(index, dayLabels.size),
                        ) { Text(label) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { showPicker = true }) {
                        Text(
                            pickedDate?.format(DateTimeFormatter.ofPattern("M月d日"))
                                ?: "更早的日子（自选日期）",
                        )
                    }
                }

                Text("起止（当天 HH:mm；结束早于开始按次日算）", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = { startText = it.filter { c -> c.isDigit() || c == ':' } },
                        label = { Text("开始") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = { endText = it.filter { c -> c.isDigit() || c == ':' } },
                        label = { Text("结束") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    text = "会记成一条已完成的专注。标签用当前选中的那个。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(startMs!!, endMs!!) },
                enabled = valid,
            ) { Text("补录") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )

    if (showPicker) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = baseDate.toEpochDay() * 86_400_000L,
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        pickedDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
                    }
                    showPicker = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("取消") } },
        ) { DatePicker(state = state) }
    }
}
