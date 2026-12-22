package com.zzupocket.app.ui.focus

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.StudyEmptyText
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
    val subjects = remember(records) {
        records.filter { it.phase == Phase.FOCUS }
            .map { it.tagName.ifBlank { FocusStats.UNTAGGED } }
            .distinct()
            .sorted()
    }
    val grouped = remember(records, subjectFilter, fmt.zone) {
        records.filter { it.phase == Phase.FOCUS }
            .filter { subjectFilter == null || it.tagName.ifBlank { FocusStats.UNTAGGED } == subjectFilter }
            .groupBy { FocusStats.dayKey(it.startedAt, fmt.zone) }
            .toSortedMap(compareByDescending { it })
    }
    RecordsTimelineContent(
        padding = padding,
        filters = RecordsFilters(subjects, subjectFilter, { name -> subjectFilter = if (name == null || subjectFilter == name) null else name }),
        timeline = RecordsTimelineData(grouped, fmt),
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
                RecordsDayGroup(day, list, fmt, onPickRecord)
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
    onPickRecord: (Long) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = dayLabel(day, fmt.day),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            list.sortedByDescending { it.startedAt }.forEach { record ->
                RecordRow(
                    record = record,
                    fmt = fmt,
                    onClick = { onPickRecord(record.id) },
                )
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
