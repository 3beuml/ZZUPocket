package com.zzupocket.app.ui.campus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.RoomVisit
import com.zzupocket.app.domain.RoomVisitInsights
import com.zzupocket.app.domain.RoomVisitRoomOption
import com.zzupocket.app.domain.RoomVisitSlice
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.SectionHeader
import com.zzupocket.app.ui.components.StudyEmptyText
import com.zzupocket.app.ui.components.SubjectDot
import com.zzupocket.app.ui.theme.AppTokens
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * 「我的空教室」独立页（从「教室占用」页顶栏、刷新按钮旁的入口进入）：
 *  - 常去教室 / 常去楼栋 两张环形图 + 图例（只统计用户点教室号记下的到访，按次数）；
 *  - 到访记录明细：每条可修改日期/教室、删除（带撤销）。
 *
 * 数据来自 [RoomVisitInsights]，口径是**用户自己点的到访次数**，不是学习时长。
 * 到访记录单独存本地，不进学习记录、不进备份。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomVisitScreen(
    onBack: () -> Unit,
    vm: RoomVisitViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val insights = remember(state.visits) { RoomVisitInsights.build(state.visits) }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.undo.collect { undo ->
            val result = snackbarHostState.showSnackbar(
                message = undo.message,
                actionLabel = "撤销",
                withDismissAction = false,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) vm.applyUndo(undo)
        }
    }
    LaunchedEffect(Unit) {
        vm.message.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("我的空教室") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        RoomVisitBody(
            padding = padding,
            state = state,
            insights = insights,
            onEdit = vm::openEditor,
            onRemove = vm::remove,
        )
    }

    state.editor?.let { editor ->
        RoomVisitEditDialog(
            editor = editor,
            rooms = state.roomOptions,
            loadingRooms = state.loadingRooms,
            actions = RoomVisitEditorActions(
                onDismiss = vm::closeEditor,
                onPickDate = { day -> vm.updateEditor { it.copy(date = day) } },
                onPickRoom = { option ->
                    vm.updateEditor {
                        val building = option.label.substringBefore(' ').trim()
                        it.copy(roomId = option.roomId, label = option.label, building = building)
                    }
                },
                onSave = vm::saveEditor,
            ),
        )
    }
}

/** 独立页正文：空态 / 两张环形图 / 到访记录列表。拆出来让 [RoomVisitScreen] 只负责 Scaffold 与弹窗。 */
@Composable
private fun RoomVisitBody(
    padding: PaddingValues,
    state: RoomVisitUiState,
    insights: RoomVisitInsights.Insights,
    onEdit: (RoomVisit) -> Unit,
    onRemove: (RoomVisit) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
    ) {
        if (insights.isEmpty) {
            item(key = "empty") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(AppTokens.SpaceCard),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "还没有到访记录",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        StudyEmptyText("在「教室占用」页点教室号（如 101），就会记下一次到访；这里会统计你常去的教室和楼栋。")
                    }
                }
            }
        } else {
            item(key = "classrooms") {
                GlassCard(Modifier.fillMaxWidth()) {
                    VisitRankBlock(
                        title = "常去的教室",
                        subtitle = "按到访次数 · 前 5 名 + 其他",
                        slices = insights.classrooms,
                        totalVisits = insights.totalVisits,
                    )
                }
            }
            item(key = "buildings") {
                GlassCard(Modifier.fillMaxWidth()) {
                    VisitRankBlock(
                        title = "常去的楼栋",
                        subtitle = "按到访次数 · 前 5 名 + 其他",
                        slices = insights.buildings,
                        totalVisits = insights.totalVisits,
                    )
                }
            }
            item(key = "records-header") {
                SectionHeader(
                    title = "到访记录",
                    subtitle = "共 ${insights.totalVisits} 条 · 点一条可修改日期或教室",
                )
            }
            items(state.visits, key = { "v-${it.id}" }) { visit ->
                VisitRecordCard(visit = visit, onEdit = onEdit, onRemove = onRemove)
            }
        }
    }
}

/** 常去教室/楼栋：环形图 + 图例（放在 GlassCard 内）。 */
@Composable
private fun VisitRankBlock(
    title: String,
    subtitle: String,
    slices: List<RoomVisitSlice>,
    totalVisits: Int,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = AppTokens.subjectPalette(dark)
    val total = totalVisits.coerceAtLeast(1)
    val chartSlices = slices.mapIndexed { index, slice ->
        VisitChartSlice(
            title = slice.name,
            detail = "${slice.visits} 次 · ${(slice.visits * 100f / total).roundToInt()}%",
            visits = slice.visits,
            color = if (slice.name == RoomVisitInsights.OTHER) AppTokens.othersColor(dark) else palette[index % palette.size],
        )
    }
    Column(
        Modifier.padding(AppTokens.SpaceCard),
        verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall),
    ) {
        SectionHeader(title = title, subtitle = subtitle)
        VisitDonutChart(slices = chartSlices, centerValue = "$totalVisits 次", centerLabel = "到访")
        chartSlices.forEach { VisitLegendRow(it) }
    }
}

private data class VisitChartSlice(val title: String, val detail: String, val visits: Int, val color: Color)

/** 图例行：色点 + 标题 + 「N 次 · X%」。 */
@Composable
private fun VisitLegendRow(slice: VisitChartSlice) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall),
    ) {
        Box(Modifier.padding(top = 5.dp)) { SubjectDot(slice.color) }
        Column(Modifier.weight(1f)) {
            Text(text = slice.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = slice.detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 环形图（与图书馆「在馆习惯」同款，中心显示到访次数）。 */
@Composable
private fun VisitDonutChart(slices: List<VisitChartSlice>, centerValue: String, centerLabel: String) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(160.dp)) {
            val strokeWidth = 20.dp.toPx()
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
            val total = slices.sumOf { it.visits }.coerceAtLeast(1)
            var start = -90f
            slices.forEach { slice ->
                val sweep = 360f * slice.visits / total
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
                text = centerValue,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = centerLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 一条到访记录：教室 + 日期；点整条或「修改」进入修改弹窗，「删除」带撤销。 */
@Composable
private fun VisitRecordCard(visit: RoomVisit, onEdit: (RoomVisit) -> Unit, onRemove: (RoomVisit) -> Unit) {
    val d = RoomVisitInsights.parseDate(visit.date)
    val dateText = if (d != null) "${d.monthValue}月${d.dayOfMonth}日" else visit.date
    GlassCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = AppTokens.SpaceCard, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).clickable { onEdit(visit) }.padding(vertical = 8.dp)) {
                Text(text = visit.label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = dateText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { onEdit(visit) }) { Text("修改") }
            TextButton(onClick = { onRemove(visit) }) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * 修改到访记录的弹窗：日期（今天/昨天/前天/自选）+ 教室（从本地快照的教室里选，不用手打地址）。
 * 只允许改到不晚于今天。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoomVisitEditDialog(
    editor: RoomVisitEditorState,
    rooms: List<RoomVisitRoomOption>,
    loadingRooms: Boolean,
    actions: RoomVisitEditorActions,
) {
    var showDatePicker by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text("修改到访记录") },
        text = {
            RoomVisitEditBody(
                editor = editor,
                rooms = rooms,
                loadingRooms = loadingRooms,
                actions = actions,
                onOpenPicker = { showDatePicker = true },
            )
        },
        confirmButton = {
            TextButton(
                onClick = actions.onSave,
                enabled = editor.label.isNotBlank(),
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = actions.onDismiss) { Text("取消") } },
    )
    if (showDatePicker) {
        RoomDatePickerDialog(
            initial = editor.date,
            range = null,
            onPick = { day ->
                if (!day.isAfter(LocalDate.now())) actions.onPickDate(day)
            },
            onDismiss = { showDatePicker = false },
        )
    }
}

/** 弹窗正文：日期 + 教室列表。拆出来单独成函数，避免弹窗函数过长。 */
@Composable
private fun RoomVisitEditBody(
    editor: RoomVisitEditorState,
    rooms: List<RoomVisitRoomOption>,
    loadingRooms: Boolean,
    actions: RoomVisitEditorActions,
    onOpenPicker: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("日期", style = MaterialTheme.typography.labelLarge)
        DateChoices(current = editor.date, onPickDate = actions.onPickDate, onOpenPicker = onOpenPicker)
        Text(
            text = "当前：${editor.date.monthValue}月${editor.date.dayOfMonth}日",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        Text("教室", style = MaterialTheme.typography.labelLarge)
        RoomChoiceList(
            rooms = rooms,
            loadingRooms = loadingRooms,
            selectedRoomId = editor.roomId,
            onPickRoom = actions.onPickRoom,
        )
        Text(
            text = "当前：${editor.label.ifBlank { "未选教室" }}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 教室候选列表：来自本地空教室快照（最近一天），不用手打地址；读不到就保留原教室并提示。 */
@Composable
private fun RoomChoiceList(
    rooms: List<RoomVisitRoomOption>,
    loadingRooms: Boolean,
    selectedRoomId: Long,
    onPickRoom: (RoomVisitRoomOption) -> Unit,
) {
    if (loadingRooms) {
        StudyEmptyText("正在加载教室列表…")
        return
    }
    if (rooms.isEmpty()) {
        StudyEmptyText("本机还没有空教室快照，暂时选不了别的教室；可以直接改日期，或去「教室占用」页加载一次后再来。")
        return
    }
    Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        rooms.forEach { room ->
            val selected = room.roomId == selectedRoomId
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(AppTokens.SmallCorner))
                    .then(
                        if (selected) {
                            Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onPickRoom(room) }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = room.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** 快捷日期：今天 / 昨天 / 前天 / 自选（不允许选到未来）。 */
@Composable
private fun DateChoices(current: LocalDate, onPickDate: (LocalDate) -> Unit, onOpenPicker: () -> Unit) {
    val today = LocalDate.now()
    val choices = listOf("今天" to today, "昨天" to today.minusDays(1), "前天" to today.minusDays(2))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        choices.forEach { (label, day) ->
            val selected = current == day
            TextButton(onClick = { onPickDate(day) }) {
                Text(
                    text = label,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        TextButton(onClick = onOpenPicker) { Text("自选") }
    }
}
