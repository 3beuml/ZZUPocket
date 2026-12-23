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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import com.zzupocket.app.ui.components.FailureCard
import com.zzupocket.app.ui.theme.rememberEffectiveDark
import com.zzupocket.app.ui.theme.AppScheduleColors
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.role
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
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.domain.BlockBorder
import com.zzupocket.app.domain.CourseColorMode
import com.zzupocket.app.domain.CourseTextMode
import com.zzupocket.app.domain.GridDensity
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.CourseChange
import com.zzupocket.app.domain.SOURCE_GMS
import com.zzupocket.app.domain.SOURCE_PLAN
import com.zzupocket.app.domain.NestedDisplayMode
import com.zzupocket.app.domain.ExamToSession
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.inWeek
import com.zzupocket.app.domain.toSlotLines
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay

internal val CELL_HEIGHT = 54.dp
internal val UNIT_COL_WIDTH = 56.dp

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
    var examSheetHighlightKey by remember { mutableStateOf<String?>(null) }
    var showExams by remember { mutableStateOf(false) }
    // 从考试列表点某一项后：收起弹层、跳到该考试所在周、在网格上闪一下对应块
    var flashExamKey by remember { mutableStateOf<String?>(null) }
    var flashToken by remember { mutableIntStateOf(0) }
    LaunchedEffect(flashToken) {
        if (flashExamKey != null) {
            delay(1900)
            flashExamKey = null
        }
    }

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
                    // 考试图标**只在临考时才出现**（最近一场在 7 天内）：考试是季节性需求，
                    // 平时占着顶栏会挤掉日常操作；临考那几天它自己浮出来，本身就是提醒。
                    // 平时想查考试走首页 → 功能宫格 → 考试安排，那边是永久入口。
                    if (state.examNearby) {
                        IconButton(onClick = {
                            examSheetHighlightKey = null
                            showExams = true
                        }) {
                            BadgedBox(
                                badge = {
                                    Badge { Text("${state.exams.size}") }
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.EventNote, contentDescription = "考试安排")
                            }
                        }
                    }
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
            // 统一失败提示：标题 / 原因 / 一个可执行动作 / 数据截至 / 可展开解释。
            state.failure?.takeIf { !state.gradMode }?.let { failure ->
                FailureCard(
                    failure = failure,
                    onRetry = vm::refresh,
                    onRelogin = onOpenLogin,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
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
            val cacheFailure = state.cacheFailure
            if (cacheFailure != null) {
                // 有缓存但本次没刷新成功：灰底不抢眼的 FailureCard（红色错误会让人以为账号坏了而反复重登）。
                // 动作按真实原因给：登录过期 → 重新登录（研究生去学校页面登研究生系统）；网关拦截 → 浏览器认证；其余 → 重试。
                FailureCard(
                    failure = cacheFailure,
                    subtle = true,
                    onRetry = { if (state.gradMode) vm.loadGmsWeek(force = true) else vm.refresh() },
                    onRelogin = { if (state.gradMode) vm.openGmsLogin() else onOpenLogin() },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            } else {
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
                        nestedMode = prefs.nestedDisplayModeDefault,
                        scopeKey = state.gmsTermValue,
                        onBlockClick = vm::onBlockClick,
                        onNestedBadgeClick = vm::openNestedSheet,
                    )
                }

                // gradMode 优先：从 0.31.0 覆盖升级的账号可能已有学期缓存，weeks 非空；
                // 只看 weeks 会让研究生区块和底部兜底入口都被本科周表格挡住。
                state.gradMode || state.weeks.isEmpty() -> NoSemesterBlock(
                    ui = NoSemesterUi(
                        loggedIn = state.loggedIn,
                        loading = state.loading,
                        gradMode = state.gradMode,
                        gmsLessons = state.gmsLessons,
                        gmsBusy = state.gmsBusy,
                        gmsFailure = state.gmsFailure,
                        gmsDialogOpen = state.gmsDialogOpen,
                    ),
                    actions = NoSemesterActions(
                        onLogin = onOpenLogin,
                        onRefresh = vm::refresh,
                        onGmsLogin = vm::openGmsLogin,
                        onGmsRefresh = { vm.loadGmsWeek(force = true) },
                        onGmsDialogDismiss = vm::closeGmsLogin,
                        onGmsAdopt = vm::adoptGmsSession,
                        onGradFallback = vm::useGradSchedule,
                    ),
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
                    // 本周考试摘要：考试是一次性精确时刻的事件，不进节次网格，
                    // 这里只告知「这周有几场」并作为详情入口（点开看时间/地点/座位）。
                    val shownWeek = if (pagerState != null && pagerState.isScrollInProgress) {
                        state.weeks.getOrNull(pagerState.currentPage) ?: state.weekIndex
                    } else {
                        state.weekIndex
                    }
                    val examWeekStart = state.weekStartDate(shownWeek)
                    if (examWeekStart != null) {
                        val weekExams = state.exams.inWeek(examWeekStart)
                        if (weekExams.isNotEmpty()) {
                            ExamWeekBanner(
                                exams = weekExams,
                                onClick = {
                                    examSheetHighlightKey = null
                                    showExams = true
                                },
                            )
                        }
                    }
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
                            nestedMode = prefs.nestedDisplayModeDefault,
                            onBlockClick = vm::onBlockClick,
                            // 点课内安排章 = 看这节课的全部安排（issue #26）
                            onNestedBadgeClick = vm::openNestedSheet,
                            // 点考试块 → 打开考试详情弹层（复用 ExamListSheet，含考场座位号）
                            // 传入被点那场的 key（考试 Session 的 courseCode 就是 Exam.key），弹层里加框强调
                            onClickExam = { exam ->
                                examSheetHighlightKey = exam.courseCode
                                showExams = true
                            },
                            flashExamKey = flashExamKey,
                            flashToken = flashToken,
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

    if (showExams) {
        ExamListSheet(
            title = "考试安排",
            exams = state.exams,
            onDismiss = {
                showExams = false
                examSheetHighlightKey = null
            },
            highlightKey = examSheetHighlightKey,
            onExamClick = { exam ->
                showExams = false
                examSheetHighlightKey = null
                // 若该考试不在当前周，先切到它所在的周次，网格上才看得到闪烁高亮
                val date = exam.date
                val weekStart = state.weekStart
                if (date != null && weekStart != null && !state.gradMode) {
                    val week = runCatching {
                        ExamToSession.weekIndexOf(date, weekStart, state.weekStartDay.isoDay)
                    }.getOrNull()
                    if (week != null && week in state.weeks && week != state.weekIndex) {
                        vm.goToWeek(week)
                    }
                }
                flashExamKey = exam.key
                flashToken++
            },
        )
    }

    // 点刷新之后教务给的课表跟本地不一样才弹（一样时 ViewModel 里就是 null）
    state.courseChange?.let { change ->
        CourseChangeDialog(change = change, onDismiss = vm::dismissCourseChange)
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
                        onEditPlan = vm::editPlanFromSession,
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
            compact = state.editingNestedPlan,
            compactContext = state.nestedEditContext,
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

    state.nestedSheetBlock?.let { block ->
        NestedPlansSheet(
            block = block,
            onOpenPlan = { plan ->
                vm.closeNestedSheet()
                vm.onNestedPlanClick(plan)
            },
            onAddPlan = {
                vm.closeNestedSheet()
                vm.openNestedPlanEditor(block.displaySession.toCourseForNested())
            },
            onDismiss = vm::closeNestedSheet,
        )
    }
}

/**
 * 「这节课的 N 条安排」浮层（issue #26）。
 *
 * 为什么需要它：格子宽只有 `(屏宽 − 56dp) / 天列数`（360dp 屏 × 7 列 = 43.4dp），
 * 塞不下安排名；但如果点一下只打开**第一条**，那"显示 N 条"就是撒谎 ——
 * 多条时用户根本看不到剩下的是什么。
 * 这里做成底部浮层，一次列全，逐条可编辑，也提供"再加一条"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NestedPlansSheet(
    block: ScheduleBlock,
    onOpenPlan: (Session) -> Unit,
    onAddPlan: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = block.displaySession.courseName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${ScheduleText.weekdayName(block.weekday)} · 第 ${block.startUnit}–${block.endUnit} 节 · " +
                    ScheduleText.compressWeeks(listOf(block.weekIndex)) +
                    " · 这节排了 ${block.nested.size} 条",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.padding(vertical = 2.dp))
            block.nested.forEach { plan ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenPlan(plan) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("▌", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(plan.courseName, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = ScheduleText.compressWeeks(listOf(plan.weekIndex)) +
                                (ScheduleText.tidyPlace(plan.roomText)?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("编辑", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAddPlan, modifier = Modifier.weight(1f)) { Text("＋ 再加一条") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    }
}

/** 从课程块取出一门「课」，用于「再加一条」时预填位置。 */
private fun Session.toCourseForNested(): Course = Course(
    key = "$semesterId:$courseCode",
    semesterId = semesterId,
    code = courseCode,
    nameZh = courseName,
    credits = 0.0,
    openDepartment = null,
    teachers = listOfNotNull(teacherName),
    sessions = listOf(this),
)

/**
 * 从课表跳到番茄钟：标签自动用课名/日程名，并记下关联对象。
 * 这样统计里能算出"这门课实际专注了多久"。
 */
internal fun startFocusFor(
    name: String,
    contextRef: String,
    placeKind: String = "",
    placeDetail: String = "",
) {
    AppGraph.pomodoroEngine.start(
        // A1b：start() 不再有 phase 参数（新段恒为 FOCUS）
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
internal fun wallpaperShadow(enabled: Boolean, surface: Color): Shadow? = if (enabled) {
    Shadow(
        color = AppScheduleColors.wallpaperShadowColor(surface),
        offset = Offset(0f, 1.5f),
        blurRadius = 4f,
    )
} else {
    null
}

/** 星期表头行的高度：周几（约 16dp）+ 日期小字（约 12dp）+ 一点余量 */
internal val WEEKDAY_HEADER_HEIGHT = 38.dp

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
    /** 课内安排的全局开关（设置页那项） */
    nestedMode: NestedDisplayMode? = null,
    scopeKey: String? = null,
    onBlockClick: (ScheduleBlock) -> Unit,
    /** 点格子上的课内安排章 → 看这节课的全部安排 */
    onNestedBadgeClick: (ScheduleBlock) -> Unit = {},
    /** 点考试块 → 打开考试详情（考试块按真实时刻定位，见 ScheduleGrid.DayColumn） */
    onClickExam: (Session) -> Unit = {},
    flashExamKey: String? = null,
    flashToken: Int = 0,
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
                nestedMode = nestedMode,
                scopeKey = scopeKey,
                onBlockClick = onBlockClick,
                onNestedBadgeClick = onNestedBadgeClick,
                // 考试块的点击由外层传入（WeekPager 的调用方才知道怎么开弹层）
                onClickExam = onClickExam,
                flashExamKey = flashExamKey,
                flashToken = flashToken,
            )
        }
    }
}

/**
 * 编辑一门课的**本地显示**（issue #6 保底）：课程名 + 各时段教室。
 * 只改本机显示，教务刷新不会覆盖；留空 = 恢复教务原值。
 * 同一时段不同周教室不同时按教室拆成多个字段（键带周次），不会互相覆盖。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditDisplayDialog(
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

/** 「暂时没课表可画」区块的状态输入（打包成对象，避免 14 个参数的 composable）。 */
internal data class NoSemesterUi(
    val loggedIn: Boolean,
    val loading: Boolean,
    val gradMode: Boolean,
    val gmsLessons: List<com.zzupocket.app.domain.GradLesson>,
    val gmsBusy: Boolean,
    val gmsFailure: FailurePresentation?,
    val gmsDialogOpen: Boolean,
)

/** 「暂时没课表可画」区块的用户动作。 */
internal data class NoSemesterActions(
    val onLogin: () -> Unit,
    val onRefresh: () -> Unit,
    val onGmsLogin: () -> Unit,
    val onGmsRefresh: () -> Unit,
    val onGmsDialogDismiss: () -> Unit,
    val onGmsAdopt: () -> Unit,
    val onGradFallback: () -> Unit,
)

@Composable
internal fun NoSemesterBlock(ui: NoSemesterUi, actions: NoSemesterActions) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            // 研究生：本科教务对这个账号没有角色，课表在研究生院那套系统里。
            // 这里显示的是「本周课表」—— 那个接口由服务端按当前周返回，所以不需要日期。
            ui.gradMode -> GradNoSemesterContent(ui, actions)

            ui.loading -> {
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(12.dp))
                Text("正在获取课表…", style = MaterialTheme.typography.bodyMedium)
            }

            !ui.loggedIn -> {
                Text("登录后查看课表", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = actions.onLogin) {
                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("登录")
                }
            }

            else -> {
                Text("暂时没有课表数据", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = actions.onRefresh) { Text("重新获取") }
            }
        }

        // 兜底入口：学籍探测判不出来（校外网络、接口异常等）时，这里是他唯一的出路。
        // 做成次要的文字按钮放在最下面：本科生课表正常时压根到不了这个页面，不会被打扰。
        if (!ui.gradMode) {
            Spacer(Modifier.height(22.dp))
            TextButton(onClick = actions.onGradFallback) {
                Text("我是研究生，课表在研究生院系统")
            }
        }
    }
}

@Composable
private fun GradNoSemesterContent(ui: NoSemesterUi, actions: NoSemesterActions) {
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
        ui.gmsBusy -> CircularProgressIndicator(modifier = Modifier.size(26.dp))
        ui.gmsLessons.isEmpty() -> Button(onClick = actions.onGmsLogin) { Text("登录研究生系统") }
        else -> {
            ui.gmsLessons
                .sortedWith(compareBy({ it.weekday }, { it.period }))
                .forEach { l ->
                    Text(
                        "周${weekdayZh(l.weekday)} · 第${l.period}节 · ${l.courseName}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = actions.onGmsRefresh) { Text("刷新本周课表") }
        }
    }
    ui.gmsFailure?.let { failure ->
        Spacer(Modifier.height(10.dp))
        FailureCard(
            failure = failure,
            onRetry = actions.onGmsRefresh,
            onRelogin = actions.onGmsLogin,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (ui.gmsDialogOpen) {
        com.zzupocket.app.ui.diag.GmsProbeDialog(
            onDismiss = actions.onGmsDialogDismiss,
            onReport = { actions.onGmsAdopt() },
            loginMode = true,
        )
    }
}

/** 1..7 → 一..日 */
internal fun weekdayZh(d: Int): String = when (d) {
    1 -> "一"
    2 -> "二"
    3 -> "三"
    4 -> "四"
    5 -> "五"
    6 -> "六"
    else -> "日"
}
