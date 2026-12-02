package com.zzupocket.app.domain

/**
 * 研究生课表的**扁平展示单元**（本周视图用）。
 *
 * 为什么单独建一个模型：研究生系统那边的原始 DTO 把星期放在"天槽下标"里、节次塞在
 * `ZS` 文本里（见 `data/gms/GmsScheduleSource.currentWeek()`），直接给 UI 会很难读。
 *
 * 它是纯数据、且 ui 要直接渲染它，所以放领域层 —— data/gms 保留同名 typealias 转发，
 * 既有调用点零改动。
 */
data class GradLesson(
    /** 1..7 = 周一..周日 */
    val weekday: Int,
    /** 第几节（1 起） */
    val period: Int,
    val courseName: String,
)
