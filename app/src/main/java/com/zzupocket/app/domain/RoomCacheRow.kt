package com.zzupocket.app.domain

/**
 * 空教室快照的一行（某天某校区某间教室的占用情况）。
 *
 * ui 的落库管线（`RoomPrefetch.roomRowsToCacheRows`）要直接构造它，仓储再把
 * 它落库 —— 所以这是**跨层数据契约**，放领域层；`data.repo` 保留 typealias 转发。
 */
data class RoomCacheRow(
    val roomId: Long,
    val code: String,
    val buildingId: Long,
    val buildingName: String,
    val campusName: String,
    val occupations: List<RoomOccupation>,
)
