package com.zzupocket.app.data.calendar

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.calendarExportStore: DataStore<Preferences> by preferencesDataStore(name = "calendar_export")

/** 日历导出的本机偏好。 */
data class CalendarExportPrefs(
    /** 目标日历 id；null = 用 App 自建的本地日历 */
    val targetCalendarId: Long? = null,
    /** 目标日历的显示名（仅用于面板展示，避免每次查询 Provider） */
    val targetCalendarName: String = "",
    /** 课前提醒分钟数；null = 不提醒 */
    val reminderMinutes: Int? = 15,
)

/**
 * 日历导出的本机偏好：目标日历、课前提醒提前量。
 *
 * [targetCalendarId] 为 null = 用 App 自建的本地日历（见
 * [CalendarSyncRepository.ensureLocalCalendar]），面板上显示为「自定义日历」。
 *
 * 刻意用独立的 DataStore 文件（与 ui_prefs 分开）：将来「清除偏好」不该把
 * 用户选好的导出目标一起带走。这份偏好本身只存日历 id 与显示名 ——
 * 事件数据在系统日历里，删掉偏好只是回到「未配置」，不影响已导入的事件。
 */
class CalendarExportPrefsStore(context: Context) {

    private val store = context.applicationContext.calendarExportStore

    val prefs: Flow<CalendarExportPrefs> = store.data.map { p ->
        CalendarExportPrefs(
            targetCalendarId = p[KEY_TARGET_ID],
            targetCalendarName = p[KEY_TARGET_NAME].orEmpty(),
            reminderMinutes = p[KEY_REMINDER],
        )
    }

    suspend fun current(): CalendarExportPrefs = prefs.first()

    suspend fun save(value: CalendarExportPrefs) {
        store.edit { p ->
            if (value.targetCalendarId == null) p.remove(KEY_TARGET_ID) else p[KEY_TARGET_ID] = value.targetCalendarId
            if (value.targetCalendarName.isBlank()) p.remove(KEY_TARGET_NAME) else p[KEY_TARGET_NAME] = value.targetCalendarName
            if (value.reminderMinutes == null) p.remove(KEY_REMINDER) else p[KEY_REMINDER] = value.reminderMinutes
        }
    }

    private companion object {
        val KEY_TARGET_ID = longPreferencesKey("target_calendar_id")
        val KEY_TARGET_NAME = stringPreferencesKey("target_calendar_name")
        val KEY_REMINDER = intPreferencesKey("reminder_minutes")
    }
}
