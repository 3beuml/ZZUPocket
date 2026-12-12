package com.zzupocket.app.domain

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusCsvTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun record(
        id: Long = 1,
        tagName: String = "高数",
        placeKind: String = "图书馆",
        note: String = "",
        endedAt: Long = 2000L,
        completed: Boolean = true,
        isBackfilled: Boolean = false,
    ) = FocusRecord(
        id = id,
        tagId = 7,
        tagName = tagName,
        phase = Phase.FOCUS,
        startedAt = 1000L,
        endedAt = endedAt,
        actualSeconds = 1400,
        completed = completed,
        note = note,
        isBackfilled = isBackfilled,
        placeKind = placeKind,
        placeDetail = "北1 101",
        plannedSeconds = 1500,
        pausedTotalMs = 60_000L,
    )

    @Test
    fun `表头列完整且顺序固定`() {
        val lines = FocusCsv.export(emptyList(), zone).trimEnd().split("\n")
        assertEquals(1, lines.size)
        assertEquals(
            "id,开始时间,结束时间,类型,科目,标签ID,地点大类,地点详情,实际秒数,计划秒数,累计暂停秒数,是否完成,是否补录,备注,关联对象",
            lines[0],
        )
    }

    @Test
    fun `行字段完整且时间按本地时区格式化`() {
        val line = FocusCsv.export(listOf(record()), zone).trimEnd().split("\n")[1]
        assertEquals(
            "1,1970-01-01 08:00:01,1970-01-01 08:00:02,专注,高数,7,图书馆,北1 101,1400,1500,60,是,否,,",
            line,
        )
    }

    @Test
    fun `未封口记录结束时间留空`() {
        val line = FocusCsv.export(listOf(record(endedAt = 0, completed = false)), zone).trimEnd().split("\n")[1]
        assertTrue(line.contains(",1970-01-01 08:00:01,,专注"))
        assertTrue(line.endsWith(",否,,"))
    }

    @Test
    fun `逗号引号换行字段按 RFC4180 转义`() {
        // 注意：字段内含换行时不能按 \n 切行断言，直接对整段 CSV 判断引号转义
        val csv = FocusCsv.export(listOf(record(tagName = "高数,高数（下）", note = "含\"引号\"\n换行")), zone)
        assertTrue(csv.contains("\"高数,高数（下）\""))
        assertTrue(csv.contains("\"含\"\"引号\"\"\n换行\""))
    }

    @Test
    fun `仅含回车的字段保留内容和后续记录边界`() {
        val first = record(note = "第一行\r第二行").copy(placeDetail = "北1\r101")
        val csv = FocusCsv.export(listOf(first, record(id = 2)), zone)
        assertEquals(
            FocusCsv.HEADER.joinToString(",") + "\n" +
                "1,1970-01-01 08:00:01,1970-01-01 08:00:02,专注,高数,7,图书馆,\"北1\r101\",1400,1500,60,是,否,\"第一行\r第二行\",\n" +
                "2,1970-01-01 08:00:01,1970-01-01 08:00:02,专注,高数,7,图书馆,北1 101,1400,1500,60,是,否,,\n",
            csv,
        )
    }

    @Test
    fun `CRLF与逗号引号混合时按原样保留字段内容`() {
        val csv = FocusCsv.export(listOf(record(note = "含\"引号\",第一行\r\n第二行")), zone)
        assertTrue(csv.contains(",\"含\"\"引号\"\",第一行\r\n第二行\",\n"))
    }

    @Test
    fun `补录与暂停秒数正确落列`() {
        val line = FocusCsv.export(listOf(record(isBackfilled = true)), zone).trimEnd().split("\n")[1]
        assertTrue(line.endsWith(",是,,"))
        assertTrue(line.contains(",1400,1500,60,"))
    }
}
