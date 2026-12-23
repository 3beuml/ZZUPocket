package com.zzupocket.app.data.prefs

import com.zzupocket.app.domain.RoomVisit
import com.zzupocket.app.domain.RoomVisitDraft
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 到访列表的纯变换：新增/修改/删除/撤销/排序/上限。 */
class RoomVisitBookTest {

    private val today = LocalDate.of(2026, 12, 23)

    private fun draft(label: String = "北1 101", building: String = "北1", roomId: Long = 1L, date: LocalDate = today) =
        RoomVisitDraft(date, roomId, label, building)

    private fun visit(
        id: Long,
        label: String = "北1 101",
        building: String = "北1",
        date: LocalDate = today,
        recordedAt: Long = id,
    ) = RoomVisit(id = id, date = date.toString(), roomId = id, label = label, building = building, recordedAt = recordedAt)

    @Test
    fun `新增分配递增id并裁剪首尾空格`() {
        val v = RoomVisitBook.add(emptyList(), draft(label = "  北1 101  ", building = " 北1 "), recordedAt = 100)
        assertEquals(1L, v.id)
        assertEquals("北1 101", v.label)
        assertEquals("北1", v.building)
        assertEquals("2026-12-23", v.date)
        assertEquals(100L, v.recordedAt)
        assertEquals(2L, RoomVisitBook.add(listOf(v), draft(), recordedAt = 200).id)
    }

    @Test
    fun `同一天同一间可以记多次且各自独立`() {
        var list = emptyList<RoomVisit>()
        list = list + RoomVisitBook.add(list, draft(), recordedAt = 100)
        list = list + RoomVisitBook.add(list, draft(), recordedAt = 200)
        assertEquals(2, list.size)
        // add 只负责分配 id；落盘时由 trim 排序（同一天按记录时刻倒序）
        assertEquals(listOf(2L, 1L), RoomVisitBook.trim(list).map { it.id })
    }

    @Test
    fun `修改日期和教室并重新排序`() {
        val a = visit(1, label = "北1 101", building = "北1", date = today, recordedAt = 100)
        val b = visit(2, label = "南2 202", building = "南2", date = today.minusDays(1), recordedAt = 200)
        val updated = RoomVisitBook.update(listOf(a, b), id = 2, draft = draft(label = "北3 303", building = "北3", roomId = 9, date = today))
        assertEquals(listOf(2L, 1L), updated.map { it.id })
        val changed = updated.first { it.id == 2L }
        assertEquals("北3 303", changed.label)
        assertEquals("北3", changed.building)
        assertEquals(9L, changed.roomId)
        assertEquals("2026-12-23", changed.date)
    }

    @Test
    fun `修改不存在或没变化时返回原列表`() {
        val a = visit(1)
        val original = listOf(a)
        assertSame(original, RoomVisitBook.update(original, id = 99, draft = draft()))
        assertSame(original, RoomVisitBook.update(original, id = 1, draft = draft()))
    }

    @Test
    fun `删除返回被删的那条且列表少一条`() {
        val a = visit(1)
        val b = visit(2, label = "北2 201", building = "北2")
        val (next, removed) = RoomVisitBook.remove(listOf(a, b), id = 1)
        assertEquals(listOf(b), next)
        assertEquals(a, removed)
        val (same, missing) = RoomVisitBook.remove(listOf(a, b), id = 99)
        assertEquals(2, same.size)
        assertNull(missing)
    }

    @Test
    fun `撤销删除把记录放回并归位且不重复`() {
        val a = visit(1, recordedAt = 100)
        val b = visit(2, recordedAt = 200)
        val removed = RoomVisitBook.remove(listOf(a, b), id = 1).second!!
        val restored = RoomVisitBook.restore(listOf(b), removed)
        assertEquals(listOf(2L, 1L), restored.map { it.id })
        val again = RoomVisitBook.restore(restored, removed)
        assertEquals(restored, again)
    }

    @Test
    fun `列表按日期倒序再按记录时刻倒序`() {
        val list = listOf(
            visit(1, date = today.minusDays(2)),
            visit(2, date = today, recordedAt = 100),
            visit(3, date = today, recordedAt = 200),
            visit(4, date = today.minusDays(1)),
        )
        assertEquals(listOf(3L, 2L, 4L, 1L), RoomVisitBook.trim(list).map { it.id })
    }

    @Test
    fun `超过上限只保留最新的一批`() {
        val list = (1L..20L).map { visit(it, date = today.minusDays(it % 5), recordedAt = it) }
        val trimmed = RoomVisitBook.trim(list)
        assertTrue(trimmed.size <= RoomVisitBook.MAX_VISITS)
        assertTrue(trimmed.isNotEmpty())
        // 上限内的排序仍成立
        assertTrue(trimmed.zipWithNext().all { (a, b) -> a.date >= b.date })
    }
}
