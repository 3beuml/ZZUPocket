package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全部学习记录时间线的纯逻辑：科目筛选、按日分组、自定义日期范围。 */
class FocusRecordListTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private var nextId = 1L

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun focus(
        start: Long,
        seconds: Int = 600,
        tagName: String = "数学",
        phase: Phase = Phase.FOCUS,
    ) = FocusRecord(
        id = nextId++,
        tagId = null,
        tagName = tagName,
        phase = phase,
        startedAt = start,
        endedAt = start + seconds * 1000L,
        actualSeconds = seconds,
        completed = false,
    )

    @Test
    fun `科目列表去重排序并把空名归为未分类且忽略休息段`() {
        val records = listOf(
            focus(at(2026, 12, 22, 9), tagName = "英语"),
            focus(at(2026, 12, 22, 10), tagName = "数学"),
            focus(at(2026, 12, 22, 11), tagName = "英语"),
            focus(at(2026, 12, 22, 12), tagName = ""),
            focus(at(2026, 12, 22, 13), phase = Phase.SHORT_BREAK, tagName = "休息"),
        )
        val subjects = FocusRecordList.subjects(records)
        assertEquals(listOf("未分类", "数学", "英语").sorted(), subjects)
        assertFalse(subjects.contains("休息"))
    }

    @Test
    fun `按科目筛选只保留 FOCUS 且 null 表示全部`() {
        val records = listOf(
            focus(at(2026, 12, 22, 9), tagName = "英语"),
            focus(at(2026, 12, 22, 10), tagName = "数学"),
            focus(at(2026, 12, 22, 11), phase = Phase.LONG_BREAK, tagName = "数学"),
        )
        assertEquals(2, FocusRecordList.filterBySubject(records, null).size)
        assertEquals(listOf("数学"), FocusRecordList.filterBySubject(records, "数学").map { it.tagName })
        assertTrue(FocusRecordList.filterBySubject(records, "不存在").isEmpty())
    }

    @Test
    fun `按日分组日期倒序组内时刻倒序且按四点归日`() {
        val records = listOf(
            focus(at(2026, 12, 22, 9)),
            focus(at(2026, 12, 22, 15)),
            focus(at(2026, 12, 23, 1)), // 凌晨 1 点归 12-22
            focus(at(2026, 12, 21, 20)),
        )
        val grouped = FocusRecordList.groupByDay(records, zone)
        assertEquals(listOf(LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 21)), grouped.keys.toList())
        val day22 = grouped.getValue(LocalDate.of(2026, 12, 22))
        assertEquals(3, day22.size)
        assertEquals(day22.map { it.startedAt }.sortedDescending(), day22.map { it.startedAt })
    }

    @Test
    fun `自定义范围归一保证开始不晚于结束`() {
        val a = LocalDate.of(2026, 12, 22)
        val b = LocalDate.of(2026, 12, 16)
        assertEquals(b to a, FocusRecordList.normalizeRange(a, b))
        assertEquals(a to a, FocusRecordList.normalizeRange(a, a))
    }

    @Test
    fun `自定义范围窗口包含结束日整天并按四点归日`() {
        val start = LocalDate.of(2026, 12, 16)
        val end = LocalDate.of(2026, 12, 22)
        val (from, to) = FocusRecordList.customRangeWindow(start, end, zone)
        assertEquals(at(2026, 12, 16, 4), from)
        assertEquals(at(2026, 12, 23, 4), to)
        // 起始日 03:59 不属于该范围，04:00 属于
        assertTrue(at(2026, 12, 16, 4) >= from)
        assertTrue(at(2026, 12, 16, 3, 59) < from)
        // 结束日 23:59 仍属于，次日 04:00 不属于
        assertTrue(at(2026, 12, 22, 23, 59) < to)
        assertFalse(at(2026, 12, 23, 4) < to)
    }

    @Test
    fun `自定义范围倒序输入也能得到同一窗口`() {
        val a = LocalDate.of(2026, 12, 22)
        val b = LocalDate.of(2026, 12, 16)
        assertEquals(
            FocusRecordList.customRangeWindow(b, a, zone),
            FocusRecordList.customRangeWindow(a, b, zone),
        )
    }

    @Test
    fun `某天摘要只统计学习段且合计秒数按非负累加`() {
        val records = listOf(
            focus(at(2026, 12, 24, 9), seconds = 1200, tagName = "数学"),
            focus(at(2026, 12, 24, 10), seconds = 1800, tagName = "英语"),
            focus(at(2026, 12, 24, 10, 30), seconds = 300, phase = Phase.SHORT_BREAK, tagName = "休息"),
            focus(at(2026, 12, 24, 11), seconds = -50, tagName = "数学"),
        )
        val summary = FocusRecordList.daySummary(records)
        assertEquals(3, summary.count)
        assertEquals(1200 + 1800, summary.totalSeconds)
    }

    @Test
    fun `空的记录摘要为零`() {
        assertEquals(FocusRecordList.DaySummary(0, 0), FocusRecordList.daySummary(emptyList()))
    }

    @Test
    fun `默认只展开最近的一天`() {
        val grouped = FocusRecordList.groupByDay(
            listOf(
                focus(at(2026, 12, 22, 9)),
                focus(at(2026, 12, 23, 9)),
                focus(at(2026, 12, 24, 9)),
            ),
            zone,
        )
        assertEquals(LocalDate.of(2026, 12, 24), FocusRecordList.defaultExpandedDay(grouped))
        assertEquals(null, FocusRecordList.defaultExpandedDay(emptyMap()))
        // 筛选后只剩较早的一天：默认展开的那天随之变成它
        val filtered = FocusRecordList.groupByDay(
            FocusRecordList.filterBySubject(
                listOf(focus(at(2026, 12, 22, 9), tagName = "数学"), focus(at(2026, 12, 24, 9), tagName = "英语")),
                "数学",
            ),
            zone,
        )
        assertEquals(LocalDate.of(2026, 12, 22), FocusRecordList.defaultExpandedDay(filtered))
    }
}
