package com.zzupocket.app.data.exam

import com.zzupocket.app.data.eas.EasClient
import com.zzupocket.app.domain.Exam
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 落盘用的考试记录：字段与 [Exam] 一一对应，但一律存原始字符串，便于兼容上游格式变化。 */
@Serializable
internal data class ExamRecord(
    val key: String,
    val courseName: String,
    val examType: String? = null,
    val date: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val place: String? = null,
    val seatNumber: String? = null,
)

internal fun Exam.toRecord(): ExamRecord = ExamRecord(
    key = key,
    courseName = courseName,
    examType = examType,
    date = date?.toString(),
    startTime = startTime?.toString(),
    endTime = endTime?.toString(),
    place = place,
    seatNumber = seatNumber,
)

internal fun ExamRecord.toDomain(): Exam = Exam(
    key = key,
    courseName = courseName,
    examType = examType,
    date = parseDate(date),
    startTime = parseTime(startTime),
    endTime = parseTime(endTime),
    place = place,
    seatNumber = seatNumber,
)

internal fun List<ExamRecord>.encodeToJson(json: Json): String =
    json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ExamRecord.serializer()), this)

internal fun decodeExamRecords(json: Json, payload: String): List<ExamRecord> = runCatching {
    json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(ExamRecord.serializer()), payload)
}.getOrDefault(emptyList())

// ── DTO → 领域模型 ───────────────────────────────────────────────────────

/**
 * 把教务返回的考试转成领域模型。
 *
 * 三处上游格式不确定性在这里吸收掉（实测 2026-12-10 抓包确认）：
 *  - 日期字段是 `examDate`；时刻是 **HHMM 数字**（`1600` = 16:00）或带时区字符串；
 *  - `place` 会给出字面量的 `"null null null"` 占位串，必须当空处理；
 *  - 日期可能缺失（教务尚未排定）—— 保留为 null，交给界面的「待排定」分组。
 */
internal fun EasClient.ExamDto.toDomain(): Exam {
    val courseName = courseNameZh.trim().ifEmpty { courseNameEn?.trim().orEmpty() }
    val parsedDate = parseDate(examDate)
    val start = parseTimeElement(startTime)
    val end = parseTimeElement(endTime)
    val examTypeName = examType?.let { dto ->
        listOfNotNull(dto.nameZh, dto.nameEn, dto.code)
            .firstOrNull { it.isNotBlank() }
    }
    // key 优先用上游 id；没有则用「课程码/课名 + 日期 + 开始时刻」拼一个稳定键，
    // 保证重复同步不会生成重复的日历事件。
    val stableKey = id?.toString()
        ?: listOfNotNull(courseCode, courseName, examDate, startTime?.toString())
            .joinToString("|")
            .ifBlank { courseName }
    return Exam(
        key = stableKey,
        courseName = courseName,
        examType = examTypeName,
        date = parsedDate,
        startTime = start,
        endTime = end,
        place = parsePlace(place),
        seatNumber = seatNumber?.let { parseScalarText(it) },
    )
}

/**
 * 解析地点：上游未排定考场时会给字面量的 `"null null null"` / `"null null"`。
 * 这种串显示出来极其困惑（用户以为考场叫这个名字），一律当空。
 */
internal fun parsePlace(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // 整串由 null 单词拼成（如 "null null null"）→ 视为没有考场
    if (text.split(Regex("\\s+")).all { it.equals("null", ignoreCase = true) }) return null
    return text
}

/** 座位号可能是数字或字符串；统一转成文本。 */
private fun parseScalarText(element: kotlinx.serialization.json.JsonElement): String? =
    runCatching {
        when (element) {
            is kotlinx.serialization.json.JsonPrimitive ->
                if (element.isString) element.content.trim().takeIf { it.isNotEmpty() }
                else element.content.takeIf { it != "null" }
            else -> null
        }
    }.getOrNull()

/**
 * 解析时刻字段（[kotlinx.serialization.json.JsonElement]）：
 *  - 数字 `1600` → HHMM，转成 16:00；
 *  - 字符串 `"1600"`、`"16:00"`、带时区的长串都接受；
 *  - null / 0 / 空串 → null（表示未排定）。
 * 解析不出返回 null，界面会把它当「时间待定」，不抛异常。
 */
internal fun parseTimeElement(element: kotlinx.serialization.json.JsonElement?): LocalTime? {
    if (element == null || element is kotlinx.serialization.json.JsonNull) return null
    val primitive = element as? kotlinx.serialization.json.JsonPrimitive ?: return null
    if (primitive.isString) {
        val text = primitive.content.trim()
        if (text.isEmpty()) return null
        // 字符串也可能是纯 HHMM（"1600"）：先当作数字试一次，再退回通用时间解析
        text.toIntOrNull()?.let { return parseHhmm(it) }
        return parseTime(text)
    }
    // 数字形态：HHMM（1600）或 0（未排定）
    val value = primitive.content.toIntOrNull() ?: return null
    if (value <= 0) return null
    return parseHhmm(value)
}

/** HHMM 数字 → 时刻：`1600` → 16:00；`830` → 08:30。非法值返回 null。 */
internal fun parseHhmm(value: Int): LocalTime? = runCatching {
    val hour = value / 100
    val minute = value % 100
    if (hour !in 0..23 || minute !in 0..59) return@runCatching null
    LocalTime.of(hour, minute)
}.getOrNull()

/** 宽松解析日期：`2026-12-28`、`2026/12/28` 都接受；解析不出返回 null。 */
internal fun parseDate(raw: String?): LocalDate? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    runCatching { return LocalDate.parse(text) }
    runCatching { return LocalDate.parse(text.replace('/', '-')) }
    // 带时间的长串（RFC 9557）时只取日期部分
    return runCatching { LocalDate.parse(text.take(10)) }.getOrNull()
}

/**
 * 宽松解析时刻：`09:00`、`2026-12-28T09:00+08:00[Asia/Shanghai]`、`09:00:00` 都接受。
 * 解析不出返回 null（界面会把它当「待排定」）。
 */
internal fun parseTime(raw: String?): LocalTime? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // 先试纯时刻
    runCatching { return LocalTime.parse(text) }
    // 带日期/时区的长串：取 'T' 之后的部分，再截掉时区/秒
    val afterT = text.substringAfter('T', text)
    val timePart = afterT.takeWhile { it.isDigit() || it == ':' }
    runCatching { return LocalTime.parse(timePart) }
    // `09:00:00` 这种多段
    return runCatching { return LocalTime.parse(timePart.take(5)) }.getOrNull()
}
