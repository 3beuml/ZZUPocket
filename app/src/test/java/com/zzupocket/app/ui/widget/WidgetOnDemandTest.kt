package com.zzupocket.app.ui.widget

import com.zzupocket.app.data.widget.WidgetSnapshot
import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.data.widget.WidgetSnapshotBuilder
import com.zzupocket.app.data.widget.WidgetSnapshotSources
import com.zzupocket.app.data.widget.widgetDomainsFor
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 小组件按需取数（路线图②收尾）：**挂载的组件 → 所需数据域 → 快照 → 渲染计划** 的纯 JVM 测试。
 *
 * 钉住：
 *  · 只有挂了「电量与校园卡」才读电量 + 校园卡；schedule / exams / week 的 source 完全不被调用，
 *    且电量校园卡渲染计划照常出数（未挂载的课表 provider 不会渲染）；
 *  · 只挂「周课表」只读 week；只挂「下一节 / 今日课表」只读 schedule + exams（考试照常并入今明课表）；
 *  · 全部挂载时五域都读，快照与不传 domains 的旧全量构建逐字段等价；
 *  · 未请求的域在 completeness 里是 SKIPPED（不算缺失也不算成功），请求的域超时仍只影响该域。
 */
class WidgetOnDemandTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 9, 29)
    private val fixedInstant = today.atTime(10, 0).atZone(zone).toInstant()
    private val clock: Clock = Clock.fixed(fixedInstant, zone)

    // ── 挂载组合 → 所需数据域 ──────────────────────────────────────────────

    @Test
    fun `挂载组合到所需数据域的映射_16种挂载组合表驱动`() {
        // 穷举四类组件「下一节 / 今日课表 / 周课表 / 电量校园卡」挂(T)或不挂(F)共 16 种组合，
        // 与 mask 位序一致：bit0=下一节、bit1=今日课表、bit2=周课表、bit3=电量校园卡。
        val table = listOf(
            WidgetSnapshotNeeds(), // 0000 什么都没挂
            WidgetSnapshotNeeds(schedule = true), // 0001 下一节
            WidgetSnapshotNeeds(schedule = true), // 0010 今日课表
            WidgetSnapshotNeeds(schedule = true), // 0011 下一节 + 今日课表
            WidgetSnapshotNeeds(week = true), // 0100 周课表
            WidgetSnapshotNeeds(schedule = true, week = true), // 0101 下一节 + 周课表
            WidgetSnapshotNeeds(schedule = true, week = true), // 0110 今日课表 + 周课表
            WidgetSnapshotNeeds(schedule = true, week = true), // 0111 下一节 + 今日课表 + 周课表
            WidgetSnapshotNeeds(energy = true), // 1000 电量校园卡
            WidgetSnapshotNeeds(schedule = true, energy = true), // 1001 下一节 + 电量校园卡
            WidgetSnapshotNeeds(schedule = true, energy = true), // 1010 今日课表 + 电量校园卡
            WidgetSnapshotNeeds(schedule = true, energy = true), // 1011 下一节 + 今日课表 + 电量校园卡
            WidgetSnapshotNeeds(week = true, energy = true), // 1100 周课表 + 电量校园卡
            WidgetSnapshotNeeds(schedule = true, week = true, energy = true), // 1101 下一节 + 周课表 + 电量校园卡
            WidgetSnapshotNeeds(schedule = true, week = true, energy = true), // 1110 今日课表 + 周课表 + 电量校园卡
            WidgetSnapshotNeeds(schedule = true, week = true, energy = true), // 1111 四类全挂
        )
        assertEquals(16, table.size)
        for (mask in 0 until 16) {
            val nextClass = mask and 1 != 0
            val todayClasses = mask and 2 != 0
            val weekClasses = mask and 4 != 0
            val energyCard = mask and 8 != 0
            val expected = table[mask]
            assertEquals("布尔入参 mask=$mask", expected, widgetSnapshotNeeds(nextClass, todayClasses, weekClasses, energyCard))
            // refreshNow 实际接线：provider 的 widget id 数组非空=已挂载，空数组=未挂载
            assertEquals(
                "id 数组入参 mask=$mask",
                expected,
                widgetSnapshotNeedsFor(
                    nextClassIds = if (nextClass) intArrayOf(101) else intArrayOf(),
                    todayClassesIds = if (todayClasses) intArrayOf(202) else intArrayOf(),
                    weekClassesIds = if (weekClasses) intArrayOf(303) else intArrayOf(),
                    energyCardIds = if (energyCard) intArrayOf(404) else intArrayOf(),
                ),
            )
            assertEquals("any mask=$mask", nextClass || todayClasses || weekClasses || energyCard, expected.any)
        }
        // 关键单挂场景显式钉住（不依赖表下标）
        assertEquals(WidgetSnapshotNeeds(schedule = true), widgetSnapshotNeeds(nextClassMounted = true))
        assertEquals(WidgetSnapshotNeeds(schedule = true), widgetSnapshotNeeds(todayClassesMounted = true))
        assertEquals(WidgetSnapshotNeeds(week = true), widgetSnapshotNeeds(weekClassesMounted = true))
        assertEquals(WidgetSnapshotNeeds(energy = true), widgetSnapshotNeeds(energyCardMounted = true))
        assertEquals(
            WidgetSnapshotNeeds(schedule = true, week = true, energy = true),
            widgetSnapshotNeedsFor(intArrayOf(1), intArrayOf(2), intArrayOf(3), intArrayOf(4)),
        )
        assertEquals(
            WidgetSnapshotNeeds(),
            widgetSnapshotNeedsFor(IntArray(0), IntArray(0), IntArray(0), IntArray(0)),
        )
        assertEquals(WidgetSnapshotNeeds(), widgetSnapshotNeeds())
        assertFalse(widgetSnapshotNeeds().any)
    }

    // ── 按需取数端到端（纯 JVM）：只挂某类组件时只读对应域 ─────────────────

    @Test
    fun `只挂电量组件时只读电量与校园卡域且渲染计划照常出数`() = runTest {
        val sources = CountingSources()
        val needs = widgetSnapshotNeeds(energyCardMounted = true)
        val snapshot = build(sources, needs)

        // schedule / exams / week 的 source 完全没被调用（一旦调用会记进 calls）
        assertEquals(setOf("prefs", "energy", "card"), sources.calls.toSet())
        assertEquals(3, sources.calls.size)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.exams)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.week)
        assertEquals(DomainStatus.OK, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertTrue(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertEquals(2, snapshot.completeness.okCount)
        assertTrue(snapshot.completeness.missingDomains.isEmpty())
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.weekCoursesByDay)

        // 电量与校园卡渲染计划照常出数
        val plan = snapshot.toBalanceBundle().plan()
        assertEquals("宿舍电量 · 示例楼 A-101", plan.leftTitle)
        assertEquals("152.82", plan.leftBlocks[0].value)
        assertEquals("80.21", plan.leftBlocks[1].value)
        assertEquals("36.50", plan.rightBlocks[0].value)
        assertEquals("今日 3.20", plan.rightBlocks[0].hint)
        assertEquals("87.60", plan.rightBlocks[1].value)
        assertEquals("5 笔", plan.rightBlocks[1].hint)
        // 未请求的课表域在快照里是 unavailable（不会误报「假期中 / 无课程」）；
        // 这些 provider 没挂载，refreshNow 不会渲染它们。
        assertTrue(snapshot.toScheduleBundle().unavailable)
        assertTrue(snapshot.toWeekBundle().unavailable)
    }

    @Test
    fun `只挂周课表组件时只读周课表域且周计划正常`() = runTest {
        val sources = CountingSources()
        val needs = widgetSnapshotNeeds(weekClassesMounted = true)
        val snapshot = build(sources, needs)

        assertEquals(setOf("prefs", "week"), sources.calls.toSet())
        assertEquals(2, sources.calls.size)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.schedule)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.exams)
        assertEquals(DomainStatus.OK, snapshot.completeness.week)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.energy)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.balance)
        assertTrue(snapshot.completeness.isComplete)
        assertFalse(snapshot.completeness.isPartial)
        assertEquals(1, snapshot.completeness.okCount)
        assertNull(snapshot.todayCourses)
        assertNull(snapshot.exams)
        assertNull(snapshot.energy)
        assertNull(snapshot.balance)

        val week = snapshot.toWeekBundle().weekPlan()
        assertFalse(week.hasOverlay)
        assertEquals("第 5 周", week.week)
        assertEquals(7, week.columns.size)
        assertTrue(week.columns.all { column -> column.cells.any { it != null } })
        assertTrue(snapshot.toScheduleBundle().unavailable)
    }

    @Test
    fun `只挂下一节组件时读日课表与考试域并照常并入考试`() = runTest {
        val sources = CountingSources()
        val needs = widgetSnapshotNeeds(nextClassMounted = true)
        val snapshot = build(sources, needs)

        assertEquals(setOf("prefs", "schedule", "exams"), sources.calls.toSet())
        assertEquals(3, sources.calls.size)
        assertEquals(DomainStatus.OK, snapshot.completeness.schedule)
        assertEquals(DomainStatus.OK, snapshot.completeness.exams)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.week)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.energy)
        assertEquals(DomainStatus.SKIPPED, snapshot.completeness.balance)
        assertTrue(snapshot.completeness.isComplete)
        assertEquals(2, snapshot.completeness.okCount)
        assertNull(snapshot.weekCoursesByDay)
        assertNull(snapshot.energy)
        assertNull(snapshot.balance)

        // 考试域确实被读到并并入今明课表：明天 9:00 的考试与 8:00-9:40 的课冲突 → 只留考试
        val bundle = snapshot.toScheduleBundle()
        assertFalse(bundle.unavailable)
        assertEquals(listOf("示例课程 A"), bundle.today.map { it.name })
        assertEquals(listOf("考·示例课程 B"), bundle.tomorrow.map { it.name })
        val twoDay = bundle.twoDayPlan(maxRows = 2)
        assertFalse(twoDay.hasOverlay)
        assertEquals("示例课程 A", twoDay.today.rows.single().course.name)
        assertEquals("考·示例课程 B", twoDay.tomorrow.rows.single().course.name)
        // 今天下午的课还没开始 → 「下一节」是今天的示例课程 A（不是明天的考试）
        assertEquals("示例课程 A", bundle.nextClassPlan().firstCourse?.name)
        assertTrue(snapshot.toWeekBundle().unavailable)
    }

    @Test
    fun `全部挂载时五域都读取且快照与旧全量构建逐字段等价`() = runTest {
        val sources = CountingSources()
        val needs = widgetSnapshotNeeds(
            nextClassMounted = true,
            todayClassesMounted = true,
            weekClassesMounted = true,
            energyCardMounted = true,
        )
        assertEquals(WidgetSnapshotNeeds(schedule = true, week = true, energy = true), needs)
        val snapshot = build(sources, needs)

        assertEquals(setOf("prefs", "schedule", "exams", "week", "energy", "card"), sources.calls.toSet())
        assertEquals(6, sources.calls.size)
        assertTrue(snapshot.completeness.isComplete)
        assertEquals(5, snapshot.completeness.okCount)
        assertTrue(snapshot.completeness.skippedDomains.isEmpty())
        assertTrue(snapshot.completeness.missingDomains.isEmpty())

        // 与不传 domains 的旧默认构建逐字段一致
        val legacySources = CountingSources()
        val legacy = WidgetSnapshotBuilder(legacySources, clock = clock).build()
        assertEquals(legacy, snapshot)
        assertEquals(setOf("prefs", "schedule", "exams", "week", "energy", "card"), legacySources.calls.toSet())

        // 三个渲染计划都正常
        val twoDay = snapshot.toScheduleBundle().twoDayPlan(maxRows = 2)
        assertEquals("示例课程 A", twoDay.today.rows.single().course.name)
        assertEquals("考·示例课程 B", twoDay.tomorrow.rows.single().course.name)
        assertFalse(snapshot.toWeekBundle().weekPlan().hasOverlay)
        assertEquals("152.82", snapshot.toBalanceBundle().plan().leftBlocks[0].value)
    }

    @Test
    fun `只挂电量组件且电量域超时时校园卡仍出数_课表域不被触发也不占超时`() = runTest {
        val sources = CountingSources(energyDelays = true)
        val needs = widgetSnapshotNeeds(energyCardMounted = true)
        val snapshot = build(sources, needs)

        assertEquals(setOf("prefs", "energy", "card"), sources.calls.toSet())
        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.energy)
        assertEquals(DomainStatus.OK, snapshot.completeness.balance)
        assertEquals(setOf(com.zzupocket.app.data.widget.WidgetSnapshot.Domain.ENERGY), snapshot.completeness.missingDomains)
        assertTrue(snapshot.completeness.isPartial)
        assertFalse(snapshot.completeness.isComplete)

        val plan = snapshot.toBalanceBundle().plan()
        assertEquals("—", plan.leftBlocks[0].value)
        assertEquals("—", plan.leftBlocks[1].value)
        assertEquals("36.50", plan.rightBlocks[0].value)
        assertEquals("今日 3.20", plan.rightBlocks[0].hint)
    }

    // ── 工具 ──────────────────────────────────────────────────────────────

    /** 与 `AppGraph.loadWidgetSnapshot` 相同的组合：ui 的布尔需求 → 数据域集合 → builder */
    private suspend fun build(sources: CountingSources, needs: WidgetSnapshotNeeds): WidgetSnapshot =
        WidgetSnapshotBuilder(sources, clock = clock).build(
            widgetDomainsFor(
                needSchedule = needs.schedule,
                needWeek = needs.week,
                needEnergy = needs.energy,
            ),
        )

    /** 纯协程计数的假数据源：每个域被调用一次就记进 [calls] */
    private inner class CountingSources(
        private val energyDelays: Boolean = false,
    ) : WidgetSnapshotSources {
        val calls: MutableList<String> = mutableListOf()

        override suspend fun prefs(): UiPrefs {
            calls += "prefs"
            return UiPrefs()
        }

        override suspend fun schedule(
            today: LocalDate,
            tomorrow: LocalDate,
        ): WidgetSnapshotSources.ScheduleDay {
            calls += "schedule"
            return WidgetSnapshotSources.ScheduleDay(
                hasSchedule = true,
                currentWeek = 5,
                tomorrowWeek = 5,
                periods = PERIODS,
                // 今天下午 14:00 的课：固定时钟 10:00 时仍是「接下来」的课（今明两列都能画出来）
                todayCourses = listOf(session("t1", today, "示例课程 A", startUnit = 5, endUnit = 6)),
                tomorrowCourses = listOf(session("m1", tomorrow, "示例课程 B")),
            )
        }

        override suspend fun exams(): List<Exam> {
            calls += "exams"
            return listOf(EXAM_TOMORROW)
        }

        override suspend fun week(today: LocalDate, monday: LocalDate): WidgetSnapshotSources.Week {
            calls += "week"
            return WidgetSnapshotSources.Week(
                hasSchedule = true,
                currentWeek = 5,
                periods = PERIODS,
                coursesByDay = (1..7).associateWith { day ->
                    listOf(session("w$day", monday.plusDays((day - 1).toLong()), "示例课程 A"))
                },
            )
        }

        override suspend fun energy(nowMillis: Long, prefs: UiPrefs): WidgetSnapshot.Energy {
            calls += "energy"
            if (energyDelays) kotlinx.coroutines.delay(10_000)
            return WidgetSnapshot.Energy(
                roomLabel = "示例楼 A-101",
                lightKwh = 152.82,
                acKwh = 80.21,
                lightAt = nowMillis,
                acAt = nowMillis,
            )
        }

        override suspend fun card(nowMillis: Long): WidgetSnapshot.Card {
            calls += "card"
            return WidgetSnapshot.Card(
                yuan = 36.5,
                at = nowMillis,
                todaySpend = 3.2,
                weekSpend = 87.6,
                weekCount = 5,
            )
        }
    }

    private companion object {
        val PERIODS: List<Period> = listOf(
            Period(indexNo = 1, nameZh = "第1节", startTime = 800, endTime = 845, dayPart = "MORNING", segmentIndex = 1),
            Period(indexNo = 2, nameZh = "第2节", startTime = 850, endTime = 940, dayPart = "MORNING", segmentIndex = 2),
            Period(indexNo = 5, nameZh = "第5节", startTime = 1400, endTime = 1445, dayPart = "AFTERNOON", segmentIndex = 5),
            Period(indexNo = 6, nameZh = "第6节", startTime = 1450, endTime = 1540, dayPart = "AFTERNOON", segmentIndex = 6),
        )

        fun session(
            id: String,
            date: LocalDate,
            name: String,
            startUnit: Int = 1,
            endUnit: Int = 2,
        ): Session = Session(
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

        val EXAM_TOMORROW: Exam = Exam(
            key = "exam-1",
            courseName = "示例课程 B",
            examType = "期末考试",
            date = LocalDate.of(2026, 9, 30),
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0),
            place = "示例楼 A-101",
            seatNumber = null,
        )
    }
}
