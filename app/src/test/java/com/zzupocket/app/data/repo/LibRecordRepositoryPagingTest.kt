package com.zzupocket.app.data.repo

import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.KvCacheDao
import com.zzupocket.app.data.db.KvCacheEntity
import com.zzupocket.app.data.lib.LibClient
import com.zzupocket.app.domain.LibRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LibRecordRepository] 的分页取数与缓存合并回归测试。
 *
 * 旧实现每种座位只取 `page=1, limit=100` 一页，记录超过 100 条时更早的历史永远看不到；
 * 且每次拉取成功整份覆盖缓存。现在逐页拉全、缓存按 id 合并保留。
 */
class LibRecordRepositoryPagingTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val lib = mockk<LibClient>(relaxed = true)
    private val db = mockk<AppDatabase>(relaxed = true)
    private val dao = mockk<KvCacheDao>(relaxed = true)

    private fun repo(): LibRecordRepository {
        every { db.kvCacheDao() } returns dao
        return LibRecordRepository(lib, db, json)
    }

    private fun seat(id: String, day: String = "2026-10-29") = buildJsonObject {
        put("id", id)
        put("nameMerge", "主校区图书馆")
        put("name", "00$id")
        put("status_name", "已结束")
        put("beginTime", "$day 13:49:34")
        put("endTime", "$day 15:47:00")
        put("signInTime", "$day 14:01:35")
        put("signOutTime", "15:47")
    }

    private fun space(id: String, day: String = "2026-10-30") = buildJsonObject {
        put("id", id)
        put("nameMerge", "中心馆-研讨间")
        put("title", "讨论")
        put("status_name", "已结束")
        put("begin_time", "$day 09:00:00")
        put("end_time", "$day 11:00:00")
    }

    private fun page(items: List<JsonObject>, total: Int, last: Int? = null) =
        LibClient.Page(total = total, items = items, lastPage = last)

    private fun stubEmpty() {
        coEvery { lib.seatRecords(any(), any(), any()) } returns LibClient.Page()
        coEvery { lib.seminarRecords(any(), any(), any()) } returns LibClient.Page()
        coEvery { lib.seatReneges(any(), any(), any()) } returns LibClient.Page()
        coEvery { lib.seminarReneges(any(), any(), any()) } returns LibClient.Page()
    }

    @Test
    fun `座位记录超过一页时会继续翻页直到拿满 total`() = runTest {
        val repo = repo()
        stubEmpty()
        val page1 = listOf(seat("1"), seat("2"))
        val page2 = listOf(seat("3"), seat("4"))
        coEvery { lib.seatRecords(LibClient.TYPE_SEAT_NORMAL, 1, 100) } returns page(page1, total = 4, last = 2)
        coEvery { lib.seatRecords(LibClient.TYPE_SEAT_NORMAL, 2, 100) } returns page(page2, total = 4, last = 2)

        val snap = repo.fetchAll()

        assertEquals(4, snap.records.size)
        assertTrue(snap.complete)
        coVerify(exactly = 1) { lib.seatRecords(LibClient.TYPE_SEAT_NORMAL, 2, 100) }
    }

    @Test
    fun `空间记录会同时取普通与大型两类`() = runTest {
        val repo = repo()
        stubEmpty()
        coEvery { lib.seminarRecords("1", any(), any()) } returns page(listOf(space("11")), total = 1, last = 1)
        coEvery { lib.seminarRecords("2", any(), any()) } returns page(listOf(space("12")), total = 1, last = 1)

        val snap = repo.fetchAll()

        assertTrue(snap.records.any { it.kind == "空间" })
        assertTrue(snap.records.any { it.kind == "大型空间" })
        coVerify(exactly = 1) { lib.seminarRecords("2", any(), any()) }
    }

    @Test
    fun `重复页会停止翻页并标记不完整`() = runTest {
        val repo = repo()
        stubEmpty()
        // 服务端忽略 page：两页都回同一批，且 total 声称还有更多
        val same = listOf(seat("1"))
        coEvery { lib.seatRecords(LibClient.TYPE_SEAT_NORMAL, any(), any()) } returns page(same, total = 5, last = 5)

        val snap = repo.fetchAll()

        assertEquals(1, snap.records.size)
        assertFalse(snap.complete)
    }

    @Test
    fun `缓存按 id 合并保留更早的记录`() = runTest {
        val repo = repo()
        // 旧缓存里有一条更早的记录（id=old）
        val oldEntry = """{"type":"seat","kind":"普通座位","raw":${seat("old", "2026-09-01").toString()}}"""
        coEvery { dao.get(any()) } returns KvCacheEntity(
            key = "lib_records_snapshot_v1",
            payload = """{"records":[$oldEntry],"reneges":[],"fetchedAt":1,"complete":true}""",
            fetchedAt = 1L,
            ttlSeconds = 0,
        )
        stubEmpty()
        coEvery { lib.seatRecords(LibClient.TYPE_SEAT_NORMAL, any(), any()) } returns page(listOf(seat("new")), total = 1, last = 1)
        val saved = slot<KvCacheEntity>()
        coEvery { dao.put(capture(saved)) } returns Unit

        val snap = repo.fetchAll()

        assertEquals(2, snap.records.size)
        assertTrue(snap.records.any { it.title.contains("00old") })
        assertTrue(snap.records.any { it.title.contains("00new") })
        // 写回的缓存也包含旧条目
        assertTrue(saved.captured.payload.contains("\"old\""))
    }

    @Test
    fun `全部来源都为空时不算不完整`() = runTest {
        val repo = repo()
        stubEmpty()
        val snap = repo.fetchAll()
        assertEquals(0, snap.records.size)
        assertTrue(snap.complete)
    }

    @Test
    fun `违约记录同样分页拉全`() = runTest {
        val repo = repo()
        stubEmpty()
        val p1 = listOf(seat("r1"), seat("r2"))
        val p2 = listOf(seat("r3"))
        coEvery { lib.seatReneges(LibClient.TYPE_SEAT_NORMAL, 1, 100) } returns page(p1, total = 3, last = 2)
        coEvery { lib.seatReneges(LibClient.TYPE_SEAT_NORMAL, 2, 100) } returns page(p2, total = 3, last = 2)

        val snap = repo.fetchAll()

        assertEquals(3, snap.reneges.size)
        coVerify(exactly = 1) { lib.seatReneges(LibClient.TYPE_SEAT_NORMAL, 2, 100) }
    }
}
