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
 * 两处上游格式不确定性在这里吸收掉（都只影响展示，不影响正确性）：
 *  - `startTime`/`endTime` 可能是 `09:00`，也可能是带时区的 RFC 9557 串
 *    （`2026-12-28T09:00+08:00[Asia/Shanghai]`）——统一取「时刻」部分；
 *  - `date` 可能缺失（教务尚未排定）——保留为 null，交给界面的「待排定」分组。
 */
internal fun EasClient.ExamDto.toDomain(): Exam {
    val courseName = courseNameZh.trim().ifEmpty { courseNameEn?.trim().orEmpty() }
    val parsedDate = parseDate(date)
    val start = parseTime(startTime)
    val end = parseTime(endTime)
    val examTypeName = examType?.let { dto ->
        listOfNotNull(dto.nameZh, dto.nameEn, dto.code)
            .firstOrNull { it.isNotBlank() }
    }
    // key 优先用上游 id；没有则用「课程码/课名 + 日期 + 开始时刻」拼一个稳定键，
    // 保证重复同步不会生成重复的日历事件。
    val stableKey = id?.toString()
        ?: listOfNotNull(courseCode, courseName, date, startTime)
            .joinToString("|")
            .ifBlank { courseName }
    return Exam(
        key = stableKey,
        courseName = courseName,
        examType = examTypeName,
        date = parsedDate,
        startTime = start,
        endTime = end,
        place = place?.trim()?.takeIf { it.isNotEmpty() },
        seatNumber = seatNumber?.trim()?.takeIf { it.isNotEmpty() },
    )
}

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
