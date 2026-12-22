package com.zzupocket.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 学习统计的读时聚合层：只从原始 [FocusRecord] 推导，不落库、不改表。
 *
 * 口径与 [FocusStats] 完全一致：凌晨 4 点归日、跨日读时裁剪、补录独立、暂停已扣。
 * 新增的「每日各科」「日均」「柱状图分桶」都走这里，界面不再自己算数。
 */
object FocusAggregates {

    data class DayTotal(val day: LocalDate, val seconds: Int)

    /** 某一天的科目明细：cells 按时长从多到少；totalSeconds = 当天净学习秒数。 */
    data class DailyTagRow(
        val day: LocalDate,
        val cells: List<TagTotal>,
        val totalSeconds: Int,
    )

    data class PeriodOverview(
        val seconds: Int,
        val sessions: Int,
        val activeDays: Int,
        val averageSeconds: Int,
    )

    enum class TrendUnit { DAY, MONTH }

    /** 柱状图的一个桶：按日或按月；[seconds] 是该桶净学习秒数。 */
    data class TrendBucket(
        val start: LocalDate,
        val endInclusive: LocalDate,
        val unit: TrendUnit,
        val seconds: Int,
    )

    /** 该区间内最早一条专注记录的归日日期（按 4 点归日）；没有则 null。 */
    fun firstFocusDay(records: List<FocusRecord>, zone: ZoneId = FocusStats.zone()): LocalDate? =
        records.asSequence()
            .filter { it.phase == Phase.FOCUS && it.endedAt > it.startedAt }
            .map { FocusStats.dayKey(it.startedAt, zone) }
            .minOrNull()

    /** 把记录裁剪到窗口 [fromMs, toMs)。 */
    fun clipToWindow(records: List<FocusRecord>, fromMs: Long, toMs: Long): List<FocusRecord> =
        records.mapNotNull { FocusSegments.clipAcrossDay(it, fromMs, toMs) }

    /** 每天的净学习秒数（只包含有记录的天）。 */
    fun dailyTotals(records: List<FocusRecord>, zone: ZoneId = FocusStats.zone()): Map<LocalDate, Int> =
        FocusStats.secondsByDay(records, zone).filterValues { it > 0 }

    /** 区间内每天一行，没有记录的天补 0；用于柱状图。 */
    fun dailySeries(
        records: List<FocusRecord>,
        fromMs: Long,
        toMs: Long,
        zone: ZoneId = FocusStats.zone(),
    ): List<DayTotal> {
        if (toMs <= fromMs) return emptyList()
        val byDay = dailyTotals(clipToWindow(records, fromMs, toMs), zone)
        val from = FocusStats.dayKey(fromMs, zone)
        val to = FocusStats.dayKey(toMs - 1, zone)
        val out = ArrayList<DayTotal>()
        var day = from
        while (!day.isAfter(to)) {
            out += DayTotal(day, byDay[day] ?: 0)
            day = day.plusDays(1)
        }
        return out
    }

    /**
     * 区间内每天的科目明细（只含有记录的天，按日期升序）。
     *
     * 跨日记录先按窗口裁剪，再按 4 点归日逐天分摊；与 [FocusStats.secondsByDay] 同一套裁剪。
     * 科目聚合沿用 [FocusStats.byTag]：有 tagId 按 tagId、无 tagId 按名字。
     */
    fun dailyByTag(
        records: List<FocusRecord>,
        fromMs: Long,
        toMs: Long,
        zone: ZoneId = FocusStats.zone(),
    ): List<DailyTagRow> {
        val clipped = clipToWindow(records.filter { it.phase == Phase.FOCUS }, fromMs, toMs)
        val byDay = HashMap<LocalDate, MutableList<FocusRecord>>()
        clipped.forEach { r ->
            if (r.endedAt <= r.startedAt) return@forEach
            var day = FocusStats.dayKey(r.startedAt, zone)
            val last = FocusStats.dayKey(maxOf(r.endedAt - 1, r.startedAt), zone)
            while (!day.isAfter(last)) {
                val piece = FocusSegments.clipAcrossDay(
                    r,
                    FocusStats.dayStart(day, zone),
                    FocusStats.dayEnd(day, zone),
                )
                if (piece != null && piece.actualSeconds > 0) {
                    byDay.getOrPut(day) { mutableListOf() } += piece
                }
                day = day.plusDays(1)
            }
        }
        return byDay.entries.sortedBy { it.key }.map { (day, list) ->
            DailyTagRow(
                day = day,
                cells = FocusStats.byTag(list),
                totalSeconds = list.sumOf { it.actualSeconds },
            )
        }
    }

    /** 汇总多天明细里出现过的科目，按总时长从多到少；用于明细表的列。 */
    fun tagColumns(rows: List<DailyTagRow>): List<TagTotal> {
        val sums = LinkedHashMap<String, Long>()
        val names = HashMap<String, String>()
        val ids = HashMap<String, Long?>()
        rows.forEach { row ->
            row.cells.forEach { cell ->
                val key = tagKey(cell)
                sums[key] = (sums[key] ?: 0L) + cell.totals.seconds
                names.putIfAbsent(key, cell.tagName)
                ids.putIfAbsent(key, cell.tagId)
            }
        }
        return sums.entries.sortedByDescending { it.value }.map { (key, seconds) ->
            TagTotal(tagId = ids[key], tagName = names[key].orEmpty(), totals = FocusTotals(seconds = seconds.toInt()))
        }
    }

    fun tagKey(cell: TagTotal): String =
        cell.tagId?.let { "id:$it" } ?: "name:${cell.tagName.trim().ifEmpty { FocusStats.UNTAGGED }}"

    /** 周期概览：净学习、一次学习次数、有记录天数、日均（只按有记录的天数平均）。 */
    fun periodOverview(
        records: List<FocusRecord>,
        fromMs: Long,
        toMs: Long,
        zone: ZoneId = FocusStats.zone(),
    ): PeriodOverview {
        val totals = FocusStats.totalsBetween(records, fromMs, toMs, zone)
        val clipped = clipToWindow(records.filter { it.phase == Phase.FOCUS }, fromMs, toMs)
        val activeDays = dailyTotals(clipped, zone).size
        return PeriodOverview(
            seconds = totals.seconds,
            sessions = totals.sessions,
            activeDays = activeDays,
            averageSeconds = if (activeDays > 0) totals.seconds / activeDays else 0,
        )
    }

    /**
     * 柱状图分桶：区间 ≤ [DAILY_MAX_DAYS] 天按日；更长按月汇总（年 / 全部），避免 365 根柱不可读。
     * 每个桶都包含没有记录的天/月（0 秒），按时间升序。
     */
    fun trendBuckets(
        records: List<FocusRecord>,
        fromMs: Long,
        toMs: Long,
        zone: ZoneId = FocusStats.zone(),
    ): List<TrendBucket> {
        if (toMs <= fromMs) return emptyList()
        val from = FocusStats.dayKey(fromMs, zone)
        val to = FocusStats.dayKey(toMs - 1, zone)
        if (to.isBefore(from)) return emptyList()
        val spanDays = ChronoUnit.DAYS.between(from, to) + 1
        if (spanDays <= DAILY_MAX_DAYS) {
            return dailySeries(records, fromMs, toMs, zone).map {
                TrendBucket(it.day, it.day, TrendUnit.DAY, it.seconds)
            }
        }
        val byDay = dailyTotals(clipToWindow(records, fromMs, toMs), zone)
        val out = ArrayList<TrendBucket>()
        var month = YearMonth.from(from)
        val lastMonth = YearMonth.from(to)
        while (!month.isAfter(lastMonth)) {
            val start = maxOf(month.atDay(1), from)
            val end = minOf(month.atEndOfMonth(), to)
            var seconds = 0
            var d = start
            while (!d.isAfter(end)) {
                seconds += byDay[d] ?: 0
                d = d.plusDays(1)
            }
            out += TrendBucket(start, end, TrendUnit.MONTH, seconds)
            month = month.plusMonths(1)
        }
        return out
    }

    const val DAILY_MAX_DAYS = 62
}
