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
    /**
     * 这次拉取是否把学校端的历史拿全了（分页全部成功且未到上限）。
     * false = 还有更早的记录没拉到（某个接口失败/翻页被截断），界面要如实提示。
     */
    val complete: Boolean = true,
) {
    /** 热力图数据：按天聚合的预约次数 */
    val countsByDay: Map<LocalDate, Int> by lazy { LibRecordStats.countsByDay(records) }

    /** 在馆时长热力图数据：按签到日聚合的在馆分钟数（只计签到且签离的记录） */
    val minutesByDay: Map<LocalDate, Int> by lazy { LibRecordStats.presenceMinutesByDay(records) }

    /** 在馆习惯聚合（时段 / 星期 / 常去区域），口径同 [minutesByDay] */
    val insights: LibVisitInsights.Insights by lazy { LibVisitInsights.build(records) }
}
