package com.zzupocket.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.zzupocket.app.ui.theme.LocalAppStyle

/**
 * 全应用统一的「玻璃卡」容器 —— 今天页/设置页/电费/校园卡等所有功能块的底座。
 *
 * 配方沿袭悬浮胶囊 dock（那里是 "重一档"），但 fill 在 0.33.0-rc2 修成**近实底**：
 * rc1 曾用 surface@0.6 直叠在页底上——半透明叠同色底 = 卡面色与页面底一致，
 * 存在感只剩灰描边+影环，读作"凹陷的暗框"；而设置页因为内部 ListItem 自带
 * 不透明 surface 底，天然是"实底白卡+描边"，恰好成为用户认可的那套观感。
 * 所以现在把 fill 提到近实（@0.92），所有页面一张脸；"真透"留给将来的透明方案。
 *
 *  · 0.5dp outlineVariant 细描边 —— 轻浮片的边界，替代实底色块的对撞；
 *  · 2dp 自绘窄软影 —— 比 dock 的 6dp 更轻（卡片多而密，影子重了会成片灰晕）。
 *
 * 上面这些数值都在 [com.zzupocket.app.ui.theme.AppStyle] 的 tokens 里（[LocalAppStyle] 下发），
 * 这里只负责按深浅取用：以后加风格时改 tokens，不用动这个组件。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val style = LocalAppStyle.current
    // 0.34.1-rc3 对齐 M3 规约（参考 Tivi 的做法）：深色不再手调容器色，直接
    // 给真 tonalElevation —— 组合层会在深色下按 elevation 自动把表面往 surfaceTint
    // 方向提亮，这正是 Material 里"卡片浮在纸上"的原生机制。浅色保持原配方。
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val shape = RoundedCornerShape(style.cardCorner)
    Surface(
        shape = shape,
        color = if (isDark) {
            MaterialTheme.colorScheme.surface
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = style.cardFillAlpha)
        },
        tonalElevation = if (isDark) style.cardDarkTonalElevation else 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(
            style.cardBorderWidth,
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(
                        alpha = if (isDark) style.cardBorderTopAlphaDark else style.cardBorderTopAlphaLight,
                    ),
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = style.cardBorderBottomAlpha),
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = style.cardBorderBottomAlpha),
                ),
            ),
        ),
        modifier = modifier.shadow(
            elevation = style.cardShadow,
            shape = shape,
            clip = false,
        ),
    ) {
        Box(content = { content() })
    }
}
