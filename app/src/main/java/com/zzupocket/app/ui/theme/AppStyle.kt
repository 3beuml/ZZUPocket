package com.zzupocket.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 一套**风格**的全部形态决定：圆角、透明度、描边、阴影、尺寸。
 *
 * ## 它管什么、不管什么
 *
 * 颜色（配色、深浅、对比度、保留颜色）是另一条轴，仍然由 [androidx.compose.material3.MaterialTheme]
 * 的 colorScheme 负责。这里只管"形状与材质"：卡片多圆、多透、描边多细，dock 多高、浮多高。
 * 两条轴正交 —— 任何风格 × 任何配色都应该成立。
 *
 * ## 现在的状态：只有一套，数值等于历史写死的那些
 *
 * [MaterialYou] 就是现状（2026-12-20 之前这些数值散在 [com.zzupocket.app.ui.components.GlassCard]
 * 和悬浮胶囊 dock 的代码里）。把它们收进 tokens **不改变任何观感**，只是让以后加风格时
 * 有一个唯一的落点：新增一套 = 新增一个 [AppStyle] 实例 + 一个切换入口，不用再去翻各个组件。
 *
 * ## 谁读它
 *
 * 只有 `ui/components` 里的基础容器（卡片、dock）读 [LocalAppStyle]；功能页面照旧只用
 * `MaterialTheme` 和组件，不直接读 tokens（`tools/check-architecture.sh` 里有护栏：
 * 功能页里不许再新增写死的样式数值）。
 */
@Immutable
data class AppStyle(
    // ── 卡片（GlassCard）────────────────────────────────────────────
    /** 卡片圆角 */
    val cardCorner: Dp = 16.dp,
    /** 浅色下卡面的不透明度：接近实底。半透明叠在同色页底上会读成"凹陷的暗框"，所以不取太低 */
    val cardFillAlpha: Float = 0.92f,
    /** 卡片下方那道窄软影。卡片多而密，影子重了会成片灰晕 */
    val cardShadow: Dp = 2.dp,
    /** 描边宽度：替代实底色块的对撞，给轻浮片一条边界 */
    val cardBorderWidth: Dp = 0.5.dp,
    /** 描边上缘的受光（浅色 / 深色各一档） */
    val cardBorderTopAlphaLight: Float = 0.16f,
    val cardBorderTopAlphaDark: Float = 0.10f,
    /** 描边下缘的落影色不透明度 */
    val cardBorderBottomAlpha: Float = 0.5f,
    /** 深色下卡面的 tonal elevation：M3 原生的"卡片浮在纸上"机制 */
    val cardDarkTonalElevation: Dp = 2.dp,

    // ── 悬浮胶囊 dock ───────────────────────────────────────────────
    val dockCorner: Dp = 28.dp,
    val dockHeight: Dp = 56.dp,
    val dockHorizontalPadding: Dp = 20.dp,
    val dockVerticalPadding: Dp = 8.dp,
    /** 胶囊在普通页面上的不透明度：半透明 + 细描边，融进页面底色 */
    val dockFillAlpha: Float = 0.5f,
    /** 壁纸模式下开着「透明导航栏」时更透：刻意浮在照片上 */
    val dockFillAlphaOverWallpaper: Float = 0.35f,
    /** tonal elevation：自由浮起的高度 */
    val dockElevation: Dp = 6.dp,
    /** 深色非壁纸档的 elevation：6dp 在深底上是一圈"更黑的晕"，降到只微微浮起 */
    val dockElevationDark: Dp = 1.dp,
    val dockBorderWidth: Dp = 0.5.dp,
    /** 玻璃边：上缘受光（白）、下缘落影（outlineVariant） */
    val dockBorderTopAlpha: Float = 0.25f,
    val dockBorderBottomAlpha: Float = 0.6f,
    /** 每一格的选中泡直径 */
    val dockItemSize: Dp = 40.dp,
    val dockIconSize: Dp = 23.dp,
    /** 浅色下选中泡的不透明度（深色用 primaryContainer 实底，不走这个值） */
    val dockSelectedBubbleAlpha: Float = 0.85f,
) {
    companion object {
        /** 默认风格：即现状 */
        val MaterialYou = AppStyle()
    }
}

/**
 * 当前生效的风格。基础容器（卡片、dock）从这里读 tokens。
 * 默认值就是 [AppStyle.MaterialYou]：现在只有这一套，所以 [ZZUPocketTheme] 还不下发；
 * 将来加风格切换时在主题里 provides，没有包主题的地方（单测、预览）也照样能画。
 */
val LocalAppStyle = staticCompositionLocalOf { AppStyle.MaterialYou }
