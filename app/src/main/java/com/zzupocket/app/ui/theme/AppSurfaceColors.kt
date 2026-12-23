package com.zzupocket.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * 失败卡与骨架屏的语义色（P2-B 视觉审计）。
 *
 * 这几个值由调用方传入的基色（content / onSurfaceVariant）派生透明度，
 * 不是 MaterialTheme 直接取色，所以单独成组。
 */
object AppSurfaceColors {

    /** 失败卡里的次要信息（数据截至时间）。 */
    fun failureMeta(content: Color): Color = content.copy(alpha = 0.75f)

    /** 失败卡里的补充说明。 */
    fun failureNote(content: Color): Color = content.copy(alpha = 0.85f)

    /** 失败卡里的技术细节（最弱一档）。 */
    fun failureDetail(content: Color): Color = content.copy(alpha = 0.65f)

    /** 资讯列表加载中的骨架条。 */
    fun skeleton(base: Color, alpha: Float): Color = base.copy(alpha = alpha)
}
