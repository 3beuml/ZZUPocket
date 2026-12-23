package com.zzupocket.app.data.repo

import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.core.AppError
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.lib.LibClient
import com.zzupocket.app.domain.LibRecord
import com.zzupocket.app.domain.LibRecordsSnapshot
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 图书馆预约记录的数据源。
 *
 * ## 取数口径（对齐 H5 的「座位预约记录」页）
 *  - 座位：type 1/3/4（普通/研习/考研）三路；空间：type 1/2（普通/大型）两路。
 *  - **逐页拉全**：H5 的列表是 `page` 从 1 开始、每页 `limit` 条、滚动加载到 `total` 为止；
 *    旧实现只取第一页（limit=100），记录多时后面的历史永远看不到。现在按页循环，
 *    直到拿满 `total` / 到 `last_page` / 返回空页 / 出现重复（服务端忽略 page 参数）为止。
 *  - 单个接口失败不影响其他来源；取消原样上抛（[runCatchingCancellable]）。
 *  - 违约记录同样分页；违约接口失败不挡主列表。
 *
 * ## 本地缓存（2026-11-01，用户需求"不登录也能看历史记录"）
 * 预约记录是**历史数据、不会变**，而图书馆会话实测 1–2 天就过期、我们又只存令牌不存密码
 * （过期后只能靠用户打开一次图书馆页让 WebView 自动登录）。所以：
 *  - 每次拉取成功就把整份快照存进 `kv_cache`（[CACHE_KEY]，免 Room 迁移）；
 *  - 保存时与旧缓存**按 id 合并**（新数据优先），而不是整份覆盖：即使学校接口某天只回
 *    最近一段，之前拉到的更早记录也还在本地，不会丢；
 *  - 会话失效/网络不通时回退到缓存并标记 [LibRecordsSnapshot.fromCache]，
 *    界面显示"X 时间缓存的记录"横幅，历史照样可看；
 *  - 没有任何缓存时才把会话错误抛给界面（引导去图书馆页登录）。
 *
 * 数据来自学校预约系统、长期可查；图书馆记录**不进**学习记录的本地备份/恢复（见 D20）。
 */
class LibRecordRepository(
    private val lib: LibClient,
    private val db: AppDatabase,
    private val json: Json,
) {

    suspend fun fetchAll(): LibRecordsSnapshot {
        val records = ArrayList<LibRecord>()
        var complete = true
        // 座位三路
        listOf(
            LibClient.TYPE_SEAT_NORMAL to "普通座位",
            LibClient.TYPE_SEAT_STUDY to "研习座位",
            LibClient.TYPE_SEAT_EXAM to "考研座位",
        ).forEach { (type, label) ->
            val (items, ok) = fetchAllPages { page -> lib.seatRecords(type, page = page, limit = PAGE_LIMIT) }
            complete = complete && ok
            items.forEach { records += LibRecord.ofSeat(it, label) }
        }
        // 空间两路（普通 / 大型）；旧实现只取了 type=1
        listOf(
            SEMINAR_TYPE_NORMAL to "空间",
            SEMINAR_TYPE_LARGE to "大型空间",
        ).forEach { (type, label) ->
            val (items, ok) = fetchAllPages { page -> lib.seminarRecords(type = type, page = page, limit = PAGE_LIMIT) }
            complete = complete && ok
            items.forEach { records += LibRecord.ofSpace(it, label) }
        }
        // 与本地已有缓存按 id 合并（新数据优先）：即使学校某次只回了最近一段，
        // 之前拉到的更早记录也仍然留在列表里。
        val previous = readPayload()
        val merged = mergeRecords(records + previous?.records.orEmpty().map { rebuild(it) })

        val reneges = ArrayList<LibRecord>()
        var renegesComplete = true
        runCatchingCancellable {
            val (items, ok) = fetchAllPages { page ->
                lib.seatReneges(LibClient.TYPE_SEAT_NORMAL, page = page, limit = PAGE_LIMIT)
            }
            renegesComplete = renegesComplete && ok
            items.forEach { reneges += LibRecord.ofSeat(it, "座位违约") }
        }
        runCatchingCancellable {
            val (items, ok) = fetchAllPages { page ->
                lib.seminarReneges(type = SEMINAR_TYPE_NORMAL, page = page, limit = PAGE_LIMIT)
            }
            renegesComplete = renegesComplete && ok
            items.forEach { reneges += LibRecord.ofSpace(it, "空间违约") }
        }

        // 本次全部来源都拉全 = 完整；本次没拉全但一条新增都没有、旧缓存本来就完整 = 仍是完整历史。
        // 只要本次有新增而没拉全，就如实标记不完整（可能还有更早/更多没取到）。
        val freshCount = merged.size + reneges.size
        val previousCount = previous?.records.orEmpty().size + previous?.reneges.orEmpty().size
        val snap = LibRecordsSnapshot(
            records = merged.sortedByDescending { it.day },
            reneges = mergeRecords(reneges + previous?.reneges.orEmpty().map { rebuild(it) })
                .sortedByDescending { it.day },
            fetchedAt = System.currentTimeMillis(),
            complete = (complete && renegesComplete) ||
                (previous?.complete == true && freshCount <= previousCount),
        )
        saveCache(snap)
        return snap
    }

    /**
     * 现拉优先、缓存兜底。
     *
     * @return (快照, 是否来自缓存, 失败原因)。**缓存可看但不隐瞒**：界面用它标
     *         "这是 X 时间的记录"，并按 [Throwable] 区分"会话过期"与"网络不通"。
     *         现拉成功时第三项为 null。
     */
    suspend fun fetchAllWithCache(): Triple<LibRecordsSnapshot, Boolean, Throwable?> =
        try {
            Triple(fetchAll(), false, null)
        } catch (e: CancellationException) {
            // 取消不是「现拉失败」：不能回退缓存 / 当成可展示的失败原因，原样上抛
            throw e
        } catch (e: Throwable) {
            val cached = cachedSnapshot()
            if (cached != null) {
                // 会话失效是预期内的常规态（1-2 天就过期），不是故障 —— 别把异常往上传
                if (e is AppError) {
                    AppLog.i(TAG, "现拉失败（${e.javaClass.simpleName}），回退本地缓存")
                } else {
                    AppLog.w(TAG, "现拉异常，回退本地缓存", e)
                }
                Triple(cached, true, e)
            } else {
                throw e
            }
        }

    // ── 分页 ──────────────────────────────────────────────────────────────

    /**
     * 把一个列表接口的所有页拉全。
     *
     * @return (本来源的全部条目, 是否完整)。停止条件：
     *  - 本页为空；
     *  - 已拿满服务端 `total`；
     *  - `last_page` 已到；
     *  - 本页没有新增条目（服务端忽略 `page` 参数，再翻也是同一页）；
     *  - 到达 [LibRecordPaging.MAX_PAGES] 上限（此时标记为不完整，避免无限翻页）。
     */
    private suspend fun fetchAllPages(request: suspend (Int) -> LibClient.Page): Pair<List<JsonObject>, Boolean> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<JsonObject>()
        var page = 1
        var complete = false
        var keepGoing = true
        while (keepGoing && page <= LibRecordPaging.MAX_PAGES) {
            val result = request(page)
            val before = out.size
            result.items.forEach { item ->
                if (seen.add(LibRecordPaging.recordKey(item))) out += item
            }
            val state = LibRecordPaging.pageState(page, result, got = out.size, before = before)
            complete = state.complete
            keepGoing = state.continuePaging
            page += 1
        }
        return out to complete
    }

    /** 同一批里按 id 去重（不同页可能重叠，或同一记录在多个入口重复出现）。 */
    private fun mergeRecords(items: List<LibRecord>): List<LibRecord> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<LibRecord>()
        items.forEach { r ->
            if (seen.add(LibRecordPaging.recordKey(r.raw))) out += r
        }
        return out
    }

    // ── 缓存（kv_cache 表，payload 为 JSON；历史记录不会变，按 id 合并保留） ──

    @Serializable
    private data class CachedEntry(val type: String, val kind: String, val raw: JsonObject)

    @Serializable
    private data class CachePayload(
        val records: List<CachedEntry>,
        val reneges: List<CachedEntry>,
        val fetchedAt: Long,
        /** 上次拉取是否已拿全（缺省 true，兼容旧缓存）。 */
        val complete: Boolean = true,
    )

    private suspend fun saveCache(snap: LibRecordsSnapshot) {
        runCatchingCancellable {
            val previous = readPayload()
            val payload = CachePayload(
                records = mergeEntries(previous?.records.orEmpty(), snap.records),
                reneges = mergeEntries(previous?.reneges.orEmpty(), snap.reneges),
                fetchedAt = snap.fetchedAt,
                complete = snap.complete,
            )
            db.kvCacheDao().put(
                com.zzupocket.app.data.db.KvCacheEntity(
                    key = CACHE_KEY,
                    payload = json.encodeToString(CachePayload.serializer(), payload),
                    fetchedAt = snap.fetchedAt,
                    // 历史数据没有"过期"概念：缓存旧了只是不能代表今天，永远可看
                    ttlSeconds = 0,
                ),
            )
        }.onFailure { AppLog.w(TAG, "记录缓存写入失败（不影响本次显示）", it) }
    }

    private suspend fun readPayload(): CachePayload? {
        val entity = db.kvCacheDao().get(CACHE_KEY) ?: return null
        return try {
            json.decodeFromString(CachePayload.serializer(), entity.payload)
        } catch (_: Exception) {
            null   // 结构对不上（改版残留）当没有缓存处理
        }
    }

    /** 新拉到的条目在前（优先），旧缓存里没被覆盖的条目保留 —— 不丢更早的历史。 */
    private fun mergeEntries(old: List<CachedEntry>, fresh: List<LibRecord>): List<CachedEntry> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<CachedEntry>()
        fresh.forEach { r ->
            val key = LibRecordPaging.recordKey(r.raw)
            if (seen.add(key)) {
                out += CachedEntry(
                    type = if (r.kind.contains("空间")) "space" else "seat",
                    kind = r.kind,
                    raw = r.raw,
                )
            }
        }
        old.forEach { e ->
            if (seen.add(LibRecordPaging.recordKey(e.raw))) out += e
        }
        return out
    }

    suspend fun cachedSnapshot(): LibRecordsSnapshot? = runCatchingCancellable {
        val payload = readPayload() ?: return@runCatchingCancellable null
        LibRecordsSnapshot(
            records = payload.records.map { rebuild(it) },
            reneges = payload.reneges.map { rebuild(it) },
            fetchedAt = payload.fetchedAt,
            fromCache = true,
            complete = payload.complete,
        )
    }.getOrNull()

    private fun rebuild(entry: CachedEntry): LibRecord =
        if (entry.type == "space") LibRecord.ofSpace(entry.raw, entry.kind)
        else LibRecord.ofSeat(entry.raw, entry.kind)

    private companion object {
        const val TAG = "LibRecordRepo"
        const val CACHE_KEY = "lib_records_snapshot_v1"

        /** 每页条数：实测 limit=100 服务端接受（2026-10-31）。 */
        const val PAGE_LIMIT = 100

        /** 空间预约的 type（来自 H5 菜单配置）：普通空间 / 大型空间。 */
        const val SEMINAR_TYPE_NORMAL = "1"
        const val SEMINAR_TYPE_LARGE = "2"
    }
}
