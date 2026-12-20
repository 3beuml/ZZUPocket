package com.zzupocket.app.ui.components

/**
 * 学号脱敏：保留首 4 位与末 2 位（如 `2024****01`）；不足 8 位的只留前 2 位。
 *
 * 「设置」页顶部的账号条和账号页用。不显示完整学号：这两个页面经常被人从旁边看到，
 * 而显示学号只需要回答"是不是我自己的账号"。
 */
fun maskStudentId(raw: String): String {
    val t = raw.trim()
    return when {
        t.length >= 8 -> t.take(4) + "****" + t.takeLast(2)
        t.length >= 4 -> t.take(2) + "****"
        else -> t
    }
}
