package com.zzupocket.app.ui.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.border
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.Plan
import com.zzupocket.app.domain.PlanKind
import com.zzupocket.app.ui.theme.rememberEffectiveDark

/**
 * 本学期课程与日程：课程（教务 + 手动补录）每行一门、点进去看详情；
 * 下半部分是**自己添加的全部日程**，按星期分组、组内按节次排，点一条直接编辑。
 *
 * 以前日程没有列表入口（只能在课表格子里点到，或者靠记住它在哪一格），
 * 一旦被挤到冲突位或者排在别的周，就基本找不回来了。这里补上那个入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseOverviewScreen(
    semesterId: Int,
    onBack: () -> Unit,
    vm: ScheduleViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // 日程色条要和课表同色，深浅口径必须一致
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    // 自己的 VM 实例也要先加载学期列表，之后再切到指定学期
    LaunchedEffect(state.semesters, semesterId) {
        if (state.semesters.isNotEmpty() && state.selectedSemester?.id != semesterId) {
            vm.selectSemester(semesterId)
        }
    }

    val courses = state.courses.sortedBy { it.nameZh }
    // 手动补录的课程也列进来（issue #7 兜底：学校接口漏给的课用户自己补的），
    // 带「手动」标注与教务课程区分
    val manual = state.plans
        .filter { it.kind == PlanKind.COURSE }
        .sortedBy { it.name }
    // 自己加的日程（PlanKind.EVENT）：按星期分组、组内按节次，见 [groupPlansByWeekday]
    val planGroups = remember(state.plans) { groupPlansByWeekday(state.plans) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("本学期课程与日程") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                text = buildString {
                    append("本学期 ${courses.size} 门课")
                    if (manual.isNotEmpty()) append(" · 手动补录 ${manual.size} 门")
                    if (state.plans.isNotEmpty()) append(" · 日程 ${state.plans.size} 条")
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(courses, key = { it.key }) { course ->
                    CourseCard(course) { vm.openDetail(course) }
                }
                items(manual, key = { "custom:${it.code}" }) { plan ->
                    CourseCard(plan.toManualCourse(), badge = "手动") {
                        vm.openDetail(plan.toManualCourse())
                    }
                }

                // ── 我的日程 ───────────────────────────────────────────────
                if (state.plans.isEmpty()) {
                    item(key = "plans-empty") {
                        Text(
                            text = "还没有日程。点课表顶栏的「＋」可以添加自习、作业这类安排。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                        )
                    }
                } else {
                    item(key = "plans-header") {
                        Column(Modifier.padding(top = 10.dp, bottom = 2.dp)) {
                            HorizontalDivider(Modifier.padding(bottom = 10.dp))
                            Text(
                                text = "我的日程",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "按星期与节次排列，点一条可以编辑或删除",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    planGroups.forEach { group ->
                        // 星期标题：日程多时往下翻也知道在看哪天（不用 stickyHeader，
                        // 它是实验性 API，且这里的列表本来就不长）
                        item(key = "plan-day-${group.weekday}") {
                            Text(
                                text = "${ScheduleText.weekdayName(group.weekday)} · ${group.plans.size} 条",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                        items(group.plans, key = { "plan:${it.code}" }) { plan ->
                            PlanRow(plan, prefs) { vm.openPlanEditor(plan) }
                        }
                    }
                }
            }
        }
    }

    // 日志：编辑 / 删除都在这个对话框里（左下角就是删除）
    if (state.planEditorOpen) {
        PlanEditDialog(
            initial = state.editingPlan,
            semesterId = state.selectedSemester?.id ?: semesterId,
            availableWeeks = state.weeks.ifEmpty { (1..18).toList() },
            maxUnit = state.periods.size.coerceAtLeast(10),
            canStartFocus = false,
            currentWeek = state.weekIndex,
            onDismiss = vm::closePlanEditor,
            onSave = vm::savePlan,
            onDelete = { plan -> vm.deletePlan(plan.code) },
        )
    }

    state.detailCourse?.let { course ->
        CourseDetailSheet(
            course = course,
            onDismiss = vm::closeDetail,
            overrides = state.detailOverrides,
            onApplyEdits = vm::applyDisplayEdits,
            onResetOverrides = vm::resetDisplayOverrides,
        )
    }
}

/** 手动补录的课程 → [Course]：复用总览卡片与详情页的渲染（教师/时段/周次都能自动算出来） */
private fun com.zzupocket.app.domain.Plan.toManualCourse(): com.zzupocket.app.domain.Course =
    com.zzupocket.app.domain.Course(
        key = "custom:$code",
        semesterId = semesterId,
        code = code,
        nameZh = name,
        credits = 0.0,
        openDepartment = null,
        teachers = teacherName?.let { listOf(it) }.orEmpty(),
        sessions = weeks.map { w ->
            com.zzupocket.app.domain.Session(
                id = "custom:$code:$w",
                semesterId = semesterId,
                source = com.zzupocket.app.data.repo.ScheduleRepository.SOURCE_CUSTOM,
                courseCode = code,
                courseName = name,
                weekIndex = w,
                weekday = weekday,
                startUnit = startUnit,
                endUnit = endUnit,
                date = null,
                startTime = null,
                endTime = null,
                teacherName = teacherName,
                roomText = roomText,
                campusText = null,
                color = colorKey,
            )
        },
    )

/** 一个星期的日程分组 */
internal data class PlanDayGroup(
    val weekday: Int,
    val plans: List<Plan>,
)

/**
 * 把日程按「星期 → 起始节次 → 名称 → code」分组排序（纯函数，单测见 `PlanOverviewGroupingTest`）。
 *
 * 只收 [PlanKind.EVENT]（自己加的日程）——手动补录的「课程」在课程总览里已经有位置了，
 * 两边都列会让人以为加了两遍。没有日程的星期不产出分组，避免空标题。
 * 同一起始节次内按名称排，再按 code 兜底，保证顺序稳定（重启不乱跳）。
 */
internal fun groupPlansByWeekday(plans: List<Plan>): List<PlanDayGroup> =
    plans
        .filter { it.kind == PlanKind.EVENT }
        .sortedWith(compareBy({ it.weekday }, { it.startUnit }, { it.name }, { it.code }))
        .groupBy { it.weekday }
        .toSortedMap()
        .map { (weekday, sameDay) -> PlanDayGroup(weekday, sameDay) }

/**
 * 日程列表的一行：颜色点 + 名称 + 节次/周次/地点，点整行进编辑框。
 *
 * 用列表行而不是大卡片：日程往往比课程多得多（每天的作业、自习），
 * 卡片会把页面撑得很长，找起来反而慢。
 */
@Composable
private fun PlanRow(plan: Plan, prefs: UiPrefs, onClick: () -> Unit) {
    // 和课表格子的深浅口径一致（外观页可以强制深/浅，与系统分叉）
    val dark = rememberEffectiveDark(prefs.darkMode)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 和课表格子上同一种颜色，一眼对得上
        Box(
            Modifier
                .size(width = 4.dp, height = 30.dp)
                .background(planBlockColor(plan.colorKey, dark), RoundedCornerShape(2.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = plan.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(
                    if (plan.startUnit == plan.endUnit) "第 ${plan.startUnit} 节" else "第 ${plan.startUnit}–${plan.endUnit} 节",
                    ScheduleText.compressWeeks(plan.weeks),
                    ScheduleText.tidyPlace(plan.roomText),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CourseCard(course: Course, badge: String? = null, onClick: () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = course.nameZh,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (badge != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = badge,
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
            if (course.teachers.isNotEmpty()) {
                Text(
                    text = course.teachers.joinToString("、"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = ScheduleText.timeSlots(course.slots),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = ScheduleText.compressWeeks(course.weeks),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
        }
    }
}
