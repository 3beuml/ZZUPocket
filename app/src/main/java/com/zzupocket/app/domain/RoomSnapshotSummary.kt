package com.zzupocket.app.domain

/**
 * 空教室「本地快照清单」的一行：某天某校区存了多少间、覆盖多少栋楼、什么时候抓的。
 *
 * 它是 Room 的**查询投影**（不是表实体，没有 @Entity 注解），界面要直接渲染它
 * （筛选面板的「本地保存」区、诊断页的快照卡）。之前它挂在 `data.db` 里，
 * 逼得 ui 写全限定名 —— 那是 Room 实现细节泄漏到最上层。
 *
 * 现在模型在领域层，`data.db` 的查询结果与 `data.repo` 的返回值都用它。
 */
data class RoomSnapshotSummary(
    val date: String,
    val campusId: Long,
    val campusName: String,
    /** 该天存了多少间教室 */
    val rooms: Int,
    /** 覆盖了多少栋楼——筛选时段抓取的旧数据会只有一两栋，用这个标记"疑似残缺" */
    val buildings: Int,
    val fetchedAt: Long,
)
