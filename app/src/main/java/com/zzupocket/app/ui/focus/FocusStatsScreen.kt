package com.zzupocket.app.ui.focus

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.FocusAggregates
import com.zzupocket.app.domain.FocusCsv
import com.zzupocket.app.domain.FocusHeatmap
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.TagTotal
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.SectionHeader
import com.zzupocket.app.ui.components.StatTile
import com.zzupocket.app.ui.components.StudyEmptyText
import com.zzupocket.app.ui.components.SubjectLegendRow
import com.zzupocket.app.ui.theme.AppTokens
import com.zzupocket.app.ui.theme.AppSemanticColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.roundToInt

/** 统计周期：日 / 周 / 月 / 年 / 全部 / 自定义日期范围。 */
enum class StatsPeriod(val label: String) {
    DAY("日"), WEEK("周"), MONTH("月"), YEAR("年"), ALL("全部"), CUSTOM("自定"),
}

/** 环形图的一个切片：科目名、净秒数、颜色。 */
private data class SubjectSlice(val name: String, val seconds: Int, val color: Color)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusStatsScreen(
    onBack: () -> Unit,
    onOpenRecords: () -> Unit = {},
    vm: FocusStatsViewModel = viewModel(),
    focusVm: FocusViewModel = viewModel(),
) {
    val records by vm.records.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val zone = remember { FocusStats.zone() }
    val today = remember { FocusStats.dayKey(System.currentTimeMillis(), zone) }
    val context = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    var period by remember { mutableStateOf(StatsPeriod.WEEK) }
    var anchor by remember { mutableStateOf(today) }
    // 自定义范围：默认最近 7 天（含今天）；只在 period == CUSTOM 时生效。
    var customStart by remember { mutableStateOf(today.minusDays(6)) }
    var customEnd by remember { mutableStateOf(today) }
    var showStartPicker by remember { mutableStateOf(false) }
    var showEndPicker by remember { mutableStateOf(false) }
    var selectedBucketStart by remember { mutableStateOf<LocalDate?>(null) }
    var heatDay by remember { mutableStateOf<LocalDate?>(null) }
    var showTable by remember { mutableStateOf(false) }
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

    // 当前周期的起止（[from, to)）。ALL 从最早记录那天到今天结束，不做 400 天截断。
    val window = remember(period, anchor, customStart, customEnd, today, records, zone) {
        when (period) {
            StatsPeriod.DAY -> FocusStats.dayStart(anchor, zone) to FocusStats.dayEnd(anchor, zone)
            StatsPeriod.WEEK -> {
                val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                FocusStats.dayStart(start, zone) to FocusStats.dayStart(start.plusDays(7), zone)
            }
            StatsPeriod.MONTH -> {
                val start = FocusStats.monthStart(anchor)
                FocusStats.dayStart(start, zone) to FocusStats.dayStart(start.plusMonths(1), zone)
            }
            StatsPeriod.YEAR -> {
                val start = FocusStats.yearStart(anchor)
                FocusStats.dayStart(start, zone) to FocusStats.dayStart(start.plusYears(1), zone)
            }
            StatsPeriod.ALL -> {
                val first = FocusAggregates.firstFocusDay(records, zone) ?: today
                FocusStats.dayStart(first, zone) to FocusStats.dayEnd(today, zone)
            }
            StatsPeriod.CUSTOM -> {
                val start = minOf(customStart, customEnd)
                val end = maxOf(customStart, customEnd)
                FocusStats.dayStart(start, zone) to FocusStats.dayStart(end.plusDays(1), zone)
            }
        }
    }
    val from = window.first
    val to = window.second
    val periodRecords = remember(records, from, to) { FocusAggregates.clipToWindow(records, from, to) }

    val secondsByDay = remember(records, zone) { FocusStats.secondsByDay(records, zone) }
    val streak = remember(secondsByDay, today) { FocusHeatmap.streak(secondsByDay, today) }
    val overview = remember(records, from, to, zone) {
        FocusAggregates.periodOverview(records, from, to, zone)
    }
    val subjectTotals = remember(periodRecords, tags) {
        FocusStats.byTag(periodRecords).map { slice ->
            val id = slice.tagId ?: tags.firstOrNull { it.name == slice.tagName }?.id
            slice.copy(tagId = id, tagName = id?.let { tagId -> tags.firstOrNull { it.id == tagId }?.name } ?: slice.tagName)
        }
    }
    val tagColorArgb = remember(tags) { tags.associate { it.id to it.colorArgb } }
    val tagIdByName = remember(tags) { tags.associate { it.name to it.id } }
    fun subjectColor(slice: TagTotal, index: Int): Color {
        val id = slice.tagId ?: tagIdByName[slice.tagName]
        val explicit = id?.let { tagColorArgb[it] } ?: 0
        return if (explicit != 0) Color(explicit) else AppTokens.fallbackSubjectColor(id, index, dark)
    }
    // 环形图：前 5 类 + “其他”，其他用中性灰，避免和真实科目混淆。
    val slices = remember(subjectTotals, dark) {
        val top = subjectTotals.take(5).mapIndexed { i, s -> SubjectSlice(s.tagName, s.totals.seconds, subjectColor(s, i)) }
        if (subjectTotals.size > 5) {
            val rest = subjectTotals.drop(5).sumOf { it.totals.seconds }
            top + SubjectSlice("其他", rest, AppTokens.othersColor(dark))
        } else top
    }
    val trendBuckets = remember(records, from, to, zone) {
        FocusAggregates.trendBuckets(records, from, to, zone)
    }
    val dailyRows = remember(records, from, to, zone) {
        FocusAggregates.dailyByTag(records, from, to, zone)
    }
    val tagColumns = remember(dailyRows) { FocusAggregates.tagColumns(dailyRows) }

    LaunchedEffect(period, anchor) {
        selectedBucketStart = null
        heatDay = null
    }
    // 热力图轻提示：显示几秒后自动收起（Tomato 式轻量 tooltip 语义）。
    LaunchedEffect(heatDay) {
        if (heatDay != null) {
            delay(4000)
            heatDay = null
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
                    IconButton(onClick = onOpenRecords) {
                        Icon(Icons.Filled.History, contentDescription = "全部学习记录")
                    }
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
                .padding(horizontal = AppTokens.SpacePage),
            verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
        ) {
            Spacer(Modifier.height(AppTokens.SpaceTiny))

            // 周期切换
            PeriodTabs(period) { picked ->
                period = picked
                if (picked == StatsPeriod.CUSTOM) {
                    customStart = minOf(customStart, customEnd)
                    customEnd = maxOf(customStart, customEnd)
                }
            }
            if (period == StatsPeriod.CUSTOM) {
                CustomRangeRow(
                    start = customStart,
                    end = customEnd,
                    onPickStart = { showStartPicker = true },
                    onPickEnd = { showEndPicker = true },
                )
            } else if (period != StatsPeriod.ALL) {
                PeriodNavigator(
                    period = period,
                    anchor = anchor,
                    today = today,
                    onShift = { delta ->
                        anchor = when (period) {
                            StatsPeriod.DAY -> anchor.plusDays(delta.toLong())
                            StatsPeriod.WEEK -> anchor.plusWeeks(delta.toLong())
                            StatsPeriod.MONTH -> anchor.plusMonths(delta.toLong())
                            StatsPeriod.YEAR -> anchor.plusYears(delta.toLong())
                            StatsPeriod.ALL, StatsPeriod.CUSTOM -> anchor
                        }
                    },
                    onToday = { anchor = today },
                )
            }

            // 概览
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                        StatTile(
                            label = "本期净学习",
                            value = FocusStats.humanDuration(overview.seconds),
                            modifier = Modifier.weight(1f),
                            emphasize = true,
                        )
                        StatTile(
                            label = "学习次数",
                            value = if (overview.sessions > 0) "${overview.sessions} 次" else "—",
                            modifier = Modifier.weight(1f),
                            emphasize = true,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                        StatTile(
                            label = "日均（按有记录天数）",
                            value = if (overview.activeDays > 0) FocusStats.humanDuration(overview.averageSeconds) else "—",
                            modifier = Modifier.weight(1f),
                        )
                        StatTile(
                            label = "连续学习",
                            value = if (streak > 0) "$streak 天" else "—",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = "共 ${overview.activeDays} 天有学习记录；日均 = 净学习时长 ÷ 有记录天数。一天从凌晨 4 点算起。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 学科复习饼状图
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                    SectionHeader(title = "学科复习分布", subtitle = "净学习时长 · 按科目")
                    if (slices.isEmpty()) {
                        StudyEmptyText("这个周期还没有学习记录。")
                    } else {
                        SubjectDonut(slices = slices, netSeconds = overview.seconds)
                        val totalSeconds = slices.sumOf { it.seconds }.coerceAtLeast(1)
                        slices.forEach { slice ->
                            SubjectLegendRow(
                                name = slice.name,
                                color = slice.color,
                                trailing = "${FocusStats.humanDuration(slice.seconds)} · ${(slice.seconds * 100f / totalSeconds).roundToInt()}%",
                            )
                        }
                    }
                }
            }

            // 每日净学习柱状图
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                    SectionHeader(title = "学习时长趋势", subtitle = "净学习 · 每柱为当日或当月合计")
                    if (trendBuckets.all { it.seconds <= 0 }) {
                        StudyEmptyText("这个周期还没有学习记录。")
                    } else {
                        TrendBarChart(
                            buckets = trendBuckets,
                            selectedStart = selectedBucketStart,
                            onPick = { b -> selectedBucketStart = if (selectedBucketStart == b.start) null else b.start },
                        )
                        val picked = trendBuckets.firstOrNull { it.start == selectedBucketStart }
                        Text(
                            text = if (picked != null) {
                                "${bucketLabel(picked.start, picked.unit)} · 净学习 ${FocusStats.humanDuration(picked.seconds)}"
                            } else {
                                "点柱子查看具体时长"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 热力图：保留 53 周 + 固定四档；点格子只弹“日期 + 当天总时长”。
            GlassCard(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(vertical = AppTokens.SpaceCard),
                    verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall),
                ) {
                    SectionHeader(
                        title = "学习热力图",
                        subtitle = "每天净学习时长 · 颜色越深时长越多",
                        modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
                    )
                    FocusHeatmap(
                        secondsByDay = secondsByDay,
                        today = today,
                        selectedDay = heatDay,
                        onDayClick = { day -> heatDay = if (heatDay == day) null else day },
                        modifier = Modifier.padding(start = 12.dp),
                    )
                    HeatmapLegend(Modifier.padding(horizontal = AppTokens.SpacePage))
                    heatDay?.let { day ->
                        HeatDayTooltip(day = day, seconds = secondsByDay[day] ?: 0)
                    }
                }
            }

            // 日 × 科明细表（折叠）
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionHeader(
                            title = "每日各科明细",
                            subtitle = "净学习时长",
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { showTable = !showTable }) {
                            Text(if (showTable) "收起" else "展开")
                        }
                    }
                    if (showTable) {
                        if (dailyRows.isEmpty()) {
                            StudyEmptyText("这个周期还没有学习记录。")
                        } else {
                            DailyTagTable(rows = dailyRows, columns = tagColumns)
                        }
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

    if (showStartPicker) {
        DayPickerDialog(
            initial = customStart,
            onDismiss = { showStartPicker = false },
            onPick = { picked ->
                customStart = picked
                if (picked.isAfter(customEnd)) customEnd = picked
                showStartPicker = false
            },
        )
    }
    if (showEndPicker) {
        DayPickerDialog(
            initial = customEnd,
            onDismiss = { showEndPicker = false },
            onPick = { picked ->
                customEnd = picked
                if (picked.isBefore(customStart)) customStart = picked
                showEndPicker = false
            },
        )
    }
}

// ── 周期导航 ───────────────────────────────────────────────────────────────

@Composable
private fun PeriodTabs(current: StatsPeriod, onPick: (StatsPeriod) -> Unit) {
    val entries = StatsPeriod.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, p ->
            SegmentedButton(
                selected = current == p,
                onClick = { onPick(p) },
                shape = SegmentedButtonDefaults.itemShape(index, entries.size),
            ) { Text(p.label, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

@Composable
private fun PeriodNavigator(
    period: StatsPeriod,
    anchor: LocalDate,
    today: LocalDate,
    onShift: (Int) -> Unit,
    onToday: () -> Unit,
) {
    val fmt = remember { DateTimeFormatter.ofPattern("M月d日") }
    val label = remember(period, anchor) {
        when (period) {
            StatsPeriod.DAY -> "${anchor.monthValue}月${anchor.dayOfMonth}日 ${anchor.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)}"
            StatsPeriod.WEEK -> {
                val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val end = start.plusDays(6)
                "${start.format(fmt)}–${end.format(fmt)}"
            }
            StatsPeriod.MONTH -> "${anchor.year}年${anchor.monthValue}月"
            StatsPeriod.YEAR -> "${anchor.year}年"
            StatsPeriod.ALL -> ""
            StatsPeriod.CUSTOM -> ""
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onShift(-1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一周期")
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        IconButton(onClick = { onShift(1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一周期")
        }
        if (anchor != today) {
            TextButton(onClick = onToday) { Text("今天") }
        }
    }
}

/** 自定义范围的起止日期行。 */
@Composable
private fun CustomRangeRow(
    start: LocalDate,
    end: LocalDate,
    onPickStart: () -> Unit,
    onPickEnd: () -> Unit,
) {
    val fmt = remember { DateTimeFormatter.ofPattern("M月d日") }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        TextButton(onClick = onPickStart) { Text(start.format(fmt)) }
        Text("至", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onPickEnd) { Text(end.format(fmt)) }
    }
}

/** 单日选择弹窗（M3 DatePicker）。返回本地日期（按 UTC 解析 DatePicker 的毫秒值，与补录日期选择一致）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayPickerDialog(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.toEpochDay() * 86_400_000L,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { ms ->
                    onPick(Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate())
                } ?: onDismiss()
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    ) { DatePicker(state = state) }
}

// ── 学科环形图 ─────────────────────────────────────────────────────────────

@Composable
private fun SubjectDonut(slices: List<SubjectSlice>, netSeconds: Int) {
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
            val total = slices.sumOf { it.seconds }.coerceAtLeast(1)
            var start = -90f
            slices.forEach { slice ->
                val sweep = 360f * slice.seconds / total
                if (sweep > 0f) {
                    drawArc(
                        color = slice.color,
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                    )
                }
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

// ── 每日净学习柱状图 ───────────────────────────────────────────────────────

@Composable
private fun TrendBarChart(
    buckets: List<FocusAggregates.TrendBucket>,
    selectedStart: LocalDate?,
    onPick: (FocusAggregates.TrendBucket) -> Unit,
) {
    val maxSeconds = buckets.maxOfOrNull { it.seconds }?.coerceAtLeast(1) ?: 1
    val scroll = rememberScrollState()
    val barWidth = if (buckets.size <= 12) 28.dp else 18.dp
    val showValueOnAll = buckets.size <= 12
    // 初始滚到最新一端（年视图 12 个月里，最近有数据的月份在右侧）。
    LaunchedEffect(buckets.size) {
        // 等首帧布局完成、maxValue 有值后再滚，否则 scrollTo 无效；放得下时 maxValue 为 0，不滚。
        snapshotFlow { scroll.maxValue }.filter { it > 0 }.first()
        scroll.scrollTo(scroll.maxValue)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        buckets.forEach { bucket ->
            TrendBar(
                spec = TrendBarSpec(
                    bucket = bucket,
                    maxSeconds = maxSeconds,
                    selected = bucket.start == selectedStart,
                    showValue = showValueOnAll,
                    barWidth = barWidth,
                ),
                onPick = onPick,
            )
        }
    }
}

@Composable
private fun TrendBar(
    spec: TrendBarSpec,
    onPick: (FocusAggregates.TrendBucket) -> Unit,
) {
    val bucket = spec.bucket
    val selected = spec.selected
    val color = when {
        selected -> MaterialTheme.colorScheme.primary
        bucket.seconds > 0 -> AppSemanticColors.chartBar()
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Column(
        modifier = Modifier
            .width(spec.barWidth)
            .clickable { onPick(bucket) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (spec.showValue || selected) {
            Text(
                text = shortDuration(bucket.seconds),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        } else {
            Spacer(Modifier.height(14.dp))
        }
        Box(
            modifier = Modifier.height(110.dp).fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val ratio = bucket.seconds.toFloat() / spec.maxSeconds.toFloat()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height((110.dp * ratio).coerceAtLeast(if (bucket.seconds > 0) 3.dp else 1.dp))
                    .clip(RoundedCornerShape(topStart = AppTokens.SmallCorner, topEnd = AppTokens.SmallCorner))
                    .background(color),
            )
        }
        Text(
            text = bucketAxisLabel(bucket.start, bucket.unit),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private data class TrendBarSpec(
    val bucket: FocusAggregates.TrendBucket,
    val maxSeconds: Int,
    val selected: Boolean,
    val showValue: Boolean,
    val barWidth: androidx.compose.ui.unit.Dp,
)

private fun shortDuration(seconds: Int): String {
    if (seconds <= 0) return "0"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return when {
        h > 0 && m > 0 -> "${h}h${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

private fun bucketAxisLabel(start: LocalDate, unit: FocusAggregates.TrendUnit): String =
    when (unit) {
        FocusAggregates.TrendUnit.MONTH -> "${start.monthValue}月"
        FocusAggregates.TrendUnit.DAY -> "${start.dayOfMonth}日"
    }

private fun bucketLabel(start: LocalDate, unit: FocusAggregates.TrendUnit): String =
    when (unit) {
        FocusAggregates.TrendUnit.MONTH -> "${start.year}年${start.monthValue}月"
        FocusAggregates.TrendUnit.DAY -> "${start.monthValue}月${start.dayOfMonth}日"
    }

// ── 热力图轻提示 ───────────────────────────────────────────────────────────

/** 点热力图格子后的轻提示：只有日期 + 当天总净学习时长，不展开各科/记录。 */
@Composable
private fun HeatDayTooltip(day: LocalDate, seconds: Int) {
    val fmt = remember { DateTimeFormatter.ofPattern("M月d日") }
    val weekday = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp,
        modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "${day.format(fmt)} $weekday",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "净学习 ${FocusStats.humanDuration(seconds)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

// ── 日 × 科明细表 ──────────────────────────────────────────────────────────

@Composable
private fun DailyTagTable(
    rows: List<FocusAggregates.DailyTagRow>,
    columns: List<TagTotal>,
) {
    val fmt = remember { DateTimeFormatter.ofPattern("M/d") }
    val scroll = rememberScrollState()
    val dateWidth = 64.dp
    val cellWidth = 84.dp
    val totalWidth = 84.dp
    Column(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("日期", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(dateWidth))
            columns.forEach { col ->
                Text(
                    text = col.tagName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(cellWidth),
                )
            }
            Text(
                text = "合计",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(totalWidth),
            )
        }
        rows.sortedByDescending { it.day }.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.day.format(fmt),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.width(dateWidth),
                )
                val byKey = row.cells.associateBy { FocusAggregates.tagKey(it) }
                columns.forEach { col ->
                    val cell = byKey[FocusAggregates.tagKey(col)]?.totals?.seconds ?: 0
                    Text(
                        text = if (cell > 0) FocusStats.humanDuration(cell) else "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cell > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(cellWidth),
                        maxLines = 1,
                    )
                }
                Text(
                    text = FocusStats.humanDuration(row.totalSeconds),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(totalWidth),
                    maxLines = 1,
                )
            }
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
