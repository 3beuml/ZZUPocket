package com.zzupocket.app.ui.focus

import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.Phase
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 统计页拆出来的纯逻辑：周期窗口、状态转换、科目切片。 */
class FocusStatsModelTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 23)

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun query(period: StatsPeriod, anchor: LocalDate = today, cs: LocalDate = today.minusDays(6), ce: LocalDate = today) =
        FocusStatsQuery(period, anchor, cs, ce, today)

    private fun focus(start: Long, seconds: Int = 600) = FocusRecord(
        id = 1, tagId = null, tagName = "数学", phase = Phase.FOCUS,
        startedAt = start, endedAt = start + seconds * 1000L, actualSeconds = seconds, completed = false,
    )

    @Test
    fun `日周期窗口是当天四点起止`() {
        val (from, to) = statsWindow(query(StatsPeriod.DAY, anchor = LocalDate.of(2026, 12, 22)), emptyList(), zone)
        assertEquals(at(2026, 12, 22, 4), from)
        assertEquals(at(2026, 12, 23, 4), to)
    }

    @Test
    fun `周周期从周一四点开始`() {
        // 2026-12-23 是周三 → 周一 12-21
        val (from, to) = statsWindow(query(StatsPeriod.WEEK), emptyList(), zone)
        assertEquals(at(2026, 12, 21, 4), from)
        assertEquals(at(2026, 12, 28, 4), to)
    }

    @Test
    fun `月周期与年周期按自然边界`() {
        val (mFrom, mTo) = statsWindow(query(StatsPeriod.MONTH), emptyList(), zone)
        assertEquals(at(2026, 12, 1, 4), mFrom)
        assertEquals(at(2027, 1, 1, 4), mTo)
        val (yFrom, yTo) = statsWindow(query(StatsPeriod.YEAR), emptyList(), zone)
        assertEquals(at(2026, 1, 1, 4), yFrom)
        assertEquals(at(2027, 1, 1, 4), yTo)
    }

    @Test
    fun `全部周期从最早记录那天到今天结束`() {
        val records = listOf(focus(at(2026, 11, 5, 9)), focus(at(2026, 12, 20, 9)))
        val (from, to) = statsWindow(query(StatsPeriod.ALL), records, zone)
        assertEquals(at(2026, 11, 5, 4), from)
        assertEquals(at(2026, 12, 24, 4), to)
    }

    @Test
    fun `全部周期没有记录时窗口是今天`() {
        val (from, to) = statsWindow(query(StatsPeriod.ALL), emptyList(), zone)
        assertEquals(at(2026, 12, 23, 4), from)
        assertEquals(at(2026, 12, 24, 4), to)
    }

    @Test
    fun `自定周期包含结束日整天且自动归一倒序输入`() {
        val (from, to) = statsWindow(query(StatsPeriod.CUSTOM, cs = LocalDate.of(2026, 12, 22), ce = LocalDate.of(2026, 12, 16)), emptyList(), zone)
        assertEquals(at(2026, 12, 16, 4), from)
        assertEquals(at(2026, 12, 23, 4), to)
    }

    @Test
    fun `切周期到自定时把倒序的起止归一`() {
        val s = FocusStatsUiState(today)
        s.customStart = LocalDate.of(2026, 12, 22)
        s.customEnd = LocalDate.of(2026, 12, 16)
        s.pickPeriod(StatsPeriod.CUSTOM)
        assertEquals(LocalDate.of(2026, 12, 16), s.customStart)
        assertEquals(LocalDate.of(2026, 12, 22), s.customEnd)
        assertEquals(StatsPeriod.CUSTOM, s.period)
    }

    @Test
    fun `前后翻页按周期粒度`() {
        val s = FocusStatsUiState(today)
        s.pickPeriod(StatsPeriod.DAY)
        s.shift(-1)
        assertEquals(today.minusDays(1), s.anchor)
        s.pickPeriod(StatsPeriod.WEEK)
        s.shift(-1)
        assertEquals(today.minusDays(1).minusWeeks(1), s.anchor)
        s.pickPeriod(StatsPeriod.MONTH)
        s.shift(1)
        assertEquals(today.minusDays(1).minusWeeks(1).plusMonths(1), s.anchor)
        s.pickPeriod(StatsPeriod.ALL)
        val before = s.anchor
        s.shift(1)
        assertEquals(before, s.anchor)
    }

    @Test
    fun `选开始日晚于结束日时结束日跟随`() {
        val s = FocusStatsUiState(today)
        s.customStart = LocalDate.of(2026, 12, 16)
        s.customEnd = LocalDate.of(2026, 12, 20)
        s.showStartPicker = true
        s.pickStart(LocalDate.of(2026, 12, 22))
        assertEquals(LocalDate.of(2026, 12, 22), s.customStart)
        assertEquals(LocalDate.of(2026, 12, 22), s.customEnd)
        assertTrue(!s.showStartPicker)
    }

    @Test
    fun `选结束日早于开始日时开始日跟随`() {
        val s = FocusStatsUiState(today)
        s.customStart = LocalDate.of(2026, 12, 16)
        s.customEnd = LocalDate.of(2026, 12, 20)
        s.showEndPicker = true
        s.pickEnd(LocalDate.of(2026, 12, 10))
        assertEquals(LocalDate.of(2026, 12, 10), s.customStart)
        assertEquals(LocalDate.of(2026, 12, 10), s.customEnd)
        assertTrue(!s.showEndPicker)
    }

    @Test
    fun `查询对象随状态变化`() {
        val s = FocusStatsUiState(today)
        s.pickPeriod(StatsPeriod.MONTH)
        val q = s.query(today)
        assertEquals(StatsPeriod.MONTH, q.period)
        assertEquals(today, q.today)
        assertNull(s.heatDay)
        assertNull(s.selectedBucketStart)
    }

    @Test
    fun `环形图前五加其他且其他用中性色`() {
        val tags = (1L..7L).map { FocusTag(id = it, name = "科$it", colorArgb = 0) }
        val totals = tags.map { com.zzupocket.app.domain.TagTotal(it.id, it.name, com.zzupocket.app.domain.FocusTotals(seconds = (8 - it.id).toInt() * 600)) }
        val slices = buildSubjectSlices(totals, tags, dark = false)
        assertEquals(6, slices.size)
        assertEquals("其他", slices.last().name)
        assertEquals(totals.drop(5).sumOf { it.totals.seconds }, slices.last().seconds)
        assertEquals(com.zzupocket.app.ui.theme.AppTokens.othersColor(false), slices.last().color)
    }

    @Test
    fun `不超过五科时不产生其他切片`() {
        val tags = (1L..3L).map { FocusTag(id = it, name = "科$it", colorArgb = 0) }
        val totals = tags.map { com.zzupocket.app.domain.TagTotal(it.id, it.name, com.zzupocket.app.domain.FocusTotals(seconds = 600)) }
        val slices = buildSubjectSlices(totals, tags, dark = false)
        assertEquals(3, slices.size)
        assertTrue(slices.none { it.name == "其他" })
    }
}
