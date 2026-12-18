package com.zzupocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.AppGraph
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.SOURCE_PLAN
import com.zzupocket.app.domain.courseKeyOf
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.PlanColor
import com.zzupocket.app.domain.Session
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.Clock
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 「今天」时间轴的界面状态 */
data class TodayTimelineUi(
    val loaded: Boolean = false,
    /** 当前是学期第几周（拿不到就是 null） */
    val week: Int? = null,
    val dateText: String = "",
    val entries: List<TimelineEntry> = emptyList(),
    /** 现在时刻（当天第几分钟），用来画"现在"那条线、并高亮进行中的一段 */
    val nowMin: Int = 0,
    val courseCount: Int = 0,
    /** 今天累计学习秒数（只算 FOCUS 段） */
    val focusSeconds: Int = 0,
    /** 今天学了几次：折叠后的"一次学习"数（A2），不是番茄数 */
    val focusSessions: Int = 0,
    /** "下一节 14:00《…》· 40 分钟后" 这类提示 */
    val nextHint: String? = null,
    /** 今天一节课也没有、或课上完后：用同款行样式预告的明天第一节课 */
    val tomorrowFirst: TimelineEntry? = null,
    /** 今天一共几节课（含已上完的） */
    val todayCourseCount: Int = 0,
    /**
     * 其中已经上完几节。
     *
     * 时间轴只画「还没结束的」，所以课上完后轴会变空。这时空态文案要用这个数
     * 说「今天已上完 N 节课」——否则会显示成「今天没有课」，与事实相反。
     */
    val finishedCourseCount: Int = 0,
    /** 今天**自己加的**日程（课表里的自定义日程），单独列一张卡，不和教务课程混在一起 */
    val customEntries: List<TimelineEntry> = emptyList(),
)

class TodayTimelineViewModel(
    /**
     * 课表数据源。默认取组装根，但**保留构造注入**：
     * androidTest 用隔离的临时库 + 拦截器造数据，必须能替换掉真实单例。
     */
    private val scheduleRepo: ScheduleRepository = AppGraph.scheduleRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {
    private val _state = MutableStateFlow(TodayTimelineUi())
    val state: StateFlow<TodayTimelineUi> = _state.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    /** 从课表/专注页切回来时调用 —— 时间轴是会变的 */
    fun reload() {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val now = clock.millis()
        val nowMin = LocalTime.now(clock).let { it.hour * 60 + it.minute }
        val today = LocalDate.now(clock)

        // 本科 + 研究生统一口径：研究生账号没有学期行，也要能看到今天的课
        val sessions = runCatchingCancellable {
            AppGraph.todayTimetable.sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today)
        }.getOrDefault(emptyList())
        val periods = scheduleRepo.periods()
        // 课内安排的显示方式：首页跟随设置页的全局默认（单格覆盖仍优先）
        val nestedDefault = runCatchingCancellable {
            AppGraph.uiPrefsStore.flow.first().nestedDisplayModeDefault
        }.getOrNull()

        // 今天（按 FocusStats 的口径：凌晨 4 点起算）的专注记录
        val dayStart = FocusStats.dayStart(FocusStats.dayKey(now))
        val records = runCatchingCancellable { AppGraph.focusRepository.recordsSince(dayStart) }
            .getOrDefault(emptyList())
            .filter { it.phase == Phase.FOCUS }

        // 每门课今天已经专注了多少（番茄钟计时时会把课程写进 contextRef）
        val focusByRef = records.filter { it.contextRef.isNotBlank() }
            .groupBy { it.contextRef }
            .mapValues { (_, list) -> list.sumOf { it.actualSeconds } }

        val courseEntries = TodayTimeline.courseEntries(
            AppGraph.todayTimetable.displayBlocks(scheduleRepo, sessions, nestedDefault),
            periods,
        )
        val customEntries = sessions
            .filter { it.source == SOURCE_PLAN }
            .mapNotNull { session -> courseEntry(session, periods, null, focusByRef) }
            .sortedBy { it.startMin }
        val focusEntries = records
            .map { record -> focusEntry(record) }
            .filter { it.endMin > it.startMin }
            .sortedBy { it.startMin }

        // 明天第一节：今天没课或今天的课都上完时预告。两种情况都用同款行样式，
        // 不再用"明天 08:00《…》"一行字 —— 那种一行字和上面课的格式对不上，不直观
        val tomorrowEntries = runCatchingCancellable {
            val tomorrow = AppGraph.todayTimetable.sessionsOn(scheduleRepo, AppGraph.uiPrefsStore, today.plusDays(1))
            TodayTimeline.courseEntries(AppGraph.todayTimetable.displayBlocks(scheduleRepo, tomorrow, nestedDefault), periods)
        }.getOrDefault(emptyList())
        val tomorrowFirst = if (courseEntries.isEmpty() ||
            TodayTimeline.allCoursesFinished(courseEntries, nowMin)
        ) {
            tomorrowEntries.firstOrNull()
        } else {
            null
        }

        _state.value = TodayTimelineUi(
            loaded = true,
            week = AppGraph.todayTimetable.currentWeekAt(scheduleRepo, AppGraph.uiPrefsStore, today),
            dateText = DATE_FMT.format(today),
            // 只画**真实发生的事**：课 / 自己加的日程 / 已完成的专注。
            // 过滤规则（方案 C）：
            //  1. **空档不画**：用户明确说「空档 30 分钟 / 可以塞一个专注」这类提示是噪音。
            //     空档本身仍在 TodayTimeline.build 里算、也仍有单测 —— 以后要做
            //     "课间可用时间"直接取用即可，这里只是不渲染。
            //  2. **已结束的课不画**：时间轴的本义是"接下来做什么"。课全上完时顶部提示
            //     已经说「今天的课已上完」，下面却还列着那几节课，逻辑上自相矛盾。
            //     「正在上的课」会保留（用 endMin > nowMin 判断），它是最该看到的一条。
            entries = TodayTimeline.visibleEntries(
                TodayTimeline.build(courseEntries, focusEntries),
                nowMin,
            ),
            nowMin = nowMin,
            // 课已上完时时间轴会空，这里如实给出总数，界面据此提示「今天已上完 N 节」
            todayCourseCount = courseEntries.size,
            finishedCourseCount = courseEntries.count { it.endMin <= nowMin },
            courseCount = sessions.size,
            focusSeconds = records.sumOf { it.actualSeconds },
            focusSessions = FocusStats.totals(records, FocusStats.zone()).sessions,
            nextHint = TodayTimeline.nextCourseHint(courseEntries, nowMin),
            tomorrowFirst = tomorrowFirst,
            customEntries = customEntries,
        )
    }

    private fun courseEntry(
        session: Session,
        periods: List<com.zzupocket.app.domain.Period>,
        semesterId: Int?,
        focusByRef: Map<String, Int>,
    ): TimelineEntry? {
        val startPeriod = periods.firstOrNull { it.indexNo == session.startUnit }
        val endPeriod = periods.firstOrNull { it.indexNo == session.endUnit }
        val start = TodayTimeline.minuteOfDay(startPeriod?.startText ?: session.startTime) ?: return null
        val end = TodayTimeline.minuteOfDay(endPeriod?.endText ?: session.endTime) ?: (start + 45)
        val ref = semesterId?.let {
            "course:${courseKeyOf(it, session.courseCode)}"
        }
        return TimelineEntry(
            kind = TimelineKind.COURSE,
            startMin = start,
            endMin = end,
            title = session.courseName,
            // 老师不进时间轴（点开课程详情能看到）；地点统一规整成"南2 206"
            subtitle = ScheduleText.tidyPlace(session.roomText ?: session.campusText).orEmpty(),
            colorArgb = PlanColor.of(session.color)?.argb,
            focusSeconds = ref?.let { focusByRef[it] } ?: 0,
        )
    }

    private fun focusEntry(record: com.zzupocket.app.domain.FocusRecord): TimelineEntry {
        val start = TodayTimeline.minuteOfEpoch(record.startedAt)
        val rawEnd = TodayTimeline.minuteOfEpoch(maxOf(record.endedAt, record.startedAt))
        // 跨零点（凌晨那一段）时把终点夹到当天末尾，避免出现负数长度
        val end = if (rawEnd <= start) minOf(1440, start + (record.actualSeconds / 60).coerceAtLeast(1)) else rawEnd
        return TimelineEntry(
            kind = TimelineKind.FOCUS,
            startMin = start,
            endMin = end,
            title = record.tagName.ifBlank { "学习" },
            subtitle = FocusStats.humanDuration(record.actualSeconds) +
                if (record.completed) "" else " · 中断",
        )
    }

    private companion object {
        val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("M 月 d 日 EEEE", Locale.CHINA)
    }
}

/**
 * 「今天」页的时间轴卡片：把**上课 / 已完成的专注**画在同一根轴上。点一下跳到课表。
 *
 * 刻意不画"课间空档"那一行（见 `load()` 里的说明）：今天页只该回答
 * "我今天有什么课、已经专注了什么"，不替用户安排空档怎么用。
 */
@Composable
fun TodayTimelineCard(
    state: TodayTimelineUi,
    onOpenSchedule: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassCard(
        modifier = modifier.fillMaxWidth().clickable(onClick = onOpenSchedule),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CalendarMonth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("今天", style = MaterialTheme.typography.titleMedium)
                state.week?.let {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "第 $it 周",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (state.dateText.isNotEmpty()) {
                    Text(
                        text = state.dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                )
            }

            TodayTimeline.focusSummaryText(state.focusSeconds, state.focusSessions)?.let { summary ->
                Text(
                // A2：时长 + 次数。次数是折叠后的"一次学习"数，与 completed 无关
                // （正计时下 completed 基本恒为 false，数"番茄"会几乎恒为 0，B4）。
                text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            state.nextHint?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (!state.loaded) {
                Text(
                    text = "读取中…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (state.entries.isEmpty()) {
                // 三种情况要分开说，否则会把「课上完了」说成「今天没有课」，
                // 或者把「今天本来就没课」说成「已上完」，两种都是错误信息。
                val emptyText = when {
                    state.finishedCourseCount > 0 &&
                        state.finishedCourseCount == state.todayCourseCount ->
                        "今天的 ${state.finishedCourseCount} 节课已上完"
                    state.finishedCourseCount > 0 ->
                        "今天的课都上完了"
                    else -> "今天没有课，也没有学习记录"
                }
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TomorrowFirstSection(state.tomorrowFirst)
            } else {
                HorizontalDivider(Modifier.padding(top = 2.dp))
                TimelineList(state)
                TomorrowFirstSection(state.tomorrowFirst)
            }
        }
    }
}

/** 「明天第一节」预告：空态与有课两种分支共用，行样式与上面的课完全一致 */
@Composable
private fun TomorrowFirstSection(first: TimelineEntry?) {
    first ?: return
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(
        text = "明天第一节",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    // 明天的课永远不该被判成「进行中」：传一个比任何时刻都大的值，
    // covers() 恒为 false。写 Int.MAX_VALUE 是为了让意图自解释，
    // 而不是靠 1441 这种"一天有 1440 分钟"的隐式约定。
    TimelineRow(entry = first, nowMin = Int.MAX_VALUE)
}

@Composable
private fun TimelineList(state: TodayTimelineUi) {
    val entries = state.entries
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        var nowPlaced = false
        entries.forEach { entry ->
            val ongoingNow = entry.covers(state.nowMin)
            // 「xx:xx 现在」只画在"等待下一节 / 全天结束"这类非课程时间。
            // 此刻有段进行中时什么都不插：该段时间栏下方的「进行中」胶囊
            // 已经标注了此刻，线和空行都不留，时间轴保持连续。
            if (!nowPlaced && (entry.startMin > state.nowMin || ongoingNow)) {
                if (!ongoingNow) NowRow(state.nowMin)
                nowPlaced = true
            }
            TimelineRow(entry = entry, nowMin = state.nowMin)
        }
        if (!nowPlaced) NowRow(state.nowMin)
    }
}

/**
 * 「xx:xx 现在」那条线：只在等待下一节 / 全天结束时出现；
 * 时刻右对齐到课程行的时间栏，"现在"与课程内容区左缘对齐。
 */
@Composable
private fun NowRow(nowMin: Int) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = TodayTimeline.clock(nowMin),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.width(48.dp),
            textAlign = TextAlign.End,
        )
        Spacer(Modifier.width(24.dp))
        Text(
            text = "现在",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun TimelineRow(entry: TimelineEntry, nowMin: Int) {
    val ongoing = entry.covers(nowMin)
    val railColor = MaterialTheme.colorScheme.outlineVariant
    val dotColor = when (entry.kind) {
        TimelineKind.COURSE -> if (entry.hasUnresolvedConflict) MaterialTheme.colorScheme.error
            else entry.colorArgb?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
        TimelineKind.FOCUS -> MaterialTheme.colorScheme.tertiary
        TimelineKind.GAP -> MaterialTheme.colorScheme.surfaceVariant
    }
    val titleColor = when {
        ongoing -> MaterialTheme.colorScheme.primary
        entry.kind == TimelineKind.GAP -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        // 左：时间栏；进行中的段把「进行中」标在起止时间下方（时间轴这一侧）
        Column(
            modifier = Modifier.width(48.dp).padding(top = 2.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                text = TodayTimeline.clock(entry.startMin),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = TodayTimeline.clock(entry.endMin),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
            if (ongoing) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "进行中",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    // 胶囊底纹与该行内容区的轻底色同色系，远看就是同一段的强调
                    modifier = Modifier
                        .background(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f),
                            RoundedCornerShape(4.dp),
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        // 中：竖轴 + 圆点
        Box(Modifier.width(16.dp).fillMaxHeight()) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(railColor),
            )
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = 6.dp)
                    .size(if (ongoing) 10.dp else 8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
        Spacer(Modifier.width(8.dp))
        // 右：内容。「进行中」的段加一层轻底色（与周表头今天列同一手法）；
        // 冲突占位行已有红底警示 Surface，不再叠加主题色底。
        Column(
            modifier = if (ongoing && !entry.hasUnresolvedConflict) {
                Modifier
                    .weight(1f)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f),
                        RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .padding(bottom = 6.dp)
            } else {
                Modifier.weight(1f).padding(bottom = 12.dp)
            },
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (entry.hasUnresolvedConflict) {
                // 复用课表的警示色；图标、浅底与边框使它区别于轴上的红色「现在」。
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.WarningAmber, contentDescription = null,
                                tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("课程冲突", style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        }
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Text("点按查看课表", style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = entryTitle(entry),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (entry.kind == TimelineKind.GAP) FontWeight.Normal else FontWeight.Medium,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // weight(1f, fill = false)：标题最多占到行尾，长课名截断省略，
                        // 不会把右侧内容挤成竖排换行
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                entrySubtitle(entry)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (entry.kind == TimelineKind.COURSE && entry.focusSeconds > 0) {
                    Text(
                        text = "已记录 ${FocusStats.humanDuration(entry.focusSeconds)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }
}

private fun entryTitle(entry: TimelineEntry): String = entry.title

private fun entrySubtitle(entry: TimelineEntry): String? =
    entry.subtitle.takeIf { it.isNotBlank() }
