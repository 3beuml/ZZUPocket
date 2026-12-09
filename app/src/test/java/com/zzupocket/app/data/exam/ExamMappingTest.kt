package com.zzupocket.app.data.exam

import com.zzupocket.app.data.eas.EasClient
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 考试接口的字段兼容性测试。
 *
 * 上游两种格式都会遇到：短格式（`09:00`）与带时区的 RFC 9557 长串
 * （`2026-12-28T09:00+08:00[Asia/Shanghai]`）。解析错一个字符，
 * 考试就会从「09:00」变成「待排定」，用户看不到最关键的提醒。
 */
class ExamMappingTest {

    private fun dto(
        id: Long? = 1,
        courseNameZh: String = "高等数学",
        date: String? = "2026-12-28",
        startTime: String? = "09:00",
        endTime: String? = "11:00",
        place: String? = "北1-201",
        seat: String? = null,
        examType: String? = null,
    ) = EasClient.ExamDto(
        id = id,
        courseCode = "MA101",
        courseNameZh = courseNameZh,
        date = date,
        startTime = startTime,
        endTime = endTime,
        place = place,
        seatNumber = seat,
        examType = examType?.let { EasClient.NamedDto(nameZh = it) },
    )

    @Test
    fun `短格式时刻正常解析`() {
        val exam = dto().toDomain()

        assertEquals(LocalDate.parse("2026-12-28"), exam.date)
        assertEquals(LocalTime.parse("09:00"), exam.startTime)
        assertEquals(LocalTime.parse("11:00"), exam.endTime)
        assertTrue(exam.isScheduled)
    }

    @Test
    fun `RFC9557 带时区的长串也能解析出时刻`() {
        val exam = dto(
            startTime = "2026-12-28T09:00+08:00[Asia/Shanghai]",
            endTime = "2026-12-28T11:00+08:00[Asia/Shanghai]",
        ).toDomain()

        assertEquals(LocalTime.parse("09:00"), exam.startTime)
        assertEquals(LocalTime.parse("11:00"), exam.endTime)
        assertTrue(exam.isScheduled)
    }

    @Test
    fun `带秒的时刻也能解析`() {
        val exam = dto(startTime = "09:00:00", endTime = "11:00:00").toDomain()
        assertEquals(LocalTime.parse("09:00"), exam.startTime)
        assertEquals(LocalTime.parse("11:00"), exam.endTime)
    }

    @Test
    fun `日期缺失时判为待排定`() {
        val exam = dto(date = null, startTime = null, endTime = null).toDomain()

        assertNull(exam.date)
        assertFalse(exam.isScheduled)
        assertEquals("高等数学", exam.courseName)
    }

    @Test
    fun `斜杠日期格式也能解析`() {
        assertEquals(LocalDate.parse("2026-12-28"), parseDate("2026/12/28"))
    }

    @Test
    fun `解析不出的时刻返回 null 而不是抛异常`() {
        assertNull(parseTime("待定"))
        assertNull(parseTime(""))
        assertNull(parseTime(null))
    }

    @Test
    fun `标题带上考试类型`() {
        assertEquals("期末考试 · 高等数学", dto(examType = "期末考试").toDomain().displayTitle)
        assertEquals("高等数学", dto(examType = null).toDomain().displayTitle)
    }

    @Test
    fun `地点与座位合成一行`() {
        assertEquals("北1-201 · 座位 A12", dto(seat = "A12").toDomain().placeAndSeat)
        assertEquals("北1-201", dto(seat = null).toDomain().placeAndSeat)
        assertEquals("座位 A12", dto(place = null, seat = "A12").toDomain().placeAndSeat)
        assertNull(dto(place = null, seat = null).toDomain().placeAndSeat)
    }

    @Test
    fun `没有上游 id 时用课程与时间拼稳定 key`() {
        val first = dto(id = null).toDomain()
        val second = dto(id = null).toDomain()
        assertEquals(first.key, second.key)

        // 时间不同 → key 不同（不会把两场考试合并成一场）
        val another = dto(id = null, date = "2026-12-29").toDomain()
        assertTrue(first.key != another.key)
    }

    @Test
    fun `考试事件的日历 uid 与课程事件分属不同命名空间`() {
        val exam = dto().toDomain()
        assertTrue(exam.calendarUid.startsWith("zzupocket://schedule/exam/"))
        assertFalse(exam.calendarUid.contains("/session/"))
    }
}
