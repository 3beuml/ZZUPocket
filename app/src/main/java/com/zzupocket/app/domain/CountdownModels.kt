package com.zzupocket.app.domain

import kotlinx.serialization.Serializable

/**
 * 考试/日程倒计时（D13）：计时段顶部一行显示最近的那个，可整体关闭。
 * 存储 = DataStore JSON 列表（待定项已确认），不进 DB、不做单条启用开关。
 */
@Serializable
data class Countdown(
    val id: Long = 0L,
    val title: String = "",
    /** 目标日本地 0 点的 epoch 毫秒（D-X 按自然日计算） */
    val targetEpochMs: Long = 0L,
)
