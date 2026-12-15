package com.zzupocket.app.domain

import com.zzupocket.app.domain.ExamToSession.isExam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * [ExamToSession] 的测试。
 *
 * 重点覆盖两件容易出错的事：
 *  1. **时刻 → 节次**的映射（考试 09:00–11:00 横跨多个节，不能只落一格）；
 *  2. **日期 → 周次**的换算，尤其是「考试日期超出教学周」时也要能算出正确的周号，
 *     否则考试会被静默丢掉、在课表上永远看不到。
 */
class ExamToSessionTest {

    // 典型节次表：第 1-2 节上午、第 5-6 节下午、第 9-10 节晚上
    private val periods = listOf(
        period(1, 800, 845),
        period(2, 855, 940),
        period(3, 1000, 1045),
        period(4, 1055, 1140),
        period(5, 1400, 1445),
        period(6, 1455, 1540),
        period(9, 1900, 1945),
        period(10, 1955, 2040),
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

    // ── 时刻 → 节次 ────────────────────────────────────────────────

    @Test
    fun `09点到11点映射到第2到第4节`() {
        val (s, e) = ExamToSession.unitsFor(LocalTime.of(9, 0), LocalTime.of(11, 0), periods)
        // 09:00 落在第 2 节（08:55-09:40）内；11:00 落在第 4 节（10:55-11:40）内
        assertEquals(2, s)
        assertEquals(4, e)
    }

    @Test
    fun `下午考试映射到下午的节次`() {
        val (s, e) = ExamToSession.unitsFor(LocalTime.of(14, 30), LocalTime.of(16, 30), periods)
        // 14:30 在第 5 节（14:00-14:45）；16:30 在第 6 节之后 → 取最后覆盖到的第 6 节
        assertEquals(5, s)
        assertEquals(6, e)
    }

    @Test
    fun `晚上考试映射到晚上的节次`() {
        val (s, e) = ExamToSession.unitsFor(LocalTime.of(19, 0), LocalTime.of(21, 0), periods)
        assertEquals(9, s)
        assertEquals(10, e)
    }

    @Test
    fun `比所有课都早的考试落到第一节`() {
        val (s, _) = ExamToSession.unitsFor(LocalTime.of(6, 30), LocalTime.of(8, 0), periods)
        assertEquals("早上 6:30 的考试应落到第 1 节", 1, s)
    }

    @Test
    fun `节次表为空时按时段粗估，不会丢考试`() {
        val (s, e) = ExamToSession.unitsFor(LocalTime.of(9, 0), LocalTime.of(11, 0), emptyList())
        assertEquals("上午考试应落到第 1 节起", 1, s)
        assertTrue("应占满上午一段", e >= s)
    }

    @Test
    fun `结束早于开始时至少占一格`() {
        val (s, e) = ExamToSession.unitsFor(LocalTime.of(11, 0), LocalTime.of(9, 0), periods)
        assertEquals("数据异常时也该占一格而不是崩溃", s, e)
    }

    // ── 日期 → 周次 ────────────────────────────────────────────────

    @Test
    fun `第1周起始日当天是第1周`() {
        val start = LocalDate.of(2026, 9, 7) // 周一
        assertEquals(1, ExamToSession.weekIndexOf(start, start, weekStartDay = 1))
    }

    @Test
    fun `第1周最后一天仍是第1周`() {
        val start = LocalDate.of(2026, 9, 7)
        assertEquals(1, ExamToSession.weekIndexOf(start.plusDays(6), start, 1))
    }

    @Test
    fun `下一周第一天是第2周`() {
        val start = LocalDate.of(2026, 9, 7)
        assertEquals(2, ExamToSession.weekIndexOf(start.plusDays(7), start, 1))
    }

    /**
     * 关键用例：考试日期**超出教学周**时，周号必须算得出来。
     *
     * 真实数据：本学期第 1 周从 2026-09-07 起，考试在 2027-01-04。
     * 从 09-07 到 01-04 是 119 天 → 第 18 周。如果这里返回 0 或负数，
     * 考试就会被过滤掉、在课表上永远看不到（正是我们要避免的「意料之外」）。
     */
    @Test
    fun `考试日期超出常见教学周时仍算出正确周号`() {
        val weekOne = LocalDate.of(2026, 9, 7)
        val examDate = LocalDate.of(2027, 1, 4)
        val week = ExamToSession.weekIndexOf(examDate, weekOne, weekStartDay = 1)
        val expected = 18
        assertEquals("2027-01-04 应落在第 $expected 周", expected, week)
    }

    @Test
    fun `第1周之前的日期返回非正数（由调用方过滤）`() {
        val weekOne = LocalDate.of(2026, 9, 7)
        val before = weekOne.minusDays(10)
        assertTrue(
            "开学前的日期不该算出正周号",
            ExamToSession.weekIndexOf(before, weekOne, 1) <= 0,
        )
    }

    // ── 转换 ────────────────────────────────────────────────────────

    @Test
    fun `转换出的 Session 带考试标记与考场`() {
        val s = ExamToSession.convert(
            exam = exam(),
            semesterId = 3,
            weekIndex = 18,
            periods = periods,
        )!!

        assertEquals(ExamToSession.SOURCE_EXAM, s.source)
        assertTrue("应能被识别为考试", s.isExam())
        assertEquals("示例课程 A", s.courseName)
        assertEquals("示例楼 A-101", s.roomText)
        assertEquals("2027-01-04", s.date)
        assertEquals(18, s.weekIndex)
        // 2027-01-04 是周一
        assertEquals(1, s.weekday)
        assertEquals(2, s.startUnit)
        assertEquals(4, s.endUnit)
    }

    @Test
    fun `未排定日期或时间的考试不转换`() {
        assertNull(
            "没日期不该转",
            ExamToSession.convert(exam(date = null), 3, 18, periods),
        )
        assertNull(
            "没开始时刻不该转",
            ExamToSession.convert(exam(start = null), 3, 18, periods),
        )
        assertNull(
            "没结束时刻不该转",
            ExamToSession.convert(exam(end = null), 3, 18, periods),
        )
    }

    @Test
    fun `同一个考试转两次得到相同 id，重复同步不会重复`() {
        val a = ExamToSession.convert(exam(), 3, 18, periods)!!
        val b = ExamToSession.convert(exam(), 3, 18, periods)!!
        assertEquals(a.id, b.id)
    }

    @Test
    fun `批量转换跳过未排定的、保留已排定的`() {
        val weekOne = LocalDate.of(2026, 9, 7)
        val list = listOf(
            exam(name = "已排定"),
            exam(name = "未排定", date = null, start = null, end = null),
        )
        val sessions = ExamToSession.convertAll(list, 3, periods, weekOne)
        assertEquals("应只转出 1 条", 1, sessions.size)
        assertEquals("已排定", sessions.first().courseName)
    }

    @Test
    fun `拿不到学期起始日时全部跳过而不是瞎猜周次`() {
        val sessions = ExamToSession.convertAll(listOf(exam()), 3, periods, weekOneStart = null)
        assertTrue(sessions.isEmpty())
    }

    private fun period(index: Int, start: Int, end: Int) = Period(
        indexNo = index,
        nameZh = "第$index 节",
        startTime = start,
        endTime = end,
        dayPart = "MORNING",
        segmentIndex = index,
    )
}
