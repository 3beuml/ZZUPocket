package com.zzupocket.app.ui.focus

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.FocusCsv
import com.zzupocket.app.domain.FocusHeatmap
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTotals
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.TagTotal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** 统计周期（D18/B3：本周/本月/今年/总记录；与上周对比已否决） */
enum class StatsPeriod(val label: String) {
    WEEK("本周"), MONTH("本月"), YEAR("今年"), ALL("总记录"),
}

/** 环形图维度（D18：科目/地点/时段一键切换，待定项 3） */
enum class StatsDim(val label: String) {
    SUBJECT("科目"), PLACE("地点"), TIME("时段"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusStatsScreen(
    onBack: () -> Unit,
    vm: FocusStatsViewModel = viewModel(),
    focusVm: FocusViewModel = viewModel(),
) {
    val records by vm.records.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val tagNames = remember(tags) { tags.associate { it.id to it.name } }
    val zone = remember { FocusStats.zone() }
    val today = remember { FocusStats.dayKey(System.currentTimeMillis(), zone) }
    val context = LocalContext.current

    var period by remember { mutableStateOf(StatsPeriod.WEEK) }
    var dim by remember { mutableStateOf(StatsDim.SUBJECT) }
    var selectedDay by remember { mutableStateOf<LocalDate?>(null) }
    var editingRecordId by remember { mutableStateOf<Long?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var pendingCsv by remember { mutableStateOf<String?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        focusVm.undo.collect { undo ->
            val result = snackbarHostState.showSnackbar(
                message = undo.message,
                actionLabel = "撤销",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) {
                focusVm.restoreSessions(undo.rows)
            }
        }
    }

    // CSV 导出（D20）：SAF 系统保存对话框，用户自选位置；BOM 保证 Excel 不乱码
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

    val window = remember(period, today, zone) {
        when (period) {
            StatsPeriod.WEEK -> FocusStats.dayStart(FocusStats.weekStart(today), zone) to FocusStats.dayEnd(today, zone)
            StatsPeriod.MONTH -> FocusStats.dayStart(FocusStats.monthStart(today), zone) to FocusStats.dayEnd(today, zone)
            StatsPeriod.YEAR -> FocusStats.dayStart(FocusStats.yearStart(today), zone) to FocusStats.dayEnd(today, zone)
            StatsPeriod.ALL -> null
        }
    }
    // 读时裁剪（5.4.3）：跨 4 点的记录按占比拆进所选周期
    val periodRecords = remember(records, window) {
        if (window == null) records
        else records.mapNotNull { FocusSegments.clipAcrossDay(it, window.first, window.second) }
    }
    // A2：次数按折叠后的"一次学习"数（D7），不再数 completed 的番茄
    val periodTotals = remember(periodRecords, zone) { FocusStats.totals(periodRecords, zone) }
    val net = periodTotals.seconds
    val secondsByDay = remember(records) { FocusStats.secondsByDay(records, zone) }
    val streak = remember(secondsByDay, today) { FocusHeatmap.streak(secondsByDay, today) }
    // 当天记录（热力图点天）：读时裁剪把跨 4 点的记录算进各自的那天
    val dayRecords = remember(selectedDay, records, zone) {
        selectedDay?.let { day ->
            records.mapNotNull {
                FocusSegments.clipAcrossDay(
                    it,
                    FocusStats.dayStart(day, zone),
                    FocusStats.dayEnd(day, zone),
                )
            }
                .filter { it.phase == Phase.FOCUS && it.actualSeconds > 0 }
                .sortedBy { it.startedAt }
        } ?: emptyList()
    }

    val placeStats = remember(periodRecords) { FocusStats.byPlace(periodRecords) }
    val dimStats = remember(periodRecords, dim, tagNames) {
        when (dim) {
            StatsDim.SUBJECT -> FocusStats.byTag(periodRecords).map { slice ->
                // B4：有 tagId 的按 tagId 聚合，显示名映射成标签表里的当前名
                slice.copy(tagName = slice.tagId?.let { id -> tagNames[id] } ?: slice.tagName)
            }
            StatsDim.PLACE -> FocusStats.byPlace(periodRecords)
            StatsDim.TIME -> FocusStats.byTimeOfDay(periodRecords, zone)
        }
    }
    // 环形只显示前 5 类 + "其他"（D18）
    val slices = remember(dimStats) {
        val top = dimStats.take(5)
        if (dimStats.size > 5) {
            val rest = dimStats.drop(5).sumOf { it.totals.seconds }
            top + TagTotal(tagId = null, tagName = "其他", totals = FocusTotals(rest))
        } else {
            top
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("学习统计") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showExportDialog = true }) {
                        Icon(Icons.Filled.FileDownload, contentDescription = "导出 CSV")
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
            Spacer(Modifier.height(4.dp))

            OverviewCard(allNetSeconds = FocusStats.totals(records).seconds, streak = streak)

            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (periodTotals.sessions > 0) {
                            "净学习 · ${period.label} · ${periodTotals.sessions} 次"
                        } else {
                            "净学习 · ${period.label}"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    PeriodTabs(period) { period = it }
                    DimTabs(dim) { dim = it }
                    if (slices.isEmpty()) {
                        Text(
                            text = "这个周期还没有记录。去计时页开一段吧。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        DonutRing(slices, net)
                        val totalSeconds = slices.sumOf { it.totals.seconds }.coerceAtLeast(1)
                        slices.forEachIndexed { index, slice ->
                            SliceRow(slice, totalSeconds, sliceColor(index))
                        }
                    }
                }
            }

            PlaceCard(placeStats, period.label)

            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "学习热力图",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    FocusHeatmap(
                        secondsByDay = secondsByDay,
                        today = today,
                        selectedDay = selectedDay,
                        onDayClick = { day ->
                            selectedDay = if (selectedDay == day) null else day
                        },
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    SelectedDayLine(selectedDay, secondsByDay)
                    HeatmapLegend(Modifier.padding(horizontal = 16.dp))
                    if (selectedDay != null) {
                        SelectedDayRecords(dayRecords = dayRecords, onEdit = { editingRecordId = it })
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showExportDialog) {
        ExportDialog(onDismiss = { showExportDialog = false }) { scope ->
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
            showExportDialog = false
        }
    }

    editingRecordId?.let { id ->
        val record = dayRecords.firstOrNull { it.id == id }
        if (record == null) {
            editingRecordId = null
        } else {
            val (prev, next) = adjacentMergeTargets(dayRecords, id)
            RecordEditDialog(
                record = record,
                prev = prev,
                next = next,
                placeCustoms = emptyList(),
                onDismiss = { editingRecordId = null },
                onSaveTimes = { s, e ->
                    focusVm.updateRecordTimes(id, s, e)
                    editingRecordId = null
                },
                onSaveMeta = { name, pk, pd, note ->
                    focusVm.updateRecordMeta(id, name, pk, pd, note)
                    editingRecordId = null
                },
                onSplit = { at ->
                    focusVm.splitRecord(id, at)
                    editingRecordId = null
                },
                onMerge = { absorb ->
                    focusVm.mergeRecords(id, absorb)
                    editingRecordId = null
                },
                onDelete = {
                    focusVm.deleteRecordWithUndo(id)
                    editingRecordId = null
                },
            )
        }
    }
}

/** 导出范围（D20：全量，可选用周/月） */
enum class ExportScope(val label: String) {
    ALL("全部"), MONTH("本月"), WEEK("本周"),
}

@Composable
private fun ExportDialog(onDismiss: () -> Unit, onConfirm: (ExportScope) -> Unit) {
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

@Composable
private fun OverviewCard(allNetSeconds: Int, streak: Int) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth()) {
                BigStat(
                    label = "累计净学习",
                    value = FocusStats.humanDuration(allNetSeconds),
                    modifier = Modifier.weight(1f),
                )
                BigStat(
                    label = "连续学习",
                    value = if (streak > 0) "$streak 天" else "—",
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = "一天从凌晨 4 点算起：学到凌晨 1 点记在前一天晚上。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BigStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun PeriodTabs(current: StatsPeriod, onPick: (StatsPeriod) -> Unit) {
    val entries = StatsPeriod.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, p ->
            SegmentedButton(
                selected = current == p,
                onClick = { onPick(p) },
                shape = SegmentedButtonDefaults.itemShape(index, entries.size),
            ) { Text(p.label, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
private fun DimTabs(current: StatsDim, onPick: (StatsDim) -> Unit) {
    val entries = StatsDim.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, d ->
            SegmentedButton(
                selected = current == d,
                onClick = { onPick(d) },
                shape = SegmentedButtonDefaults.itemShape(index, entries.size),
            ) { Text(d.label, style = MaterialTheme.typography.labelSmall) }
        }
    }
}

private fun sliceColor(index: Int): Color = when (index % 3) {
    0 -> Color(0xFF6C8CFF)
    1 -> Color(0xFF3FB984)
    else -> Color(0xFFE0A458)
}

/** 科目/地点/时段环形图（D18）：中心净学习，外圈占比，前 5 + 其他 */
@Composable
private fun DonutRing(slices: List<TagTotal>, netSeconds: Int) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(180.dp)) {
            val strokeWidth = 22.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
            )
            val total = slices.sumOf { it.totals.seconds }.coerceAtLeast(1)
            var start = -90f
            slices.forEachIndexed { index, slice ->
                val sweep = 360f * slice.totals.seconds / total
                drawArc(
                    color = sliceColor(index),
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                )
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = FocusStats.humanDuration(netSeconds),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "净学习",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SliceRow(slice: TagTotal, totalSeconds: Int, color: Color) {
    val percent = if (totalSeconds > 0) slice.totals.seconds * 100f / totalSeconds else 0f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(8.dp))
        Text(text = slice.tagName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            text = "${FocusStats.humanDuration(slice.totals.seconds)} · ${percent.roundToInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 地点偏好（D18）：所选周期内按地点大类的时长条形 */
@Composable
private fun PlaceCard(placeStats: List<TagTotal>, periodLabel: String) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "地点偏好 · ${periodLabel}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (placeStats.isEmpty()) {
                Text(
                    text = "这个周期还没有记录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            val max = placeStats.maxOf { it.totals.seconds }.coerceAtLeast(1)
            placeStats.forEach { place ->
                StatBarRow(place.tagName, place.totals.seconds, max)
            }
        }
    }
}

/** 时长条形行：一眼比长短，不用读数 */
@Composable
private fun StatBarRow(label: String, seconds: Int, maxSeconds: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = FocusStats.humanDuration(seconds),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val ratio = seconds.toFloat() / maxSeconds.toFloat()
            Box(
                Modifier
                    .fillMaxWidth(ratio.coerceIn(0.02f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun SelectedDayLine(day: LocalDate?, secondsByDay: Map<LocalDate, Int>) {
    val text = if (day == null) {
        "点一下格子看那天的详情"
    } else {
        val weekday = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)
        val fmt = DateTimeFormatter.ofPattern("M月d日")
        val seconds = secondsByDay[day] ?: 0
        "${day.format(fmt)} $weekday · ${FocusStats.humanDuration(seconds)}"
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** 热力图点天 → 当天记录列表（D18）；行可点进编辑面板（D15） */
@Composable
private fun SelectedDayRecords(dayRecords: List<FocusRecord>, onEdit: (Long) -> Unit) {
    val zone = remember { FocusStats.zone() }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "当天记录",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (dayRecords.isEmpty()) {
            Text(
                text = "当天没有学习记录。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            dayRecords.forEach { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { onEdit(r.id) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = Instant.ofEpochMilli(r.startedAt).atZone(zone).format(fmt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(48.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = r.tagName.ifBlank { FocusStats.UNTAGGED } +
                                if (r.placeKind.isNotBlank()) " · ${r.placeKind}" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        text = FocusStats.humanDuration(r.actualSeconds),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
