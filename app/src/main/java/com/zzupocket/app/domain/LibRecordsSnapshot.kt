package com.zzupocket.app.domain

import com.zzupocket.app.domain.LibRecordStats
import java.time.LocalDate

/**
 * 图书馆预约记录的一次全量快照。
 *
 * 为什么在领域层：它是纯数据 + 一个纯统计派生（[countsByDay]），ui 直接渲染它；
 * 之前它挂在 `data.repo.LibRecordRepository` 里，逼得界面为了一个类型注解去
 * import 仓储。仓储只负责**装配**它（含 [fromCache] 这类取数元信息）。
 */
data class LibRecordsSnapshot(
    val records: List<LibRecord>,
    val reneges: List<LibRecord>,
    val fetchedAt: Long,
    /** true = 这份是本地缓存（当时拉取成功过），不是这次现拉的 */
    val fromCache: Boolean = false,
) {
    /** 热力图数据：按天聚合的预约次数 */
    val countsByDay: Map<LocalDate, Int> by lazy { LibRecordStats.countsByDay(records) }

    /** 在馆时长热力图数据：按签到日聚合的在馆分钟数（只计签到且签离的记录） */
    val minutesByDay: Map<LocalDate, Int> by lazy { LibRecordStats.presenceMinutesByDay(records) }
}
