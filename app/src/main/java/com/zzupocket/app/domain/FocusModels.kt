package com.zzupocket.app.domain

import kotlinx.serialization.Serializable

/** 番茄钟的三种段落 */
enum class Phase(val dbValue: String, val label: String) {
    FOCUS("FOCUS", "专注"),
    SHORT_BREAK("SHORT_BREAK", "短休息"),
    LONG_BREAK("LONG_BREAK", "长休息"),
    ;

    val isBreak: Boolean get() = this != FOCUS

    companion object {
        fun fromDb(value: String?): Phase =
            entries.firstOrNull { it.dbValue == value } ?: FOCUS
    }
}

/** 休息的软上限（分钟）：到点只让界面变色一次，不响不震、不自动结束（D5） */
const val SHORT_BREAK_SOFT_CAP_MINUTES = 5
const val LONG_BREAK_SOFT_CAP_MINUTES = 20

/** 地点大类默认清单与顺序（D10；用户可在选择器里自定义增删，待定项 2 已确认） */
val DEFAULT_PLACE_KINDS = listOf("图书馆", "空教室", "教室", "宿舍", "自习室", "其他")

/** 休息段的计划时长 = 软上限（到点只变色，不自动结束） */
fun softCapMinutes(phase: Phase): Int =
    if (phase == Phase.LONG_BREAK) LONG_BREAK_SOFT_CAP_MINUTES else SHORT_BREAK_SOFT_CAP_MINUTES

/** 到点后怎么办（D2）：与"时长"互相独立的第二个维度 */
enum class AfterEnd(val label: String) {
    /** 停住等我：到点只提示一次，计时继续走，记录不封口 */
    HOLD("停住"),
    /** 进休息：到点封口本段，按轮次自动进休息（番茄的循环，D3） */
    BREAK("进休息"),
    ;
}

/**
 * 计时器快照 —— **唯一的状态源**，同时用于界面和通知。
 *
 * 刻意不存"剩余秒数"：只存"开始时刻 + 累计暂停时长"，
 * 剩余时间用墙钟算出来。这样进程被杀、手机休眠、系统省电都不会走偏 ——
 * 恢复时算出来的剩余时间就是真实剩余时间。
 */
@Serializable
data class TimerSnapshot(
    val phase: Phase = Phase.FOCUS,
    val running: Boolean = false,
    /** 本段开始的墙钟时刻；0 = 空闲（什么都没在跑） */
    val startedAt: Long = 0L,
    val plannedSeconds: Int = 25 * 60,
    /** 无终点（记录模式）：永不到点，计时一直走（D2）；plannedSeconds 置 0 */
    val endless: Boolean = false,
    /** 到点/软上限的提示只触发一次；随快照落盘，进程被杀恢复后不重复打扰 */
    val endNotified: Boolean = false,
    /** 到点后怎么办：停住（默认）/ 进休息（D2） */
    val afterEnd: AfterEnd = AfterEnd.HOLD,
    /** 本次提醒（D11）：到点响一声；只进快照不进 DB、不进统计（5.5） */
    val endAlertSound: Boolean = false,
    /** 地点大类标签（D10）：空 = 未记录 */
    val placeKind: String = "",
    /** 具体位置自由文本 */
    val placeDetail: String = "",
    /** 已累计的暂停时长 */
    val pausedTotalMs: Long = 0L,
    /** 本次暂停的开始时刻；0 = 当前不在暂停 */
    val pausedAt: Long = 0L,
    val tagId: Long? = null,
    val tagName: String = "",
    /** 数据库里那条"进行中"记录的 id；0 = 还没落库 */
    val sessionId: Long = 0L,
    /** 本轮已完成的专注段数，用来决定第几段之后进长休息 */
    val focusRound: Int = 0,
    /** 关联对象（课表里的一节课 / 自定义日程），空串 = 自由专注 */
    val contextRef: String = "",
) {
    val idle: Boolean get() = startedAt == 0L

    /** 暂停中（区别于"没在跑"） */
    val paused: Boolean get() = !idle && pausedAt > 0L
}

/**
 * 空闲态（什么都没在跑）的快照：**相位恒为 [Phase.FOCUS]**。
 *
 * 学习记录里「休息」只由「到点后 = 进休息」自动衔接产生（见 [PomodoroFlow] 与
 * `PomodoroEngine.onPhaseComplete`），**从不占空闲态**——空闲永远意味着"下一段
 * 从专注开始"，所以主按钮恒为「开始专注」，点下去必然开一段专注。
 *
 * 旧实现把 [PomodoroFlow.afterFinish] 的 `next` 相位写进空闲快照：结束一次
 * 专注后空闲态变成 SHORT_BREAK，主按钮跟着写成「开始短休息」，点下去又把
 * 这个 break 相位传回 `engine.start(phase = …)`，开出一段不计入任何统计的
 * 垃圾休息记录（B1）。这里**刻意不接受 phase 参数**：调用方结构上就没有
 * 再传错的机会，而不是靠界面文案兜底。
 *
 * @param plannedSeconds 下一段专注的计划时长（空闲时按钮/圆盘按它显示）
 * @param round 已完成的专注段数，决定长休息节奏；回空闲**不清零**
 */
fun idleTimerSnapshot(
    plannedSeconds: Int,
    round: Int = 0,
    tagId: Long? = null,
    tagName: String = "",
    contextRef: String = "",
): TimerSnapshot = TimerSnapshot(
    phase = Phase.FOCUS,
    running = false,
    startedAt = 0L,
    plannedSeconds = plannedSeconds,
    tagId = tagId,
    tagName = tagName,
    focusRound = round,
    contextRef = contextRef,
)

/** 纯函数的时间计算，方便单测 */
object PomodoroClock {
    /** 已专注秒数（已扣掉暂停） */
    fun elapsedSeconds(s: TimerSnapshot, now: Long): Int {
        if (s.startedAt == 0L) return 0
        val paused = pausedMs(s, now)
        val raw = now - s.startedAt - paused
        return (raw / 1000L).coerceAtLeast(0L).toInt()
    }

    fun pausedMs(s: TimerSnapshot, now: Long): Long {
        var paused = s.pausedTotalMs
        if (s.pausedAt > 0L) paused += (now - s.pausedAt).coerceAtLeast(0L)
        return paused.coerceAtLeast(0L)
    }

    fun remainingSeconds(s: TimerSnapshot, now: Long): Int {
        if (s.startedAt == 0L) return s.plannedSeconds
        return (s.plannedSeconds - elapsedSeconds(s, now)).coerceAtLeast(0)
    }

    fun progress(s: TimerSnapshot, now: Long): Float {
        if (s.plannedSeconds <= 0) return 0f
        return (elapsedSeconds(s, now).toFloat() / s.plannedSeconds.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 计划时长已经走完（不等于用户已确认结束）。
     * 无终点（endless 或 plannedSeconds=0）永不到点——修掉正计时下
     * "planned=0 一开跑就被判完成"的旧问题（5.1 第 1 行）。
     */
    fun isFinished(s: TimerSnapshot, now: Long): Boolean =
        s.startedAt != 0L && !s.endless && s.plannedSeconds > 0 && remainingSeconds(s, now) <= 0

    /** mm:ss */
    fun format(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return "%02d:%02d".format(s / 60, s % 60)
    }

    /** 正计时大字：超过 1 小时显示 h:mm:ss，否则 mm:ss */
    fun formatElapsed(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }
}

/** 完成一段之后该去哪一段，以及轮次怎么变 */
data class PhasePlan(val next: Phase, val nextRound: Int)

/**
 * 段落流转。`round` 的语义是"距离上一次长休息已经完成几个番茄"，
 * 长休息走完清零 —— 这样长休息的节奏不会因为中途关掉 App 而乱掉。
 */
object PomodoroFlow {

    fun afterFinish(finished: Phase, round: Int, longBreakEvery: Int): PhasePlan = when (finished) {
        Phase.FOCUS -> {
            val r = round + 1
            if (longBreakEvery > 0 && r >= longBreakEvery) {
                PhasePlan(Phase.LONG_BREAK, r)
            } else {
                PhasePlan(Phase.SHORT_BREAK, r)
            }
        }

        Phase.LONG_BREAK -> PhasePlan(Phase.FOCUS, 0)
        Phase.SHORT_BREAK -> PhasePlan(Phase.FOCUS, round)
    }
}

/** 一段结束时发出去的事件（界面拿它弹提示 / 响一下） */
data class PhaseEvent(
    val finished: Phase,
    val completed: Boolean,
    val next: Phase?,
)

