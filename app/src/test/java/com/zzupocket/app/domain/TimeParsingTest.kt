package com.zzupocket.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalTime

/**
 * [TimeParsing] 的测试。
 *
 * 这个工具存在的理由：项目里曾有 5 份 `parseHhmm(String?)`，**语义不一样** ——
 * 有的返 `Int`（分钟）、有的返 `LocalTime`；有的做范围校验、有的不做。
 *
 * 最要命的是 `ScheduleDetail` 那份**没有范围校验**：传 `"25:99"` 会算出
 * `25*60+99 = 1599` 分钟（26 小时 39 分），时间轴直接画到屏幕外。
 * 这里把「必须校验范围」钉进测试。
 */
class TimeParsingTest {

    // ── 正常解析 ──────────────────────────────────────────────────

    @Test
    fun `解析标准 HH mm`() {
        assertEquals(8 * 60, TimeParsing.toMinute("08:00"))
        assertEquals(14 * 60 + 30, TimeParsing.toMinute("14:30"))
        assertEquals(23 * 60 + 59, TimeParsing.toMinute("23:59"))
    }

    @Test
    fun `允许前后空格`() {
        assertEquals(8 * 60, TimeParsing.toMinute("  08:00  "))
        assertEquals(8 * 60, TimeParsing.toMinute("\t08:00\n"))
    }

    @Test
    fun `允许一位小时`() {
        assertEquals(8 * 60, TimeParsing.toMinute("8:00"))
        assertEquals(9 * 60 + 5, TimeParsing.toMinute("9:05"))
    }

    // ── 范围校验（这是修 bug 的核心）───────────────────────────────

    @Test
    fun `小时越界返回 null 而不是算出荒唐值`() {
        assertNull("25 点不存在", TimeParsing.toMinute("25:00"))
        assertNull("24 点不存在（0..23）", TimeParsing.toMinute("24:00"))
        assertNull("-1 点不存在", TimeParsing.toMinute("-1:00"))
    }

    @Test
    fun `分钟越界返回 null`() {
        assertNull("99 分不存在", TimeParsing.toMinute("25:99"))
        assertNull("60 分不存在", TimeParsing.toMinute("10:60"))
        assertNull("-5 分不存在", TimeParsing.toMinute("10:-5"))
    }

    // ── 垃圾输入 ──────────────────────────────────────────────────

    @Test
    fun `空或 null 返回 null`() {
        assertNull(TimeParsing.toMinute(null))
        assertNull(TimeParsing.toMinute(""))
        assertNull(TimeParsing.toMinute("   "))
    }

    @Test
    fun `格式不对返回 null`() {
        assertNull(TimeParsing.toMinute("0800"))
        assertNull(TimeParsing.toMinute("8点"))
        assertNull(TimeParsing.toMinute("08:00:00"))
        assertNull(TimeParsing.toMinute(":"))
        assertNull(TimeParsing.toMinute("ab:cd"))
    }

    // ── 分钟 → LocalTime ─────────────────────────────────────────

    @Test
    fun `分钟转 LocalTime`() {
        assertEquals(LocalTime.of(8, 0), TimeParsing.toLocalTime(8 * 60))
        assertEquals(LocalTime.of(14, 30), TimeParsing.toLocalTime(14 * 60 + 30))
        assertEquals(LocalTime.of(0, 0), TimeParsing.toLocalTime(0))
    }

    @Test
    fun `分钟超出一天时按 24 小时取模`() {
        // 时间轴计算里会出现跨天分钟数；取模比崩溃或返回 null 更稳
        assertEquals(LocalTime.of(1, 0), TimeParsing.toLocalTime(25 * 60))
    }

    // ── 教务的整数编码（800 = 08:00）──────────────────────────────

    @Test
    fun `解析教务的整数时刻编码`() {
        assertEquals(LocalTime.of(8, 0), TimeParsing.fromHhmmInt(800))
        assertEquals(LocalTime.of(14, 30), TimeParsing.fromHhmmInt(1430))
        assertEquals(LocalTime.of(0, 0), TimeParsing.fromHhmmInt(0))
        assertEquals(LocalTime.of(0, 5), TimeParsing.fromHhmmInt(5))
    }

    @Test
    fun `教务整数编码越界返回 null`() {
        assertNull(TimeParsing.fromHhmmInt(2500))
        assertNull(TimeParsing.fromHhmmInt(1460))
        assertNull(TimeParsing.fromHhmmInt(-1))
    }
}
