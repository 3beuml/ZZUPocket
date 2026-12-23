package com.zzupocket.app.data.repo

import com.zzupocket.app.data.lib.LibClient
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图书馆记录分页/去重纯逻辑（不碰网络/数据库）。 */
class LibRecordPagingTest {

    private fun page(total: Int = 0, last: Int? = null, size: Int = 1) = LibClient.Page(
        total = total,
        items = (1..size).map { buildJsonObject { put("id", "$it") } },
        lastPage = last,
    )

    @Test
    fun `拿满 total 就停止并标记完整`() {
        val s = LibRecordPaging.pageState(page = 2, result = page(total = 5), got = 5, before = 3)
        assertFalse(s.continuePaging)
        assertTrue(s.complete)
    }

    @Test
    fun `未拿满 total 且本页有新增则继续`() {
        val s = LibRecordPaging.pageState(page = 1, result = page(total = 5), got = 3, before = 0)
        assertTrue(s.continuePaging)
        assertFalse(s.complete)
    }

    @Test
    fun `到 last_page 就停止并标记完整`() {
        val s = LibRecordPaging.pageState(page = 3, result = page(total = 999, last = 3), got = 9, before = 6)
        assertFalse(s.continuePaging)
        assertTrue(s.complete)
    }

    @Test
    fun `本页为空时停止且未拿满则标记不完整`() {
        val s = LibRecordPaging.pageState(page = 2, result = LibClient.Page(total = 10, items = emptyList()), got = 3, before = 3)
        assertFalse(s.continuePaging)
        assertFalse(s.complete)
    }

    @Test
    fun `服务端忽略 page 返回重复页时停止`() {
        val s = LibRecordPaging.pageState(page = 2, result = page(total = 10), got = 3, before = 3)
        assertFalse(s.continuePaging)
        assertFalse(s.complete)
    }

    @Test
    fun `到达最大页数上限时标记不完整`() {
        val s = LibRecordPaging.pageState(page = LibRecordPaging.MAX_PAGES, result = page(total = 99999), got = 300, before = 297)
        assertFalse(s.continuePaging)
        assertFalse(s.complete)
    }

    @Test
    fun `没有 id 时用整段内容做键`() {
        val a = buildJsonObject { put("name", "x") }
        val b = buildJsonObject { put("name", "y") }
        assertTrue(LibRecordPaging.recordKey(a) != LibRecordPaging.recordKey(b))
        val withId = buildJsonObject { put("id", "42") }
        assertEquals("42", LibRecordPaging.recordKey(withId))
    }

    @Test
    fun `去重保留首次出现顺序`() {
        val a = buildJsonObject { put("id", "1") }
        val b = buildJsonObject { put("id", "2") }
        val dup = buildJsonObject { put("id", "1") }
        val out = LibRecordPaging.dedupe(listOf(a, b, dup))
        assertEquals(listOf("1", "2"), out.map { LibRecordPaging.recordKey(it) })
    }
}
