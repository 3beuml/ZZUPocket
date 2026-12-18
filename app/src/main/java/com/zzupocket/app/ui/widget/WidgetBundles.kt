package com.zzupocket.app.ui.widget

import com.zzupocket.app.data.widget.WidgetSnapshot
import com.zzupocket.app.domain.Session
import java.time.LocalDate

/**
 * 课表数据域本次没读到时，计划里统一的占位：与电量/余额缺失时的「—」同一口径。
 * 真正的「假期中」「还没有课表数据」仍走原有文案 —— 那些是读到了数据后的真实状态。
 */
const val WIDGET_UNAVAILABLE_TITLE = "—"
const val WIDGET_UNAVAILABLE_MESSAGE = "课表暂时读不到，请稍后重试"

/**
 * 小组件一次刷新要用到的全部课表数据（由 [WidgetSnapshot] 纯映射得到，不再直接查库）。
 *
 * 打包成一个结构而不是让几个组件各查一遍库：它们看的是同一批数据，
 * 一次读到内存里，判断口径也不可能出现两边不一致。
 */
data class WidgetScheduleBundle(
    /** 库里到底有没有课表数据（区分"今天没课"和"还没同步过课表"） */
    val hasSchedule: Boolean,
    /** 今天属于第几教学周；假期/学期外为 null */
    val week: Int?,
    /** 明天属于第几教学周：周日跨周时「明日预告」表头要跟明天的课走 */
    val tomorrowWeek: Int? = null,
    /** 今天 / 明天（用日期拼「今天 9.29 周二」这种列头） */
    val todayDate: LocalDate,
    val tomorrowDate: LocalDate,
    /** 今天的课 */
    val today: List<WidgetCourse>,
    /** 明天的课 */
    val tomorrow: List<WidgetCourse>,
    /** 现在几点（当天第几分钟） */
    val nowMin: Int,
    /** 下一个上下课时间点（毫秒时间戳），用来定"该变的时候变一次"的闹钟 */
    val nextBoundaryMillis: Long?,
    /** 课表域本次没读到（超时/异常）；此时不画课程，整块显示「—」而不是误报「无课程」 */
    val unavailable: Boolean = false,
) {
    /** 4×2 课表：左列今天、右列明天（尺寸知道时按换行感知账本裁行，防最后一行被裁字） */
    fun twoDayPlan(
        maxRows: Int,
        columnWidthDp: Int = 0,
        columnHeightDp: Int = 0,
        rowStyle: String = "auto",
    ): WidgetTwoDayPlan {
        if (unavailable) {
            return WidgetTwoDayPlan(
                week = "",
                today = WidgetDayPlan(header = WidgetSchedule.dateHeader("今天", todayDate), footer = "", rows = emptyList()),
                tomorrow = WidgetDayPlan(header = WidgetSchedule.dateHeader("明天", tomorrowDate), footer = "", rows = emptyList()),
                overlayTitle = WIDGET_UNAVAILABLE_TITLE,
                overlayMessage = WIDGET_UNAVAILABLE_MESSAGE,
                rowStyle = rowStyle,
            )
        }
        return WidgetSchedule.twoDayPlan(
            hasSchedule = hasSchedule,
            week = week,
            todayDate = todayDate,
            tomorrowDate = tomorrowDate,
            today = today,
            tomorrow = tomorrow,
            nowMin = nowMin,
            maxRows = maxRows,
            columnWidthDp = columnWidthDp,
            columnHeightDp = columnHeightDp,
            rowStyle = rowStyle,
        )
    }

    /** 2×2：两行 4×2 同款行样式（本节 + 下一节）；今天没了就顶明天的头两节 */
    fun nextClassPlan(headerStyle: String = WidgetSchedule.HEADER_CLASSIC): WidgetNextClassPlan {
        if (unavailable) {
            return WidgetNextClassPlan(
                header = "",
                remaining = 0,
                statusTitle = WIDGET_UNAVAILABLE_TITLE,
                statusMessage = WIDGET_UNAVAILABLE_MESSAGE,
            )
        }
        return WidgetSchedule.nextClassPlan(
            hasSchedule = hasSchedule,
            week = week,
            today = today,
            tomorrow = tomorrow,
            nowMin = nowMin,
            tomorrowWeek = tomorrowWeek,
            headerStyle = headerStyle,
        )
    }
}

/** 「电量与校园卡」组件要用的数据 */
data class WidgetBalanceBundle(
    val roomLabel: String,
    val lightKwh: Double?,
    val acKwh: Double?,
    /** 近 7 天日均用量（0 = 还没有样本） */
    val lightAvgDaily: Double,
    val acAvgDaily: Double,
    val lightAt: Long?,
    val acAt: Long?,
    val cardYuan: Double?,
    val cardAt: Long?,
    /** 校园卡今日消费；null = 本地还没有流水（从没同步过） */
    val cardTodaySpend: Double?,
    /** 校园卡本周消费与笔数；null = 本地还没有流水 */
    val cardWeekSpend: Double?,
    val cardWeekCount: Int?,
    val nowMillis: Long,
    /** 只有一路表计（亿达学生公寓那种整间一个表）→ 左半只显示一个「电量」块 */
    val singleMeter: Boolean = false,
    /** 电量域本次没读到（超时/异常）→ 左半显示「—」，右半照常画 */
    val energyUnavailable: Boolean = false,
    /** 校园卡域本次没读到（超时/异常）→ 右半显示「—」，左半照常画 */
    val cardUnavailable: Boolean = false,
) {
    fun plan(): WidgetBalancePlan {
        val base = WidgetBalance.build(
            roomLabel = roomLabel,
            lightKwh = lightKwh,
            acKwh = acKwh,
            lightAvgDaily = lightAvgDaily,
            acAvgDaily = acAvgDaily,
            lightAt = lightAt,
            acAt = acAt,
            cardYuan = cardYuan,
            cardAt = cardAt,
            cardTodaySpend = cardTodaySpend,
            cardWeekSpend = cardWeekSpend,
            cardWeekCount = cardWeekCount,
            nowMillis = nowMillis,
            singleMeter = singleMeter,
        )
        if (!energyUnavailable && !cardUnavailable) return base
        // 缺失域按「—」呈现：数字和右侧小字都明确是"没读到"，不沿用"未同步/打开 App 更新"
        // 这类会让人以为"数据本来就是空"的文案；正常读取路径的观感与文案完全不变。
        val leftBlocks = if (energyUnavailable) {
            base.leftBlocks.map { block ->
                if (block.label.isBlank()) block else block.copy(value = "—", hint = "—", alert = false)
            }
        } else {
            base.leftBlocks
        }
        val rightBlocks = if (cardUnavailable) {
            base.rightBlocks.map { block -> block.copy(value = "—", hint = "—", alert = false) }
        } else {
            base.rightBlocks
        }
        // 电量域缺失时，原逻辑会因"没有房间/没有读数"把右上角写成「没设置房间」——那是误报；
        // 改为按仍在的时间戳报更新时刻，全都没有就回到「打开 App 更新」。
        val update = if (energyUnavailable && base.update == "没设置房间") {
            WidgetBalance.updateLabel(listOfNotNull(lightAt, acAt, cardAt).minOrNull(), nowMillis)
        } else {
            base.update
        }
        return base.copy(
            update = update,
            leftBlocks = leftBlocks,
            rightBlocks = rightBlocks,
        )
    }
}

/** 「周课表」组件要用的数据：本周每天一列（周一..周日），只读本地 */
data class WidgetWeekBundle(
    /** 库里到底有没有课表数据（区分"假期"和"还没同步过"） */
    val hasSchedule: Boolean,
    /** 本周是第几教学周；假期/学期外为 null */
    val week: Int?,
    /** 周一..周日（1..7）各自的课（已按节次排序） */
    val coursesByDay: Map<Int, List<WidgetCourse>>,
    /** 今天（决定"今"列头与高亮） */
    val today: LocalDate,
    /** 周末明细条开关（小组件设置页） */
    val showWeekendStrip: Boolean = true,
    /** 周课表域本次没读到（超时/异常）→ 整块显示「—」，不误报「假期中/还没有课表数据」 */
    val unavailable: Boolean = false,
) {
    fun weekPlan(): WidgetSchedule.WidgetWeekPlan {
        if (unavailable) {
            return WidgetSchedule.WidgetWeekPlan(
                week = "",
                columns = emptyList(),
                weekendLines = emptyList(),
                overlayTitle = WIDGET_UNAVAILABLE_TITLE,
                overlayMessage = WIDGET_UNAVAILABLE_MESSAGE,
            )
        }
        return WidgetSchedule.weekPlan(
            hasSchedule = hasSchedule,
            week = week,
            coursesByDay = coursesByDay,
            today = today,
            showWeekendStrip = showWeekendStrip,
        )
    }
}

// ── 快照 → 既有渲染计划输入（纯映射，不碰 Repository / AppGraph）────────────────

/**
 * 把快照里的课表域映射成 4×2 / 2×2 用的 [WidgetScheduleBundle]。
 *
 * `Session → WidgetCourse` 仍走 [WidgetSchedule.toCourse]（与 App 课表页同一套节次/地点口径）；
 * 考试仍在渲染前并入今天/明天（[WidgetExamMerge]）：考试域超时（`exams == null`）时按"本次没有考试"
 * 处理，课程照常画，不会因为考试缓存读不到而整张课表空白。
 */
fun WidgetSnapshot.toScheduleBundle(): WidgetScheduleBundle {
    val todaySessions = todayCourses
    val tomorrowSessions = tomorrowCourses
    if (todaySessions == null || tomorrowSessions == null) {
        return WidgetScheduleBundle(
            hasSchedule = false,
            week = null,
            todayDate = today,
            tomorrowDate = tomorrow,
            today = emptyList(),
            tomorrow = emptyList(),
            nowMin = nowMin,
            nextBoundaryMillis = null,
            unavailable = true,
        )
    }
    val timeAsPeriod = prefs.widgetTimeAsPeriod
    val hidePlace = !prefs.widgetShowPlace
    val hideTime = !prefs.widgetShowTime
    fun convert(sessions: List<Session>): List<WidgetCourse> = sessions
        .mapNotNull { WidgetSchedule.toCourse(it, periods, timeAsPeriod, hidePlace, hideTime) }
        .sortedBy { it.startMin }
    val todayUi = convert(todaySessions)
    val tomorrowUi = convert(tomorrowSessions)
    val examList = exams.orEmpty()
    val todayWithExams = WidgetExamMerge.mergeToday(todayUi, examList, today, timeAsPeriod, hidePlace, hideTime)
    val tomorrowWithExams = WidgetExamMerge.mergeToday(tomorrowUi, examList, tomorrow, timeAsPeriod, hidePlace, hideTime)
    return WidgetScheduleBundle(
        hasSchedule = hasSchedule,
        week = currentWeek,
        tomorrowWeek = tomorrowWeek,
        todayDate = today,
        tomorrowDate = tomorrow,
        today = todayWithExams,
        tomorrow = tomorrowWithExams,
        nowMin = nowMin,
        nextBoundaryMillis = WidgetSchedule.nextBoundaryMillis(todayWithExams, nowMin, fetchedAt),
    )
}

/** 把快照里的周课表域映射成「一周课表」用的 [WidgetWeekBundle] */
fun WidgetSnapshot.toWeekBundle(): WidgetWeekBundle {
    val byDay = weekCoursesByDay
    if (byDay == null) {
        return WidgetWeekBundle(
            hasSchedule = false,
            week = null,
            coursesByDay = emptyMap(),
            today = today,
            showWeekendStrip = prefs.widgetWeekendStrip,
            unavailable = true,
        )
    }
    val timeAsPeriod = prefs.widgetTimeAsPeriod
    val hidePlace = !prefs.widgetWeekShowPlace
    val hideTime = !prefs.widgetWeekShowTime
    // 周课表域独立取了自己的作息表；若那一份为空（极端情况）再借用日课表域的
    val weekPeriodsOrShared = weekPeriods.ifEmpty { periods }
    val coursesByDay = byDay.mapValues { (_, sessions) ->
        sessions.mapNotNull { WidgetSchedule.toCourse(it, weekPeriodsOrShared, timeAsPeriod, hidePlace, hideTime) }
            .sortedBy { it.startUnit }
    }
    return WidgetWeekBundle(
        hasSchedule = weekHasSchedule,
        week = weekCurrentWeek,
        coursesByDay = coursesByDay,
        today = today,
        showWeekendStrip = prefs.widgetWeekendStrip,
    )
}

/** 把快照里的电量域 + 校园卡域映射成「电量与校园卡」用的 [WidgetBalanceBundle] */
fun WidgetSnapshot.toBalanceBundle(): WidgetBalanceBundle {
    val energyData = energy
    val cardData = balance
    return WidgetBalanceBundle(
        roomLabel = energyData?.roomLabel
            ?: (prefs.lightRoomLabel ?: prefs.acRoomLabel).orEmpty(),
        lightKwh = energyData?.lightKwh,
        acKwh = energyData?.acKwh,
        lightAvgDaily = energyData?.lightAvgDaily ?: 0.0,
        acAvgDaily = energyData?.acAvgDaily ?: 0.0,
        lightAt = energyData?.lightAt,
        acAt = energyData?.acAt,
        cardYuan = cardData?.yuan,
        cardAt = cardData?.at,
        cardTodaySpend = cardData?.todaySpend,
        cardWeekSpend = cardData?.weekSpend,
        cardWeekCount = cardData?.weekCount,
        nowMillis = fetchedAt,
        singleMeter = energyData?.singleMeter ?: false,
        energyUnavailable = energyData == null,
        cardUnavailable = cardData == null,
    )
}
