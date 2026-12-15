package com.zzupocket.app.ui.today

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [TodayTimeline.visibleEntries] 的测试（方案 C：时间轴只画"还没结束的"）。
 *
 * 这个过滤修的是一个用户实际报上来的问题：今天课上完了，首页时间轴仍列着
 * 那几节已上完的课，而顶部提示同时写着「今天的课已上完」——自相矛盾。
 *
 * 关键边界是「正在上的课不能一起被过滤」，它恰恰是最该看到的一条。
 */
class TodayTimelineVisibleTest {

    private fun course(startMin: Int, endMin: Int, title: String = "课") = TimelineEntry(
        kind = TimelineKind.COURSE,
        startMin = startMin,
        endMin = endMin,
        title = title,
    )

    private fun focus(startMin: Int, endMin: Int) = TimelineEntry(
        kind = TimelineKind.FOCUS,
        startMin = startMin,
        endMin = endMin,
        title = "专注",
    )

    private fun gap(startMin: Int, endMin: Int) = TimelineEntry(
        kind = TimelineKind.GAP,
        startMin = startMin,
        endMin = endMin,
    )

    // ── 核心场景 ──────────────────────────────────────────────────

    @Test
    fun `课上完后时间轴上不再有已结束的课`() {
        val entries = listOf(
            course(8 * 60, 9 * 60 + 40, "示例实验课"),
            course(10 * 60, 11 * 60 + 40, "示例课程 A"),
        )
        // 现在是 18:00，两节课都早结束了
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 18 * 60)
        assertTrue("课已全部上完，时间轴应为空", visible.isEmpty())
    }

    @Test
    fun `正在上的课必须保留`() {
        val entries = listOf(
            course(8 * 60, 9 * 60 + 40, "已结束的"),
            course(14 * 60, 15 * 60 + 40, "正在上的"),
        )
        // 现在是 14:30，第二节正在上
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 14 * 60 + 30)
        assertEquals(1, visible.size)
        assertEquals("正在上的", visible.first().title)
    }

    @Test
    fun `还没开始的课保留`() {
        val entries = listOf(course(19 * 60, 20 * 60, "晚上的课"))
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 10 * 60)
        assertEquals(1, visible.size)
    }

    @Test
    fun `恰好在下课时刻时该课视为已结束`() {
        // 10:00 下课、现在正好 10:00 → 已结束（左闭右开语义）
        val entries = listOf(course(9 * 60, 10 * 60))
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 10 * 60)
        assertTrue("下课时刻即视为结束", visible.isEmpty())
    }

    @Test
    fun `下课前一分钟仍算正在上`() {
        val entries = listOf(course(9 * 60, 10 * 60))
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 10 * 60 - 1)
        assertEquals(1, visible.size)
    }

    // ── 其它类型 ──────────────────────────────────────────────────

    @Test
    fun `空档永远不画`() {
        val entries = listOf(gap(12 * 60, 13 * 60))
        assertTrue(TodayTimeline.visibleEntries(entries, nowMin = 10 * 60).isEmpty())
    }

    @Test
    fun `专注记录不受时间过滤影响`() {
        // 专注是"已经发生且值得回顾"的事，与课程语义不同，哪怕在很久以前也要留着
        val entries = listOf(focus(8 * 60, 8 * 60 + 25))
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 18 * 60)
        assertEquals(1, visible.size)
        assertEquals(TimelineKind.FOCUS, visible.first().kind)
    }

    @Test
    fun `混合场景只过滤已结束的课`() {
        val entries = listOf(
            course(8 * 60, 9 * 60, "早课"),
            gap(9 * 60, 10 * 60),
            focus(9 * 60 + 10, 9 * 60 + 35),
            course(14 * 60, 15 * 60, "下午课"),
        )
        // 现在 12:00：早课已结束，下午课未开始，专注保留，空档不画
        val visible = TodayTimeline.visibleEntries(entries, nowMin = 12 * 60)
        assertEquals("应剩 1 节课 + 1 条专注", 2, visible.size)
        assertTrue(visible.any { it.title == "下午课" })
        assertTrue(visible.any { it.kind == TimelineKind.FOCUS })
    }

    @Test
    fun `空输入返回空`() {
        assertTrue(TodayTimeline.visibleEntries(emptyList(), nowMin = 12 * 60).isEmpty())
    }
}
