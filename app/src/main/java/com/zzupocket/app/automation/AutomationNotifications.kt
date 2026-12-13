package com.zzupocket.app.automation

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zzupocket.app.MainActivity
import com.zzupocket.app.R

/**
 * 起床 / 预告两条通知。
 *
 * 起床走 **IMPORTANCE_HIGH + 闹钟铃声 + 振动 + CATEGORY_ALARM**：
 * Android 14+ 第三方已拿不到全屏通知权限，锁屏全屏闹钟做不了，这条是能叫醒人的上限。
 */
class AutomationNotifications(private val context: Context) {

    fun ensureChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // 个别 ROM 对 setBypassDnd 的权限校验比文档更严：整段容错，绝不让启动崩在这
        runCatching {
            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val hasPolicy = runCatching { manager.isNotificationPolicyAccessGranted }.getOrDefault(false)

            manager.createNotificationChannel(
                NotificationChannel(WAKE_CHANNEL_ID, "起床闹钟", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "按课表推算的起床时刻响铃"
                    setShowBadge(true)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 700, 400, 700, 400, 900)
                    setSound(alarmSound, audioAttr)
                    // 有勿扰访问权限时才允许穿透；无权时不去设置，免得被 ROM 判成非法
                    if (hasPolicy) setBypassDnd(true)
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(PREVIEW_CHANNEL_ID, "明日预告", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "每晚预告明天第一节课"
                    setShowBadge(false)
                },
            )
        }
    }

    /**
     * 起床通知。返回是否真的发出去了。
     *
     * 权限判断在 [canNotify] 里做完了；lint 不跟踪辅助函数，这里显式标注一下。
     * notify 本身仍包在 runCatching 里 —— ROM 拦截时也可能抛 SecurityException。
     */
    @SuppressLint("MissingPermission")
    fun notifyWake(title: String, body: String): Boolean {
        if (!canNotify()) return false
        val n = NotificationCompat.Builder(context, WAKE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_class)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent())
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .build()
        return runCatching { NotificationManagerCompat.from(context).notify(WAKE_NOTIF_ID, n); true }
            .getOrDefault(false)
    }

    /** 明日预告通知。返回是否真的发出去了；权限判断同样在 [canNotify]。 */
    @SuppressLint("MissingPermission")
    fun notifyPreview(title: String, body: String): Boolean {
        if (!canNotify()) return false
        val n = NotificationCompat.Builder(context, PREVIEW_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_class)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent())
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        return runCatching { NotificationManagerCompat.from(context).notify(PREVIEW_NOTIF_ID, n); true }
            .getOrDefault(false)
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val WAKE_CHANNEL_ID = "wake_alarm"
        const val PREVIEW_CHANNEL_ID = "tomorrow_preview"
        const val WAKE_NOTIF_ID = 2201
        const val PREVIEW_NOTIF_ID = 2202
    }
}
