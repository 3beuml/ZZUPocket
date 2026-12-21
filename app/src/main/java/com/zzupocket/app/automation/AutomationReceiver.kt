package com.zzupocket.app.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.repo.TodayTimetable
import com.zzupocket.app.domain.WakeDayPart
import com.zzupocket.app.domain.formatMinuteOfDay
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 起床 / 预告 / 免打扰三类闹钟的广播接收器。
 *
 * 闹钟触发时进程可能已被杀，统一走 goAsync + 协程，处理完再 finish。
 * 系统事件（开机 / 时间 / 时区 / 应用更新 / 精确闹钟权限变化）一律触发一次全量重排。
 */
class AutomationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default + SupervisorJob()).launch {
            try {
                when (action) {
                    AutomationScheduler.ACTION_WAKE_FIRE -> fireWake(appContext, intent)
                    AutomationScheduler.ACTION_PREVIEW_FIRE -> firePreview(appContext)
                    AutomationScheduler.ACTION_DND_FIRE -> fireDnd(appContext, intent)
                    AutomationScheduler.ACTION_MUTE_FIRE -> fireMute(appContext, intent)
                    else -> AutomationScheduler.reschedule(appContext)
                }
            } catch (e: CancellationException) {
                // 取消不是广播处理失败：不写失败日志，原样抛出（finally 仍会 finish goAsync）
                throw e
            } catch (t: Throwable) {
                AppLog.w(TAG, "处理自动化广播失败: $action", t)
                // 闹钟/免打扰这类系统唤醒出错时用户只感知到「没响/没静音」，
                // 落盘一份才能在事后定位（ROM 拦截、权限被撤销等）。
                com.zzupocket.app.core.log.RollingLog.event(TAG, "自动化广播失败: $action", t)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun fireWake(context: Context, intent: Intent) {
        val prefs = runCatchingCancellable { AppGraph.uiPrefsStore.flow.first() }.getOrNull() ?: return
        val anyTier = prefs.wakeTierSettings.values.any { it.enabled }
        val part = runCatching { WakeDayPart.valueOf(intent.getStringExtra(AutomationScheduler.EXTRA_PART).orEmpty()) }
            .getOrNull()
        val fromExam = intent.getBooleanExtra(AutomationScheduler.EXTRA_FROM_EXAM, false)
        // 关掉对应开关后可能还有旧闹钟：到点也不打扰，顺手撤掉本时段这一枚并重排
        val sourceStillEnabled = if (fromExam) prefs.examWakeEnabled else anyTier
        if (!sourceStillEnabled) {
            if (part != null) AutomationScheduler.cancelWake(context, part)
            AutomationScheduler.reschedule(context)
            return
        }

        val what = intent.getStringExtra(AutomationScheduler.EXTRA_WAKE_TITLE).orEmpty()
        val time = intent.getStringExtra(AutomationScheduler.EXTRA_WAKE_TIME).orEmpty()
        val place = intent.getStringExtra(AutomationScheduler.EXTRA_WAKE_PLACE).orEmpty()

        val header = when {
            fromExam -> "考试日 · 该起床了"
            part == WakeDayPart.AFTERNOON -> "下午的课要开始了"
            part == WakeDayPart.EVENING -> "晚上的课要开始了"
            else -> "该起床了"
        }
        val detail = listOfNotNull(
            what.takeIf { it.isNotBlank() },
            time.takeIf { it.isNotBlank() },
            place.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val body = detail.ifBlank { "按课表推算的起床时间到了" }

        val sent = AppGraph.automationNotifications.notifyWake(header, body)
        if (!sent) {
            AppLog.w(TAG, "起床闹铃通知未发出: part=${part?.name} fromExam=$fromExam")
            com.zzupocket.app.core.log.RollingLog.event(
                TAG,
                "起床闹铃通知未发出: part=${part?.name} fromExam=$fromExam",
            )
        }
        AutomationScheduler.reschedule(context)
    }

    private suspend fun firePreview(context: Context) {
        val prefs = runCatchingCancellable { AppGraph.uiPrefsStore.flow.first() }.getOrNull() ?: return
        if (!prefs.tomorrowPreviewEnabled) {
            AutomationScheduler.cancelPreview(context)
            return
        }
        val zone = ZoneId.systemDefault()
        val tomorrow = LocalDate.now(zone).plusDays(1)
        // 同一晚重排可能重复触发：按「是否已发过今天的预告」去重
        if (runCatchingCancellable { AppGraph.uiPrefsStore.previewLastDate() }.getOrNull() == tomorrow.toEpochDay()) {
            AutomationScheduler.reschedule(context)
            return
        }
        val sessions = runCatchingCancellable {
            TodayTimetable.sessionsOn(AppGraph.scheduleRepository, AppGraph.uiPrefsStore, tomorrow)
        }.getOrDefault(emptyList())
        val first = sessions.filter { it.startUnit in 1..10 }.minByOrNull { it.startUnit }
        if (first != null) {
            val periods = runCatchingCancellable { AppGraph.scheduleRepository.periods() }
                .getOrDefault(emptyList()).associateBy { it.indexNo }
            val timeText = periods[first.startUnit]?.startText ?: first.startTime.orEmpty()
            val place = first.roomText ?: first.campusText
            // 标题只放"什么时候"，细节留给正文：锁屏上第一行就能看清几点起
            val title = if (timeText.isNotBlank()) "明天第一节 $timeText" else "明天第一节"
            val body = listOfNotNull(
                first.courseName.takeIf { it.isNotBlank() },
                place?.takeIf { it.isNotBlank() },
            ).joinToString(" | ")
            AppGraph.automationNotifications.notifyPreview(
                title,
                body.ifBlank { "记得查看课表" },
            )
            runCatchingCancellable { AppGraph.uiPrefsStore.setPreviewLastDate(tomorrow.toEpochDay()) }
        }
        AutomationScheduler.reschedule(context)
    }

    private suspend fun fireDnd(context: Context, intent: Intent) {
        val prefs = runCatchingCancellable { AppGraph.uiPrefsStore.flow.first() }.getOrNull() ?: return
        val controller = AppGraph.dndController
        val store = AppGraph.uiPrefsStore
        if (!prefs.dndAutoEnabled || !controller.hasAccess()) {
            if (runCatchingCancellable { store.dndOwned() }.getOrDefault(false)) {
                if (controller.isOwnFilterActive()) controller.restoreTo(store.dndPrevFilter())
                runCatchingCancellable { store.setDndOwned(false) }
            }
            AutomationScheduler.reschedule(context)
            return
        }
        val turnOn = intent.getBooleanExtra(AutomationScheduler.EXTRA_TURN_ON, false)
        if (turnOn) {
            // 已经在勿扰时不要抹掉已有的 owned：如果之前就是我们开的（例如上次下课边界
            // 丢了/ROM 延迟），保持归属，下课时仍会还原；只有本来就不是我们开的（用户/系统
            // 自己开的）才保持 owned=false，不据为己有。
            if (!controller.isDndOn()) {
                val prev = controller.currentFilter()
                if (controller.enable()) {
                    runCatchingCancellable {
                        store.setDndPrevFilter(prev)
                        store.setDndOwned(true)
                    }
                }
            }
        } else {
            // 下课边界：若仍是我们开的勿扰 → 还原；若已被用户改过 → 尊重用户，不还原
            if (runCatchingCancellable { store.dndOwned() }.getOrDefault(false)) {
                if (controller.isOwnFilterActive()) controller.restoreTo(store.dndPrevFilter())
                runCatchingCancellable { store.setDndOwned(false) }
            }
        }
        AutomationScheduler.reschedule(context)
    }

    private suspend fun fireMute(context: Context, intent: Intent) {
        val prefs = runCatchingCancellable { AppGraph.uiPrefsStore.flow.first() }.getOrNull() ?: return
        val controller = AppGraph.muteController
        val store = AppGraph.uiPrefsStore
        if (!prefs.muteAutoEnabled || !controller.hasAccess()) {
            if (runCatchingCancellable { store.muteOwned() }.getOrDefault(false)) {
                if (controller.isMuted()) controller.restoreTo(store.mutePrevMode())
                runCatchingCancellable { store.setMuteOwned(false) }
            }
            AutomationScheduler.reschedule(context)
            return
        }
        val turnOn = intent.getBooleanExtra(AutomationScheduler.EXTRA_TURN_ON, false)
        if (turnOn) {
            if (!controller.isMuted()) {
                val prev = controller.currentMode()
                if (controller.mute()) {
                    runCatchingCancellable {
                        store.setMutePrevMode(prev)
                        store.setMuteOwned(true)
                    }
                }
            }
        } else {
            if (runCatchingCancellable { store.muteOwned() }.getOrDefault(false)) {
                if (controller.isMuted()) controller.restoreTo(store.mutePrevMode())
                runCatchingCancellable { store.setMuteOwned(false) }
            }
        }
        AutomationScheduler.reschedule(context)
    }

    private companion object {
        const val TAG = "AutomationReceiver"
    }
}
