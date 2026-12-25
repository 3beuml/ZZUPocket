package com.zzupocket.app.ui.focus

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusRecordList
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.StudyEmptyText
import com.zzupocket.app.ui.theme.AppMotion
import com.zzupocket.app.ui.theme.AppTokens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * 全部记录时间线（最小版）：按日期分组、按科目筛选、点一条打开现有编辑面板。
 * 不做批量操作、不做并列大 Tab——从统计页右上角进入的次级页面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusRecordsScreen(
    onBack: () -> Unit,
    vm: FocusStatsViewModel = viewModel(),
    focusVm: FocusViewModel = viewModel(),
) {
    val records by vm.records.collectAsStateWithLifecycle()
    val fmt = remember {
        RecordsFormat(zone = FocusStats.zone(), time = DateTimeFormatter.ofPattern("HH:mm"), day = DateTimeFormatter.ofPattern("M月d日"))
    }
    var editingId by remember { mutableStateOf<Long?>(null) }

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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("全部学习记录") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        RecordsTimeline(padding = padding, records = records, fmt = fmt, onPickRecord = { editingId = it })
    }

    editingId?.let { id ->
        val record = records.firstOrNull { it.id == id } ?: return@let
        RecordsEditDialog(record = record, records = records, onDismiss = { editingId = null }, focusVm = focusVm)
    }
}

private data class RecordsFormat(val zone: ZoneId, val time: DateTimeFormatter, val day: DateTimeFormatter)

@Composable
private fun RecordsTimeline(
    padding: androidx.compose.foundation.layout.PaddingValues,
    records: List<FocusRecord>,
    fmt: RecordsFormat,
    onPickRecord: (Long) -> Unit,
) {
    var subjectFilter by remember { mutableStateOf<String?>(null) }
    val subjects = remember(records) { FocusRecordList.subjects(records) }
    val grouped = remember(records, subjectFilter, fmt.zone) {
        FocusRecordList.groupByDay(FocusRecordList.filterBySubject(records, subjectFilter), fmt.zone)
    }
    // 折叠状态：null = 走默认（最近一天展开、其余天收起）；用户点过之后记住覆盖。
    // 切换科目筛选时清空覆盖，新结果重新按默认规则展开。
    var expandedOverride by remember(subjectFilter) { mutableStateOf<Set<LocalDate>?>(null) }
    val defaultExpanded = remember(grouped) {
        setOfNotNull(FocusRecordList.defaultExpandedDay(grouped))
    }
    val expandedDays = expandedOverride ?: defaultExpanded
    val onToggleDay: (LocalDate) -> Unit = { day ->
        expandedOverride = if (day in expandedDays) expandedDays - day else expandedDays + day
    }
    RecordsTimelineContent(
        padding = padding,
        filters = RecordsFilters(subjects, subjectFilter, { name -> subjectFilter = if (name == null || subjectFilter == name) null else name }),
        timeline = RecordsTimelineData(grouped, fmt, expandedDays, onToggleDay),
        onPickRecord = onPickRecord,
    )
}

private data class RecordsFilters(
    val subjects: List<String>,
    val selected: String?,
    val onPick: (String?) -> Unit,
)

private data class RecordsTimelineData(
    val grouped: Map<LocalDate, List<FocusRecord>>,
    val fmt: RecordsFormat,
    val expandedDays: Set<LocalDate>,
    /** 点某天的折叠头：展开/收起那一天 */
    val onToggleDay: (LocalDate) -> Unit,
)

/** 一天卡片里的动作（打包，避免 composable 参数超过静态检查阈值）。 */
private data class RecordsDayActions(
    val onToggle: () -> Unit,
    val onPickRecord: (Long) -> Unit,
)

@Composable
private fun RecordsTimelineContent(
    padding: androidx.compose.foundation.layout.PaddingValues,
    filters: RecordsFilters,
    timeline: RecordsTimelineData,
    onPickRecord: (Long) -> Unit,
) {
    val grouped = timeline.grouped
    val fmt = timeline.fmt
    val expandedDays = timeline.expandedDays
    val onToggleDay = timeline.onToggleDay
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppTokens.SpacePage),
        verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
    ) {
        Spacer(Modifier.height(AppTokens.SpaceTiny))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = filters.selected == null,
                onClick = { filters.onPick(null) },
                label = { Text("全部") },
            )
            filters.subjects.forEach { name ->
                FilterChip(
                    selected = filters.selected == name,
                    onClick = { filters.onPick(name) },
                    label = { Text(name) },
                )
            }
        }
        if (grouped.isEmpty()) {
            StudyEmptyText("还没有学习记录。")
        } else {
            grouped.forEach { (day, list) ->
                RecordsDayGroup(
                    day = day,
                    list = list,
                    fmt = fmt,
                    expanded = day in expandedDays,
                    actions = RecordsDayActions(
                        onToggle = { onToggleDay(day) },
                        onPickRecord = onPickRecord,
                    ),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RecordsDayGroup(
    day: LocalDate,
    list: List<FocusRecord>,
    fmt: RecordsFormat,
    expanded: Boolean,
    actions: RecordsDayActions,
) {
    val summary = remember(list) { FocusRecordList.daySummary(list) }
    // 折叠展开加高度过渡：一天记录多时收起不再"啪"地消失（2026-12-24 动效统一）
    GlassCard(
        Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = AppMotion.normal()),
    ) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // 折叠头：日期 + 摘要（N 条 · 合计 X）+ 展开/收起箭头；整行可点。
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = actions.onToggle)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = dayLabel(day, fmt.day),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${summary.count} 条 · 合计 ${FocusStats.humanDuration(summary.totalSeconds)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "收起当天记录" else "展开当天记录",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                list.forEach { record ->
                    RecordRow(
                        record = record,
                        fmt = fmt,
                        onClick = { actions.onPickRecord(record.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordsEditDialog(
    record: FocusRecord,
    records: List<FocusRecord>,
    onDismiss: () -> Unit,
    focusVm: FocusViewModel,
) {
    val (prev, next) = adjacentMergeTargets(records, record.id)
    RecordEditDialog(
        record = record,
        prev = prev,
        next = next,
        placeCustoms = emptyList(),
        onDismiss = onDismiss,
        onSaveTimes = { s, e ->
            focusVm.updateRecordTimes(record.id, s, e)
            onDismiss()
        },
        onSaveMeta = { name, pk, pd, note ->
            focusVm.updateRecordMeta(record.id, name, pk, pd, note)
            onDismiss()
        },
        onSplit = { at ->
            focusVm.splitRecord(record.id, at)
            onDismiss()
        },
        onMerge = { absorb ->
            focusVm.mergeRecords(record.id, absorb)
            onDismiss()
        },
        onDelete = {
            focusVm.deleteRecordWithUndo(record.id)
            onDismiss()
        },
    )
}

private fun dayLabel(day: LocalDate, fmt: DateTimeFormatter): String {
    val weekday = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)
    return "${day.format(fmt)} $weekday"
}

@Composable
private fun RecordRow(
    record: FocusRecord,
    fmt: RecordsFormat,
    onClick: () -> Unit,
) {
    val start = Instant.ofEpochMilli(record.startedAt).atZone(fmt.zone).format(fmt.time)
    val end = if (record.endedAt > 0) Instant.ofEpochMilli(record.endedAt).atZone(fmt.zone).format(fmt.time) else "进行中"
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$start–$end",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(horizontal = 4.dp))
        Text(
            text = record.tagName.ifBlank { FocusStats.UNTAGGED },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = FocusStats.humanDuration(record.actualSeconds),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
