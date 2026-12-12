package com.zzupocket.app.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 学习记录 CSV 导出（D20，纯函数）。
 *
 * 列（表头即契约，测试锁死）：
 * id, 开始时间, 结束时间, 类型, 科目, 标签ID, 地点大类, 地点详情,
 * 实际秒数, 计划秒数, 累计暂停秒数, 是否完成, 是否补录, 备注, 关联对象
 *
 * 时间为本地时区 `yyyy-MM-dd HH:mm:ss`；未封口记录结束时间留空。
 * UTF-8 BOM 由调用方写文件时补，保证 Excel 直接打开不乱码。
 */
object FocusCsv {

    val HEADER = listOf(
        "id", "开始时间", "结束时间", "类型", "科目", "标签ID",
        "地点大类", "地点详情", "实际秒数", "计划秒数", "累计暂停秒数",
        "是否完成", "是否补录", "备注", "关联对象",
    )

    private val fmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun export(records: List<FocusRecord>, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        appendLine(HEADER.joinToString(",") { escape(it) })
        records.forEach { r -> appendLine(rowOf(r, zone)) }
    }

    private fun rowOf(r: FocusRecord, zone: ZoneId): String = listOf(
        r.id.toString(),
        time(r.startedAt, zone),
        if (r.endedAt > 0) time(r.endedAt, zone) else "",
        r.phase.label,
        r.tagName,
        r.tagId?.toString() ?: "",
        r.placeKind,
        r.placeDetail,
        r.actualSeconds.toString(),
        r.plannedSeconds.toString(),
        (r.pausedTotalMs / 1000L).toString(),
        if (r.completed) "是" else "否",
        if (r.isBackfilled) "是" else "否",
        r.note,
        r.contextRef,
    ).joinToString(",") { escape(it) }

    private fun time(epochMs: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(epochMs).atZone(zone).format(fmt)

    /** 含逗号/引号/CR/LF 的字段加引号，内部引号翻倍（RFC 4180） */
    private fun escape(field: String): String =
        if (field.contains(',') || field.contains('"') || field.contains('\n') || field.contains('\r')) {
            "\"" + field.replace("\"", "\"\"") + "\""
        } else {
            field
        }
}
