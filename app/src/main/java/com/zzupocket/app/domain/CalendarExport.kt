package com.zzupocket.app.domain

import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.core.WeekStartDay
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 把课表（教务课程 + 自定义日程）展开成**带具体日期时间**的日历事件，并生成标准 `.ics`。
 *
 * 为什么要有这一层：本项目的课表按「教学周 + 星期」存储（[Session.weekIndex]/[weekday]），
 * 只有调课行带真实日期（[Session.date]）；而日历（无论系统日历还是 .ics 文件）只认
 * 具体时刻。所以导出的第一步是把周次**展开**成日期 —— 展开规则与课表网格完全同源
 * （[WeekMath.dateOf] + [WeekSettings]），网格显示哪天有课，导出的日历哪天就有事件。
 *
 * 课内安排（issue #26）的处理与网格一致：**完整落在某门课里**的安排不单独成事件，
 * 写进那门课事件的一句「课内安排：…」；部分越界/落进冲突段的安排照旧单独成事件。
 * 判定直接复用 [nestPlansIntoCourse]，保证「界面不显示冲突、日历里却冒出重叠事件」
 * 这种自相矛盾不会出现。
 *
 * 全部为纯函数：输入数据、输出事件与 `.ics` 文本，无 Android 依赖，可整体单测。
 */

/** 校园时区：学校作息一律按北京时间；日历事件的时区也写它，设备在哪不影响时刻。 */
const val CALENDAR_CAMPUS_ZONE_ID: String = "Asia/Shanghai"

/** 一个已展开到具体时刻的日历事件。 */
data class CalendarEvent(
    /** 稳定标识：同一节课重复导出生成同一个 uid，日历端据此去重/更新。 */
    val uid: String,
    val title: String,
    val location: String?,
    val description: String,
    val startAt: LocalDateTime,
    val endAt: LocalDateTime,
)

/** 展开结果：成功的事件 + 无法确定日期/时间的记录（调用方据此提示用户）。 */
data class CalendarExportResult(
    val events: List<CalendarEvent>,
    /** 被跳过的记录与原因。reason ∈ 没有可用日期 / 没有可用时间 / 起止时刻不合法 */
    val skipped: List<Pair<Session, String>>,
)

/**
 * 把 [sessions]（本学期全部记录：教务课程、研究生课程、补录课程与自定义日程）展开成事件。
 *
 * @param weekSettings 该学期的周次参数；[WeekSettings.weekOneStart] 为空时退回
 *   [Semester.startDate]（教务校历的学期起始日）。两者都没有时，没有日期的记录全部跳过。
 * @param periods 节次表；[Session.startTime]/[endTime] 缺失时按节次号取这里的时刻兜底，
 *   与课表网格同一口径。
 *
 * 冲突时段**全部导出**：日历是用户的私人日程本，替用户做「只留一门」的裁剪有丢课风险。
 * 想「只导显示的那门」的调用方，在传入前按显示选择过滤 [sessions] 即可（纯数据进、纯数据出）。
 */
fun buildCalendarEvents(
    semester: Semester,
    weekSettings: WeekSettings,
    sessions: List<Session>,
    periods: List<Period>,
): CalendarExportResult {
    val weekOneStart = weekSettings.weekOneStart ?: semester.startDate
    val startDay = weekSettings.startDay
    val periodsByUnit = periods.associateBy { it.indexNo }

    // 安排类（source=custom 且 kind=EVENT）参与「课内安排」判定；其余（教务、研究生、
    // 补录课程）都是一门课，各自成事件。
    val courses = mutableListOf<Session>()
    val plans = mutableListOf<Session>()
    sessions.forEach { session ->
        if (session.source == SOURCE_PLAN && PlanKind.ofCode(session.courseCode) == PlanKind.EVENT) {
            plans += session
        } else {
            courses += session
        }
    }

    val nesting = nestPlansIntoCourse(courses, plans)
    val plansByHost = nesting.plansByHost

    val events = mutableListOf<CalendarEvent>()
    val skipped = mutableListOf<Pair<Session, String>>()

    fun export(session: Session, extraDescriptionLines: List<String> = emptyList()) {
        val date = resolveDate(session, weekOneStart, startDay)
        if (date == null) {
            skipped += session to "没有可用日期"
            return
        }
        val startText = session.startTime ?: periodsByUnit[session.startUnit]?.startText
        val endText = session.endTime ?: periodsByUnit[session.endUnit]?.endText
        val start = startText?.let { parseHhmm(it) }
        val end = endText?.let { parseHhmm(it) }
        if (start == null || end == null) {
            skipped += session to "没有可用时间"
            return
        }
        if (end <= start) {
            // 跨零点的课按同日处理会变成「结束早于开始」，写进日历必然出错；宁可跳过并说明。
            skipped += session to "起止时刻不合法"
            return
        }
        val description = buildList {
            add(periodRangeText(session.startUnit, session.endUnit))
            session.teacherName?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            addAll(extraDescriptionLines)
        }.joinToString("\n")
        events += CalendarEvent(
            uid = eventUid(session),
            title = session.courseName.trim(),
            location = session.roomText?.trim()?.takeIf { it.isNotEmpty() },
            description = description,
            startAt = LocalDateTime.of(date, start),
            endAt = LocalDateTime.of(date, end),
        )
    }

    courses.forEach { course ->
        val nested = plansByHost[course.id].orEmpty()
        val extraLines = nested.map { plan ->
            val units = if (plan.startUnit == plan.endUnit) {
                "第${plan.startUnit}节"
            } else {
                "第${plan.startUnit}-${plan.endUnit}节"
            }
            "课内安排：${plan.courseName}（$units）"
        }
        export(course, extraLines)
    }
    nesting.leftovers.forEach { export(it) }

    return CalendarExportResult(
        events = events.sortedWith(compareBy({ it.startAt }, { it.endAt }, { it.uid })),
        skipped = skipped,
    )
}

/** [Session] 的调课行（date 非空）直接用真实日期；其余按周次展开。 */
private fun resolveDate(session: Session, weekOneStart: LocalDate?, startDay: WeekStartDay): LocalDate? {
    session.date?.let { return runCatching { LocalDate.parse(it) }.getOrNull() }
    val base = weekOneStart ?: return null
    return WeekMath.dateOf(base, session.weekIndex, session.weekday, startDay)
}

/** 事件 uid：sessionId 本来就是全库唯一主键（学期+课码+周+星期+节次），直接复用。 */
fun eventUid(session: Session): String =
    "zzupocket://schedule/semester/${session.semesterId}/session/${session.id}"

private fun periodRangeText(startUnit: Int, endUnit: Int): String =
    if (startUnit == endUnit) "第$startUnit 节" else "第$startUnit-$endUnit 节"

/** 时刻解析统一走 [TimeParsing.toLocalTime]（含范围校验）。 */
private fun parseHhmm(text: String): LocalTime? = TimeParsing.toLocalTime(text)

// ── .ics 生成（RFC 5545）─────────────────────────────────────────────────

private val IcsDateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
private val IcsUtcDateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneId.of("UTC"))

/**
 * 把事件清单写成标准 `.ics` 文本（RFC 5545）：CRLF 行尾、TEXT 转义、按 75 字节折行、
 * 带 Asia/Shanghai 的 VTIMEZONE 与可选的 VALARM 课前提醒。iOS/Google/系统日历都能直接导入。
 *
 * @param calendarName 日历名（X-WR-CALNAME，多数客户端导入时用作默认日历名）
 * @param now DTSTAMP 用的时间戳（RFC 要求必填；由调用方传入保证纯函数）
 * @param reminderMinutes 课前提醒分钟数；null = 不写 VALARM
 */
fun buildIcs(
    events: List<CalendarEvent>,
    calendarName: String,
    now: Instant,
    reminderMinutes: Int? = null,
): String {
    val lines = mutableListOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "PRODID:-//ZZUPocket//Timetable Export 1.0//CN",
        "CALSCALE:GREGORIAN",
        "METHOD:PUBLISH",
        "X-WR-CALNAME:${escapeText(calendarName)}",
        "BEGIN:VTIMEZONE",
        "TZID:$CALENDAR_CAMPUS_ZONE_ID",
        "BEGIN:STANDARD",
        "DTSTART:19700101T000000",
        "TZOFFSETFROM:+0800",
        "TZOFFSETTO:+0800",
        "TZNAME:CST",
        "END:STANDARD",
        "END:VTIMEZONE",
    )
    val stamp = IcsUtcDateTime.format(now)
    events.forEach { event ->
        lines += "BEGIN:VEVENT"
        lines += "UID:${escapeText(event.uid)}@zzupocket"
        lines += "DTSTAMP:$stamp"
        lines += "DTSTART;TZID=$CALENDAR_CAMPUS_ZONE_ID:${event.startAt.format(IcsDateTime)}"
        lines += "DTEND;TZID=$CALENDAR_CAMPUS_ZONE_ID:${event.endAt.format(IcsDateTime)}"
        lines += "SUMMARY:${escapeText(event.title)}"
        event.location?.let { lines += "LOCATION:${escapeText(it)}" }
        lines += "DESCRIPTION:${escapeText(event.description)}"
        if (reminderMinutes != null) {
            lines += "BEGIN:VALARM"
            lines += "ACTION:DISPLAY"
            lines += "DESCRIPTION:${escapeText(event.title)}"
            lines += "TRIGGER:-PT${reminderMinutes}M"
            lines += "END:VALARM"
        }
        lines += "END:VEVENT"
    }
    lines += "END:VCALENDAR"
    return lines.flatMap { foldLine(it) }.joinToString("\r\n") + "\r\n"
}

/** RFC 5545 TEXT 转义：反斜杠、分号、逗号与换行。 */
private fun escapeText(text: String): String = text
    .replace("\\", "\\\\")
    .replace(";", "\\;")
    .replace(",", "\\,")
    .replace("\r\n", "\\n")
    .replace("\n", "\\n")

/**
 * 按 RFC 5545 §3.1 折行：单行超过 75 **字节**（UTF-8）时折成续行，续行以一个空格开头。
 * 按字节而不是字符数折，且不劈开多字节字符 —— 中文一个字 3 字节，按字符数折会产生
 * 非法 UTF-8 截断，部分解析器（如 iOS 日历）会导入失败。
 */
private fun foldLine(line: String): List<String> {
    val maxBytes = 75
    val folded = mutableListOf<String>()
    val current = StringBuilder()
    var currentBytes = 0
    var isFirst = true
    line.forEach { ch ->
        val charBytes = ch.toString().toByteArray(Charsets.UTF_8).size
        val limit = if (isFirst) maxBytes else maxBytes - 1 // 续行要预留 1 字节给前导空格
        if (currentBytes + charBytes > limit) {
            folded += current.toString()
            current.clear()
            current.append(' ')
            current.append(ch)
            currentBytes = 1 + charBytes
            isFirst = false
        } else {
            current.append(ch)
            currentBytes += charBytes
        }
    }
    folded += current.toString()
    return folded
}
