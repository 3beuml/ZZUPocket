package com.zzupocket.app.ui.focus

import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zzupocket.app.domain.FocusAggregates
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusRecordList
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.TagTotal
import com.zzupocket.app.ui.theme.AppTokens
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** 统计周期：日 / 周 / 月 / 年 / 全部 / 自定义日期范围。 */
enum class StatsPeriod(val label: String) {
    DAY("日"), WEEK("周"), MONTH("月"), YEAR("年"), ALL("全部"), CUSTOM("自定"),
}

/**
 * 统计页的界面状态（周期、锚点、自定义范围、选中的柱子/热力图日、折叠与弹窗开关）。
 *
 * 从 Composable 的十几个 `remember { mutableStateOf(...) }` 收进来，让入口只负责组装；
 * 状态转换（切周期时归一自定范围、前后翻页的步长）也集中在这里，方便单测。
 */
internal class FocusStatsUiState(today: LocalDate) {
    var period by mutableStateOf(StatsPeriod.WEEK)
    var anchor by mutableStateOf(today)
    var customStart by mutableStateOf(today.minusDays(6))
    var customEnd by mutableStateOf(today)
    var showStartPicker by mutableStateOf(false)
    var showEndPicker by mutableStateOf(false)
    var selectedBucketStart by mutableStateOf<LocalDate?>(null)
    var heatDay by mutableStateOf<LocalDate?>(null)
    var showTable by mutableStateOf(false)
    var showExportDialog by mutableStateOf(false)

    fun query(today: LocalDate): FocusStatsQuery = FocusStatsQuery(
        period = period,
        anchor = anchor,
        customStart = customStart,
        customEnd = customEnd,
        today = today,
    )

    /** 切周期；切到「自定」时先把起止归一（防止之前只改了一端）。 */
    fun pickPeriod(picked: StatsPeriod) {
        period = picked
        if (picked == StatsPeriod.CUSTOM) {
            val (s, e) = com.zzupocket.app.domain.FocusRecordList.normalizeRange(customStart, customEnd)
            customStart = s
            customEnd = e
        }
    }

    /** 上一周期 / 下一周期：按当前周期粒度加减；全部/自定不动。 */
    fun shift(delta: Int) {
        anchor = when (period) {
            StatsPeriod.DAY -> anchor.plusDays(delta.toLong())
            StatsPeriod.WEEK -> anchor.plusWeeks(delta.toLong())
            StatsPeriod.MONTH -> anchor.plusMonths(delta.toLong())
            StatsPeriod.YEAR -> anchor.plusYears(delta.toLong())
            StatsPeriod.ALL, StatsPeriod.CUSTOM -> anchor
        }
    }

    /** 选开始日：晚于结束日时把结束日一起挪过去。 */
    fun pickStart(picked: LocalDate) {
        customStart = picked
        if (picked.isAfter(customEnd)) customEnd = picked
        showStartPicker = false
    }

    /** 选结束日：早于开始日时把开始日一起挪过去。 */
    fun pickEnd(picked: LocalDate) {
        customEnd = picked
        if (picked.isBefore(customStart)) customStart = picked
        showEndPicker = false
    }
}

/** 环形图的一个切片：科目名、净秒数、颜色。 */
internal data class SubjectSlice(val name: String, val seconds: Int, val color: Color)

/** 统计页的查询条件：周期 + 锚点 + 自定义范围 + 今天。打包后窗口计算/派生只收这一个对象。 */
internal data class FocusStatsQuery(
    val period: StatsPeriod,
    val anchor: LocalDate,
    val customStart: LocalDate,
    val customEnd: LocalDate,
    val today: LocalDate,
)

/** 统计页的全部派生数据（由 [rememberFocusStatsDerived] 一次算好，卡片只负责渲染）。 */
internal data class FocusStatsDerived(
    val from: Long,
    val to: Long,
    val periodRecords: List<FocusRecord>,
    val secondsByDay: Map<LocalDate, Int>,
    val streak: Int,
    val overview: FocusAggregates.PeriodOverview,
    val slices: List<SubjectSlice>,
    val trendBuckets: List<FocusAggregates.TrendBucket>,
    val dailyRows: List<FocusAggregates.DailyTagRow>,
    val tagColumns: List<TagTotal>,
)

/**
 * 科目聚合后的标签名对齐：有 tagId 按 tagId 取当前名；无 tagId 按名回查标签。
 * 纯函数，方便单测（改名后统计不裂片）。
 */
internal fun resolveSubjectTotals(periodRecords: List<FocusRecord>, tags: List<FocusTag>): List<TagTotal> =
    FocusStats.byTag(periodRecords).map { slice ->
        val id = slice.tagId ?: tags.firstOrNull { it.name == slice.tagName }?.id
        slice.copy(tagId = id, tagName = id?.let { tagId -> tags.firstOrNull { it.id == tagId }?.name } ?: slice.tagName)
    }

/**
 * 环形图切片：前 5 类 + 「其他」；颜色优先用标签自定义色，否则按 id 从兜底色板取。
 */
internal fun buildSubjectSlices(subjectTotals: List<TagTotal>, tags: List<FocusTag>, dark: Boolean): List<SubjectSlice> {
    val tagColorArgb = tags.associate { it.id to it.colorArgb }
    val tagIdByName = tags.associate { it.name to it.id }
    fun colorFor(slice: TagTotal, index: Int): Color {
        val id = slice.tagId ?: tagIdByName[slice.tagName]
        val explicit = id?.let { tagColorArgb[it] } ?: 0
        return if (explicit != 0) Color(explicit) else AppTokens.fallbackSubjectColor(id, index, dark)
    }
    val top = subjectTotals.take(5).mapIndexed { i, s -> SubjectSlice(s.tagName, s.totals.seconds, colorFor(s, i)) }
    if (subjectTotals.size <= 5) return top
    val rest = subjectTotals.drop(5).sumOf { it.totals.seconds }
    return top + SubjectSlice("其他", rest, AppTokens.othersColor(dark))
}

/**
 * 当前周期的起止毫秒 [from, to)。
 *
 * - ALL 从最早记录那天到今天结束，不做 400 天截断；
 * - CUSTOM 由 [FocusRecordList.customRangeWindow] 归一（自动保证开始 ≤ 结束、包含结束日整天）；
 * - 其余按 4 点归日边界展开。
 */
internal fun statsWindow(
    query: FocusStatsQuery,
    records: List<FocusRecord>,
    zone: ZoneId,
): Pair<Long, Long> = with(query) {
    when (period) {
        StatsPeriod.DAY -> FocusStats.dayStart(anchor, zone) to FocusStats.dayEnd(anchor, zone)
        StatsPeriod.WEEK -> {
            val start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            FocusStats.dayStart(start, zone) to FocusStats.dayStart(start.plusDays(7), zone)
        }
        StatsPeriod.MONTH -> {
            val start = FocusStats.monthStart(anchor)
            FocusStats.dayStart(start, zone) to FocusStats.dayStart(start.plusMonths(1), zone)
        }
        StatsPeriod.YEAR -> {
            val start = FocusStats.yearStart(anchor)
            FocusStats.dayStart(start, zone) to FocusStats.dayStart(start.plusYears(1), zone)
        }
        StatsPeriod.ALL -> {
            val first = FocusAggregates.firstFocusDay(records, zone) ?: today
            FocusStats.dayStart(first, zone) to FocusStats.dayEnd(today, zone)
        }
        StatsPeriod.CUSTOM -> FocusRecordList.customRangeWindow(customStart, customEnd, zone)
    }
}

/** 导出范围（D20：全量，可选用周/月） */
enum class ExportScope(val label: String) {
    ALL("全部"), MONTH("本月"), WEEK("本周"),
}
