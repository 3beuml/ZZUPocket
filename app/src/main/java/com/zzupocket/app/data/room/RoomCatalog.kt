package com.zzupocket.app.data.room

import android.content.Context
import com.zzupocket.app.domain.RoomCatalogData
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * 宿舍房间表加载器（纯数据模型已提升到 domain，见
 * [com.zzupocket.app.domain.RoomCatalogData] / [com.zzupocket.app.domain.RoomBuilding] 等）。
 *
 * 数据来自社区项目 **ZZU-Electricity-Monitor**（MIT）维护的 `rooms/{99,101..105}.json`
 * 六个区域文件，已精简成"**校区 → 楼栋 → 照明/空调房号列表**"（见 assets/rooms.json）。
 * 生成脚本与原始副本在作者本机 `_research/`（原始文件不入库）。
 *
 * 为什么内置而不是联网取：这是用来**选房间**的，断网也得能选；而且它变化很慢
 * （新楼落成才会变），跟着版本发就行。取不到时会抛出异常，界面会退化成"手动填房间 ID"。
 */
class RoomCatalog(private val context: Context) {

    private var cached: RoomCatalogData? = null

    suspend fun load(): RoomCatalogData = cached ?: withContext(Dispatchers.IO) {
        val text = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        val parsed = JSON.decodeFromString<RoomCatalogData>(text)
        cached = parsed
        parsed
    }

    /**
     * 拿**一个**房间 ID 换紧凑可读名（`柳20-101`）。
     *
     * 用途：老用户（或手动填过 ID 的人）本来只会看到 `99-16--31-101` 这种内部代码，
     * 有了反查就能直接显示寝室号，不需要他们再去选一次房间。查不到返回 null。
     *
     * ⚠️ 一次只查一个房间，别写成"两个 ID 一起查第一个能查到的" ——
     * 照明与空调**可以是两个不同的房间**，混着查会让两张卡显示同一个名字
     * （历史上就是这么错的，用户看到的是"怎么查都显示我自己寝室"）。
     */
    suspend fun labelForRoom(roomId: String?): String? {
        if (roomId.isNullOrBlank()) return null
        val data = runCatchingCancellable { load() }.getOrNull() ?: return null
        val hit = data.locate(roomId) ?: return null
        val label = hit.building.shortLabel(hit.room)
        // 楼栋简称跨校区会重名（北1 / 东1 / 南1 都是一号楼），非主校区带上校区名
        return if (hit.campus.code == MAIN_CAMPUS_CODE) label else "${hit.campus.name} $label"
    }

    companion object {
        const val ASSET = "rooms.json"

        /** 主校区的 area 码（也是默认校区；界面上的简称在这一个校区里不需要前缀） */
        const val MAIN_CAMPUS_CODE = "99"

        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
