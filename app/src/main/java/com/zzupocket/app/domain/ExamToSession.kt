package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.LocalTime

/**
 * 把**考试**转成课表能直接渲染的 [Session]。
 *
 * ## 为什么这么做
 *
 * 考试和课程在界面上应该是同一类东西：都要占「某天某几节」的格子，都要能进周视图、
 * 也都要能被桌面小组件渲染。如果给考试单独做一套渲染，课表网格、4 个小组件、
 * 详情面板全都要各改一遍，而且视觉上还得再对齐一次。
 *
 * 转成 [Session] 之后，网格与小组件的既有渲染逻辑**一行都不用改**：
 * 只要把考试 Session 混进课表数据源即可，颜色/角标靠 `source == SOURCE_EXAM` 区分。
 *
 * ## 时间怎么映射到节次
 *
 * 考试是**精确时刻**（09:00–11:00），课表是**按节次**（第 2 节 08:55–09:40）。
 * 两者对不齐，这里取「被考试时段覆盖到的节次范围」：
 * 09:00 落在第 2 节内 → startUnit = 2；11:00 落在第 4 节内 → endUnit = 4。
 *
 * 略夸张（实际没占满第 2、4 节全程），但这是最不容易误解的取法：
 * 用户看到「第 2-4 节有考试」，比看到「第 3 节有考试」更接近真实占用。
 *
 * ## 未排定的考试
 *
 * 没日期或没时间（教务已发布但未定时间）的考试**不转**——它们没法落到网格上，
 * 仍由「考试安排」列表页展示。
 */
object ExamToSession {

    /** 考试的 source 标记。与 "eas"（教务课程）、"gms"（研究生）、"custom"（自定义日程）并列。 */
    const val SOURCE_EXAM = "exam"

    /**
     * 一场考试 → 一个 [Session]；转换不出来（未排定）返回 null。
     *
     * @param semesterId 当前学期 id（与课表其它 Session 一致，网格按它过滤）
     * @param weekIndex 该考试所属的教学周（由调用方按学期起始日算好）
     * @param periods 节次表，用来把时刻映射成节次；为空时退回按时段粗估
     */
    fun convert(
        exam: Exam,
        semesterId: Int,
        weekIndex: Int,
        periods: List<Period>,
    ): Session? {
        val date = exam.date ?: return null
        val start = exam.startTime ?: return null
        val end = exam.endTime ?: return null

        val (startUnit, endUnit) = unitsFor(start, end, periods)

        return Session(
            // 同一个 key 稳定：重复同步不会生成两条
            id = "exam:${exam.key}",
            semesterId = semesterId,
            source = SOURCE_EXAM,
            courseCode = exam.key,
            courseName = exam.courseName,
            weekIndex = weekIndex,
            weekday = date.dayOfWeek.value, // 1=周一 … 7=周日
            startUnit = startUnit,
            endUnit = endUnit,
            date = date.toString(),
            startTime = "%02d:%02d".format(start.hour, start.minute),
            endTime = "%02d:%02d".format(end.hour, end.minute),
            teacherName = null,
            roomText = exam.place,
            campusText = null,
            color = null, // 由界面按 source 给考试固定配色
            experiment = false,
        )
    }

    /**
     * 批量转换，并算出每场考试属于第几周。
     *
     * @param weekOneStart 第 1 周起始日（周一的日期）；null 时算不出周次，全部跳过
     * @param weekStartDay 一周从哪天开始（1=周一，7=周日）
     */
    fun convertAll(
        exams: List<Exam>,
        semesterId: Int,
        periods: List<Period>,
        weekOneStart: LocalDate?,
        weekStartDay: Int = 1,
    ): List<Session> {
        if (weekOneStart == null) return emptyList()
        return exams.mapNotNull { exam ->
            val date = exam.date ?: return@mapNotNull null
            val week = weekIndexOf(date, weekOneStart, weekStartDay)
            if (week < 1) return@mapNotNull null
            convert(exam, semesterId, week, periods)
        }
    }

    /**
     * 日期 → 第几周（1 起）。第 1 周起始日之前返回 0 或负数。
     *
     * 与 [com.zzupocket.app.core.WeekMath] 同口径：先求两个日期相差几天，
     * 再按「一周从哪天开始」折算成周序号。
     */
    internal fun weekIndexOf(date: LocalDate, weekOneStart: LocalDate, weekStartDay: Int): Int {
        val dayOffset = java.time.temporal.ChronoUnit.DAYS.between(weekOneStart, date).toInt()
        // dayOffset 是相对第 1 周起始日（本身就是 weekStartDay）的天数，
        // 所以直接用 floorDiv 折算周序号，不加额外偏移。
        return Math.floorDiv(dayOffset, 7) + 1
    }

    /**
     * 时刻区间 → 节次区间（1 起，闭区间）。
     *
     * 取「考试开始时刻落在的节」到「考试结束时刻落在的节」。
     * 如果节次表为空或时刻落在所有节次之外，退回按「开始时刻所属的半天」粗估，
     * 保证至少占一格、不会因为数据缺失就从网格上消失。
     */
    internal fun unitsFor(
        start: LocalTime,
        end: LocalTime,
        periods: List<Period>,
    ): Pair<Int, Int> {
        if (periods.isEmpty()) return fallbackUnits(start, end)

        // Period.startTime 是 800 表示 08:00 这种整数编码
        fun toMinute(v: Int) = v / 100 * 60 + v % 100
        val startMin = start.hour * 60 + start.minute
        val endMin = end.hour * 60 + end.minute

        val sorted = periods.sortedBy { it.indexNo }
        // 开始时刻落在哪一节：取「该节开始 <= 考试开始 < 该节结束」；
        // 都不满足时取第一个开始时刻晚于考试的节（考试比所有课都早）
        val startUnit = sorted.firstOrNull { p ->
            startMin >= toMinute(p.startTime) && startMin < toMinute(p.endTime)
        }?.indexNo
            ?: sorted.firstOrNull { toMinute(it.startTime) >= startMin }?.indexNo
            ?: sorted.last().indexNo

        // 结束时刻落在哪一节：取结束前最后一节（endMin 严格大于该节开始）
        val endUnit = sorted.lastOrNull { p ->
            endMin > toMinute(p.startTime)
        }?.indexNo
            ?: sorted.first().indexNo

        return if (endUnit >= startUnit) startUnit to endUnit else startUnit to startUnit
    }

    /** 没有节次表时的兜底：按一天里的时间段粗估（上午 1-4、下午 5-8、晚上 9-10）。 */
    private fun fallbackUnits(start: LocalTime, end: LocalTime): Pair<Int, Int> {
        fun unitOf(t: LocalTime): Int = when {
            t.hour < 12 -> 1
            t.hour < 18 -> 5
            else -> 9
        }
        val a = unitOf(start)
        val b = unitOf(end)
        // 同一段落时占满该段（上午 1-4 / 下午 5-8 / 晚上 9-10）
        return if (a == b) a to (a + 3) else a to b
    }

    /** 这个 Session 是不是考试。 */
    fun Session.isExam(): Boolean = source == SOURCE_EXAM
}
