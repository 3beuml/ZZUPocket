package com.zzupocket.app.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.MainActivity
import com.zzupocket.app.R

/**
 * 课程提醒通知，走**普通通知**（IMPORTANCE_DEFAULT：状态栏显示 + 默认提示音）
 */
class ClassReminderNotifications(private val context: Context) {

    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "课程提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "上课前弹出通知提醒"
                setShowBadge(false)
            },
        )
        // 考试单独一个频道：考试迟到/走错的后果比缺一节课严重得多，
        // 用户可能想「上课提醒关掉、考试提醒保留」（或反过来）。分开才能各自控制。
        manager.createNotificationChannel(
            NotificationChannel(
                EXAM_CHANNEL_ID,
                "考试提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "考前一天与考前一小时提醒（含考场与座位号）"
                setShowBadge(true)
            },
        )
    }

    /**
     * 发一条课程提醒，返回**是否真的发出去了**。
     *
     * 调用方据此决定是否写去重键：发不出去（无权限 / 渠道被关 / 被拦截）时不能写，
     * 否则这一节以后再也不会提醒。
     */
    fun notify(plan: ClassReminderPlan, nowMillis: Long): Boolean {
        val manager = NotificationManagerCompat.from(context)
        // 提前自查：无通知权限、或本渠道被用户关掉时，notify 不会显示，别误判成成功
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            AppLog.w(TAG, "通知未发出：无 POST_NOTIFICATIONS 权限 · $nowMillis")
            return false
        }
        if (!manager.areNotificationsEnabled()) {
            AppLog.w(TAG, "通知未发出：全局通知权限关闭 · $nowMillis")
            return false
        }
        val isExam = plan.kind == ReminderKind.EXAM
        val channelId = if (isExam) EXAM_CHANNEL_ID else CHANNEL_ID
        val notifId = if (isExam) EXAM_NOTIF_ID else NOTIF_ID
        // 渠道被用户关掉时先自查：否则 notify 静默不显示，会被误判成"发成功了"从而写去重键。
        val channel = context.getSystemService(NotificationManager::class.java)
            ?.getNotificationChannel(channelId)
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
            AppLog.w(TAG, "通知未发出：提醒渠道被关闭（$channelId） · $nowMillis")
            return false
        }

        // 冲突通知标题写明是冲突；考试沿用 plan 自带的标题（"明天考试 · 高数"）；
        // 普通课加「下节：」前缀，一眼知道这是下一节课的提醒
        val title = when {
            isExam -> plan.title
            plan.isConflict -> "课程冲突 · 请查看课表"
            else -> "下节：${plan.title}"
        }
        val body = buildString {
            append(plan.subtitle.ifBlank { "点开查看课程详情" })
            if (plan.isConflict) append(" · 到点有多个课未选择显示")
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_class)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(
                if (isExam) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setWhen(plan.startAt)
            .setShowWhen(true)
            .build()

        // 没给通知权限时 notify 会抛 SecurityException（API 33+）；被 ROM 拦截时也可能静默失败。
        // 这里只吞异常、如实返回 false，绝不让提醒把进程搞崩。
        return runCatching {
            manager.notify(notifId, notification)
            true
        }.getOrElse {
            AppLog.w(TAG, "通知未发出：notify 抛异常 · $nowMillis", it)
            false
        }
    }

    /** 自检用：发一条固定文案的测试通知，验证通知渠道与权限是否正常 */
    fun notifyTest() {
        ensureChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            AppLog.w(TAG, "通知未发出：无 POST_NOTIFICATIONS 权限")
            return
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_class)
            .setContentTitle("课程提醒测试")
            .setContentText("示例通知，看到这条说明通知权限和提醒渠道正常")
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID, notification) }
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

    companion object {
        private const val TAG = "ClassReminderNotif"
        const val CHANNEL_ID = "class_reminder"
        /** 考试提醒独立频道（IMPORTANCE_HIGH）：可与课程提醒分开开关 */
        const val EXAM_CHANNEL_ID = "exam_reminder"
        /** 固定 ID：同一时刻只保留一条，重复触发直接覆盖，不叠一叠通知 */
        const val NOTIF_ID = 2101
        /** 考试通知用另一个固定 ID：与课程通知互不覆盖 */
        const val EXAM_NOTIF_ID = 2102
    }
}
