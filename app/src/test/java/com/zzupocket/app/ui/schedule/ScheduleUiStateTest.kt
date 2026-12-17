package com.zzupocket.app.ui.schedule

import com.zzupocket.app.core.WeekStartDay
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * [ScheduleUiState] 的纯逻辑测试。
 *
 * ## 为什么测这里而不是 ScheduleViewModel
 *
 * `ScheduleViewModel` 构造函数里硬编码了 `AppGraph.authRepository` / `gmsScheduleSource`
 * 等单例，**没有可注入点**，纯 JVM 单测起不来。但它的**状态对象**
 * `ScheduleUiState` 是个普通 data class，所有派生逻辑（周次过滤、考试并入、
 * 周次自动扩展）都在它上面，可以独立构造、独立测。
 *
 * 这些派生逻辑恰好是容易出错的地方：
 *  - `sessionsOf` 必须同时含课程与考试（漏了考试就不显示）；
 *  - `weeks` 必须把「考试所在周」并进来（否则考试那页不存在，被静默丢弃）；
 *  - `weekStartDate` 要与网格表头、日历导出用同一套换算（否则三处显示的周次对不上）。
 *
 * 冲突分段（`scheduleBlocks`）已由 `ScheduleConflictsTest` 的 16 项覆盖，此处不重复。
 */
class ScheduleUiStateTest {

    // ── 夹具 ──────────────────────────────────────────────────────

    private fun session(
        id: String = "s1",
        courseName: String = "示例课程 A",
        weekIndex: Int = 3,
        weekday: Int = 1,
        startUnit: Int = 1,
        endUnit: Int = 2,
        source: String = "eas",
        semesterId: Int = 1,
    ) = Session(
        id = id,
        semesterId = semesterId,
        source = source,
        courseCode = "C-$id",
        courseName = courseName,
        weekIndex = weekIndex,
        weekday = weekday,
        startUnit = startUnit,
        endUnit = endUnit,
        date = null,
        startTime = null,
        endTime = null,
        teacherName = null,
        roomText = "示例楼 A-101",
        campusText = null,
        color = null,
    )

    private fun period(index: Int, start: Int, end: Int) = Period(
        indexNo = index,
        nameZh = "第$index 节",
        startTime = start,
        endTime = end,
        dayPart = "MORNING",
        segmentIndex = index,
    )

    private val periods = listOf(
        period(1, 800, 845),
        period(2, 855, 940),
        period(3, 1000, 1045),
        period(4, 1055, 1140),
    )

    private fun semester(
        id: Int = 1,
        weeks: List<Int> = (1..18).toList(),
        startDate: LocalDate? = LocalDate.of(2026, 9, 7),
    ) = Semester(
        id = id,
        nameZh = "2026-2027 第一学期",
        schoolYear = "2026-2027",
        startDate = startDate,
        endDate = startDate?.plusWeeks(18),
        weekStartOnSunday = false,
        weekIndices = weeks,
        isCurrent = true,
    )

    private fun exam(
        name: String = "示例课程 A",
        date: LocalDate? = LocalDate.of(2027, 1, 4),
        start: LocalTime? = LocalTime.of(9, 0),
        end: LocalTime? = LocalTime.of(11, 0),
    ) = Exam(
        key = "exam-$name",
        courseName = name,
        examType = "期末考试",
        date = date,
        startTime = start,
        endTime = end,
        place = "示例楼 A-101",
        seatNumber = "12",
    )

    // ── sessionsOf：课程与考试都要出现 ────────────────────────────

    @Test
    fun `sessionsOf 只返回指定周的课`() {
        val state = ScheduleUiState(
            allSessions = listOf(
                session(id = "w1", weekIndex = 1),
                session(id = "w3", weekIndex = 3),
                session(id = "w5", weekIndex = 5),
            ),
        )
        assertEquals(listOf("w3"), state.sessionsOf(3).map { it.id })
    }

    @Test
    fun `sessionsOf 在不存在的周返回空`() {
        val state = ScheduleUiState(allSessions = listOf(session(weekIndex = 3)))
        assertTrue(state.sessionsOf(99).isEmpty())
    }

    /**
     * 核心：课表网格用 `sessionsOf` 取数，考试必须在这里一起出现。
     * 如果只返回 `allSessions`（不含考试），考试就画不进网格。
     */
    @Test
    fun `sessionsOf 同时包含考试`() {
        val state = ScheduleUiState(
            allSessions = listOf(session(id = "c1", weekIndex = 18)),
            selectedSemester = semester(),
            weekStart = LocalDate.of(2026, 9, 7),
            periods = periods,
            exams = listOf(exam()),
        )
        val week18 = state.sessionsOf(18)
        assertTrue("应含 1 节课程", week18.any { it.id == "c1" })
        assertTrue(
            "应含考试（source=exam）",
            week18.any { it.source == com.zzupocket.app.domain.ExamToSession.SOURCE_EXAM },
        )
    }

    // ── weeks：自动扩展到考试周 ──────────────────────────────────

    /**
     * 教务常把期末考试排在最后一个教学周之后。若 `weeks` 只取
     * `semester.weekIndices`，考试算出的周号不在列表里，网格没有那一页，
     * 考试被静默丢弃 —— 这正是要防的。
     */
    @Test
    fun `weeks 并入考试所在周`() {
        val state = ScheduleUiState(
            selectedSemester = semester(weeks = (1..18).toList()),
            weekStart = LocalDate.of(2026, 9, 7),
            periods = periods,
            // 2027-01-04 从 09-07 起算是第 18 周；用 01-11 已是第 19 周
            exams = listOf(exam(date = LocalDate.of(2027, 1, 11))),
        )
        val weeks = state.weeks
        assertTrue("应包含原有 1..18", weeks.containsAll((1..18).toList()))
        assertTrue("应把考试所在周并进来", weeks.contains(19))
        assertEquals("周次必须保持升序", weeks.sorted(), weeks)
    }

    @Test
    fun `weeks 在考试落在已有周内时不重复添加`() {
        val state = ScheduleUiState(
            selectedSemester = semester(weeks = (1..18).toList()),
            weekStart = LocalDate.of(2026, 9, 7),
            periods = periods,
            exams = listOf(exam(date = LocalDate.of(2026, 9, 8))), // 第 1 周
        )
        val weeks = state.weeks
        assertEquals("不应产生重复", weeks.distinct(), weeks)
        assertEquals("仍是 18 周", 18, weeks.size)
    }

    @Test
    fun `没有考试时 weeks 就是学期的周次`() {
        val state = ScheduleUiState(
            selectedSemester = semester(weeks = (1..18).toList()),
        )
        assertEquals((1..18).toList(), state.weeks)
    }

    // ── weekStartDate：与网格表头、日历导出同口径 ─────────────────

    @Test
    fun `weekStartDate 按第 1 周起始日推算`() {
        val monday = LocalDate.of(2026, 9, 7)
        val state = ScheduleUiState(
            weekStart = monday,
            weekStartDay = WeekStartDay.MONDAY,
        )
        assertEquals("第 1 周第一天就是起始日", monday, state.weekStartDate(1))
        assertEquals("第 3 周 = 起始日 + 14 天", monday.plusWeeks(2), state.weekStartDate(3))
    }

    @Test
    fun `没有周次基准时 weekStartDate 返回 null`() {
        val state = ScheduleUiState(weekStart = null)
        assertNull(state.weekStartDate(1))
    }

    // ── examNearby：顶栏图标只在临考时出现 ────────────────────────

    @Test
    fun `很久以后的考试不算临考`() {
        val state = ScheduleUiState(
            exams = listOf(exam(date = LocalDate.now().plusDays(60))),
        )
        assertTrue("60 天后的考试不该占顶栏", !state.examNearby)
    }

    @Test
    fun `未排定日期的考试不算临考`() {
        val state = ScheduleUiState(exams = listOf(exam(date = null)))
        assertTrue(!state.examNearby)
    }
}
