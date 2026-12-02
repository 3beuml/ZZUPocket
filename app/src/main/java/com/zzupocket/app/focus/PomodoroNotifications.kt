package com.zzupocket.app.focus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.zzupocket.app.MainActivity
import com.zzupocket.app.R
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.PomodoroClock
import com.zzupocket.app.domain.TimerSnapshot

/**
 * 番茄钟通知。
 *
 * 两个通道分开，**都静音**（学习记录默认完全安静，D11）：
 *  - TIMER：常驻的倒计时通知，静音（每秒/每分钟都响会疯掉）；
 *  - ALARM_V2：一段结束时的提醒，同样静音——到点提示靠界面与可选轻震。
 *    旧的 pomodoro_alarm 是 HIGH+默认提示音，Android 8+ 通道创建后应用改不了
 *    重要性、删同 id 重建也会恢复旧设置，只能换新 id 并删旧（5.2.2）。
 */
class PomodoroNotifications(private val context: Context) {

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_TIMER,
                // 通道**显示名**可以改（用户设置绑的是 id，不是名字）；id 一个都不能动，
                // 否则用户设过的铃声/静音会全部丢失——这个坑本项目已经踩过一次。
                "记录计时",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "常驻的学习计时通知，静音"
                setShowBadge(false)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALARM_V2,
                "记录结束提醒",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "一段学习或休息结束时提醒（静音，靠界面与轻震提示）"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
        // 旧的 HIGH 通道应用侧改不了重要性，删掉；用户对它的自定义（音量等）随之丢弃
        manager.deleteNotificationChannel(CHANNEL_ALARM)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE_SOUND,
                "到点响一声",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "只在本次选择「响一声」时使用：短促一声，不持续（D11）"
                setShowBadge(false)
                enableVibration(false)
            },
        )
    }

    /** 常驻计时通知；由前台服务负责让它显示出来。正计时：系统 chronometer **正向走**（5.1）。 */
    fun buildTimerNotification(
        snapshot: TimerSnapshot,
        remainingSeconds: Int,
        elapsedSeconds: Int,
        longBreakEvery: Int,
        running: Boolean,
    ): Notification {
        val phase = snapshot.phase
        // D22：标题 = 状态 · 地点（只显示地点不显示科目，C11 锁屏隐私）
        val title = when {
            phase.isBreak -> "休息中" + if (snapshot.placeKind.isNotBlank()) " · ${snapshot.placeKind}" else ""
            snapshot.placeKind.isNotBlank() -> "学习中 · ${snapshot.placeKind}"
            else -> "学习中"
        }
        val round = snapshot.focusRound
        val pizza = if (phase == Phase.FOCUS && longBreakEvery > 0) {
            "  ${round % longBreakEvery}/$longBreakEvery"
        } else {
            ""
        }
        val text = when {
            !running -> "已用 ${PomodoroClock.formatElapsed(elapsedSeconds)}$pizza"
            snapshot.endless -> "自由计时$pizza"
            snapshot.endNotified -> "已到点 · 继续计时中$pizza"
            else -> "计划 ${snapshot.plannedSeconds / 60} 分钟$pizza"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_TIMER)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (running) {
                    // 系统级正计时：从「开始时刻 + 已扣暂停」正向走，不依赖进程 ticker 存活；
                    // 进程被省电冻结/打盹也照走（D22，2026-11-11 用户反馈的同一机制）
                    setShowWhen(true)
                    setUsesChronometer(true)
                    setWhen(snapshot.startedAt + snapshot.pausedTotalMs)
                } else {
                    setShowWhen(false)
                }
            }
        if (phase.isBreak) {
            // 休息中（4.7）：不提供暂停/跳过，只有继续学习与结束
            builder
                .addAction(0, "继续学习", serviceIntent(PomodoroService.ACTION_BREAK_DONE, 4))
                .addAction(0, "结束", serviceIntent(PomodoroService.ACTION_STOP, 3))
        } else {
            // D22：三个按钮 = 暂停/继续、结束、换科目（换科目拉起计时页展开选择器，4.7）
            builder
                .addAction(
                    0,
                    if (running) "暂停" else "继续",
                    serviceIntent(if (running) PomodoroService.ACTION_PAUSE else PomodoroService.ACTION_RESUME, 1),
                )
                .addAction(0, "换科目", serviceIntent(PomodoroService.ACTION_CHANGE_SUBJECT, 2))
                .addAction(0, "结束", serviceIntent(PomodoroService.ACTION_STOP, 3))
        }
        return builder.build()
    }

    /** 一段走完时的提醒：可以不带前台服务，直接弹。`sound` = 本次选择「响一声」走高优先级有声通道（D11） */
    fun notifyPhaseDone(finishedPhase: Phase, next: Phase?, tagName: String, sound: Boolean = false) {
        val title = when {
            finishedPhase == Phase.FOCUS && next == Phase.LONG_BREAK -> "可以长休息了"
            finishedPhase == Phase.FOCUS -> "这一段记完了"
            else -> "休息结束，继续加油"
        }
        val body = buildString {
            if (tagName.isNotBlank()) append("$tagName · ")
            append(
                when {
                    finishedPhase == Phase.FOCUS -> "已记录本次学习时长"
                    else -> "休息结束"
                },
            )
            next?.let { append("，接下来${it.label}") }
        }

        val builder = NotificationCompat.Builder(context, if (sound) CHANNEL_DONE_SOUND else CHANNEL_ALARM_V2)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)

        if (next != null) {
            builder.addAction(
                0,
                "开始${next.label}",
                serviceIntent(PomodoroService.ACTION_NEXT, 4),
            )
        }
        notifySafely(NOTIF_ID_ALARM, builder.build())
    }

    fun cancelAlarm() = NotificationManagerCompat.from(context).cancel(NOTIF_ID_ALARM)

    /**
     * 本次「响一声」的瞬时到点提示：走高优先级有声通道，20 秒后自动消失（D11）。
     * 停住模式下用——学习还在继续，不该留一条挂着的"完成"通知。
     */
    fun notifyEndPinged(tagName: String) {
        val title = if (tagName.isNotBlank()) "时间到了 · $tagName" else "时间到了"
        val builder = NotificationCompat.Builder(context, CHANNEL_DONE_SOUND)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(title)
            .setContentText("已到点，计时继续中")
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setTimeoutAfter(20_000L)
        notifySafely(NOTIF_ID_END_PING, builder.build())
    }

    /**
     * 到点单次轻震（D11）：约 150ms 一下，**不经过通知通道**——
     * 开关随时改都生效，也不用为它改通道重要性。
     */
    fun vibrateOnce() {
        val manager = context.getSystemService(VibratorManager::class.java) ?: return
        runCatching {
            manager.defaultVibrator.vibrate(
                VibrationEffect.createOneShot(150L, VibrationEffect.DEFAULT_AMPLITUDE),
            )
        }
    }

    /**
     * 没有通知权限时 notify 会抛 SecurityException（API 33+），
     * 而番茄钟本身不该因为通知发不出去就崩 —— 所以吞掉。
     */
    private fun notifySafely(id: Int, notification: Notification) {
        runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, PomodoroService::class.java).setAction(action)
        return PendingIntent.getForegroundService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_TIMER = "pomodoro_timer"
        /** 已废弃的 HIGH 通道，只在 ensureChannels 里删除时引用 */
        const val CHANNEL_ALARM = "pomodoro_alarm"
        const val CHANNEL_ALARM_V2 = "pomodoro_alarm_v2"
        const val CHANNEL_DONE_SOUND = "pomodoro_done_sound"
        const val NOTIF_ID_TIMER = 1001
        const val NOTIF_ID_ALARM = 1002
        const val NOTIF_ID_END_PING = 1003
    }
}
