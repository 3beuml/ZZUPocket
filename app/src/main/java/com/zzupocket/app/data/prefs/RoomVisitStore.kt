package com.zzupocket.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.zzupocket.app.domain.RoomVisit
import com.zzupocket.app.domain.RoomVisitDraft
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.roomVisitStore: DataStore<Preferences> by preferencesDataStore(name = "room_visits")

/**
 * 空教室到访记录的本地存储（DataStore，独立于学习记录/备份/图书馆缓存）。
 *
 * 为什么单独一个 store：到访是用户点教室号自报的轻量记录，没有学习时长，
 * 不能进学习记录（会虚增统计）也不进备份。数据量很小（一天最多点几次），
 * 整份列表存成一个 JSON 字符串即可，不新增 Room 表、不动数据库迁移。
 *
 * 读写都走 [RoomVisitBook] 的纯函数（id 分配、修改、删除、撤销恢复），
 * 便于单测；这里只负责落盘。
 */
class RoomVisitStore(context: Context, private val json: Json) {

    private val store = context.applicationContext.roomVisitStore

    val flow: Flow<List<RoomVisit>> = store.data.map { p ->
        val raw = p[KEY_VISITS] ?: return@map emptyList()
        runCatching { json.decodeFromString<List<RoomVisit>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun all(): List<RoomVisit> = flow.first()

    /** 记一次到访（同一天同一间可以多次，各自独立）。返回新建的记录。 */
    suspend fun add(
        draft: RoomVisitDraft,
        recordedAt: Long = System.currentTimeMillis(),
    ): RoomVisit {
        val current = all()
        val visit = RoomVisitBook.add(current, draft, recordedAt)
        save(current + visit)
        return visit
    }

    /** 修改一条到访（日期 / 教室）；id 不存在返回 false。 */
    suspend fun update(id: Long, draft: RoomVisitDraft): Boolean {
        val current = all()
        val next = RoomVisitBook.update(current, id, draft)
        if (next == current) return false
        save(next)
        return true
    }

    /** 删除一条到访；返回被删的那条（用于撤销），不存在返回 null。 */
    suspend fun remove(id: Long): RoomVisit? {
        val current = all()
        val (next, removed) = RoomVisitBook.remove(current, id)
        if (removed != null) save(next)
        return removed
    }

    /** 撤销删除：把之前删掉的那条放回去（id 已存在则忽略，避免重复）。 */
    suspend fun restore(visit: RoomVisit) {
        val current = all()
        if (current.any { it.id == visit.id }) return
        save(RoomVisitBook.restore(current, visit))
    }

    private suspend fun save(visits: List<RoomVisit>) {
        val kept = RoomVisitBook.trim(visits)
        val encoded = json.encodeToString(kept)
        store.edit { it[KEY_VISITS] = encoded }
    }

    private companion object {
        val KEY_VISITS = stringPreferencesKey("room_visits_v1")
    }
}

/**
 * 到访列表的纯变换（不碰存储，可直接单测）：id 分配、修改、删除、撤销、上限裁剪。
 * 列表始终按「日期倒序、同一天记录时刻倒序」排好，统计/展示直接用。
 */
object RoomVisitBook {

    /** 上限：超出时丢最旧的（正常使用远达不到，只是防止无限增长）。 */
    const val MAX_VISITS = 5000

    private fun sort(visits: List<RoomVisit>): List<RoomVisit> =
        visits.sortedWith(compareByDescending<RoomVisit> { it.date }.thenByDescending { it.recordedAt }.thenByDescending { it.id })

    private fun nextId(visits: List<RoomVisit>): Long = (visits.maxOfOrNull { it.id } ?: 0L) + 1L

    fun add(
        visits: List<RoomVisit>,
        draft: RoomVisitDraft,
        recordedAt: Long,
    ): RoomVisit = RoomVisit(
        id = nextId(visits),
        date = draft.date.toString(),
        roomId = draft.roomId,
        label = draft.label.trim(),
        building = draft.building.trim(),
        recordedAt = recordedAt,
    )

    /** 修改一条；id 不存在或内容没变时返回原列表（调用方据此判断是否真的改了）。 */
    fun update(
        visits: List<RoomVisit>,
        id: Long,
        draft: RoomVisitDraft,
    ): List<RoomVisit> {
        val index = visits.indexOfFirst { it.id == id }
        if (index < 0) return visits
        val old = visits[index]
        val new = old.copy(
            date = draft.date.toString(),
            roomId = draft.roomId,
            label = draft.label.trim(),
            building = draft.building.trim(),
        )
        if (new == old) return visits
        return sort(visits.toMutableList().also { it[index] = new })
    }

    /** 删除一条；返回 (新列表, 被删的那条或 null)。 */
    fun remove(visits: List<RoomVisit>, id: Long): Pair<List<RoomVisit>, RoomVisit?> {
        val removed = visits.firstOrNull { it.id == id } ?: return visits to null
        return visits.filterNot { it.id == id } to removed
    }

    /** 撤销删除：把那条放回并按排序规则归位；已存在同 id 则原样返回。 */
    fun restore(visits: List<RoomVisit>, visit: RoomVisit): List<RoomVisit> {
        if (visits.any { it.id == visit.id }) return visits
        return sort(visits + visit)
    }

    /** 按排序规则排好并截到上限（保留最新 [MAX_VISITS] 条）。 */
    fun trim(visits: List<RoomVisit>): List<RoomVisit> = sort(visits).take(MAX_VISITS)
}
