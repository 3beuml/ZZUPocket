package com.zzupocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zzupocket.app.domain.Countdown
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.domain.TimerSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 学习记录偏好。
 *
 * A1 之后这里只留**记录器真正用得到**的东西：到点轻震、上次科目/地点、自定义地点、
 * 倒计时、以及"正在跑的那一段"的快照。
 *
 * 被删掉的是番茄钟那套配置（预设 / 专注·短休·长休分钟 / 长休间隔 / 自动开始）：
 * 学习记录是正计时驱动，时长由用户当次在计时区选（`softCapMinutes` 只给休息段一个
 * 软上限），不再有"每段跑多少分钟"的全局设置，所以这些字段既没有读方、也没有语义。
 */
data class FocusPrefs(
    /** 到点轻震一次：段落结束短震一下，不出声。默认关——默认完全静音（D11）。 */
    val vibrateOnDone: Boolean = false,
    /** 上一次用的标签，下次默认选中 —— 减少每次都要点一下的摩擦 */
    val lastTagId: Long? = null,
    val lastTagName: String = "",
    /** 上一次的地点（D10 沿用上次）；空 = 未记录 */
    val lastPlaceKind: String = "",
    val lastPlaceDetail: String = "",
    /** 用户自定义的地点大类（默认六类之外自己加的） */
    val customPlaceKinds: List<String> = emptyList(),
)

private val Context.focusPrefsStore: DataStore<Preferences> by preferencesDataStore(name = "focus_prefs")

/**
 * 番茄钟设置 + **正在跑的那一段**。
 *
 * 后者必须落盘：进程被系统杀掉之后要能接着走，不能白丢一个番茄。
 */
class FocusPrefsStore(context: Context, private val json: Json) {

    private val store = context.applicationContext.focusPrefsStore

    val flow: Flow<FocusPrefs> = store.data.map { p ->
        FocusPrefs(
            vibrateOnDone = p[KEY_VIBRATE_DONE] ?: false,
            lastTagId = p[KEY_LAST_TAG_ID],
            lastTagName = p[KEY_LAST_TAG_NAME].orEmpty(),
            lastPlaceKind = p[KEY_LAST_PLACE_KIND].orEmpty(),
            lastPlaceDetail = p[KEY_LAST_PLACE_DETAIL].orEmpty(),
            customPlaceKinds = (p[KEY_CUSTOM_PLACE_KINDS] ?: emptySet()).sorted(),
        )
    }

    val snapshotFlow: Flow<TimerSnapshot> = store.data.map { p ->
        p[KEY_SNAPSHOT]?.let { raw ->
            runCatching { json.decodeFromString<TimerSnapshot>(raw) }.getOrNull()
        } ?: TimerSnapshot()
    }

    suspend fun current(): FocusPrefs = flow.first()

    suspend fun setVibrateOnDone(enabled: Boolean) = store.edit { p ->
        p[KEY_VIBRATE_DONE] = enabled
    }

    suspend fun rememberTag(id: Long?, name: String) = store.edit { p ->
        if (id == null || name.isBlank()) {
            p.remove(KEY_LAST_TAG_ID)
            p.remove(KEY_LAST_TAG_NAME)
        } else {
            p[KEY_LAST_TAG_ID] = id
            p[KEY_LAST_TAG_NAME] = name
        }
    }

    /** 沿用上次的地点（D10）：每次地点带出/变化时刷新 */
    suspend fun setLastPlace(kind: String, detail: String) = store.edit { p ->
        if (kind.isBlank()) {
            p.remove(KEY_LAST_PLACE_KIND)
            p.remove(KEY_LAST_PLACE_DETAIL)
        } else {
            p[KEY_LAST_PLACE_KIND] = kind
            p[KEY_LAST_PLACE_DETAIL] = detail.trim()
        }
    }

    suspend fun addCustomPlaceKind(name: String) = store.edit { p ->
        val clean = name.trim()
        if (clean.isNotEmpty()) {
            p[KEY_CUSTOM_PLACE_KINDS] = (p[KEY_CUSTOM_PLACE_KINDS] ?: emptySet()) + clean
        }
    }

    suspend fun removeCustomPlaceKind(name: String) = store.edit { p ->
        p[KEY_CUSTOM_PLACE_KINDS] = (p[KEY_CUSTOM_PLACE_KINDS] ?: emptySet()) - name
    }

    suspend fun saveSnapshot(s: TimerSnapshot) = store.edit { p ->
        p[KEY_SNAPSHOT] = json.encodeToString(s)
    }

    suspend fun clearSnapshot() = store.edit { it.remove(KEY_SNAPSHOT) }

    suspend fun snapshot(): TimerSnapshot = snapshotFlow.first()

    // ── 倒计时（D13，批次 4） ─────────────────────────────────────────────

    val countdownsFlow: Flow<List<Countdown>> = store.data.map { p ->
        p[KEY_COUNTDOWNS]?.let { raw ->
            runCatching { json.decodeFromString<List<Countdown>>(raw) }.getOrNull()
        } ?: emptyList()
    }

    val countdownsEnabledFlow: Flow<Boolean> = store.data.map { p -> p[KEY_COUNTDOWNS_ENABLED] ?: true }

    suspend fun saveCountdowns(list: List<Countdown>) = store.edit { p ->
        p[KEY_COUNTDOWNS] = json.encodeToString(list)
    }

    suspend fun setCountdownsEnabled(enabled: Boolean) = store.edit { p ->
        p[KEY_COUNTDOWNS_ENABLED] = enabled
    }

    private companion object {
        // 已被 A1 删掉的番茄设置（preset / focus_minutes / short_minutes / long_minutes /
        // long_break_every / auto_start_break / auto_start_focus）：**不做迁移**。
        // Preferences 没有 schema，老用户存储里残留这几个 key 只是占位，不读就没有副作用；
        // 反过来删 key 反而要写一次性迁移，不划算。
        val KEY_VIBRATE_DONE = booleanPreferencesKey("vibrate_on_done")
        val KEY_LAST_TAG_ID = longPreferencesKey("last_tag_id")
        val KEY_LAST_TAG_NAME = stringPreferencesKey("last_tag_name")
        val KEY_LAST_PLACE_KIND = stringPreferencesKey("last_place_kind")
        val KEY_LAST_PLACE_DETAIL = stringPreferencesKey("last_place_detail")
        val KEY_CUSTOM_PLACE_KINDS = stringSetPreferencesKey("custom_place_kinds")
        val KEY_COUNTDOWNS = stringPreferencesKey("countdowns")
        val KEY_COUNTDOWNS_ENABLED = booleanPreferencesKey("countdowns_enabled")
        val KEY_SNAPSHOT = stringPreferencesKey("timer_snapshot")
    }
}
