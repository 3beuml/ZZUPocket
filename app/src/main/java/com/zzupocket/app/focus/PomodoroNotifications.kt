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
                "专注倒计时",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "常驻的番茄钟倒计时，静音"
                setShowBadge(false)
                enableVibration(false)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALARM_V2,
                "专注结束提醒",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "一段专注或休息结束时提醒（静音，靠界面与轻震提示）"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
        // 旧的 HIGH 通道应用侧改不了重要性，删掉；用户对它的自定义（音量等）随之丢弃
        manager.deleteNotificationChannel(CHANNEL_ALARM)
    }

    /** 常驻倒计时通知；由前台服务负责让它显示出来 */
    fun buildTimerNotification(
        phase: Phase,
        remainingSeconds: Int,
        plannedSeconds: Int,
        tagName: String,
        round: Int,
        longBreakEvery: Int,
        running: Boolean,
    ): Notification {
        val title = when {
            tagName.isNotBlank() -> "${phase.label} · $tagName"
            else -> phase.label
        }
        val pizza = if (phase == Phase.FOCUS && longBreakEvery > 0) {
            "  ${round % longBreakEvery}/$longBreakEvery"
        } else {
            ""
        }
        val text = if (running) {
            // 运行中：走字交给系统的 chronometer（见下），正文不再每秒改写。
            // 这样即使进程被厂商省电冻结/打盹，通知栏的倒计时**仍然照走**——
            // 用户不用进 App 也能看到剩余时间（2026-11-11 用户反馈的根因）。
            "剩余 ${plannedSeconds / 60} 分钟$pizza"
        } else {
            // 暂停：剩余时间冻结，用静态文本
            "${PomodoroClock.format(remainingSeconds)} / ${plannedSeconds / 60} 分钟$pizza"
        }

        return NotificationCompat.Builder(context, CHANNEL_TIMER)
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
                    // 系统级倒计时：设置「结束时刻」，由系统渲染剩余 mm:ss，
                    // 不依赖我们进程的 ticker 存活
                    setShowWhen(true)
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                    setWhen(System.currentTimeMillis() + remainingSeconds * 1000L)
                } else {
                    setShowWhen(false)
                }
            }
            .addAction(
                0,
                if (running) "暂停" else "继续",
                serviceIntent(if (running) PomodoroService.ACTION_PAUSE else PomodoroService.ACTION_RESUME, 1),
            )
            .addAction(0, "跳过", serviceIntent(PomodoroService.ACTION_SKIP, 2))
            .addAction(0, "结束", serviceIntent(PomodoroService.ACTION_STOP, 3))
            .build()
    }

    /** 一段走完时的提醒：可以不带前台服务，直接弹 */
    fun notifyPhaseDone(finishedPhase: Phase, next: Phase?, tagName: String) {
        val title = when {
            finishedPhase == Phase.FOCUS && next == Phase.LONG_BREAK -> "长休息时间到 🍅"
            finishedPhase == Phase.FOCUS -> "本轮专注完成 🍅"
            else -> "休息结束，继续加油"
        }
        val body = buildString {
            if (tagName.isNotBlank()) append("$tagName · ")
            append(
                when {
                    finishedPhase == Phase.FOCUS -> "完成了 1 个番茄"
                    else -> "休息结束"
                },
            )
            next?.let { append("，接下来${it.label}") }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ALARM_V2)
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
        const val NOTIF_ID_TIMER = 1001
        const val NOTIF_ID_ALARM = 1002
    }
}
