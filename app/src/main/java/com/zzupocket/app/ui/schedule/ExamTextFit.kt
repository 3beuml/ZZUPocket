package com.zzupocket.app.ui.schedule

/**
 * 考试块单行文本的自适应：先逐级缩字号，仍放不下就从**左边**截断、保留尾部
 * （与小组件 `WidgetSchedule.fitPlaceText` 同一套口径）。
 *
 * 纯计算、无 Android 依赖，便于单测。
 */
internal object ExamTextFit {

    data class Fit(val text: String, val fontSp: Float)

    /** CJK 记 1em、ASCII 记 0.55em（与小组件 / ScheduleText.fontAdjust 同口径） */
    fun widthEm(text: String): Float =
        text.sumOf { ch -> if (ch.code > 0x2E80) 1.0 else 0.55 }.toFloat()

    private fun charWidthEm(ch: Char): Float = if (ch.code > 0x2E80) 1f else 0.55f

    /** 估算文本在给定宽度/字号下折成几行（CJK 可任意断行，与 Compose 默认行为接近）。 */
    fun linesNeeded(text: String, maxWidthSp: Float, fontSp: Float): Int {
        if (text.isEmpty() || maxWidthSp <= 0f) return 1
        var lines = 1
        var cur = 0f
        for (ch in text) {
            if (ch == '\n') {
                lines++
                cur = 0f
                continue
            }
            val w = charWidthEm(ch) * fontSp
            if (cur > 0f && cur + w > maxWidthSp) {
                lines++
                cur = 0f
            }
            cur += w
        }
        return lines
    }

    /**
     * 多行版「左侧截断、保留尾部」：放不下 [maxLines] 行时从左侧逐字裁掉，
     * 直到「…」+ 尾部能放进 [maxLines] 行；尾部（房号 / 机房）完整保留。
     */
    fun fitTail(text: String, maxWidthSp: Float, fontSp: Float, maxLines: Int): String {
        if (maxLines <= 0) return ""
        if (linesNeeded(text, maxWidthSp, fontSp) <= maxLines) return text
        for (start in 1 until text.length) {
            val candidate = "…" + text.substring(start)
            if (linesNeeded(candidate, maxWidthSp, fontSp) <= maxLines) return candidate
        }
        return "…"
    }

    /**
     * @param maxWidthSp 可用宽度，单位与 sp 同口径（1sp 宽 1 单位）
     */
    fun fit(text: String, maxWidthSp: Float, maxSp: Float, minSp: Float): Fit {
        if (text.isBlank() || maxWidthSp <= 0f) return Fit(text, maxSp)
        val floor = minSp.coerceAtMost(maxSp).coerceAtLeast(1f)
        var size = maxSp
        while (size > floor) {
            if (widthEm(text) * size <= maxWidthSp) return Fit(text, size)
            size -= 0.5f
        }
        if (widthEm(text) * floor <= maxWidthSp) return Fit(text, floor)
        val budget = maxWidthSp - widthEm("…") * floor
        val tail = StringBuilder()
        for (i in text.indices.reversed()) {
            val candidate = text[i].toString() + tail
            if (widthEm(candidate) * floor > budget) break
            tail.insert(0, text[i])
        }
        return Fit("…" + tail, floor)
    }
}
