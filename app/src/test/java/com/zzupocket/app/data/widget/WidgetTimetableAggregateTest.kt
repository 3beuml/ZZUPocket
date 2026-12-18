package com.zzupocket.app.data.widget

import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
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
 * 合并课表聚合读取（[WidgetTimetableAggregator]）在 builder 里的分支与失败隔离测试。
 *
 * 用实现聚合接口的 fake source（纯虚拟时间）钉住：
 *  · 同时请求日课表 + 周课表 → **只调用一次** `timetable()`，不调用单独的 `schedule()` / `week()`；
 *  · 只请求其中一个域 → 即使 source 支持聚合也不走聚合，仍只读该域；
 *  · 聚合超时/抛异常 → **回退**到独立读取：单域超时/失败不拖累另一域（失败路径多等一个聚合超时窗口）；
 *  · 聚合与独立读取都失败 → 两个课表域一起 FAILED，其余域照常进入快照；
 *  · 未实现聚合接口的 source 仍走独立读取（`WidgetSnapshotBuilderTest` / `WidgetSnapshotMappingTest` 已覆盖）。
 */
class WidgetTimetableAggregateTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 9, 29)
    private val fixedInstant = today.atTime(10, 0).atZone(zone).toInstant()
    private val clock: Clock = Clock.fixed(fixedInstant, zone)

    @Test
    fun `同时请求日课表与周课表且source支持聚合时只调用一次timetable`() = runTest {
        val sources = AggregatingSources(today)
        val snapshot = WidgetSnapshotBuilder(sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = true, needEnergy = false))

        assertEquals(setOf("prefs", "timetable", "exams"), sources.calls.toSet())
        assertEquals(3, sources.calls.size)
        assertFalse("schedule() 不该被单独调用", "schedule" in sources.calls)
        assertFalse("week() 不该被单独调用", "week" in sources.calls)
        assertTrue(sources.scheduleCalls.isEmpty())
        assertTrue(sources.weekCalls.isEmpty())

        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.energy)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.balance)
        assertTrue(snapshot.completeness.isComplete)
        assertEquals(3, snapshot.completeness.okCount)

        // 两个课表域都来自同一次 timetable() 的结果
        assertEquals(sources.timetableCalls, listOf(Triple(today, today.plusDays(1), today.minusDays(1))))
        assertEquals(5, snapshot.currentWeek)
        assertEquals(5, snapshot.tomorrowWeek)
        assertEquals(5, snapshot.weekCurrentWeek)
        assertEquals(listOf("示例课程 A"), snapshot.todayCourses?.map { it.courseName })
        assertEquals(listOf("示例课程 B"), snapshot.tomorrowCourses?.map { it.courseName })
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
        assertTrue(snapshot.isScheduleAvailable)
        assertTrue(snapshot.isWeekAvailable)
    }

    @Test
    fun `只请求日课表时即使source支持聚合也不走聚合`() = runTest {
        val sources = AggregatingSources(today)
        val snapshot = WidgetSnapshotBuilder(sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = false, needEnergy = false))

        assertEquals(setOf("prefs", "schedule", "exams"), sources.calls.toSet())
        assertEquals(3, sources.calls.size)
        assertTrue(sources.timetableCalls.isEmpty())
        assertTrue(sources.weekCalls.isEmpty())
        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.week)
        assertNull(snapshot.weekCoursesByDay)
        assertNotNull(snapshot.todayCourses)
        assertEquals("示例课程 A", snapshot.todayCourses?.single()?.courseName)
    }

    @Test
    fun `只请求周课表时即使source支持聚合也不走聚合`() = runTest {
        val sources = AggregatingSources(today)
        val snapshot = WidgetSnapshotBuilder(sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = false, needWeek = true, needEnergy = false))

        assertEquals(setOf("prefs", "week"), sources.calls.toSet())
        assertEquals(2, sources.calls.size)
        assertTrue(sources.timetableCalls.isEmpty())
        assertTrue(sources.scheduleCalls.isEmpty())
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertNull(snapshot.todayCourses)
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
    }

    @Test
    fun `聚合超时后回退独立读取_单域超时不拖累另一域`() = runTest {
        val sources = AggregatingSources(today)
        sources.timetableHandler = { _, _, _ ->
            delay(10_000)
            sampleTimetable(today)
        }
        // 回退路径：日课表即时返回，周课表卡住 10s
        sources.weekHandler = { _, _ ->
            delay(10_000)
            sampleWeek(today.minusDays(1))
        }
        val snapshot = WidgetSnapshotBuilder(sources, clock = clock).build()

        // 聚合窗口 2.5s 超时 → 回退：日课表即时成功，周课表再等一个 2.5s 窗口后 TIMEOUT
        assertEquals(WidgetSnapshotBuilder.DEFAULT_DOMAIN_TIMEOUT_MS * 2, currentTime)
        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.week)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertEquals(setOf(WidgetSnapshot.Domain.WEEK), snapshot.completeness.missingDomains)
        assertTrue(snapshot.completeness.isPartial)
        assertFalse(snapshot.completeness.isComplete)
        assertEquals(4, snapshot.completeness.okCount)
        // 日课表不因周课表超时而丢失；周课表域留空
        assertTrue(snapshot.isScheduleAvailable)
        assertFalse(snapshot.isWeekAvailable)
        assertNotNull(snapshot.todayCourses)
        assertEquals("示例课程 A", snapshot.todayCourses?.single()?.courseName)
        assertNull(snapshot.weekCoursesByDay)
        assertNotNull(snapshot.exams)
        assertNotNull(snapshot.energy)
        assertNotNull(snapshot.balance)
        // 先试聚合一次，再回退到独立 schedule()/week() 各一次（未再次聚合）
        assertEquals(1, sources.calls.count { it == "timetable" })
        assertEquals(1, sources.scheduleCalls.size)
        assertEquals(1, sources.weekCalls.size)
    }

    @Test
    fun `聚合失败但独立读取成功时回退后仍返回完整两域快照`() = runTest {
        val sources = AggregatingSources(today)
        sources.timetableHandler = { _, _, _ -> throw IllegalStateException("聚合读取失败") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = clock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = true, needEnergy = false))

        assertEquals(setOf("prefs", "timetable", "schedule", "week", "exams"), sources.calls.toSet())
        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertTrue(snapshot.completeness.isComplete)
        assertNotNull(snapshot.todayCourses)
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
        assertEquals(1, sources.scheduleCalls.size)
        assertEquals(1, sources.weekCalls.size)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `聚合与独立读取都失败时两个课表域一起FAILED_其余域照常`() = runTest {
        val sources = AggregatingSources(today)
        sources.timetableHandler = { _, _, _ -> throw IllegalStateException("聚合读取失败") }
        sources.scheduleHandler = { _, _ -> throw IllegalStateException("日课表失败") }
        sources.weekHandler = { _, _ -> throw IllegalStateException("周课表失败") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = clock).build()

        assertEquals(DomainStatus.FAILED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.FAILED, snapshot.completeness.week)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertEquals(setOf(WidgetSnapshot.Domain.SCHEDULE, WidgetSnapshot.Domain.WEEK), snapshot.completeness.missingDomains)
        assertTrue(snapshot.completeness.isPartial)
        assertFalse(snapshot.completeness.isComplete)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.weekCoursesByDay)
        assertNotNull(snapshot.energy)
        assertNotNull(snapshot.balance)
        assertEquals(setOf("prefs", "timetable", "schedule", "week", "exams", "energy", "card"), sources.calls.toSet())
    }

    // ── 假数据源：实现聚合接口 ─────────────────────────────────────────────

    private class AggregatingSources(
        private val today: LocalDate,
    ) : WidgetSnapshotSources, WidgetTimetableAggregator {
        val calls: MutableList<String> = mutableListOf()
        val scheduleCalls: MutableList<Pair<LocalDate, LocalDate>> = mutableListOf()
        val weekCalls: MutableList<Pair<LocalDate, LocalDate>> = mutableListOf()
        val timetableCalls: MutableList<Triple<LocalDate, LocalDate, LocalDate>> = mutableListOf()

        var prefs: UiPrefs = UiPrefs(widgetShowPlace = false, widgetRowMode = "compact")
        var scheduleHandler: suspend (LocalDate, LocalDate) -> WidgetSnapshotSources.ScheduleDay =
            { t, _ -> sampleSchedule(t) }
        var weekHandler: suspend (LocalDate, LocalDate) -> WidgetSnapshotSources.Week =
            { _, monday -> sampleWeek(monday) }
        var timetableHandler: suspend (LocalDate, LocalDate, LocalDate) -> WidgetSnapshotSources.Timetable =
            { t, _, monday -> sampleTimetable(t, monday) }

        override suspend fun prefs(): UiPrefs {
            calls += "prefs"
            return prefs
        }

        override suspend fun schedule(today: LocalDate, tomorrow: LocalDate): WidgetSnapshotSources.ScheduleDay {
            calls += "schedule"
            scheduleCalls += today to tomorrow
            return scheduleHandler(today, tomorrow)
        }

        override suspend fun exams(): List<Exam> {
            calls += "exams"
            return emptyList()
        }

        override suspend fun week(today: LocalDate, monday: LocalDate): WidgetSnapshotSources.Week {
            calls += "week"
            weekCalls += today to monday
            return weekHandler(today, monday)
        }

        override suspend fun energy(nowMillis: Long, prefs: UiPrefs): WidgetSnapshot.Energy {
            calls += "energy"
            return WidgetSnapshot.Energy(roomLabel = "示例楼 A-101", lightKwh = 100.0, acKwh = 50.0)
        }

        override suspend fun card(nowMillis: Long): WidgetSnapshot.Card {
            calls += "card"
            return WidgetSnapshot.Card(yuan = 36.5, at = nowMillis, todaySpend = 3.2, weekSpend = 87.6, weekCount = 5)
        }

        override suspend fun timetable(
            today: LocalDate,
            tomorrow: LocalDate,
            monday: LocalDate,
        ): WidgetSnapshotSources.Timetable {
            calls += "timetable"
            timetableCalls += Triple(today, tomorrow, monday)
            return timetableHandler(today, tomorrow, monday)
        }
    }

    private companion object {
        val PERIODS: List<Period> = listOf(
            Period(indexNo = 1, nameZh = "第1节", startTime = 800, endTime = 845, dayPart = "MORNING", segmentIndex = 1),
            Period(indexNo = 2, nameZh = "第2节", startTime = 850, endTime = 940, dayPart = "MORNING", segmentIndex = 2),
        )

        fun session(id: String, date: LocalDate, name: String, startUnit: Int = 1, endUnit: Int = 2): Session =
            Session(
                id = id,
                semesterId = 1,
                source = "eas",
                courseCode = "EX-$id",
                courseName = name,
                weekIndex = 5,
                weekday = date.dayOfWeek.value,
                startUnit = startUnit,
                endUnit = endUnit,
                date = date.toString(),
                startTime = "08:00",
                endTime = "09:40",
                teacherName = null,
                roomText = "示例楼 A-101",
                campusText = null,
                color = null,
            )

        fun sampleDay(today: LocalDate): WidgetSnapshotSources.ScheduleDay = WidgetSnapshotSources.ScheduleDay(
            hasSchedule = true,
            currentWeek = 5,
            tomorrowWeek = 5,
            periods = PERIODS,
            todayCourses = listOf(session("t1", today, "示例课程 A")),
            tomorrowCourses = listOf(session("m1", today.plusDays(1), "示例课程 B")),
        )

        fun sampleWeek(monday: LocalDate): WidgetSnapshotSources.Week = WidgetSnapshotSources.Week(
            hasSchedule = true,
            currentWeek = 5,
            periods = PERIODS,
            coursesByDay = (1..7).associateWith { day ->
                listOf(session("w$day", monday.plusDays((day - 1).toLong()), "示例课程 A"))
            },
        )

        /** 日/周两域由同一次 aggregate 读取组装；今日=周二（9.29），周一=9.28 */
        fun sampleTimetable(today: LocalDate, monday: LocalDate = today.minusDays(1)): WidgetSnapshotSources.Timetable =
            WidgetSnapshotSources.Timetable(
                day = sampleDay(today),
                week = sampleWeek(monday),
            )

        fun sampleSchedule(today: LocalDate): WidgetSnapshotSources.ScheduleDay = sampleDay(today)
    }
}
