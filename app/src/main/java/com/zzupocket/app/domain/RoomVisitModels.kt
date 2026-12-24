package com.zzupocket.app.domain

import java.time.LocalDate
import kotlinx.serialization.Serializable

/**
 * 空教室「到访」记录：用户自己点教室号记下的一笔（不是计时的学习记录，也不进备份）。
 *
 * 为什么单独存：点一下是「我去了这间」的自报，没有学习时长；如果写成学习记录，
 * 会虚增学习统计、染热力图。所以独立一份轻量数据，只用于「我的空教室」统计。
 *
 * 教室用 [roomId] 定位（北1 的 101 和南1 的 101 是两间），[label] 是点按当时的展示名
 * （如「北1 101」），[building] 是楼栋名（如「北1」）——楼栋名直接存下来，统计时不必再查字典。
 */
@Serializable
data class RoomVisit(
    /** 记录 id（本地自增，用于修改/删除/撤销） */
    val id: Long,
    /** 到访日期（点按时空教室页正在看的那一天；不允许未来） */
    val date: String,
    /** 教室 id（RoomRow.id） */
    val roomId: Long,
    /** 展示名：楼栋 + 房间号，如「北1 101」 */
    val label: String,
    /** 楼栋名，如「北1」 */
    val building: String,
    /** 记录时刻（毫秒，仅用于排序/审计，不作为学习时长） */
    val recordedAt: Long,
)

/** 一次到访的聚合切片：名称 + 次数。 */
data class RoomVisitSlice(val name: String, val visits: Int)

/** 新增/修改到访时的输入（日期 + 教室三要素），打包后便于传参。 */
data class RoomVisitDraft(val date: LocalDate, val roomId: Long, val label: String, val building: String)

/** 修改到访时可选的一间教室（id + 展示名），来自本地快照，不需要用户手打地址。 */
data class RoomVisitRoomOption(val roomId: Long, val label: String)

/**
 * 到访记录里「楼栋 / 教室」的展示名规范化。
 *
 * 不同来源的楼栋名/教室号形态不一样：字典里楼栋叫「北1」、房间号叫「101」；
 * 有的旧快照楼栋叫「北1教学楼」、教室号直接是「北101」。直接拼会得到
 * 「北1教学楼 北101」这种重复标签，所以统一：
 *  - 楼栋：去掉末尾的「教学楼」，得到「北1」；
 *  - 教室：教室号已带楼栋前缀（北101）就直接用，否则拼成「北1 101」。
 */
object RoomVisitNames {

    private const val BUILDING_SUFFIX = "教学楼"

    fun building(buildingName: String): String {
        val t = buildingName.trim()
        return if (t.endsWith(BUILDING_SUFFIX) && t.length > BUILDING_SUFFIX.length) {
            t.removeSuffix(BUILDING_SUFFIX).trim()
        } else {
            t
        }
    }

    fun label(buildingName: String, code: String): String {
        val b = building(buildingName)
        val c = code.trim()
        return when {
            c.isEmpty() -> b
            b.isEmpty() -> c
            // 教室号已带楼栋前缀（旧快照里 code 就是「北101」）就直接用，
            // 与表格里显示的教室号一致，不重复拼成「北1 北101」
            c.startsWith(b) -> c
            else -> "$b $c"
        }
    }
}

/**
 * 空教室到访的纯聚合（不碰 Android / 存储，可直接单测）。
 *
 * 口径：每条 [RoomVisit] 算一次到访；只按**次数**统计，不换算时长。
 *  - 常去教室：按 [RoomVisit.label] 聚合，次数从多到少，前 [topN] 名 + 「其他」；
 *  - 常去楼栋：按 [RoomVisit.building] 聚合，同上。
 */
object RoomVisitInsights {

    data class Insights(
        val totalVisits: Int,
        val classrooms: List<RoomVisitSlice>,
        val buildings: List<RoomVisitSlice>,
    ) {
        val isEmpty: Boolean get() = totalVisits == 0
    }

    const val OTHER = "其他"

    /** 常去教室：按展示名聚合，次数降序；超过 topN 合并为「其他」。 */
    fun byClassroom(visits: List<RoomVisit>, topN: Int = 5): List<RoomVisitSlice> =
        rank(visits, topN) { it.label.trim().ifEmpty { UNKNOWN } }

    /** 常去楼栋：按楼栋聚合，次数降序；超过 topN 合并为「其他」。 */
    fun byBuilding(visits: List<RoomVisit>, topN: Int = 5): List<RoomVisitSlice> =
        rank(visits, topN) { it.building.trim().ifEmpty { UNKNOWN } }

    private fun rank(visits: List<RoomVisit>, topN: Int, key: (RoomVisit) -> String): List<RoomVisitSlice> {
        val counts = LinkedHashMap<String, Int>()
        visits.forEach { v ->
            val name = key(v)
            counts[name] = (counts[name] ?: 0) + 1
        }
        val sorted = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { RoomVisitSlice(it.key, it.value) }
        if (sorted.size <= topN) return sorted
        val top = sorted.take(topN)
        val rest = sorted.drop(topN)
        return top + RoomVisitSlice(OTHER, rest.sumOf { it.visits })
    }

    fun build(visits: List<RoomVisit>): Insights = Insights(
        totalVisits = visits.size,
        classrooms = byClassroom(visits),
        buildings = byBuilding(visits),
    )

    const val UNKNOWN = "未知"

    /** 日期文本（ISO yyyy-MM-dd）解析；解析不出返回 null（统计/展示时丢弃，不猜）。 */
    fun parseDate(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()
}
