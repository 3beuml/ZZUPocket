package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class FocusAggregatesTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private var nextId = 1L

    private fun focus(
        start: Long,
        seconds: Int,
        tagId: Long? = null,
        tagName: String = "数学",
        isBackfilled: Boolean = false,
    ) = FocusRecord(
        id = nextId++,
        tagId = tagId,
        tagName = tagName,
        phase = Phase.FOCUS,
        startedAt = start,
        endedAt = start + seconds * 1000L,
        actualSeconds = seconds,
        completed = true,
        isBackfilled = isBackfilled,
    )

    private fun rest(start: Long, seconds: Int) = FocusRecord(
        id = nextId++,
        tagId = null,
        tagName = "",
        phase = Phase.SHORT_BREAK,
        startedAt = start,
        endedAt = start + seconds * 1000L,
        actualSeconds = seconds,
        completed = true,
    )

    /** 区间 [from 04:00, to+1 04:00)；按自然日 to 结束日，避免把次日凌晨的窗口带进来。 */
    private fun range(from: LocalDate, to: LocalDate): Pair<Long, Long> =
        FocusStats.dayStart(from, zone) to FocusStats.dayStart(to.plusDays(1), zone)

    @Test
    fun `dailyByTag 按天按科目汇总并忽略休息`() {
        val records = listOf(
            focus(at(2026, 12, 1, 9), 3600, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 1, 11), 1800, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 1, 14), 2400, tagId = 2, tagName = "408"),
            rest(at(2026, 12, 1, 16), 600),
            focus(at(2026, 12, 2, 8), 900, tagId = 2, tagName = "408"),
        )
        val (from1, to1) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3))
        val rows = FocusAggregates.dailyByTag(records, from1, to1, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2)), rows.map { it.day })
        val d1 = rows[0]
        assertEquals(3600 + 1800 + 2400, d1.totalSeconds)
        assertEquals("数学", d1.cells[0].tagName)
        assertEquals(5400, d1.cells[0].totals.seconds)
        assertEquals(2400, d1.cells[1].totals.seconds)
        assertEquals(900, rows[1].totalSeconds)
    }

    @Test
    fun `dailyByTag 跨凌晨四点按天裁剪不重不漏`() {
        // 2026-12-02 02:00–03:00 学 1 小时 → 按 4 点归日属于 12-01
        val records = listOf(focus(at(2026, 12, 2, 2), 3600, tagId = 1, tagName = "英语"))
        val (from2, to2) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2))
        val rows = FocusAggregates.dailyByTag(records, from2, to2, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 1)), rows.map { it.day })
        assertEquals(3600, rows[0].totalSeconds)
    }

    @Test
    fun `dailyByTag 跨凌晨四点记录拆到两天且总和守恒`() {
        // 2026-12-02 03:30 开始，学 90 分钟 → 12-01（4 点前）30 分钟 + 12-02 60 分钟
        val records = listOf(focus(at(2026, 12, 2, 3, 30), 5400, tagId = 1, tagName = "数学"))
        val (from3, to3) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3))
        val rows = FocusAggregates.dailyByTag(records, from3, to3, zone)
        assertEquals(5400, rows.sumOf { it.totalSeconds })
        assertEquals(2, rows.size)
        assertEquals(LocalDate.of(2026, 12, 1), rows[0].day)
        assertEquals(1800, rows[0].totalSeconds)
        assertEquals(LocalDate.of(2026, 12, 2), rows[1].day)
        assertEquals(3600, rows[1].totalSeconds)
    }

    @Test
    fun `periodOverview 日均只按有记录的天数计算`() {
        val records = listOf(
            focus(at(2026, 12, 1, 9), 3600, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 1, 10), 1800, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 3, 9), 1800, tagId = 2, tagName = "408"),
        )
        val (from, to) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7))
        val overview = FocusAggregates.periodOverview(records, from, to, zone)
        assertEquals(7200, overview.seconds)
        assertEquals(2, overview.activeDays)
        // (3600+1800+1800) / 2 个有记录日 = 3600；若按 7 个自然日则是 1028
        assertEquals(3600, overview.averageSeconds)
        assertEquals(2, overview.sessions)
    }

    @Test
    fun `periodOverview 没有记录时日均为零`() {
        val (from, to) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7))
        val overview = FocusAggregates.periodOverview(emptyList(), from, to, zone)
        assertEquals(0, overview.seconds)
        assertEquals(0, overview.activeDays)
        assertEquals(0, overview.averageSeconds)
        assertEquals(0, overview.sessions)
    }

    @Test
    fun `dailySeries 补零并覆盖区间每一天`() {
        val records = listOf(
            focus(at(2026, 12, 1, 9), 1800, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 3, 9), 3600, tagId = 1, tagName = "数学"),
        )
        val (from, to) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 4))
        val series = FocusAggregates.dailySeries(records, from, to, zone)
        assertEquals(
            listOf(1800, 0, 3600, 0),
            series.map { it.seconds },
        )
    }

    @Test
    fun `trendBuckets 短区间按日分桶`() {
        val records = listOf(focus(at(2026, 12, 1, 9), 1800, tagId = 1, tagName = "数学"))
        val (from, to) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3))
        val buckets = FocusAggregates.trendBuckets(records, from, to, zone)
        assertEquals(3, buckets.size)
        assertTrue(buckets.all { it.unit == FocusAggregates.TrendUnit.DAY })
        assertEquals(1800, buckets[0].seconds)
    }

    @Test
    fun `trendBuckets 长区间按月汇总`() {
        val records = listOf(
            focus(at(2026, 12, 1, 9), 1800, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 31, 9), 3600, tagId = 1, tagName = "数学"),
            focus(at(2027, 1, 15, 9), 900, tagId = 2, tagName = "408"),
        )
        val (from, to) = range(LocalDate.of(2026, 11, 1), LocalDate.of(2027, 1, 31))
        val buckets = FocusAggregates.trendBuckets(records, from, to, zone)
        assertEquals(3, buckets.size)
        assertTrue(buckets.all { it.unit == FocusAggregates.TrendUnit.MONTH })
        assertEquals(listOf(0, 5400, 900), buckets.map { it.seconds })
        assertEquals(LocalDate.of(2026, 12, 1), buckets[1].start)
        assertEquals(LocalDate.of(2026, 12, 31), buckets[1].endInclusive)
    }

    @Test
    fun `tagColumns 汇总各科并按总时长排序`() {
        val records = listOf(
            focus(at(2026, 12, 1, 9), 1800, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 1, 11), 600, tagId = 2, tagName = "408"),
            focus(at(2026, 12, 2, 9), 1800, tagId = 1, tagName = "数学"),
        )
        val (from, to) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3))
        val rows = FocusAggregates.dailyByTag(records, from, to, zone)
        val cols = FocusAggregates.tagColumns(rows)
        assertEquals(listOf("数学", "408"), cols.map { it.tagName })
        assertEquals(listOf(3600, 600), cols.map { it.totals.seconds })
    }

    @Test
    fun `补录记录同样计入每日各科`() {
        val records = listOf(
            focus(at(2026, 12, 1, 8), 1500, tagId = 1, tagName = "政治", isBackfilled = true),
        )
        val (from, to) = range(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1))
        val rows = FocusAggregates.dailyByTag(records, from, to, zone)
        assertEquals(1500, rows.single().totalSeconds)
        assertEquals("政治", rows.single().cells.single().tagName)
    }

    @Test
    fun `firstFocusDay 按四点归日取最早记录`() {
        val records = listOf(
            focus(at(2026, 12, 3, 9), 600, tagId = 1, tagName = "数学"),
            focus(at(2026, 12, 2, 2), 600, tagId = 1, tagName = "数学"),
        )
        assertEquals(LocalDate.of(2026, 12, 1), FocusAggregates.firstFocusDay(records, zone))
    }
}
