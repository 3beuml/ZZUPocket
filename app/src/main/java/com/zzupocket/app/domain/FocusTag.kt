package com.zzupocket.app.domain

/**
 * 专注标签（科目）—— 纯领域模型。
 *
 * 界面与统计只认它；Room 实体 `data.db.FocusTagEntity` 留在 data 层，
 * 映射见 `data/repo/FocusRepository`。这样 ui 不会反向依赖数据库实现细节。
 *
 * 课名是天然的候选标签，但**不预先生成** —— 只有用户真用过的标签才落库，
 * 免得一进去就塞 20 个没用的芯片。
 *
 * 排序（`sortOrder`）与创建时刻由存储自己维护，读侧拿到的就是排好序的列表，
 * 所以它们不进领域模型 —— 展示层不需要为「存储书签」买单。
 */
data class FocusTag(
    val id: Long,
    val name: String,
    /** 0 表示"未指定颜色"，界面用主题色 */
    val colorArgb: Int = 0,
    /** 归档后不出现在选择列表里，但历史记录的标签名照旧显示 */
    val archived: Boolean = false,
)
