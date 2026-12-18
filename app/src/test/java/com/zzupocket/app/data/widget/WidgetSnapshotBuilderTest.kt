package com.zzupocket.app.data.widget

import com.zzupocket.app.data.widget.WidgetSnapshot.Domain
import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 快照构建器的超时/隔离测试（`runTest` 虚拟时间，不依赖 Room / Android）。
 *
 * 钉住路线图②的验收 1 的数据层一半：
 *  · 每个数据域独立 `withTimeoutOrNull(2.5s)`，一个域超时只缺失该域，其余域照常进入快照；
 *  · completeness 能区分全部成功 / 单域超时 / 部分缺失 / 全缺失；
 *  · 各域并行取数（只等一个超时窗口，不会累加）；
 *  · 老代码吞掉 CancellationException 时也不会把超时误判成成功。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetSnapshotBuilderTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val fixedInstant: Instant = LocalDate.of(2026, 9, 29).atTime(10, 0).atZone(zone).toInstant()
    private val fixedClock: Clock = Clock.fixed(fixedInstant, zone)
    private val fixedNow: Long = fixedInstant.toEpochMilli()
    private val today: LocalDate = LocalDate.of(2026, 9, 29)

    @Test
    fun `全部域成功时快照完整且字段齐全`() = runTest {
        val sources = FakeSources(today, fixedNow)
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertTrue(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertTrue(snapshot.completeness.missingDomains.isEmpty())
        assertEquals(5, snapshot.completeness.okCount)
        assertEquals(5, snapshot.currentWeek)
        assertEquals(today, snapshot.today)
        assertEquals(today.plusDays(1), snapshot.tomorrow)
        assertEquals(600, snapshot.nowMin)
        assertEquals(fixedNow, snapshot.fetchedAt)
        assertEquals(setOf("示例课程 A"), snapshot.todayCourses?.map { it.courseName }?.toSet())
        assertEquals(setOf("示例课程 B"), snapshot.tomorrowCourses?.map { it.courseName }?.toSet())
        assertEquals(1, snapshot.exams?.size)
        assertEquals("示例楼 A-101", snapshot.energy?.roomLabel)
        assertEquals(36.5, snapshot.balance?.yuan ?: 0.0, 0.0)
        assertTrue(snapshot.isScheduleAvailable)
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
        assertEquals(sources.prefs, snapshot.prefs)
    }

    @Test
    fun `电量域读库超时时只缺失电量域其余域仍进入快照`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.energyHandler = { _, _ ->
            delay(10_000)
            WidgetSnapshot.Energy(lightKwh = 1.0)
        }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.energy)
        assertEquals(setOf(Domain.ENERGY), snapshot.completeness.missingDomains)
        assertFalse(snapshot.completeness.isComplete)
        assertTrue(snapshot.completeness.isPartial)
        assertEquals(4, snapshot.completeness.okCount)
        assertNull(snapshot.energy)
        // 其余域照常进入快照，不因电量超时丢失
        assertNotNull(snapshot.todayCourses)
        assertNotNull(snapshot.tomorrowCourses)
        assertNotNull(snapshot.exams)
        assertEquals(36.5, snapshot.balance?.yuan ?: 0.0, 0.0)
        assertNotNull(snapshot.weekCoursesByDay)
        // 各域并行：总耗时只等于一个超时窗口（2.5s），不是串行累加
        assertEquals(WidgetSnapshotBuilder.DEFAULT_DOMAIN_TIMEOUT_MS, currentTime)
    }

    @Test
    fun `部分缺失时 completeness 逐域记录状态且其余域仍可用`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.examsHandler = { throw IllegalStateException("考试缓存损坏") }
        sources.energyHandler = { _, _ ->
            delay(10_000)
            WidgetSnapshot.Energy()
        }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(DomainStatus.FAILED, snapshot.completeness.exams)
        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertEquals(setOf(Domain.EXAMS, Domain.ENERGY), snapshot.completeness.missingDomains)
        assertEquals(3, snapshot.completeness.okCount)
        assertTrue(snapshot.completeness.isPartial)
        assertFalse(snapshot.completeness.isComplete)
        assertNull(snapshot.exams)
        assertNull(snapshot.energy)
        assertNotNull(snapshot.todayCourses)
        assertNotNull(snapshot.weekCoursesByDay)
        assertEquals(36.5, snapshot.balance?.yuan ?: 0.0, 0.0)
    }

    @Test
    fun `日课表域超时不影响周课表与电量校园卡域`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.scheduleHandler = { _, _ ->
            delay(10_000)
            sampleSchedule(today)
        }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.tomorrowCourses)
        assertNull(snapshot.currentWeek)
        assertFalse(snapshot.isScheduleAvailable)
        assertNotNull(snapshot.weekCoursesByDay)
        assertEquals(5, snapshot.weekCurrentWeek)
        assertNotNull(snapshot.energy)
        assertNotNull(snapshot.balance)
    }

    @Test
    fun `校园卡域抛异常时电量域仍可用且状态标记为失败`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.cardHandler = { throw IllegalStateException("流水表读取失败") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(DomainStatus.FAILED, snapshot.completeness.balance)
        assertEquals(setOf(Domain.BALANCE), snapshot.completeness.missingDomains)
        assertNull(snapshot.balance)
        assertEquals("示例楼 A-101", snapshot.energy?.roomLabel)
        assertEquals(100.0, snapshot.energy?.lightKwh ?: 0.0, 0.0)
        assertNotNull(snapshot.todayCourses)
    }

    @Test
    fun `所有域都失败时仍返回空快照而不抛异常`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.scheduleHandler = { _, _ -> throw IllegalStateException("日课表失败") }
        sources.examsHandler = { throw IllegalStateException("考试失败") }
        sources.weekHandler = { _, _ -> throw IllegalStateException("周课表失败") }
        sources.energyHandler = { _, _ -> throw IllegalStateException("电量失败") }
        sources.cardHandler = { _ -> throw IllegalStateException("校园卡失败") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(0, snapshot.completeness.okCount)
        assertEquals(5, snapshot.completeness.missingDomains.size)
        assertFalse(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.tomorrowCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.energy)
        assertNull(snapshot.balance)
        assertNull(snapshot.weekCoursesByDay)
        assertFalse(snapshot.isScheduleAvailable)
        assertEquals(fixedNow, snapshot.fetchedAt)
    }

    @Test
    @Suppress("SwallowedException") // 故意模拟老仓库代码 runCatching 吞掉取消异常
    fun `底层吞掉取消异常时仍判定为超时而不是半截数据`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.scheduleHandler = { _, _ ->
            try {
                delay(10_000)
            } catch (_: CancellationException) {
                // 模拟 TodayTimetable 里的 runCatching { ... }：取消被吞掉，继续返回"半截数据"
            }
            sampleSchedule(today)
        }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.schedule)
        assertNull(snapshot.todayCourses)
        assertFalse(snapshot.isScheduleAvailable)
        assertEquals(WidgetSnapshotBuilder.DEFAULT_DOMAIN_TIMEOUT_MS, currentTime)
    }

    @Test
    fun `偏好读取失败时回退默认偏好且不影响数据域`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.prefsHandler = { throw IllegalStateException("DataStore 损坏") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build()

        assertEquals(UiPrefs(), snapshot.prefs)
        assertTrue(snapshot.completeness.isComplete)
        assertNotNull(snapshot.todayCourses)
        assertNotNull(snapshot.energy)
    }

    // ── 按需取数（build(domains)）：未请求的域不调 source、不读库、不占超时 ──────────

    @Test
    fun `completeness边界_全部SKIPPED既非完整也非部分缺失_请求的域成败决定语义`() {
        val skipped3 = DomainStatus.SKIPPED
        // 全部 SKIPPED：没有请求任何域 → isComplete=false、isPartial=false、无缺失域
        val allSkipped = WidgetSnapshot.Completeness(
            schedule = skipped3,
            exams = skipped3,
            week = skipped3,
            energy = skipped3,
            balance = skipped3,
        )
        assertFalse(allSkipped.isComplete)
        assertFalse(allSkipped.isPartial)
        assertEquals(0, allSkipped.okCount)
        assertTrue(allSkipped.missingDomains.isEmpty())
        assertEquals(Domain.entries.toSet(), allSkipped.skippedDomains)

        // 只请求 energy+balance 且都成功：SKIPPED 不算缺失 → 对本次请求而言是完整的
        val partialOk = WidgetSnapshot.Completeness(
            schedule = skipped3,
            exams = skipped3,
            week = skipped3,
            energy = DomainStatus.OK,
            balance = DomainStatus.OK,
        )
        assertTrue(partialOk.isComplete)
        assertFalse(partialOk.isPartial)
        assertEquals(2, partialOk.okCount)
        assertTrue(partialOk.missingDomains.isEmpty())
        assertEquals(setOf(Domain.SCHEDULE, Domain.EXAMS, Domain.WEEK), partialOk.skippedDomains)

        // 请求的域一成一败：missing 只列失败域（不含 SKIPPED），isPartial=true
        val partialMissing = WidgetSnapshot.Completeness(
            schedule = skipped3,
            exams = skipped3,
            week = skipped3,
            energy = DomainStatus.OK,
            balance = DomainStatus.TIMEOUT,
        )
        assertFalse(partialMissing.isComplete)
        assertTrue(partialMissing.isPartial)
        assertEquals(setOf(Domain.BALANCE), partialMissing.missingDomains)
        assertEquals(setOf(Domain.SCHEDULE, Domain.EXAMS, Domain.WEEK), partialMissing.skippedDomains)

        // 请求的域全失败：既非完整也非 partial；missing 只列被请求且失败的域
        val requestedFailed = WidgetSnapshot.Completeness(
            schedule = skipped3,
            exams = skipped3,
            week = skipped3,
            energy = DomainStatus.FAILED,
            balance = DomainStatus.TIMEOUT,
        )
        assertFalse(requestedFailed.isComplete)
        assertFalse(requestedFailed.isPartial)
        assertEquals(setOf(Domain.ENERGY, Domain.BALANCE), requestedFailed.missingDomains)
        assertEquals(setOf(Domain.SCHEDULE, Domain.EXAMS, Domain.WEEK), requestedFailed.skippedDomains)
    }

    @Test
    fun `域选择映射_课表带考试_电量带校园卡_默认全部`() {
        assertEquals(
            setOf(Domain.SCHEDULE, Domain.EXAMS),
            widgetDomainsFor(needSchedule = true, needWeek = false, needEnergy = false),
        )
        assertEquals(
            setOf(Domain.WEEK),
            widgetDomainsFor(needSchedule = false, needWeek = true, needEnergy = false),
        )
        assertEquals(
            setOf(Domain.ENERGY, Domain.BALANCE),
            widgetDomainsFor(needSchedule = false, needWeek = false, needEnergy = true),
        )
        assertEquals(Domain.entries.toSet(), widgetDomainsFor())
        assertEquals(Domain.entries.toSet(), widgetDomainsFor(true, true, true))
        assertTrue(widgetDomainsFor(false, false, false).isEmpty())
    }

    @Test
    fun `只请求电量与校园卡域时课表考试周课表完全不调用且不占超时`() = runTest {
        val sources = FakeSources(today, fixedNow)
        // 未请求的域即使会卡住也不该被触发（一旦被调用就会多等 2.5s 或抛错）
        sources.scheduleHandler = { _, _ ->
            delay(10_000)
            sampleSchedule(today)
        }
        sources.weekHandler = { _, monday ->
            delay(10_000)
            sampleWeek(monday)
        }
        sources.examsHandler = { throw IllegalStateException("考试域不该被读取") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock)
            .build(widgetDomainsFor(needSchedule = false, needWeek = false, needEnergy = true))

        assertEquals(setOf("prefs", "energy", "card"), sources.calls.toSet())
        assertEquals(3, sources.calls.size)
        assertEquals(0L, currentTime)
        // 未请求的域：状态为 SKIPPED，值留空；既不算成功也不算缺失
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.exams)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.week)
        assertEquals(DomainStatus.OK, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertEquals(setOf(Domain.SCHEDULE, Domain.EXAMS, Domain.WEEK), snapshot.completeness.skippedDomains)
        assertTrue(snapshot.completeness.missingDomains.isEmpty())
        assertTrue(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertEquals(2, snapshot.completeness.okCount)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.tomorrowCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.weekCoursesByDay)
        assertFalse(snapshot.isScheduleAvailable)
        assertFalse(snapshot.isWeekAvailable)
        // 请求到的域照常进入快照
        assertEquals("示例楼 A-101", snapshot.energy?.roomLabel)
        assertEquals(36.5, snapshot.balance?.yuan ?: 0.0, 0.0)
        assertEquals(sources.prefs, snapshot.prefs) // 偏好不是数据域，仍然读取
    }

    @Test
    fun `只挂周课表时只读取周课表域`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.scheduleHandler = { _, _ -> throw IllegalStateException("日课表域不该被读取") }
        sources.examsHandler = { throw IllegalStateException("考试域不该被读取") }
        sources.energyHandler = { _, _ -> throw IllegalStateException("电量域不该被读取") }
        sources.cardHandler = { throw IllegalStateException("校园卡域不该被读取") }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock)
            .build(widgetDomainsFor(needSchedule = false, needWeek = true, needEnergy = false))

        assertEquals(setOf("prefs", "week"), sources.calls.toSet())
        assertEquals(2, sources.calls.size)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(
            setOf(Domain.SCHEDULE, Domain.EXAMS, Domain.ENERGY, Domain.BALANCE),
            snapshot.completeness.skippedDomains,
        )
        assertTrue(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertEquals(1, snapshot.completeness.okCount)
        assertTrue(snapshot.isWeekAvailable)
        assertFalse(snapshot.isScheduleAvailable)
        assertEquals((1..7).toSet(), snapshot.weekCoursesByDay?.keys)
        assertEquals(5, snapshot.weekCurrentWeek)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.energy)
        assertNull(snapshot.balance)
        assertEquals(0L, currentTime)
    }

    @Test
    fun `按需请求的域超时时只影响该域且只等一个超时窗口`() = runTest {
        val sources = FakeSources(today, fixedNow)
        sources.energyHandler = { _, _ ->
            delay(10_000)
            WidgetSnapshot.Energy(lightKwh = 1.0)
        }
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock)
            .build(widgetDomainsFor(needSchedule = false, needWeek = false, needEnergy = true))

        // 只有被请求的电量域超时：总耗时仍是一个 2.5s 窗口
        assertEquals(WidgetSnapshotBuilder.DEFAULT_DOMAIN_TIMEOUT_MS, currentTime)
        assertEquals(setOf("prefs", "energy", "card"), sources.calls.toSet())
        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertEquals(setOf(Domain.ENERGY), snapshot.completeness.missingDomains)
        assertEquals(setOf(Domain.SCHEDULE, Domain.EXAMS, Domain.WEEK), snapshot.completeness.skippedDomains)
        assertTrue(snapshot.completeness.isPartial)
        assertFalse(snapshot.completeness.isComplete)
        assertEquals(1, snapshot.completeness.okCount)
        assertNull(snapshot.energy)
        assertEquals(36.5, snapshot.balance?.yuan ?: 0.0, 0.0)
    }

    @Test
    fun `空域请求时只读偏好且全部域标记为跳过`() = runTest {
        val sources = FakeSources(today, fixedNow)
        val snapshot = WidgetSnapshotBuilder(sources, clock = fixedClock).build(emptySet())

        assertEquals(listOf("prefs"), sources.calls)
        assertEquals(0L, currentTime)
        assertEquals(Domain.entries.toSet(), snapshot.completeness.skippedDomains)
        assertEquals(0, snapshot.completeness.okCount)
        assertTrue(snapshot.completeness.missingDomains.isEmpty())
        assertFalse(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.weekCoursesByDay)
        assertNull(snapshot.energy)
        assertNull(snapshot.balance)
        assertEquals(sources.prefs, snapshot.prefs)
    }

    @Test
    fun `显式请求全部五域与默认构建结果完全等价`() = runTest {
        val defaultSources = FakeSources(today, fixedNow)
        val defaultSnapshot = WidgetSnapshotBuilder(defaultSources, clock = fixedClock).build()

        val explicitSources = FakeSources(today, fixedNow)
        val explicitSnapshot = WidgetSnapshotBuilder(explicitSources, clock = fixedClock)
            .build(widgetDomainsFor(needSchedule = true, needWeek = true, needEnergy = true))

        assertEquals(setOf("prefs", "schedule", "exams", "week", "energy", "card"), explicitSources.calls.toSet())
        assertEquals(6, explicitSources.calls.size)
        assertEquals(defaultSnapshot, explicitSnapshot)
        assertTrue(explicitSnapshot.completeness.isComplete)
        assertEquals(5, explicitSnapshot.completeness.okCount)
        assertTrue(explicitSnapshot.completeness.skippedDomains.isEmpty())
        assertTrue(explicitSnapshot.completeness.missingDomains.isEmpty())
    }

    // ── 假数据源 ──────────────────────────────────────────────────────────

    private class FakeSources(
        private val today: LocalDate,
        private val now: Long,
    ) : WidgetSnapshotSources {
        var prefs: UiPrefs = UiPrefs(widgetShowPlace = false, widgetRowMode = "compact")
        var prefsHandler: suspend () -> UiPrefs = { prefs }
        var scheduleHandler: suspend (LocalDate, LocalDate) -> WidgetSnapshotSources.ScheduleDay =
            { _, _ -> sampleSchedule(today) }
        var examsHandler: suspend () -> List<Exam> = { listOf(sampleExam(today)) }
        var weekHandler: suspend (LocalDate, LocalDate) -> WidgetSnapshotSources.Week =
            { _, monday -> sampleWeek(monday) }
        var energyHandler: suspend (Long, UiPrefs) -> WidgetSnapshot.Energy =
            { _, _ -> WidgetSnapshot.Energy(roomLabel = "示例楼 A-101", lightKwh = 100.0, acKwh = 50.0) }
        var cardHandler: suspend (Long) -> WidgetSnapshot.Card =
            { _ -> WidgetSnapshot.Card(yuan = 36.5, at = now, todaySpend = 3.2, weekSpend = 87.6, weekCount = 5) }
        val calls: MutableList<String> = mutableListOf()

        override suspend fun prefs(): UiPrefs {
            calls += "prefs"
            return prefsHandler()
        }

        override suspend fun schedule(today: LocalDate, tomorrow: LocalDate): WidgetSnapshotSources.ScheduleDay {
            calls += "schedule"
            return scheduleHandler(today, tomorrow)
        }

        override suspend fun exams(): List<Exam> {
            calls += "exams"
            return examsHandler()
        }

        override suspend fun week(today: LocalDate, monday: LocalDate): WidgetSnapshotSources.Week {
            calls += "week"
            return weekHandler(today, monday)
        }

        override suspend fun energy(nowMillis: Long, prefs: UiPrefs): WidgetSnapshot.Energy {
            calls += "energy"
            return energyHandler(nowMillis, prefs)
        }

        override suspend fun card(nowMillis: Long): WidgetSnapshot.Card {
            calls += "card"
            return cardHandler(nowMillis)
        }
    }

    private companion object {
        fun samplePeriods(): List<Period> = listOf(
            Period(indexNo = 1, nameZh = "第1节", startTime = 800, endTime = 845, dayPart = "MORNING", segmentIndex = 1),
            Period(indexNo = 2, nameZh = "第2节", startTime = 850, endTime = 940, dayPart = "MORNING", segmentIndex = 2),
        )

        fun sampleSession(id: String, date: LocalDate, name: String, startUnit: Int = 1, endUnit: Int = 2): Session =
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

        fun sampleSchedule(today: LocalDate): WidgetSnapshotSources.ScheduleDay = WidgetSnapshotSources.ScheduleDay(
            hasSchedule = true,
            currentWeek = 5,
            tomorrowWeek = 5,
            periods = samplePeriods(),
            todayCourses = listOf(sampleSession("t1", today, "示例课程 A")),
            tomorrowCourses = listOf(sampleSession("m1", today.plusDays(1), "示例课程 B")),
        )

        fun sampleExam(today: LocalDate): Exam = Exam(
            key = "exam-1",
            courseName = "示例课程 A",
            examType = "期末考试",
            date = today,
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0),
            place = "示例楼 A-101",
            seatNumber = null,
        )

        fun sampleWeek(monday: LocalDate): WidgetSnapshotSources.Week = WidgetSnapshotSources.Week(
            hasSchedule = true,
            currentWeek = 5,
            periods = samplePeriods(),
            coursesByDay = (1..7).associateWith { day ->
                listOf(sampleSession("w$day", monday.plusDays((day - 1).toLong()), "示例课程 A"))
            },
        )
    }
}
