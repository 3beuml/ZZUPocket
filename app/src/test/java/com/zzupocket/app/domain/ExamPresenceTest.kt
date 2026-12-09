package com.zzupocket.app.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 考试「何时该浮现」与「副标题写什么」的判定。
 *
 * 这两条直接决定课表页顶栏会不会平白多出一个图标，写错的后果是日常一直挤占顶栏，
 * 或者真到临考反而不出现 —— 所以单独锁住行为。
 */
class ExamPresenceTest {

    private fun exam(
        name: String = "高等数学",
        date: String? = "2026-12-28",
        start: String? = "09:00",
        end: String? = "11:00",
    ) = Exam(
        key = name + date,
        courseName = name,
        examType = "期末考试",
        date = date?.let { LocalDate.parse(it) },
        startTime = start?.let { LocalTime.parse(it) },
        endTime = end?.let { LocalTime.parse(it) },
        place = "北1-201",
        seatNumber = null,
    )

    private val now = LocalDateTime.parse("2026-12-08T22:00")

    // ── hasExamWithin：顶栏图标的浮现条件 ──────────────────────────────

    @Test
    fun `考试在7天内时浮现`() {
        val exams = listOf(exam(date = "2026-12-12")) // 4 天后
        assertTrue(exams.hasExamWithin(days = 7, now = now))
    }

    @Test
    fun `考试在7天外时不浮现`() {
        // 考前一个月就发布安排，但顶栏不该从那时候起一直占着
        val exams = listOf(exam(date = "2026-12-28")) // 20 天后
        assertFalse(exams.hasExamWithin(days = 7, now = now))
    }

    @Test
    fun `没有考试时不浮现`() {
        assertFalse(emptyList<Exam>().hasExamWithin(days = 7, now = now))
    }

    @Test
    fun `只有待排定考试日期时不算临近`() {
        // 没有日期就算不出「多近」，不该据此占顶栏
        val exams = listOf(exam(date = null, start = null, end = null))
        assertFalse(exams.hasExamWithin(days = 7, now = now))
    }

    @Test
    fun `已过去的考试不算临近`() {
        val exams = listOf(exam(date = "2026-12-01"))
        assertFalse(exams.hasExamWithin(days = 7, now = now))
    }

    @Test
    fun `多场考试中只要最近那场临近就浮现`() {
        val exams = listOf(
            exam(name = "远", date = "2027-01-10"),
            exam(name = "近", date = "2026-12-10"),
        )
        assertTrue(exams.hasExamWithin(days = 7, now = now))
    }

    // ── summaryLine：更多页入口的副标题 ────────────────────────────────

    @Test
    fun `没有考试时副标题是空态`() {
        assertEquals("暂无考试安排", emptyList<Exam>().summaryLine(now))
    }

    @Test
    fun `有最近考试时副标题给日期和课名`() {
        val exams = listOf(exam(name = "高等数学", date = "2026-12-28"))
        assertEquals("最近 12月28日 高等数学", exams.summaryLine(now))
    }

    @Test
    fun `全部待排定时副标题说明时间待定`() {
        val exams = listOf(
            exam(name = "甲", date = null, start = null, end = null),
            exam(name = "乙", date = null, start = null, end = null),
        )
        assertEquals("已发布 2 场 · 时间待定", exams.summaryLine(now))
    }
}
