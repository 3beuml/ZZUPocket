package com.zzupocket.app.data.gms

import com.zzupocket.app.domain.ConflictDisplayChoice
import com.zzupocket.app.domain.conflictDisplayKey
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.domain.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GmsScheduleMapperTest {

    private fun entry(
        week: Int,
        day: Int,
        period: Int,
        name: String = "高等数学",
        code: String? = "123456_01",
        teacher: String? = "张老师",
        room: String? = "北1201",
    ) = GmsClient.WeekEntry(
        weekIndex = week,
        weekday = day,
        period = period,
        courseName = name,
        courseCode = code,
        className = null,
        teacher = teacher,
        room = room,
    )

    @Test
    fun `同码冲突可逐项选择且跨周和显示覆盖保持选择`() {
        val sessions = GmsScheduleMapper.toSessions((7..8).flatMap { week ->
            listOf(entry(week, 1, 1), entry(week, 1, 1, room = "北1202"))
        })
        val blocks = scheduleBlocks(sessions)
        val first = blocks.first()
        assertEquals(2, first.sessions.size)
        assertEquals(first.conflictKey, blocks.last().conflictKey)
        assertEquals(2, first.sessions.map { first.sessionKeyOf(it) }.toSet().size)
        for (chosen in first.sessions) {
            val choice = ConflictDisplayChoice(
                chosen.semesterId, first.conflictKey, 8, first.sessionKeyOf(chosen),
            )
            val renamed = sessions.reversed().map {
                it.copy(courseName = "自定义课名", roomText = "自定义教室")
            }
            val displayed = scheduleBlocks(renamed, listOf(choice))
            assertTrue(displayed.first().showPlaceholder)
            val selected = displayed.last().selectedSession!!
            val expected = sessions.single { it.weekIndex == 8 && it.roomText == chosen.roomText }
            assertEquals(expected.id, selected.id)
        }
    }

    @Test
    fun `普通研究生冲突沿用旧缓存的选择键`() {
        val sessions = GmsScheduleMapper.toSessions(listOf(
            entry(7, 1, 1, code = "A"),
            entry(7, 1, 1, code = "B", name = "数值分析"),
        ))
        val legacy = sessions.map {
            it.copy(id = "gms:${it.weekIndex}:${it.weekday}:${it.startUnit}-${it.endUnit}:${it.courseCode}")
        }
        val oldBlock = scheduleBlocks(legacy).single()
        val block = scheduleBlocks(sessions).single()
        assertEquals(oldBlock.conflictKey, block.conflictKey)
        block.sessions.forEach { assertEquals(it.conflictDisplayKey(), block.sessionKeyOf(it)) }
        val chosen = oldBlock.sessions.last()
        val choice = ConflictDisplayChoice(chosen.semesterId, oldBlock.conflictKey, 7, chosen.conflictDisplayKey())
        assertEquals(chosen.courseCode, scheduleBlocks(sessions, listOf(choice)).single().selectedSession!!.courseCode)
    }

    @Test
    fun `空教师和教室继续与null归为同组`() {
        val sessions = GmsScheduleMapper.toSessions(listOf(
            entry(7, 1, 1, teacher = null, room = null),
            entry(7, 1, 2, teacher = "", room = ""),
        ))
        assertEquals(1, sessions.size)
        assertEquals(1..2, sessions.single().let { it.startUnit..it.endUnit })
    }

    @Test
    fun `同课程同节不同教师或教室保留独立记录`() {
        val entries = listOf(
            entry(7, 1, 1), entry(7, 1, 2),
            entry(7, 1, 1, room = "北1202"), entry(7, 1, 2, room = "北1202"),
            entry(7, 1, 1, teacher = "李老师"), entry(7, 1, 2, teacher = "李老师"),
        )
        val sessions = GmsScheduleMapper.toSessions(entries)
        assertEquals(3, sessions.size)
        assertEquals(3, sessions.map { it.id }.toSet().size)
        assertTrue(sessions.all { it.startUnit == 1 && it.endUnit == 2 })
        assertEquals(3, com.zzupocket.app.domain.scheduleBlocks(sessions).single().sessions.size)
    }

    @Test
    fun `身份字段含分隔符时仍保留不同分组`() {
        val sessions = GmsScheduleMapper.toSessions(listOf(
            entry(7, 1, 1, teacher = "张:李", room = "北1201"),
            entry(7, 1, 1, teacher = "张", room = "李:北1201"),
        ))
        assertEquals(2, sessions.map { it.id }.toSet().size)
    }

    @Test
    fun `条目乱序和重复不改变分组身份`() {
        val entries = listOf(
            entry(7, 1, 1), entry(7, 1, 2),
            entry(7, 1, 1, room = "北1202"), entry(7, 1, 2, room = "北1202"),
            entry(8, 1, 1, code = null, name = "无课程号"),
        )
        val expected = GmsScheduleMapper.toSessions(entries).map { it.id }.toSet()
        val actual = GmsScheduleMapper.toSessions(entries.reversed() + entries).map { it.id }
        assertEquals(expected, actual.toSet())
        assertEquals(expected.size, actual.size)
    }

    @Test
    fun `连续节次合并成一个块`() {
        val sessions = GmsScheduleMapper.toSessions(
            listOf(entry(7, 1, 1), entry(7, 1, 2)),
        )
        assertEquals(1, sessions.size)
        assertEquals(1, sessions[0].startUnit)
        assertEquals(2, sessions[0].endUnit)
        assertEquals("高等数学", sessions[0].courseName)
        assertEquals("张老师", sessions[0].teacherName)
        assertEquals("北1201", sessions[0].roomText)
    }

    @Test
    fun `中间断开的节次不会被合并`() {
        val sessions = GmsScheduleMapper.toSessions(
            listOf(entry(7, 1, 1), entry(7, 1, 3)),
        )
        assertEquals(2, sessions.size)
        assertEquals(listOf(1, 3), sessions.map { it.startUnit })
    }

    @Test
    fun `不同课程不会被合并`() {
        val sessions = GmsScheduleMapper.toSessions(
            listOf(
                entry(7, 1, 1, name = "高等数学", code = "111_01"),
                entry(7, 1, 2, name = "数值分析", code = "222_01"),
            ),
        )
        assertEquals(2, sessions.size)
        assertEquals(setOf("111_01", "222_01"), sessions.map { it.courseCode }.toSet())
    }

    @Test
    fun `没有课程号的课用课程名当 key`() {
        val sessions = GmsScheduleMapper.toSessions(
            listOf(entry(7, 2, 5, name = "政治课", code = null)),
        )
        assertEquals("政治课", sessions.single().courseCode)
        val course = GmsScheduleMapper.toCourses(sessions).single()
        assertEquals("政治课", course.code)
        assertEquals("政治课", course.nameZh)
    }

    @Test
    fun `同一门课的多个时段聚成一门课`() {
        val sessions = GmsScheduleMapper.toSessions(
            listOf(
                entry(7, 1, 1), entry(7, 1, 2),
                entry(7, 3, 5),
            ),
        )
        val course = GmsScheduleMapper.toCourses(sessions).single()
        assertEquals("高等数学", course.nameZh)
        assertEquals(2, course.sessions.size)
        assertEquals(listOf("张老师"), course.teachers)
        assertEquals(listOf("北1201"), course.roomTexts)
    }

    @Test
    fun `有节次时间时回填起止时间`() {
        val periods = listOf(
            Period(1, "第1节", 800, 845, "MORNING", 1),
            Period(2, "第2节", 855, 940, "MORNING", 2),
        )
        val session = GmsScheduleMapper.toSessions(
            listOf(entry(7, 1, 1), entry(7, 1, 2)),
            periods,
        ).single()
        assertEquals("08:00", session.startTime)
        assertEquals("09:40", session.endTime)
    }

    @Test
    fun `学期周次和当前教学周来自本周课表对齐`() {
        val today = LocalDate.of(2026, 10, 18)
        val entries = (10..17).flatMap { week ->
            buildList {
                add(entry(week, 1, 1))
                if (week == 12) add(entry(week, 2, 3, name = "数值分析", code = "222_01"))
            }
        }
        val current = listOf(
            GradLesson(1, 1, "高等数学"),
            GradLesson(2, 3, "数值分析"),
        )
        val semester = GmsScheduleMapper.toSemester(
            GmsClient.TermDto(value = "20261", text = "2026-2027-1", selected = true),
            entries,
            current,
            today,
        )
        assertEquals(10, semester.firstWeek)
        assertEquals(17, semester.lastWeek)
        assertEquals((10..17).toList(), semester.weekIndices)
        assertEquals(GmsWeekAlign.weekOneMonday(today, 12), semester.startDate)
        assertEquals(12, GmsWeekAlign.currentWeekIndex(entries, current))
    }

    @Test
    fun `官方作息表覆盖 10 节课且不含辅助项`() {
        val periods = GmsScheduleMapper.defaultPeriods()
        assertEquals(10, periods.size)
        assertEquals("08:00", periods[0].startText)
        assertEquals("08:45", periods[0].endText)
        assertEquals("19:55", periods[9].startText)
        assertEquals("20:40", periods[9].endText)
    }

    @Test
    fun `本周课表为空时学期仍然可以生成`() {
        val semester = GmsScheduleMapper.toSemester(
            GmsClient.TermDto(value = "20261", text = "研究生课表"),
            listOf(entry(3, 1, 1)),
            emptyList(),
            LocalDate.of(2026, 10, 18),
        )
        assertEquals(listOf(3), semester.weekIndices)
        assertTrue(semester.startDate == null)
    }
}
