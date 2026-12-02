package com.zzupocket.app.core

/**
 * 桌面小组件的展示偏好常量（存进 [UiPrefsStore] 的字符串值）。
 *
 * 这些值原本定义在 ui/widget/WidgetSchedule 里，导致 data/prefs/UiPrefsStore 反向依赖 ui 层。
 * 它们是「偏好存储与渲染共用的纯字符串常量」，归属 core 层，让 data 与 ui 都单向依赖 core。
 */
object WidgetStyleDefaults {

    /** 「2×2 下一节课」/「今明课表」行样式偏好值 */
    const val ROW_MODE_AUTO = "auto"
    const val ROW_MODE_STACKED = "stacked"
    const val ROW_MODE_COMPACT = "compact"
    const val ROW_MODE_MINI = "mini"

    /** 字号档「自动」占位值（非具体档位，渲染时据此判档回退） */
    const val COMPACT_TIER_AUTO = "auto"

    /** 表头样式：经典（默认，兼容旧观感） */
    const val HEADER_CLASSIC = "classic"

    /** 表头样式：紧凑（PR #18 风格） */
    const val HEADER_COMPACT = "compact"
}
