package com.zzupocket.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 语义色（P2-B 视觉审计）：页面里反复出现的「某主题色 + 固定透明度」。
 *
 * 与 [AppTokens] 的间距/圆角/图表色板分开：这里只表达用途（进行中轻底色、趋势柱、
 * 网格线……），色值仍来自 MaterialTheme 的动态配色，不写死品牌色。
 * 深浅色 / 对比度调整只改这里；功能页不再自己拼 `.copy(alpha = …)`。
 *
 * 相关分组见 [AppSurfaceColors]（失败卡/骨架屏）、[AppScheduleColors]（课表/日程）、
 * [AppOverlayColors]（固定浅色 WebView、图片裁剪浮层、转场遮罩）。
 */
object AppSemanticColors {

    /** 时间轴「进行中」行与胶囊的轻底色。 */
    @Composable fun ongoingTint(): Color =
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f)

    /** 课程冲突警示底。 */
    @Composable fun conflictContainer(): Color =
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)

    /** 课程冲突描边。 */
    @Composable fun conflictBorder(): Color =
        MaterialTheme.colorScheme.error.copy(alpha = 0.40f)

    /** 计时盘空闲态的大字（压低存在感，让「开始记录」成为唯一焦点）。 */
    @Composable fun idleTimerText(): Color =
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)

    /** 趋势柱状图里未选中的柱。 */
    @Composable fun chartBar(): Color =
        MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)

    /** 热力图里没有记录那天的底色（0 档）。 */
    @Composable fun heatmapBase(): Color =
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.50f)

    /** 教室占用里当前节次的高亮底。 */
    @Composable fun roomHighlight(): Color =
        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.30f)

    /** 节次分隔线（大节之间，实线）。 */
    @Composable fun unitDividerStrong(): Color =
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)

    /** 节次分隔线（连排两节之间，虚线）。 */
    @Composable fun unitDividerWeak(): Color =
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

}
