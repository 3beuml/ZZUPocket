package com.zzupocket.app.ui.schedule

import com.zzupocket.app.domain.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * [GridTimeAxis] 的换算测试。
 *
 * 这套换算是「考试按真实时间画」的基础，错了会让考试块整体偏移或高度失真，
 * 所以每个断言都盯着具体数值。
 *
 * 模型：每行 `cellPx + gapPx`，第 N 节占 `[(N-1)*row, (N-1)*row + cellPx]`。
 */
class GridTimeAxisTest {

    // 取整数便于断言：每节 60px 高、行距 10px → 一行 70px
    private val metrics = GridTimeAxis.Metrics(cellPx = 60f, gapPx = 10f)

    // 每节 45 分钟，第 N 节从 8:00 + (N-1)*60 分钟开始
    private val periods = (1..10).map { n ->
        val startMin = 8 * 60 + (n - 1) * 60
        Period(
            indexNo = n,
            nameZh = "第$n 节",
            startTime = toHhmm(startMin),
            endTime = toHhmm(startMin + 45),
            dayPart = "MORNING",
            segmentIndex = n,
        )
    }

    private fun toHhmm(minuteOfDay: Int): Int =
        (minuteOfDay / 60) * 100 + minuteOfDay % 60

    private fun y(time: String): Float {
        val (h, m) = time.split(":").map { it.toInt() }
        return GridTimeAxis.yFor(LocalTime.of(h, m), periods, metrics)
    }

    @Test
    fun `第1节开始时刻贴顶`() {
        assertEquals(0f, y("08:00"), 0.01f)
    }

    @Test
    fun `第1节内部按比例`() {
        // 08:00 开始、45 分钟一节；08:22 是 22/45 ≈ 48.9% → 60 * 0.489 ≈ 29.3px
        assertEquals(29.33f, y("08:22"), 0.1f)
    }

    @Test
    fun `第2节开始时刻落在第二行顶部`() {
        // 第 2 节 09:00 起 → 一行 70px
        assertEquals(70f, y("09:00"), 0.01f)
    }

    @Test
    fun `第5节开始时刻等于四行高度`() {
        assertEquals(4 * 70f, y("12:00"), 0.01f)
    }

    // ── 真实考试场景：这是修 bug 的核心 ────────────────────────────

    /**
     * 下午考试 14:30–16:30。
     *
     * 原来的实现把它吸附成「第 5-7 节」，看起来占了 3 整节。
     * 按时间轴：第 5 节 12:00 起（本测试的节次表），14:30 已是第 7 节内部，
     * 高度应只覆盖真实 2 小时对应的像素，而不是整整 3 行。
     */
    @Test
    fun `14点到16点半的高度明显小于三整行`() {
        val height = GridTimeAxis.heightFor(
            LocalTime.of(14, 30),
            LocalTime.of(16, 30),
            periods,
            metrics,
        )
        val threeRows = 3 * metrics.rowPx
        assertTrue(
            "跨 2 小时的考试高度($height)应小于三整行($threeRows)",
            height < threeRows,
        )
    }

    @Test
    fun `考试起始时刻的 y 落在正确的行内`() {
        // 本测试表里第 7 节从 14:00 起、45 分钟到 14:45。
        // 14:30 是 30/45 = 66.7% → 6*70 + 60*0.667 ≈ 460
        assertEquals(460f, y("14:30"), 0.6f)
    }

    @Test
    fun `跨两节的考试高度正比于真实时长`() {
        val half = GridTimeAxis.heightFor(
            LocalTime.of(9, 0),
            LocalTime.of(9, 30),
            periods,
            metrics,
        )
        val full = GridTimeAxis.heightFor(
            LocalTime.of(9, 0),
            LocalTime.of(10, 0),
            periods,
            metrics,
        )
        assertTrue("1 小时的块应比半小时高", full > half)
    }

    // ── 边界 ──────────────────────────────────────────────────────

    @Test
    fun `早于第一节课的时刻贴顶不超出`() {
        assertEquals(0f, y("06:00"), 0.01f)
    }

    @Test
    fun `晚于最后一节课的时刻不超出网格底部`() {
        val bottom = 10 * metrics.rowPx
        assertTrue("不应画到网格外", y("23:59") <= bottom + metrics.gapPx)
    }

    @Test
    fun `结束早于开始时仍给出最小高度`() {
        val h = GridTimeAxis.heightFor(
            LocalTime.of(16, 0),
            LocalTime.of(15, 0),
            periods,
            metrics,
        )
        assertTrue("异常区间也要有最小高度而不是 0", h >= metrics.cellPx * 0.5f)
    }

    @Test
    fun `节次表为空时不崩且落在网格内`() {
        val y = GridTimeAxis.yFor(LocalTime.of(14, 0), emptyList(), metrics)
        assertTrue("兜底换算也应在网格范围内", y >= 0f && y <= 10 * metrics.rowPx)
    }

    @Test
    fun `比第一节还早的考试高度不塌成负`() {
        val h = GridTimeAxis.heightFor(
            LocalTime.of(6, 0),
            LocalTime.of(7, 0),
            periods,
            metrics,
        )
        assertTrue("应给出最小高度", h > 0f)
    }
}
