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

class WakePlannerTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val date: LocalDate = LocalDate.of(2026, 12, 14)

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

    private fun tiers(vararg enabled: Pair<WakeTier, Int>): Map<WakeTier, WakeTierSetting> {
        val base = WakeTier.entries.associateWith { WakeTierSetting(false, 0) }.toMutableMap()
        enabled.forEach { (t, m) -> base[t] = WakeTierSetting(true, m) }
        return base
    }

    @Test
    fun `无课无考试时没有任何计划`() {
        val plans = WakePlanner.plansFor(
            date, emptyList(), emptyList(), periods, tiers(WakeTier.T1_2 to 390), false, 60, zone,
        )
        assertTrue(plans.isEmpty())
    }

    @Test
    fun `上午最早课在1-2节命中T1_2`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2)), emptyList(), periods, tiers(WakeTier.T1_2 to 390), false, 60, zone,
        )
        val p = plans[WakeDayPart.MORNING]!!
        assertEquals(WakeTier.T1_2, p.tier)
        assertEquals(epoch(390), p.wakeAt)
        assertFalse(p.fromExam)
    }

    @Test
    fun `上午最早课在3-4节命中T3_4`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(3, 4)), emptyList(), periods,
            tiers(WakeTier.T1_2 to 390, WakeTier.T3_4 to 540), false, 60, zone,
        )
        val p = plans[WakeDayPart.MORNING]!!
        assertEquals(WakeTier.T3_4, p.tier)
        assertEquals(epoch(540), p.wakeAt)
    }

    @Test
    fun `命中档位关着则没有该时段计划`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(3, 4)), emptyList(), periods,
            tiers(WakeTier.T1_2 to 390), false, 60, zone,
        )
        assertNull(plans[WakeDayPart.MORNING])
    }

    @Test
    fun `上午和下午分开判定各自出计划`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(1, 2), session(5, 6)), emptyList(), periods,
            tiers(WakeTier.T1_2 to 390, WakeTier.T5_6 to 780), false, 60, zone,
        )
        assertEquals(epoch(390), plans[WakeDayPart.MORNING]!!.wakeAt)
        assertEquals(epoch(780), plans[WakeDayPart.AFTERNOON]!!.wakeAt)
        assertNull(plans[WakeDayPart.EVENING])
    }

    @Test
    fun `只有下午课时上午不出计划`() {
        val plans = WakePlanner.plansFor(
            date, listOf(session(5, 6)), emptyList(), periods,
            tiers(WakeTier.T1_2 to 390, WakeTier.T5_6 to 780), false, 60, zone,
        )
        assertNull(plans[WakeDayPart.MORNING])
        assertEquals(epoch(780), plans[WakeDayPart.AFTERNOON]!!.wakeAt)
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
            tiers(WakeTier.T3_4 to 540), true, 60, zone,
        )
        val p = plans[WakeDayPart.MORNING]!!
        assertTrue(p.fromExam)
        assertEquals(epoch(450), p.wakeAt) // 07:30
    }

    @Test
    fun `考试开关关闭时考试不产生计划`() {
        val exam = exam(date, LocalTime.of(9, 0))
        val plans = WakePlanner.plansFor(
            date, emptyList(), listOf(exam), periods, emptyMap(), false, 60, zone,
        )
        assertTrue(plans.isEmpty())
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
