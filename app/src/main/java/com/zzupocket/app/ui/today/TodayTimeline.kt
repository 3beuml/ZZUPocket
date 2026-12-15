package com.zzupocket.app.ui.today

import com.zzupocket.app.core.ScheduleText
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.PlanColor
import com.zzupocket.app.domain.ScheduleBlock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** 时间轴上一段的类型 */
enum class TimelineKind { COURSE, FOCUS, GAP }

/**
 * 时间轴上的一段。时间统一换算成"当天第几分钟"（0..1440），便于排序与渲染。
 *
 * 这里是**纯数据 + 纯计算**，不依赖 Android/Room，方便单测（见 TodayTimelineTest）。
 */
data class TimelineEntry(
    val kind: TimelineKind,
    /** 当天第几分钟 */
    val startMin: Int,
    val endMin: Int,
    val title: String = "",
    val subtitle: String = "",
    val colorArgb: Long? = null,
    /** COURSE：今天已经在这门课上专注的秒数 */
    val focusSeconds: Int = 0,
    /** GAP：这段空档里已经专注掉的秒数 */
    val usedSeconds: Int = 0,
    /** 只有尚未选择显示课程的冲突才带此字段；已处理的冲突按普通课程显示。 */
    val conflictCourseNames: List<String> = emptyList(),
    /** 这节课里的课内安排名（issue #26）；空 = 没有安排或用户选择只显示课程 */
    val nestedPlanNames: List<String> = emptyList(),
) {
    val minutes: Int get() = (endMin - startMin).coerceAtLeast(0)
    val hasUnresolvedConflict: Boolean get() = conflictCourseNames.size > 1

    /** 某一分钟是否落在这段里（左闭右开） */
    fun covers(minute: Int): Boolean = minute >= startMin && minute < endMin
}

/**
 * 「今天」页时间轴的构建规则。
 *
 * 一根轴回答一个问题：**我这一天长什么样**。轴上只放三类东西——
 * 上课（来自课表）、空档（课与课之间剩下的时间）、已完成的专注（来自番茄钟）。
 * 经典番茄钟 App 没有课表，也就没有"空档"这个概念，这是校园场景独有的东西。
 */
object TodayTimeline {

    /** 短于这个长度的空档不值得单独占一行 */
    const val MIN_GAP_MIN = 15

    /** 将课表显示分段转为时间轴，避免首页另选一门课或丢失按周设置。 */
    fun courseEntries(blocks: List<ScheduleBlock>, periods: List<Period>): List<TimelineEntry> {
        val visible = mutableListOf<ScheduleBlock>()
        blocks.sortedWith(compareBy({ it.semesterId }, { it.weekIndex }, { it.weekday }, { it.startUnit })).forEach { block ->
            val previous = visible.lastOrNull()
            // 部分重叠选择同一门课后，将相邻片段还原为一行，避免重复课程名。
            if (previous != null && !previous.showPlaceholder && !block.showPlaceholder &&
                previous.displaySession.id == block.displaySession.id && previous.endUnit + 1 == block.startUnit
            ) {
                visible[visible.lastIndex] = previous.copy(endUnit = block.endUnit)
            } else {
                visible += block
            }
        }
        return visible.mapNotNull { block ->
            val session = block.displaySession
            val start = minuteOfDay(periods.firstOrNull { it.indexNo == block.startUnit }?.startText ?: session.startTime)
                ?: return@mapNotNull null
            val end = minuteOfDay(periods.firstOrNull { it.indexNo == block.endUnit }?.endText ?: session.endTime)
                ?: (start + 45)
            if (end <= start) return@mapNotNull null
            val names = if (block.showPlaceholder) block.sessions.map { it.courseName } else emptyList()
            // 课内安排（issue #26）：课程仍是主条目，安排缩成副标题里的一行。
            // 「只看课程」时不显示；「只看安排」时把安排提到副标题最前面。
            val nestedNames = block.visibleNested.map { it.courseName }
            val place = ScheduleText.tidyPlace(session.roomText ?: session.campusText).orEmpty()
            TimelineEntry(
                kind = TimelineKind.COURSE,
                startMin = start,
                endMin = end,
                title = if (block.showPlaceholder) "课程冲突" else session.courseName,
                subtitle = when {
                    block.showPlaceholder -> names.joinToString(" / ")
                    nestedNames.isEmpty() -> place
                    place.isEmpty() -> nestedNames.joinToString(" / ")
                    else -> "$place · ${nestedNames.joinToString(" / ")}"
                },
                colorArgb = if (block.showPlaceholder) null else PlanColor.of(session.color)?.argb,
                conflictCourseNames = names,
                nestedPlanNames = nestedNames,
            )
        }.sortedBy { it.startMin }
    }

    /** 冲突尚未处理时，不将任意一门课描述成正在上的课程。 */
    fun nextCourseHint(courses: List<TimelineEntry>, nowMin: Int): String? {
        courses.firstOrNull { it.covers(nowMin) }?.let { ongoing ->
            if (ongoing.hasUnresolvedConflict) return "当前时段有课程冲突 · 点按课表查看"
            return "正在上《${ongoing.title}》· 还有 ${duration(ongoing.endMin - nowMin)}下课"
        }
        val next = courses.filter { it.startMin > nowMin }.minByOrNull { it.startMin }
        if (next != null) {
            val wait = next.startMin - nowMin
            val gapText = if (wait < 60) "$wait 分钟" else duration(wait)
            return if (next.hasUnresolvedConflict) "下一时段 ${clock(next.startMin)} 有课程冲突 · ${gapText}后"
                else "下一节 ${clock(next.startMin)}《${next.title}》· ${gapText}后"
        }
        return if (allCoursesFinished(courses, nowMin)) "今天的课已上完" else null
    }

    /**
     * 今天的课是不是全部上完了。
     *
     * 首页据此决定要不要在时间轴下面预告明天的第一节课（issue #16）。
     * 一节课都没有的日子不算"上完"——"上完"的前提是有课；没课的日子由首页
     * 直接判 entries 为空来预告明天第一节，两条路径最终都给到同一行样式。
     */
    fun allCoursesFinished(courses: List<TimelineEntry>, nowMin: Int): Boolean =
        courses.isNotEmpty() && nowMin >= courses.maxOf { it.endMin }

    /**
     * 时间轴上该显示哪些条目（**方案 C**）。
     *
     * 规则：
     *  - 空档一律不画（用户反馈"空档 30 分钟 / 可以塞一个番茄"是噪音）；
     *  - **已经结束的课不画**：时间轴的本义是「接下来做什么」。课上完时顶部已提示
     *    「今天的课已上完」，下面却还列着那几节课，逻辑上自相矛盾；
     *  - **正在上的课要留着**：用 `endMin > nowMin` 而不是 `startMin >= nowMin`，
     *    否则正在上的那一节会被一起过滤掉 —— 它恰恰是最该看到的一条。
     *  - 专注记录不受影响：那是"已经发生并且值得回顾"的事，与课程语义不同。
     */
    fun visibleEntries(entries: List<TimelineEntry>, nowMin: Int): List<TimelineEntry> =
        entries.filter { entry ->
            when (entry.kind) {
                TimelineKind.GAP -> false
                TimelineKind.COURSE -> entry.endMin > nowMin
                TimelineKind.FOCUS -> true
            }
        }

    /**
     * 把课程与专注记录合成一根时间轴。
     *
     * - **空档只画在课与课之间**。早八前、末节课后不画空档：
     *   那两段时间由卡片顶部的提示负责——"下一节 10:00《…》· 40 分钟后，够一个番茄"、
     *   "今天的课已上完"。否则一天没课时会画出一条 14 小时的"空档"，纯噪音。
     * - 一节课都没有时不产生空档（这时由界面提示"今天没课"）。
     */
    fun build(
        courses: List<TimelineEntry>,
        focuses: List<TimelineEntry>,
        minGapMin: Int = MIN_GAP_MIN,
    ): List<TimelineEntry> {
        val cs = courses.filter { it.endMin > it.startMin }.sortedBy { it.startMin }
        val fs = focuses.filter { it.endMin > it.startMin }.sortedBy { it.startMin }
        if (cs.isEmpty() && fs.isEmpty()) return emptyList()

        // 相邻两节课之间剩下的时间就是一个可用的专注窗口
        val gaps = ArrayList<TimelineEntry>()
        cs.zipWithNext().forEach { (prev, next) ->
            if (next.startMin - prev.endMin >= minGapMin) {
                gaps += gapEntry(prev.endMin, next.startMin, fs)
            }
        }

        return (cs + gaps + fs).sortedWith(
            compareBy({ it.startMin }, { kindRank(it.kind) }),
        )
    }

    private fun gapEntry(startMin: Int, endMin: Int, focuses: List<TimelineEntry>): TimelineEntry =
        TimelineEntry(
            kind = TimelineKind.GAP,
            startMin = startMin,
            endMin = endMin,
            title = "空档",
            // 只统计"开始于这段空档内"的专注，避免跨段重复计数
            usedSeconds = focuses.filter { it.startMin in startMin until endMin }
                .sumOf { it.minutes * 60 },
        )

    private fun kindRank(kind: TimelineKind): Int = when (kind) {
        TimelineKind.COURSE -> 0
        TimelineKind.GAP -> 1
        TimelineKind.FOCUS -> 2
    }

    /** 480 → "08:00" */
    fun clock(minute: Int): String {
        val m = ((minute % 1440) + 1440) % 1440
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    /** 80 → "1 小时 20 分"；45 → "45 分钟" */
    fun duration(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> "$r 分钟"
            r == 0 -> "$h 小时"
            else -> "$h 小时 $r 分"
        }
    }

    /**
     * 「今天」卡片顶部那行学习摘要；今天没学习时返回 null（整行不画）。
     *
     * 时长 + 次数（A2）。次数是折叠后的"一次学习"数，**不是番茄数**：重构后计时以正计时
     * （无终点）为主，`completed` 基本恒为 false，数出来几乎永远 0。
     * 抽成纯函数是为了能钉住"不再回到番茄口径"的回归。
     */
    fun focusSummaryText(seconds: Int, sessions: Int = 0): String? {
        if (seconds <= 0) return null
        val count = if (sessions > 0) " · $sessions 次" else ""
        return "今日学习 ${FocusStats.humanDuration(seconds)}$count"
    }

    /** "08:00" / "8:00" → 480；解析不了返回 null */
    fun minuteOfDay(text: String?): Int? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].take(2).toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    /** 时间戳 → 当天第几分钟（按本地时区） */
    fun minuteOfEpoch(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val t = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalTime()
        return t.hour * 60 + t.minute
    }
}
