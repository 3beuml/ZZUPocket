package com.zzupocket.app.domain

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * 图书馆「在馆习惯」的纯聚合（不碰 Android / 数据库，可直接单测）。
 *
 * 口径与在馆时长热力图一致：只统计**签到且签离**的座位记录（[LibRecordStats.presenceMinutes] 非 null）；
 * 未签到、未签离、违约、空间预约都不计入。每条有效记录算「一次在馆」，归桶规则：
 *  - 时段：按**签到时刻**归到四段（凌晨 0–6 / 早上 6–12 / 下午 12–18 / 晚上 18–24）；
 *  - 星期：按**签到日期**是周几（周一在前）；
 *  - 区域：按原始 `nameMerge` 聚合（不含座位号），TOP 5 + 「其他」。
 * 统计范围是传入的全部记录（当前即已拉全的历史）。
 */
object LibVisitInsights {

    /** 一天里的四个时段，按一天的自然顺序（凌晨 → 早上 → 下午 → 晚上）。 */
    enum class TimeSlot(val label: String, val range: String, val startHour: Int, val endHour: Int) {
        EARLY("凌晨", "0–6 点", 0, 6),
        MORNING("早上", "6–12 点", 6, 12),
        AFTERNOON("下午", "12–18 点", 12, 18),
        EVENING("晚上", "18–24 点", 18, 24),
    }

    /** 一个聚合切片：名称、在馆分钟合计、在馆次数。 */
    data class Slice(val name: String, val minutes: Int, val visits: Int)

    /** 星期柱：星期几（周一..周日）、合计分钟、次数。 */
    data class WeekdayBar(val day: DayOfWeek, val label: String, val minutes: Int, val visits: Int)

    /** 一次聚合的全部结果。 */
    data class Insights(
        val totalMinutes: Int,
        val totalVisits: Int,
        val timeSlots: List<Slice>,
        val weekdays: List<WeekdayBar>,
        val venues: List<Slice>,
    ) {
        val isEmpty: Boolean get() = totalVisits == 0
    }

    /** 签到时刻所在的小时 → 时段。24 点不存在，0..5 → EARLY，6..11 → MORNING，12..17 → AFTERNOON，其余 → EVENING。 */
    fun slotOf(hour: Int): TimeSlot = when {
        hour < 6 -> TimeSlot.EARLY
        hour < 12 -> TimeSlot.MORNING
        hour < 18 -> TimeSlot.AFTERNOON
        else -> TimeSlot.EVENING
    }

    /** 把一条有效记录拆成 (签到时刻, 在馆分钟)；无效返回 null。 */
    private fun valid(record: LibRecord): Pair<LocalDateTime, Int>? {
        val minutes = LibRecordStats.presenceMinutes(record) ?: return null
        val signIn = LibRecordStats.signInAt(record) ?: return null
        return signIn to minutes
    }

    /** 时段分布：四段固定顺序；时长为 0 的段不返回（图例也不列）。 */
    fun byTimeSlot(records: List<LibRecord>): List<Slice> {
        val minutes = LinkedHashMap<TimeSlot, Int>()
        val visits = LinkedHashMap<TimeSlot, Int>()
        records.forEach { r ->
            val (signIn, mins) = valid(r) ?: return@forEach
            val slot = slotOf(signIn.hour)
            minutes[slot] = (minutes[slot] ?: 0) + mins
            visits[slot] = (visits[slot] ?: 0) + 1
        }
        return TimeSlot.entries.mapNotNull { slot ->
            val m = minutes[slot] ?: 0
            if (m <= 0) null else Slice(slot.label, m, visits[slot] ?: 0)
        }
    }

    /** 星期分布：周一..周日固定 7 根柱（没有记录的星期为 0）。 */
    fun byWeekday(records: List<LibRecord>): List<WeekdayBar> {
        val minutes = IntArray(7)
        val visits = IntArray(7)
        records.forEach { r ->
            val (signIn, mins) = valid(r) ?: return@forEach
            val idx = signIn.dayOfWeek.value - 1
            minutes[idx] += mins
            visits[idx] += 1
        }
        return DayOfWeek.entries.map { day ->
            val idx = day.value - 1
            WeekdayBar(
                day = day,
                label = day.getDisplayName(TextStyle.SHORT, Locale.CHINA),
                minutes = minutes[idx],
                visits = visits[idx],
            )
        }
    }

    /** 常去区域：按 `venue` 聚合，按时长从多到少排序；超过 [topN] 的合并为「其他」。 */
    fun byVenue(records: List<LibRecord>, topN: Int = 5): List<Slice> {
        val minutes = LinkedHashMap<String, Int>()
        val visits = LinkedHashMap<String, Int>()
        records.forEach { r ->
            val (_, mins) = valid(r) ?: return@forEach
            val venue = r.venue.trim().ifEmpty { UNKNOWN_VENUE }
            minutes[venue] = (minutes[venue] ?: 0) + mins
            visits[venue] = (visits[venue] ?: 0) + 1
        }
        val sorted = minutes.keys
            .sortedWith(compareByDescending<String> { minutes[it] }.thenByDescending { visits[it] }.thenBy { it })
            .map { Slice(it, minutes[it] ?: 0, visits[it] ?: 0) }
        if (sorted.size <= topN) return sorted
        val top = sorted.take(topN)
        val rest = sorted.drop(topN)
        return top + Slice(
            name = "其他",
            minutes = rest.sumOf { it.minutes },
            visits = rest.sumOf { it.visits },
        )
    }

    /** 一次算出全部结果。 */
    fun build(records: List<LibRecord>): Insights {
        val totalMinutes = records.sumOf { LibRecordStats.presenceMinutes(it) ?: 0 }
        val totalVisits = records.count { LibRecordStats.presenceMinutes(it) != null && LibRecordStats.signInAt(it) != null }
        return Insights(
            totalMinutes = totalMinutes,
            totalVisits = totalVisits,
            timeSlots = byTimeSlot(records),
            weekdays = byWeekday(records),
            venues = byVenue(records),
        )
    }

    const val UNKNOWN_VENUE = "未知区域"
}
