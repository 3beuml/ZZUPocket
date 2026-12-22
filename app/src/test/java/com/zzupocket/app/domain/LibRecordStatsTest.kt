package com.zzupocket.app.domain

import java.time.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 图书馆预约记录展示模型的单测。字段名与值形态以 2026-10-31 真机 dump 为准
 * （座位记录有 `beginTime/endTime/nameMerge/name/status_name/signInTime`，
 * 空间记录是下划线形态 `begin_time` 且带 `title`；响应里**没有** create_time）。
 */
class LibRecordStatsTest {

    /** 真机 dump 的第一条座位记录（2026-10-29，主校区图书馆三楼 007 座） */
    private val realSeatRecord = buildJsonObject {
        put("id", "6306382")
        put("status", "4")
        put("space", "3827")
        put("booker", "202400000001")
        put("oksign", "0")
        put("cancel", "0")
        put("beginTime", "2026-10-29 13:49:34")
        put("endTime", "2026-10-29 22:30:00")
        put("examTime", "2026-10-29 13:49:34")
        put("cancelTime", "")
        put("start", "13:49")
        put("end", "15:47")
        put("day", "10-29")
        put("signInTime", "2026-10-29 14:01:35")
        put("signOutTime", "15:47")
        put("nameMerge", "主校区图书馆-三楼-三楼西")
        put("ennameMerge", "Main Campus Library-3F-3F West")
        put("no", "007")
        put("name", "007")
        put("status_name", "已结束")
        put("status_en_name", "Ended")
    }

    @Test
    fun `座位记录标题是地点加座位号、日期按 beginTime 解析`() {
        val record = LibRecord.ofSeat(realSeatRecord, "普通座位")
        assertEquals("主校区图书馆-三楼-三楼西 · 007", record.title)
        assertEquals("普通座位", record.kind)
        assertEquals("已结束", record.statusName)
        assertEquals("2026-10-29 13:49:34 ~ 2026-10-29 22:30:00", record.range)
        assertEquals("2026-10-29 14:01:35", record.signInTime)
        assertEquals("15:47", record.signOutTime)
        assertEquals(LocalDate.of(2026, 10, 29), record.day)
    }

    @Test
    fun `空间记录用下划线字段并带事项标题`() {
        val raw = buildJsonObject {
            put("nameMerge", "中心馆-研讨间")
            put("title", "小组讨论")
            put("status_name", "使用中")
            put("begin_time", "2026-10-30 09:00:00")
            put("end_time", "2026-10-30 11:00:00")
        }
        val record = LibRecord.ofSpace(raw, "空间")
        assertEquals("中心馆-研讨间 · 小组讨论", record.title)
        assertEquals("使用中", record.statusName)
        assertEquals("2026-10-30 09:00:00 ~ 2026-10-30 11:00:00", record.range)
        assertNull(record.signInTime)
        assertEquals(LocalDate.of(2026, 10, 30), record.day)
    }

    @Test
    fun `座位记录的 JSON null 按缺失处理并回退座位号`() {
        // 基于正常样例构造的空值变体，不是真机抓取的空值响应。
        val raw = JsonObject(
            realSeatRecord + mapOf(
                "name" to JsonNull,
                "status_name" to JsonNull,
                "signInTime" to JsonNull,
            ),
        )
        val record = LibRecord.ofSeat(raw, "普通座位")

        assertEquals("主校区图书馆-三楼-三楼西 · 007", record.title)
        assertEquals("", record.statusName)
        assertNull(record.signInTime)
        assertEquals(LocalDate.of(2026, 10, 29), record.day)
    }

    @Test
    fun `空间记录的 JSON null 不参与标题拼接`() {
        val raw = buildJsonObject {
            put("nameMerge", JsonNull)
            put("title", "小组讨论")
            put("status_name", JsonNull)
        }
        val record = LibRecord.ofSpace(raw, "空间")
        assertEquals("小组讨论", record.title)
        assertEquals("", record.statusName)

        val venueOnly = buildJsonObject {
            put("nameMerge", "中心馆-研讨间")
            put("title", JsonNull)
        }
        assertEquals("中心馆-研讨间", LibRecord.ofSpace(venueOnly, "空间").title)

        val emptyTitle = JsonObject(raw + ("title" to JsonNull))
        assertEquals("", LibRecord.ofSpace(emptyTitle, "空间").title)
    }

    @Test
    fun `热力图分档是次数口径`() {
        assertEquals(0, LibRecordStats.heatTier(0))
        assertEquals(1, LibRecordStats.heatTier(1))
        assertEquals(2, LibRecordStats.heatTier(2))
        assertEquals(3, LibRecordStats.heatTier(3))
        assertEquals(4, LibRecordStats.heatTier(4))
        assertEquals(4, LibRecordStats.heatTier(9))
    }

    @Test
    fun `按天聚合与连续天数`() {
        val records = listOf(
            record("2026-10-29"),
            record("2026-10-29"), // 同日两次
            record("2026-10-28"),
            record(null), // 日期解析不出 → 不进图
        )
        val counts = LibRecordStats.countsByDay(records)
        assertEquals(2, counts[LocalDate.of(2026, 10, 29)])
        assertEquals(1, counts[LocalDate.of(2026, 10, 28)])
        assertEquals(2, counts.size)
        // 从 10-29 往前数：29 有、28 有、27 没有
        assertEquals(2, LibRecordStats.streak(counts, LocalDate.of(2026, 10, 29)))
        // 今天没约 → 0
        assertEquals(0, LibRecordStats.streak(counts, LocalDate.of(2026, 10, 30)))
    }

    private fun record(day: String?): LibRecord = LibRecord(
        title = "t",
        kind = "普通座位",
        statusName = "已结束",
        range = null,
        signInTime = null,
        day = day?.let(LocalDate::parse),
        raw = buildJsonObject { put("x", "y") },
    )

    private fun seat(
        status: String = "已结束",
        signIn: String? = "2026-10-29 14:01:35",
        signOut: String? = "15:47",
    ): LibRecord = LibRecord(
        title = "t",
        kind = "普通座位",
        statusName = status,
        range = null,
        signInTime = signIn,
        signOutTime = signOut,
        day = LocalDate.of(2026, 10, 29),
        raw = buildJsonObject { put("x", "y") },
    )

    @Test
    fun `在馆时长等于签离减签到`() {
        // 14:01:35 → 15:47 = 105 分钟 25 秒，按整分钟取 105
        assertEquals(105, LibRecordStats.presenceMinutes(seat()))
    }

    @Test
    fun `未签到未签离违约都不计入在馆时长`() {
        assertNull(LibRecordStats.presenceMinutes(seat(signIn = null)))
        assertNull(LibRecordStats.presenceMinutes(seat(signOut = null)))
        assertNull(LibRecordStats.presenceMinutes(seat(status = "违约")))
        assertNull(LibRecordStats.presenceMinutes(seat(signOut = "abc")))
    }

    @Test
    fun `签离早于签到按次日跨午夜处理`() {
        // 23:30 签到，01:00 签离 → 次日，90 分钟
        val r = seat(signIn = "2026-10-29 23:30:00", signOut = "01:00")
        assertEquals(90, LibRecordStats.presenceMinutes(r))
    }

    @Test
    fun `在馆时长按签到日聚合且同天多次累加`() {
        val records = listOf(
            seat(signIn = "2026-10-29 14:01:35", signOut = "15:47"),
            seat(signIn = "2026-10-29 18:00:00", signOut = "19:00"),
            seat(signIn = "2026-10-28 09:00:00", signOut = "11:00"),
            seat(signIn = null),
        )
        val byDay = LibRecordStats.presenceMinutesByDay(records)
        assertEquals(105 + 60, byDay[LocalDate.of(2026, 10, 29)])
        assertEquals(120, byDay[LocalDate.of(2026, 10, 28)])
        assertEquals(2, byDay.size)
    }

    @Test
    fun `在馆时长分档按分钟边界`() {
        assertEquals(0, LibRecordStats.durationTier(0))
        assertEquals(1, LibRecordStats.durationTier(1))
        assertEquals(1, LibRecordStats.durationTier(59))
        assertEquals(2, LibRecordStats.durationTier(60))
        assertEquals(2, LibRecordStats.durationTier(119))
        assertEquals(3, LibRecordStats.durationTier(120))
        assertEquals(3, LibRecordStats.durationTier(239))
        assertEquals(4, LibRecordStats.durationTier(240))
        assertEquals(4, LibRecordStats.durationTier(999))
    }
}
