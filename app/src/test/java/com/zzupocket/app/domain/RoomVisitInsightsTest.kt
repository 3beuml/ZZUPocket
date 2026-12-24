package com.zzupocket.app.domain

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 空教室到访的纯聚合：按次数统计、TOP5 + 其他、空态、解析。 */
class RoomVisitInsightsTest {

    private fun visit(
        id: Long,
        label: String,
        building: String,
        date: String = "2026-12-23",
        recordedAt: Long = id,
    ) = RoomVisit(id = id, date = date, roomId = id, label = label, building = building, recordedAt = recordedAt)

    @Test
    fun `常去教室按次数降序且超过五名合并其他`() {
        val visits = listOf(
            visit(1, "北1 101", "北1"),
            visit(2, "北1 101", "北1"),
            visit(3, "北1 101", "北1"),
            visit(4, "北2 201", "北2"),
            visit(5, "北2 201", "北2"),
            visit(6, "南1 101", "南1"),
            visit(7, "南2 202", "南2"),
            visit(8, "北3 301", "北3"),
            visit(9, "北4 401", "北4"),
        )
        val slices = RoomVisitInsights.byClassroom(visits)
        assertEquals(6, slices.size)
        assertEquals("北1 101", slices.first().name)
        assertEquals(3, slices.first().visits)
        assertEquals("北2 201", slices[1].name)
        assertEquals("其他", slices.last().name)
        // 6 个不同教室，前 5 名之外只剩 1 条（南2 202）
        assertEquals(1, slices.last().visits)
        assertTrue(slices.zipWithNext().all { (a, b) -> a.visits >= b.visits })
    }

    @Test
    fun `常去楼栋按楼栋聚合`() {
        val visits = listOf(
            visit(1, "北1 101", "北1"),
            visit(2, "北1 102", "北1"),
            visit(3, "南2 201", "南2"),
        )
        val slices = RoomVisitInsights.byBuilding(visits)
        assertEquals(listOf("北1" to 2, "南2" to 1), slices.map { it.name to it.visits })
    }

    @Test
    fun `空列表统计为空`() {
        val insights = RoomVisitInsights.build(emptyList())
        assertTrue(insights.isEmpty)
        assertEquals(0, insights.totalVisits)
        assertTrue(insights.classrooms.isEmpty())
        assertTrue(insights.buildings.isEmpty())
    }

    @Test
    fun `同名并列按名称稳定排序`() {
        val visits = listOf(
            visit(1, "南2 202", "南2"),
            visit(2, "北1 101", "北1"),
            visit(3, "北1 102", "北1"),
        )
        val slices = RoomVisitInsights.byClassroom(visits)
        // 次数都是 1：按名称字典序（"北1 101" < "北1 102" < "南2 202"）
        assertEquals(listOf("北1 101", "北1 102", "南2 202"), slices.map { it.name })
    }

    @Test
    fun `空白名称与楼栋归未知`() {
        val visits = listOf(visit(1, "  ", " "))
        val insights = RoomVisitInsights.build(visits)
        assertEquals(RoomVisitInsights.UNKNOWN, insights.classrooms.single().name)
        assertEquals(RoomVisitInsights.UNKNOWN, insights.buildings.single().name)
    }

    @Test
    fun `日期解析失败返回null`() {
        assertEquals(LocalDate.of(2026, 12, 23), RoomVisitInsights.parseDate("2026-12-23"))
        assertNull(RoomVisitInsights.parseDate("abc"))
        assertNull(RoomVisitInsights.parseDate(""))
        assertFalse(RoomVisitInsights.build(listOf(visit(1, "北1 101", "北1"))).isEmpty)
    }

    @Test
    fun `楼栋名去掉教学楼后缀且教室号带前缀时不重复拼`() {
        assertEquals("北1", RoomVisitNames.building("北1教学楼"))
        assertEquals("北1", RoomVisitNames.building(" 北1 "))
        assertEquals("北1", RoomVisitNames.building("北1"))
        // 旧快照：楼栋「北1教学楼」+ 教室号「北101」→「北101」（与表格里的教室号一致，不重复拼楼栋）
        assertEquals("北101", RoomVisitNames.label("北1教学楼", "北101"))
        // 新字典：楼栋「北1」+ 教室号「101」→「北1 101」
        assertEquals("北1 101", RoomVisitNames.label("北1", "101"))
        // 教室号没有楼栋前缀时补上楼栋
        assertEquals("北2 201", RoomVisitNames.label("北2教学楼", "201"))
        // 旧快照里北1楼的 201 教室号是「北201」（不是「北1」前缀），补上楼栋避免歧义
        assertEquals("北1 北201", RoomVisitNames.label("北1教学楼", "北201"))
        assertEquals("北1", RoomVisitNames.label("北1", ""))
        assertEquals("101", RoomVisitNames.label("", "101"))
    }
}
