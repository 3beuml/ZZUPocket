package com.zzupocket.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 最小设计底座（P0 学习统计重构）：只定义统计页用到的间距/圆角与图表色板。
 *
 * 不重写 [ZZUPocketTheme]：动态取色、8 个预设、深浅色、深色对比度、深色保留颜色保持原样。
 * 后续全局视觉审计时再扩展为全 App 的 token；现在只服务于学习记录模块，避免过度设计。
 */
object AppTokens {
    /** 页面左右边距 / 卡片内边距。 */
    val SpacePage = 16.dp
    val SpaceCard = 16.dp

    /** 卡片之间的垂直间距。 */
    val SpaceBetweenCards = 12.dp

    /** 卡片内部小间距。 */
    val SpaceSmall = 8.dp
    val SpaceTiny = 4.dp

    /** 卡片圆角（与 [com.zzupocket.app.ui.components.GlassCard] 的 16dp 保持一致）。 */
    val CardCorner = 16.dp

    /** 小容器 / 输入 / 图表柱子的圆角。 */
    val SmallCorner = 8.dp

    /**
     * 科目标签的兜底色板（浅色模式）：用户没给标签设色（colorArgb == 0）时按标签 id 稳定取色。
     * 色相彼此区分；深色模式由 [subjectPalette] 提亮，保证与深色背景有足够对比。
     */
    private val subjectPaletteLight = listOf(
        Color(0xFF5B7CFA), // 蓝
        Color(0xFF2E9E6B), // 绿
        Color(0xFFE08A2E), // 橙
        Color(0xFF9B59D0), // 紫
        Color(0xFFD9534F), // 红
        Color(0xFF1E9FB8), // 青
        Color(0xFFB8860B), // 金
        Color(0xFF7A869A), // 灰蓝
    )

    private val subjectPaletteDark = listOf(
        Color(0xFF9DB4FF),
        Color(0xFF7FD6A8),
        Color(0xFFFFC078),
        Color(0xFFD3A6F5),
        Color(0xFFFF9E9A),
        Color(0xFF7FD4E6),
        Color(0xFFE6C56B),
        Color(0xFFB0BCCB),
    )

    val othersColorLight: Color = Color(0xFF9AA3B2)
    val othersColorDark: Color = Color(0xFF6E7887)

    fun subjectPalette(dark: Boolean): List<Color> = if (dark) subjectPaletteDark else subjectPaletteLight

    fun othersColor(dark: Boolean): Color = if (dark) othersColorDark else othersColorLight

    /** 无显式颜色时按科目稳定取色；id 为 null 时用主题色（由调用方决定）。 */
    fun fallbackSubjectColor(tagId: Long?, index: Int, dark: Boolean): Color {
        val palette = subjectPalette(dark)
        val seed = tagId ?: index.toLong()
        val idx = ((seed % palette.size) + palette.size).toInt() % palette.size
        return palette[idx]
    }
}
