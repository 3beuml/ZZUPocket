package com.zzupocket.app.data.repo

import androidx.room.withTransaction
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.RoomOccupancyEntity
import com.zzupocket.app.data.db.RoomSnapshotSummary
import com.zzupocket.app.domain.RoomCacheRow
import com.zzupocket.app.domain.RoomOccupation

/**
 * 空教室本地快照的读写。
 *
 * 从 [ScheduleRepository] 拆出来：这块只碰 `room_occupancy` 一张表，和课表本身
 * 没有依赖关系，但它是历史事故最多的一块（0.36.1 分页互相覆盖、0.36.2 加载态死锁、
 * 0.36.6 分批落库不完整）。独立出来之后，改空教室不会牵动课表，也便于单独补测试。
 *
 * 保留窗口：**昨天 ~ 今天+5**，共 [ROOM_KEEP_DAYS] 天。
 */
class RoomSnapshotRepository(
    private val db: AppDatabase,
) {

    /** 写某一天、某校区的教室占用快照（覆盖写，并顺手清掉更早的） */
    suspend fun saveRoomSnapshot(
        date: String,
        campusId: Long,
        rows: List<RoomCacheRow>,
        fetchedAt: Long = System.currentTimeMillis(),
        replace: Boolean = true,
    ) {
        db.withTransaction {
            // replace = 全量替换（该日期+校区的新一轮抓取）；append = 翻页累积——
            // 旧实现预取分页时每页都 replace，**每页互相删**，最终快照只剩最后一页
            // 的教室（2026-11-11 用户实测：12/13 日快照同形、部分日期缺楼）。
            if (replace) db.roomOccupancyDao().deleteByDateAndCampus(date, campusId)
            db.roomOccupancyDao().upsertAll(rows.toEntities(date, campusId, fetchedAt))
            // 保留窗口按**今天**算，不能按"这次抓取的日期"算 —— 否则切到未来某天抓一次，
            // 会把今天的快照顺手删掉（旧实现正是这样）。
            pruneOutsideRetentionWindow()
        }
    }

    /**
     * 分批落库：某一天、某校区、**某一批楼栋**的占用快照（全量分批管线用）。
     *
     * ⚠️ 事务内只删/写**本批楼栋**的行 —— 整天 replace 会把其他批已落库的行删掉，
     * 2026-11-11"预取每页互相覆盖"的教训在批粒度上同样成立。各批都落库后
     * 该天就是完整快照；中途断网时已完成批（核心楼在最前）保留。
     *
     * 空结果不写：把好数据删了又没有替代行等于误删（空响应多为瞬态），
     * 该批留给调用方标成"未完成"、下次重试。
     */
    suspend fun saveRoomSnapshotBatch(
        date: String,
        campusId: Long,
        buildingIds: List<Long>,
        rows: List<RoomCacheRow>,
        fetchedAt: Long = System.currentTimeMillis(),
    ) {
        if (buildingIds.isEmpty() || rows.isEmpty()) return
        db.withTransaction {
            db.roomOccupancyDao().deleteByDateCampusBuildings(date, campusId, buildingIds)
            db.roomOccupancyDao().upsertAll(rows.toEntities(date, campusId, fetchedAt))
            pruneOutsideRetentionWindow()
        }
    }

    /** 读某一天、某校区的快照；没有返回 null（调用方据此决定"没数据可用"） */
    suspend fun cachedRoomSnapshot(date: String, campusId: Long): CachedRoomSnapshot? {
        val rows = db.roomOccupancyDao().byDateAndCampus(date, campusId)
        return rowsToSnapshot(date, rows)
    }

    /** 某天某校区快照里各楼栋最后一次抓取时间（楼栋 → max(fetchedAt)）；没有该楼行则不在 map 里 */
    suspend fun roomSnapshotFetchedAtByBuilding(date: String, campusId: Long): Map<Long, Long> =
        db.roomOccupancyDao().byDateAndCampus(date, campusId)
            .groupBy { it.buildingId }
            .mapValues { (_, rows) -> rows.maxOf { it.fetchedAt } }

    /** 本地快照清单（诊断页"空教室本地快照"卡）：哪几天有、各存了多少间/多少栋 */
    suspend fun roomSnapshotSummary(): List<RoomSnapshotSummary> = db.roomOccupancyDao().summary()

    /**
     * 读某一天的快照，**不指定校区**（多校区时取最近抓取的那组）。
     *
     * 断网时 `campuses()` 拿不到列表、推不出 campusId —— 空教室页的快照渲染
     * 不能被校区字典卡住（2026-11-05 用户蜂窝实测：明明有快照却整页红条）。
     * 返回的 [CachedRoomSnapshot.campusId] 让调用方知道该信哪一校区。
     */
    suspend fun cachedRoomSnapshotAnyCampus(date: String): CachedRoomSnapshot? {
        val rows = db.roomOccupancyDao().byDate(date)
        if (rows.isEmpty()) return null
        val best = rows.groupBy { it.campusId }
            .maxByOrNull { (_, group) -> group.maxOf { it.fetchedAt } }
            ?: return null
        return rowsToSnapshot(date, best.value)
    }

    /** 保留窗口清理：只保留 [昨天, 今天+ROOM_KEEP_DAYS-2]；调用方须在事务内 */
    private suspend fun pruneOutsideRetentionWindow() {
        val today = java.time.LocalDate.now()
        db.roomOccupancyDao().pruneOutside(
            minDate = today.minusDays(1).toString(),
            maxDate = today.plusDays(ROOM_KEEP_DAYS - 2L).toString(),
        )
    }

    /** [RoomCacheRow] 落库用的实体映射；两处写入共用，避免重复拼 occupations 字符串。 */
    private fun List<RoomCacheRow>.toEntities(
        date: String,
        campusId: Long,
        fetchedAt: Long,
    ): List<RoomOccupancyEntity> = map { r ->
        RoomOccupancyEntity(
            date = date,
            roomId = r.roomId,
            campusId = campusId,
            code = r.code,
            buildingId = r.buildingId,
            buildingName = r.buildingName,
            campusName = r.campusName,
            occupations = r.occupations.joinToString(",") { "${it.startTime}-${it.endTime}" },
            fetchedAt = fetchedAt,
        )
    }

    private suspend fun rowsToSnapshot(
        date: String,
        rows: List<RoomOccupancyEntity>,
    ): CachedRoomSnapshot? {
        if (rows.isEmpty()) return null
        val campusId = rows.first().campusId
        val at = db.roomOccupancyDao().fetchedAt(date, campusId) ?: return null
        return CachedRoomSnapshot(
            fetchedAt = at,
            campusId = campusId,
            rows = rows.map { e ->
                RoomCacheRow(
                    roomId = e.roomId,
                    code = e.code,
                    buildingId = e.buildingId,
                    buildingName = e.buildingName,
                    campusName = e.campusName,
                    occupations = e.occupations.split(',')
                        .mapNotNull { part ->
                            val a = part.substringBefore('-').toIntOrNull()
                            val b = part.substringAfter('-', "").toIntOrNull()
                            if (a != null && b != null) RoomOccupation(a, b) else null
                        },
                )
            },
        )
    }

    companion object {
        /** 快照保留天数：昨天 + 今天起 6 天（2026-11-05 用户拍定） */
        const val ROOM_KEEP_DAYS = 7
    }
}
