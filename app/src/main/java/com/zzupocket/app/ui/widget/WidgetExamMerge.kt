package com.zzupocket.app.ui.widget

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import java.time.LocalDate
import java.time.LocalTime

/**
 * 把**考试**合进小组件的课程列表。
 *
 * ## 为什么这么做而不是给小组件单独画考试
 *
 * 小组件是 RemoteViews，渲染逻辑（行高实测、字号回退、几何诊断，见 WidgetLayout /
 * WidgetSchedule 那 800 多行）非常重，为考试另起一套渲染等于把这堆坑再踩一遍。
 * 所以考试先转成 [WidgetCourse] 再混进原有列表 —— 渲染层一行不用改。
 *
 * ## 优先级规则
 *
 * 考试比课程更重要（迟到/走错考场不是小事），所以：
 *  - 同一时间段既有课又有考试 → **只留考试**（不留重复行，也不留让人误判的课）；
 *  - 考试与课程时段不同 → 各自按时间排序共存。
 *
 * 这里只做纯数据合并，不做任何 Android 依赖，便于单测。
 */
object WidgetExamMerge {

    /**
     * 把今天的考试合进今天的课程列表。
     *
     * @param courses 今天剩余的课（[WidgetSchedule.toCourse] 转好的）
     * @param exams 全部待考安排；内部按 [date] 过滤出今天的
     * @param today 今天日期
     */
    fun mergeToday(
        courses: List<WidgetCourse>,
        exams: List<Exam>,
        today: LocalDate,
        timeAsPeriod: Boolean = false,
        hidePlace: Boolean = false,
        hideTime: Boolean = false,
    ): List<WidgetCourse> {
        val todays = examsToday(exams, today, timeAsPeriod, hidePlace, hideTime)
        return combine(courses, todays)
    }

    /** 今天的考试 → [WidgetCourse]（未排定日期/时刻的跳过）。 */
    fun examsToday(
        exams: List<Exam>,
        today: LocalDate,
        timeAsPeriod: Boolean = false,
        hidePlace: Boolean = false,
        hideTime: Boolean = false,
    ): List<WidgetCourse> = exams
        .filter { it.date == today }
        .mapNotNull { toCourse(it, timeAsPeriod, hidePlace, hideTime) }
        .sortedBy { it.startMin }

    /**
     * 单场考试 → [WidgetCourse]。
     *
     * 与课程的区别：
     *  - 时间用**真实起止时刻**（考试不是按节次排的，吸附到节次会失真）；
     *  - 名字加「考」前缀，因为小组件一行只有课名，光看名字分不出是上课还是考试；
     *  - `code` 用 `exam:` 前缀，便于 UI 层判断要不要换配色。
     */
    fun toCourse(
        exam: Exam,
        timeAsPeriod: Boolean = false,
        hidePlace: Boolean = false,
        hideTime: Boolean = false,
    ): WidgetCourse? {
        val start = exam.startTime ?: return null
        val end = exam.endTime ?: return null
        return WidgetCourse(
            code = "$CODE_PREFIX${exam.key}",
            name = "考·${exam.courseName}",
            place = exam.place.orEmpty(),
            startMin = minutes(start),
            endMin = minutes(end).takeIf { it > minutes(start) } ?: (minutes(start) + 120),
            // 考试不按节次，起点终点留 0；小组件里 timeAsPeriod 时也会退回显示时刻
            startUnit = 0,
            endUnit = 0,
            // 考试一律显示真实时刻：用户要知道几点开考，而不是"第几节"
            timeAsPeriod = false,
            hidePlace = hidePlace,
            hideTime = hideTime,
        )
    }

    /** 这个 course 是不是考试（UI 据此换配色/角标）。 */
    fun WidgetCourse.isExam(): Boolean = code.startsWith(CODE_PREFIX)

    /**
     * 合并：考试取代同时段冲突的课程，其余按时间排序。
     *
     * 「同时段」判定用区间重叠：课程的 [startMin, endMin) 与考试的
     * [startMin, endMin) 有交集就算冲突 —— 考试横跨两节的情况很常见。
     */
    fun combine(
        courses: List<WidgetCourse>,
        exams: List<WidgetCourse>,
    ): List<WidgetCourse> {
        if (exams.isEmpty()) return courses
        val kept = courses.filterNot { course ->
            exams.any { exam -> overlap(course.startMin, course.endMin, exam.startMin, exam.endMin) }
        }
        return (kept + exams).sortedBy { it.startMin }
    }

    private fun overlap(aStart: Int, aEnd: Int, bStart: Int, bEnd: Int): Boolean =
        aStart < bEnd && bStart < aEnd

    private fun minutes(t: LocalTime): Int = t.hour * 60 + t.minute

    /** 与课表/组件一致的前缀，UI 层靠它区分配色。 */
    const val CODE_PREFIX = "exam:"
}
