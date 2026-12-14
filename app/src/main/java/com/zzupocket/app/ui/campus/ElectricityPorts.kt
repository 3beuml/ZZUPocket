package com.zzupocket.app.ui.campus

import com.zzupocket.app.domain.RoomCatalogData

/**
 * 电费页需要的两个「窄口子」。
 *
 * 为什么不直接注入 `AuthRepository` / `RoomCatalog`：它们在 `data.auth` / `data.room`，
 * 属于 data 的内部实现，`tools/check-architecture.sh` 明令 ui 只能注入 Repository 与 *Store。
 * 而这两个类的实际用途又极窄（一个判登录、一个查房间可读名），为它们放宽护栏不划算。
 *
 * 于是在 ui 层声明接口、由 AppGraph 提供实现：既守住分层，也让 ViewModel 能单测。
 */
interface ElectricityPorts {

    /** 当前是否已登录（决定电费页显示"去登录"还是读数） */
    fun isLoggedIn(): Boolean

    /** 房间表：assets 里的静态文件，读一次就够；失败不影响手动填 ID */
    suspend fun loadRoomCatalog(): RoomCatalogData

    /** 房间号 → 可读名（"松园 2 号楼 302"）；查不到返回 null */
    suspend fun roomLabel(roomId: String?): String?
}
