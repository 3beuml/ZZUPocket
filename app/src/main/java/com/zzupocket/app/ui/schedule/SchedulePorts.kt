package com.zzupocket.app.ui.schedule

import com.zzupocket.app.domain.AcademicTrack

/**
 * 课表页需要的「认证 + 学籍判定」窄口子。
 *
 * 为什么不直接注入 `AuthRepository` / `AppGraph.detectAcademicTrack`：
 *  - `AuthRepository` 在 `data.auth`，`tools/check-architecture.sh` 只放行 ui 注入
 *    Repository（data.repo）与 `*Store`；
 *  - 学籍探测是 `AppGraph` 上的函数，没有可替身的类型。
 *
 * 照 `LoginPorts` / `ElectricityPorts` 的做法：接口声明在 ui 层，由 `AppGraph`
 * 提供默认实现。这样 [ScheduleViewModel] 才能在没有 Android 环境、不初始化
 * AppGraph 的纯 JVM 单测里构造出来。
 */
interface SchedulePorts {

    /** 本地令牌是否有效（决定首屏是课表还是登录引导） */
    fun isLoggedIn(): Boolean

    /** 取 CAS 令牌做学籍探测（可能刷新会话，是网络调用） */
    suspend fun requireCasToken(): String

    /** 问一次本科教务：200=本科、401/403=研究生、其它=不确定（null） */
    suspend fun detectAcademicTrack(token: String): AcademicTrack?
}
