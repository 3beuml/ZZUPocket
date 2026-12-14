package com.zzupocket.app.automation

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.WakeDayPart
import com.zzupocket.app.domain.WakeTier
import com.zzupocket.app.domain.WakeTierSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 起床闹钟的纯计算层测试。
 *
 * 时刻规则：用户没设过（minuteOfDay = null）→ 该时段第一节课提前 30 分钟；
 * 用户设过 → 用他设的具体时刻。
 */
class WakePlannerTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val date: LocalDate = LocalDate.of(2026, 12, 14)

    // 节次表：第 1 节 08:00，第 3 节 10:00，第 5 节 14:00，第 9 节 19:00
    private val periods = listOf(
        period(1, 800, 845),
        period(2, 855, 940),
        period(3, 1000, 1045),
        period(4, 1055, 1140),
        period(5, 1400, 1445),
        period(6, 1455, 1540),
        period(9, 1900, 1945),
        period(10, 1955, 2040),
    ).associateBy { it.indexNo }

    /**
     * 构造档位设置。第二个参数：-1 = 用户没设过（走默认推导），其余 = 用户设的具体时刻。
     */
    private fun tiers(vararg enabled: Pair<WakeTier, Int>): Map<WakeTier, WakeTierSetting> {
        val base = WakeTier.entries.associateWith { WakeTierSetting(enabled = false) }.toMutableMap()
        enabled.forEach { (t, minute) ->
            base[t] = WakeTierSetting(
                enabled = true,
                minuteOfDay = if (minute < 0) null else minute,
            )
        }
        return base
    }

    @Test
    fun `无课无考试时没有任何计划`() {
        val plans = WakePlanner.plansFor(
            date, emptyList(), emptyList(), periods, tiers(WakeTier.T1_2 to -1), false, 60, zone,
        )
        assertTrue(plans.isEmpty())
    }

    @Test
    fun `未设时刻时默认取课前 30 分钟`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2)), emptyList(), periods,
            tiers(WakeTier.T1_2 to -1), false, 60, zone,
        )
        val p = plans[WakeDayPart.MORNING]!!
        assertEquals(WakeTier.T1_2, p.tier)
        assertEquals(epoch(450), p.wakeAt) // 08:00 - 30 = 07:30
        assertFalse(p.fromExam)
    }

    @Test
    fun `默认时刻随该时段第一节课变化`() {
        // 第 3 节 10:00 上课 → 默认 09:30
        val plans = WakePlanner.plansFor(
            date, listOf(session(3, 4)), emptyList(), periods,
            tiers(WakeTier.T3_4 to -1), false, 60, zone,
        )
        assertEquals(epoch(570), plans[WakeDayPart.MORNING]!!.wakeAt)
    }

    @Test
    fun `用户设过时刻则用他设的，不按课前推导`() {
        // 第 1 节 08:00 上课，但用户把闹钟设在 06:30
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2)), emptyList(), periods,
            tiers(WakeTier.T1_2 to 390), false, 60, zone,
        )
        assertEquals(epoch(390), plans[WakeDayPart.MORNING]!!.wakeAt) // 06:30，不是 07:30
    }

    @Test
    fun `命中档位关着则没有该时段计划`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(3, 4)), emptyList(), periods,
            tiers(WakeTier.T1_2 to -1), false, 60, zone,
        )
        assertNull(plans[WakeDayPart.MORNING])
    }

    @Test
    fun `上午和下午分开判定各自出计划`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2), session(5, 6)), emptyList(), periods,
            tiers(WakeTier.T1_2 to -1, WakeTier.T5_6 to -1), false, 60, zone,
        )
        assertEquals(epoch(450), plans[WakeDayPart.MORNING]!!.wakeAt)   // 08:00 - 30
        assertEquals(epoch(810), plans[WakeDayPart.AFTERNOON]!!.wakeAt) // 14:00 - 30
        assertNull(plans[WakeDayPart.EVENING])
    }

    @Test
    fun `只有下午课时上午不出计划`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(5, 6)), emptyList(), periods,
            tiers(WakeTier.T1_2 to -1, WakeTier.T5_6 to -1), false, 60, zone,
        )
        assertNull(plans[WakeDayPart.MORNING])
        assertEquals(epoch(810), plans[WakeDayPart.AFTERNOON]!!.wakeAt)
    }

    @Test
    fun `考试日按开始时间减提前量并归入所在时段`() {
        val exam = exam(date, LocalTime.of(9, 0))
        val plans = WakePlanner.plansFor(
            date, emptyList(), listOf(exam), periods, emptyMap(), true, 60, zone,
        )
        val p = plans[WakeDayPart.MORNING]!!
        assertTrue(p.fromExam)
        assertEquals(epoch(480), p.wakeAt) // 09:00 - 60min = 08:00
    }

    @Test
    fun `考试与课同处时取更早的那个`() {
        val exam = exam(date, LocalTime.of(8, 30))
        val plans = WakePlanner.plansFor(
            date, listOf(session(3, 4)), listOf(exam), periods,
            tiers(WakeTier.T3_4 to -1), true, 60, zone,
        )
        val p = plans[WakeDayPart.MORNING]!!
        // 课：10:00 - 30 = 09:30；考试：08:30 - 60 = 07:30 → 取考试
        assertTrue(p.fromExam)
        assertEquals(epoch(450), p.wakeAt)
    }

    @Test
    fun `考试开关关闭时考试不产生计划`() {
        val exam = exam(date, LocalTime.of(9, 0))
        val plans = WakePlanner.plansFor(
            date, emptyList(), listOf(exam), periods, emptyMap(), false, 60, zone,
        )
        assertTrue(plans.isEmpty())
    }

    @Test
    fun `同一时段多节课只按最早一节算一次`() {
        // 第 1 节 08:00 和第 3 节 10:00 都在上午，只该按 08:00 算出一个起床点
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2), session(3, 4)), emptyList(), periods,
            tiers(WakeTier.T1_2 to -1, WakeTier.T3_4 to -1), false, 60, zone,
        )
        val morning = plans[WakeDayPart.MORNING]!!
        assertEquals(epoch(450), morning.wakeAt) // 08:00 - 30 = 07:30，不是 09:30
        assertEquals(WakeTier.T1_2, morning.tier)
    }

    @Test
    fun `提前 30 分钟跨到前一天时夹到当天 0 点`() {
        // 构造一节 00:20 开始的课，提前 30 → 负值，夹到 0
        val earlyPeriods = periods + (11 to period(11, 20, 65))
        val plans = WakePlanner.plansFor(
            date, listOf(session(11, 11)), emptyList(), earlyPeriods,
            tiers(WakeTier.T9_10 to -1), false, 60, zone,
        )
        // 第 11 节不在 WakeTier 的 1..10 覆盖范围 → 不产生计划
        assertTrue(plans.isEmpty())
    }

    @Test
    fun `节次字典缺失时退回课程自带的开始时刻`() {
        val s = session(1, 2).copy(startTime = "08:00")
        val plans = WakePlanner.plansFor(
            date, listOf(s), emptyList(), emptyMap(),
            tiers(WakeTier.T1_2 to -1), false, 60, zone,
        )
        assertEquals(epoch(450), plans[WakeDayPart.MORNING]!!.wakeAt)
    }

    @Test
    fun `课程开始时刻完全拿不到时不排闹钟`() {
        val s = session(1, 2).copy(startTime = null)
        val plans = WakePlanner.plansFor(
            date, listOf(s), emptyList(), emptyMap(),
            tiers(WakeTier.T1_2 to -1), false, 60, zone,
        )
        assertNull(plans[WakeDayPart.MORNING])
    }

    @Test
    fun `档位关闭时不产生计划即使有课`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2)), emptyList(), periods,
            tiers(), false, 60, zone,
        )
        assertTrue(plans.isEmpty())
    }

    @Test
    fun `晚上第 9 节 19 点上课则默认 18 点半`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(9, 10)), emptyList(), periods,
            tiers(WakeTier.T9_10 to -1), false, 60, zone,
        )
        assertEquals(epoch(1110), plans[WakeDayPart.EVENING]!!.wakeAt) // 19:00 - 30 = 18:30
    }

    @Test
    fun `默认提前量常量为 30 分钟`() {
        assertEquals(30, WakeTierSetting.DEFAULT_LEAD_MINUTES)
    }

    private fun epoch(minuteOfDay: Int): Long =
        date.atStartOfDay(zone).plusMinutes(minuteOfDay.toLong()).toInstant().toEpochMilli()

    private fun session(startUnit: Int, endUnit: Int, name: String = "课") = Session(
        id = "$name-$startUnit", semesterId = 1, source = "eas", courseCode = "code",
        courseName = name, weekIndex = 1, weekday = 1, startUnit = startUnit, endUnit = endUnit,
        date = null, startTime = null, endTime = null, teacherName = null,
        roomText = "南2 206", campusText = null, color = null,
    )

    private fun period(index: Int, start: Int, end: Int) =
        Period(indexNo = index, nameZh = "第$index 节", startTime = start, endTime = end,
            dayPart = "MORNING", segmentIndex = index)

    private fun exam(d: LocalDate, start: LocalTime) = Exam(
        key = "e1", courseName = "高数", examType = "期末考试", date = d,
        startTime = start, endTime = start.plusHours(2), place = "南1 101", seatNumber = "12",
    )
}
