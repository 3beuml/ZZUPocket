package com.zzupocket.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * 课表与日程的语义色（P2-B 视觉审计）：今天列的淡底、网格线、课程块次要文字、
 * 自定义日程块/行底色、徽章描边、考试周高亮、考试块配色、壁纸文字投影。
 */
object AppScheduleColors {

    /** 课表：今天那一列的表头底色（strong=true 重一档，网格内更淡）。 */
    fun todayColumnTint(tint: Color, strong: Boolean): Color =
        tint.copy(alpha = if (strong) 0.30f else 0.15f)

    /** 课表网格线。 */
    @Composable fun gridLine(): Color =
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    /** 彩色课程块里的次要文字。 */
    fun blockSecondaryText(fg: Color): Color = fg.copy(alpha = 0.85f)

    /** 壁纸模式下压在照片上的文字投影。 */
    fun wallpaperShadowColor(surface: Color): Color = surface.copy(alpha = 0.7f)

    /** 自定义日程行底色。 */
    @Composable fun planRowTint(): Color =
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)

    /** 课程总览/详情里「已自定义」等小徽章的描边。 */
    @Composable fun badgeBorder(): Color =
        MaterialTheme.colorScheme.primary.copy(alpha = 0.50f)

    /** 考试周横幅里高亮那天的底色。 */
    @Composable fun examWeekHighlight(): Color =
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)

    /** 课程冲突卡的强调描边（accent 由调用方按冲突/占位取色）。 */
    fun conflictAccentBorder(accent: Color): Color = accent.copy(alpha = 0.40f)

    /** 考试块配色：深色把 tertiaryContainer 压暗，与课程块同档；浅色沿用原容器色。 */
    @Composable fun examBlockColors(dark: Boolean): Pair<Color, Color> {
        val scheme = MaterialTheme.colorScheme
        return if (dark) {
            lerp(scheme.tertiaryContainer, Color.Black, 0.32f) to Color.White
        } else {
            scheme.tertiaryContainer to scheme.onTertiaryContainer
        }
    }
}
