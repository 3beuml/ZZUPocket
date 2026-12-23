package com.zzupocket.app.ui.campus

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.domain.Building
import com.zzupocket.app.domain.Campus
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.ROOM_SNAPSHOT_COMPLETE_MIN_ROOMS
import com.zzupocket.app.domain.RoomRow
import com.zzupocket.app.domain.RoomSnapshotSummary
import com.zzupocket.app.domain.RoomVisitNames
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.FailureCard
import com.zzupocket.app.ui.components.HintText
import com.zzupocket.app.ui.components.RelativeTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter


/**
 * 教室占用表。
 *
 * 一行一间教室，一排格子对应各节次：**填色 = 那节有课，空白 = 可以用**。
 * 列之间有两级分界线：两节之间（1-2 | 3-4 | …）一道窄虚线同一节次的判断把
 * "同一次课"圈在一起；上/下午/晚上之间一道更宽的竖向实线切段落（表头顶上
 * 也按组标出时段）。分界从节次表的 dayPart/时间差推导，不写死 4+4+2。
 * 按楼分组、楼内按教室号升序（低楼层自然在前）、不显示楼层标题。
 *
 * 工具栏刻意压到两行：日期（可点开日历）+ 筛选按钮 / 节次筛选 chips。
 * 校区不常换，收进筛选面板了。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RoomScreen(
    onBack: () -> Unit,
    /** 顶栏「我的空教室」入口（到访统计独立页） */
    onOpenVisitInsights: () -> Unit = {},
    /** 网关认证提示的"去补录密码"入口（已登录老用户没有登出功能，靠它才能到登录表单） */
    onOpenLogin: () -> Unit = {},
    vm: RoomViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // 到访 VM 在函数体内取：点教室号时记一笔、弹撤销提示；统计与修改在独立页（RoomVisitScreen）
    val visitVm: RoomVisitViewModel = viewModel()
    val listState = rememberLazyListState()
    val currentUnit = vm.currentUnitNo()
    // 节次分界（两节连排/时段）从 periods 推导：表头和数据行共用一份，行列不错位
    val unitMarks = remember(state.periods) { unitDividers(state.periods) }

    val shouldLoadMore by remember { derivedLoadMore(listState) }
    LaunchedEffect(shouldLoadMore) { if (shouldLoadMore) vm.loadMore() }

    // 到访记录的撤销/提示：Snackbar（「已记下 … · 撤销」）
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        visitVm.undo.collect { undo ->
            val result = snackbarHostState.showSnackbar(
                message = undo.message,
                actionLabel = "撤销",
                withDismissAction = false,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) visitVm.applyUndo(undo)
        }
    }
    LaunchedEffect(Unit) {
        visitVm.message.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("教室占用") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    // 「我的空教室」：到访统计 + 到访记录（修改/删除），独立页；放刷新旁边好找
                    IconButton(onClick = onOpenVisitInsights) {
                        Icon(Icons.AutoMirrored.Filled.EventNote, contentDescription = "我的空教室")
                    }
                    IconButton(onClick = vm::refresh) {
                        if (state.loading) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // ── 第一行：日期（点开日历）+ 筛选 ──────────────────────────
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 顶部紧凑化：翻日键 48→40、图标 24→20（触摸面积保持 40+，省 ~16dp 高度）
                IconButton(onClick = { vm.shiftDate(-1) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "前一天", Modifier.size(20.dp))
                }
                Row(
                    // weight(fill=false)：空间富余时只占内容宽；紧张时**先收缩这一项**，
                    // 保住后面的「筛选」按钮不被挤成竖排（#11②，大字体机型实测）
                    Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { vm.openDatePicker() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.CalendarMonth,
                        contentDescription = "选择日期",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = state.date.format(ROOM_DATE_FMT) +
                            if (state.date == LocalDate.now()) "（今天）" else "",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { vm.shiftDate(1) }, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "后一天", Modifier.size(20.dp))
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = vm::openFilter) {
                    Icon(Icons.Filled.FilterList, contentDescription = null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (state.selectedBuildings.isEmpty()) "筛选" else "筛选·${state.selectedBuildings.size}",
                        maxLines = 1,
                    )
                }
            }

            // ── 第二行：节次筛选（横向可滚）+ 汇总 ──────────────────────
            LazyRow(
                Modifier.fillMaxWidth().padding(start = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item {
                    FilterChip(
                        selected = state.selectedUnits.isEmpty(),
                        onClick = vm::clearUnits,
                        label = { Text("全部") },
                    )
                }
                items(state.periods.map { it.indexNo }) { no ->
                    FilterChip(
                        selected = no in state.selectedUnits,
                        onClick = { vm.toggleUnit(no) },
                        label = { Text("$no") },
                    )
                }
                item {
                    TextButton(onClick = vm::selectAllUnits) { Text("整天空") }
                }
            }

            // 顶部紧凑化：汇总与「来自本地快照」提示合并成一行（提示出现时整行可点刷新）。
            // 空教室是"此刻是否有课"的数据，得让人知道这是什么时候抓的，但不值得为它
            // 单开一行（原两行 ~32dp）——提示合进来，时间信息一条不少。
            Text(
                text = buildString {
                    if (state.loading && state.groups.isEmpty()) {
                        // 切日期/校区后旧表已清空：汇总行不再显示"显示 0 间"这种误导数字，
                        // 直接说正在加载哪一天/哪个校区。
                        append("正在加载…")
                    } else {
                        state.notice?.let { append(it).append(" · ") }
                        append("${state.campusName} · ${state.buildingSummary} · ${state.unitSummary} · ")
                        append("显示 ${state.visibleCount} 间")
                        state.lastFetchedAt?.let { append(" · 数据截至 ").append(RelativeTime.timeOfDay(it)) }
                        if (state.notice != null) append(" · 点此刷新")
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (state.notice == null) Modifier else Modifier.clickable { vm.refresh() })
                    .padding(horizontal = 12.dp),
            )

            // 统一失败提示：标题 / 原因 / 一个可执行动作 / 数据截至 / 可展开解释。
            // 有快照的非鉴权失败用灰底变体（subtle），鉴权类失败保持醒目；
            // 网关认证且 App 没存过凭据时，动作是「重新登录（记住密码后可自动认证）」→ onOpenLogin。
            state.failure?.let { failure ->
                FailureCard(
                    failure = failure,
                    subtle = state.failureSubtle,
                    onRetry = vm::refresh,
                    onRelogin = onOpenLogin,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }

            LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                // 节次表头：吸顶，滚到下面也知道每列是第几节（背景遮住滚过的行）
                stickyHeader(key = "unit-header") {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
                        UnitHeaderRow(state.periods, unitMarks, currentUnit)
                    }
                }
                state.groups.forEach { (buildingName, rooms) ->
                    item(key = "b-$buildingName") { BuildingHeader(buildingName, rooms.size) }
                    items(rooms, key = { "r-${it.id}" }) { room ->
                        RoomRowView(
                            room = room,
                            unitMarks = unitMarks,
                            currentUnit = currentUnit,
                            onLongPress = { vm.openRaw(room) },
                            onRecord = {
                                visitVm.record(
                                    date = state.date,
                                    roomId = room.id,
                                    label = RoomVisitNames.label(room.buildingName, room.code),
                                    building = RoomVisitNames.building(room.buildingName),
                                )
                            },
                        )
                    }
                }
                if (state.loading || state.loadingMore) {
                    item {
                        if (state.loading && state.groups.isEmpty()) {
                            // 切日期/校区清表后的加载占位：说清正在加载哪一天/哪个校区，
                            // 而不是一个无字转圈（旧表不再暂留在新标题下）。
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = roomLoadingLabel(state),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            LoadingRow()
                        }
                    }
                }
                if (state.visibleCount == 0 && !state.loading) {
                    item {
                        Text(
                            text = if (state.selectedUnits.isEmpty()) {
                                "没有数据。可能是所选楼栋/日期没有排课信息。"
                            } else {
                                "${state.unitSummary} 全都空着的教室暂时没找到（试试少选几节，或换一天）。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                item {
                    Column(Modifier.padding(16.dp)) {
                        // 图例只留一眼能对上的那句；分界线含义、原始字段入口进描述层。
                        // 「借用走学校流程」有防误用价值，常显。
                        HintText("填色 = 有课，空白 = 可用 · 教室借用请走学校流程")
                        DescriptionText(
                            "宽实线 = 上/下午/晚上分界，窄虚线 = 两节连排分界；长按教室号可看接口原始字段" +
                                (if (state.hiddenVirtual > 0) "；虚拟教室（${state.hiddenVirtual}）未显示" else "")
                        )
                    }
                }
            }
        }
    }

    if (state.showFilter) {
        FilterSheet(
            campuses = state.campuses,
            campusId = state.campusId,
            buildings = state.buildings,
            selected = state.selectedBuildings,
            localSnapshots = state.localSnapshots,
            savingDay = state.savingDay,
            saveResult = state.saveResult,
            onSaveDay = vm::saveDay,
            onCampus = vm::setCampus,
            onApply = { vm.setBuildings(it); vm.closeFilter() },
            onDismiss = vm::closeFilter,
        )
    }

    if (state.showDatePicker) {
        RoomDatePickerDialog(
            initial = state.date,
            range = state.semesterRange,
            onPick = vm::setDate,
            onDismiss = vm::closeDatePicker,
        )
    }

    state.rawRoom?.let { room ->
        RawRoomDialog(room = room, onDismiss = vm::closeRaw)
    }
}
