package com.zzupocket.app.domain

import com.zzupocket.app.core.ScheduleText

/**
 * 一次刷新让课表发生的**真实变化**。
 *
 * 只统计教务下发的课（`custom` 补录是用户自己的数据，刷新永远不动它）；
 * 三类各取前几条做文案，避免弹窗被一整个学期的调课撑爆。
 */
data class CourseChange(
    /** 新增的课："线性代数（周三 3-4 节）" */
    val added: List<String> = emptyList(),
    /** 教务撤掉的课（退课、停开） */
    val removed: List<String> = emptyList(),
    /** 同一门课但时间/教室/教师变了 */
    val changed: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = added.isEmpty() && removed.isEmpty() && changed.isEmpty()
}

/** 比较刷新前后的两份课表；没有任何变化返回 null。 */
fun courseChangeBetween(before: List<Session>, after: List<Session>): CourseChange? {
    val old = coursesOf(before)
    val new = coursesOf(after)

    val added = (new.keys - old.keys).mapNotNull { code -> new[code]?.let { "新增 " + describe(it) } }
    val removed = (old.keys - new.keys).mapNotNull { code -> old[code]?.let { "取消 " + describe(it) } }
    val changed = (old.keys intersect new.keys).mapNotNull { code ->
        val a = old.getValue(code)
        val b = new.getValue(code)
        if (signatureOf(a) == signatureOf(b)) null else "调整 ${describe(b)}（时间或地点有变）"
    }

    if (added.isEmpty() && removed.isEmpty() && changed.isEmpty()) return null
    return CourseChange(
        added = added.sorted().take(MAX_LINES),
        removed = removed.sorted().take(MAX_LINES),
        changed = changed.sorted().take(MAX_LINES),
    )
}

/** 课程代码 → 该课的所有上课记录（同一门课的记录按周次/星期/节次排好，标签取第一条） */
private fun coursesOf(sessions: List<Session>): Map<String, List<Session>> =
    sessions.filter { it.source != SOURCE_PLAN }
        .groupBy { it.courseCode.ifBlank { it.courseName } }
        .mapValues { (_, list) -> list.sortedWith(compareBy({ it.weekIndex }, { it.weekday }, { it.startUnit })) }

/**
 * 一门课全部记录的指纹：周次、星期、节次、教室、教师、日期任一变化都算"课变了"。
 * 节次时间是派生的（由 periods 表给出），所以不放进指纹。
 */
private fun signatureOf(sessions: List<Session>): String = sessions.joinToString("\n") {
    "${it.weekIndex}|${it.weekday}|${it.startUnit}|${it.endUnit}|" +
        "${it.roomText.orEmpty()}|${it.teacherName.orEmpty()}|${it.date.orEmpty()}"
}

/** "线性代数（周三 3-4 节）"；没有网格信息的临时补课退回用日期 */
private fun describe(sessions: List<Session>): String {
    val first = sessions.first()
    val whenText = when {
        first.weekday in 1..7 && first.startUnit > 0 ->
            "${ScheduleText.weekdayName(first.weekday)} ${first.startUnit}-${first.endUnit} 节"
        first.date != null -> first.date
        else -> "时间待定"
    }
    return "${first.courseName}（$whenText）"
}

/** 每类最多列几条；再多弹出窗口就读不完了 */
private const val MAX_LINES = 4
