package com.zzupocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.ui.theme.AppTokens
import kotlinx.coroutines.delay
import java.time.LocalDate

/**
 * 学习统计页（入口）：只负责状态、副作用与页面骨架。
 *
 * 周期窗口/聚合在 [rememberFocusStatsDerived]，周期控件在 FocusStatsPeriodControls.kt，
 * 环形/柱状/热力图/明细在 FocusStatsCharts.kt，各卡片在 FocusStatsCards.kt，
 * CSV 导出弹窗在 FocusStatsExport.kt。拆分前行为不变。
 */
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

    val state = remember(today) { FocusStatsUiState(today) }

    val snackbarHostState = remember { SnackbarHostState() }
    StatsUndoEffect(focusVm, snackbarHostState)

    val query = state.query(today)
    val derived = rememberFocusStatsDerived(
        query = query,
        records = records,
        tags = tags,
        zone = zone,
    )
    val csv = rememberStatsCsvExport(records = records, today = today, zone = zone)

    LaunchedEffect(state.period, state.anchor) {
        state.selectedBucketStart = null
        state.heatDay = null
    }
    // 热力图轻提示：显示几秒后自动收起（Tomato 式轻量 tooltip 语义）。
    LaunchedEffect(state.heatDay) {
        if (state.heatDay != null) {
            delay(4000)
            state.heatDay = null
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            StatsTopBar(
                onBack = onBack,
                onOpenRecords = onOpenRecords,
                onExport = { state.showExportDialog = true },
            )
        },
    ) { padding ->
        StatsContent(
            padding = padding,
            query = query,
            today = today,
            derived = derived,
            state = state,
        )
    }

    StatsDialogs(state = state, csv = csv)
}

/** 撤销提示：编辑/删除/合并后的 Snackbar「撤销」→ 恢复原记录。 */
@Composable
private fun StatsUndoEffect(focusVm: FocusViewModel, snackbarHostState: SnackbarHostState) {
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
}

/** 导出范围弹窗 + 自定范围的两个日期选择弹窗。 */
@Composable
private fun StatsDialogs(state: FocusStatsUiState, csv: StatsCsvExportController) {
    if (state.showExportDialog) {
        ExportDialog(onDismiss = { state.showExportDialog = false }) { scope ->
            csv.start(scope)
            state.showExportDialog = false
        }
    }
    if (state.showStartPicker) {
        DayPickerDialog(
            initial = state.customStart,
            onDismiss = { state.showStartPicker = false },
            onPick = { picked -> state.pickStart(picked) },
        )
    }
    if (state.showEndPicker) {
        DayPickerDialog(
            initial = state.customEnd,
            onDismiss = { state.showEndPicker = false },
            onPick = { picked -> state.pickEnd(picked) },
        )
    }
}

/** 顶栏：返回 / 全部学习记录 / 导出 CSV。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatsTopBar(onBack: () -> Unit, onOpenRecords: () -> Unit, onExport: () -> Unit) {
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
            IconButton(onClick = onExport) {
                Icon(Icons.Filled.FileDownload, contentDescription = "导出 CSV")
            }
        },
    )
}

/** 页面主体：周期区 + 五张卡。回调都转给 [FocusStatsUiState]。 */
@Composable
private fun StatsContent(
    padding: androidx.compose.foundation.layout.PaddingValues,
    query: FocusStatsQuery,
    today: LocalDate,
    derived: FocusStatsDerived,
    state: FocusStatsUiState,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = AppTokens.SpacePage),
        verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
    ) {
        Spacer(Modifier.height(AppTokens.SpaceTiny))

        StatsPeriodSection(
            query = query,
            actions = StatsPeriodActions(
                onPickPeriod = { picked -> state.pickPeriod(picked) },
                onPickStart = { state.showStartPicker = true },
                onPickEnd = { state.showEndPicker = true },
                onShift = { delta -> state.shift(delta) },
                onToday = { state.anchor = today },
            ),
        )

        StatsOverviewCard(overview = derived.overview, streak = derived.streak)

        StatsSubjectCard(slices = derived.slices, netSeconds = derived.overview.seconds)

        StatsTrendCard(
            buckets = derived.trendBuckets,
            selectedStart = state.selectedBucketStart,
            onPick = { b ->
                state.selectedBucketStart = if (state.selectedBucketStart == b.start) null else b.start
            },
        )

        StatsHeatmapCard(
            secondsByDay = derived.secondsByDay,
            today = today,
            heatDay = state.heatDay,
            onPickDay = { day -> state.heatDay = if (state.heatDay == day) null else day },
        )

        StatsDetailTableCard(
            rows = derived.dailyRows,
            columns = derived.tagColumns,
            expanded = state.showTable,
            onToggle = { state.showTable = !state.showTable },
        )

        Spacer(Modifier.height(24.dp))
    }
}

/** 周期切换 + 自定范围/前后翻页：把三个控件的显隐规则收在一处。 */
@Composable
private fun StatsPeriodSection(
    query: FocusStatsQuery,
    actions: StatsPeriodActions,
) {
    PeriodTabs(query.period, actions.onPickPeriod)
    if (query.period == StatsPeriod.CUSTOM) {
        CustomRangeRow(
            start = query.customStart,
            end = query.customEnd,
            onPickStart = actions.onPickStart,
            onPickEnd = actions.onPickEnd,
        )
    } else if (query.period != StatsPeriod.ALL) {
        PeriodNavigator(
            period = query.period,
            anchor = query.anchor,
            today = query.today,
            onShift = actions.onShift,
            onToday = actions.onToday,
        )
    }
}

/** 周期区的回调集合（打包后避免超长参数列表）。 */
private data class StatsPeriodActions(
    val onPickPeriod: (StatsPeriod) -> Unit,
    val onPickStart: () -> Unit,
    val onPickEnd: () -> Unit,
    val onShift: (Int) -> Unit,
    val onToday: () -> Unit,
)
