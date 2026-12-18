package com.zzupocket.app.data.widget

import com.zzupocket.app.data.exam.ExamRepository
import com.zzupocket.app.data.gms.FakeGradSchedulePort
import com.zzupocket.app.data.prefs.CardBalanceStore
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.CardRepository
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.data.room.RoomCatalog
import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * **真实** [RepositoriesWidgetSnapshotSources] 的按需取数测试（MockK 替身仓库，纯 JVM）。
 *
 * 红队审计要求：不能只测 fake sources —— 这里用真实生产实现 + mock 仓库，验证：
 *  1. 只请求 energy + balance 时，schedule / exams / week 对应的**仓库方法零调用**
 *     （currentSemester / hasCourseData / periods / resolveCurrentWeek / sessionsOn / cachedExams）；
 *  2. 只挂「下一节」/ 只挂「周课表」时仍只读各自所需的课表数据（分别只读今明 2 天 / 本周 7 天）；
 *  3. 同时需要日课表 + 周课表时走合并聚合读取：hasAnySchedule / periods 只读 1 次、
 *     周一..周日 sessionsOn 只读 7 次（旧的两域分别读要 9 次）、currentSemester/resolveCurrentWeek
 *     也不再各读两遍；
 *  4. 周日边界：明天是下周一（不在本周）时，明天单独读一次，绝不误用本周周一的课。
 */
class RepositoriesWidgetSnapshotSourcesTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 9, 29) // 周二，第 5 周
    private val tomorrow: LocalDate = today.plusDays(1)
    private val clock: Clock = Clock.fixed(today.atTime(10, 0).atZone(zone).toInstant(), zone)

    // ── 1) 只请求 energy + balance：课表/考试/周课表仓库零调用 ─────────────────

    @Test
    fun `只请求电量与校园卡域时真实source对课表考试周课表仓库零调用`() = runTest {
        val f = Fixture()
        val snapshot = WidgetSnapshotBuilder(f.sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = false, needWeek = false, needEnergy = true))

        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.exams)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.week)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.tomorrowCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.weekCoursesByDay)

        // 真实 source：课表 / 考试 / 周课表相关仓库方法一次都没被调用
        coVerify(exactly = 0) { f.scheduleRepo.currentSemester() }
        coVerify(exactly = 0) { f.scheduleRepo.hasCourseData(any()) }
        coVerify(exactly = 0) { f.scheduleRepo.periods() }
        coVerify(exactly = 0) { f.scheduleRepo.resolveCurrentWeek(any(), any()) }
        coVerify(exactly = 0) { f.scheduleRepo.sessionsOn(any(), any(), any()) }
        coVerify(exactly = 0) { f.examRepo.cachedExams() }
        // 研究生周次端口也没被问过
        assertTrue(f.grad.weekAtCalls.isEmpty())

        // 请求到的两个域确实走了生产取数（调用发生 + 快照正常）
        coVerify(exactly = 1) { f.electricityRepo.effectiveRooms() }
        coVerify(exactly = 1) { f.cardBalanceStore.latest() }
        coVerify(exactly = 1) { f.cardRepo.all() }
        assertEquals(DomainStatus.OK, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertTrue(snapshot.completeness.isComplete)
        assertEquals(2, snapshot.completeness.okCount)
        assertNotNull(snapshot.energy)
        assertNotNull(snapshot.balance)
        assertEquals("", snapshot.energy?.roomLabel)
        assertNull(snapshot.energy?.lightKwh)
        assertNull(snapshot.balance?.yuan)
    }

    // ── 2) 单挂「下一节」/ 单挂「周课表」：真实 source 仍只读所需子集 ───────────

    @Test
    fun `只挂下一节时真实source只读今明两天课表且不读周课表`() = runTest {
        val f = Fixture()
        f.stubUndergradTimetable()
        val snapshot = WidgetSnapshotBuilder(f.sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = false, needEnergy = false))

        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.week)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.energy)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.balance)
        assertTrue(snapshot.isScheduleAvailable)
        assertFalse(snapshot.isWeekAvailable)
        assertNull(snapshot.weekCoursesByDay)
        assertNotNull(snapshot.todayCourses)
        assertNotNull(snapshot.tomorrowCourses)

        // 只读今天/明天（2 次 sessionsOn），不是周课表的 7 天；其余共享查询各 1 次
        coVerify(exactly = 1) { f.scheduleRepo.hasCourseData(SEMESTER.id) }
        coVerify(exactly = 1) { f.scheduleRepo.periods() }
        coVerify(exactly = 2) { f.scheduleRepo.sessionsOn(SEMESTER.id, any(), any()) }
        coVerify(exactly = 1) { f.scheduleRepo.sessionsOn(SEMESTER.id, today, 5) }
        coVerify(exactly = 1) { f.scheduleRepo.sessionsOn(SEMESTER.id, tomorrow, 5) }
        coVerify(exactly = 1) { f.examRepo.cachedExams() }
        assertEquals(listOf("课程 $today"), snapshot.todayCourses?.map { it.courseName })
        assertEquals(listOf("课程 $tomorrow"), snapshot.tomorrowCourses?.map { it.courseName })
        assertEquals(5, snapshot.currentWeek)
        assertEquals(5, snapshot.tomorrowWeek)
    }

    @Test
    fun `只挂周课表时真实source只读本周七天且不读考试与日课表额外天数`() = runTest {
        val f = Fixture()
        f.stubUndergradTimetable()
        val snapshot = WidgetSnapshotBuilder(f.sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = false, needWeek = true, needEnergy = false))

        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.energy)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.balance)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.tomorrowCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.energy)
        assertNull(snapshot.balance)
        assertTrue(snapshot.isWeekAvailable)
        assertFalse(snapshot.isScheduleAvailable)

        coVerify(exactly = 1) { f.scheduleRepo.hasCourseData(SEMESTER.id) }
        coVerify(exactly = 1) { f.scheduleRepo.periods() }
        coVerify(exactly = 7) { f.scheduleRepo.sessionsOn(SEMESTER.id, any(), any()) }
        coVerify(exactly = 0) { f.examRepo.cachedExams() }
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
        assertEquals(listOf("课程 $today"), snapshot.weekCoursesByDay?.get(today.dayOfWeek.value)?.map { it.courseName })
        // 日课表域未请求 → 顶层的 day 周次为空；周课表域有自己的一份周次
        assertNull(snapshot.currentWeek)
        assertEquals(5, snapshot.weekCurrentWeek)
        assertTrue(snapshot.weekHasSchedule)
    }

    // ── 3) 同时需要日课表 + 周课表：合并为一次课表聚合读取，共享查询只读一遍 ─────

    @Test
    fun `同时需要日课表与周课表时真实source合并读取_共享查询只读一遍`() = runTest {
        val f = Fixture()
        f.stubUndergradTimetable()
        val snapshot = WidgetSnapshotBuilder(f.sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = true, needEnergy = false))

        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.energy)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.balance)
        assertTrue(snapshot.completeness.isComplete)
        assertEquals(3, snapshot.completeness.okCount)

        // 合并读取的仓库调用次数（旧的两域独立读取会是：hasCourseData 2、periods 2、
        // currentSemester 14、resolveCurrentWeek 12、sessionsOn 9）
        coVerify(exactly = 1) { f.scheduleRepo.hasCourseData(SEMESTER.id) }
        coVerify(exactly = 1) { f.scheduleRepo.periods() }
        coVerify(exactly = 7) { f.scheduleRepo.sessionsOn(SEMESTER.id, any(), any()) }
        coVerify(exactly = 9) { f.scheduleRepo.resolveCurrentWeek(SEMESTER, any()) }
        coVerify(exactly = 10) { f.scheduleRepo.currentSemester() }
        coVerify(exactly = 1) { f.examRepo.cachedExams() }

        // 两域来自同一批聚合数据，口径一致且逐项正确
        assertEquals(snapshot.weekCoursesByDay?.get(today.dayOfWeek.value), snapshot.todayCourses)
        assertEquals(snapshot.weekCoursesByDay?.get(tomorrow.dayOfWeek.value), snapshot.tomorrowCourses)
        assertEquals(listOf("课程 $today"), snapshot.todayCourses?.map { it.courseName })
        assertEquals(listOf("课程 $tomorrow"), snapshot.tomorrowCourses?.map { it.courseName })
        assertEquals(listOf("课程 2026-09-28"), snapshot.weekCoursesByDay?.get(1)?.map { it.courseName })
        assertEquals(listOf("课程 2026-09-30"), snapshot.weekCoursesByDay?.get(3)?.map { it.courseName })
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
        assertEquals(5, snapshot.currentWeek)
        assertEquals(5, snapshot.tomorrowWeek)
        assertEquals(5, snapshot.weekCurrentWeek)
        assertEquals(PERIODS, snapshot.periods)
        assertEquals(PERIODS, snapshot.weekPeriods)
        assertTrue(snapshot.isScheduleAvailable)
        assertTrue(snapshot.isWeekAvailable)
    }

    @Test
    fun `聚合读取在周日_明天是下周一_时明天单独读一次且不误用本周周一`() = runTest {
        val sunday = LocalDate.of(2026, 10, 4) // 周日，第 5 周最后一天
        val nextMonday = LocalDate.of(2026, 10, 5) // 明天：第 6 周周一（不在本周周一到周日里）
        val sundayClock = Clock.fixed(sunday.atTime(10, 0).atZone(zone).toInstant(), zone)
        val f = Fixture()
        f.stubUndergradTimetable()
        val snapshot = WidgetSnapshotBuilder(f.sources, clock = sundayClock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = true, needEnergy = false))

        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        // 本周一到周日 7 天 + 明天（下周一）单独 1 天 = 8 次
        coVerify(exactly = 8) { f.scheduleRepo.sessionsOn(SEMESTER.id, any(), any()) }
        coVerify(exactly = 1) { f.scheduleRepo.sessionsOn(SEMESTER.id, nextMonday, 6) }
        // 今天的课来自本周周日（不是下周一）；明天是下周一自己的课（不是本周周一 9.28 的）
        assertEquals(listOf("课程 $sunday"), snapshot.todayCourses?.map { it.courseName })
        assertEquals(listOf("课程 $nextMonday"), snapshot.tomorrowCourses?.map { it.courseName })
        assertEquals(listOf("课程 2026-09-28"), snapshot.weekCoursesByDay?.get(1)?.map { it.courseName })
        assertEquals(listOf("课程 $sunday"), snapshot.weekCoursesByDay?.get(7)?.map { it.courseName })
        assertEquals(5, snapshot.currentWeek)
        assertEquals(6, snapshot.tomorrowWeek)
        assertEquals(5, snapshot.weekCurrentWeek)
    }

    // ── 替身与夹具 ────────────────────────────────────────────────────────

    /**
     * 真实 [RepositoriesWidgetSnapshotSources] + 全部仓库用 MockK 替身。
     * 仅 stub 电量/校园卡基础读；需要课表时由 [stubUndergradTimetable] 配置纯本科口径
     * （研究生端口 [FakeGradSchedulePort] 返回 null 周次 → 不走 gms 路径）。
     */
    private inner class Fixture {
        val grad = FakeGradSchedulePort(week = null)
        val prefsStore = mockk<UiPrefsStore>()
        val scheduleRepo = mockk<ScheduleRepository>(relaxed = true)
        val examRepo = mockk<ExamRepository>(relaxed = true)
        val electricityRepo = mockk<ElectricityRepository>(relaxed = true)
        val cardRepo = mockk<CardRepository>(relaxed = true)
        val cardBalanceStore = mockk<CardBalanceStore>(relaxed = true)
        val roomCatalog = mockk<RoomCatalog>(relaxed = true)
        val sources: RepositoriesWidgetSnapshotSources

        init {
            every { prefsStore.flow } returns flowOf(UiPrefs())
            coEvery { electricityRepo.effectiveRooms() } returns ("light-room" to "ac-room")
            coEvery { electricityRepo.latest(any(), any()) } returns null
            coEvery { electricityRepo.readingsSince(any(), any(), any()) } returns emptyList()
            coEvery { cardRepo.all() } returns emptyList()
            coEvery { cardBalanceStore.latest() } returns null
            coEvery { roomCatalog.labelForRoom(any()) } returns null
            sources = RepositoriesWidgetSnapshotSources(
                scheduleRepository = scheduleRepo,
                uiPrefsStore = prefsStore,
                examRepository = examRepo,
                electricityRepository = electricityRepo,
                cardRepository = cardRepo,
                cardBalanceStore = cardBalanceStore,
                roomCatalog = roomCatalog,
                gradSchedulePort = grad,
            )
        }

        /** 纯本科课表：第 5 周（2026-09-28..2026-10-04），每天一节课；10-05 起为第 6 周 */
        fun stubUndergradTimetable() {
            coEvery { scheduleRepo.currentSemester() } returns SEMESTER
            coEvery { scheduleRepo.hasCourseData(SEMESTER.id) } returns true
            coEvery { scheduleRepo.periods() } returns PERIODS
            every { scheduleRepo.resolveCurrentWeek(SEMESTER, any()) } answers {
                if (secondArg<LocalDate>() <= WEEK_END) 5 else 6
            }
            coEvery { scheduleRepo.sessionsOn(SEMESTER.id, any(), any()) } answers {
                listOf(sessionOn(secondArg()))
            }
        }
    }

    private companion object {
        val SEMESTER: Semester = Semester(
            id = 194,
            nameZh = "2026-2027-1",
            schoolYear = "2026-2027",
            startDate = LocalDate.of(2026, 9, 7),
            endDate = null,
            weekStartOnSunday = false,
            weekIndices = (1..18).toList(),
            isCurrent = true,
        )
        val WEEK_END: LocalDate = LocalDate.of(2026, 10, 4)

        val PERIODS: List<Period> = listOf(
            Period(indexNo = 1, nameZh = "第1节", startTime = 800, endTime = 845, dayPart = "MORNING", segmentIndex = 1),
            Period(indexNo = 2, nameZh = "第2节", startTime = 850, endTime = 940, dayPart = "MORNING", segmentIndex = 2),
            Period(indexNo = 5, nameZh = "第5节", startTime = 1400, endTime = 1445, dayPart = "AFTERNOON", segmentIndex = 5),
            Period(indexNo = 6, nameZh = "第6节", startTime = 1450, endTime = 1540, dayPart = "AFTERNOON", segmentIndex = 6),
        )

        fun sessionOn(date: LocalDate): Session = Session(
            id = "s-$date",
            semesterId = 194,
            source = "eas",
            courseCode = "EX-$date",
            courseName = "课程 $date",
            weekIndex = 5,
            weekday = date.dayOfWeek.value,
            startUnit = 5,
            endUnit = 6,
            date = date.toString(),
            startTime = "14:00",
            endTime = "15:40",
            teacherName = null,
            roomText = "示例楼 A-101",
            campusText = null,
            color = null,
        )
    }
}
