package com.zzupocket.app.core

/**
 * 版本号比较（**纯字符串逻辑**，有单测见 `AppUpdateTest`）。
 *
 * 刻意用 versionName 语义比较而不是 versionCode：versionCode 是构建期间的数字，
 * 远端 release 只有 tag/versionName，用同一口径即可；激进用户从 0.32.4 直跳
 * 0.33.0 也天然正确。
 *
 * 为什么在 core：它不碰网络、不碰 Android，只是两个版本串的比较；界面（"有没有新版"
 * 的红点判定）也要用它，放在 data 层会逼 ui 反向依赖。
 */
object AppVersion {

    private val RC_SUFFIX = Regex("-rc[0-9]+$")

    /** 当前版本是不是预发布 RC（发版规范约定预发布只用 `-rcN` 后缀）。 */
    fun isPrerelease(versionName: String?): Boolean =
        versionName?.trim()?.let { RC_SUFFIX.containsMatchIn(it) } == true

    /**
     * 一次 release 到另一个 release 的比较：1 = a 更新，0 = 相同，-1 = a 更旧。
     *
     * 口径（对 AppUpdateTest 承诺）：
     *  · 前缀 v/V 自动剥掉；每段只取**开头连续数字**当值（"0-rc1" 当 0），非法段当 0；
     *  · 数字段严格相等时，走**预发后缀规则**：无后缀（正式版）比带后缀新 ——
     *    `0.33.0-rc1 < 0.33.0`，这对装机了 rc 的用户意味着：正式版发布后红点会亮；
     *  · 两个都带后缀（rc 之间）比后缀里的数字（rc2 > rc1）。
     */
    fun compare(a: String?, b: String?): Int {
        fun parts(v: String?): Pair<List<Int>, String?> {
            if (v == null) return emptyList<Int>() to null
            val s = v.trim().removePrefix("v").removePrefix("V")
            val digits = Regex("^\\d+(?:\\.\\d+)*").find(s)?.value
            val core = digits ?: ""
            val suffix = if (core.length < s.length) s.drop(core.length).trim() else null
            val nums = core.split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
                .takeIf { core.isNotEmpty() } ?: emptyList()
            return nums to suffix
        }
        val (left, leftSuffix) = parts(a)
        val (right, rightSuffix) = parts(b)
        val n = maxOf(left.size, right.size)
        for (i in 0 until n) {
            val x = left.getOrElse(i) { 0 }
            val y = right.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y).coerceIn(-1, 1)
        }
        // 数字打平：预发后缀定先后 —— 正式 > 预发；rc 之间比后缀数字
        if (leftSuffix != rightSuffix) {
            if (leftSuffix == null) return 1
            if (rightSuffix == null) return -1
            fun tail(s: String): Int =
                Regex("\\d+").find(s)?.value?.toIntOrNull() ?: 0
            return tail(leftSuffix).compareTo(tail(rightSuffix)).coerceIn(-1, 1)
        }
        return 0
    }

    /**
     * 红点 = 远端有比本地**新**的版本，且不是用户已经点过「不再提醒」的那一个。
     * 屏蔽只认具体版本：之后出了更新的版本，仍然会提醒 —— 所以这里只判不等。
     */
    fun shouldShowDot(current: String?, latest: String?, muted: String?): Boolean =
        latest != null &&
            compare(latest, current) > 0 &&
            (muted == null || compare(latest, muted) != 0)
}
