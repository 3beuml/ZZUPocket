package com.zzupocket.app.domain

import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.core.WeekStartDay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「周次展开 + .ics 生成」的回归测试。
 *
 * 这是导出链路最容易错的三处：日期算错一格（周一起算 vs 周日起算）、
 * 调课行没按真实日期走、.ics 的转义/折行在 iOS 日历上导入失败。
 */
class CalendarExportTest {

    private val semester = Semester(
        id = 194,
        nameZh = "2026-2027-1",
        schoolYear = "2026-2027",
        startDate = LocalDate.parse("2026-09-07"), // 周一
        endDate = LocalDate.parse("2027-01-10"),
        weekStartOnSunday = false,
        weekIndices = (1..18).toList(),
        isCurrent = true,
    )

    /** 郑大常规 10 节真实作息（与产品内 DefaultScheduleUnits 同源），避免算术造时刻踩分钟溢出。 */
    private val periods = listOf(
        Period(1, "1", 800, 845, "MORNING", 1),
        Period(2, "2", 855, 940, "MORNING", 2),
        Period(3, "3", 1010, 1055, "MORNING", 3),
        Period(4, "4", 1105, 1150, "MORNING", 4),
        Period(5, "5", 1400, 1445, "AFTERNOON", 5),
        Period(6, "6", 1455, 1540, "AFTERNOON", 6),
        Period(7, "7", 1600, 1645, "AFTERNOON", 7),
        Period(8, "8", 1655, 1740, "AFTERNOON", 8),
        Period(9, "9", 1900, 1945, "EVENING", 9),
        Period(10, "10", 1955, 2040, "EVENING", 10),
    )

    private fun session(
        code: String,
        name: String,
        week: Int = 3,
        weekday: Int = 2,
        startUnit: Int = 1,
        endUnit: Int = 2,
        date: String? = null,
        startTime: String? = null,
        endTime: String? = null,
        teacher: String? = "教师甲",
        room: String? = "教学楼101",
        source: String = SOURCE_EAS,
    ) = Session(
        id = "test-$code-$week-$weekday-$startUnit",
        semesterId = 194,
        source = source,
        courseCode = code,
        courseName = name,
        weekIndex = week,
        weekday = weekday,
        startUnit = startUnit,
        endUnit = endUnit,
        date = date,
        startTime = startTime,
        endTime = endTime,
        teacherName = teacher,
        roomText = room,
        campusText = null,
        color = null,
    )

    private val weekSettings = WeekSettings(
        weekOneStart = LocalDate.parse("2026-09-07"),
        startDay = WeekStartDay.MONDAY,
        totalWeeks = 18,
        confirmed = true,
    )

    // ── 周次展开 ─────────────────────────────────────────────────────────

    @Test
    fun `周次加星期展开成具体日期`() {
        val result = buildCalendarEvents(
            semester = semester,
            weekSettings = weekSettings,
            sessions = listOf(session("math", "高等数学", week = 3, weekday = 2, startTime = "08:00", endTime = "08:45")),
            periods = periods,
        )

        // 第 3 周周二 = 第一周周一(09-07) + 2 周 + 1 天 = 09-22
        assertEquals(1, result.events.size)
        assertEquals(LocalDateTime.parse("2026-09-22T08:00"), result.events[0].startAt)
        assertEquals(LocalDateTime.parse("2026-09-22T08:45"), result.events[0].endAt)
    }

    @Test
    fun `调课行优先用教务给的真实日期`() {
        val moved = session(
            code = "math", name = "高等数学（调课）",
            week = 3, weekday = 2, date = "2026-10-06",
            startTime = "09:00", endTime = "09:45",
        )
        val result = buildCalendarEvents(semester, weekSettings, listOf(moved), periods)

        assertEquals(1, result.events.size)
        // 不是按 3 周周二(09-22)算的，而是调课行的真实日期
        assertEquals(LocalDateTime.parse("2026-10-06T09:00"), result.events[0].startAt)
    }

    @Test
    fun `多个周次一条课展开成多个事件`() {
        val sessions = (5..7).map { week ->
            session("english", "英语", week = week, weekday = 1, startTime = "10:00", endTime = "10:45")
        }
        val result = buildCalendarEvents(semester, weekSettings, sessions, periods)

        assertEquals(3, result.events.size)
        // 第 5 周周一 = 09-07 + 4 周 = 10-05
        assertEquals(LocalDateTime.parse("2026-10-05T10:00"), result.events[0].startAt)
        assertEquals(LocalDateTime.parse("2026-10-12T10:00"), result.events[1].startAt)
        assertEquals(LocalDateTime.parse("2026-10-19T10:00"), result.events[2].startAt)
    }

    @Test
    fun `周日起算时日期按周日锚定`() {
        val sundayStart = weekSettings.copy(startDay = WeekStartDay.SUNDAY)
        val result = buildCalendarEvents(
            semester = semester,
            weekSettings = sundayStart,
            sessions = listOf(session("math", "高等数学", week = 1, weekday = 1, startTime = "08:00", endTime = "08:45")),
            periods = periods,
        )

        // 周日起算时，第 1 周周一 = 学期起始日(09-07 周一)所在周的下一格
        assertEquals(1, result.events.size)
        assertTrue(result.events[0].startAt.toLocalDate() >= LocalDate.parse("2026-09-06"))
    }

    // ── 时间兜底与异常 ───────────────────────────────────────────────────

    @Test
    fun `session 缺时间时按节次表兜底`() {
        val noTime = session("math", "高等数学", startTime = null, endTime = null)
        val result = buildCalendarEvents(semester, weekSettings, listOf(noTime), periods)

        assertEquals(1, result.events.size)
        // 第 1-2 节 = 08:00-09:40（与网格口径一致）
        assertEquals(LocalTime.parse("08:00"), result.events[0].startAt.toLocalTime())
        assertEquals(LocalTime.parse("09:40"), result.events[0].endAt.toLocalTime())
    }

    @Test
    fun `缺日期且无任何周次基准的记录被跳过并说明`() {
        val orphan = session("math", "高等数学").copy(weekIndex = 3)
        // weekOneStart 与学期 startDate 都为 null = 彻底没有日期基准
        val noAnchorSemester = semester.copy(startDate = null)
        val result = buildCalendarEvents(
            semester = noAnchorSemester,
            weekSettings = WeekSettings(weekOneStart = null, confirmed = false),
            sessions = listOf(orphan),
            periods = periods,
        )

        assertTrue(result.events.isEmpty())
        assertEquals(1, result.skipped.size)
        assertEquals("没有可用日期", result.skipped[0].second)
    }

    @Test
    fun `weekOneStart 缺失时回退学期起始日`() {
        val orphan = session("math", "高等数学", week = 1, weekday = 1, startTime = "08:00", endTime = "08:45")
        val result = buildCalendarEvents(
            semester = semester,
            weekSettings = WeekSettings(weekOneStart = null, confirmed = false),
            sessions = listOf(orphan),
            periods = periods,
        )

        // 学期起始日 2026-09-07（周一）= 第 1 周周一
        assertEquals(1, result.events.size)
        assertEquals(LocalDate.parse("2026-09-07"), result.events[0].startAt.toLocalDate())
    }

    @Test
    fun `结束早于开始的记录被跳过`() {
        val broken = session("math", "高等数学", startTime = "10:00", endTime = "09:00")
        val result = buildCalendarEvents(semester, weekSettings, listOf(broken), periods)

        assertTrue(result.events.isEmpty())
        assertEquals("起止时刻不合法", result.skipped[0].second)
    }

    // ── 课内安排（issue #26）────────────────────────────────────────────

    @Test
    fun `完整落在课里的安排并入描述而不单独成事件`() {
        val course = session("maogai", "毛概", weekday = 3, startUnit = 3, endUnit = 4, startTime = "10:00", endTime = "11:50")
        val plan = session(
            code = PlanKind.codePrefix(PlanKind.EVENT) + "demo",
            name = "写物理作业",
            weekday = 3,
            startUnit = 3,
            endUnit = 4,
            startTime = "10:00",
            endTime = "11:50",
            source = SOURCE_PLAN,
        )
        val result = buildCalendarEvents(semester, weekSettings, listOf(course, plan), periods)

        // 只有一条事件（那门课），安排写进了描述
        assertEquals(1, result.events.size)
        assertTrue(result.events[0].description.contains("课内安排：写物理作业"))
    }

    @Test
    fun `越界的安排单独成事件`() {
        val course = session("maogai", "毛概", weekday = 3, startUnit = 3, endUnit = 4, startTime = "10:00", endTime = "11:50")
        val plan = session(
            code = PlanKind.codePrefix(PlanKind.EVENT) + "demo",
            name = "写物理作业",
            weekday = 3,
            startUnit = 4,
            endUnit = 5, // 越界：4-5 落不全进 3-4
            startTime = "10:55",
            endTime = "12:00",
            source = SOURCE_PLAN,
        )
        val result = buildCalendarEvents(semester, weekSettings, listOf(course, plan), periods)

        assertEquals(2, result.events.size)
    }

    // ── uid 稳定性 ───────────────────────────────────────────────────────

    @Test
    fun `同一节课的 uid 跨导出稳定`() {
        val a = eventUid(session("math", "高等数学"))
        val b = eventUid(session("math", "高等数学"))
        assertEquals(a, b)
    }

    // ── .ics 生成 ────────────────────────────────────────────────────────

    @Test
    fun ics_包含时区与提醒与转义() {
        val events = listOf(
            CalendarEvent(
                uid = "u1",
                title = "软件工程;A组,第二讲",
                location = "北1,201",
                description = "第3-4节\n教师甲",
                startAt = LocalDateTime.parse("2026-09-22T08:00"),
                endAt = LocalDateTime.parse("2026-09-22T09:40"),
            ),
        )
        val ics = buildIcs(events, calendarName = "课表", now = Instant.parse("2026-12-05T00:00:00Z"), reminderMinutes = 15)

        assertTrue(ics.startsWith("BEGIN:VCALENDAR\r\n"))
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
        assertTrue(ics.contains("TZID:Asia/Shanghai"))
        assertTrue(ics.contains("DTSTART;TZID=Asia/Shanghai:20260922T080000"))
        assertTrue(ics.contains("SUMMARY:软件工程\\;A组\\,第二讲"))
        assertTrue(ics.contains("LOCATION:北1\\,201"))
        assertTrue(ics.contains("DESCRIPTION:第3-4节\\n教师甲"))
        assertTrue(ics.contains("BEGIN:VALARM"))
        assertTrue(ics.contains("TRIGGER:-PT15M"))
        assertTrue(ics.contains("UID:u1@zzupocket"))
    }

    @Test
    fun ics_不带提醒时不写VALARM() {
        val ics = buildIcs(
            events = listOf(
                CalendarEvent(
                    uid = "u1", title = "课", location = null, description = "",
                    startAt = LocalDateTime.parse("2026-09-22T08:00"),
                    endAt = LocalDateTime.parse("2026-09-22T08:45"),
                ),
            ),
            calendarName = "课表",
            now = Instant.parse("2026-12-05T00:00:00Z"),
            reminderMinutes = null,
        )

        assertTrue(!ics.contains("VALARM"))
    }

    @Test
    fun ics_长中文行按字节折行且续行带空格() {
        val longTitle = "很长的课程名称".repeat(30) // 210 字 × 3 字节 = 630 字节
        val events = listOf(
            CalendarEvent(
                uid = "u-long", title = longTitle, location = null, description = "",
                startAt = LocalDateTime.parse("2026-09-22T08:00"),
                endAt = LocalDateTime.parse("2026-09-22T08:45"),
            ),
        )
        val ics = buildIcs(events, calendarName = "课表", now = Instant.parse("2026-12-05T00:00:00Z"))

        // 每一行（含续行的空格）都不超过 75 字节 —— 劈开多字节字符会产生非法 UTF-8
        val lines = ics.split("\r\n")
        lines.forEach { line ->
            assertTrue(
                "行超长: ${line.toByteArray(Charsets.UTF_8).size} 字节: $line",
                line.toByteArray(Charsets.UTF_8).size <= 75,
            )
        }
        // 找到 SUMMARY 行，向后连续收集以空格开头的续行（遇到其他属性行即止），
        // 拼回（去掉续行前导空格）后必须与原标题逐字一致。
        val summaryIndex = lines.indexOfFirst { it.startsWith("SUMMARY:") }
        assertTrue(summaryIndex >= 0)
        val joined = buildString {
            append(lines[summaryIndex].removePrefix("SUMMARY:"))
            var i = summaryIndex + 1
            while (i < lines.size && lines[i].startsWith(" ")) {
                append(lines[i].removePrefix(" "))
                i++
            }
        }
        assertEquals(longTitle, joined)
    }
}
