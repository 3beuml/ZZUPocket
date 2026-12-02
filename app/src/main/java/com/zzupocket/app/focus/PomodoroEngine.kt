package com.zzupocket.app.focus

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.zzupocket.app.data.prefs.FocusPrefs
import com.zzupocket.app.data.prefs.FocusPrefsStore
import com.zzupocket.app.data.repo.FocusRepository
import com.zzupocket.app.domain.AfterEnd
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.PhaseEvent
import com.zzupocket.app.domain.softCapMinutes
import com.zzupocket.app.domain.PomodoroClock
import com.zzupocket.app.domain.PomodoroFlow
import com.zzupocket.app.domain.TimerSnapshot
import com.zzupocket.app.domain.idleTimerSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 界面直接消费的状态：快照 + 每半秒刷新的剩余时间 */
data class TimerUi(
    val snapshot: TimerSnapshot = TimerSnapshot(),
    val remainingSeconds: Int = 0,
    val elapsedSeconds: Int = 0,
    val progress: Float = 0f,
    /** 计划时长已经走完，等用户处理 */
    val reachedZero: Boolean = false,
    /** 忘停面板（D14）：恢复时检测到疑似忘停，只置一次；任何收尾动作都会清掉 */
    val forgotStop: Boolean = false,
) {
    val idle: Boolean get() = snapshot.idle
    val running: Boolean get() = !snapshot.idle && snapshot.running
    val paused: Boolean get() = snapshot.paused
    val phase: Phase get() = snapshot.phase
    /** 记录模式（无终点）：永不到点，计时一直走 */
    val endless: Boolean get() = snapshot.endless
}

/**
 * 番茄钟引擎（单例）。
 *
 * 设计要点：
 *  1. **唯一状态源是一份持久化快照**（开始时刻 + 累计暂停），剩余时间用墙钟算。
 *     所以进程被杀、手机深度休眠、系统省电限频都不会让计时走偏。
 *  2. 所有协程都跑在主线程上（`Dispatchers.Main.immediate`），天然串行，不用锁。
 *  3. 计时器到点时由 [ticker] 触发段落流转；如果进程在到点前就被杀了，
 *     恢复后第一帧就会算出"早就到点了"，于是立刻补上这次流转。
 */
class PomodoroEngine(
    private val context: Context,
    private val prefs: FocusPrefsStore,
    private val repo: FocusRepository,
    private val notifier: PomodoroNotifications,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(TimerUi())
    val state: StateFlow<TimerUi> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PhaseEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PhaseEvent> = _events.asSharedFlow()

    @Volatile
    private var cachedPrefs: FocusPrefs = FocusPrefs()

    private var ticker: Job? = null
    private var restored = false

    init {
        scope.launch {
            prefs.flow.collect { cachedPrefs = it }
        }
    }

    /**
     * 给前台服务用（非挂起，通知里要显示轮次）。
     *
     * A1 删掉了「长休间隔」这个用户设置（它是番茄循环的配置项），但阶段机本身
     * 还留着——到点进休息（`AfterEnd.BREAK`）仍是可达路径。所以这里返回原默认值
     * 4，作为**固定的内部节奏**，不再可配。等 A1b 把阶段机整体删掉时，这个方法和
     * `PomodoroFlow` 一起消失。
     */
    fun longBreakEvery(): Int = LONG_BREAK_EVERY

    fun prefsSnapshot(): FocusPrefs = cachedPrefs

    // ── 恢复 ────────────────────────────────────────────────────────────

    /**
     * 进程启动时调用一次。
     *
     * 上次进程被杀时，进行中的那条数据库记录 endedAt 还是 0；
     * 如果它还对应着快照里那一段，就留着继续用；对不上的残留记录直接收尾封存。
     */
    suspend fun restore() {
        if (restored) return
        restored = true
        cachedPrefs = prefs.current()
        val nowMs = now()
        val snapshot = prefs.snapshot()

        // 上次进程被杀时留下的"进行中"记录：对不上快照的一律封存，
        // 能对上快照的那一条留着接着跑。
        repo.closeUnfinished(nowMs, exceptId = snapshot.sessionId)

        if (snapshot.idle) {
            _state.value = idleUi(round = 0, tagId = null, tagName = "", contextRef = "")
            prefs.clearSnapshot()
            return
        }

        if (snapshot.sessionId > 0 && !repo.exists(snapshot.sessionId)) {
            // 记录已经不存在了（比如用户清理过数据），干净地收场
            _state.value = idleUi(snapshot.focusRound, snapshot.tagId, snapshot.tagName, snapshot.contextRef)
            prefs.clearSnapshot()
            return
        }

        applySnapshot(snapshot)
        startTicker()
        ensureService()

        // 忘停检测（D14/4.3）：>6h 或区间覆盖某天凌晨 4 点；阈值只决定要不要提醒，不限制编辑
        val forgot = now() - snapshot.startedAt > FORGOT_STOP_THRESHOLD_MS ||
            FocusStats.dayKey(snapshot.startedAt) != FocusStats.dayKey(now())
        if (forgot) {
            _state.value = _state.value.copy(forgotStop = true)
        }
    }

    // ── 外部操作 ────────────────────────────────────────────────────────

    /**
     * 开始一段计时。[durationMinutes] 为 null = 不限（记录模式，永不到点）；
     * [afterEnd] 决定到点后停住继续走还是封口进休息（D2）。默认不限 + 停住。
     */
    fun start(
        phase: Phase = Phase.FOCUS,
        tagId: Long? = null,
        tagName: String = "",
        contextRef: String = "",
        durationMinutes: Int? = null,
        afterEnd: AfterEnd = AfterEnd.HOLD,
        placeKind: String = "",
        placeDetail: String = "",
    ) {
        if (!_state.value.idle) return
        scope.launch {
            beginPhase(
                phase = phase,
                tagId = tagId,
                tagName = tagName,
                contextRef = contextRef,
                round = _state.value.snapshot.focusRound,
                plannedSeconds = durationMinutes?.coerceAtLeast(1)?.times(60) ?: 0,
                endless = durationMinutes == null,
                afterEnd = afterEnd,
                placeKind = placeKind,
                placeDetail = placeDetail,
            )
        }
    }

    /** 从"刚刚结束一段"的提示里直接开始下一段 */
    fun startNext() {
        if (!_state.value.idle) return
        val s = _state.value.snapshot
        start(phase = s.phase, tagId = s.tagId, tagName = s.tagName, contextRef = s.contextRef)
    }

    fun pause() {
        val s = _state.value.snapshot
        if (s.idle || !s.running) return
        val nowMs = now()
        val updated = s.copy(running = false, pausedAt = nowMs)
        applySnapshot(updated)
        scope.launch { prefs.saveSnapshot(updated) }
    }

    fun resume() {
        val s = _state.value.snapshot
        if (s.idle || s.running) return
        val nowMs = now()
        val extra = if (s.pausedAt > 0) (nowMs - s.pausedAt).coerceAtLeast(0L) else 0L
        val updated = s.copy(
            running = true,
            pausedTotalMs = s.pausedTotalMs + extra,
            pausedAt = 0L,
        )
        applySnapshot(updated)
        scope.launch {
            prefs.saveSnapshot(updated)
            ensureService()
        }
        startTicker()
    }

    /** 跳过当前这一段：记录成"没走完"，直接开始下一段 */
    fun skip() {
        val s = _state.value.snapshot
        if (s.idle) return
        scope.launch {
            val nowMs = now()
            repo.finishSession(
                id = s.sessionId,
                endedAt = nowMs,
                actualSeconds = PomodoroClock.elapsedSeconds(s, nowMs),
                completed = false,
            )
            val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, LONG_BREAK_EVERY)
            beginPhase(
                plan.next, s.tagId, s.tagName, s.contextRef, plan.nextRound,
                plannedSeconds = if (plan.next.isBreak) softCapMinutes(plan.next) else 0,
                endless = !plan.next.isBreak,
            )
        }
    }

    /**
     * 放弃当前这一段：记录成中断，回到空闲。
     *
     * 回空闲时**不传 next 相位**（见 [goIdle]）：结束什么段都好，下一段永远是
     * 专注。`afterFinish` 仍要算——它给出的 [PhasePlan.nextRound] 决定长休息
     * 节奏，只是 next 相位不再有机会污染空闲快照。
     */
    fun stop() {
        val s = _state.value.snapshot
        if (s.idle) return
        scope.launch {
            val nowMs = now()
            val actual = PomodoroClock.elapsedSeconds(s, nowMs)
            repo.finishSession(s.sessionId, nowMs, actual, completed = false)
            _events.tryEmit(PhaseEvent(s.phase, completed = false, next = null))
            val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, LONG_BREAK_EVERY)
            goIdle(plan.nextRound, s.tagId, s.tagName, s.contextRef)
        }
    }

    /** 临时加时（"我再多写 5 分钟"）；不限时（无终点）没有加时概念，忽略 */
    fun extend(minutes: Int) {
        val s = _state.value.snapshot
        if (s.idle || minutes <= 0 || s.endless) return
        // 已到点提示过再延长 → 回到未到点状态，下次到点会再提示一次
        val updated = s.copy(plannedSeconds = s.plannedSeconds + minutes * 60, endNotified = false)
        applySnapshot(updated)
        scope.launch { prefs.saveSnapshot(updated) }
    }

    /** 计时中调本次时长：null = 不限；缩短可能立即"到点"，会正常触发一次性提示 */
    fun setDuration(minutes: Int?) {
        val s = _state.value.snapshot
        if (s.idle) return
        val updated = if (minutes == null) {
            s.copy(endless = true, plannedSeconds = 0, endNotified = false)
        } else {
            s.copy(endless = false, plannedSeconds = minutes.coerceAtLeast(1) * 60, endNotified = false)
        }
        applySnapshot(updated)
        scope.launch { prefs.saveSnapshot(updated) }
    }

    /** 计时中改"到点后"；已到点的不回溯（继续走，不打断当前记录） */
    fun setAfterEnd(afterEnd: AfterEnd) {
        val s = _state.value.snapshot
        if (s.idle || PomodoroClock.isFinished(s, now())) return
        val updated = s.copy(afterEnd = afterEnd)
        applySnapshot(updated)
        scope.launch { prefs.saveSnapshot(updated) }
    }

    /** 休息中点「继续学习」：封口休息段，无缝开新的一段专注（默认不限+停住，D5/4.7） */
    fun resumeFromBreak() {
        val s = _state.value.snapshot
        if (s.idle || !s.phase.isBreak) return
        scope.launch {
            val nowMs = now()
            repo.finishSession(
                id = s.sessionId,
                endedAt = nowMs,
                actualSeconds = PomodoroClock.elapsedSeconds(s, nowMs),
                completed = false,
                pausedTotalMs = s.pausedTotalMs,
            )
            val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, LONG_BREAK_EVERY)
            beginPhase(
                Phase.FOCUS, s.tagId, s.tagName, s.contextRef, plan.nextRound,
                plannedSeconds = 0, endless = true, afterEnd = AfterEnd.HOLD,
            )
        }
    }

    /**
     * 换科目（D8/4.2）：显式动作——旧段当秒封口、新段无缝接上，计时不停。
     * 边界由批次 0 的 [FocusSegments.splitMidSession] 计算：运行中=now，暂停中=pausedAt
     * 且新段继承暂停；节奏不变——新段计划 = 剩余时间（到点时刻与原计划相同）。
     */
    fun changeSubject(tagId: Long?, tagName: String) {
        val s = _state.value.snapshot
        if (s.idle || s.phase.isBreak) return // 休息中不换科目（4.7）
        scope.launch {
            val boundary = FocusSegments.splitMidSession(
                startedAt = s.startedAt,
                now = now(),
                pausedTotalMs = s.pausedTotalMs,
                pausedAt = s.pausedAt,
            )
            val remaining = if (s.endless) 0 else (s.plannedSeconds - boundary.sealed.actualSeconds).coerceAtLeast(1)
            repo.finishSession(
                id = s.sessionId,
                endedAt = boundary.sealed.endedAt,
                actualSeconds = boundary.sealed.actualSeconds,
                completed = false,
                pausedTotalMs = s.pausedTotalMs,
            )
            beginPhase(
                phase = Phase.FOCUS,
                tagId = tagId,
                tagName = tagName,
                contextRef = "", // 换科目后清空课表关联（4.7）
                round = s.focusRound,
                plannedSeconds = remaining,
                endless = s.endless,
                afterEnd = s.afterEnd,
                cancelDoneNotification = false, // 计时不中断，也不动常驻通知
                startedAtOverride = boundary.newStartedAt,
                pausedAtOverride = boundary.newPausedAt,
            )
        }
    }

    /** 本次提醒（D11）：到点是否响一声；只改当前快照，不落库不进统计 */
    fun setEndAlertSound(enabled: Boolean) {
        val s = _state.value.snapshot
        if (s.idle) return
        val updated = s.copy(endAlertSound = enabled)
        applySnapshot(updated)
        scope.launch { prefs.saveSnapshot(updated) }
    }

    // ── 忘停面板（D14/4.3，批次 4） ────────────────────────────────────────

    /** 忘停 · 就这样：按当前时刻封口 */
    fun resolveForgotStopKeep() = resolveForgotStop(endMs = now())

    /** 忘停 · 改时间：按编辑后的结束时刻封口（未来时刻由封口口径自然钳住） */
    fun resolveForgotStopEdit(endMs: Long) = resolveForgotStop(endMs = endMs)

    /** 忘停 · 丢弃：整条记录删除 */
    fun resolveForgotStopDiscard() {
        val s = _state.value.snapshot
        if (s.idle) return
        scope.launch {
            repo.deleteSession(s.sessionId)
            val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, LONG_BREAK_EVERY)
            goIdle(plan.nextRound, s.tagId, s.tagName, s.contextRef)
        }
    }

    /** 公共路径：按给定结束时刻封口（暂停中封在 pausedAt，同换科目口径）并回空闲 */
    private fun resolveForgotStop(endMs: Long) {
        val s = _state.value.snapshot
        if (s.idle) return
        scope.launch {
            val sealed = FocusSegments.sealAt(s.startedAt, endMs, s.pausedTotalMs, s.pausedAt)
            repo.finishSession(
                id = s.sessionId,
                endedAt = sealed.endedAt,
                actualSeconds = sealed.actualSeconds,
                completed = false,
                pausedTotalMs = s.pausedTotalMs,
            )
            val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, LONG_BREAK_EVERY)
            goIdle(plan.nextRound, s.tagId, s.tagName, s.contextRef)
        }
    }

    /** 改地点（D10 显式动作，防误触）；休息中不提供（人还在原地，4.7） */
    fun changePlace(placeKind: String, placeDetail: String) {
        val s = _state.value.snapshot
        if (s.idle || s.phase.isBreak) return
        val updated = s.copy(placeKind = placeKind.trim(), placeDetail = placeDetail.trim())
        applySnapshot(updated)
        scope.launch {
            prefs.saveSnapshot(updated)
            prefs.setLastPlace(updated.placeKind, updated.placeDetail)
        }
    }

    // ── 内部 ────────────────────────────────────────────────────────────

    private suspend fun beginPhase(
        phase: Phase,
        tagId: Long?,
        tagName: String,
        contextRef: String,
        round: Int,
        plannedSeconds: Int = softCapMinutes(phase),
        endless: Boolean = plannedSeconds <= 0,
        afterEnd: AfterEnd = AfterEnd.HOLD,
        placeKind: String = "",
        placeDetail: String = "",
        cancelDoneNotification: Boolean = true,
        /** 换科目（4.2）：新段从边界时刻起步；0 = 正常取 now */
        startedAtOverride: Long = 0L,
        /** 换科目暂停中：新段继承暂停（pausedAt 不能丢）；0 = 不在暂停 */
        pausedAtOverride: Long = 0L,
    ) {
        val startedAt = if (startedAtOverride > 0L) startedAtOverride else now()
        val planned = plannedSeconds
        // 地点（D10）：能带就带，没带就沿用上次；仍为空 → 未记录
        val effectivePlaceKind = placeKind.ifBlank { cachedPrefs.lastPlaceKind }
        val effectivePlaceDetail = if (placeKind.isBlank()) cachedPrefs.lastPlaceDetail else placeDetail
        // 从课表/日程直接开计时的话只有名字、还没有标签 —— 在这里补建一次，
        // 免得统计里出现一堆"有名字但没标签"的记录。
        val resolvedTagId = tagId ?: tagName.takeIf { it.isNotBlank() }
            ?.let { repo.ensureTag(it)?.id }
        val sessionId = repo.startSession(
            phase = phase,
            tagId = resolvedTagId,
            tagName = tagName,
            plannedSeconds = planned,
            startedAt = startedAt,
            contextRef = contextRef,
        )
        val inheritedPaused = pausedAtOverride > 0L
        val snapshot = TimerSnapshot(
            phase = phase,
            running = !inheritedPaused,
            startedAt = startedAt,
            plannedSeconds = planned,
            endless = endless,
            afterEnd = afterEnd,
            pausedAt = pausedAtOverride,
            placeKind = effectivePlaceKind,
            placeDetail = effectivePlaceDetail,
            tagId = resolvedTagId,
            tagName = tagName,
            sessionId = sessionId,
            focusRound = round,
            contextRef = contextRef,
        )
        applySnapshot(snapshot)
        prefs.saveSnapshot(snapshot)
        if (phase == Phase.FOCUS && tagName.isNotBlank()) {
            prefs.rememberTag(resolvedTagId, tagName)
        }
        if (effectivePlaceKind.isNotBlank()) {
            prefs.setLastPlace(effectivePlaceKind, effectivePlaceDetail)
        }
        // 只有用户主动开始/跳过才撤上一条的完成通知；自动衔接不撤，
        // 否则刚发出去的完成通知会被自己秒撤（5.2.1 的竞态）。
        if (cancelDoneNotification) {
            notifier.cancelAlarm()
        }
        startTicker()
        ensureService()
    }

    private fun applySnapshot(snapshot: TimerSnapshot) {
        val nowMs = now()
        _state.value = TimerUi(
            snapshot = snapshot,
            remainingSeconds = PomodoroClock.remainingSeconds(snapshot, nowMs),
            elapsedSeconds = PomodoroClock.elapsedSeconds(snapshot, nowMs),
            progress = PomodoroClock.progress(snapshot, nowMs),
            reachedZero = PomodoroClock.isFinished(snapshot, nowMs),
        )
    }

    /**
     * 空闲态快照。
     *
     * 相位**恒为 FOCUS**：休息只在「到点后 = 进休息」时由引擎自动衔接
     * （[onPhaseComplete] → `beginPhase`），从不进入空闲态。所以这里刻意
     * 不收 `next` 参数——旧实现把 `afterFinish().next`（结束专注后是 break）
     * 写进空闲快照，导致主按钮变成「开始短休息」、点下去真开一段休息（B1）。
     * 把相位钉在唯一可能值上，而不是在 UI 文案或调用点逐个打补丁。
     */
    private fun idleUi(
        round: Int,
        tagId: Long?,
        tagName: String,
        contextRef: String,
    ): TimerUi {
        // 空闲态下一段永远是专注（不限时），按钮/圆盘按 0 显示"不限"
        val planned = 0
        return TimerUi(
            snapshot = idleTimerSnapshot(
                plannedSeconds = planned,
                round = round,
                tagId = tagId,
                tagName = tagName,
                contextRef = contextRef,
            ),
            remainingSeconds = planned,
            progress = 0f,
            reachedZero = false,
        )
    }

    /** 回到空闲：[round] 保留（长休息节奏不因中途结束而错乱），相位见 [idleUi] */
    private suspend fun goIdle(
        round: Int,
        tagId: Long?,
        tagName: String,
        contextRef: String,
    ) {
        _state.value = idleUi(round, tagId, tagName, contextRef)
        prefs.clearSnapshot()
        ticker?.cancel()
        ticker = null
        stopService()
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val ui = _state.value
                if (ui.idle) break
                applySnapshot(ui.snapshot)
                val fresh = _state.value
                if (fresh.running && fresh.reachedZero && !fresh.snapshot.endNotified) {
                    onPhaseComplete()
                }
                delay(TICK_MS)
            }
            ticker = null
        }
    }

    /**
     * 到点（[TimerSnapshot.endNotified] 保证只触发一次）。
     *
     * - **停住**（D2）：只提示一次，计时**继续走**，记录不封口；
     * - **进休息**：按计划时长封口本段（走了 25 分钟就是 25 分钟，中途进程被杀过也不多算），
     *   按轮次自动进休息——休息是另一段正计时，计划时长 = 软上限（到点只变色一次）。
     */
    private suspend fun onPhaseComplete() {
        val s = _state.value.snapshot
        if (s.idle || s.endNotified) return
        val nowMs = now()

        if (s.afterEnd == AfterEnd.BREAK) {
            repo.finishSession(s.sessionId, nowMs, s.plannedSeconds, completed = true)
            if (cachedPrefs.vibrateOnDone) {
                notifier.vibrateOnce()
            }
            val plan = PomodoroFlow.afterFinish(s.phase, s.focusRound, LONG_BREAK_EVERY)
            // 休息已自动开始，完成通知不再挂"开始下一段"的按钮
            _events.tryEmit(PhaseEvent(s.phase, completed = true, next = null))
            notifier.notifyPhaseDone(s.phase, null, s.tagName, sound = s.endAlertSound)
            beginPhase(
                plan.next, s.tagId, s.tagName, s.contextRef, plan.nextRound,
                plannedSeconds = softCapMinutes(plan.next),
                endless = false,
                afterEnd = AfterEnd.HOLD,
                cancelDoneNotification = false,
            )
        } else {
            val updated = s.copy(endNotified = true)
            applySnapshot(updated)
            prefs.saveSnapshot(updated)
            // 休息段到点只变色（D5：不响不震），不轻震
            if (!s.phase.isBreak && cachedPrefs.vibrateOnDone) {
                notifier.vibrateOnce()
            }
            if (s.endAlertSound) {
                notifier.notifyEndPinged(s.tagName)
            }
            _events.tryEmit(PhaseEvent(s.phase, completed = true, next = null))
        }
    }

    private fun ensureService() {
        if (_state.value.idle) return
        val intent = Intent(context, PomodoroService::class.java).setAction(PomodoroService.ACTION_SYNC)
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    private fun stopService() {
        runCatching { context.stopService(Intent(context, PomodoroService::class.java)) }
    }

    private companion object {
        const val TICK_MS = 500L
        const val FORGOT_STOP_THRESHOLD_MS = 6 * 60 * 60 * 1000L

        /**
         * 长休息节奏：A1 之后不再是用户设置，固定为"每 4 段专注进一次长休息"。
         * 这是番茄工作法的原版节奏，也是本项目一直以来的默认值。
         */
        const val LONG_BREAK_EVERY = 4
    }
}
