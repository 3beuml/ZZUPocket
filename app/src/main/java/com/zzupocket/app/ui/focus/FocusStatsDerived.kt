package com.zzupocket.app.ui.focus

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.MaterialTheme
import com.zzupocket.app.domain.FocusAggregates
import com.zzupocket.app.domain.FocusHeatmap
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.FocusTag
import java.time.LocalDate
import java.time.ZoneId

/**
 * 统计页的派生数据：窗口 → 裁剪 → 概览/环形/趋势/明细，全部从纯函数推导。
 *
 * 单独抽出来是为了让入口 Composable 只做「状态 + 排版」，也方便以后换聚合口径时
 * 只改这里；所有 remember 的 key 与拆分前保持一致。
 */
@Composable
internal fun rememberFocusStatsDerived(
    query: FocusStatsQuery,
    records: List<FocusRecord>,
    tags: List<FocusTag>,
    zone: ZoneId,
): FocusStatsDerived {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val (from, to) = remember(query, records, zone) {
        statsWindow(query, records, zone)
    }
    val periodRecords = remember(records, from, to) { FocusAggregates.clipToWindow(records, from, to) }
    val secondsByDay = remember(records, zone) { FocusStats.secondsByDay(records, zone) }
    val streak = remember(secondsByDay, query.today) { FocusHeatmap.streak(secondsByDay, query.today) }
    val overview = remember(records, from, to, zone) {
        FocusAggregates.periodOverview(records, from, to, zone)
    }
    val subjectTotals = remember(periodRecords, tags) { resolveSubjectTotals(periodRecords, tags) }
    val slices = remember(subjectTotals, tags, dark) { buildSubjectSlices(subjectTotals, tags, dark) }
    val trendBuckets = remember(records, from, to, zone) {
        FocusAggregates.trendBuckets(records, from, to, zone)
    }
    val dailyRows = remember(records, from, to, zone) {
        FocusAggregates.dailyByTag(records, from, to, zone)
    }
    val tagColumns = remember(dailyRows) { FocusAggregates.tagColumns(dailyRows) }
    return FocusStatsDerived(
        from = from,
        to = to,
        periodRecords = periodRecords,
        secondsByDay = secondsByDay,
        streak = streak,
        overview = overview,
        slices = slices,
        trendBuckets = trendBuckets,
        dailyRows = dailyRows,
        tagColumns = tagColumns,
    )
}
