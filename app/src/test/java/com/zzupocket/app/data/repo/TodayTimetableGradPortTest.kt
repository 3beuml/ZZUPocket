package com.zzupocket.app.data.repo

import com.zzupocket.app.core.WeekSettings
import com.zzupocket.app.data.gms.DefaultGradSchedulePort
import com.zzupocket.app.data.gms.FakeGradSchedulePort
import com.zzupocket.app.data.gms.GmsScheduleMapper
import com.zzupocket.app.data.gms.GmsScheduleSource
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.domain.GRAD_SEMESTER_ID
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.SOURCE_EAS
import com.zzupocket.app.domain.SOURCE_GMS
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * `TodayTimetable`（今日页 + 桌面组件共用的「某天有哪些课」唯一口径）经
 * [com.zzupocket.app.data.gms.GradSchedulePort] 取研究生周次/课程的测试。
 *
 * 核心证明：
 *  - 传入 fake 端口时，`TodayTimetable` 只用端口拿周次，不读 `UiPrefsStore`、不碰 gms 实现；
 *  - 真实默认实现（`DefaultGradSchedulePort` + 用户周次设置）仍产出与重构前一致的结果；
 *  - 研究生课的合成学期 ID / 冲突 scope 来源仍用 `domain.ScheduleSources` 的常量。
 */
class TodayTimetableGradPortTest {

    private val date = LocalDate.of(2026, 10, 20) // 示例日期：第 7 周周二

    private fun semester() = Semester(
        id = 194,
        nameZh = "2026-2027-1",
        schoolYear = "2026-2027",
        startDate = LocalDate.of(2026, 9, 7),
        endDate = null,
        weekStartOnSunday = false,
        weekIndices = (1..18).toList(),
        isCurrent = true,
    )

    private fun gradSession(
        id: String = "gms2:7:2:1-2:TEST-001",
        week: Int = 7,
        weekday: Int = 2,
        startUnit: Int = 1,
        endUnit: Int = 2,
    ) = Session(
        id = id,
        semesterId = GRAD_SEMESTER_ID,
        source = SOURCE_GMS,
        courseCode = "TEST-001",
        courseName = "示例课程 A",
        weekIndex = week,
        weekday = weekday,
        startUnit = startUnit,
        endUnit = endUnit,
        date = null,
        startTime = "08:00",
        endTime = "09:40",
        teacherName = "示例教师",
        roomText = "示例楼 A-101",
        campusText = null,
        color = null,
    )

    private fun undergradSession(
        id: String = "194:TEST-002:7:2:5:2026-10-20",
        startUnit: Int = 5,
        endUnit: Int = 6,
    ) = Session(
        id = id,
        semesterId = 194,
        source = SOURCE_EAS,
        courseCode = "TEST-002",
        courseName = "示例课程 B",
        weekIndex = 7,
        weekday = 2,
        startUnit = startUnit,
        endUnit = endUnit,
        date = null,
        startTime = "14:00",
        endTime = "15:40",
        teacherName = "示例教师乙",
        roomText = "示例楼 B-202",
        campusText = null,
        color = null,
    )

    @Test
    fun `sessionsOn 经 fake 端口取研究生周次与课程，不读周次设置`() = runTest {
        val grad = FakeGradSchedulePort(week = 7)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { repo.currentSemester() } returns null
        val expected = gradSession()
        coEvery { repo.sessionsOn(GRAD_SEMESTER_ID, date, 7) } returns listOf(expected)
        // 严格 mock：TodayTimetable 若自己读 prefs.weekSettings 会直接抛错
        val prefs = mockk<UiPrefsStore>()

        val result = TodayTimetable.sessionsOn(repo, prefs, date, grad)

        assertEquals(listOf(expected.id), result.map { it.id })
        assertEquals(listOf(date), grad.weekAtCalls.map { it.first })
        assertTrue("prefs 应原样透传给端口", grad.weekAtCalls.single().second === prefs)
        coVerify(exactly = 1) { repo.sessionsOn(GRAD_SEMESTER_ID, date, 7) }
    }

    @Test
    fun `sessionsOn 合并本科与研究生课并按节次排序`() = runTest {
        val grad = FakeGradSchedulePort(week = 7)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        val sem = semester()
        coEvery { repo.currentSemester() } returns sem
        coEvery { repo.resolveCurrentWeek(sem, date) } returns 7
        val undergrad = undergradSession(startUnit = 5)
        val gradEarly = gradSession(id = "gms2:7:2:1-2:TEST-001", startUnit = 1, endUnit = 2)
        val gradLate = gradSession(id = "gms2:7:2:3-3:TEST-001", startUnit = 3, endUnit = 3)
        coEvery { repo.sessionsOn(194, date, 7) } returns listOf(undergrad)
        coEvery { repo.sessionsOn(GRAD_SEMESTER_ID, date, 7) } returns listOf(gradLate, gradEarly)
        val prefs = mockk<UiPrefsStore>()

        val ids = TodayTimetable.sessionsOn(repo, prefs, date, grad).map { it.id }

        assertEquals(listOf(gradEarly.id, gradLate.id, undergrad.id), ids)
        assertEquals(listOf(date), grad.weekAtCalls.map { it.first })
    }

    @Test
    fun `sessionsOn 端口没有周次时只查本科、不查研究生`() = runTest {
        val grad = FakeGradSchedulePort(week = null)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        val sem = semester()
        coEvery { repo.currentSemester() } returns sem
        coEvery { repo.resolveCurrentWeek(sem, date) } returns 7
        val undergrad = undergradSession()
        coEvery { repo.sessionsOn(194, date, 7) } returns listOf(undergrad)
        val prefs = mockk<UiPrefsStore>()

        val result = TodayTimetable.sessionsOn(repo, prefs, date, grad)

        assertEquals(listOf(undergrad.id), result.map { it.id })
        assertEquals(1, grad.weekAtCalls.size)
        coVerify(exactly = 0) { repo.sessionsOn(GRAD_SEMESTER_ID, any(), any()) }
    }

    @Test
    fun `currentWeekAt 本科优先且不询问研究生端口`() = runTest {
        val grad = FakeGradSchedulePort(week = 9)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        val sem = semester()
        coEvery { repo.currentSemester() } returns sem
        coEvery { repo.resolveCurrentWeek(sem, date) } returns 7
        val prefs = mockk<UiPrefsStore>()

        val week = TodayTimetable.currentWeekAt(repo, prefs, date, grad)

        assertEquals(7, week)
        assertTrue("本科周次可用时不应询问研究生端口", grad.weekAtCalls.isEmpty())
    }

    @Test
    fun `currentWeekAt 没有本科学期时回落到端口周次`() = runTest {
        val grad = FakeGradSchedulePort(week = 8)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { repo.currentSemester() } returns null
        val prefs = mockk<UiPrefsStore>()

        val week = TodayTimetable.currentWeekAt(repo, prefs, date, grad)

        assertEquals(8, week)
        assertEquals(listOf(date), grad.weekAtCalls.map { it.first })
    }

    @Test
    fun `currentWeekAt 本科周次算不出时回落到端口周次`() = runTest {
        val grad = FakeGradSchedulePort(week = 7)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        val sem = semester()
        coEvery { repo.currentSemester() } returns sem
        coEvery { repo.resolveCurrentWeek(sem, date) } returns null
        val prefs = mockk<UiPrefsStore>()

        val week = TodayTimetable.currentWeekAt(repo, prefs, date, grad)

        assertEquals(7, week)
        assertEquals(listOf(date), grad.weekAtCalls.map { it.first })
    }

    @Test
    fun `hasAnySchedule 本科有缓存时不询问研究生端口`() = runTest {
        val grad = FakeGradSchedulePort(week = null)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        val sem = semester()
        coEvery { repo.currentSemester() } returns sem
        coEvery { repo.hasCourseData(194) } returns true
        val prefs = mockk<UiPrefsStore>()

        assertTrue(TodayTimetable.hasAnySchedule(repo, prefs, grad))
        assertTrue("本科有数据时不应询问研究生端口", grad.weekAtCalls.isEmpty())
    }

    @Test
    fun `hasAnySchedule 没有本科缓存时以端口周次为准`() = runTest {
        val grad = FakeGradSchedulePort(week = 7)
        val repo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { repo.currentSemester() } returns null
        val prefs = mockk<UiPrefsStore>()

        assertTrue(TodayTimetable.hasAnySchedule(repo, prefs, grad))

        grad.week = null
        assertFalse(TodayTimetable.hasAnySchedule(repo, prefs, grad))
        assertEquals(2, grad.weekAtCalls.size)
    }

    @Test
    fun `displayBlocks 研究生课表的冲突 scope 用领域常量 SOURCE_GMS`() = runTest {
        val repo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { repo.conflictDisplayChoices(GRAD_SEMESTER_ID) } returns emptyList()
        coEvery { repo.timetableScope(SOURCE_GMS, GRAD_SEMESTER_ID) } returns "示例scope:7"

        val blocks = TodayTimetable.displayBlocks(repo, listOf(gradSession()))

        assertTrue("研究生课应形成首页 block", blocks.isNotEmpty())
        coVerify(exactly = 1) { repo.timetableScope(SOURCE_GMS, GRAD_SEMESTER_ID) }
    }

    @Test
    fun `默认实现仍按用户周次设置驱动今日页研究生课`() = runTest {
        val source = mockk<GmsScheduleSource>(relaxed = true)
        val port = DefaultGradSchedulePort(source, GmsScheduleMapper)
        val prefs = mockk<UiPrefsStore>()
        coEvery { prefs.weekSettings(GRAD_SEMESTER_ID) } returns
            WeekSettings(weekOneStart = LocalDate.of(2026, 9, 7))
        val repo = mockk<ScheduleRepository>(relaxed = true)
        coEvery { repo.currentSemester() } returns null
        val expected = gradSession()
        coEvery { repo.sessionsOn(GRAD_SEMESTER_ID, date, 7) } returns listOf(expected)

        val result = TodayTimetable.sessionsOn(repo, prefs, date, port)

        assertEquals(listOf(expected.id), result.map { it.id })
        coVerify(exactly = 1) { prefs.weekSettings(GRAD_SEMESTER_ID) }
        coVerify(exactly = 1) { repo.sessionsOn(GRAD_SEMESTER_ID, date, 7) }
    }
}
