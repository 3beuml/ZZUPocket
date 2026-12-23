package com.zzupocket.app.domain

import java.time.DayOfWeek
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 在馆习惯聚合：时段 / 星期 / 常去区域的归桶与口径。 */
class LibVisitInsightsTest {

    private fun seat(
        signIn: String? = "2026-10-29 14:01:35",
        signOut: String? = "15:47",
        venue: String = "主校区图书馆-三楼-三楼西",
        status: String = "已结束",
        kind: String = "普通座位",
    ) = LibRecord(
        title = "t",
        kind = kind,
        statusName = status,
        range = null,
        signInTime = signIn,
        signOutTime = signOut,
        venue = venue,
        day = null,
        raw = buildJsonObject { put("x", "y") },
    )

    @Test
    fun `时段按签到小时归四段`() {
        assertEquals(LibVisitInsights.TimeSlot.EARLY, LibVisitInsights.slotOf(0))
        assertEquals(LibVisitInsights.TimeSlot.EARLY, LibVisitInsights.slotOf(5))
        assertEquals(LibVisitInsights.TimeSlot.MORNING, LibVisitInsights.slotOf(6))
        assertEquals(LibVisitInsights.TimeSlot.MORNING, LibVisitInsights.slotOf(11))
        assertEquals(LibVisitInsights.TimeSlot.AFTERNOON, LibVisitInsights.slotOf(12))
        assertEquals(LibVisitInsights.TimeSlot.AFTERNOON, LibVisitInsights.slotOf(17))
        assertEquals(LibVisitInsights.TimeSlot.EVENING, LibVisitInsights.slotOf(18))
        assertEquals(LibVisitInsights.TimeSlot.EVENING, LibVisitInsights.slotOf(23))
    }

    @Test
    fun `时段聚合按时长累加且只列有时长的段`() {
        val records = listOf(
            seat(signIn = "2026-10-29 09:00:00", signOut = "11:00"),  // 早上 120
            seat(signIn = "2026-10-29 10:00:00", signOut = "11:00"),  // 早上 60
            seat(signIn = "2026-10-29 19:00:00", signOut = "21:00"),  // 晚上 120
        )
        val slots = LibVisitInsights.byTimeSlot(records)
        assertEquals(2, slots.size)
        assertEquals("早上", slots[0].name)
        assertEquals(180, slots[0].minutes)
        assertEquals(2, slots[0].visits)
        assertEquals("晚上", slots[1].name)
        assertEquals(120, slots[1].minutes)
        assertEquals(1, slots[1].visits)
    }

    @Test
    fun `无有效记录时时段为空`() {
        assertTrue(LibVisitInsights.byTimeSlot(emptyList()).isEmpty())
        assertTrue(LibVisitInsights.byTimeSlot(listOf(seat(signIn = null))).isEmpty())
    }

    @Test
    fun `星期固定七根柱且周一到周日顺序`() {
        val bars = LibVisitInsights.byWeekday(emptyList())
        assertEquals(7, bars.size)
        assertEquals(
            listOf(
                DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY,
            ),
            bars.map { it.day },
        )
        assertTrue(bars.all { it.minutes == 0 && it.visits == 0 })
    }

    @Test
    fun `星期按签到日期归桶`() {
        // 2026-10-29 是周四，2026-10-28 是周三
        val records = listOf(
            seat(signIn = "2026-10-29 14:00:00", signOut = "15:00"), // 周四 60
            seat(signIn = "2026-10-28 09:00:00", signOut = "11:00"), // 周三 120
            seat(signIn = "2026-10-29 18:00:00", signOut = "19:00"), // 周四 60
        )
        val bars = LibVisitInsights.byWeekday(records).associateBy { it.day }
        assertEquals(120, bars.getValue(DayOfWeek.THURSDAY).minutes)
        assertEquals(2, bars.getValue(DayOfWeek.THURSDAY).visits)
        assertEquals(120, bars.getValue(DayOfWeek.WEDNESDAY).minutes)
        assertEquals(0, bars.getValue(DayOfWeek.MONDAY).minutes)
    }

    @Test
    fun `未签到未签离违约空间都不计入`() {
        val records = listOf(
            seat(signIn = "2026-10-29 14:00:00", signOut = "15:00"), // 有效 60
            seat(signIn = null, signOut = "15:00"),                  // 未签到
            seat(signIn = "2026-10-29 14:00:00", signOut = null),    // 未签离
            seat(signIn = "2026-10-29 14:00:00", signOut = "15:00", status = "违约"),
            seat(signIn = "2026-10-29 14:00:00", signOut = "15:00", kind = "空间"),
        )
        val insights = LibVisitInsights.build(records)
        // 空间记录若带 signIn/signOut 且状态正常，按「签到→签离」本身是可算的；
        // 但实际空间记录这两个字段为 null，这里显式给值是为了钉住「只看字段、不看 kind」的口径。
        assertEquals(120, insights.totalMinutes)
        assertEquals(2, insights.totalVisits)
    }

    @Test
    fun `跨午夜记录按时长计入签到日所在时段与星期`() {
        // 2026-10-29 周四 23:30 签到 → 次日 01:00 签离：90 分钟，归晚上/周四
        val records = listOf(seat(signIn = "2026-10-29 23:30:00", signOut = "01:00"))
        val insights = LibVisitInsights.build(records)
        assertEquals(90, insights.totalMinutes)
        assertEquals(1, insights.totalVisits)
        val evening = insights.timeSlots.single()
        assertEquals("晚上", evening.name)
        assertEquals(90, evening.minutes)
        val thursday = insights.weekdays.first { it.day == DayOfWeek.THURSDAY }
        assertEquals(90, thursday.minutes)
        assertEquals(0, insights.weekdays.first { it.day == DayOfWeek.FRIDAY }.minutes)
    }

    @Test
    fun `常去区域按时长排序并保留前五加其他`() {
        // 区域 1 时长最长（7 小时），区域 7 最短（1 小时）
        val records = (1..7).map { i ->
            val endHour = 9 + (8 - i)
            seat(
                signIn = "2026-10-29 09:00:00",
                signOut = "%02d:00".format(endHour),
                venue = "区域$i",
            )
        }
        val venues = LibVisitInsights.byVenue(records)
        assertEquals(6, venues.size)
        assertEquals("区域1", venues.first().name)
        assertEquals("其他", venues.last().name)
        assertEquals(2, venues.last().visits)
        assertTrue(venues.zipWithNext().all { (a, b) -> a.minutes >= b.minutes })
    }

    @Test
    fun `空区域归未知区域`() {
        val records = listOf(
            seat(venue = ""),
            seat(venue = "  "),
        )
        val venues = LibVisitInsights.byVenue(records)
        assertEquals(1, venues.size)
        assertEquals(LibVisitInsights.UNKNOWN_VENUE, venues.single().name)
        assertEquals(2, venues.single().visits)
    }

    @Test
    fun `空记录聚合结果为空`() {
        val insights = LibVisitInsights.build(emptyList())
        assertTrue(insights.isEmpty)
        assertEquals(0, insights.totalMinutes)
        assertEquals(0, insights.totalVisits)
        assertTrue(insights.timeSlots.isEmpty())
        assertTrue(insights.venues.isEmpty())
        assertEquals(7, insights.weekdays.size)
        assertFalse(insights.weekdays.any { it.minutes > 0 })
    }
}
