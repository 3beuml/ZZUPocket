package com.zzupocket.app.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 图书馆预约记录的纯解析工具（无状态、无 Android 依赖），供 domain 与 data 层共用。
 *
 * 原本住在 data/lib/LibClient 的 companion 里，导致 domain/LibRecordStats 反向依赖 data 层；
 * 这两个函数只做 JSON 字段解析，归属 core 层更合理。
 */
object LibRecordParse {

    /** 记录条目里「预约发生在哪天」的候选字段（详情页组件实际画出来的名字） */
    val DATE_KEYS = listOf("create_time", "createTime", "beginTime", "begin_time", "examTime")

    /**
     * 从一条记录里取「预约发生在哪天」，热力图按它聚合。
     *
     * 值的形态有三种（同一后端不同字段可能不同）：`2026-10-29 12:34:56`、
     * ISO 字符串、纯数字时间戳（毫秒或秒）。
     */
    fun firstReservationDay(raw: JsonObject): LocalDate? {
        for (key in DATE_KEYS) {
            val text = (raw[key] as? JsonPrimitive)?.contentOrNull ?: continue
            if (text.isBlank()) continue
            parseDay(text)?.let { return it }
        }
        return null
    }

    /** 展示用时段文本：begin/end 成对字段拼成一行（只挑两端都有值的那种） */
    fun rangeText(raw: JsonObject): String? {
        val begin = firstText(raw, "beginTime", "begin_time")
        val end = firstText(raw, "endTime", "end_time")
        return when {
            begin == null && end == null -> null
            begin == end -> begin
            begin == null -> end
            end == null -> begin
            else -> "$begin ~ $end"
        }
    }

    private fun firstText(raw: JsonObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { (raw[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }

    /** 把字段的原始值解成 LocalDate；认不出返回 null（调用方继续找下一个候选） */
    private fun parseDay(text0: String): LocalDate? {
        val t = text0.trim()
        // 纯数字 → 时间戳：10 位当秒、13 位当毫秒
        t.toLongOrNull()?.let { epoch ->
            val ms = if (kotlin.math.abs(epoch) < 100_000_000_000L) epoch * 1000 else epoch
            return runCatching { Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
        }
        // `2026-10-29 12:34:56` → 取日期部分直解
        runCatching { return LocalDate.parse(t.take(10), DateTimeFormatter.ISO_LOCAL_DATE) }
        // `2026-10-29T12:34:56`
        runCatching { return LocalDateTime.parse(t, DateTimeFormatter.ISO_LOCAL_DATE_TIME).toLocalDate() }
        return null
    }
}
