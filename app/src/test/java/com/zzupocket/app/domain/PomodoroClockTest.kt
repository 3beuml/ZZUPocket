package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PomodoroClockTest {

    private val t0 = 1_700_000_000_000L

    private fun running(planned: Int = 25 * 60, startedAt: Long = t0) = TimerSnapshot(
        phase = Phase.FOCUS,
        running = true,
        startedAt = startedAt,
        plannedSeconds = planned,
    )

    @Test
    fun `剩余时间按墙钟递减`() {
        val s = running()
        assertEquals(25 * 60, PomodoroClock.remainingSeconds(s, t0))
        assertEquals(24 * 60, PomodoroClock.remainingSeconds(s, t0 + 60_000))
        // 不足一秒的零头向下取整，不会"少一秒"
        assertEquals(25 * 60 - 1, PomodoroClock.remainingSeconds(s, t0 + 1_400))
    }

    @Test
    fun `暂停期间剩余时间冻结`() {
        val paused = running().copy(running = false, pausedAt = t0 + 60_000)
        assertEquals(24 * 60, PomodoroClock.remainingSeconds(paused, t0 + 60_000))
        // 暂停 10 分钟后再看，还是 24:00
        assertEquals(24 * 60, PomodoroClock.remainingSeconds(paused, t0 + 11 * 60_000))
    }

    @Test
    fun `恢复后暂停时长被扣掉`() {
        val resumed = running().copy(
            running = true,
            pausedTotalMs = 5 * 60_000L,
            pausedAt = 0L,
        )
        val now = t0 + 10 * 60_000L
        // 过去 10 分钟，其中 5 分钟在暂停 → 实际专注 5 分钟
        assertEquals(20 * 60, PomodoroClock.remainingSeconds(resumed, now))
    }

    @Test
    fun `进度封顶在 0 到 1`() {
        val s = running(planned = 60)
        assertEquals(0f, PomodoroClock.progress(s, t0), 0.001f)
        assertEquals(0.5f, PomodoroClock.progress(s, t0 + 30_000), 0.001f)
        assertEquals(1f, PomodoroClock.progress(s, t0 + 90_000), 0.001f)
    }

    @Test
    fun `走完计划时长算到点`() {
        val s = running(planned = 60)
        assertFalse(PomodoroClock.isFinished(s, t0 + 59_000))
        assertTrue(PomodoroClock.isFinished(s, t0 + 60_000))
        assertTrue(PomodoroClock.isFinished(s, t0 + 3_600_000))
    }

    @Test
    fun `空闲状态是满的也不会被判定为到点`() {
        val idle = TimerSnapshot(phase = Phase.FOCUS, plannedSeconds = 0)
        assertFalse(PomodoroClock.isFinished(idle, t0))
        assertEquals(0, PomodoroClock.remainingSeconds(idle, t0 + 999_999))
    }

    @Test
    fun `时间格式化补零`() {
        assertEquals("00:00", PomodoroClock.format(0))
        assertEquals("00:09", PomodoroClock.format(9))
        assertEquals("01:00", PomodoroClock.format(60))
        assertEquals("90:00", PomodoroClock.format(90 * 60))
        assertEquals("00:00", PomodoroClock.format(-5))
    }

    // ── 正计时（无终点）语义 ──────────────────────────────────────────────

    @Test
    fun `无终点模式永不到点`() {
        val endless = running().copy(plannedSeconds = 0, endless = true)
        assertFalse(PomodoroClock.isFinished(endless, t0 + 3_600_000))
        assertTrue(PomodoroClock.elapsedSeconds(endless, t0 + 3_600_000) > 0)
        assertEquals(0f, PomodoroClock.progress(endless, t0 + 3_600_000), 0.001f)
    }

    @Test
    fun `planned 为 0 的旧快照也不会被判到点`() {
        // 旧版本快照没有 endless 字段（反序列化默认 false），靠 planned=0 兜底
        val legacy = running(planned = 0)
        assertFalse(PomodoroClock.isFinished(legacy, t0 + 3_600_000))
    }

    @Test
    fun `正计时大字格式化 formatElapsed`() {
        assertEquals("00:00", PomodoroClock.formatElapsed(0))
        assertEquals("00:59", PomodoroClock.formatElapsed(59))
        assertEquals("01:00", PomodoroClock.formatElapsed(60))
        assertEquals("1:01:01", PomodoroClock.formatElapsed(3661))
        assertEquals("02:05", PomodoroClock.formatElapsed(125))
        assertEquals("00:00", PomodoroClock.formatElapsed(-5))
    }
}


/**
 * 空闲态低层不变量的回归测试（B1 + A1b）。
 *
 * 历史：B1 是"结束一次专注后主按钮变成「开始短休息」，点下去真开出一段不计入
 * 统计的休息"。根因是回空闲时把 `afterFinish().next`（break）写进了空闲快照。
 *
 * A1b 之后更进一步：阶段机整个删了，休息段**没有任何入口**，所以空闲快照
 * 连 phase/round 参数都不收——相位在 `idleTimerSnapshot` 里硬编码成 FOCUS。
 * 这些断言守住"结构上开不出休息段"这个不变量。
 */
class IdleSnapshotTest {

    @Test
    fun `空闲快照的相位恒为 FOCUS`() {
        val idle = idleTimerSnapshot(plannedSeconds = 25 * 60, tagName = "高数")
        assertEquals(Phase.FOCUS, idle.phase)
        assertTrue(idle.idle)
        assertFalse(idle.running)
        assertEquals(25 * 60, idle.plannedSeconds)
    }

    @Test
    fun `空闲快照不可能带休息相位`() {
        // 无论传什么（包括空参数），相位都只能是 FOCUS —— 函数签名里根本没有 phase
        val idle = idleTimerSnapshot(plannedSeconds = 0)
        assertEquals(Phase.FOCUS, idle.phase)
        assertFalse(idle.phase.isBreak)
    }

    @Test
    fun `空闲快照保留科目与关联对象`() {
        val idle = idleTimerSnapshot(
            plannedSeconds = 0,
            tagId = 7L,
            tagName = "高数",
            contextRef = "course:194:511020",
        )
        assertEquals(7L, idle.tagId)
        assertEquals("高数", idle.tagName)
        assertEquals("course:194:511020", idle.contextRef)
        assertEquals(Phase.FOCUS, idle.phase)
    }
}