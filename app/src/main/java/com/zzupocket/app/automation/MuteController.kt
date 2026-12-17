package com.zzupocket.app.automation

import com.zzupocket.app.core.log.AppLog

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager

/**
 * 「上课静音」的统一入口：只动铃声模式，切到不含振动的静音（RINGER_MODE_SILENT）。
 *
 * 与 [DndController] 分开：两者互不读写彼此的状态，各自记录自己的归属，
 * 关闭其中一个只还原它自己改过的东西。
 *
 * 改铃声模式在 Android 7+ 同样需要「勿扰访问权限」；国产 ROM 的行为不保证，
 * 所有调用都容错并如实返回成功与否。
 */
class MuteController(private val context: Context) {

    private val am: AudioManager?
        get() = context.getSystemService(AudioManager::class.java)

    private val nm: NotificationManager?
        get() = context.getSystemService(NotificationManager::class.java)

    /** 与免打扰共用同一项特殊权限：勿扰访问权限 */
    fun hasAccess(): Boolean = runCatching {
        nm?.isNotificationPolicyAccessGranted == true
    }.getOrDefault(false)

    fun currentMode(): Int = runCatching {
        am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)

    fun isMuted(): Boolean = currentMode() == AudioManager.RINGER_MODE_SILENT

    /** 切到静音（不振动）。成功返回 true。调用方先记下 [currentMode] 用于课后还原。 */
    fun mute(): Boolean {
        if (!hasAccess()) return false
        val manager = am ?: return false
        return runCatching {
            manager.ringerMode = AudioManager.RINGER_MODE_SILENT
            true
        }.onFailure { AppLog.w(TAG, "静音失败", it) }.getOrDefault(false)
    }

    /** 还原到指定铃声模式（静音 / 振动 / 正常）。 */
    fun restoreTo(mode: Int): Boolean {
        val manager = am ?: return false
        val safe = mode.takeIf { it in AudioManager.RINGER_MODE_SILENT..AudioManager.RINGER_MODE_NORMAL }
            ?: AudioManager.RINGER_MODE_NORMAL
        return runCatching {
            manager.ringerMode = safe
            true
        }.onFailure { AppLog.w(TAG, "还原铃声模式失败", it) }.getOrDefault(false)
    }

    private companion object {
        const val TAG = "MuteController"
    }
}
