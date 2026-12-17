package com.zzupocket.app.domain

import java.time.LocalTime

/**
 * 时刻解析的**唯一入口**。
 *
 * ## 为什么要收敛
 *
 * 收敛前项目里有 5 份 `parseHhmm(String?)`，分散在 `DndPlanner` / `WakePlanner` /
 * `ScheduleDetail` / `ScheduleGrid` / `CalendarExport`，**语义各不相同**：
 *
 * | 位置 | 返回 | 范围校验 | 接受空格 |
 * |---|---|---|---|
 * | `DndPlanner` | `Int`（分钟） | ✅ | ❌ |
 * | `WakePlanner` | `Int`（分钟） | ✅ | ✅ |
 * | `ScheduleDetail` | `Int`（分钟） | ❌ **缺** | ✅ |
 * | `ScheduleGrid` | `LocalTime` | ✅ | ✅ |
 * | `CalendarExport` | `LocalTime` | 靠 `LocalTime.parse` 抛异常 | ✅ |
 *
 * 其中最危险的是 `ScheduleDetail` 那份缺范围校验：传 `"25:99"` 会得到
 * `25*60+99 = 1599`（26 小时 39 分），时间轴直接画到屏幕外。
 *
 * 还有一个**输入类型完全不同**的：教务接口把时刻编码成整数（`800` 表示 `08:00`），
 * 那是 [fromHhmmInt]，不能和字符串版混用 —— 所以这里两种都提供，各自有测试。
 *
 * ## 设计取舍
 *
 * - **返回 `null` 而不是抛异常**：调用方遍布 UI 与调度器，"解析不出来"是常态
 *   （教务字段可能为空、可能是 `--`），用 null 表达比 try/catch 干净。
 * - **不提供"宽松"模式**：宁可解析失败也不猜。猜错的时刻会变成错误的闹钟。
 */
object TimeParsing {

    /** `HH:mm`（也接受一位小时、前后空格）→ 当天第几分钟；解析不出返回 null。 */
    fun toMinute(text: String?): Int? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val colon = raw.indexOf(':')
        if (colon <= 0 || colon != raw.lastIndexOf(':')) return null
        val h = raw.substring(0, colon).toIntOrNull() ?: return null
        val m = raw.substring(colon + 1).toIntOrNull() ?: return null
        // 范围校验是这里最关键的一步：没有它，"25:99" 会被算成 1599 分钟
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    /** 当天第几分钟 → [LocalTime]。超过一天时按 24 小时取模（时间轴计算会出现跨天值）。 */
    fun toLocalTime(minuteOfDay: Int): LocalTime {
        val m = Math.floorMod(minuteOfDay, 24 * 60)
        return LocalTime.of(m / 60, m % 60)
    }

    /** `HH:mm` → [LocalTime]；解析不出返回 null。 */
    fun toLocalTime(text: String?): LocalTime? = toMinute(text)?.let(::toLocalTime)

    /**
     * 教务的整数时刻编码 → [LocalTime]。
     *
     * 教务接口把 `08:00` 写成 `800`、`14:30` 写成 `1430`、`00:05` 写成 `5`。
     * 越界（如 `2500`、`1460`）返回 null —— 宁可没有时刻，也不要错误的时刻。
     */
    fun fromHhmmInt(value: Int): LocalTime? {
        if (value < 0) return null
        val h = value / 100
        val m = value % 100
        if (h !in 0..23 || m !in 0..59) return null
        return LocalTime.of(h, m)
    }
}
