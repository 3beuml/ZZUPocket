package com.zzupocket.app.ui.components

import androidx.compose.ui.graphics.vector.ImageVector

/** dock 上的一格：路由 + 文案 + 选中/未选中两个图标 */
data class DockTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
    /** 未选中态用线性版本（M3 惯例：outlined ↔ filled 区分选中） */
    val outlinedIcon: ImageVector,
)

/**
 * 悬浮胶囊此刻的状态，由调用方按**页面状态**算好。
 *
 * [dark] 是生效的深浅（和主题同一口径，不是系统深浅）；
 * [transparentOverWallpaper] 是壁纸模式下开着「透明导航栏」—— 胶囊更透，浮在照片上。
 */
data class DockUiState(
    /** 当前选中的路由 */
    val selectedRoute: String?,
    val dark: Boolean,
    val transparentOverWallpaper: Boolean,
    /** 这一格的图标右上角亮红点；null = 都不亮 */
    val badgeRoute: String?,
)
