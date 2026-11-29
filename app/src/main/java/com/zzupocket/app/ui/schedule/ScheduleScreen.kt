package com.zzupocket.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.theme.rememberEffectiveDark
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.data.gms.GmsScheduleSource
import com.zzupocket.app.data.prefs.BlockBorder
import com.zzupocket.app.data.prefs.CourseColorMode
import com.zzupocket.app.data.prefs.CourseTextMode
import com.zzupocket.app.data.prefs.GridDensity
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.NestedDisplayChoice
import com.zzupocket.app.domain.NestedDisplayMode
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.toSlotLines
import java.time.LocalDate
import java.time.LocalTime

private val CELL_HEIGHT = 54.dp
private val UNIT_COL_WIDTH = 56.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(
    onOpenLogin: () -> Unit,
    onOpenOverview: (Int) -> Unit,
    onOpenDisplaySettings: () -> Unit,
    vm: ScheduleViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())
    var showSemesters by remember { mutableStateOf(false) }
    var showWeekPicker by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }

    Scaffold(
        // 壁纸画在外壳层，这里必须透明，否则页面自己的底色会把壁纸盖掉
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                // 左上角不显示"课表"二字，直接放学期切换；研究生视图显示研究生学期名
                title = {
                    if (state.gradMode) {
                        Text(
                            text = state.gmsSemester?.displayName ?: "研究生课表",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    } else {
                        SemesterButton(state.selectedSemester) { showSemesters = true }
                    }
                },
                actions = {
                    if (!state.gradMode) {
                        IconButton(onClick = { vm.openPlanEditor() }) {
                            Icon(Icons.Filled.Add, contentDescription = "添加日程")
                        }
                    }
                    IconButton(onClick = { if (state.gradMode) vm.loadGmsWeek(force = true) else vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新课表")
                    }
                    // 顶栏只留一个设置入口：教学周、显示、背景、入学年、课程总览都在里面
                    IconButton(onClick = onOpenDisplaySettings) {
                        Icon(Icons.Filled.Tune, contentDescription = "课程表设置")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // 研究生账号在本科教务里本来就没有角色：那条 401/403 说明对他是噪音，
            // 而且与下面的「研究生课表」区块自相矛盾（一边说没权限、一边请他登录研究生系统）。
            // 切到研究生视图后不再显示这条错误；研究生链路的错误由 grad 区块自己的 gmsError 负责。
            state.error?.takeIf { !state.gradMode }?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // 缓存提示：一行小灰字，点了重试。刻意不用红色 —— 红色错误会让人以为账号出问题
            // （历史 issue #2 反复重登就是这么来的）。刷新成功且内容没变时这里是 null，什么都不显示。
            // 后台同步进行中优先给"正在同步…"：缓存先行后没有整页转圈，
            // 不给轻反馈的话内容没变化时用户会以为"点刷新没反应"（2026-11-16 实测）。
            if (state.syncing) {
                Text(
                    text = "正在同步课表…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            state.cacheNotice?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            // 登录过期 → 点它去重新登录（重试是没用的，只会再失败一次）；
                            // 其他失败（网络/教务挂了）→ 重试
                            if (state.cacheNoticeNeedsLogin) {
                                vm.openGmsLogin()
                            } else if (state.gradMode) {
                                vm.loadGmsWeek(force = true)
                            } else {
                                vm.refresh()
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            state.notice?.let { msg ->
                Text(
                    text = "$msg（点一下收起）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.dismissNotice() }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // 补录保存/删除成功的一次性确认：与错误不同色（primary），桌面小组件在中途已无感刷新。
            state.planNotice?.let { msg ->
                Text(
                    text = "$msg（点一下收起）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.clearPlanNotice() }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            when {
                // 研究生：整学期数据已经映射成本科的 Session/Course，直接复用同一套周网格。
                // 没有数据时才退回下面的登录/空态区块。
                state.gradMode && state.gmsSessions.isNotEmpty() -> {
                    // pager 状态提升：表头在滑动过程中实时跟随 currentPage，
                    // 落定后才写回 ViewModel（ WeekPager 内部仍只听 settledPage，防打架逻辑不变）。
                    // 修复「滑动时网格已到下一周、表头还停着旧周次」的慢一拍（2026-11-11 用户反馈）。
                    val gmsPager = rememberPagerState(
                        initialPage = state.gmsWeeks.indexOf(state.gmsWeekIndex).coerceAtLeast(0),
                        pageCount = { state.gmsWeeks.size },
                    )
                    WeekHeader(
                        week = if (gmsPager.isScrollInProgress) {
                            state.gmsWeeks.getOrNull(gmsPager.currentPage) ?: state.gmsWeekIndex
                        } else {
                            state.gmsWeekIndex
                        },
                        total = state.gmsWeekCount,
                        onPick = { showWeekPicker = true },
                        onWallpaper = prefs.backgroundPath != null,
                        confirmed = state.weekConfirmed,
                        onOpenSettings = onOpenDisplaySettings,
                    )
                    WeekPager(
                        pagerState = gmsPager,
                        weeks = state.gmsWeeks,
                        weekIndex = state.gmsWeekIndex,
                        sessionsOf = state::gmsSessionsOf,
                        periods = state.gmsPeriods,
                        weekMondayOf = { week ->
                            state.weekStart
                                ?.let { WeekMath.dateOf(it, week, 1, state.weekStartDay) }
                                ?: ScheduleText.mondayOf(state.gmsSemester?.startDate, week)
                        },
                        onWeekSelected = vm::goToGmsWeek,
                        prefs = prefs,
                        conflictChoices = state.conflictChoices,
                        nestedChoices = state.nestedChoices,
                        nestedDefault = prefs.nestedDisplayModeDefault,
                        scopeKey = state.gmsTermValue,
                        onBlockClick = vm::onBlockClick,
                        onNestedPlanClick = vm::onNestedPlanClick,
                        onNestedLongClick = vm::openNestedEditor,
                    )
                }

                // gradMode 优先：从 0.31.0 覆盖升级的账号可能已有学期缓存，weeks 非空；
                // 只看 weeks 会让研究生区块和底部兜底入口都被本科周表格挡住。
                state.gradMode || state.weeks.isEmpty() -> NoSemesterBlock(
                    loggedIn = state.loggedIn,
                    loading = state.loading,
                    gradMode = state.gradMode,
                    gmsLessons = state.gmsLessons,
                    gmsBusy = state.gmsBusy,
                    gmsError = state.gmsError,
                    gmsDialogOpen = state.gmsDialogOpen,
                    onLogin = onOpenLogin,
                    onRefresh = vm::refresh,
                    onGmsLogin = vm::openGmsLogin,
                    onGmsRefresh = { vm.loadGmsWeek(force = true) },
                    onGmsDialogDismiss = vm::closeGmsLogin,
                    onGmsAdopt = vm::adoptGmsSession,
                    onGradFallback = vm::useGradSchedule,
                )

                else -> {
                    // 周次还没解析出来之前**不要挂翻页器**：它的初始页取自 state.weekIndex，
                    // 而 bootstrap 会先给 weeks（19 周）、后给真实周次，中间那一小段
                    // weekIndex 还是默认的 1 —— 于是翻页器从第 1 周挂载、再一路动画滚到本周，
                    // 动画每经过一页都会被写回 ViewModel（详见 WeekPager 的注释）。
                    // 等解析完再挂，初始页直接就是本周，没有"从第 1 周滚过来"这一出。
                    val weekReady = state.weekResolvedOn != null || !state.loading
                    // pager 状态提升：表头在滑动过程中实时跟随 currentPage，落定后才写回
                    // ViewModel（WeekPager 内部仍只听 settledPage，防打架逻辑不变）。
                    // 修复「滑动时网格已到下一周、表头还停着旧周次」的慢一拍（2026-11-11 用户反馈）。
                    val pagerState = if (weekReady) rememberPagerState(
                        initialPage = state.weeks.indexOf(state.weekIndex).coerceAtLeast(0),
                        pageCount = { state.weeks.size },
                    ) else null
                    WeekHeader(
                        week = if (pagerState != null && pagerState.isScrollInProgress) {
                            state.weeks.getOrNull(pagerState.currentPage) ?: state.weekIndex
                        } else {
                            state.weekIndex
                        },
                        total = state.weekCount,
                        onPick = { showWeekPicker = true },
                        onWallpaper = prefs.backgroundPath != null,
                        confirmed = state.weekConfirmed,
                        onOpenSettings = onOpenDisplaySettings,
                    )
                    if (pagerState != null) {
                        WeekPager(
                            pagerState = pagerState,
                            weeks = state.weeks,
                            weekIndex = state.weekIndex,
                            sessionsOf = state::sessionsOf,
                            periods = state.periods,
                            weekMondayOf = { week ->
                                state.weekStart
                                    ?.let { WeekMath.dateOf(it, week, 1, state.weekStartDay) }
                                    ?: ScheduleText.mondayOf(state.selectedSemester?.startDate, week)
                            },
                            onWeekSelected = vm::goToWeek,
                            prefs = prefs,
                            // 点课程块 → 教务课开详情，自定义日程开编辑框
                            conflictChoices = state.conflictChoices,
                            nestedChoices = state.nestedChoices,
                            nestedDefault = prefs.nestedDisplayModeDefault,
                            onBlockClick = vm::onBlockClick,
                            onNestedPlanClick = vm::onNestedPlanClick,
                            // 长按课程块的下半区 = 选择"这节课显示什么"（issue #26）
                            onNestedLongClick = vm::openNestedEditor,
                        )
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }

    if (showSemesters) {
        SemesterSheet(
            semesters = state.semesters,
            selectedId = state.selectedSemester?.id,
            onPick = { vm.selectSemester(it); showSemesters = false },
            onDismiss = { showSemesters = false },
        )
    }

    if (showWeekPicker) {
        WeekPickerDialog(
            weeks = if (state.gradMode) state.gmsWeeks else state.weeks,
            current = if (state.gradMode) state.gmsWeekIndex else state.weekIndex,
            onPick = {
                if (state.gradMode) vm.goToGmsWeek(it) else vm.goToWeek(it)
                showWeekPicker = false
            },
            onDismiss = { showWeekPicker = false },
        )
    }

    state.detailCourse?.let { course ->
        CourseDetailSheet(
            course = course,
            onDismiss = vm::closeDetail,
            overrides = state.detailOverrides,
            onApplyEdits = vm::applyDisplayEdits,
            onResetOverrides = vm::resetDisplayOverrides,
            nestedPlans = state.detailNestedPlans,
            onAddNestedPlan = vm::openNestedPlanEditor,
            onNestedPlanClick = vm::onNestedPlanClick,
            beforeDetails = {
                state.detailConflict?.let { conflict ->
                    ConflictDisplaySection(
                        detail = conflict,
                        saving = state.conflictSaving,
                        error = state.conflictError,
                        notice = state.conflictNotice,
                        onCourseClick = vm::selectConflictCourse,
                        onSave = vm::saveConflictDisplay,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
            },
        )
    }

    if (state.planEditorOpen) {
        PlanEditDialog(
            initial = state.editingPlan,
            prefill = state.planPrefill,
            semesterId = state.selectedSemester?.id ?: 0,
            availableWeeks = state.weeks.ifEmpty { (1..18).toList() },
            maxUnit = state.periods.size.coerceAtLeast(10),
            canStartFocus = true,
            currentWeek = state.weekIndex,
            onDismiss = vm::closePlanEditor,
            onSave = vm::savePlan,
            onDelete = { plan -> vm.deletePlan(plan.code) },
            onStartFocus = { plan ->
                vm.closePlanEditor()
                startFocusFor(name = plan.name, contextRef = "plan:${plan.code}")
            },
        )
    }

    if (state.pendingPlan != null) {
        PlanConflictDialog(
            conflicts = state.pendingConflicts,
            onConfirm = vm::confirmPendingPlan,
            onDismiss = vm::dismissPendingPlan,
        )
    }

    state.nestedEditorBlock?.let { block ->
        NestedDisplayDialog(
            block = block,
            saving = state.nestedSaving,
            error = state.nestedError,
            onSave = vm::saveNestedDisplay,
            onOpenPlan = { plan ->
                vm.closeNestedEditor()
                vm.onNestedPlanClick(plan)
            },
            onDismiss = vm::closeNestedEditor,
        )
    }
}

/**
 * 「这节课显示什么」（issue #26）。
 *
 * 和冲突显示的「更改显示」是同一套交互：按周保存、只影响所选周。
 * 区别在于这里选的是**显示方式**（课程 + 安排 / 只看课程 / 只看安排），
 * 而不是"显示哪一门课" —— 课内安排不是另一门课，它本来就该和这节课一起在。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NestedDisplayDialog(
    block: ScheduleBlock,
    saving: Boolean,
    error: String?,
    onSave: (NestedDisplayMode, Set<Int>) -> Unit,
    onOpenPlan: (Session) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember(block.nestedKey, block.weekIndex) {
        mutableStateOf(block.effectiveNestedMode)
    }
    var weeks by remember(block.nestedKey, block.weekIndex) { mutableStateOf(setOf(block.weekIndex)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("这节课显示什么") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${block.displaySession.courseName} · 第 ${block.startUnit}–${block.endUnit} 节",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "这节课里排了 ${block.nested.size} 条安排，它们和课程一起显示，不算课程冲突。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                block.nested.forEach { plan ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = plan.courseName,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { onOpenPlan(plan) }, enabled = !saving) { Text("编辑") }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 2.dp))
                Text("显示方式", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                NestedDisplayMode.entries.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = mode == item,
                                enabled = !saving,
                                role = Role.RadioButton,
                                onClick = { mode = item },
                            )
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = mode == item, onClick = null, enabled = !saving)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(item.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = when (item) {
                                    NestedDisplayMode.BOTH -> "课名在上、安排在下（默认）"
                                    NestedDisplayMode.COURSE -> "把安排收起来，只留课程"
                                    NestedDisplayMode.PLANS -> "课名缩到顶上一行，空间留给安排"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text("适用教学周", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { weeks = setOf(block.weekIndex) }, enabled = !saving) { Text("仅本周") }
                    TextButton(
                        onClick = { weeks = block.nestedWeeksOfSameSlot() },
                        enabled = !saving,
                    ) { Text("全部相同周") }
                    TextButton(
                        onClick = { weeks = block.nestedWeeksOfSameSlot().filter { it % 2 == 1 }.toSet() },
                        enabled = !saving,
                    ) { Text("单周") }
                    TextButton(
                        onClick = { weeks = block.nestedWeeksOfSameSlot().filter { it % 2 == 0 }.toSet() },
                        enabled = !saving,
                    ) { Text("双周") }
                }
                Text(
                    text = "只改所选周的显示，安排本身不会被删除，随时可以切回来。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(mode, weeks) }, enabled = weeks.isNotEmpty() && !saving) {
                Text(if (saving) "保存中…" else "保存显示")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } },
    )
}

/** 同一时段的其它周（从当前块推断：同星期、同起止节次的所有周）。 */
private fun ScheduleBlock.nestedWeeksOfSameSlot(): Set<Int> =
    nested.map { it.weekIndex }.toSet().ifEmpty { setOf(weekIndex) }

/**
 * 从课表跳到番茄钟：标签自动用课名/日程名，并记下关联对象。
 * 这样统计里能算出"这门课实际专注了多久"。
 */
private fun startFocusFor(
    name: String,
    contextRef: String,
    placeKind: String = "",
    placeDetail: String = "",
) {
    AppGraph.pomodoroEngine.start(
        phase = Phase.FOCUS,
        tagId = null,
        tagName = name,
        contextRef = contextRef,
        placeKind = placeKind,
        placeDetail = placeDetail,
    )
}

@Composable
private fun SemesterButton(semester: Semester?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
    ) {
        Text(
            text = semester?.displayName ?: "选择学期",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Filled.ArrowDropDown, contentDescription = "切换学期")
    }
}

@Composable
private fun WeekHeader(
    week: Int,
    total: Int,
    onPick: () -> Unit,
    onWallpaper: Boolean = false,
    /** 周次参数是否已确认；false 时表头下面给一行小灰字提醒（不抢眼，但看得见） */
    confirmed: Boolean = true,
    onOpenSettings: (() -> Unit)? = null,
) {
    val shadow = wallpaperShadow(onWallpaper, MaterialTheme.colorScheme.surface)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable(onClick = onPick),
            ) {
                // 只留周次。原来下面还有一行「9/21 - 9/27」的日期区间，用户要求删掉 ——
                // "这是哪几天"改由星期表头下面那行日期回答（每一列都有，翻到哪一周都看得出来）。
                // 也刻意不再显示「9/7 起」：用户觉得表头上挂基准日太啰嗦，基准改到设置页里看。
                Text(
                    text = "第 $week 周 / 共 $total 周",
                    style = MaterialTheme.typography.titleMedium.copy(shadow = shadow),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (!confirmed && onOpenSettings != null) {
            // 只在"周次是自动猜的、还没确认"时出现，确认后永久消失。
            // 用一行小灰字而不是按钮：它是个提醒，不该抢周次的视觉重量。
            Text(
                text = "周次为自动推断，可在课程表设置里确认",
                style = MaterialTheme.typography.labelSmall.copy(shadow = shadow),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** 壁纸开着时给直接压在照片上的字加一层极轻投影 —— 比给文字垫实色块自然得多 */
private fun wallpaperShadow(enabled: Boolean, surface: Color): Shadow? = if (enabled) {
    Shadow(
        color = surface.copy(alpha = 0.7f),
        offset = Offset(0f, 1.5f),
        blurRadius = 4f,
    )
} else {
    null
}

/** 星期表头行的高度：周几（约 16dp）+ 日期小字（约 12dp）+ 一点余量 */
private val WEEKDAY_HEADER_HEIGHT = 38.dp

@Composable
private fun WeekPager(
    pagerState: PagerState,
    weeks: List<Int>,
    weekIndex: Int,
    sessionsOf: (Int) -> List<Session>,
    periods: List<Period>,
    weekMondayOf: (Int) -> LocalDate?,
    onWeekSelected: (Int) -> Unit,
    prefs: UiPrefs,
    conflictChoices: List<ConflictDisplayChoice>,
    nestedChoices: List<NestedDisplayChoice> = emptyList(),
    nestedDefault: NestedDisplayMode? = null,
    scopeKey: String? = null,
    onBlockClick: (ScheduleBlock) -> Unit,
    onNestedPlanClick: (Session) -> Unit = {},
    onNestedLongClick: (ScheduleBlock) -> Unit = {},
) {

    // ① 用户滑动 → 通知 ViewModel。
    //
    // ⚠️ 两个要点，都是真机上踩出来的（课表页停在上一周）：
    //  · 只听 **settledPage**（松手落定后的页），不听 currentPage：后者在动画过程中
    //    会逐页变化，等于把动画的中间态写回 ViewModel；
    //  · **程序化滚动期间（isScrollInProgress）一律不写**：否则"滚到本周"的动画
    //    每经过一页就改一次 weekIndex，而 weekIndex 一变又会取消正在跑的动画
    //    （下面 ② 重新执行）—— 两个 effect 互相驱动，最后稳定停在中途某一周。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .collect { (page, scrolling) ->
                if (scrolling) return@collect
                weeks.getOrNull(page)?.let { if (it != weekIndex) onWeekSelected(it) }
            }
    }
    // ② ViewModel 变化（点周次选择、隔天自动回到本周）→ 滚过去。
    //    这是单向的：①不会回写中间态，所以不会再打架。
    LaunchedEffect(weekIndex, weeks) {
        val idx = weeks.indexOf(weekIndex)
        if (idx >= 0 && idx != pagerState.currentPage) pagerState.animateScrollToPage(idx)
    }

    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
        val week = weeks.getOrNull(page)
        if (week != null) {
            ScheduleGrid(
                sessions = sessionsOf(week),
                periods = periods,
                prefs = prefs,
                // 星期表头下面那行日期要用它：算不出来（没学期/没起始日）就不显示日期
                weekMonday = weekMondayOf(week),
                conflictChoices = conflictChoices,
                nestedChoices = nestedChoices,
                nestedDefault = nestedDefault,
                scopeKey = scopeKey,
                onBlockClick = onBlockClick,
                onNestedPlanClick = onNestedPlanClick,
                onNestedLongClick = onNestedLongClick,
            )
        }
    }
}

@Composable
internal fun ScheduleGrid(
    sessions: List<Session>,
    periods: List<Period>,
    prefs: UiPrefs,
    /** 这一周周一的日期；null = 算不出来（没选学期/没同步），表头就只显示周几 */
    weekMonday: java.time.LocalDate?,
    conflictChoices: List<ConflictDisplayChoice>,
    nestedChoices: List<NestedDisplayChoice> = emptyList(),
    /** 课内安排的全局默认（设置页那项）；单格保存的选择优先于它 */
    nestedDefault: NestedDisplayMode? = null,
    scopeKey: String? = null,
    onBlockClick: (ScheduleBlock) -> Unit,
    onNestedPlanClick: (Session) -> Unit = {},
    onNestedLongClick: (ScheduleBlock) -> Unit = {},
) {
    val days = 1..prefs.dayCount
    val cellH = prefs.cellHeightDp.dp
    val gap = if (prefs.blockBorder == BlockBorder.NONE) 0.75.dp else 1.dp
    // 课程块明度必须跟「生效深浅」同口径（外观页可以强制深/浅，与系统分叉）；
    // 用系统档会把块底和块上文字带成两套配色，互相不可读。
    val dark = rememberEffectiveDark(prefs.darkMode)
    val todayIso = LocalDate.now().toString()
    val today = LocalDate.now()
    val now = LocalTime.now()
    // 有壁纸时，星期表头和节次时间这些直接压在照片上的小字加一层轻投影
    val labelShadow = wallpaperShadow(
        prefs.backgroundPath != null,
        MaterialTheme.colorScheme.surface,
    )
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    // ⚠️ 表头**不放在可滚动区里**：往下翻课表时"周几 + 日期"要一直看得见
    // （用户要求固定住；它只是一行普通 Row，不吃横向拖动，所以左右翻周的手感不受影响）。
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(WEEKDAY_HEADER_HEIGHT)) {
            Spacer(Modifier.width(UNIT_COL_WIDTH))
            for (d in days) {
                val date = weekMonday?.plusDays((d - 1).toLong())
                val isToday = date != null && date == today
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = ScheduleText.weekdayName(d).removePrefix("周"),
                        style = MaterialTheme.typography.labelMedium.copy(shadow = labelShadow),
                        color = labelColor,
                    )
                    // 日期：10-01 这种写法（带月份、补零）。今天那一列用主色 + 加粗标出来
                    if (date != null) {
                        Text(
                            text = ScheduleText.dayLabel(date),
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = if (isToday) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                labelColor
                            },
                            style = LocalTextStyle.current.copy(shadow = labelShadow),
                        )
                    }
                }
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val gridLine = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            Row(
                modifier = Modifier.fillMaxWidth().drawBehind {
                    val unitW = UNIT_COL_WIDTH.toPx()
                    val rowH = cellH.toPx()
                    val gapPx = gap.toPx()
                    val stroke = 0.7.dp.toPx()
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    // 横向虚线：每节课的上边界 + 最后一节的下边界
                    for (i in 0 until 10) {
                        val y = (rowH + gapPx) * i
                        drawLine(gridLine, Offset(0f, y), Offset(size.width, y), stroke, pathEffect = dash)
                    }
                    drawLine(
                        gridLine,
                        Offset(0f, size.height),
                        Offset(size.width, size.height),
                        stroke,
                        pathEffect = dash,
                    )
                    // 纵向虚线：时间列与各天之间
                    val dayCount = days.count()
                    val dayW = (size.width - unitW) / dayCount
                    for (i in 0..dayCount) {
                        val x = unitW + dayW * i
                        drawLine(gridLine, Offset(x, 0f), Offset(x, size.height), stroke, pathEffect = dash)
                    }
                },
            ) {
                // 左侧节次列：固定 10 格，与右侧各天严格对齐
                Column(
                    modifier = Modifier.width(UNIT_COL_WIDTH),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (unit in 1..10) {
                        Column(
                            modifier = Modifier.fillMaxWidth().height(cellH),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = "$unit",
                                style = MaterialTheme.typography.labelMedium.copy(shadow = labelShadow),
                            )
                            periods.firstOrNull { it.indexNo == unit }?.let {
                                // 起止放在同一行，避免行高不够时和时间数字叠在一起
                                Text(
                                    text = "${it.startText}-${it.endText}",
                                    fontSize = 7.sp,
                                    lineHeight = 9.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = labelColor,
                                    style = LocalTextStyle.current.copy(shadow = labelShadow),
                                )
                            }
                        }
                    }
                }

                // 每天一列 —— 只有按列排布才可能把跨节次的课画成一个连续的整块
                for (day in days) {
                    DayColumn(
                        modifier = Modifier.weight(1f),
                        day = day,
                        sessions = sessions,
                        periods = periods,
                        prefs = prefs,
                        cellH = cellH,
                        gap = gap,
                        dark = dark,
                        todayIso = todayIso,
                        now = now,
                        conflictChoices = conflictChoices,
                        nestedChoices = nestedChoices,
                        nestedDefault = nestedDefault,
                        scopeKey = scopeKey,
                        onBlockClick = onBlockClick,
                        onNestedPlanClick = onNestedPlanClick,
                        onNestedLongClick = onNestedLongClick,
                    )
                }
            }
        Spacer(Modifier.height(16.dp))
        } // 关闭可滚动区（表头在上面，不跟着滚）
    } // 关闭外层 Column
} // 关闭 ScheduleGrid

/**
 * 一天的列。
 *
 * 按实际占用集合切段；普通课程仍合并成整块，重叠部分显示冲突占位或本地选择。
 * 块高仍为节数 × 行高 + 内部间隙，各天与左侧节次列严格对齐。
 */
@Composable
private fun DayColumn(
    modifier: Modifier,
    day: Int,
    sessions: List<Session>,
    periods: List<Period>,
    prefs: UiPrefs,
    cellH: Dp,
    gap: Dp,
    dark: Boolean,
    todayIso: String,
    now: LocalTime,
    conflictChoices: List<ConflictDisplayChoice>,
    nestedChoices: List<NestedDisplayChoice> = emptyList(),
    nestedDefault: NestedDisplayMode? = null,
    scopeKey: String? = null,
    onBlockClick: (ScheduleBlock) -> Unit,
    onNestedPlanClick: (Session) -> Unit = {},
    onNestedLongClick: (ScheduleBlock) -> Unit = {},
) {
    val corner = RoundedCornerShape(6.dp)
    val blocks = remember(sessions, day, conflictChoices, nestedChoices, nestedDefault, scopeKey) {
        scheduleBlocks(
            sessions.filter { it.weekday == day },
            conflictChoices,
            scopeKey = scopeKey,
            nestedChoices = nestedChoices,
            nestedDefault = nestedDefault,
        ).associateBy { it.startUnit }
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        var unit = 1
        while (unit <= 10) {
            val block = blocks[unit]
            if (block == null) {
                Box(Modifier.fillMaxWidth().height(cellH))
                unit += 1
                continue
            }
            val session = block.displaySession
            val span = block.endUnit - block.startUnit + 1
            CourseBlock(
                session = session,
                span = span,
                height = cellH * span + gap * (span - 1),
                prefs = prefs,
                corner = corner,
                periods = periods,
                dark = dark,
                live = prefs.liveOutlineEnabled &&
                    (if (block.showPlaceholder) block.sessions else listOf(session)).any {
                        isLiveNow(it.copy(startUnit = block.startUnit, endUnit = block.endUnit), periods, todayIso, now)
                    },
                conflict = block.takeIf { it.isConflict },
                nestedBlock = block.takeIf { it.hasNested },
                onClick = { onBlockClick(block) },
                onNestedPlanClick = onNestedPlanClick,
                onNestedLongClick = { onNestedLongClick(block) },
            )
            unit += span
        }
    }
}

@Composable
private fun CourseBlock(
    session: Session,
    span: Int,
    height: Dp,
    prefs: UiPrefs,
    corner: Shape,
    periods: List<Period>,
    dark: Boolean,
    live: Boolean,
    conflict: ScheduleBlock? = null,
    /** 非空 = 这节课里排了课内安排（issue #26），走上下分割布局 */
    nestedBlock: ScheduleBlock? = null,
    onClick: (Session) -> Unit,
    onNestedPlanClick: (Session) -> Unit = {},
    onNestedLongClick: () -> Unit = {},
) {
    val placeholder = conflict?.showPlaceholder == true
    val bg = when {
        // 冲突是状态，独立于课程代码与单色偏好；只在未选择显示课程时突出。
        placeholder -> MaterialTheme.colorScheme.errorContainer
        // 普通自定义日程用用户自己挑的颜色，不受"课程配色"设置影响 ——
        // 挑完就得一直是他挑的那个色，不能被"单色模式"改掉
        session.source == ScheduleRepository.SOURCE_CUSTOM ->
            planBlockColor(session.color, dark)
        prefs.colorMode == CourseColorMode.SINGLE -> MaterialTheme.colorScheme.secondaryContainer
        else -> courseColor(session.courseCode, dark)
    }
    // 「正在上的课」描边（借鉴 Sked 的 liveCourseOutline）；否则按设置画实线/虚线/不画
    val decoration = when {
        placeholder -> Modifier.border(
            (if (live) maxOf(2, prefs.liveOutlineWidth) else 2).dp,
            MaterialTheme.colorScheme.error,
            corner,
        )
        live -> Modifier.border(prefs.liveOutlineWidth.dp, MaterialTheme.colorScheme.primary, corner)
        prefs.blockBorder == BlockBorder.SOLID ->
            Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, corner)
        prefs.blockBorder == BlockBorder.DASHED ->
            Modifier.dashedBorder(MaterialTheme.colorScheme.outline)
        else -> Modifier
    }
    val visibleNested = nestedBlock?.visibleNested.orEmpty()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(bg, corner)
            .then(decoration)
            .then(if (conflict != null) Modifier.semantics(mergeDescendants = true) {
                contentDescription = "课程冲突：" + conflict.sessions.joinToString("、") { it.courseName } +
                    if (placeholder) "，点击查看冲突详情" else "，当前显示${session.courseName}，点击更改显示"
            } else if (nestedBlock != null) Modifier.semantics(mergeDescendants = true) {
                contentDescription = session.courseName +
                    if (visibleNested.isEmpty()) {
                        "，已收起课内安排"
                    } else {
                        "，课内安排：" + visibleNested.joinToString("、") { it.courseName }
                    }
            } else Modifier)
            .clickable { onClick(session) },
    ) {
        // 实验/见习标记：右上角小角标。以前用文字后缀「（实验）」，窄格里会把课名
        // 挤到截断（issue #6 的「微机原理及接口技术（实…」），角标不占文字区。
        if (!placeholder && (session.experiment || conflict != null)) {
            Text(
                text = listOfNotNull(if (session.experiment) "实" else null, if (conflict != null) "冲" else null).joinToString("·"),
                fontSize = 7.sp,
                lineHeight = 8.sp,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 1.dp, end = 1.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))
                    .padding(horizontal = 2.dp),
            )
        }
        if (nestedBlock != null && !placeholder) {
            NestedCourseLayout(
                session = session,
                block = nestedBlock,
                span = span,
                prefs = prefs,
                visibleNested = visibleNested,
                onClick = { onClick(session) },
                onNestedPlanClick = onNestedPlanClick,
                onNestedLongClick = onNestedLongClick,
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 2.dp).align(Alignment.Center),
            ) {
                // 长课名（研究生常是班级名）自动小一号：行数不变、每行装得更多，
                // 比"放开行数撑爆格子"稳（issue #6）
                val nameFont = (prefs.courseFontSp + ScheduleText.fontAdjust(session.courseName))
                    .coerceAtLeast(prefs.courseFontSp - 2)
                if (placeholder) {
                    ConflictPlaceholderTitle(prefs)
                    ConflictCourseNames(conflict!!.sessions, prefs, span)
                } else Text(
                    text = session.courseName,
                    fontSize = nameFont.sp,
                    lineHeight = (nameFont + 2).sp,
                    // 合并后的块更高可以多放几行；单节块 3 行也放得下
                    // （紧凑 34.5dp + 副行 ≈ 44dp < 48dp；标准 39 + 10.5 < 54）
                    maxLines = if (span >= 2) 4 else 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Medium,
                )
                val secondary = buildList {
                    // 本科格子按作者的设计只放地点（教师名长、格子小，详情页能看到）。
                    // 研究生课表用户要求看到主讲老师；单节课的块太矮，只在跨节次（span >= 2）时加，
                    // 避免把课名挤掉。
                    if (session.source == GmsScheduleSource.SOURCE && span >= 2) {
                        session.teacherName?.takeIf { it.isNotBlank() }
                            ?.let { add(SlotText.Kind.TEACHER to it) }
                    }
                    if (prefs.courseTextMode != CourseTextMode.NAME) {
                        add(SlotText.Kind.ROOM to ScheduleText.tidyPlace(session.roomText))
                    }
                }
                if (!placeholder) secondary.forEachIndexed { index, (kind, line) ->
                    if (line == null) return@forEachIndexed
                    // 地点自适应（issue #6）：超长先缩一号、再「保头保尾」缩写（楼名…房号），
                    // 行数按块高给（跨节 3 行、单节 1 行）；教师名维持单行。
                    val text = if (kind == SlotText.Kind.ROOM) {
                        ScheduleText.abbreviatePlace(
                            line,
                            maxWeighted = if (span >= 2) 26 else 12,
                        ) ?: line
                    } else {
                        line
                    }
                    val roomFont = if (kind == SlotText.Kind.ROOM) {
                        (prefs.roomFontSp + ScheduleText.fontAdjust(text))
                            .coerceAtLeast(prefs.roomFontSp - 1)
                    } else {
                        prefs.roomFontSp
                    }
                    val maxLines = when {
                        kind != SlotText.Kind.ROOM -> 1
                        span >= 2 -> 3
                        else -> 1
                    }
                    Text(
                        text = text,
                        fontSize = roomFont.sp,
                        lineHeight = (roomFont + 1.5f).sp,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

    /**
     * 课内安排（issue #26）的内容布局：课程信息与日程在**同一格内重叠共存**。
     *
     * 排版规则只有一套，落点随**实际剩余高度**变（方案 D）：
     *
     *  - 课名 + 地点永远优先保留（它们是"这门课是什么、在哪"）；
     *  - 剩余高度够一行以上 → 分隔线 + 独立安排区，能放几条放几条，多出的用 `+N`；
     *  - 剩余高度不足一行 → 不切割，把安排压缩成课名右侧的一个色点 + 极短标签，
     *    或者干脆只留色点（点它进编辑框），**绝不为了塞安排而挤掉地点**。
     *
     * 高度是硬约束（格子高度由节数决定，不能撑高，否则整张网格的节次对齐会乱），
     * 所以这里用 [BoxWithConstraints] 实测可用高度来分行，而不是按"单节/跨节"硬编码。
     */
    @Composable
    private fun NestedCourseLayout(
        session: Session,
        block: ScheduleBlock,
        span: Int,
        prefs: UiPrefs,
        visibleNested: List<Session>,
        onClick: () -> Unit,
        onNestedPlanClick: (Session) -> Unit,
        onNestedLongClick: () -> Unit,
    ) {
        val dark = rememberEffectiveDark(prefs.darkMode)
        val density = LocalDensity.current
        val titleOnly = !block.showCourseTitle
        val baseFont = prefs.courseFontSp + ScheduleText.fontAdjust(session.courseName)
        val nameFont = (if (titleOnly) prefs.roomFontSp else baseFont)
            .coerceAtLeast(prefs.courseFontSp - 2)
        val placeFont = prefs.roomFontSp
        // 每行的真实高度：用字号换算成 dp，再用行高倍数（1.35）兜住字体缩放
        val nameLineH = with(density) { (nameFont * 1.35f).sp.toDp() }
        val placeLineH = with(density) { (placeFont * 1.35f).sp.toDp() }
        val planLineH = with(density) { ((placeFont + 1f) * 1.35f).sp.toDp() }
        val place = ScheduleText.tidyPlace(session.roomText ?: session.campusText)
        val showPlace = prefs.courseTextMode != CourseTextMode.NAME && place != null

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 1.dp)) {
            val total = maxHeight
            // ① 课名：先按需要给行数，但全格只放得下 1 行时不给 2 行
            val nameMaxLines = when {
                titleOnly -> 1
                total >= nameLineH * 3 + placeLineH -> 3
                total >= nameLineH * 2 + placeLineH -> 2
                else -> 1
            }
            val nameH = nameLineH * nameMaxLines
            // ② 地点：只有真的还有空间才画（这是之前被漏掉的那一行）
            val placeH = if (showPlace && total - nameH >= placeLineH * 1.2f) placeLineH else 0.dp
            // ③ 剩余给安排：够一行才分段，否则降级为"贴片"
            val spare = total - nameH - placeH
            val stacked = visibleNested.isNotEmpty() && spare >= planLineH * 1.6f
            val rows = if (stacked) {
                ((spare - 2.dp) / planLineH).toInt().coerceIn(1, visibleNested.size + 1)
            } else {
                0
            }

            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onClick),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = session.courseName,
                        fontSize = nameFont.sp,
                        lineHeight = (nameFont * 1.35f).sp,
                        maxLines = nameMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Medium,
                    )
                    // 放不下独立安排区时：课名右边挂一个小贴片（色点 + 极短名），点它进编辑框
                    if (visibleNested.isNotEmpty() && !stacked) {
                        Spacer(Modifier.width(3.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(2.dp))
                                .background(planBlockColor(visibleNested.first().color, dark))
                                .clickable { onNestedPlanClick(visibleNested.first()) }
                                .padding(horizontal = 2.dp),
                        ) {
                            Text(
                                text = "${visibleNested.size}",
                                fontSize = 7.sp,
                                lineHeight = 8.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                if (placeH > 0.dp) {
                    Text(
                        text = ScheduleText.abbreviatePlace(place, maxWeighted = if (span >= 2) 26 else 14) ?: place!!,
                        fontSize = placeFont.sp,
                        lineHeight = placeLineH.value.sp,
                        maxLines = if (spare >= planLineH) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (stacked) {
                    HorizontalDivider(
                        Modifier.padding(vertical = 1.dp),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f),
                    )
                    val shown = visibleNested.take(rows)
                    val more = visibleNested.size - shown.size
                    Column(
                        Modifier.fillMaxWidth().weight(1f).clickable(onClick = onNestedLongClick),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        shown.forEach { plan ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onNestedPlanClick(plan) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                // 自己挑的颜色条：和独立显示时同色，一眼对得上
                                Box(
                                    Modifier
                                        .size(width = 3.dp, height = (planLineH.value * 0.8f).dp)
                                        .background(planBlockColor(plan.color, dark), RoundedCornerShape(2.dp)),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = plan.courseName,
                                    fontSize = (placeFont + 1f).sp,
                                    lineHeight = planLineH.value.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        if (more > 0) {
                            Text(
                                text = "+$more",
                                fontSize = 8.sp,
                                lineHeight = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }

/** 副行的种类：教师 / 地点（地点才享受换行与缩写待遇） */
private object SlotText {
    enum class Kind { TEACHER, ROOM }
}

/**
 * 编辑框里的一个教室字段：同一时段里**教室相同**的教学周合成一组；
 * 单双周换教室（单周 302、双周 405）会拆成多组、各自带周次，
 * 覆盖键随之带上周次，互不串扰。[wholeSlot] = 该时段只有一种教室 → 一条覆盖管全部周。
 */
internal data class RoomEditSlot(
    val weekday: Int,
    val startUnit: Int,
    val endUnit: Int,
    val room: String?,
    val weeks: List<Int>,
    val wholeSlot: Boolean,
) {
    /** 与 [DisplayOverridesView.rooms] / [ScheduleViewModel.applyDisplayEdits] 约定的键 */
    val editKey: String
        get() = "$weekday|$startUnit" +
            (if (wholeSlot) "" else "|" + weeks.joinToString(","))

    /** 初始值：精确周的覆盖 → 全部周的覆盖 → 教务原值 */
    fun initialValue(rooms: Map<String, String>): String =
        rooms[editKey] ?: rooms["$weekday|$startUnit"] ?: room.orEmpty()
}

/** 按「时段 → 教室」两级归并出可编辑字段（与详情页分时段明细同一套思路） */
internal fun roomEditSlots(sessions: List<Session>): List<RoomEditSlot> =
    sessions.groupBy { it.weekday to it.startUnit }
        .flatMap { (slot, sameSlot) ->
            val byRoom = sameSlot.groupBy { it.roomText ?: "" }
            val groups = (if (byRoom.size == 1) listOf(sameSlot) else byRoom.values.toList())
                .map { g ->
                    val head = g.first()
                    RoomEditSlot(
                        weekday = slot.first,
                        startUnit = slot.second,
                        endUnit = head.endUnit,
                        room = head.roomText,
                        weeks = g.map { it.weekIndex }.distinct().sorted(),
                        wholeSlot = byRoom.size == 1,
                    )
                }
            groups
        }
        .sortedWith(compareBy({ it.weekday }, { it.startUnit }, { it.weeks.firstOrNull() ?: 0 }))

/**
 * 编辑一门课的**本地显示**（issue #6 保底）：课程名 + 各时段教室。
 * 只改本机显示，教务刷新不会覆盖；留空 = 恢复教务原值。
 * 同一时段不同周教室不同时按教室拆成多个字段（键带周次），不会互相覆盖。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDisplayDialog(
    course: Course,
    overrides: DisplayOverridesView?,
    onDismiss: () -> Unit,
    onSave: (String, Map<String, String>) -> Unit,
) {
    var name by remember(course) { mutableStateOf(overrides?.name ?: course.nameZh) }
    val slots = remember(course) { roomEditSlots(course.sessions) }
    val rooms = remember(course) {
        val initial = slots.associate { it.editKey to it.initialValue(overrides?.rooms ?: emptyMap()) }
        mutableStateMapOf(*initial.toList().toTypedArray())
    }
    // 多教室的时段（单双周换教室这类）要提示一次，用户才知道为什么拆成了几个字段
    val multiSlots = remember(course) {
        slots.groupBy { it.weekday to it.startUnit }
            .filterValues { it.size > 1 }
            .map { it.key }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑显示（仅本机）") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "改的是显示，不改教务数据；刷新课表不会被覆盖。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    label = { Text("课程名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                slots.forEachIndexed { i, s ->
                    val key = s.editKey
                    if ((s.weekday to s.startUnit) in multiSlots &&
                        slots.getOrNull(i - 1)?.let { it.weekday to it.startUnit } != (s.weekday to s.startUnit)
                    ) {
                        Text(
                            text = "该时段不同周教室不同，已按周拆分：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = if (s.wholeSlot) {
                            "${ScheduleText.weekdayName(s.weekday)} ${s.startUnit}-${s.endUnit} 节"
                        } else {
                            "${ScheduleText.weekdayName(s.weekday)} ${s.startUnit}-${s.endUnit} 节 · " +
                                ScheduleText.compressWeeks(s.weeks)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedTextField(
                        value = rooms[key].orEmpty(),
                        onValueChange = { rooms[key] = it.take(20) },
                        label = { Text("教室（清空恢复默认）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim(), rooms.toMap()) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 这节课此刻正在上 —— 供「正在上的课」描边使用。按真实日期判断，调休也正确。 */
private fun isLiveNow(
    s: Session,
    periods: List<Period>,
    todayIso: String,
    now: LocalTime,
): Boolean {
    if (s.date != todayIso) return false
    val startText = periods.firstOrNull { it.indexNo == s.startUnit }?.startText ?: s.startTime ?: return false
    val endText = periods.firstOrNull { it.indexNo == s.endUnit }?.endText ?: s.endTime ?: return false
    val start = runCatching { LocalTime.parse(startText) }.getOrNull() ?: return false
    val end = runCatching { LocalTime.parse(endText) }.getOrNull() ?: return false
    return !now.isBefore(start) && !now.isAfter(end)
}

/** 按课程代码取色：色相由哈希决定，明度按深浅色模式调整，保证文字始终可读 */
private fun courseColor(code: String, dark: Boolean): Color {
    val hue = (((code.hashCode() % 360) + 360) % 360).toFloat()
    return if (dark) {
        Color.hsl(hue, 0.35f, 0.26f)
    } else {
        Color.hsl(hue, 0.55f, 0.88f)
    }
}

/**
 * 圆角虚线描边。
 *
 * Compose 没有内置虚线组件，用 drawBehind + dashPathEffect 自己画。
 * 虚线用来把相邻、颜色接近的课程块分开，避免连成一片看不出边界。
 */
private fun Modifier.dashedBorder(
    color: Color,
    dash: Dp = 4.dp,
    gap: Dp = 3.dp,
    strokeWidth: Dp = 1.dp,
    radius: Dp = 6.dp,
): Modifier = drawBehind {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
        style = Stroke(
            width = strokeWidth.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash.toPx(), gap.toPx())),
        ),
    )
}

@Composable
private fun NoSemesterBlock(
    loggedIn: Boolean,
    loading: Boolean,
    gradMode: Boolean,
    gmsLessons: List<com.zzupocket.app.data.gms.GradLesson>,
    gmsBusy: Boolean,
    gmsError: String?,
    gmsDialogOpen: Boolean,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onGmsLogin: () -> Unit,
    onGmsRefresh: () -> Unit,
    onGmsDialogDismiss: () -> Unit,
    onGmsAdopt: () -> Unit,
    onGradFallback: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            // 研究生：本科教务对这个账号没有角色，课表在研究生院那套系统里。
            // 这里显示的是「本周课表」—— 那个接口由服务端按当前周返回，所以不需要日期。
            gradMode -> {
                Text("研究生课表", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "你的账号在本科教务里没有课表权限 —— 研究生课表在研究生院系统里。" +
                        "登录用的是学校统一身份认证，密码输在学校自己的页面上。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                when {
                    gmsBusy -> CircularProgressIndicator(modifier = Modifier.size(26.dp))
                    gmsLessons.isEmpty() -> Button(onClick = onGmsLogin) { Text("登录研究生系统") }
                    else -> {
                        gmsLessons
                            .sortedWith(compareBy({ it.weekday }, { it.period }))
                            .forEach { l ->
                                Text(
                                    "周${weekdayZh(l.weekday)} · 第${l.period}节 · ${l.courseName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = onGmsRefresh) { Text("刷新本周课表") }
                    }
                }
                if (gmsError != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        gmsError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (gmsDialogOpen) {
                    com.zzupocket.app.ui.diag.GmsProbeDialog(
                        onDismiss = onGmsDialogDismiss,
                        onReport = { onGmsAdopt() },
                        loginMode = true,
                    )
                }
            }

            loading -> {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(12.dp))
                Text("正在获取课表…", style = MaterialTheme.typography.bodyMedium)
            }

            !loggedIn -> {
                Text("登录后查看课表", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onLogin) {
                    Icon(Icons.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("登录")
                }
            }

            else -> {
                Text("暂时没有课表数据", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onRefresh) { Text("重新获取") }
            }
        }

        // 兜底入口：学籍探测判不出来（校外网络、接口异常等）时，这里是他唯一的出路。
        // 做成次要的文字按钮放在最下面：本科生课表正常时压根到不了这个页面，不会被打扰。
        if (!gradMode) {
            Spacer(Modifier.height(22.dp))
            TextButton(onClick = onGradFallback) {
                Text("我是研究生，课表在研究生院系统")
            }
        }
    }
}

/** 1..7 → 一..日 */
private fun weekdayZh(d: Int): String = when (d) {
    1 -> "一"
    2 -> "二"
    3 -> "三"
    4 -> "四"
    5 -> "五"
    6 -> "六"
    else -> "日"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CourseDetailSheet(
    course: Course,
    onDismiss: () -> Unit,
    /** 该课的显示覆盖（issue #6 保底）；有则显示「已自定义」与编辑/恢复入口 */
    overrides: DisplayOverridesView? = null,
    onApplyEdits: ((Course, String, Map<String, String>) -> Unit)? = null,
    onResetOverrides: ((Course) -> Unit)? = null,
    beforeDetails: @Composable () -> Unit = {},
    /** 这节课里已经排了哪些安排（issue #26）；空 = 没有 */
    nestedPlans: List<Session> = emptyList(),
    /** 点「＋ 添加课内安排」：把这节课的时段预填进新建框；null = 不显示入口 */
    onAddNestedPlan: ((Course) -> Unit)? = null,
    onNestedPlanClick: ((Session) -> Unit)? = null,
) {
    var editOpen by remember(course) { mutableStateOf(false) }
    if (editOpen && onApplyEdits != null) {
        EditDisplayDialog(
            course = course,
            overrides = overrides,
            onDismiss = { editOpen = false },
            onSave = { name, rooms ->
                onApplyEdits(course, name, rooms)
                editOpen = false
            },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            beforeDetails()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    course.nameZh,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (overrides?.any == true) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "已自定义",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            // 显示编辑（issue #6 保底）：楼名重复、地点太长这类显示问题，用户可自己改成顺眼的
            if (onApplyEdits != null) {
                Row {
                    TextButton(onClick = { editOpen = true }) {
                        Icon(Icons.Filled.Edit, contentDescription = null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (overrides?.any == true) "改显示" else "编辑显示")
                    }
                    if (overrides?.any == true && onResetOverrides != null) {
                        TextButton(onClick = { onResetOverrides(course) }) { Text("恢复默认") }
                    }
                }
            }
            if (course.teachers.isNotEmpty()) {
                DetailRow("教师", course.teachers.joinToString("、"))
            }
            val rooms = course.roomTexts.mapNotNull { ScheduleText.tidyPlace(it) }.distinct()
            if (rooms.isNotEmpty()) DetailRow("地点", rooms.joinToString("、"))
            val clock = course.sessions.firstOrNull()?.let { s ->
                listOfNotNull(s.startTime, s.endTime).takeIf { it.size == 2 }?.joinToString("–")
            }
            DetailRow("时间", listOfNotNull(ScheduleText.timeSlots(course.slots), clock).joinToString(" · "))
            DetailRow("周次", ScheduleText.compressWeeks(course.weeks))
            // 研究生课程没有课程号时，mapper 会用课程名当 key；别把课程名再显示成"课程代码"
            if (course.code.isNotBlank() && course.code != course.nameZh) {
                DetailRow("课程代码", course.code)
            }
            course.openDepartment?.takeIf { it.isNotBlank() }?.let { DetailRow("开课院系", it) }

            // 计划 vs 实际：计划 = 每周课表时长，实际 = 这门课累计的番茄钟时长
            CourseFocusSection(course = course, onStartFocus = onDismiss)

            // 课内安排（issue #26）：在这节课里排的事（写作业/自习），和课程一起显示在同一个格子
            if (onAddNestedPlan != null || nestedPlans.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("这节课的安排", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (onAddNestedPlan != null) {
                        TextButton(onClick = { onAddNestedPlan(course) }) {
                            Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加课内安排")
                        }
                    }
                }
                Text(
                    text = "排在这节课里的日程会和课程显示在同一个格子（课名在上、安排在下），不再算课程冲突。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (nestedPlans.isEmpty()) {
                    Text(
                        text = "还没有安排。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                nestedPlans.forEach { plan ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(plan.courseName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${plan.startUnit}–${plan.endUnit} 节 · ${ScheduleText.compressWeeks(listOf(plan.weekIndex))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (onNestedPlanClick != null) {
                            TextButton(onClick = { onNestedPlanClick(plan) }) { Text("编辑") }
                        }
                    }
                }
            }

            // 按「时段 → (地点, 教师)」归并：整学期都一样就只列一行，真的不同才拆开。
            // 只有一行时没必要显示（上面的汇总已经说清楚了）。
            val slotLines = course.sessions.toSlotLines()
            if (slotLines.size > 1) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("分时段明细", style = MaterialTheme.typography.titleSmall)
                slotLines.forEach { line ->
                    val unitText =
                        if (line.startUnit == line.endUnit) "${line.startUnit}节"
                        else "${line.startUnit}-${line.endUnit}节"
                    val detail = listOfNotNull(
                        line.room,
                        line.teacher,
                        ScheduleText.compressWeeks(line.weeks),
                    ).joinToString(" · ")
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(
                            text = "${ScheduleText.weekdayName(line.weekday)} $unitText",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(104.dp),
                        )
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 课程详情里的「计划 vs 实际」。
 *
 * 计划 = 每周课表上这门课的时长；实际 = 这门课累计的番茄钟专注时长。
 * 关联靠 [Session] 的 contextRef（`course:<key>`）—— 从课表点"开始专注"时写进去的。
 */
@Composable
private fun CourseFocusSection(course: Course, onStartFocus: () -> Unit) {
    val records by AppGraph.focusRepository
        .observeRecords(0L)
        .collectAsStateWithLifecycle(initialValue = emptyList<FocusRecord>())

    val ref = "course:${course.key}"
    val focusedSeconds = records
        .filter { it.contextRef == ref && it.phase == Phase.FOCUS }
        .sumOf { it.actualSeconds }
    val plannedMinutes = course.sessions
        .distinctBy { Triple(it.weekday, it.startUnit, it.endUnit) }
        .sumOf { minutesBetween(it.startTime, it.endTime) }

    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    Text("计划 vs 实际", style = MaterialTheme.typography.titleSmall)
    if (plannedMinutes > 0) {
        DetailRow("每周课时", FocusStats.humanDuration(plannedMinutes * 60))
    }
    DetailRow(
        "番茄钟累计",
        if (focusedSeconds > 0) FocusStats.humanDuration(focusedSeconds) else "还没有记录",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = {
            // D10：从课表开始 → 地点自动带教室（第一个上课教室）；带不出则沿用上次
            val room = course.roomTexts.mapNotNull { ScheduleText.tidyPlace(it) }.firstOrNull()
            startFocusFor(
                name = course.nameZh,
                contextRef = ref,
                placeKind = if (room != null) "教室" else "",
                placeDetail = room ?: "",
            )
            onStartFocus()
        }) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("开始专注（标签：${course.nameZh}）")
        }
    }
}

/** "08:00" + "09:40" → 100 分钟；拿不到时间就返回 0 */
private fun minutesBetween(start: String?, end: String?): Int {
    val a = parseHhmm(start) ?: return 0
    val b = parseHhmm(end) ?: return 0
    return (b - a).coerceAtLeast(0)
}

private fun parseHhmm(text: String?): Int? {
    val raw = text?.trim().orEmpty()
    val parts = raw.split(":")
    if (parts.size != 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    return h * 60 + m
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SemesterSheet(
    semesters: List<Semester>,
    selectedId: Int?,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            Text(
                "选择学期",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            semesters.groupBy { it.schoolYear }.forEach { (year, list) ->
                Text(
                    text = year.ifBlank { "其他" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                list.forEach { s ->
                    GlassCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clickable { onPick(s.id) },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = s.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (s.isCurrent) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "本学期",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (s.id == selectedId) {
                                Text(
                                    "当前",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekPickerDialog(
    weeks: List<Int>,
    current: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("跳转到教学周") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                weeks.chunked(6).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { w ->
                            val selected = w == current
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .clickable { onPick(w) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("$w", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
