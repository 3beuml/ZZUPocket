package com.zzupocket.app.data.exam

import com.zzupocket.app.data.eas.EasClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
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
 * **夹具来自真机抓包（2026-12-10）**，不是凭空构造的：早期按直觉猜字段名
 * （`date` / `weekday` / `startTime: String`）时，明明有时间的考试在界面上
 * 显示成「时间待定」，而强类型 DTO 不会报错，只会静默变成 null ——
 * 这种错只有对着真实报文才看得出来。
 */
class ExamMappingTest {

    /** JSON 数字/字符串都能塞进来的辅助（上游时间字段两种形态都有） */
    private fun num(v: Int): JsonElement = JsonPrimitive(v)
    private fun str(v: String): JsonElement = JsonPrimitive(v)

    private fun dto(
        id: Long? = 1,
        courseNameZh: String = "高等数学",
        examDate: String? = "2026-12-28",
        startTime: JsonElement? = num(900),
        endTime: JsonElement? = num(1100),
        place: String? = "北1-201",
        seat: JsonElement? = null,
        examType: String? = null,
        weekDay: Int? = null,
    ) = EasClient.ExamDto(
        id = id,
        courseCode = "MA101",
        courseNameZh = courseNameZh,
        examDate = examDate,
        startTime = startTime,
        endTime = endTime,
        place = place,
        seatNumber = seat,
        examType = examType?.let { EasClient.NamedDto(nameZh = it) },
        weekDay = weekDay,
    )

    // ── 真实报文（2026-12-10 抓包原文，仅截取相关字段）────────────────

    @Test
    fun `真实报文的 HHMM 数字时间能解析`() {
        // 原文：{"examDate":"2026-12-03","startTime":1600,"endTime":1800,"weekDay":4,...}
        val real = EasClient.ExamDto(
            id = 10335039,
            courseNameZh = "示例课程 A",
            examDate = "2026-12-03",
            startTime = num(1600),
            endTime = num(1800),
            weekDay = 4,
            place = "主校区 北1 北1_106",
            examType = EasClient.NamedDto(nameZh = "期末考试"),
        ).toDomain()

        assertEquals(LocalDate.parse("2026-12-03"), real.date)
        // 关键：1600 是 HHMM，不是毫秒、不是 1600 分钟
        assertEquals(LocalTime.parse("16:00"), real.startTime)
        assertEquals(LocalTime.parse("18:00"), real.endTime)
        assertTrue("有完整时刻就该算已排定", real.isScheduled)
    }

    @Test
    fun `真实报文的占位地点被当成空`() {
        // 原文：{"place":"主校区 北1 北1_106","placeEn":"null null null"}
        assertEquals("主校区 北1 北1_106", parsePlace("主校区 北1 北1_106"))
        // 全 null 单词的串是上游占位，显示出来会让用户以为考场叫这个名字
        assertNull(parsePlace("null null null"))
        assertNull(parsePlace("null null"))
        assertNull(parsePlace(null))
        assertNull(parsePlace(""))
    }

    // ── HHMM 数字解析 ──────────────────────────────────────────────────

    @Test
    fun `HHMM 数字转时刻`() {
        assertEquals(LocalTime.parse("16:00"), parseHhmm(1600))
        assertEquals(LocalTime.parse("08:30"), parseHhmm(830))
        assertEquals(LocalTime.parse("09:00"), parseHhmm(900))
        assertEquals(LocalTime.parse("00:00"), parseHhmm(0))
    }

    @Test
    fun `非法 HHMM 返回 null 不抛异常`() {
        assertNull(parseHhmm(2400)) // 小时越界
        assertNull(parseHhmm(1675)) // 分钟越界
        assertNull(parseHhmm(-1))
    }

    @Test
    fun `时间字段为零或空表示未排定`() {
        // 上游用 0 / null / 空串表示"还没排"
        assertNull(parseTimeElement(num(0)))
        assertNull(parseTimeElement(JsonNull))
        assertNull(parseTimeElement(null))
        assertNull(parseTimeElement(str("")))
    }

    @Test
    fun `时间字段的字符串形态也能解析`() {
        assertEquals(LocalTime.parse("16:00"), parseTimeElement(str("16:00")))
        assertEquals(LocalTime.parse("16:00"), parseTimeElement(str("1600")))
        // 带时区的长串
        assertEquals(
            LocalTime.parse("09:00"),
            parseTimeElement(str("2026-12-28T09:00+08:00[Asia/Shanghai]")),
        )
    }

    // ── 其余字段 ──────────────────────────────────────────────────────

    @Test
    fun `日期缺失时判为待排定`() {
        val exam = dto(examDate = null, startTime = null, endTime = null).toDomain()

        assertNull(exam.date)
        assertFalse(exam.isScheduled)
        assertEquals("高等数学", exam.courseName)
    }

    @Test
    fun `斜杠日期格式也能解析`() {
        assertEquals(LocalDate.parse("2026-12-28"), parseDate("2026/12/28"))
    }

    @Test
    fun `标题带上考试类型`() {
        assertEquals("期末考试 · 高等数学", dto(examType = "期末考试").toDomain().displayTitle)
        assertEquals("高等数学", dto(examType = null).toDomain().displayTitle)
    }

    @Test
    fun `地点与座位合成一行`() {
        assertEquals("北1-201 · 座位 A12", dto(seat = str("A12")).toDomain().placeAndSeat)
        assertEquals("北1-201", dto(seat = null).toDomain().placeAndSeat)
        assertEquals("座位 A12", dto(place = null, seat = str("A12")).toDomain().placeAndSeat)
        assertNull(dto(place = null, seat = null).toDomain().placeAndSeat)
    }

    @Test
    fun `没有上游 id 时用课程与时间拼稳定 key`() {
        val first = dto(id = null).toDomain()
        val second = dto(id = null).toDomain()
        assertEquals(first.key, second.key)

        // 时间不同 → key 不同（不会把两场考试合并成一场）
        val another = dto(id = null, examDate = "2026-12-29").toDomain()
        assertTrue(first.key != another.key)
    }

    @Test
    fun `考试事件的日历 uid 与课程事件分属不同命名空间`() {
        val exam = dto().toDomain()
        assertTrue(exam.calendarUid.startsWith("zzupocket://schedule/exam/"))
        assertFalse(exam.calendarUid.contains("/session/"))
    }

    // ── 已考完的判定 ──────────────────────────────────────────────────

    @Test
    fun `已考完的考试被判为已结束`() {
        val exam = dto(examDate = "2026-12-03", startTime = num(1600), endTime = num(1800)).toDomain()
        assertTrue(exam.isFinished(LocalDateTimeOf("2026-12-10T23:00")))
    }

    @Test
    fun `还没考的不会被判为已结束`() {
        val exam = dto(examDate = "2026-12-28", startTime = num(900), endTime = num(1100)).toDomain()
        assertFalse(exam.isFinished(LocalDateTimeOf("2026-12-10T23:00")))
    }

    @Test
    fun `待排定的考试不算已结束`() {
        // 无法判断 → 宁可留着，也不能把还没考的误删
        val exam = dto(examDate = null, startTime = null, endTime = null).toDomain()
        assertFalse(exam.isFinished(LocalDateTimeOf("2026-12-10T23:00")))
    }

    @Test
    fun `只有日期的考试按当天结束算`() {
        // 当天 23:00 还没过完，不算结束
        val today = dto(examDate = "2026-12-10", startTime = null, endTime = null).toDomain()
        assertFalse(today.isFinished(LocalDateTimeOf("2026-12-10T23:00")))
        // 第二天就算过了
        assertTrue(today.isFinished(LocalDateTimeOf("2026-12-11T01:00")))
    }

    private fun LocalDateTimeOf(text: String) = java.time.LocalDateTime.parse(text)
}
