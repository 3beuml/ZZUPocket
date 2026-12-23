package com.zzupocket.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 固定色 / 浮层色（P2-B 视觉审计）。
 *
 * 这里刻意不跟深浅主题走：
 *  - 图书馆 WebView 页面本身固定浅色，深色模式下浅字压白底会看不清；
 *  - 图片裁剪浮层压在照片上，需要固定白线；
 *  - 页面转场遮罩是黑色半透明。
 */
object AppOverlayColors {

    val webBackground: Color = Color.White
    val webBrand: Color = Color(0xFF2F6BDF)
    val webTextPrimary: Color = Color(0xFF1C1B1F)
    val webTextSecondary: Color = Color(0xFF49454F)

    /** 裁剪框的细白线。 */
    val cropGuide: Color = Color.White.copy(alpha = 0.45f)
    val cropGuideLabel: Color = Color.White.copy(alpha = 0.70f)
    val cropGuideStrong: Color = Color.White.copy(alpha = 0.90f)

    /** 页面转场时压暗背景的遮罩。 */
    val scrim: Color = Color.Black
}
