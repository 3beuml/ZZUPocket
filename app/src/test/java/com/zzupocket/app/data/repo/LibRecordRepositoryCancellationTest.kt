package com.zzupocket.app.data.repo

import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.KvCacheDao
import com.zzupocket.app.data.db.KvCacheEntity
import com.zzupocket.app.data.lib.LibClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * [LibRecordRepository] 的取消语义回归测试。
 *
 * 旧实现：
 *  - `fetchAll()` 里座位/空间违约两个接口各自包 `runCatching`，取消被吞成「该接口没数据」，
 *    继续请求下一个接口并把残缺快照写进缓存（取消后仍发请求 + 落库）；
 *  - `fetchAllWithCache()` 的 `catch (e: Throwable)` 把取消当「现拉失败」，有缓存时返回
 *    `Triple(cached, true, CE)`，调用方会把取消展示成「现拉失败，显示缓存」。
 * 修复后取消原样上抛；非取消的违约接口失败仍不挡主列表。
 */
class LibRecordRepositoryCancellationTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val lib = mockk<LibClient>(relaxed = true)
    private val db = mockk<AppDatabase>(relaxed = true)
    private val dao = mockk<KvCacheDao>(relaxed = true)

    private fun repo(): LibRecordRepository {
        every { db.kvCacheDao() } returns dao
        return LibRecordRepository(lib, db, json)
    }

    private suspend fun <T> assertCancelled(block: suspend () -> T) {
        try {
            block()
            fail("取消被吞掉了：调用应上抛 CancellationException")
        } catch (e: CancellationException) {
            assertTrue("应是取消异常，实际：${e::class.simpleName}", e is CancellationException)
        }
    }

    @Test
    fun `违约接口读取被取消时不继续发下一个请求也不写缓存`() = runTest {
        val repo = repo()
        coEvery { lib.seatRecords(any(), any(), any()) } returns LibClient.Page()
        coEvery { lib.seminarRecords(any(), any()) } returns LibClient.Page()
        coEvery { lib.seatReneges(any(), any(), any()) } coAnswers { throw CancellationException("违约接口读取被取消") }
        coEvery { lib.seminarReneges(any(), any()) } returns LibClient.Page()

        assertCancelled { repo.fetchAll() }

        coVerify(exactly = 0) { lib.seminarReneges(any(), any()) }
        coVerify(exactly = 0) { dao.put(any()) }
    }

    @Test
    fun `现拉被取消时不回退缓存也不把取消当可展示的失败`() = runTest {
        val repo = repo()
        // 缓存里有一份合法旧快照：旧实现会把取消当成「现拉失败，回退缓存」正常返回
        coEvery { dao.get(any()) } returns KvCacheEntity(
            key = "lib_records_snapshot_v1",
            payload = """{"records":[],"reneges":[],"fetchedAt":123}""",
            fetchedAt = 123L,
            ttlSeconds = 0L,
        )
        coEvery { lib.seatRecords(any(), any(), any()) } coAnswers { throw CancellationException("主列表读取被取消") }

        assertCancelled { repo.fetchAllWithCache() }

        coVerify(exactly = 0) { lib.seminarRecords(any(), any()) }
    }
}
