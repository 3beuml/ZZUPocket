package com.zzupocket.app.ui.widget



data class WidgetCourse(
    val code: String,
    val name: String,
    val place: String,
    val startMin: Int,
    val endMin: Int,
    /** 起始大节（1..10）——周课表组件按它对齐节次行；0 = 未知（旧调用点） */
    val startUnit: Int = 0,
    /** 结束大节；0 = 未知 */
    val endUnit: Int = 0,
    /** 用户设置「时间显示为节次」；false（默认）= 显示时刻（10:00-11:35） */
    val timeAsPeriod: Boolean = false,
    /** 用户设置隐藏地点（小组件设置页）；隐藏是**显示层**的，数据原样保留 */
    val hidePlace: Boolean = false,
    /** 用户设置隐藏时间段 */
    val hideTime: Boolean = false,
) {
    /** "10:00" */
    val startText: String get() = WidgetSchedule.clock(startMin)

    /** "11:35" */
    val endText: String get() = WidgetSchedule.clock(endMin)

    /** "10:00-11:35" —— 与拾光课程表完全一致：**没有空格**的连字符写法 */
    val rangeText: String get() = "$startText-$endText"

    /** "第3-4节"；节次未知（0）时退回时刻 */
    val periodText: String get() =
        if (startUnit in 1..9 && endUnit >= startUnit) "第${startUnit}-${endUnit}节" else rangeText

    /** 组件上实际显示的时间文本——用户设置的唯一出口（时刻 / 节次 / 隐藏） */
    val timeText: String get() = if (hideTime) "" else if (timeAsPeriod) periodText else rangeText
}

/**
 * 课表组件的状态。
 *
 * 与拾光课程表一致：正在上课的那节算"还没下课的课"，所以不区分
 * "正在上课/下一节课" 两种状态 —— 边界就是 `end_time > now`。
 */
enum class WidgetCourseState {
    /** 库里没有课表数据（还没登录同步过） */
    NOT_SYNCED,

    /** 有课表数据，但今天不在教学周内（假期） */
    VACATION,

    /** 有还没下课的课 */
    HAS_COURSE,

    /** 今天排了课，但都上完了 */
    FINISHED_TODAY,

    /** 今天本来就排了空 */
    NO_COURSE_TODAY,
}

/**
 * 课表里的一行（4×2 与 2×2 共用同一套行样式）。
 *
 * 一个课程块 = 左侧课程色条 + **课名**（大）+ 下一行 **地点（左）／时间段（右）**（小字、弱色）。
 * 老师不显示 —— 用户明确要求（App 内"格子里不显示老师"的约定延续到组件）。
 */
data class WidgetCourseRow(
    val course: WidgetCourse,
    /** 地点，可能为空 */
    val place: String,
    /** `10:00-11:35` */
    val timeRange: String,
)

/**
 * 「4×2 课表」里的一列（今天 / 明天）。
 *
 * 与拾光课程表 `DoubleDaysNativeRenderer` 一致：一列要么**列出一串课**（[rows]），
 * 要么整列居中一句 [emptyText]（「无课程」）；列头是「今天 9.29 周二」这种**带日期**的写法，
 * 右上角还有「剩余 N 节」/「共有 N 节」。
 */
data class WidgetDayPlan(
    /** 「今天 9.29 周二」 */
    val header: String,
    /** 「剩余 2 节」/「共有 3 节」；空串表示不显示 */
    val footer: String,
    val rows: List<WidgetCourseRow>,
    /** rows 为空时整列显示的那句话：「无课程」 */
    val emptyText: String = "",
)

/** 「4×2 课表」的全部内容：右上角周次 + 左右两列 */
data class WidgetTwoDayPlan(
    /** 「第 5 周」；空串表示不显示 */
    val week: String,
    val today: WidgetDayPlan,
    val tomorrow: WidgetDayPlan,
    /**
     * 整块盖住内容的标题（「假期中」/「还没有课表数据」）；非空 = 走整块状态，两列都不画。
     *
     * 字段名不叫 vacation 了：假期和"还没同步过课表"是两件事，但呈现方式一样
     * （都是"这一整块现在没有课表可看"），所以共用这一个整块状态。
     */
    val overlayTitle: String = "",
    val overlayMessage: String = "",
    /** 4×2 行样式（小组件设置页）；auto=「地点｜时间」同行，stacked=竖排三行，mini=课名+时间 */
    val rowStyle: String = WidgetSchedule.ROW_MODE_AUTO,
) {
    val hasOverlay: Boolean get() = overlayTitle.isNotBlank()

    /** 当前样式对应的行形态标志（渲染层传给 courseRow） */
    val stackedRows: Boolean get() = rowStyle == WidgetSchedule.ROW_MODE_STACKED
    val miniRows: Boolean get() = rowStyle == WidgetSchedule.ROW_MODE_MINI
}

/**
 * 「2×2」组件的内容 —— 只回答一个问题：**我下一节是什么**。
 *
 * ```
 *   今天 · 第 4 周
 *  ▌大学物理                 ← 行样式（4×2 同款）：色条 + 课名 + 地点/时间段
 *    10:00 - 11:35
 *    南3 101
 *  ▌程序设计基础             ← 第二行 = 下一节（字号小一号）
 *    南3 202        14:00
 *
 * 演化史：中间那版做成了"星期表头 + 一行一节的列表"，真机上被否掉 —— 今天上完、
 * 明天又没课时整个内容区只剩一句状态看着像坏了，而且列表版把 4×2 的
 * 「明天的课看右边」文案带进了 2×2（2×2 没有右边）。随后回退成
 * "一节课大字 + 圆气泡 + 一行预告"；**2026-11-04 第二轮**：用户要求两节课都用
 * 4×2 的「色条 + 文字」行样式、圆气泡删除（剩几节的信息 4×2 页脚已有）——
 * 就是现在的两行形态。⚠️ "别改成整周多行列表"仍成立：这里只排到下一节为止。
 */
data class WidgetNextClassPlan(
    /** 「今天 · 第 4 周」/「明日预告 · 第 4 周」；状态态下为空 */
    val header: String,
    /** 表头最右边的周几（「周三」）；状态态下为空（PR #18 表头改版） */
    val headerWeekday: String = "",
    /** 这节课以及之后还有几节（含本节），拾光口径；圆气泡已下线，字段留作数据 */
    val remaining: Int,
    /** 本节（或下一节），完整信息——渲染层用 [WidgetSchedule.toRow] 排成 4×2 同款行 */
    val firstCourse: WidgetCourse? = null,
    /** 下一节（没有则 null）；2×2 的第二行 */
    val nextCourse: WidgetCourse? = null,
    /** 非空 = 整块状态（无课程 / 假期中 / 还没有课表数据） */
    val statusTitle: String = "",
    val statusMessage: String = "",
    /** 假期要整块盖住内容，所以单独一个标记（不靠文案去猜） */
    val isVacation: Boolean = false,
) {
    val isStatus: Boolean get() = statusTitle.isNotBlank()
    val hasCourse: Boolean get() = firstCourse != null
}

/**
 * 课表小组件的**全部判断逻辑**，刻意做成纯函数（不碰 Android、不碰 Room）。
 *
 * ## 口径（沿用拾光课程表 Apache-2.0 的取数规则）
 *  1. 「还没下课的课」= `end_time > now`（正在上的那节算在内，左闭右开）；
 *  2. 4×2 左列今天 = 今天里**还没下课**的，按开始时间升序 → footer「剩余 N 节」；
 *  3. 4×2 右列明天 = 明天**全部**（不看钟点）→ footer「共有 N 节」；
 *  4. 某列没有课 → 整列居中「无课程」；假期 / 还没同步 → 整块盖住（见 [twoDayPlan]）；
 *  5. 2×2 = **两行 4×2 同款行样式（本节 + 下一节）**（[nextClassPlan]）：今天还有课就用今天
 *     还没下课的头两节；今天没了但明天有 → 明天的头两节（表头「明日预告」）；今明都没有 → 「无课程」。
 *
 * 列头日期是「今天 9.29 周二」这种写法（拾光用 `M.dd`），只用在 4×2 的两列上。
 */
