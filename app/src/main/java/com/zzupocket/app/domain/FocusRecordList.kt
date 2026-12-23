package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.ZoneId

/**
 * 全部学习记录时间线（P1 最小版）的纯逻辑：科目筛选、按日分组、自定义日期范围归一。
 *
 * 从 `FocusRecordsScreen` / `FocusStatsScreen` 的 Composable 里抽出来，
 * 让这些口径可以直接单测（UI 只负责渲染）。
 */
object FocusRecordList {

    /** 时间线里出现的科目（只取 FOCUS 段；空名归「未分类」），去重并按名称排序。 */
    fun subjects(records: List<FocusRecord>): List<String> =
        records.filter { it.phase == Phase.FOCUS }
            .map { it.subjectName() }
            .distinct()
            .sorted()

    /** 按科目筛选；null = 全部。只保留 FOCUS 段。 */
    fun filterBySubject(records: List<FocusRecord>, subject: String?): List<FocusRecord> =
        records.filter { it.phase == Phase.FOCUS }
            .filter { subject == null || it.subjectName() == subject }

    /**
     * 按归日（凌晨 4 点分界）分组，日期倒序；组内按开始时刻倒序。
     * 只统计 FOCUS 段；归日口径与统计页、热力图一致。
     */
    fun groupByDay(records: List<FocusRecord>, zone: ZoneId): Map<LocalDate, List<FocusRecord>> =
        records.filter { it.phase == Phase.FOCUS }
            .groupBy { FocusStats.dayKey(it.startedAt, zone) }
            .mapValues { (_, list) -> list.sortedByDescending { it.startedAt } }
            .toSortedMap(compareByDescending { it })

    /** 自定义范围归一：保证 start ≤ end（用户可能先选结束日再选开始日）。 */
    fun normalizeRange(start: LocalDate, end: LocalDate): Pair<LocalDate, LocalDate> =
        if (start.isAfter(end)) end to start else start to end

    /**
     * 自定义范围的毫秒窗口 [from, to)：包含结束日整天（按 4 点归日）。
     * 例：12-16 ~ 12-22 → 从 12-16 04:00 到 12-23 04:00。
     */
    fun customRangeWindow(start: LocalDate, end: LocalDate, zone: ZoneId): Pair<Long, Long> {
        val (s, e) = normalizeRange(start, end)
        return FocusStats.dayStart(s, zone) to FocusStats.dayStart(e.plusDays(1), zone)
    }

    private fun FocusRecord.subjectName(): String = tagName.trim().ifEmpty { FocusStats.UNTAGGED }
}
