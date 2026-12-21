package com.zzupocket.app.reminder

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.ui.today.TimelineEntry
import com.zzupocket.app.ui.today.TimelineKind
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 课程提醒与考试提醒**共用同一枚闹钟**，所以两者必须一起竞争「谁先到」。
 *
 * 这些测试锁的正是那个最容易出错的地方：如果考试和课程各排各的闹钟，
 * 后设的会覆盖先设的 —— 表现为「设了考试提醒，上课提醒就没了」。
 */
class ExamReminderPlannerTest {

    private val zone: ZoneId = ZoneId.systemDefault()
    private val today = LocalDate.parse("2026-12-20")

    private fun millis(date: LocalDate, time: String): Long =
        date.atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

    private fun courseEntry(title: String, startMin: Int, endMin: Int) = TimelineEntry(
        kind = TimelineKind.COURSE,
        title = title,
        subtitle = "地点",
        startMin = startMin,
        endMin = endMin,
    )

    private fun exam(
        name: String = "高等数学",
        date: String = "2026-12-28",
        start: String = "09:00",
        end: String = "11:00",
        place: String? = "北1-201",
    ) = Exam(
        key = name + date,
        courseName = name,
        examType = "期末考试",
        date = LocalDate.parse(date),
        startTime = LocalTime.parse(start),
        endTime = LocalTime.parse(end),
        place = place,
        seatNumber = null,
    )

    // ── 考试不与课程抢闹钟：两者竞争，取更早的那条 ──────────────────────

    @Test
    fun `课程比考试的提醒更早时选课程`() {
        // 现在 12-20 08:00；课程 12-20 10:00（提前15分 → 09:45）；
        // 考试 12-28（前一天 12-27 20:00）→ 课程的提醒更早
        val now = millis(today, "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = today,
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { date ->
                if (date == today) listOf(courseEntry("高数", 10 * 60, 11 * 60)) else emptyList()
            },
            exams = listOf(exam()),
            examConfig = ExamReminderConfig(),
        )

        assertEquals(ReminderKind.COURSE, plan?.kind)
        assertEquals("高数", plan?.title)
    }

    @Test
    fun `考试的前一天提醒比两周后的课更早时选考试`() {
        // 现在 12-20 08:00；考试 12-22（前一天 12-21 20:00）；
        // 课程在 12-25 → 考试提醒更早
        val now = millis(today, "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = today,
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { date ->
                if (date == LocalDate.parse("2026-12-25")) {
                    listOf(courseEntry("英语", 10 * 60, 11 * 60))
                } else {
                    emptyList()
                }
            },
            exams = listOf(exam(date = "2026-12-22")),
            examConfig = ExamReminderConfig(),
        )

        assertEquals(ReminderKind.EXAM, plan?.kind)
        assertTrue(plan!!.title.contains("明天考试"))
        assertTrue(plan.title.contains("高等数学"))
    }

    @Test
    fun `考试提醒开关关闭时完全不参与`() {
        val now = millis(today, "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = today,
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { emptyList() },
            exams = listOf(exam(date = "2026-12-21")),
            examConfig = ExamReminderConfig(enabled = false),
        )

        assertNull(plan)
    }

    // ── 两个提醒点 ────────────────────────────────────────────────────

    @Test
    fun `考前一天提醒落在前一天20点`() {
        // 考试 12-28；现在 12-26 08:00（前一天还没到）
        val now = millis(LocalDate.parse("2026-12-26"), "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = LocalDate.parse("2026-12-26"),
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { emptyList() },
            exams = listOf(exam(date = "2026-12-28")),
            examConfig = ExamReminderConfig(),
        )

        assertEquals(ReminderKind.EXAM, plan?.kind)
        // 前一天 12-27 20:00
        assertEquals(millis(LocalDate.parse("2026-12-27"), "20:00"), plan?.notifyAt)
        // 事件本身开始时刻仍是考试开始 12-28 09:00
        assertEquals(millis(LocalDate.parse("2026-12-28"), "09:00"), plan?.startAt)
    }

    @Test
    fun `考前一小时提醒在考试当天生效`() {
        // 考试 12-28 09:00；现在 12-28 07:00（前一天提醒已过，1 小时提醒还没到）
        val now = millis(LocalDate.parse("2026-12-28"), "07:00")
        val plan = ClassReminderPlanner.planNext(
            today = LocalDate.parse("2026-12-28"),
            nowMillis = now,
            leadMinutes = 15,
            scanDays = 2,
            entriesOn = { emptyList() },
            exams = listOf(exam(date = "2026-12-28", start = "09:00")),
            examConfig = ExamReminderConfig(),
        )

        assertEquals(ReminderKind.EXAM, plan?.kind)
        assertEquals(millis(LocalDate.parse("2026-12-28"), "08:00"), plan?.notifyAt)
        assertTrue(plan!!.title.contains("1 小时后考试"))
    }

    @Test
    fun `考试提醒自定义提前量与考前一天时刻`() {
        // 考试 12-28 09:00；提前 90 分钟 → 07:30，考前一天自定义 21:30
        val now = millis(LocalDate.parse("2026-12-27"), "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = LocalDate.parse("2026-12-27"),
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { emptyList() },
            exams = listOf(exam(date = "2026-12-28", start = "09:00")),
            examConfig = ExamReminderConfig(leadMinutes = 90, dayBeforeMinute = 21 * 60 + 30),
        )
        assertEquals(ReminderKind.EXAM, plan?.kind)
        assertEquals(millis(LocalDate.parse("2026-12-27"), "21:30"), plan?.notifyAt)

        // 考前一天提醒已过，只剩考前 90 分钟这一条
        val plan2 = ClassReminderPlanner.planNext(
            today = LocalDate.parse("2026-12-28"),
            nowMillis = millis(LocalDate.parse("2026-12-28"), "06:00"),
            leadMinutes = 15,
            entriesOn = { emptyList() },
            exams = listOf(exam(date = "2026-12-28", start = "09:00")),
            examConfig = ExamReminderConfig(leadMinutes = 90, dayBeforeMinute = 21 * 60 + 30),
        )
        assertEquals(millis(LocalDate.parse("2026-12-28"), "07:30"), plan2?.notifyAt)
        assertTrue(plan2!!.title.contains("90 分钟后考试"))
    }

    @Test
    fun `设置页考试提醒预览给出两个提醒点并过滤已过时刻`() {
        val exam = exam(date = "2026-12-28", start = "09:00")
        val both = ClassReminderPlanner.upcomingExamReminders(
            exams = listOf(exam),
            nowMillis = millis(LocalDate.parse("2026-12-27"), "08:00"),
            config = ExamReminderConfig(leadMinutes = 90, dayBeforeMinute = 21 * 60 + 30),
        )
        assertEquals(2, both.size)
        assertTrue(both[0].isDayBefore)
        assertEquals(millis(LocalDate.parse("2026-12-27"), "21:30"), both[0].notifyAt)
        assertEquals(millis(LocalDate.parse("2026-12-28"), "07:30"), both[1].notifyAt)
        assertEquals(90, both[1].leadMinutes)

        val onlyHour = ClassReminderPlanner.upcomingExamReminders(
            exams = listOf(exam),
            nowMillis = millis(LocalDate.parse("2026-12-27"), "22:00"),
            config = ExamReminderConfig(leadMinutes = 90, dayBeforeMinute = 21 * 60 + 30),
        )
        assertEquals(1, onlyHour.size)
        assertTrue(!onlyHour[0].isDayBefore)
    }

    @Test
    fun `两个提醒点用不同去重键`() {
        val keyDayBefore = "exam|${exam().key}|${ExamReminderSuffix.DAY_BEFORE}"
        val keyHourBefore = "exam|${exam().key}|${ExamReminderSuffix.HOUR_BEFORE}"
        assertTrue(keyDayBefore != keyHourBefore)
    }

    @Test
    fun `已经过去的考试不再提醒`() {
        val now = millis(LocalDate.parse("2026-12-29"), "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = LocalDate.parse("2026-12-29"),
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { emptyList() },
            exams = listOf(exam(date = "2026-12-28")),
            examConfig = ExamReminderConfig(),
        )

        assertNull(plan)
    }

    @Test
    fun `待排定的考试不参与提醒`() {
        val now = millis(today, "08:00")
        val pending = Exam(
            key = "pending",
            courseName = "物理",
            examType = null,
            date = null,
            startTime = null,
            endTime = null,
            place = null,
            seatNumber = null,
        )
        val plan = ClassReminderPlanner.planNext(
            today = today,
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { emptyList() },
            exams = listOf(pending),
            examConfig = ExamReminderConfig(),
        )

        assertNull(plan)
    }

    // ── 兼容性：不传考试时行为与原来一致 ────────────────────────────────

    @Test
    fun `不传考试时仍然能正常排出课程提醒`() {
        val now = millis(today, "08:00")
        val plan = ClassReminderPlanner.planNext(
            today = today,
            nowMillis = now,
            leadMinutes = 15,
            entriesOn = { date ->
                if (date == today) listOf(courseEntry("高数", 10 * 60, 11 * 60)) else emptyList()
            },
        )

        assertEquals(ReminderKind.COURSE, plan?.kind)
        assertEquals(millis(today, "09:45"), plan?.notifyAt)
    }
}
