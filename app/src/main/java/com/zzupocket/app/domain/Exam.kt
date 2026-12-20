package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.LocalTime

/**
 * 一场考试安排。
 *
 * 与 [Session] 的本质差异：
 *  - 课是**周期性**的（教学周 × 星期 × 节次），考试是**一次性**的；
 *  - 课用「第 N 节」表述时间，考试用**精确时刻**（如 09:00–11:00），可以不对齐任何节次；
 *  - 考试的日期与时刻**都可能尚未排定**（教务陆续发布），所以 [date]/[startTime] 可空。
 *
 * 因此考试不塞进课表的「节次网格」，而是作为独立的日程条目：
 * 有具体时刻的参与日历导出/小组件混排，未排定的单独归到「待排定」。
 */
data class Exam(
    /** 稳定标识：上游给 id 就用 id，否则用「课程码+日期+开始时刻」兜底，保证重复同步不生成重复事件。 */
    val key: String,
    val courseName: String,
    /** 考试类别（期末考试 / 期中考试 / 补考 / 缓考）；上游没给时为空 */
    val examType: String?,
    /** 考试日期；未排定时为空 */
    val date: LocalDate?,
    /** 开始时刻；未排定时为空 */
    val startTime: LocalTime?,
    val endTime: LocalTime?,
    /** 考场地点；未排定时为空 */
    val place: String?,
    /** 座位号 */
    val seatNumber: String?,
) {
    /** 时刻是否完整到可以排进日历/小组件；false = 待排定。 */
    val isScheduled: Boolean
        get() = date != null && startTime != null && endTime != null

    /**
     * 这场考试是否已经考完。
     *
     * 为什么需要：教务的待考接口**并不保证只返回未结束的考试**（实测 2026-12-10：
     * 一场 12-03 已考完的期末考试仍在列表里）。一直留着会让人怀疑「是不是还有一场没考」。
     *
     * 判断口径：有结束时刻就用它；只有日期就用当天结束（24:00）；两者都没有（待排定）
     * 无法判断，**返回 false** —— 宁可多留一场待排定的，也不要把还没考的误删。
     */
    fun isFinished(now: java.time.LocalDateTime): Boolean {
        val d = date ?: return false
        val endOfExam = endTime?.let { java.time.LocalDateTime.of(d, it) }
            ?: startTime?.let { java.time.LocalDateTime.of(d, it).plusHours(3) }
            // 只有日期：按当天结束算，避免把「今天还有一场」误判成已结束
            ?: d.plusDays(1).atStartOfDay()
        return now.isAfter(endOfExam)
    }

    /**
     * 排入日历时的 uid：前缀与课程事件区分开（`exam` vs `session`），
     * 这样「移除已导入」时两类事件各自独立认领，不会互相误删。
     */
    val calendarUid: String get() = "zzupocket://schedule/exam/$key"

    /** 「期末考试 · 高等数学」这种展示标题；没有类型时只显示课程名。 */
    val displayTitle: String
        get() = examType?.takeIf { it.isNotBlank() }?.let { "$it · $courseName" } ?: courseName

    /** 地点 + 座位号合成一行（小组件/列表里用）；都没有时为 null。 */
    val placeAndSeat: String?
        get() {
            val p = place?.trim()?.takeIf { it.isNotEmpty() }
            val s = seatNumber?.trim()?.takeIf { it.isNotEmpty() }
            return when {
                p != null && s != null -> "$p · 座位 $s"
                p != null -> p
                s != null -> "座位 $s"
                else -> null
            }
        }
}

/** 考试列表的展示分组：已排定（按时间升序）与待排定。 */
data class ExamGroups(
    val scheduled: List<Exam>,
    val pending: List<Exam>,
) {
    val isEmpty: Boolean get() = scheduled.isEmpty() && pending.isEmpty()
}

/** 按「是否已排定时刻」分组；已排定的按开始时间升序，待排定的保持原顺序。 */
fun List<Exam>.grouped(): ExamGroups = ExamGroups(
    scheduled = filter { it.isScheduled }.sortedWith(
        compareBy({ it.date }, { it.startTime }, { it.courseName }),
    ),
    pending = filterNot { it.isScheduled },
)

/**
 * [date] 所在的这一周里有哪些考试（用于课表页的「本周考试」摘要条）。
 *
 * [weekStart] 是该周第一天（按用户的每周起始日算好传进来），只比较日期闭区间。
 */
fun List<Exam>.inWeek(weekStart: LocalDate): List<Exam> {
    val weekEnd = weekStart.plusDays(6)
    return filter { exam ->
        val d = exam.date ?: return@filter false
        !d.isBefore(weekStart) && !d.isAfter(weekEnd)
    }.sortedWith(compareBy({ it.date }, { it.startTime }))
}

/**
 * 距离现在最近的一场**已排定**考试（用于摘要/倒计时）；都已过去时返回 null。
 */
fun List<Exam>.nextUpcoming(now: java.time.LocalDateTime): Exam? =
    filter { exam ->
        val date = exam.date ?: return@filter false
        val start = exam.startTime ?: return@filter false
        java.time.LocalDateTime.of(date, start).isAfter(now)
    }.minByOrNull { exam ->
        java.time.LocalDateTime.of(exam.date!!, exam.startTime!!)
    }

/**
 * 考试是否「临近」—— 决定课表页顶栏要不要为它让出一个图标位。
 *
 * 为什么不「有考试就显示」：教务通常在考前三四周才发布安排，若一发布就占顶栏，
 * 考前一个月的日常使用都会被这个图标挤占；而真正需要它的是临考那几天。
 * 所以只在**最近一场考试落在 [days] 天内**时浮现，平时顶栏保持原样。
 *
 * 未排定时间的考试不参与判定（它没有日期，无法算「多近」，放在首页功能宫格的「考试安排」里查）。
 */
fun List<Exam>.hasExamWithin(days: Long, now: java.time.LocalDateTime): Boolean {
    val nearest = nextUpcoming(now) ?: return false
    val date = nearest.date ?: return false
    val start = nearest.startTime ?: return false
    val gap = java.time.Duration.between(now, java.time.LocalDateTime.of(date, start))
    return !gap.isNegative && gap.toDays() <= days
}

/**
 * 考试入口的副标题（不点进去也能看到最关心的那点信息）。
 *
 * 刻意写得极短（这一行只有一行的宽度）：有考试就给「最近一场 + 日期」，
 * 全都没排定就给「已发布 N 场，时间待定」，完全没有就是一句空态。
 */
fun List<Exam>.summaryLine(now: java.time.LocalDateTime): String {
    if (isEmpty()) return "暂无考试安排"
    val nearest = nextUpcoming(now)
    if (nearest != null) {
        val month = nearest.date!!.monthValue
        val day = nearest.date!!.dayOfMonth
        return "最近 ${month}月${day}日 ${nearest.courseName}"
    }
    val pending = count { it.date == null }
    return if (pending > 0) "已发布 ${size} 场 · 时间待定" else "本学期 ${size} 场"
}
