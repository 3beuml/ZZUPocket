package com.zzupocket.app.data.calendar

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders

import androidx.core.content.ContextCompat
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.domain.CALENDAR_CAMPUS_ZONE_ID
import com.zzupocket.app.domain.CalendarEvent
import java.io.IOException
import java.util.TimeZone

private const val TAG = "CalendarSync"

/** 日历权限：写入课程日程属于危险权限，按用户操作申请，不进「首次使用」引导。 */
val CALENDAR_PERMISSIONS = arrayOf(
    Manifest.permission.READ_CALENDAR,
    Manifest.permission.WRITE_CALENDAR,
)

fun hasCalendarPermissions(context: Context): Boolean =
    CALENDAR_PERMISSIONS.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

/** 设备上可供写入课程日程的一个系统日历。 */
data class DeviceCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
)

/** 某学期已导入系统日历的状态（列出已同步数量与所在日历，供面板展示与「移除已导入」）。 */
data class SyncedStatus(
    val calendarId: Long,
    val calendarName: String,
    val eventCount: Int,
)

/** 系统日历写入失败：包装底层异常，调用方按统一错误文案提示。 */
class CalendarSyncException(cause: Throwable) : Exception(cause)

/**
 * 把展开好的课程事件写进系统日历（批次 2 的直写路线）。
 *
 * 事件归属靠 [Events.CUSTOM_APP_PACKAGE] + [Events.CUSTOM_APP_URI] 标记：
 * 每条事件带 `zzupocket://schedule/semester/{id}/session/{sessionId}` 的 URI
 * （见 domain.eventUid），之后更新/移除都**只**按这个前缀认领自己的事件，
 * 绝不触碰用户的其他日程 —— 这是与系统日历协作的底线。
 *
 * 同步策略：按学期幂等。先删本学期已导入的事件，再分批写入最新课程；
 * 「更新日历」因此永远是安全操作，不会产生重复事件。
 *
 * 全部 ContentResolver 调用都经过 [ContentResolver] 参数注入（默认 context 的），
 * 单测可以用内存替身验证认领/删除逻辑，不需要真实的日历提供方。
 */
class CalendarSyncRepository(
    private val context: Context,
) {
    private var resolverOverride: ContentResolver? = null

    /** 单测注入替身用；生产代码不要调用。 */
    internal fun overrideResolver(resolver: ContentResolver?) {
        resolverOverride = resolver
    }

    private val resolver: ContentResolver get() = resolverOverride ?: context.contentResolver

    /** 自建本地日历的账户标识（不与任何云账号关联，只存在本机）。 */
    private val localAccountName = "ZZUPocket"
    private val localCalendarName = "zzupocket_timetable"

    /** 单批最多写入的事件数；日历提供方对单批 ContentProviderOperation 数量有隐性上限。 */
    private val maxOpsPerBatch = 200

    /**
     * 可写入的系统日历列表（`CAL_ACCESS_CONTRIBUTOR` 及以上才有写权限），
     * 不含自建的本地日历 —— 它作为「自定义日历」选项单独出现在面板里。
     */
    suspend fun listWritableCalendars(): List<DeviceCalendar> = runCatching {
        if (!hasCalendarPermissions(context)) return@runCatching emptyList()
        queryWritableCalendars()
    }.getOrElse { cause ->
        AppLog.w(TAG, "查询可写日历失败", cause)
        emptyList()
    }

    /** 某学期已导入的日程状态；没有导入过时返回 null。 */
    suspend fun syncedStatus(semesterId: Int): SyncedStatus? = runCatching {
        if (!hasCalendarPermissions(context)) return@runCatching null
        readSyncedStatus(semesterId)
    }.getOrElse { cause ->
        AppLog.w(TAG, "查询同步状态失败 semester=$semesterId", cause)
        null
    }

    /**
     * 把 [events] 幂等写入 [calendarId]（先删本学期旧事件再写入）。
     *
     * @param reminderMinutes 每条事件的课前提醒分钟数；null = 不加提醒
     * @return 实际写入的事件数
     */
    suspend fun syncEvents(
        semesterId: Int,
        calendarId: Long,
        events: List<CalendarEvent>,
        reminderMinutes: Int? = null,
    ): Int = runCatching {
        deleteSemesterEvents(semesterId)
        insertEvents(calendarId, semesterId, events, reminderMinutes)
    }.getOrElse { cause ->
        AppLog.e(TAG, "同步课程到日历失败 semester=$semesterId", cause)
        throw CalendarSyncException(cause)
    }

    /** 只移除本应用为本学期写入的课程日程；个人日程不受影响。返回删除条数。 */
    suspend fun removeSemesterEvents(semesterId: Int): Int = runCatching {
        val deleted = deleteSemesterEvents(semesterId)
        deleteEmptyLocalCalendar()
        deleted
    }.getOrElse { cause ->
        AppLog.e(TAG, "移除已导入日程失败 semester=$semesterId", cause)
        throw CalendarSyncException(cause)
    }

    /**
     * 确保自建的本地日历存在并返回它的 id。
     *
     * 设备上没有任何可写日历（没登录云账号、厂商日历不可写）时，「导入系统日历」
     * 仍要能用：自建一个 `ACCOUNT_TYPE_LOCAL` 的本机日历，不参与任何账号同步，
     * 删除入口也写明它是本机日历。
     */
    suspend fun ensureLocalCalendar(displayName: String): Long = runCatching {
        findLocalCalendarId()?.let { existing ->
            val values = ContentValues().apply {
                put(Calendars.CALENDAR_DISPLAY_NAME, displayName)
                put(Calendars.VISIBLE, 1)
                put(Calendars.SYNC_EVENTS, 1)
            }
            resolver.update(localCalendarUri(existing), values, null, null)
            return@runCatching existing
        }
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, localAccountName)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, localCalendarName)
            put(Calendars.CALENDAR_DISPLAY_NAME, displayName)
            put(Calendars.CALENDAR_COLOR, 0xFF6750A4.toInt()) // Material 默认紫
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
            put(Calendars.OWNER_ACCOUNT, localAccountName)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
            put(Calendars.CALENDAR_TIME_ZONE, CALENDAR_CAMPUS_ZONE_ID)
        }
        val inserted = checkNotNull(resolver.insert(localCalendarsUri(), values)) {
            "CalendarProvider returned null URI when creating local calendar"
        }
        ContentUris.parseId(inserted)
    }.getOrElse { cause ->
        AppLog.e(TAG, "创建本地日历失败", cause)
        throw CalendarSyncException(cause)
    }

    // ── 内部实现 ─────────────────────────────────────────────────────────

    private fun queryWritableCalendars(): List<DeviceCalendar> {
        val projection = arrayOf(
            Calendars._ID,
            Calendars.CALENDAR_DISPLAY_NAME,
            Calendars.ACCOUNT_NAME,
            Calendars.ACCOUNT_TYPE,
            Calendars.NAME,
        )
        val selection = "${Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${Calendars.DELETED} = 0"
        val args = arrayOf(Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        val result = mutableListOf<DeviceCalendar>()
        resolver.query(Calendars.CONTENT_URI, projection, selection, args, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val displayName = cursor.getString(1).orEmpty().trim()
                val accountName = cursor.getString(2).orEmpty().trim()
                val accountType = cursor.getString(3).orEmpty()
                val internalName = cursor.getString(4).orEmpty()
                // 自建的本地日历不是「别人的日历」，在面板里单独作为「自定义日历」选项
                val isOwnLocal = accountType == CalendarContract.ACCOUNT_TYPE_LOCAL &&
                    accountName == localAccountName &&
                    internalName == localCalendarName
                if (!isOwnLocal && displayName.isNotEmpty()) {
                    result += DeviceCalendar(id, displayName, accountName)
                }
            }
        }
        return result.sortedBy(DeviceCalendar::displayName)
    }

    private fun readSyncedStatus(semesterId: Int): SyncedStatus? {
        val projection = arrayOf(Events.CALENDAR_ID, Events.CALENDAR_DISPLAY_NAME)
        val selection = "${Events.CUSTOM_APP_PACKAGE} = ? AND ${Events.CUSTOM_APP_URI} LIKE ? AND ${Events.DELETED} = 0"
        val args = arrayOf(context.packageName, "${semesterUriPrefix(semesterId)}%")
        var count = 0
        var calendarId = -1L
        var calendarName = ""
        resolver.query(Events.CONTENT_URI, projection, selection, args, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                count++
                if (calendarId < 0L) {
                    calendarId = cursor.getLong(0)
                    calendarName = cursor.getString(1).orEmpty().trim()
                }
            }
        }
        if (count == 0 || calendarId < 0L) return null
        val resolvedName = calendarName.ifEmpty { queryCalendarDisplayName(calendarId) }
        return SyncedStatus(calendarId, resolvedName, count)
    }

    private fun queryCalendarDisplayName(calendarId: Long): String {
        val uri = ContentUris.withAppendedId(Calendars.CONTENT_URI, calendarId)
        resolver.query(uri, arrayOf(Calendars.CALENDAR_DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0).orEmpty().trim()
        }
        return ""
    }

    private fun deleteSemesterEvents(semesterId: Int): Int =
        resolver.delete(
            Events.CONTENT_URI,
            "${Events.CUSTOM_APP_PACKAGE} = ? AND ${Events.CUSTOM_APP_URI} LIKE ?",
            arrayOf(context.packageName, "${semesterUriPrefix(semesterId)}%"),
        )

    private fun insertEvents(
        calendarId: Long,
        semesterId: Int,
        events: List<CalendarEvent>,
        reminderMinutes: Int?,
    ): Int {
        val zone = TimeZone.getTimeZone(CALENDAR_CAMPUS_ZONE_ID)
        var inserted = 0
        for (chunk in events.chunked(maxOpsPerBatch / 2)) {
            val operations = ArrayList<ContentProviderOperation>(chunk.size * 2)
            for (event in chunk) {
                val eventOpIndex = operations.size
                operations += ContentProviderOperation.newInsert(Events.CONTENT_URI)
                    .withValue(Events.CALENDAR_ID, calendarId)
                    .withValue(Events.TITLE, event.title)
                    .withValue(Events.EVENT_LOCATION, event.location)
                    .withValue(Events.DESCRIPTION, event.description)
                    .withValue(Events.DTSTART, event.startAt.atZone(zone.toZoneId()).toInstant().toEpochMilli())
                    .withValue(Events.DTEND, event.endAt.atZone(zone.toZoneId()).toInstant().toEpochMilli())
                    .withValue(Events.EVENT_TIMEZONE, CALENDAR_CAMPUS_ZONE_ID)
                    .withValue(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
                    .withValue(Events.HAS_ALARM, if (reminderMinutes != null) 1 else 0)
                    .withValue(Events.CUSTOM_APP_PACKAGE, context.packageName)
                    .withValue(Events.CUSTOM_APP_URI, event.uid)
                    .build()
                if (reminderMinutes != null) {
                    operations += ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                        .withValueBackReference(Reminders.EVENT_ID, eventOpIndex)
                        .withValue(Reminders.MINUTES, reminderMinutes)
                        .withValue(Reminders.METHOD, Reminders.METHOD_ALERT)
                        .build()
                }
                inserted++
            }
            resolver.applyBatch(CalendarContract.AUTHORITY, operations)
        }
        return inserted
    }

    /** 学期前缀以 `/` 结尾，避免「19」误匹配「194」的学期 id。 */
    internal fun semesterUriPrefix(semesterId: Int): String = Companion.uriPrefix(semesterId)

    /** 写/删自建日历必须带 CALLER_IS_SYNCADAPTER 参数，否则提供方会拒绝。 */
    private fun localCalendarsUri(): Uri =
        Calendars.CONTENT_URI.buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(Calendars.ACCOUNT_NAME, localAccountName)
            .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()

    private fun localCalendarUri(id: Long): Uri = ContentUris.withAppendedId(localCalendarsUri(), id)

    private fun findLocalCalendarId(): Long? {
        val selection = "${Calendars.ACCOUNT_TYPE} = ? AND ${Calendars.ACCOUNT_NAME} = ? " +
            "AND ${Calendars.NAME} = ? AND ${Calendars.DELETED} = 0"
        val args = arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, localAccountName, localCalendarName)
        resolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID), selection, args, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(0)
        }
        return null
    }

    /** 自建日历空了就删掉，不在用户的日历列表里留垃圾账户。 */
    private fun deleteEmptyLocalCalendar() {
        val calendarId = findLocalCalendarId() ?: return
        val hasEvents = resolver.query(
            Events.CONTENT_URI,
            arrayOf(Events._ID),
            "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0",
            arrayOf(calendarId.toString()),
            null,
        )?.use { it.moveToFirst() } ?: false
        if (!hasEvents) {
            resolver.delete(localCalendarUri(calendarId), null, null)
        }
    }

    companion object {
        /** 学期前缀以 `/` 结尾，避免「19」误匹配「194」的学期 id（LIKE 'prefix%' 的边界）。 */
        internal fun uriPrefix(semesterId: Int): String =
            "zzupocket://schedule/semester/$semesterId/"
    }
}
