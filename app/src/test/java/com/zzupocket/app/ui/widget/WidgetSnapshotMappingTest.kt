package com.zzupocket.app.ui.widget

import com.zzupocket.app.data.widget.WidgetSnapshot
import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.data.widget.WidgetSnapshotBuilder
import com.zzupocket.app.data.widget.WidgetSnapshotSources
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 快照 → 既有渲染计划输入的纯映射测试（不依赖 Android / Robolectric）。
 *
 * 覆盖路线图②验收 1 的渲染层一半：
 *  · 某个域超时缺失时，其余域仍进入渲染计划；缺失域在计划里显示「—」，不整卡失败；
 *  · 电量/校园卡任一域缺失时，另一侧照常出数；
 *  · 考试域超时不影响课程显示；课表域缺失时整块显示「—」而不是误报「无课程/假期中」；
 *  · 正常路径与既有 `WidgetBalance.build / WidgetSchedule` 口径完全一致，文案不变。
 */
class WidgetSnapshotMappingTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: Long = TODAY.atTime(22, 30).atZone(zone).toInstant().toEpochMilli()

    // ── 电量 / 校园卡：缺失域显示「—」、其余域照常 ─────────────────────────

    @Test
    fun `正常快照映射后计划与既有电量校园卡口径完全一致`() {
        val snapshot = Fixture().build()
        val expected = WidgetBalance.build(
            roomLabel = "示例楼 A-101",
            lightKwh = 152.82,
            acKwh = 80.21,
            lightAvgDaily = 5.2,
            acAvgDaily = 3.8,
            lightAt = now,
            acAt = now,
            cardYuan = 36.5,
            cardAt = now,
            cardTodaySpend = 3.2,
            cardWeekSpend = 87.6,
            cardWeekCount = 5,
            nowMillis = now,
        )
        assertEquals(expected, snapshot.toBalanceBundle().plan())
    }

    @Test
    fun `电量域缺失时校园卡仍显示_电量与提示为破折号`() {
        val fixture = Fixture()
        fixture.energy = null
        fixture.completeness = WidgetSnapshot.Completeness(energy = DomainStatus.TIMEOUT)
        val plan = fixture.build().toBalanceBundle().plan()

        // 左半（电量）：数值和小字都明确显示没读到
        assertEquals("—", plan.leftBlocks[0].value)
        assertEquals("—", plan.leftBlocks[0].hint)
        assertEquals("—", plan.leftBlocks[1].value)
        assertEquals("—", plan.leftBlocks[1].hint)
        assertFalse(plan.leftBlocks[0].alert)
        assertFalse(plan.leftBlocks[1].alert)
        // 右半（校园卡）：照常出数
        assertEquals("余额", plan.rightBlocks[0].label)
        assertEquals("36.50", plan.rightBlocks[0].value)
        assertEquals("今日 3.20", plan.rightBlocks[0].hint)
        assertEquals("87.60", plan.rightBlocks[1].value)
        assertEquals("5 笔", plan.rightBlocks[1].hint)
        // 不能因为电量没读到就把右上角误报成「没设置房间」
        assertEquals(WidgetBalance.updateLabel(now, now), plan.update)
        assertNotEquals("没设置房间", plan.update)
        assertEquals("宿舍电量", plan.leftTitle)
    }

    @Test
    fun `校园卡域缺失时电量仍显示_余额与本周为破折号`() {
        val fixture = Fixture()
        fixture.balance = null
        fixture.completeness = WidgetSnapshot.Completeness(balance = DomainStatus.TIMEOUT)
        val plan = fixture.build().toBalanceBundle().plan()

        // 左半（电量）：照常出数
        assertEquals("152.82", plan.leftBlocks[0].value)
        assertEquals("可用约 29 天", plan.leftBlocks[0].hint)
        assertEquals("80.21", plan.leftBlocks[1].value)
        assertEquals("可用约 21 天", plan.leftBlocks[1].hint)
        // 右半（校园卡）：数值和小字均为「—」
        assertEquals("—", plan.rightBlocks[0].value)
        assertEquals("—", plan.rightBlocks[0].hint)
        assertEquals("—", plan.rightBlocks[1].value)
        assertEquals("—", plan.rightBlocks[1].hint)
        assertEquals(WidgetBalance.updateLabel(now, now), plan.update)
    }

    @Test
    fun `两域都缺失时四个数字块均为破折号且不误报没设置房间`() {
        val fixture = Fixture()
        fixture.energy = null
        fixture.balance = null
        fixture.completeness = WidgetSnapshot.Completeness(
            energy = DomainStatus.TIMEOUT,
            balance = DomainStatus.TIMEOUT,
        )
        val plan = fixture.build().toBalanceBundle().plan()

        assertEquals(listOf("—", "—"), plan.leftBlocks.map { it.value })
        assertEquals(listOf("—", "—"), plan.leftBlocks.map { it.hint })
        assertEquals(listOf("—", "—"), plan.rightBlocks.map { it.value })
        assertEquals(listOf("—", "—"), plan.rightBlocks.map { it.hint })
        assertEquals("打开 App 更新", plan.update)
        assertNotEquals("没设置房间", plan.update)
    }

    @Test
    fun `两域都读到但本来没数据时保持原有文案口径`() {
        val fixture = Fixture()
        fixture.energy = WidgetSnapshot.Energy()
        fixture.balance = WidgetSnapshot.Card()
        val plan = fixture.build().toBalanceBundle().plan()

        assertEquals("没设置房间", plan.update)
        assertEquals("—", plan.leftBlocks[0].value)
        assertEquals("", plan.leftBlocks[0].hint)
        assertEquals("—", plan.leftBlocks[1].value)
        assertEquals("", plan.leftBlocks[1].hint)
        assertEquals("—", plan.rightBlocks[0].value)
        assertEquals("打开 App 更新", plan.rightBlocks[0].hint)
        assertEquals("—", plan.rightBlocks[1].value)
        assertEquals("未同步", plan.rightBlocks[1].hint)
    }

    @Test
    fun `电量域真实超时后其余域仍进入快照并画出_缺失域显示破折号`() = runTest {
        val clock = Clock.fixed(TODAY.atTime(7, 30).atZone(zone).toInstant(), zone)
        val snapshot = WidgetSnapshotBuilder(TimeoutSources(), clock = clock).build()

        assertEquals(DomainStatus.TIMEOUT, snapshot.completeness.energy)
        assertEquals(setOf(WidgetSnapshot.Domain.ENERGY), snapshot.completeness.missingDomains)
        assertFalse(snapshot.completeness.isComplete)

        // 组件计划：电量「—」，校园卡照常出数
        val balancePlan = snapshot.toBalanceBundle().plan()
        assertEquals("—", balancePlan.leftBlocks[0].value)
        assertEquals("—", balancePlan.leftBlocks[0].hint)
        assertEquals("—", balancePlan.leftBlocks[1].value)
        assertEquals("36.50", balancePlan.rightBlocks[0].value)
        assertEquals("今日 3.20", balancePlan.rightBlocks[0].hint)

        // 课表组件照常画出课程（不是整卡不刷新）
        val twoDay = snapshot.toScheduleBundle().twoDayPlan(maxRows = 2)
        assertFalse(twoDay.hasOverlay)
        assertEquals("示例课程 A", twoDay.today.rows.single().course.name)
        assertEquals("示例课程 B", twoDay.tomorrow.rows.single().course.name)
    }

    // ── 考试 / 课表：某域超时不影响其余部分 ───────────────────────────────

    @Test
    fun `考试域超时时课程仍画出且不并入考试`() {
        val fixture = Fixture()
        fixture.exams = null
        fixture.completeness = WidgetSnapshot.Completeness(exams = DomainStatus.TIMEOUT)
        val snapshot = fixture.build()
        val bundle = snapshot.toScheduleBundle()

        assertEquals(setOf(WidgetSnapshot.Domain.EXAMS), snapshot.completeness.missingDomains)
        assertFalse(bundle.unavailable)
        assertEquals(listOf("示例课程 A"), bundle.today.map { it.name })
        assertEquals(listOf("示例课程 B"), bundle.tomorrow.map { it.name })

        val twoDay = bundle.twoDayPlan(maxRows = 2)
        assertFalse(twoDay.hasOverlay)
        assertEquals("示例课程 A", twoDay.today.rows.single().course.name)
        assertEquals("示例楼 A-101", twoDay.today.rows.single().place)
        val next = bundle.nextClassPlan()
        assertTrue(next.hasCourse)
        assertEquals("示例课程 A", next.firstCourse?.name)
    }

    @Test
    fun `考试域成功时考试仍按既有规则并入今明课表`() {
        val fixture = Fixture()
        fixture.todayCourses = listOf(session("t5", TODAY, "示例课程 A", startUnit = 5, endUnit = 6))
        fixture.tomorrowCourses = listOf(session("m1", TOMORROW, "示例课程 B", startUnit = 1, endUnit = 2))
        fixture.exams = listOf(
            exam("e1", TODAY, "示例课程 A", startHour = 9),
            exam("e2", TOMORROW, "示例课程 B", startHour = 9),
        )
        val bundle = fixture.build().toScheduleBundle()

        // 今天：考试 9:00-11:00 与下午课不冲突 → 两者共存且按时间排序
        assertEquals(listOf("考·示例课程 A", "示例课程 A"), bundle.today.map { it.name })
        // 明天：考试与 8:00-9:40 的课重叠 → 只留考试
        assertEquals(listOf("考·示例课程 B"), bundle.tomorrow.map { it.name })
    }

    @Test
    fun `课表域超时时今明与周课表显示破折号_电量校园卡仍可用`() {
        val fixture = Fixture()
        fixture.todayCourses = null
        fixture.tomorrowCourses = null
        fixture.weekCoursesByDay = null
        fixture.hasSchedule = false
        fixture.weekHasSchedule = false
        fixture.completeness = WidgetSnapshot.Completeness(
            schedule = DomainStatus.TIMEOUT,
            week = DomainStatus.TIMEOUT,
        )
        val snapshot = fixture.build()

        val bundle = snapshot.toScheduleBundle()
        val twoDay = bundle.twoDayPlan(maxRows = 2)
        assertTrue(twoDay.hasOverlay)
        assertEquals("—", twoDay.overlayTitle)
        assertEquals(WIDGET_UNAVAILABLE_MESSAGE, twoDay.overlayMessage)
        assertTrue(twoDay.today.rows.isEmpty())
        assertTrue(twoDay.tomorrow.rows.isEmpty())
        val next = bundle.nextClassPlan()
        assertTrue(next.isStatus)
        assertEquals("—", next.statusTitle)
        assertFalse(next.hasCourse)
        // 不能误报成「假期中」「还没有课表数据」「无课程」
        assertNotEquals("假期中", twoDay.overlayTitle)
        assertNotEquals("还没有课表数据", twoDay.overlayTitle)

        val week = snapshot.toWeekBundle().weekPlan()
        assertTrue(week.hasOverlay)
        assertEquals("—", week.overlayTitle)
        assertEquals(WIDGET_UNAVAILABLE_MESSAGE, week.overlayMessage)
        assertTrue(week.columns.isEmpty())

        // 其余域（电量、校园卡）仍进入渲染计划
        val balancePlan = snapshot.toBalanceBundle().plan()
        assertEquals("152.82", balancePlan.leftBlocks[0].value)
        assertEquals("36.50", balancePlan.rightBlocks[0].value)
    }

    @Test
    fun `周课表域超时但日课表正常时周课表显示破折号而今日课表照常`() {
        val fixture = Fixture()
        fixture.weekCoursesByDay = null
        fixture.weekHasSchedule = false
        fixture.weekCurrentWeek = null
        fixture.completeness = WidgetSnapshot.Completeness(week = DomainStatus.TIMEOUT)
        val snapshot = fixture.build()

        assertTrue(snapshot.isScheduleAvailable)
        val schedule = snapshot.toScheduleBundle()
        assertEquals("示例课程 A", schedule.twoDayPlan(maxRows = 2).today.rows.single().course.name)

        val week = snapshot.toWeekBundle()
        assertTrue(week.unavailable)
        assertEquals("—", week.weekPlan().overlayTitle)
        assertTrue(week.weekPlan().columns.isEmpty())
    }

    // ── 原有真实状态与偏好冻结不被破坏 ─────────────────────────────────────

    @Test
    fun `假期与未同步仍沿用原本文案而不是破折号`() {
        val holiday = Fixture()
        holiday.todayCourses = emptyList()
        holiday.tomorrowCourses = emptyList()
        holiday.currentWeek = null
        holiday.weekCoursesByDay = (1..7).associateWith { emptyList() }
        holiday.weekCurrentWeek = null
        holiday.exams = emptyList()
        val holidaySnapshot = holiday.build()
        assertEquals("假期中", holidaySnapshot.toScheduleBundle().twoDayPlan(maxRows = 2).overlayTitle)
        assertTrue(holidaySnapshot.toScheduleBundle().nextClassPlan().isVacation)
        assertEquals("假期中", holidaySnapshot.toWeekBundle().weekPlan().overlayTitle)

        val notSynced = Fixture()
        notSynced.hasSchedule = false
        notSynced.todayCourses = emptyList()
        notSynced.tomorrowCourses = emptyList()
        notSynced.currentWeek = null
        notSynced.weekHasSchedule = false
        notSynced.weekCoursesByDay = (1..7).associateWith { emptyList() }
        notSynced.weekCurrentWeek = null
        notSynced.exams = emptyList()
        val notSyncedSnapshot = notSynced.build()
        assertEquals("还没有课表数据", notSyncedSnapshot.toScheduleBundle().twoDayPlan(maxRows = 2).overlayTitle)
        assertEquals("还没有课表数据", notSyncedSnapshot.toWeekBundle().weekPlan().overlayTitle)
    }

    @Test
    fun `界面偏好随快照冻结并作用于课程与周课表映射`() {
        val fixture = Fixture()
        fixture.prefs = UiPrefs(
            widgetTimeAsPeriod = true,
            widgetShowPlace = false,
            widgetWeekShowPlace = false,
            widgetWeekShowTime = false,
        )
        val snapshot = fixture.build()
        val row = snapshot.toScheduleBundle().twoDayPlan(maxRows = 2).today.rows.single()
        assertEquals("", row.place)
        assertEquals("第1-2节", row.timeRange)

        val weekCell = snapshot.toWeekBundle().weekPlan().columns[0].cells.first()!!
        assertEquals("", weekCell.place)
        assertEquals("", weekCell.timeRange)
        assertEquals("", weekCell.timeStart)
        // 隐藏只发生在显示层：原始地点数据仍保留在映射结果里
        val dayBundle = snapshot.toScheduleBundle()
        assertEquals("示例楼 A-101", dayBundle.today.single().place)
        assertEquals("示例楼 A-101", snapshot.toWeekBundle().coursesByDay.getValue(1).single().place)
    }

    // ── 快照夹具 ──────────────────────────────────────────────────────────

    private inner class Fixture {
        var currentWeek: Int? = 5
        var todayCourses: List<Session>? = listOf(session("t1", TODAY, "示例课程 A"))
        var tomorrowCourses: List<Session>? = listOf(session("m1", TOMORROW, "示例课程 B"))
        var exams: List<Exam>? = emptyList()
        var energy: WidgetSnapshot.Energy? = WidgetSnapshot.Energy(
            roomLabel = "示例楼 A-101",
            lightKwh = 152.82,
            acKwh = 80.21,
            lightAvgDaily = 5.2,
            acAvgDaily = 3.8,
            lightAt = now,
            acAt = now,
        )
        var balance: WidgetSnapshot.Card? = WidgetSnapshot.Card(
            yuan = 36.5,
            at = now,
            todaySpend = 3.2,
            weekSpend = 87.6,
            weekCount = 5,
        )
        var weekCoursesByDay: Map<Int, List<Session>>? = (1..7).associateWith { day ->
            listOf(session("w$day", TODAY.plusDays((day - 1).toLong()), "示例课程 A"))
        }
        var completeness: WidgetSnapshot.Completeness = WidgetSnapshot.Completeness()
        var prefs: UiPrefs = UiPrefs()
        var hasSchedule: Boolean = true
        var weekHasSchedule: Boolean = true
        var weekCurrentWeek: Int? = 5

        fun build(): WidgetSnapshot = WidgetSnapshot(
            currentWeek = currentWeek,
            todayCourses = todayCourses,
            tomorrowCourses = tomorrowCourses,
            exams = exams,
            balance = balance,
            energy = energy,
            fetchedAt = now,
            completeness = completeness,
            today = TODAY,
            tomorrow = TOMORROW,
            nowMin = 7 * 60 + 30,
            periods = PERIODS,
            hasSchedule = hasSchedule,
            tomorrowWeek = 5,
            weekCoursesByDay = weekCoursesByDay,
            weekHasSchedule = weekHasSchedule,
            weekCurrentWeek = weekCurrentWeek,
            weekPeriods = PERIODS,
            prefs = prefs,
        )
    }

    /** 端到端用：电量域读库卡住（10s），其余域正常；验证超时后快照/计划仍画出其余部分 */
    private inner class TimeoutSources : WidgetSnapshotSources {
        override suspend fun prefs(): UiPrefs = UiPrefs()

        override suspend fun schedule(today: LocalDate, tomorrow: LocalDate): WidgetSnapshotSources.ScheduleDay =
            WidgetSnapshotSources.ScheduleDay(
                hasSchedule = true,
                currentWeek = 5,
                tomorrowWeek = 5,
                periods = PERIODS,
                todayCourses = listOf(session("t1", TODAY, "示例课程 A")),
                tomorrowCourses = listOf(session("m1", TOMORROW, "示例课程 B")),
            )

        override suspend fun exams(): List<Exam> = emptyList()

        override suspend fun week(today: LocalDate, monday: LocalDate): WidgetSnapshotSources.Week =
            WidgetSnapshotSources.Week(
                hasSchedule = true,
                currentWeek = if (today == TODAY) 5 else null,
                periods = PERIODS,
                coursesByDay = (1..7).associateWith { day ->
                    listOf(session("w$day", monday.plusDays((day - 1).toLong()), "示例课程 A"))
                },
            )

        override suspend fun energy(nowMillis: Long, prefs: UiPrefs): WidgetSnapshot.Energy {
            delay(10_000)
            return WidgetSnapshot.Energy(
                roomLabel = prefs.lightRoomLabel ?: "示例楼 A-101",
                lightKwh = 152.82,
                lightAt = nowMillis,
            )
        }

        override suspend fun card(nowMillis: Long): WidgetSnapshot.Card = WidgetSnapshot.Card(
            yuan = 36.5,
            at = nowMillis,
            todaySpend = 3.2,
            weekSpend = 87.6,
            weekCount = 5,
        )
    }

    private companion object {
        val TODAY: LocalDate = LocalDate.of(2026, 9, 29)
        val TOMORROW: LocalDate = TODAY.plusDays(1)
        val PERIODS: List<Period> = listOf(
            period(1, 800, 845),
            period(2, 850, 940),
            period(3, 1000, 1045),
            period(4, 1050, 1140),
            period(5, 1400, 1445),
            period(6, 1450, 1540),
        )

        fun period(index: Int, start: Int, end: Int): Period = Period(
            indexNo = index,
            nameZh = "第${index}节",
            startTime = start,
            endTime = end,
            dayPart = "MORNING",
            segmentIndex = index,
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

        fun exam(key: String, date: LocalDate, name: String, startHour: Int): Exam = Exam(
            key = key,
            courseName = name,
            examType = "期末考试",
            date = date,
            startTime = LocalTime.of(startHour, 0),
            endTime = LocalTime.of(startHour + 2, 0),
            place = "示例楼 A-101",
            seatNumber = null,
        )
    }
}
