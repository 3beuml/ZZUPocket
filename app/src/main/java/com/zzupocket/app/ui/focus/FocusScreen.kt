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
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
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
import com.zzupocket.app.domain.Countdown
import com.zzupocket.app.domain.DEFAULT_PLACE_KINDS
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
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
        // 悬浮 dock 是覆盖层（画在页面之上），Scaffold 默认把 snackbar 贴在内容最底部，
        // 于是「已删除 · 撤销」会被 dock 胶囊压住大半。这里把 host 整体抬高 dock 的高度，
        // 让它落在胶囊上方——撤销是可操作提示，被挡住等于丢了撤销机会。
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = DOCK_CLEARANCE),
            )
        },
        topBar = {
            TopAppBar(
                title = { Text("学习记录") },
                actions = {
                    // 摘要隐藏时仍需能新增、管理或重新开启倒计时。
                    IconButton(onClick = { showCountdownManager = true }) {
                        Icon(Icons.Filled.Event, contentDescription = "倒计时管理")
                    }
                    // 补录提到顶栏：它是时长追踪类产品的"一等公民"（忘了开表是常态），
                    // 原来藏在今日卡右上角一个小字按钮里，很难找。
                    IconButton(onClick = { showManual = true }) {
                        Icon(Icons.Filled.EditNote, contentDescription = "补录一段学习")
                    }
                    IconButton(onClick = onOpenStats) {
                        Icon(Icons.Filled.Insights, contentDescription = "学习统计")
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

            // 空闲态紧接着放今日摘要：首屏是"计时盘 + 一个按钮 + 今天学了多久"，
            // 才有事可看。计时中把它挪到下面去（见文件末尾的顺序），
            // 让计时相关的选项先出现。
            if (ui.timer.idle) {
                TodayCard(ui, onManual = { showManual = true })
            }

            if (!ui.timer.idle) {
                // 点开始才出现（D19）；先以默认（不限）开跑，中途可调（分叉 C）
                DurationOptionsRow(
                    endless = ui.timer.endless,
                    plannedMinutes = if (ui.timer.endless) null else ui.timer.snapshot.plannedSeconds / 60,
                    onPick = vm::setDuration,
                )
                // A1b：删掉了「到点后：停住/进休息」这一行。休息段只由"进休息"产生，
                // 那条路径随阶段机一起删了，所以这里没有可选项——到点行为固定为"停住"
                // （只提示一次、计时继续走），这正是记录器需要的语义。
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

            // 到点轻震：原来在「计时设置」对话框里，对话框随番茄设置一起删了，
            // 但它是记录器还在用的正规设置，挪到这里常驻。
            VibrateOnDoneRow(
                enabled = ui.prefs.vibrateOnDone,
                onChange = vm::setVibrateOnDone,
            )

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

            // 计时中才把今日摘要放这儿（空闲态已在计时盘下面，见上）
            if (!ui.timer.idle) {
                TodayCard(ui, onManual = { showManual = true })
            }

            TodayRecords(
                records = ui.todayRecords,
                onDelete = vm::deleteRecordWithUndo,
                onEdit = { editingRecordId = it },
                onContinue = vm::continueFrom,
            )

            // 首日冷启动引导（空态）：一句话讲清"坐下就能开始"
            if (ui.timer.idle && ui.todayRecords.isEmpty()) {
                Text(
                    text = "坐下就能开始：点「开始记录」直接计时（不限时），科目和地点随时可改。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(24.dp))
        }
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
            onSetColor = vm::setTagColor,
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
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
