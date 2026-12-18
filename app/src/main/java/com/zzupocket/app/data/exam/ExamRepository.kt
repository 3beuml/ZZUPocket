package com.zzupocket.app.data.exam

import com.zzupocket.app.data.auth.AuthRepository
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.KvCacheEntity
import com.zzupocket.app.data.eas.EasClient
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** 考试缓存的 TTL：教务排考是低频变化（通常集中在考前几周），1 小时够用且不频繁打扰服务端。 */
private const val EXAM_CACHE_TTL_SECONDS = 60L * 60

private const val EXAM_CACHE_KEY = "exams:current"

/**
 * 待考安排的读取与本地缓存。
 *
 * 缓存复用 `kv_cache`（通用 TTL 表），**不新建 Room 表**——考试是低频、整体覆盖式的数据，
 * 没有按字段查询的需求，不值得为它升一次数据库版本。
 *
 * 失败策略：网络失败时退回上次缓存（考试信息「旧一点」远好过「看不到」），只有从未缓存过
 * 且网络失败时才向上抛错。
 */
class ExamRepository(
    private val eas: EasClient,
    private val auth: AuthRepository,
    private val db: AppDatabase,
    private val json: Json,
) {

    /** 读缓存（不联网）；没有缓存时返回空列表。 */
    suspend fun cachedExams(): List<Exam> = withContext(Dispatchers.IO) {
        readCache()?.map { it.toDomain() } ?: emptyList()
    }

    /** 缓存写入时间（失败提示里的「数据截至」用）；没有缓存返回 null。 */
    suspend fun cachedFetchedAt(): Long? = withContext(Dispatchers.IO) {
        runCatchingCancellable { db.kvCacheDao().get(EXAM_CACHE_KEY)?.fetchedAt }.getOrNull()
    }

    /**
     * 拉取最新待考安排并写缓存。
     *
     * @param force true = 忽略 TTL 强制刷新（用户下拉/点刷新时用）
     */
    suspend fun refresh(force: Boolean = false): List<Exam> = withContext(Dispatchers.IO) {
        if (!force) {
            readCache()?.let { cached ->
                if (isFresh()) return@withContext cached.map { it.toDomain() }
            }
        }
        try {
            val token = auth.requireCasToken()
            val fetched = eas.fetchExams(token).map { it.toDomain() }
                // 接口**不保证只返回未结束的考试**（实测 2026-12-10：已考完的期末考试仍在
                // 返回列表里）。已结束的考试还留在列表里会让人以为「是不是还有一场没考」，
                // 按结束时刻过滤掉；没有具体时刻的（待排定）无法判断，一律保留。
                .filterNot { it.isFinished(now = java.time.LocalDateTime.now()) }
                .distinctBy { it.key }
            writeCache(fetched)
            fetched
        } catch (cause: CancellationException) {
            // 取消不是「考试拉取失败」：不能回退缓存 / 写入缓存，原样上抛
            throw cause
        } catch (cause: Exception) {
            // 网络/鉴权失败时退回缓存：考试信息旧一点也比「一片空白」有用。
            readCache()?.let { return@withContext it.map { rec -> rec.toDomain() } }
            throw cause
        }
    }

    private suspend fun readCache(): List<ExamRecord>? = runCatchingCancellable {
        db.kvCacheDao().get(EXAM_CACHE_KEY)?.let { row ->
            decodeExamRecords(json, row.payload).takeIf { it.isNotEmpty() || row.payload != "[]" }
        }
    }.getOrNull()

    private suspend fun isFresh(): Boolean = runCatchingCancellable {
        val row = db.kvCacheDao().get(EXAM_CACHE_KEY) ?: return@runCatchingCancellable false
        val age = (System.currentTimeMillis() - row.fetchedAt) / 1000
        age in 0 until minOf(row.ttlSeconds, EXAM_CACHE_TTL_SECONDS)
    }.getOrDefault(false)

    private suspend fun writeCache(exams: List<Exam>) {
        runCatchingCancellable {
            db.kvCacheDao().put(
                KvCacheEntity(
                    key = EXAM_CACHE_KEY,
                    payload = exams.map { it.toRecord() }.encodeToJson(json),
                    fetchedAt = System.currentTimeMillis(),
                    ttlSeconds = EXAM_CACHE_TTL_SECONDS,
                ),
            )
        }
    }
}
