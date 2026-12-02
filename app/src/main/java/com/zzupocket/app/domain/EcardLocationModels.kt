package com.zzupocket.app.domain

import kotlinx.serialization.Serializable

/**
 * 一卡通「在线房间树」与绑定房间的领域模型。
 *
 * 原本嵌套在 `data/ecard/EcardClient` 里，导致 ui（ElectricityViewModel / OnlineRoomDialog）
 * 与 repo（ElectricityRepository）要用这些类型都得 `import EcardClient`。提升到 domain 后：
 *  ui / repo 引用它们不再依赖具体 Client，SDK 内核边界更干净。
 */

/**
 * 一卡通里"一个房间"的完整定位。
 *
 * [room] 是**内部房间 ID**（如 `99-16--31-101`）—— 查电量时真正要传的那个字符串；
 * 其余字段是服务端给的可读名（实测形如 areaName=主校区、buildingName=松园15号楼、
 * levelName=照明房间、roomName=212房间），直接拿来显示即可。
 */
@Serializable
data class EcardLocation(
    val area: String = "",
    val areaName: String = "",
    val building: String = "",
    val buildingName: String = "",
    val level: String = "",
    val levelName: String = "",
    val room: String = "",
    val roomName: String = "",
) {
    /**
     * 界面用名，如「主校区 松园15号楼 212房间」。
     *
     * 故意的：**不要**把 levelName（"照明房间"/"空调房间"）拼进去 —— 表计卡片上已经写着
     * 「照明」/「空调」了，再拼一次就是"照明 照明房间"。
     *
     * `roomName` 为空时退回内部房间 ID（洛阳校区那种按楼层分类的服务端不给 roomName，
     * 只写楼名会让用户认不出是哪一间）。
     */
    val shortName: String
        get() = listOf(areaName, buildingName, roomName.ifBlank { room })
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { room }

    /** 这个绑定房间属于哪一路表计：层级名里带"空调"就算空调，其余都按照明处理 */
    val isAcMeter: Boolean get() = levelName.contains("空调")
}

/** 在线房间树的一个节点：[id] 就是往上一层传回去的值（房间层的 id 即完整房间 ID） */
@Serializable
data class LocationNode(val id: String = "", val name: String = "")

/** 一层房间树的查询结果 */
@Serializable
data class LocationLevel(
    /** 这一层的层级名（area / building / level / room …） */
    val locationType: String = "",
    /** 下一层要问什么；[end] 为 true 时无意义 */
    val nextLocationType: String? = null,
    /** true = 这一层已经是叶子（房间），选中的 id 直接就是房间 ID */
    val end: Boolean = false,
    val nodes: List<LocationNode> = emptyList(),
)

/**
 * 查询房间树的父级定位。
 *
 * 字段名与层级名一一对应（`locationType` 指的是**要问的那一层**，其余填已选中的祖先）：
 * `bigArea` / `area` / `building` / `unit` / `level` / `room` / `subArea`。
 */
@Serializable
data class LocationScope(
    val bigArea: String = "",
    val area: String = "",
    val building: String = "",
    val unit: String = "",
    val level: String = "",
    val room: String = "",
    val subArea: String = "",
) {
    /** 把某个层级选中的 id 填进去（层级名 → 字段名） */
    fun with(type: String, id: String): LocationScope = when (type.lowercase()) {
        "bigarea" -> copy(bigArea = id)
        "area" -> copy(area = id)
        "building" -> copy(building = id)
        "unit" -> copy(unit = id)
        "level" -> copy(level = id)
        "room" -> copy(room = id)
        "subarea" -> copy(subArea = id)
        else -> this
    }
}
