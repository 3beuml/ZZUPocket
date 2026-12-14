package com.zzupocket.app.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.repo.TodayTimetable
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.WakeDayPart
import com.zzupocket.app.domain.WakeTierSetting
import com.zzupocket.app.domain.formatMinuteOfDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 起床闹钟 / 明日预告 / 上课免打扰的调度器。
 *
 * 与 [com.zzupocket.app.reminder.ClassReminderScheduler] **完全独立**：
 * 那边是"课前提醒"，这里三件事各占一个独立的 PendingIntent（不同 requestCode），
 * 互不覆盖，也绝不碰那边的闹钟槽。
 *
 * 三种闹钟：
 *  - WAKE：到最早一节课对应的起床时刻响铃（`setAlarmClock`，免 Doze、状态栏可见）；
 *  - PREVIEW：每晚固定时刻推一条「明日第一节课」；
 *  - DND：在每个免打扰窗口的边界开/关勿扰，触发后重排下一个边界形成链。
 *
 * 只读本地课表缓存，不联网；无课 / 假期时对应闹钟直接撤销。
 */
object AutomationScheduler {

    const val ACTION_WAKE_FIRE = "com.zzupocket.app.automation.WAKE_FIRE"
    const val ACTION_PREVIEW_FIRE = "com.zzupocket.app.automation.PREVIEW_FIRE"
    const val ACTION_DND_FIRE = "com.zzupocket.app.automation.DND_FIRE"
    const val ACTION_RESCHEDULE = "com.zzupocket.app.automation.RESCHEDULE"

    const val EXTRA_TURN_ON = "turn_on"
    const val EXTRA_WINDOW_KEY = "window_key"
    const val EXTRA_PART = "part"
    const val EXTRA_FROM_EXAM = "from_exam"
    const val EXTRA_WAKE_TITLE = "wake_title"
    const val EXTRA_WAKE_TIME = "wake_time"
    const val EXTRA_WAKE_PLACE = "wake_place"

    private const val REQ_WAKE_MORNING = 7401
    private const val REQ_WAKE_AFTERNOON = 7404
    private const val REQ_WAKE_EVENING = 7405
    private const val REQ_PREVIEW = 7402
    private const val REQ_DND = 7403
    private const val TAG = "AutomationScheduler"

    private fun reqWake(part: com.zzupocket.app.domain.WakeDayPart): Int = when (part) {
        com.zzupocket.app.domain.WakeDayPart.MORNING -> REQ_WAKE_MORNING
        com.zzupocket.app.domain.WakeDayPart.AFTERNOON -> REQ_WAKE_AFTERNOON
        com.zzupocket.app.domain.WakeDayPart.EVENING -> REQ_WAKE_EVENING
    }

    private val mutex = Mutex()
    private var lastUptime = 0L
    private const val DEDUP_MS = 1_000L

    /** 确定性重排（设置开关等）：总执行，仅串行。 */
    suspend fun reschedule(context: Context) {
        mutex.withLock {
            lastUptime = SystemClock.elapsedRealtime()
            doReschedule(context.applicationContext)
        }
    }

    /** 补偿性重排（生命周期 / 系统事件）：短窗口内合并成一次。 */
    fun rescheduleAsync(context: Context) {
        CoroutineScope(Dispatchers.Default + SupervisorJob()).launch {
            runCatching {
                mutex.withLock {
                    val uptime = SystemClock.elapsedRealtime()
                    if (uptime - lastUptime < DEDUP_MS) return@withLock
                    lastUptime = uptime
                    doReschedule(context.applicationContext)
                }
            }.onFailure { Log.w(TAG, "重排自动化失败", it) }
        }
    }

    private suspend fun doReschedule(context: Context) {
        val prefs = runCatching { AppGraph.uiPrefsStore.flow.first() }.getOrNull() ?: return
        val periods = runCatching { AppGraph.scheduleRepository.periods() }
            .getOrDefault(emptyList())
            .associateBy { it.indexNo }
        val exams = runCatching { AppGraph.examRepository.cachedExams() }.getOrDefault(emptyList())
        val now = System.currentTimeMillis()

        scheduleWake(context, prefs, periods, exams, now)
        schedulePreview(context, prefs, now)
        scheduleDnd(context, prefs, periods, now)
    }

    // ── 起床 ───────────────────────────────────────────────────────────

    private suspend fun scheduleWake(
        context: Context,
        prefs: UiPrefs,
        periods: Map<Int, Period>,
        exams: List<Exam>,
        now: Long,
    ) {
        val anyTier = prefs.wakeTierSettings.values.any { it.enabled }
        if (!anyTier && !prefs.examWakeEnabled) {
            WakeDayPart.entries.forEach { cancelWake(context, it) }
            return
        }
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

        // 三个时段各自找「下一个起床点」：一旦某时段找到最近的，就不再往后看它
        val pending = LinkedHashMap<WakeDayPart, WakePlanner.Plan>()
        for (offset in 0 until 14) {
            if (pending.size == WakeDayPart.entries.size) break
            val date = today.plusDays(offset.toLong())
            val sessions = runCatching {
                TodayTimetable.sessionsOn(AppGraph.scheduleRepository, AppGraph.uiPrefsStore, date)
            }.getOrDefault(emptyList())
            val plans = WakePlanner.plansFor(
                date = date,
                sessions = sessions,
                exams = exams,
                periods = periods,
                tiers = prefs.wakeTierSettings,
                examWakeEnabled = prefs.examWakeEnabled,
                examLeadMinutes = prefs.examWakeLeadMinutes,
                zone = zone,
            )
            for ((part, plan) in plans) {
                if (pending[part] == null && plan.wakeAt > now + 1_000L) pending[part] = plan
            }
        }

        for (part in WakeDayPart.entries) {
            val plan = pending[part]
            if (plan != null) armWake(context, part, plan) else cancelWake(context, part)
        }
    }

    private fun wakeIntent(
        context: Context,
        part: WakeDayPart,
        plan: WakePlanner.Plan? = null,
    ): PendingIntent {
        val intent = Intent(context, AutomationReceiver::class.java)
            .setAction(ACTION_WAKE_FIRE)
            .putExtra(EXTRA_PART, part.name)
        if (plan != null) {
            intent.putExtra(EXTRA_FROM_EXAM, plan.fromExam)
                .putExtra(EXTRA_WAKE_TITLE, plan.title)
                .putExtra(EXTRA_WAKE_TIME, plan.timeText)
                .putExtra(EXTRA_WAKE_PLACE, plan.place)
        }
        return PendingIntent.getBroadcast(
            context, reqWake(part), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun armWake(context: Context, part: WakeDayPart, plan: WakePlanner.Plan) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val showIntent = PendingIntent.getActivity(
            context, reqWake(part),
            Intent(context, com.zzupocket.app.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val operation = wakeIntent(context, part, plan)
        runCatching { am.cancel(operation) }
        // setAlarmClock 不需要 SCHEDULE_EXACT_ALARM，Doze 也生效，且状态栏显示闹钟图标
        runCatching {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(plan.wakeAt, showIntent), operation)
        }.onFailure { Log.w(TAG, "设置${part.label}起床闹钟失败", it) }
    }

    fun cancelWake(context: Context, part: WakeDayPart) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(wakeIntent(context, part)) }
    }

    // ── 明日预告 ───────────────────────────────────────────────────────

    private fun schedulePreview(context: Context, prefs: UiPrefs, now: Long) {
        if (!prefs.tomorrowPreviewEnabled) {
            cancelPreview(context)
            return
        }
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        var at = WakePlanner.epochOf(today, prefs.tomorrowPreviewMinute, zone)
        if (at <= now + 1_000L) at = WakePlanner.epochOf(today.plusDays(1), prefs.tomorrowPreviewMinute, zone)
        val operation = fireIntent(context, REQ_PREVIEW, ACTION_PREVIEW_FIRE, mutable = true)
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(operation) }
        runCatching {
            if (canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }.onFailure { Log.w(TAG, "设置明日预告失败", it) }
    }

    fun cancelPreview(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(fireIntent(context, REQ_PREVIEW, ACTION_PREVIEW_FIRE, mutable = true)) }
    }

    // ── 免打扰 ─────────────────────────────────────────────────────────

    private suspend fun scheduleDnd(
        context: Context,
        prefs: UiPrefs,
        periods: Map<Int, Period>,
        now: Long,
    ) {
        val controller = AppGraph.dndController
        val store = AppGraph.uiPrefsStore
        if (!prefs.dndAutoEnabled || !controller.hasAccess()) {
            // 功能关掉 / 没权限：若之前是我们开的勿扰，先还原，免得卡在勿扰
            reconcileOwnedDnd(context, controller, store, forceRestore = true)
            cancelDnd(context)
            return
        }
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val nowMin = Instant.ofEpochMilli(now).atZone(zone)
            .toLocalTime().let { it.hour * 60 + it.minute }

        // 先同步取好未来 14 天的窗口放在只读映射里，再交给纯函数挑选下一个边界
        val cache = HashMap<LocalDate, List<DndPlanner.Window>>()
        for (offset in 0 until 14) {
            val date = today.plusDays(offset.toLong())
            val sessions = runCatching {
                TodayTimetable.sessionsOn(AppGraph.scheduleRepository, AppGraph.uiPrefsStore, date)
            }.getOrDefault(emptyList())
            cache[date] = DndPlanner.windowsFor(sessions, periods)
        }

        // 对账：若当前不在任何窗口内、而勿扰是我们开的 → 说明闹钟丢了（重启/省电），还原
        val todayWindows = cache[today].orEmpty()
        if (!DndPlanner.isInside(todayWindows, nowMin)) {
            reconcileOwnedDnd(context, controller, store, forceRestore = false)
        }

        val next = DndPlanner.nextBoundary(now, today, { date -> cache[date].orEmpty() }, zone)
            ?: run {
                cancelDnd(context)
                return
            }
        armDnd(context, next.date, next.atMin, next.turnOn)
    }

    private fun armDnd(context: Context, date: LocalDate, atMin: Int, turnOn: Boolean) {
        val zone = ZoneId.systemDefault()
        val at = WakePlanner.epochOf(date, atMin, zone)
        val intent = Intent(context, AutomationReceiver::class.java)
            .setAction(ACTION_DND_FIRE)
            .putExtra(EXTRA_TURN_ON, turnOn)
            .putExtra(EXTRA_WINDOW_KEY, "$date|$atMin|${if (turnOn) "on" else "off"}")
        val pi = PendingIntent.getBroadcast(
            context, REQ_DND, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(pi) }
        runCatching {
            if (canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }.onFailure { Log.w(TAG, "设置免打扰边界失败", it) }
    }

    fun cancelDnd(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, AutomationReceiver::class.java).setAction(ACTION_DND_FIRE)
        val pi = PendingIntent.getBroadcast(
            context, REQ_DND, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { am.cancel(pi) }
    }

    /**
     * 把「我们开的勿扰」还原。
     *
     * @param forceRestore 功能被关掉时强制还原；否则仅在「当前不在任何课程窗口内」时还原，
     *   避免上课中途打开 App 把勿扰关掉。
     */
    private suspend fun reconcileOwnedDnd(
        context: Context,
        controller: DndController,
        store: com.zzupocket.app.data.prefs.UiPrefsStore,
        forceRestore: Boolean,
    ) {
        if (!runCatching { store.dndOwned() }.getOrDefault(false)) return
        // 用户手动改过（当前不是勿扰）→ 尊重用户，清掉归属即可
        if (!controller.isDndOn()) {
            store.setDndOwned(false)
            return
        }
        if (!forceRestore) {
            val zone = ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val nowMin = Instant.ofEpochMilli(now).atZone(zone).toLocalTime().let { it.hour * 60 + it.minute }
            val periods = runCatching { AppGraph.scheduleRepository.periods() }
                .getOrDefault(emptyList()).associateBy { it.indexNo }
            val sessions = runCatching {
                TodayTimetable.sessionsOn(AppGraph.scheduleRepository, AppGraph.uiPrefsStore, today)
            }.getOrDefault(emptyList())
            val windows = DndPlanner.windowsFor(sessions, periods)
            if (DndPlanner.isInside(windows, nowMin)) return
        }
        controller.restoreTo(store.dndPrevFilter())
        store.setDndOwned(false)
    }

    private fun canExact(context: Context): Boolean = runCatching {
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }.getOrDefault(false)

    private fun fireIntent(
        context: Context,
        requestCode: Int,
        action: String,
        mutable: Boolean,
    ): PendingIntent {
        val intent = Intent(context, AutomationReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
