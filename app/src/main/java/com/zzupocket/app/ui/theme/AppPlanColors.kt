package com.zzupocket.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 自定义日程块底色的语义色（P2-B 视觉审计）。
 *
 * 深浅模式各调一档透明度：深色压暗、浅色提亮，保证压在块上的文字看得清。
 */
object AppPlanColors {

    /** 自定义日程块底色的透明度。 */
    fun planBlockAlpha(dark: Boolean): Float = if (dark) 0.34f else 0.52f

    /** 自定义日程块底色：给定日程颜色按深浅模式取透明度。 */
    fun planBlockFill(color: Color, dark: Boolean): Color = color.copy(alpha = planBlockAlpha(dark))
}
