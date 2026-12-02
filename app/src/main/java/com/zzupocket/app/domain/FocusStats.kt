package com.zzupocket.app.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** 用于统计的专注记录（与数据库实体解耦，方便单测） */
data class FocusRecord(
    val id: Long,
    val tagId: Long?,
    val tagName: String,
    val phase: Phase,
    val startedAt: Long,
    val endedAt: Long,
    val actualSeconds: Int,
    val completed: Boolean,
    val contextRef: String = "",
    val note: String = "",
    /** 是否手动补录（D7 折叠排除规则的依据）；2b 前的旧行无标记，视为真实记录 */
    val isBackfilled: Boolean = false,
    /** 地点大类标签（D10：默认六类+自定义大类）；空 = 未记录 */
    val placeKind: String = "",
    /** 具体位置自由文本（如"北1 101"），只做副标题与记忆 */
    val placeDetail: String = "",
    /** 计划秒数（CSV/详情用；记录模式 = 0） */
    val plannedSeconds: Int = 0,
    /** 累计暂停毫秒（记录详情"含暂停 X 分"/CSV 用；旧行为 0） */
    val pausedTotalMs: Long = 0L,
    /**
     * 这一天里是第几个完成的专注段（第 1 个 = 1，仅 FOCUS 有意义）。
     *
     * 由仓储在落库时算好；读侧目前不消费它，但撤销恢复要原样写回，
     * 所以它是领域模型的一部分（而不是只留在 Room 实体里）。
     */
    val sequenceInDay: Int = 0,
)

/**
 * 一组时长 + 次数。
 *
 * 两个口径刻意分开：
 *  - [seconds] 累加**所有**学习段的实际秒数（包括中途放弃的）—— 用户确实坐在那里学了那么久；
 *  - [sessions] 数的是**"一次学习"**（A2）：按 D7 折叠后的链数，与 `completed` 无关。
 *    正计时下 `completed` 几乎恒为 false，拿它数次数会永远接近 0（旧口径"完整走完的番茄"已废）。
 *    同一天内首尾相接（间隙 ≤ 2 分钟）的段算一次——换科目分出来的几段是一次学习；
 *    补录每条各算一次，不与相邻段合并（它本来就不参与折叠）。
 */
data class FocusTotals(val seconds: Int = 0, val sessions: Int = 0) {

    val minutes: Int get() = seconds / 60

    operator fun plus(other: FocusTotals) =
        FocusTotals(seconds + other.seconds, sessions + other.sessions)

    companion object {
        val ZERO = FocusTotals()
    }
}

data class TagTotal(
    val tagId: Long?,
    val tagName: String,
    val totals: FocusTotals,
)

data class FocusSummary(
    val today: FocusTotals = FocusTotals.ZERO,
    val week: FocusTotals = FocusTotals.ZERO,
    val month: FocusTotals = FocusTotals.ZERO,
    val year: FocusTotals = FocusTotals.ZERO,
    val allTime: FocusTotals = FocusTotals.ZERO,
    val perTag: List<TagTotal> = emptyList(),
)

/**
 * 学习记录统计。全是纯函数，不碰数据库也不碰 Android —— 可以直接单测。
 */
object FocusStats {

    /**
     * 一天的起点是**凌晨 4 点**。
     *
     * 学到凌晨 1 点属于"前一天晚上"，不该算进第二天。
     * 4 点这个界和热力图、场次序号是同一个口径。
     */
    const val DAY_START_HOUR = 4

    fun zone(): ZoneId = ZoneId.systemDefault()

    /** 某一时刻属于哪一天（按 4 点分界） */
    fun dayKey(epochMs: Long, zone: ZoneId = zone()): LocalDate {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
        return if (zdt.hour < DAY_START_HOUR) zdt.toLocalDate().minusDays(1) else zdt.toLocalDate()
    }

    /** 某一天（按 4 点分界）的起始毫秒 */
    fun dayStart(day: LocalDate, zone: ZoneId = zone()): Long =
        day.atTime(DAY_START_HOUR, 0).atZone(zone).toInstant().toEpochMilli()

    fun dayEnd(day: LocalDate, zone: ZoneId = zone()): Long = dayStart(day.plusDays(1), zone)

    /** 周一为一周的开始 */
    fun weekStart(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun monthStart(day: LocalDate): LocalDate = day.withDayOfMonth(1)

    fun yearStart(day: LocalDate): LocalDate = day.withDayOfYear(1)

    fun inRange(records: List<FocusRecord>, fromMs: Long, toMs: Long): List<FocusRecord> =
        records.filter { it.startedAt >= fromMs && it.startedAt < toMs }

    /** 专注段才算；休息不计入任何统计 */
    fun focusRecords(records: List<FocusRecord>): List<FocusRecord> =
        records.filter { it.phase == Phase.FOCUS }

    /**
     * 时长 = 学习段实际秒数之和；次数 = 折叠后的"一次学习"链数（见 [FocusTotals]）。
     * 链的"同一天"按 [zone] 的 4 点分界判，与归日口径一致。
     */
    fun totals(records: List<FocusRecord>, zone: ZoneId = zone()): FocusTotals {
        val focus = focusRecords(records)
        val seconds = focus.sumOf { it.actualSeconds.coerceAtLeast(0) }
        val sessions = FocusSegments.groupAdjacent(focus, { it.isBackfilled }, zone = zone).size
        return FocusTotals(seconds, sessions)
    }

    /** 区间汇总：读时裁剪（5.4.3）——跨 4 点的记录按占比拆到各窗口，归日不再偏一天 */
    fun totalsBetween(
        records: List<FocusRecord>,
        fromMs: Long,
        toMs: Long,
        zone: ZoneId = zone(),
    ): FocusTotals =
        totals(records.mapNotNull { FocusSegments.clipAcrossDay(it, fromMs, toMs) }, zone)

    /**
     * 按科目汇总，时长从多到少；无标签的按名字归"未分类"。
     *
     * 聚合键：**有 tagId 按 tagId**（科目改名后同一科目仍归并，避免裂片；
     * 显示名取组内第一条，界面可用标签表映射成当前名），无 tagId
     * （课表直开、未建标签）按名字聚合。
     */
    fun byTag(records: List<FocusRecord>): List<TagTotal> =
        focusRecords(records)
            .groupBy { r -> r.tagId?.let { "id:$it" } ?: "name:${r.tagName.trim().ifEmpty { UNTAGGED }}" }
            .map { (_, group) ->
                TagTotal(
                    tagId = group.first().tagId,
                    tagName = group.first().tagName.trim().ifEmpty { UNTAGGED },
                    totals = totals(group),
                )
            }
            .filter { it.totals.seconds > 0 || it.totals.sessions > 0 }
            .sortedWith(compareByDescending<TagTotal> { it.totals.seconds }.thenBy { it.tagName })

    /** 按地点大类汇总（D10）；未记录（空串）归 [PLACE_UNRECORDED]，时长从多到少 */
    fun byPlace(records: List<FocusRecord>): List<TagTotal> =
        focusRecords(records)
            .groupBy { it.placeKind.trim().ifEmpty { PLACE_UNRECORDED } }
            .map { (kind, group) -> TagTotal(tagId = null, tagName = kind, totals = totals(group)) }
            .filter { it.totals.seconds > 0 || it.totals.sessions > 0 }
            .sortedWith(compareByDescending<TagTotal> { it.totals.seconds }.thenBy { it.tagName })

    /**
     * 按时段汇总（待定项 3 的五桶）：凌晨(0–4)/早上(4–8)/上午(8–12)/下午(12–17)/晚上(17–24)。
     * 整条记录按**开始时刻**的时段归桶——记录段通常远短于桶宽，不做跨桶占比拆分。
     * 只输出非空桶，按时段先后排列。
     */
    fun byTimeOfDay(records: List<FocusRecord>, zone: ZoneId = zone()): List<TagTotal> {
        val order = listOf("凌晨", "早上", "上午", "下午", "晚上")
        fun bucketOf(epochMs: Long): String = when (Instant.ofEpochMilli(epochMs).atZone(zone).hour) {
            in 0..3 -> "凌晨"
            in 4..7 -> "早上"
            in 8..11 -> "上午"
            in 12..16 -> "下午"
            else -> "晚上"
        }
        return focusRecords(records)
            .groupBy { bucketOf(it.startedAt) }
            .map { (bucket, group) -> TagTotal(tagId = null, tagName = bucket, totals = totals(group, zone)) }
            .filter { it.totals.seconds > 0 || it.totals.sessions > 0 }
            .sortedBy { order.indexOf(it.tagName) }
    }

    const val UNTAGGED = "未分类"
    const val PLACE_UNRECORDED = "未记录"

    /** 每天的专注秒数（key 是按 4 点分界的那一天）；跨天记录逐天读时裁剪、占比摊派 */
    fun secondsByDay(
        records: List<FocusRecord>,
        zone: ZoneId = zone(),
    ): Map<LocalDate, Int> {
        val out = HashMap<LocalDate, Int>()
        focusRecords(records).forEach { r ->
            if (r.endedAt <= r.startedAt) return@forEach
            var day = dayKey(r.startedAt, zone)
            val last = dayKey(maxOf(r.endedAt - 1, r.startedAt), zone)
            while (!day.isAfter(last)) {
                val clipped = FocusSegments.clipAcrossDay(r, dayStart(day, zone), dayEnd(day, zone))
                if (clipped != null && clipped.actualSeconds > 0) {
                    out[day] = (out[day] ?: 0) + clipped.actualSeconds
                }
                day = day.plusDays(1)
            }
        }
        return out
    }

    /**
     * 热力图强度分档：0 / 不到 30 分钟 / 30–60 / 60–120 / 2 小时以上。
     * 返回 0..4，0 表示当天没有记录。
     */
    fun heatTier(seconds: Int): Int = when {
        seconds <= 0 -> 0
        seconds < 30 * 60 -> 1
        seconds < 60 * 60 -> 2
        seconds < 120 * 60 -> 3
        else -> 4
    }

    fun summarize(
        records: List<FocusRecord>,
        now: Long,
        zone: ZoneId = zone(),
    ): FocusSummary {
        val today = dayKey(now, zone)
        return FocusSummary(
            today = totalsBetween(records, dayStart(today, zone), dayEnd(today, zone), zone),
            week = totalsBetween(records, dayStart(weekStart(today), zone), dayEnd(today, zone), zone),
            month = totalsBetween(records, dayStart(monthStart(today), zone), dayEnd(today, zone), zone),
            year = totalsBetween(records, dayStart(yearStart(today), zone), dayEnd(today, zone), zone),
            allTime = totals(records, zone),
            perTag = byTag(records),
        )
    }

    /** 人类可读的时长："1 小时 20 分" / "25 分钟" / "—" */
    fun humanDuration(seconds: Int): String {
        if (seconds <= 0) return "—"
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        return when {
            h > 0 && m > 0 -> "$h 小时 $m 分"
            h > 0 -> "$h 小时"
            m > 0 -> "$m 分钟"
            else -> "不到 1 分钟"
        }
    }
}
