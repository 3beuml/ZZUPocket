package com.zzupocket.app.data.repo

import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.FocusSessionEntity
import com.zzupocket.app.data.db.FocusTagEntity
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.FocusBackup
import com.zzupocket.app.domain.Phase
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 数据库实体 → 统计/界面用的领域模型。
 *
 * **internal**：Room 实体是 data 层实现细节，映射函数不对外暴露
 * （`public fun` 暴露 `internal` 类型会编译报错，也不该暴露）。
 */
internal fun FocusSessionEntity.toRecord(): FocusRecord = FocusRecord(
    id = id,
    tagId = tagId,
    tagName = tagName,
    phase = Phase.fromDb(phase),
    startedAt = startedAt,
    endedAt = endedAt,
    actualSeconds = actualSeconds,
    completed = completed,
    contextRef = contextRef,
    note = note,
    isBackfilled = isBackfilled,
    placeKind = placeKind,
    placeDetail = placeDetail,
    plannedSeconds = plannedSeconds,
    pausedTotalMs = pausedTotalMs,
    sequenceInDay = sequenceInDay,
)

/** 领域模型 → 数据库实体（撤销恢复要整行原样写回，见 [FocusRepository.restoreRecords]）。 */
internal fun FocusRecord.toEntity(): FocusSessionEntity = FocusSessionEntity(
    id = id,
    tagId = tagId,
    tagName = tagName,
    phase = phase.dbValue,
    startedAt = startedAt,
    endedAt = endedAt,
    plannedSeconds = plannedSeconds,
    actualSeconds = actualSeconds,
    completed = completed,
    sequenceInDay = sequenceInDay,
    note = note,
    contextRef = contextRef,
    placeKind = placeKind,
    placeDetail = placeDetail,
    isBackfilled = isBackfilled,
    pausedTotalMs = pausedTotalMs,
)

/** 标签实体 → 领域模型。排序/创建时刻是存储书签，不进领域模型。 */
internal fun FocusTagEntity.toTag(): FocusTag = FocusTag(
    id = id,
    name = name,
    colorArgb = colorArgb,
    archived = archived,
)

/**
 * 番茄钟的持久化。标签删除用的是**归档**而不是真删 ——
 * 历史记录里的 tagName 是冗余存的，但标签本身留着便于以后恢复。
 */
class FocusRepository(private val db: AppDatabase) {

    private val tagDao = db.focusTagDao()
    private val sessionDao = db.focusSessionDao()
    private val backupDao = db.focusBackupDao()

    // ── 标签 ────────────────────────────────────────────────────────────

    fun observeTags(): Flow<List<FocusTag>> =
        tagDao.observeAll().map { list -> list.map { it.toTag() } }

    suspend fun tags(): List<FocusTag> = tagDao.active().map { it.toTag() }

    /**
     * 第一次用时写进四个默认标签：听课 / 自习 / 背单词 / 写代码。
     *
     * 只在**一张标签都没有过**的时候种一次 —— 用户全删光之后不该被重新塞回来。
     * 种下去之后它们就是普通标签，能改名也能删。
     */
    suspend fun ensureDefaultTags(): List<FocusTag> {
        if (tagDao.count() > 0) return tags()
        val now = System.currentTimeMillis()
        DEFAULT_TAGS.forEachIndexed { index, name ->
            tagDao.insert(FocusTagEntity(name = name, sortOrder = index + 1, createdAt = now))
        }
        return tags()
    }

    /**
     * 按名字找标签，没有就建一个。
     * 前后空格、大小写都归一化 —— 免得"高数"和"高数 "变成两个标签。
     */
    suspend fun ensureTag(name: String, colorArgb: Int = 0): FocusTag? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        tagDao.byName(clean)?.let { existing ->
            if (existing.archived) tagDao.update(existing.copy(archived = false))
            return existing.copy(archived = false).toTag()
        }
        val id = tagDao.insert(
            FocusTagEntity(
                name = clean,
                colorArgb = colorArgb,
                sortOrder = (tagDao.maxSortOrder() ?: 0) + 1,
                createdAt = System.currentTimeMillis(),
            ),
        )
        return tagDao.active().firstOrNull { it.id == id }?.toTag()
    }

    suspend fun renameTag(id: Long, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        tagDao.byId(id)?.let { tagDao.update(it.copy(name = clean)) }
    }

    suspend fun setTagColor(id: Long, colorArgb: Int) {
        tagDao.byId(id)?.let { tagDao.update(it.copy(colorArgb = colorArgb)) }
    }

    suspend fun archiveTag(id: Long) = tagDao.archive(id)

    // ── 专注记录 ────────────────────────────────────────────────────────

    fun observeRecords(sinceMs: Long): Flow<List<FocusRecord>> =
        sessionDao.observeSince(sinceMs).map { list -> list.map { it.toRecord() } }

    suspend fun records(): List<FocusRecord> = sessionDao.all().map { it.toRecord() }

    /** 全库记录流：学习统计与计时页汇总不再受 400 天窗口限制。 */
    fun observeAllRecords(): Flow<List<FocusRecord>> =
        sessionDao.observeAll().map { list -> list.map { it.toRecord() } }

    suspend fun recordsSince(sinceMs: Long): List<FocusRecord> =
        sessionDao.since(sinceMs).map { it.toRecord() }

    /** 开始一段；返回数据库里的 id */
    suspend fun startSession(
        phase: Phase,
        tagId: Long?,
        tagName: String,
        plannedSeconds: Int,
        startedAt: Long,
        contextRef: String = "",
        note: String = "",
        isBackfilled: Boolean = false,
        placeKind: String = "",
        placeDetail: String = "",
    ): Long {
        // "当天第几段"：数当天所有学习段（不看 completed——正计时下它恒为 false）
        val sequence = if (phase == Phase.FOCUS) {
            val day = FocusStats.dayKey(startedAt)
            sessionDao.focusCountBetween(
                FocusStats.dayStart(day),
                FocusStats.dayEnd(day),
            ) + 1
        } else {
            0
        }
        return sessionDao.insert(
            FocusSessionEntity(
                tagId = tagId,
                tagName = tagName.trim(),
                phase = phase.dbValue,
                startedAt = startedAt,
                endedAt = 0,
                plannedSeconds = plannedSeconds,
                actualSeconds = 0,
                completed = false,
                sequenceInDay = sequence,
                note = note,
                contextRef = contextRef,
                isBackfilled = isBackfilled,
                placeKind = placeKind.trim(),
                placeDetail = placeDetail.trim(),
            ),
        )
    }

    /** 收尾：写入实际时长与是否走完 */
    suspend fun finishSession(
        id: Long,
        endedAt: Long,
        actualSeconds: Int,
        completed: Boolean,
        pausedTotalMs: Long = 0L,
    ) {
        if (id <= 0L) return
        val row = sessionDao.byId(id) ?: return
        sessionDao.update(
            row.copy(
                endedAt = endedAt,
                actualSeconds = actualSeconds.coerceAtLeast(0),
                completed = completed,
                pausedTotalMs = pausedTotalMs,
            ),
        )
    }

    suspend fun updateNote(id: Long, note: String) {
        val row = sessionDao.byId(id) ?: return
        sessionDao.update(row.copy(note = note))
    }

    suspend fun recordById(id: Long): FocusRecord? = sessionDao.byId(id)?.toRecord()

    /** 编辑起止（D15）：actual 按新跨度重算（扣已存暂停毫秒），保持"跨度 − 实际 ≈ 暂停" */
    suspend fun updateRecordTimes(id: Long, startedAt: Long, endedAt: Long) {
        val row = sessionDao.byId(id) ?: return
        val wall = (endedAt - startedAt).coerceAtLeast(0L)
        val actual = ((wall - row.pausedTotalMs) / 1000L).coerceAtLeast(0L).toInt()
        sessionDao.update(row.copy(startedAt = startedAt, endedAt = endedAt, actualSeconds = actual))
    }

    /** 编辑科目/地点/备注（D15）；科目被改走 → 课表关联一并清空（与换科目同口径） */
    suspend fun updateRecordMeta(
        id: Long,
        tagId: Long?,
        tagName: String,
        placeKind: String,
        placeDetail: String,
        note: String,
    ) {
        val row = sessionDao.byId(id) ?: return
        val subjectChanged = row.tagName.trim() != tagName.trim() || row.tagId != tagId
        sessionDao.update(
            row.copy(
                tagId = tagId,
                tagName = tagName.trim(),
                placeKind = placeKind.trim(),
                placeDetail = placeDetail.trim(),
                note = note,
                contextRef = if (subjectChanged) "" else row.contextRef,
            ),
        )
    }

    /**
     * 拆分（D15）：在 atMs 切成两段（占比摊派由 [FocusSegments.splitAt] 保证守恒）。
     * 返回两段的**领域模型**——撤销快照由调用方在调用前用 [recordById] 另存。
     */
    suspend fun splitRecord(id: Long, atMs: Long): Pair<FocusRecord, FocusRecord>? {
        val row = sessionDao.byId(id) ?: return null
        val (first, second) = FocusSegments.splitAt(row.toRecord(), atMs) ?: return null
        val firstRow = row.copy(endedAt = first.endedAt, actualSeconds = first.actualSeconds)
        val secondRow = row.copy(
            id = 0,
            startedAt = second.startedAt,
            endedAt = row.endedAt,
            actualSeconds = second.actualSeconds,
            sequenceInDay = 0,
        )
        sessionDao.update(firstRow)
        val newId = sessionDao.insert(secondRow)
        return firstRow.copy(id = row.id).toRecord() to secondRow.copy(id = newId).toRecord()
    }

    /**
     * 合并相邻两段（D15/拍板 #7）：字段取前段，actual = 两段之和 + gap，paused = 两者和。
     * 相邻性校验由调用方负责；返回被并段的**领域模型**（撤销快照的一部分）。
     */
    suspend fun mergeRecords(keepId: Long, absorbId: Long): FocusRecord? {
        val keep = sessionDao.byId(keepId) ?: return null
        val absorb = sessionDao.byId(absorbId) ?: return null
        val gapSeconds = ((absorb.startedAt - keep.endedAt).coerceAtLeast(0L) / 1000L).toInt()
        sessionDao.update(
            keep.copy(
                endedAt = maxOf(keep.endedAt, absorb.endedAt),
                actualSeconds = keep.actualSeconds.coerceAtLeast(0) +
                    absorb.actualSeconds.coerceAtLeast(0) + gapSeconds,
                pausedTotalMs = keep.pausedTotalMs + absorb.pausedTotalMs,
            ),
        )
        sessionDao.delete(absorb.id)
        return absorb.toRecord()
    }

    /** 撤销恢复（D15）：整行快照原样写回（含原 id，REPLACE 覆盖） */
    suspend fun restoreRecords(rows: List<FocusRecord>) = sessionDao.insertAll(rows.map { it.toEntity() })

    suspend fun deleteSession(id: Long) = sessionDao.delete(id)

    /** 手动补录（忘了开计时器时用）：直接写一条已完成的记录 */
    suspend fun addManualSession(
        startedAt: Long,
        actualSeconds: Int,
        tagId: Long?,
        tagName: String,
        note: String = "",
    ): Long = startSession(
        phase = Phase.FOCUS,
        tagId = tagId,
        tagName = tagName,
        plannedSeconds = actualSeconds,
        startedAt = startedAt,
        note = note,
        isBackfilled = true,
    ).also { id ->
        finishSession(
            id = id,
            endedAt = startedAt + actualSeconds * 1000L,
            actualSeconds = actualSeconds,
            completed = true,
        )
    }

    suspend fun unfinished(): List<FocusRecord> = sessionDao.unfinished().map { it.toRecord() }

    suspend fun exists(id: Long): Boolean = sessionDao.exists(id) > 0

    /**
     * 把上一次进程没来得及收尾的记录关掉。
     *
     * 进程被系统杀掉时，进行中的那条记录 endedAt 还是 0。
     * 正计时下没有"计划封顶"——旧实现用 minOf(elapsed, plannedSeconds) 截断，
     * 记录模式（planned=0）会把几小时的真实记录清零（5.1 最严重的一项），
     * 因此直接记真实经过时长。
     * [exceptId] 用来跳过"快照里还在跑的那一段"—— 它是要接着跑的，不能封掉。
     */
    suspend fun closeUnfinished(now: Long, exceptId: Long = 0L): Int {
        var n = 0
        sessionDao.unfinished().forEach { row ->
            if (row.id == exceptId) return@forEach
            val actual = ((now - row.startedAt) / 1000L).coerceAtLeast(0L).toInt()
            sessionDao.update(
                row.copy(
                    endedAt = row.startedAt + actual * 1000L,
                    actualSeconds = actual,
                    completed = false,
                ),
            )
            n++
        }
        return n
    }

    // ── 本地版本化备份/恢复（P2-A） ──────────────────────────────────────

    /** 当前全部学习记录 → 备份 DTO（标签含排序/创建时间，记录含全部字段）。 */
    suspend fun exportBackup(
        exportedAt: Long,
        appVersion: String,
        zoneId: String,
    ): FocusBackup.FocusBackupData = FocusBackup.build(
        exportedAt = exportedAt,
        appVersion = appVersion,
        zoneId = zoneId,
        tags = backupDao.allTags().map { FocusBackup.TagBackup(it.id, it.name, it.colorArgb, it.archived, it.sortOrder, it.createdAt) },
        records = backupDao.allSessions().map {
            FocusBackup.RecordBackup(
                id = it.id,
                tagId = it.tagId,
                tagName = it.tagName,
                phase = it.phase,
                startedAt = it.startedAt,
                endedAt = it.endedAt,
                plannedSeconds = it.plannedSeconds,
                actualSeconds = it.actualSeconds,
                completed = it.completed,
                sequenceInDay = it.sequenceInDay,
                note = it.note,
                contextRef = it.contextRef,
                placeKind = it.placeKind,
                placeDetail = it.placeDetail,
                isBackfilled = it.isBackfilled,
                pausedTotalMs = it.pausedTotalMs,
            )
        },
    )

    /**
     * 用备份整体替换学习记录与标签（单事务：要么全成功，要么原数据不动）。
     * 调用方负责先校验、先保留当前数据快照；这里只做写入。
     */
    suspend fun restoreBackup(data: FocusBackup.FocusBackupData) {
        require(FocusBackup.validate(data)) { "invalid backup" }
        db.withTransaction {
            backupDao.deleteSessions()
            backupDao.deleteTags()
            backupDao.insertTags(
                data.tags.map {
                    FocusTagEntity(
                        id = it.id,
                        name = it.name,
                        colorArgb = it.colorArgb,
                        archived = it.archived,
                        sortOrder = it.sortOrder,
                        createdAt = it.createdAt,
                    )
                },
            )
            backupDao.insertSessions(
                data.records.map {
                    FocusSessionEntity(
                        id = it.id,
                        tagId = it.tagId,
                        tagName = it.tagName,
                        phase = it.phase,
                        startedAt = it.startedAt,
                        endedAt = it.endedAt,
                        plannedSeconds = it.plannedSeconds,
                        actualSeconds = it.actualSeconds,
                        completed = it.completed,
                        sequenceInDay = it.sequenceInDay,
                        note = it.note,
                        contextRef = it.contextRef,
                        placeKind = it.placeKind,
                        placeDetail = it.placeDetail,
                        isBackfilled = it.isBackfilled,
                        pausedTotalMs = it.pausedTotalMs,
                    )
                },
            )
        }
    }

    companion object {
        val DEFAULT_TAGS = listOf("听课", "自习", "背单词", "写代码")
    }
}
