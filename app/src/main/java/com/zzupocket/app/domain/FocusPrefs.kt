package com.zzupocket.app.domain

/*
 * 学习记录偏好的**数据模型**（纯数据，无 Android 依赖）。
 *
 * 从 data/prefs/FocusPrefsStore.kt 搬出来：ui 的 FocusUiState 直接持有它，
 * 不该为此 import data 层。真正碰 DataStore 的 FocusPrefsStore 仍留在 data。
 */

/**
 * 学习记录偏好。
 *
 * A1 之后这里只留**记录器真正用得到**的东西：到点轻震、上次科目/地点、自定义地点、
 * 倒计时、以及"正在跑的那一段"的快照。
 *
 * 被删掉的是番茄钟那套配置（预设 / 专注·短休·长休分钟 / 长休间隔 / 自动开始）：
 * 学习记录是正计时驱动，时长由用户当次在计时区选（`softCapMinutes` 只给休息段一个
 * 软上限），不再有"每段跑多少分钟"的全局设置，所以这些字段既没有读方、也没有语义。
 */
data class FocusPrefs(
    /** 到点轻震一次：段落结束短震一下，不出声。默认关——默认完全静音（D11）。 */
    val vibrateOnDone: Boolean = false,
    /** 上一次用的标签，下次默认选中 —— 减少每次都要点一下的摩擦 */
    val lastTagId: Long? = null,
    val lastTagName: String = "",
    /** 上一次的地点（D10 沿用上次）；空 = 未记录 */
    val lastPlaceKind: String = "",
    val lastPlaceDetail: String = "",
    /** 用户自定义的地点大类（默认六类之外自己加的） */
    val customPlaceKinds: List<String> = emptyList(),
)
