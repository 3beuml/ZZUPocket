package com.zzupocket.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.zzupocket.app.ui.theme.AppStyle
import com.zzupocket.app.ui.theme.LocalAppStyle

/**
 * 悬浮胶囊 dock —— 覆盖层（由调用方用 modifier 对齐到内容区底部）。
 *
 * 配方：半透明面板 + 玻璃边 + 窄软落地影。所有数值来自 [LocalAppStyle]
 * （2026-12-20 从 AppNav 里抽出来，数值原样搬进 tokens，观感不变）。
 *
 * 之前的深度线索教训仍然有效：阴影 = tonal 大面积泛光是错的，错不在阴影本身；
 * 窄软方向影 + 上缘受光的 bevel 才是"物体浮在纸上"的读法。
 *
 * [state] 说了哪一格选中、深浅、是否浮在壁纸上、哪一格亮红点。
 */
@Composable
fun FloatingDock(
    tabs: List<DockTab>,
    state: DockUiState,
    onSelect: (DockTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = LocalAppStyle.current
    val shape = RoundedCornerShape(style.dockCorner)
    val color = dockColor(state, style)
    val elevation = dockElevation(state, style)

    // dock 是覆盖层，内容从胶囊底下穿过：胶囊以外的带子（左右留白、上下边距、四个圆角切角）
    // 既不绘制也不吃事件，点击会穿透到底下的内容（issue #12：设置页滚到底，点胶囊上缘
    // 留白会把「检测更新」弹窗拉起来）。给外层 Box 吸一层只吞 tap 的手势 ——
    // 不用 clickable，那会进语义树、被 TalkBack 读成一个可点控件；detectTapGestures 也不消费 move，
    // 带子上起手滑列表仍交给父级 scrollable。fillMaxWidth 是保险带：bounds 若随内部 Surface
    // 改动缩水，吞 tap 也不漏。
    Box(
        modifier = modifier.pointerInput(Unit) {
            detectTapGestures { /* 消费掉 tap，不下传 */ }
        },
    ) {
        Surface(
            shape = shape,
            color = color,
            tonalElevation = elevation,
            shadowElevation = 0.dp,
            border = BorderStroke(
                style.dockBorderWidth,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = style.dockBorderTopAlpha),
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = style.dockBorderBottomAlpha),
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = style.dockBorderBottomAlpha),
                    ),
                ),
            ),
            modifier = Modifier
                .navigationBarsPadding()
                .padding(
                    horizontal = style.dockHorizontalPadding,
                    vertical = style.dockVerticalPadding,
                )
                .fillMaxWidth()
                .height(style.dockHeight)
                .shadow(
                    elevation = elevation,
                    shape = shape,
                    clip = false,
                ),
        ) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                tabs.forEach { tab ->
                    DockItem(
                        tab = tab,
                        selected = tab.route == state.selectedRoute,
                        state = state,
                        onSelect = onSelect,
                        // weight 只有 RowScope 里才有：份额在这里定，传进去
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/** 胶囊面板色：深色非壁纸档直接用页面 surface；其余半透明，壁纸透明档更透 */
@Composable
private fun dockColor(state: DockUiState, style: AppStyle): Color = when {
    state.transparentOverWallpaper -> {
        MaterialTheme.colorScheme.surface.copy(alpha = style.dockFillAlphaOverWallpaper)
    }
    state.dark -> MaterialTheme.colorScheme.surface
    else -> MaterialTheme.colorScheme.surface.copy(alpha = style.dockFillAlpha)
}

/**
 * tonal elevation：深色非壁纸档只微微浮起 —— 6dp 投影在深底上是一圈"更黑的晕"；
 * 壁纸透明档是刻意浮在照片上的，保留自由浮起的高度。
 */
private fun dockElevation(state: DockUiState, style: AppStyle) = when {
    state.transparentOverWallpaper -> style.dockElevation
    state.dark -> style.dockElevationDark
    else -> style.dockElevation
}

/** dock 上的一格：点整格切换；选中时图标背后有一个圆形的泡 */
@Composable
private fun DockItem(
    tab: DockTab,
    selected: Boolean,
    state: DockUiState,
    onSelect: (DockTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = LocalAppStyle.current
    Box(
        modifier = modifier.clickable { onSelect(tab) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(style.dockItemSize)
                .clip(CircleShape)
                .background(selectedBubble(selected, state.dark, style)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (selected) tab.icon else tab.outlinedIcon,
                contentDescription = tab.label,
                tint = when {
                    !selected -> MaterialTheme.colorScheme.onSurfaceVariant
                    state.dark -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(style.dockIconSize),
            )
            // 角标（有新 release 时）：用户不点进设置页也能看到，
            // 点了就走切换 tab —— 比弹窗打扰温和得多。
            if (tab.route == state.badgeRoute) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 1.dp, y = (-1).dp)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error),
                )
            }
        }
    }
}

/**
 * 选中泡的颜色。
 * 深色下用 primaryContainer：比默认的 secondaryContainer（深色调 30）亮一档，且与
 * 「保留颜色」主色底是同一色相家族，更协调；浅色维持 secondaryContainer 原配方。
 */
@Composable
private fun selectedBubble(selected: Boolean, dark: Boolean, style: AppStyle): Color = when {
    !selected -> Color.Transparent
    dark -> MaterialTheme.colorScheme.primaryContainer
    else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = style.dockSelectedBubbleAlpha)
}
