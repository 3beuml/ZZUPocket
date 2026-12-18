package com.zzupocket.app.data.gms

import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.domain.GRAD_SEMESTER_ID
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.domain.SOURCE_GMS
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * `GradSchedulePort` 默认实现的单测：验证 gms 的端口实现仍把会话/拉取/映射/周次口径
 * 原样保留（纯重构不改行为），并且 `GmsScheduleGateway` 旧名与新端口/网关是同一类型。
 */
class GradSchedulePortTest {

    private fun term(value: String = "20261", text: String = "2026-2027 第一学期") =
        GmsClient.TermDto(value = value, text = text, selected = true)

    private fun weekEntry(
        week: Int = 7,
        weekday: Int = 2,
        period: Int = 1,
        name: String = "示例课程 A",
    ) = GmsClient.WeekEntry(
        weekIndex = week,
        weekday = weekday,
        period = period,
        courseName = name,
        courseCode = "TEST-001",
        className = null,
        teacher = "示例教师",
        room = "示例楼 A-101",
    )

    private fun defaultPort(source: GmsScheduleSource = mockk(relaxed = true)) =
        DefaultGradSchedulePort(source, GmsScheduleMapper)

    @Test
    fun `默认端口把会话生命周期委托给 gms 数据源`() = runTest {
        val source = mockk<GmsScheduleSource>(relaxed = true)
        every { source.hasSession() } returns true
        every { source.onWebViewLogin("示例会话=abc") } returns true
        every { source.loginAt() } returns 1_700_000_000_000L
        coEvery { source.sessionAlive() } returns true
        val port = defaultPort(source)

        assertTrue(port.hasSession())
        assertTrue(port.onWebViewLogin("示例会话=abc"))
        assertEquals(1_700_000_000_000L, port.loginAt())
        assertTrue(port.sessionAlive())
        port.clear()

        verify(exactly = 1) { source.onWebViewLogin("示例会话=abc") }
        verify(exactly = 1) { source.clear() }
    }

    @Test
    fun `默认端口把学期与周表拉取委托给 gms 数据源`() = runTest {
        val source = mockk<GmsScheduleSource>(relaxed = true)
        val terms = listOf(term())
        val entries = listOf(weekEntry())
        val current = listOf(GradLesson(weekday = 2, period = 1, courseName = "示例课程 A"))
        coEvery { source.terms() } returns terms
        coEvery { source.weekEntries("20261") } returns entries
        coEvery { source.currentWeek() } returns current
        val port = defaultPort(source)

        assertEquals(terms, port.terms())
        assertEquals(entries, port.weekEntries("20261"))
        assertEquals(current, port.currentWeek())
        coVerify(exactly = 1) { source.terms() }
        coVerify(exactly = 1) { source.weekEntries("20261") }
        coVerify(exactly = 1) { source.currentWeek() }
    }

    @Test
    fun `默认端口用真实 gms 映射器产出研究生态领域模型`() {
        val port = defaultPort()
        val periods = port.defaultPeriods()
        assertEquals(GmsScheduleMapper.defaultPeriods(), periods)

        val entries = listOf(weekEntry(period = 1), weekEntry(period = 2))
        val sessions = port.toSessions(entries, periods)
        assertEquals(1, sessions.size)
        val session = sessions.single()
        assertEquals(GRAD_SEMESTER_ID, session.semesterId)
        assertEquals(SOURCE_GMS, session.source)
        assertEquals(1, session.startUnit)
        assertEquals(2, session.endUnit)
        assertEquals("08:00", session.startTime)
        assertEquals("09:40", session.endTime)

        val courses = port.toCourses(sessions)
        assertEquals(listOf("gms:TEST-001"), courses.map { it.key })
        assertEquals(GRAD_SEMESTER_ID, courses.single().semesterId)

        val semester = port.toSemester(
            term = term(),
            entries = listOf(weekEntry(week = 7), weekEntry(week = 8)),
            current = emptyList(),
            today = LocalDate.of(2026, 10, 20),
            anchoredMonday = LocalDate.of(2026, 9, 7),
        )
        assertEquals(GRAD_SEMESTER_ID, semester.id)
        assertEquals("2026-2027 第一学期", semester.nameZh)
        assertEquals(LocalDate.of(2026, 9, 7), semester.startDate)
        assertEquals(listOf(7, 8), semester.weekIndices)

        val guessEntries = listOf(weekEntry(week = 7), weekEntry(week = 8))
        val guessCurrent = listOf(GradLesson(weekday = 2, period = 1, courseName = "示例课程 A"))
        assertEquals(
            GmsScheduleMapper.currentWeekGuess(guessEntries, guessCurrent),
            port.currentWeekGuess(guessEntries, guessCurrent),
        )
    }

    @Test
    fun `端口默认 weekAt 按用户周次设置换算且沿用原口径`() = runTest {
        val prefs = mockk<UiPrefsStore>()
        coEvery { prefs.weekSettings(GRAD_SEMESTER_ID) } returns
            WeekSettings(weekOneStart = LocalDate.of(2026, 9, 7))
        val port = defaultPort()

        assertEquals(1, port.weekAt(prefs, LocalDate.of(2026, 9, 7)))
        assertEquals(7, port.weekAt(prefs, LocalDate.of(2026, 10, 20)))
        assertEquals(8, port.weekAt(prefs, LocalDate.of(2026, 10, 26)))
        // 开学前返回 null（与重构前 TodayTimetable.gradWeekAt 的 takeIf { it >= 1 } 一致）
        assertNull(port.weekAt(prefs, LocalDate.of(2026, 9, 6)))
        coVerify(exactly = 4) { prefs.weekSettings(GRAD_SEMESTER_ID) }
    }

    @Test
    fun `端口默认 weekAt 在缺少基准或读设置失败时为 null`() = runTest {
        val noAnchor = mockk<UiPrefsStore>()
        coEvery { noAnchor.weekSettings(GRAD_SEMESTER_ID) } returns WeekSettings()
        val broken = mockk<UiPrefsStore>()
        coEvery { broken.weekSettings(GRAD_SEMESTER_ID) } throws
            IllegalStateException("示例：周次设置读取失败")
        val port = defaultPort()

        assertNull(port.weekAt(noAnchor, LocalDate.of(2026, 10, 20)))
        assertNull(port.weekAt(broken, LocalDate.of(2026, 10, 20)))
    }

    @Test
    fun `旧名 GmsScheduleGateway 与新网关端口是同一个类型`() {
        val port = defaultPort()
        val gateway: GradScheduleGateway = port
        // 旧名（typealias）可直接接收新网关；新网关本身是 GradSchedulePort 的子类型
        val legacy: GmsScheduleGateway = gateway
        val narrow: GradSchedulePort = legacy
        assertSame(port, narrow)
    }
}
