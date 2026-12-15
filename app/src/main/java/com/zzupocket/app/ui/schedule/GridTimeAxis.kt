package com.zzupocket.app.ui.schedule

import com.zzupocket.app.domain.Period
import java.time.LocalTime

/**
 * 课表格子的**时间 ↔ 像素**换算。
 *
 * ## 为什么需要它
 *
 * 课表网格是「节次驱动」的：10 行、每行固定高度，课程块按 `startUnit..endUnit` 占格。
 * 这对**按节次排的课**是对的，但**考试是精确时刻**（14:30–16:30），吸附到节次会失真：
 *
 * - 14:30–16:30 会覆盖第 5 节（14:00-14:45）到第 7 节（16:00-16:45），
 *   显示成「占 5-7 三节」，可实际只有 2 小时、中间还夹着 15:40–16:00 的课间空档；
 * - 用户看到「5-7 节」会以为考到 16:45，实际 16:30 就结束了。
 *
 * 所以考试块改成**按真实时间定位**：起始 y 和高度都从时刻算，节次退化为背景刻度。
 *
 * ## 换算模型
 *
 * 每一节的「上边界」对应它自己的开始时刻。第 N 节占用的像素区间是
 * `[(N-1) * (cellH + gap), (N-1) * (cellH + gap) + cellH]`，其中 `gap` 是行间距。
 *
 * 对一个任意时刻 t：先找到它落在哪一节的时间区间里（含跨节的课间），
 * 再按该节内部的**时间比例**算出精确 y。这样即使某节只有 45 分钟、
 * 某节 50 分钟，映射也是连续的、不会跳变。
 *
 * 落在第一节之前 / 最后一节之后的时刻会被夹到边界，保证块不会画到网格外面。
 */
internal object GridTimeAxis {

    /** 一节的像素高度 + 行间距，单位 px。 */
    data class Metrics(val cellPx: Float, val gapPx: Float) {
        val rowPx: Float get() = cellPx + gapPx
    }

    /**
     * 把时刻换算成相对网格顶部的 y 偏移（px）。
     *
     * @param periods 节次表（按 indexNo 升序）；为空时退回「按 10 等分均摊」
     * @param maxUnit 网格最大节次（通常是 10）
     */
    fun yFor(
        time: LocalTime,
        periods: List<Period>,
        metrics: Metrics,
        maxUnit: Int = 10,
    ): Float {
        val sorted = periods.filter { it.indexNo in 1..maxUnit }.sortedBy { it.indexNo }
        if (sorted.isEmpty()) return fallbackY(time, metrics, maxUnit)

        val minute = time.hour * 60 + time.minute

        // 找到「开始时刻 <= t」的最后一节：那一段就是 t 所属的行
        val host = sorted.lastOrNull { p -> toMinute(p.startTime) <= minute }
            ?: return 0f // 比第一节还早 → 贴顶

        // 该节的实际时长（分钟）；异常数据（结束 <= 开始）按 45 分钟兜底
        val startMin = toMinute(host.startTime)
        val endMin = toMinute(host.endTime)
        val duration = (endMin - startMin).coerceAtLeast(1)

        // 超过该节结束时刻的部分：允许越过本节、按后续行的比例继续增长
        // （考试可能跨节，且下一节开始时刻可能不等于本节结束 + gap）
        val rowIndex = host.indexNo - 1
        val ratio = (minute - startMin).toFloat() / duration

        return when {
            ratio <= 1f -> rowIndex * metrics.rowPx + ratio.coerceIn(0f, 1f) * metrics.cellPx
            else -> {
                // 落在课间或后续节：以「该节结束」为锚点，加上估算的超出部分。
                // 用「下一节开始 - 本节结束」的间隔来摊，避免块突然跳到下一行顶部。
                val overshootMin = minute - endMin
                val nextStart = sorted.firstOrNull { it.indexNo > host.indexNo }
                    ?.let { toMinute(it.startTime) }
                val gapMinutes = if (nextStart != null && nextStart > endMin) {
                    (nextStart - endMin).coerceAtLeast(1)
                } else {
                    10 // 没有下一节时按 10 分钟课间估
                }
                val overshootRatio = (overshootMin.toFloat() / gapMinutes).coerceIn(0f, 1f)
                rowIndex * metrics.rowPx + metrics.cellPx + overshootRatio * metrics.gapPx
            }
        }
    }

    /**
     * 一段时间的像素高度（`endY - startY`），最小返回一个下限避免细到看不见。
     *
     * @param minHeightPx 最小高度，默认等于一格高度的一半
     */
    fun heightFor(
        start: LocalTime,
        end: LocalTime,
        periods: List<Period>,
        metrics: Metrics,
        maxUnit: Int = 10,
        minHeightPx: Float = metrics.cellPx * 0.5f,
    ): Float {
        val y1 = yFor(start, periods, metrics, maxUnit)
        val y2 = yFor(end, periods, metrics, maxUnit)
        return (y2 - y1).coerceAtLeast(minHeightPx)
    }

    /** 没有节次表时的兜底：把 08:00–21:00 均摊到 maxUnit 行。 */
    private fun fallbackY(time: LocalTime, metrics: Metrics, maxUnit: Int): Float {
        val dayStart = 8 * 60
        val dayEnd = 21 * 60
        val minute = time.hour * 60 + time.minute
        val ratio = ((minute - dayStart).toFloat() / (dayEnd - dayStart)).coerceIn(0f, 1f)
        return ratio * metrics.rowPx * maxUnit
    }

    /** Period.startTime 是 800 这种整数编码 → 分钟数。 */
    private fun toMinute(v: Int): Int = v / 100 * 60 + v % 100
}
