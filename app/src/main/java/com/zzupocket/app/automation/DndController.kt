package com.zzupocket.app.automation

import com.zzupocket.app.core.log.AppLog

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * 免打扰的统一入口：封装 [NotificationManager.setInterruptionFilter] 与权限判断。
 *
 * 过滤级别用 [NotificationManager.INTERRUPTION_FILTER_ALARMS]（仅限闹钟），不用 NONE：
 *  - NONE 是「完全静音」：AOSP 语义下连媒体流一起静音；HyperOS 实测还会把铃声强制成静音，
 *    STREAM_MUSIC 被 muted，耳机听网课会被一起掐掉；
 *  - PRIORITY 会按系统「优先允许」策略放行来电/会话，且不静音铃声；
 *  - ALARMS 只拦非闹钟通知、铃声静音，但媒体播放不受影响。
 *
 * 「尊重用户」的核心不在这里，而在调度器：本类只负责"把免打扰开/关"这一动作，
 * 是否该开、开完谁拥有它，由调用方按窗口状态决定。
 *
 * ⚠️ 国产 ROM（MIUI / ColorOS / OriginOS / EMUI 等）对免打扰与媒体的联动有各自定制：
 * 部分 ROM 即使选 ALARMS 也会按自家「免打扰时静音媒体」策略压媒体音量。
 * 这里所有调用都 try-catch，失败如实返回 false，界面据此提示"本机型可能不支持"。
 */
class DndController(private val context: Context) {

    private val nm: NotificationManager?
        get() = context.getSystemService(NotificationManager::class.java)

    /** 是否已授予「勿扰访问权限」（特殊应用权限，需用户在系统设置里手动开） */
    fun hasAccess(): Boolean = runCatching {
        nm?.isNotificationPolicyAccessGranted == true
    }.getOrDefault(false)

    /** 当前勿扰过滤级别（NONE / ALL / PRIORITY / ALARMS），拿不到时按 ALL 处理 */
    fun currentFilter(): Int = runCatching {
        nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
    }.getOrDefault(NotificationManager.INTERRUPTION_FILTER_ALL)

    /** 是否处于任一免打扰状态（优先 / 完全静音 / 仅闹钟） */
    fun isDndOn(): Boolean = isAnyDndFilter(currentFilter())

    /** 当前免打扰是否正是本 App 设置的那个级别（判断中途有没有被用户改过） */
    fun isOwnFilterActive(): Boolean = currentFilter() == ACTIVE_FILTER

    /**
     * 开免打扰（仅限闹钟级别）。成功返回 true。
     * 调用方务必先记住 [currentFilter]（用于课后还原），本类不做记忆。
     */
    fun enable(): Boolean {
        if (!hasAccess()) return false
        val manager = nm ?: return false
        // 不能在这里同步回读 isDndOn()：ROM 把过滤级别切换做成异步的（HyperOS 上实测如此），
        // 刚调完 setInterruptionFilter 立刻读到的仍是旧值，会把「已成功打开」误判成失败，
        // 于是 owned / prevFilter 没落盘，下课时就不会还原，免打扰一直卡着。
        return runCatching {
            manager.setInterruptionFilter(ACTIVE_FILTER)
            true
        }.onFailure { AppLog.w(TAG, "开启免打扰失败", it) }.getOrDefault(false)
    }

    /** 还原到指定过滤级别（通常是开勿扰前记下的那个）。 */
    fun restoreTo(filter: Int): Boolean = runCatching {
        nm?.setInterruptionFilter(filter)
        true
    }.onFailure { AppLog.w(TAG, "还原勿扰失败", it) }.getOrDefault(false)

    /** 跳系统「勿扰访问权限」设置页。 */
    fun accessSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 少数 ROM 没有上面这个 action 时的兜底：直达本应用详情。 */
    fun appDetailsIntent(): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private companion object {
        /** 上课免打扰使用的过滤级别：仅限闹钟（静通知 + 静铃，保留媒体） */
        val ACTIVE_FILTER: Int = NotificationManager.INTERRUPTION_FILTER_ALARMS
        const val TAG = "DndController"
    }
}

/** 只要不是 ALL（未知值 0 也排除），就说明系统正处在某种免打扰状态 */
internal fun isAnyDndFilter(filter: Int): Boolean =
    filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
        filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
