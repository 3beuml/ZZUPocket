package com.zzupocket.app.automation

import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import java.time.LocalDate
import java.time.ZoneId

/**
 * 上课免打扰的**纯计算层**：把当天课程压成若干「免打扰窗口」，再找出下一个边界时刻。
 *
 * 设计取舍：
 *  - 相邻课（课间 15 分钟内）合并成一个窗口 —— 课间没必要把勿扰关掉又打开，
 *    否则一上午会反复静音/恢复，通知在课间炸出来反而更打扰；
 *  - 边界只有两种：窗口开始 = 开勿扰，窗口结束 = 恢复；调度器只排「下一个边界」，
 *    触发后再算下一个，形成链（与课程提醒同一套思路）。
 */
object DndPlanner {

    /** 一个免打扰窗口（当天分钟数，左闭右开） */
    data class Window(val startMin: Int, val endMin: Int)

    /** 一个边界时刻：哪天、第几分钟、是开还是关 */
    data class Boundary(val date: LocalDate, val atMin: Int, val turnOn: Boolean)

    /**
     * 把当天课程转成窗口并合并。
     *
     * @param mergeGapMin 两节之间间隔不超过它就算「连着」，合并成一个窗口（默认 25 分钟，
     *   略大于常规课间 20 分钟，保证上午连堂课中间不恢复勿扰；午休这种大间隔仍会断开）
     */
    fun windowsFor(
        sessions: List<Session>,
        periods: Map<Int, Period>,
        mergeGapMin: Int = 25,
    ): List<Window> {
        val raw = sessions.mapNotNull { s ->
            val start = periods[s.startUnit]?.startTime?.let { hhmmToMin(it) }
                ?: parseHhmm(s.startTime)
            val end = periods[s.endUnit]?.endTime?.let { hhmmToMin(it) }
                ?: parseHhmm(s.endTime)
            if (start == null || end == null || end <= start) null else Window(start, end)
        }.sortedBy { it.startMin }

        val merged = mutableListOf<Window>()
        for (w in raw) {
            val last = merged.lastOrNull()
            if (last != null && w.startMin <= last.endMin + mergeGapMin) {
                merged[merged.size - 1] = Window(last.startMin, maxOf(last.endMin, w.endMin))
            } else {
                merged.add(w)
            }
        }
        return merged
    }

    /** 某天所有边界，按时间升序：每个窗口「开始开、结束关」。 */
    fun boundariesFor(date: LocalDate, windows: List<Window>): List<Boundary> =
        windows.flatMap {
            listOf(
                Boundary(date, it.startMin, true),
                Boundary(date, it.endMin, false),
            )
        }.sortedBy { it.atMin }

    /**
     * 从现在起下一个边界（严格晚于 now）。
     *
     * 扫描 [scanDays] 天：今天之内先找，找不到再往后看（跨周末、长假）。
     * 没有任何边界返回 null —— 调度器据此撤销闹钟，不留后台唤醒。
     */
    fun nextBoundary(
        nowMillis: Long,
        today: LocalDate,
        windowsOn: (LocalDate) -> List<Window>,
        zone: ZoneId = ZoneId.systemDefault(),
        scanDays: Int = 14,
    ): Boundary? {
        for (offset in 0 until scanDays) {
            val date = today.plusDays(offset.toLong())
            for (b in boundariesFor(date, windowsOn(date))) {
                val epoch = date.atStartOfDay(zone)
                    .plusMinutes(b.atMin.toLong())
                    .toInstant().toEpochMilli()
                // 留 1 秒缓冲：正好落在 now 的边界视为已过，避免立刻触发死循环
                if (epoch > nowMillis + 1_000L) return b
            }
        }
        return null
    }

    /** 当前分钟是否落在某个窗口内（用于 App 打开 / 开机时对账）。 */
    fun isInside(windows: List<Window>, nowMin: Int): Boolean =
        windows.any { nowMin >= it.startMin && nowMin < it.endMin }

    private fun hhmmToMin(v: Int): Int = (v / 100) * 60 + (v % 100)

    private fun parseHhmm(s: String?): Int? {
        val parts = s?.split(":") ?: return null
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }
}
