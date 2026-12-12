package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FocusStatsTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private var nextId = 1L

    private fun focus(
        seconds: Int,
        completed: Boolean = true,
        tagId: Long? = null,
        tagName: String = "",
        startedAt: Long = at(2025, 3, 10, 20),
    ) = FocusRecord(
        id = nextId++,
        tagId = tagId,
        tagName = tagName,
        phase = Phase.FOCUS,
        startedAt = startedAt,
        endedAt = startedAt + seconds * 1000L,
        actualSeconds = seconds,
        completed = completed,
    )

    private fun breakRecord(seconds: Int, startedAt: Long = at(2025, 3, 10, 20)) = FocusRecord(
        id = nextId++,
        tagId = null,
        tagName = "",
        phase = Phase.SHORT_BREAK,
        startedAt = startedAt,
        endedAt = startedAt + seconds * 1000L,
        actualSeconds = seconds,
        completed = true,
    )

    // ── 一天从凌晨 4 点算起 ──────────────────────────────────────────────

    @Test
    fun `凌晨 4 点之前算前一天`() {
        assertEquals(
            LocalDate.of(2025, 3, 10),
            FocusStats.dayKey(at(2025, 3, 11, 1, 30), zone),
        )
    }

    @Test
    fun `凌晨 4 点整开始算新的一天`() {
        assertEquals(
            LocalDate.of(2025, 3, 11),
            FocusStats.dayKey(at(2025, 3, 11, 4, 0), zone),
        )
        assertEquals(
            LocalDate.of(2025, 3, 10),
            FocusStats.dayKey(at(2025, 3, 11, 3, 59), zone),
        )
    }

    @Test
    fun `一天的起点是 4 点`() {
        val start = FocusStats.dayStart(LocalDate.of(2025, 3, 10), zone)
        assertEquals(at(2025, 3, 10, 4), start)
        assertEquals(at(2025, 3, 11, 4), FocusStats.dayEnd(LocalDate.of(2025, 3, 10), zone))
    }

    // ── 汇总口径（A2：次数 = 折叠后的"一次学习"，与 completed 无关） ────────

    @Test
    fun `次数不看 completed 正计时没走完的段也各算一次`() {
        val records = listOf(
            focus(seconds = 25 * 60, completed = false),
            focus(seconds = 10 * 60, completed = false, startedAt = at(2025, 3, 10, 21)),
            focus(seconds = 25 * 60, completed = false, startedAt = at(2025, 3, 10, 22)),
        )
        val totals = FocusStats.totals(records, zone)
        assertEquals(60 * 60, totals.seconds)
        assertEquals(3, totals.sessions)
    }

    @Test
    fun `换科目分出的相邻段算一次学习间隙超两分钟才算下一次`() {
        val t0 = at(2025, 3, 10, 20)
        val records = listOf(
            focus(seconds = 40 * 60, startedAt = t0),                     // 20:00–20:40
            focus(seconds = 30 * 60, startedAt = t0 + 40 * 60_000L),      // 20:40–21:10 零间隙（换科目）
            focus(seconds = 30 * 60, startedAt = t0 + 72 * 60_000L),     // 21:12–21:42 间隙 2 分钟（边界内）
            focus(seconds = 20 * 60, startedAt = t0 + 145 * 60_000L),    // 22:25–22:45 间隙 43 分钟
        )
        val totals = FocusStats.totals(records.shuffled(java.util.Random(7)), zone)
        assertEquals(2 * 3600, totals.seconds)
        assertEquals(2, totals.sessions)
    }

    @Test
    fun `补录每条各算一次且不与相邻段合并`() {
        val t0 = at(2025, 3, 10, 20)
        val records = listOf(
            focus(seconds = 30 * 60, startedAt = t0),                                          // 20:00–20:30
            focus(seconds = 30 * 60, startedAt = t0 + 30 * 60_000L).copy(isBackfilled = true), // 20:30–21:00 补录
            focus(seconds = 30 * 60, startedAt = t0 + 60 * 60_000L),                           // 21:00–21:30
        )
        assertEquals(3, FocusStats.totals(records, zone).sessions)
    }

    @Test
    fun `跨凌晨四点的相邻段分属两天各算一次`() {
        val t0 = at(2025, 3, 10, 3, 50)                       // 3:50 属于 3 月 9 日
        val a = focus(seconds = 10 * 60, startedAt = t0)      // 3:50–4:00
        val b = focus(seconds = 10 * 60, startedAt = t0 + 10 * 60_000L) // 4:00–4:10 属于 3 月 10 日
        assertEquals(2, FocusStats.totals(listOf(a, b), zone).sessions)
    }

    @Test
    fun `进行中的未封口记录算一次`() {
        val running = focus(seconds = 0).copy(endedAt = 0L, actualSeconds = 600)
        val totals = FocusStats.totals(listOf(running), zone)
        assertEquals(600, totals.seconds)
        assertEquals(1, totals.sessions)
    }

    @Test
    fun `没有学习段时次数为零`() {
        assertEquals(0, FocusStats.totals(emptyList(), zone).sessions)
        assertEquals(0, FocusStats.totals(listOf(breakRecord(seconds = 300)), zone).sessions)
    }

    @Test
    fun `休息不计入统计`() {
        val records = listOf(focus(seconds = 60), breakRecord(seconds = 300))
        val totals = FocusStats.totals(records)
        assertEquals(60, totals.seconds)
        assertEquals(1, totals.sessions)
    }

    @Test
    fun `按标签汇总按时长降序`() {
        val records = listOf(
            focus(seconds = 600, tagId = 1, tagName = "高数"),
            focus(seconds = 1800, tagId = 2, tagName = "英语"),
            focus(seconds = 300, tagId = 2, tagName = "英语"),
            focus(seconds = 120),
        )
        val byTag = FocusStats.byTag(records)
        assertEquals(listOf("英语", "高数", FocusStats.UNTAGGED), byTag.map { it.tagName })
        assertEquals(2100, byTag[0].totals.seconds)
        assertNull(byTag[2].tagId)
    }

    // ── 热力图分档 ──────────────────────────────────────────────────────

    @Test
    fun `热力图五档边界`() {
        assertEquals(0, FocusStats.heatTier(0))
        assertEquals(1, FocusStats.heatTier(29 * 60 + 59))
        assertEquals(2, FocusStats.heatTier(30 * 60))
        assertEquals(2, FocusStats.heatTier(59 * 60 + 59))
        assertEquals(3, FocusStats.heatTier(60 * 60))
        assertEquals(3, FocusStats.heatTier(119 * 60 + 59))
        assertEquals(4, FocusStats.heatTier(120 * 60))
        assertEquals(4, FocusStats.heatTier(600 * 60))
    }

    // ── 区间汇总 ────────────────────────────────────────────────────────

    @Test
    fun `今天只算今天那一份`() {
        val records = listOf(
            focus(seconds = 600, startedAt = at(2025, 3, 10, 20)),
            focus(seconds = 900, startedAt = at(2025, 3, 9, 20)),
            focus(seconds = 300, startedAt = at(2025, 3, 10, 2)), // 凌晨 2 点 → 属于 3 月 9 日
        )
        val summary = FocusStats.summarize(records, now = at(2025, 3, 10, 22), zone = zone)
        assertEquals(600, summary.today.seconds)
        assertEquals(1800, summary.allTime.seconds)
    }

    @Test
    fun `周汇总从周一算起`() {
        // 2025-03-10 是周一
        val records = listOf(
            focus(seconds = 600, startedAt = at(2025, 3, 10, 9)),
            focus(seconds = 900, startedAt = at(2025, 3, 16, 22)), // 周日，仍属本周
            focus(seconds = 1200, startedAt = at(2025, 3, 17, 9)), // 下周一
        )
        val summary = FocusStats.summarize(records, now = at(2025, 3, 16, 23), zone = zone)
        assertEquals(1500, summary.week.seconds)
        assertEquals(1500, summary.month.seconds)
        assertEquals(2700, summary.allTime.seconds)
    }

    @Test
    fun `跨年记录不会被算进今年`() {
        val records = listOf(
            focus(seconds = 600, startedAt = at(2024, 12, 31, 20)),
            focus(seconds = 900, startedAt = at(2025, 1, 1, 20)),
        )
        val summary = FocusStats.summarize(records, now = at(2025, 6, 1, 12), zone = zone)
        assertEquals(900, summary.year.seconds)
        assertEquals(1500, summary.allTime.seconds)
    }

    @Test
    fun `每天的秒数按凌晨四点归并`() {
        val records = listOf(
            focus(seconds = 600, startedAt = at(2025, 3, 10, 20)),
            focus(seconds = 300, startedAt = at(2025, 3, 11, 1)), // 仍算 3 月 10 日
        )
        val byDay = FocusStats.secondsByDay(records, zone)
        assertEquals(900, byDay[LocalDate.of(2025, 3, 10)])
        assertEquals(null, byDay[LocalDate.of(2025, 3, 11)])
    }

    @Test
    fun `时长文案`() {
        assertEquals("—", FocusStats.humanDuration(0))
        assertEquals("不到 1 分钟", FocusStats.humanDuration(30))
        assertEquals("25 分钟", FocusStats.humanDuration(25 * 60))
        assertEquals("1 小时", FocusStats.humanDuration(3600))
        assertEquals("1 小时 20 分", FocusStats.humanDuration(80 * 60))
    }

    // ── 批次 3：科目聚合 B4 / 地点 / 时段 / 裁剪归日 ─────────────────────

    @Test
    fun `科目聚合有 tagId 按 tagId 合并改名不裂片`() {
        val records = listOf(
            focus(seconds = 600, tagId = 5, tagName = "高数"),
            focus(seconds = 1200, tagId = 5, tagName = "高等数学"),
            focus(seconds = 300, tagName = "英语"),
        )
        val byTag = FocusStats.byTag(records)
        assertEquals(2, byTag.size)
        assertEquals(1800, byTag[0].totals.seconds)
        assertEquals("高数", byTag[0].tagName) // 显示名取组内第一条，界面再映射当前名
    }

    @Test
    fun `按地点大类汇总未记录单列休息不计入`() {
        val records = listOf(
            focus(seconds = 600, startedAt = at(2025, 3, 10, 20)),
            breakRecord(seconds = 300, startedAt = at(2025, 3, 10, 21)),
            focus(seconds = 1200, startedAt = at(2025, 3, 10, 22)),
        ).mapIndexed { i, r -> r.copy(placeKind = if (i == 0) "图书馆" else "") }
        val byPlace = FocusStats.byPlace(records)
        assertEquals(listOf("未记录", "图书馆"), byPlace.map { it.tagName })
        assertEquals(1200, byPlace[0].totals.seconds)
        assertEquals(600, byPlace[1].totals.seconds)
    }

    @Test
    fun `时段五桶按开始时刻归桶`() {
        val records = listOf(
            focus(seconds = 600, startedAt = at(2025, 3, 10, 9)), // 上午
            focus(seconds = 300, startedAt = at(2025, 3, 10, 14)), // 下午
            focus(seconds = 120, startedAt = at(2025, 3, 11, 1)), // 凌晨
        )
        val byTime = FocusStats.byTimeOfDay(records, zone)
        assertEquals(listOf("凌晨", "上午", "下午"), byTime.map { it.tagName })
        assertEquals(120, byTime[0].totals.seconds)
    }

    @Test
    fun `跨四点记录按占比拆进两天`() {
        // 23:00 → 次日 08:00（9 小时），actual 5h：4 点前占 5/9，4 点后占 4/9
        val r = FocusRecord(
            id = 99, tagId = null, tagName = "", phase = Phase.FOCUS,
            startedAt = at(2025, 3, 10, 23), endedAt = at(2025, 3, 11, 8),
            actualSeconds = 18000, completed = false,
        )
        val byDay = FocusStats.secondsByDay(listOf(r), zone)
        assertEquals(10000, byDay[LocalDate.of(2025, 3, 10)])
        assertEquals(8000, byDay[LocalDate.of(2025, 3, 11)])
    }

    @Test
    fun `跨四点奇数秒记录的逐日与区间汇总保持一致`() {
        val r = focus(seconds = 3599, startedAt = at(2026, 11, 28, 3, 30))
            .copy(endedAt = at(2026, 11, 28, 4, 30))
        val records = listOf(r)
        val byDay = FocusStats.secondsByDay(records, zone)
        assertEquals(
            mapOf(LocalDate.of(2026, 11, 27) to 1800, LocalDate.of(2026, 11, 28) to 1799),
            byDay,
        )
        assertEquals(FocusStats.totals(records, zone).seconds, byDay.values.sum())
        byDay.forEach { (day, seconds) ->
            val totals = FocusStats.totalsBetween(
                records, FocusStats.dayStart(day, zone), FocusStats.dayEnd(day, zone), zone,
            )
            assertEquals(seconds, totals.seconds)
        }
    }

    @Test
    fun `区间汇总对跨四点记录只算窗口内的占比`() {
        val r = FocusRecord(
            id = 98, tagId = null, tagName = "", phase = Phase.FOCUS,
            startedAt = at(2025, 3, 10, 23), endedAt = at(2025, 3, 11, 8),
            actualSeconds = 18000, completed = false,
        )
        val totals = FocusStats.totalsBetween(
            listOf(r),
            FocusStats.dayStart(LocalDate.of(2025, 3, 11), zone),
            FocusStats.dayEnd(LocalDate.of(2025, 3, 11), zone),
        )
        assertEquals(8000, totals.seconds)
    }
}
