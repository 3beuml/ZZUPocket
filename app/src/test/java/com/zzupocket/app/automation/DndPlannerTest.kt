package com.zzupocket.app.automation

import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DndPlannerTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val date: LocalDate = LocalDate.of(2026, 12, 14)

    private val periods = listOf(
        period(1, 800, 845),
        period(2, 855, 940),
        period(3, 1000, 1045),
        period(4, 1055, 1140),
        period(5, 1400, 1445),
        period(6, 1455, 1540),
    ).associateBy { it.indexNo }

    @Test
    fun `课间20分钟内合并成一个窗口`() {
        val windows = DndPlanner.windowsFor(listOf(session(1, 2), session(3, 4)), periods, mergeGapMin = 25)
        assertEquals(1, windows.size)
        assertEquals(480, windows[0].startMin) // 08:00
        assertEquals(700, windows[0].endMin)   // 11:40
    }

    @Test
    fun `间隔大于阈值时分成两个窗口`() {
        val windows = DndPlanner.windowsFor(listOf(session(1, 2), session(5, 6)), periods, mergeGapMin = 15)
        assertEquals(2, windows.size)
        assertEquals(480, windows[0].startMin)
        assertEquals(580, windows[0].endMin)   // 09:40
        assertEquals(840, windows[1].startMin) // 14:00
    }

    @Test
    fun `边界是开与关成对且按时间排序`() {
        val windows = DndPlanner.windowsFor(listOf(session(1, 2)), periods)
        val b = DndPlanner.boundariesFor(date, windows)
        assertEquals(2, b.size)
        assertTrue(b[0].turnOn)
        assertEquals(480, b[0].atMin)
        assertFalse(b[1].turnOn)
        assertEquals(580, b[1].atMin)
    }

    @Test
    fun `下一个边界跳过已过去的时间`() {
        val windows = listOf(DndPlanner.Window(480, 580))
        // 现在 08:30 → 下一个边界应是 09:40 的关
        val now = epoch(510)
        val next = DndPlanner.nextBoundary(now, date, { windows }, zone)
        assertNotNull(next)
        assertEquals(580, next!!.atMin)
        assertFalse(next.turnOn)
    }

    @Test
    fun `边界之前的下一个应是开`() {
        val windows = listOf(DndPlanner.Window(480, 580))
        val next = DndPlanner.nextBoundary(epoch(420), date, { windows }, zone)
        assertEquals(480, next!!.atMin)
        assertTrue(next.turnOn)
    }

    @Test
    fun `没有窗口时下一个边界为空`() {
        val next = DndPlanner.nextBoundary(epoch(420), date, { emptyList() }, zone)
        assertEquals(null, next)
    }

    @Test
    fun `isInside 左闭右开`() {
        val windows = listOf(DndPlanner.Window(480, 580))
        assertTrue(DndPlanner.isInside(windows, 480))
        assertTrue(DndPlanner.isInside(windows, 500))
        assertFalse(DndPlanner.isInside(windows, 580))
    }

    private fun epoch(minuteOfDay: Int): Long =
        date.atStartOfDay(zone).plusMinutes(minuteOfDay.toLong()).toInstant().toEpochMilli()

    private fun session(startUnit: Int, endUnit: Int) = Session(
        id = "s-$startUnit", semesterId = 1, source = "eas", courseCode = "code",
        courseName = "课", weekIndex = 1, weekday = 1, startUnit = startUnit, endUnit = endUnit,
        date = null, startTime = null, endTime = null, teacherName = null,
        roomText = "南2 206", campusText = null, color = null,
    )

    private fun period(index: Int, start: Int, end: Int) =
        Period(indexNo = index, nameZh = "第$index 节", startTime = start, endTime = end,
            dayPart = "MORNING", segmentIndex = index)
}
