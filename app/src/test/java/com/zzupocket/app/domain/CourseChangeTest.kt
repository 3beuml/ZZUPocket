package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseChangeTest {

    @Test
    fun `内容完全一样返回 null`() {
        val a = listOf(session("MATH", weekday = 3, start = 3, end = 4, room = "环馆 105"))
        assertNull(courseChangeBetween(a, a))
    }

    @Test
    fun `多了一门课记为新增`() {
        val before = listOf(session("MATH", weekday = 3, start = 3, end = 4))
        val after = before + session("PHYS", weekday = 5, start = 1, end = 2)

        val change = courseChangeBetween(before, after)
        assertNotNull(change)
        assertEquals(1, change!!.added.size)
        assertTrue(change.added.first().contains("大学物理"))
        assertTrue(change.added.first().contains("周五 1-2 节"))
        assertTrue(change.removed.isEmpty())
    }

    @Test
    fun `教务撤掉的课记为取消`() {
        val before = listOf(
            session("MATH", weekday = 3, start = 3, end = 4),
            session("PHYS", weekday = 5, start = 1, end = 2),
        )
        val change = courseChangeBetween(before, listOf(before.first()))
        assertNotNull(change)
        assertEquals(1, change!!.removed.size)
        assertTrue(change.removed.first().startsWith("取消"))
        assertTrue(change.added.isEmpty())
    }

    @Test
    fun `换教室记为调整而不是新增`() {
        val before = listOf(session("MATH", weekday = 3, start = 3, end = 4, room = "环馆 105"))
        val after = listOf(session("MATH", weekday = 3, start = 3, end = 4, room = "环馆 302"))

        val change = courseChangeBetween(before, after)
        assertNotNull(change)
        assertEquals(1, change!!.changed.size)
        assertTrue(change.added.isEmpty())
        assertTrue(change.removed.isEmpty())
    }

    @Test
    fun `自己补录的日程不参与比较`() {
        val before = listOf(session("MATH", weekday = 3, start = 3, end = 4))
        val plan = session("PLAN", weekday = 1, start = 1, end = 2, source = SOURCE_PLAN)

        assertNull(courseChangeBetween(before, before + plan))
    }

    @Test
    fun `同一门课多周记录保持一条摘要`() {
        val before = (1..4).map { session("MATH", weekday = 3, start = 3, end = 4, week = it) }
        val after = before + (5..8).map { session("MATH", weekday = 3, start = 3, end = 4, week = it) }

        val change = courseChangeBetween(before, after)
        assertNotNull(change)
        assertEquals(1, change!!.changed.size)
        assertTrue(change.changed.first().contains("高等数学"))
    }

    private fun session(
        code: String,
        weekday: Int,
        start: Int,
        end: Int,
        room: String? = "环馆 105",
        week: Int = 1,
        source: String = SOURCE_EAS,
    ) = Session(
        id = "$code-$week-$weekday-$start",
        semesterId = 1,
        source = source,
        courseCode = code,
        courseName = if (code == "MATH") "高等数学" else "大学物理",
        weekIndex = week,
        weekday = weekday,
        startUnit = start,
        endUnit = end,
        date = null,
        startTime = null,
        endTime = null,
        teacherName = "张老师",
        roomText = room,
        campusText = null,
        color = null,
    )
}
