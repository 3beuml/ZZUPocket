package com.zzupocket.app.ui.widget

import com.zzupocket.app.core.WidgetStyleDefaults

/*
 * 小组件「尺寸/布局」纯计算。
 *
 * 从 WidgetSchedule（原本 1177 行的 object）里整块搬出来：这些函数只做
 * 整数算术、不碰 Session/Plan/RemoteViews，是最好单测的一层（WidgetScheduleTest 68 项）。
 * 原 object 保留同名转发方法，调用方与单测零改动。
 */
object WidgetLayout {
    fun weekRowHeightDp(heightDp: Int, slotCount: Int, chromeDp: Int = WEEK_CHROME_DP_FOR_RENDER): Int {
        if (heightDp <= 0 || slotCount <= 0) return 0
        return ((heightDp - chromeDp) / slotCount).coerceIn(30, 120)
    }

    /** 课名字号按列宽分档：≥58dp 用 11dp，48~57 用 10dp，7 列的 43dp 用 9dp */

    fun weekNameSizeDp(columnWidthDp: Int): Int = when {
        columnWidthDp <= 0 -> 11
        columnWidthDp >= 58 -> 11
        columnWidthDp >= 48 -> 10
        else -> 9
    }

    /** 地点行：列宽 ≥40（7 列的 43dp 也在内）、行高扣掉课后还有富余才显示（7.5dp 一行，超宽省略） */

    fun weekShowPlace(columnWidthDp: Int, rowHeightDp: Int): Boolean =
        columnWidthDp >= 40 && rowHeightDp >= 64

    /** 时间行（开始时刻）：列宽 ≥40、行高 ≥54 才显示 */

    fun weekShowTime(columnWidthDp: Int, rowHeightDp: Int): Boolean =
        rowHeightDp >= 54 && columnWidthDp >= 40

    /** 列宽放不下完整时间段（<52dp）时，时间行只显示开始时刻（7 列的 43dp 命中） */

    fun weekTimeIsShort(columnWidthDp: Int): Boolean = columnWidthDp in 1..51

    /** 课名最多几行：行高在扣掉地点/时间后还能放几行（至少 1，至多 3） */

    fun rowNaturalHeightDp(nameLines: Int): Int =
        COURSE_ROW_HEIGHT_DP + (nameLines.coerceIn(1, NAME_MAX_LINES) - 1) * NAME_LINE_EXTRA_DP

    /**
     * 4×2 行的自然高度，按行样式分账：
     *  - auto/mini：两行式口径（mini 内容更少但账多记无害，剩余高度反正摊给行）；
     *  - stacked（竖排三行）：多一行小字，同 [COURSE_ROW_HEIGHT_DP] 的构成再加一行小字号行。
     *    显式行高必须 ≥ 内容高，否则裁字（2026-11-01 病根）——竖排的账本必须分开记。
     */

    fun columnRows(heightDp: Int): Int {
        if (heightDp <= 0) return 2
        return ((heightDp - LIST_CHROME_DP) / COURSE_ROW_HEIGHT_DP).coerceIn(1, 5)
    }

    /**
     * 行字号按画布高度分档（issue #6）：不同启动器的 4×2 槽位高度差异大，
     * 一套字号打天下会在矮盒子上裁字。≥170dp 标准档（课名 13 / 小字 12），
     * 更矮用紧凑档（12 / 11）；返回 (课名, 小字)。
     */

    fun rowFontSizes(heightDp: Int): Pair<Int, Int> =
        if (heightDp <= 0 || heightDp >= 170) 13 to 12 else 12 to 11

    /**
     * 「2×2」两行课程各自画成什么形态（issue #13 五轮，2026-11-06，HyperOS rc2 实证后的重做）。
     *
     * ⚠️ 五轮教训：四轮的阶梯最后一档是"收 0（不画）"，判档门槛又依赖启动器报数 ——
     * HyperOS 2×2 的可用空间离紧凑档门槛只差 1~7dp，直接掉底变成"只剩一节课 +
     * 大片空白"。**"藏起一节课"永远不应该是任何高度档位的出口**，所以 HIDE 删除，
     * 最低档改成"单行一行式"——它小到任何合法盒子（minResize 110dp）都放得下。
     */

    /** 「2x2」渲染层的可用高度 = 画布 - 固定开销；读不到尺寸返回 0（走自然高分支） */
    fun nextClassAvailableDp(heightDp: Int): Int =
        nextClassAvailableDp(heightDp, NEXT_CLASS_CHROME_DP)

    /** 同上，固定开销由渲染层实测 */
    fun nextClassAvailableDp(heightDp: Int, chromeDp: Int): Int =
        if (heightDp <= 0) 0 else (heightDp - chromeDp).coerceAtLeast(0)

    /**
     * 竖排行（课名 / 地点 / 时间段各占一行）的自然高。
     *
     * 竖排 = 单行版式（[COURSE_ROW_HEIGHT_DP]=44：课名 + "地点·时间"一行）多出一行地点小字：
     * 13dp 行 + 2dp 行距 ≈ 15dp。课名换行另加 [NAME_LINE_EXTRA_DP]。
     */

    fun blockHeightDp(heightDp: Int): Int {
        if (heightDp <= 0) return 0
        val fit = (heightDp - BLOCK_CHROME_DP - 4) / 2
        return fit.coerceIn(48, 51 + 18)
    }

    /** 一行课最多显示多少信息（宽度越窄，越先舍弃次要信息） */

    fun nameLineCount(name: String, columnWidthDp: Int, nameSizeDp: Int = 13): Int {
        if (columnWidthDp <= 0 || name.isBlank()) return 1
        val em = name.sumOf { ch -> if (ch.code > 0x2E80) 1.0 else 0.55 }
        // 列宽里要扣掉色条(3dp)和它与文字的间距(8dp)
        val usable = (columnWidthDp - 11).coerceAtLeast(nameSizeDp)
        val lines = kotlin.math.ceil(em * nameSizeDp / usable).toInt()
        return lines.coerceIn(1, NAME_MAX_LINES)
    }

    /** 一行课的自然高度 = 基准（一行课名）+ 每多一行课名 +[NAME_LINE_EXTRA_DP] */

    /** 4x2 一列的固定开销（卡片内边距 + 周次 + 列头等） */
    internal const val LIST_CHROME_DP = 58

    /** 行块额外开销（除课程行以外的固定高度） */
    internal const val BLOCK_CHROME_DP = 57

    /** 2x2 表头等固定开销 */
    internal const val NEXT_CLASS_CHROME_DP = 44

    /** 表头 + 周次行的固定开销 */
    internal const val WEEK_CHROME_DP_FOR_RENDER = 62

    /** 一行课程的自然高 */
    internal const val COURSE_ROW_HEIGHT_DP = 44

    /** 课名多一行时额外增加的高度 */
    internal const val NAME_LINE_EXTRA_DP = 16

    /** 课程行里课名最多画几行 */
    internal const val NAME_MAX_LINES = 2

}
