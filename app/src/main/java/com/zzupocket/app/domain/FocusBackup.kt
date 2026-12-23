package com.zzupocket.app.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 学习记录的本地版本化备份（P2-A）。
 *
 * 只做序列化/校验，不碰数据库：[FocusBackupData] 是落进 JSON 的 DTO，
 * 与 Room 实体分开——这样备份格式独立于表结构，未来改表不会悄悄改坏旧备份。
 *
 * 备份包含：格式版本、导出时间、应用版本、时区、科目标签（含颜色/归档/排序/创建时间）、
 * 全部学习记录（含起止、实际秒数、暂停、计划、科目、地点、备注、补录标记、序号、关联对象）。
 * 进行中的记录（endedAt = 0）也原样带上，不在这里替用户收尾。
 *
 * 恢复采用「整体替换」语义：先校验、再让用户确认，写入前另存当前数据快照。
 */
object FocusBackup {

    const val CURRENT_SCHEMA_VERSION = 1
    const val MIME = "application/json"
    const val FILE_PREFIX = "zzupocket_focus_backup_"

    @Serializable
    data class FocusBackupData(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val exportedAt: Long,
        val appVersion: String,
        val zoneId: String,
        val tags: List<TagBackup> = emptyList(),
        val records: List<RecordBackup> = emptyList(),
    )

    @Serializable
    data class TagBackup(
        val id: Long,
        val name: String,
        val colorArgb: Int = 0,
        val archived: Boolean = false,
        val sortOrder: Int = 0,
        val createdAt: Long = 0,
    )

    @Serializable
    data class RecordBackup(
        val id: Long,
        val tagId: Long? = null,
        val tagName: String = "",
        val phase: String = "FOCUS",
        val startedAt: Long,
        val endedAt: Long = 0,
        val plannedSeconds: Int = 0,
        val actualSeconds: Int = 0,
        val completed: Boolean = false,
        val sequenceInDay: Int = 0,
        val note: String = "",
        val contextRef: String = "",
        val placeKind: String = "",
        val placeDetail: String = "",
        val isBackfilled: Boolean = false,
        val pausedTotalMs: Long = 0,
    )

    /** 校验失败原因（给界面显示用，不抛到用户脸上英文异常）。 */
    sealed class ParseError {
        data object NotJson : ParseError()
        data object UnsupportedVersion : ParseError()
        data object EmptyOrCorrupt : ParseError()
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(data: FocusBackupData): String = json.encodeToString(FocusBackupData.serializer(), data)

    /**
     * 解析备份文件文本。宽容未知字段（旧/新版本多出来的字段忽略），
     * 但版本号大于当前支持则拒绝；结构损坏返回 null。
     */
    fun decode(text: String): FocusBackupData? {
        val data = runCatching { json.decodeFromString(FocusBackupData.serializer(), text) }.getOrNull() ?: return null
        if (data.schemaVersion < 1 || data.schemaVersion > CURRENT_SCHEMA_VERSION) return null
        return data
    }

    /** 备份内容是否自洽：版本合法、记录时间非负、实际秒数非负、没有重复 id。 */
    fun validate(data: FocusBackupData): Boolean {
        if (data.schemaVersion !in 1..CURRENT_SCHEMA_VERSION) return false
        if (data.records.any { it.startedAt < 0 || it.endedAt < 0 }) return false
        if (data.records.any { it.actualSeconds < 0 || it.pausedTotalMs < 0 }) return false
        if (data.records.map { it.id }.toSet().size != data.records.size) return false
        if (data.tags.map { it.id }.toSet().size != data.tags.size) return false
        if (data.records.any { it.phase !in VALID_PHASES }) return false
        return true
    }

    private val VALID_PHASES = setOf("FOCUS", "SHORT_BREAK", "LONG_BREAK")

    /** 当前数据 → 备份 DTO。标签含排序/创建时间，由仓库层从 DAO 实体映射后传入。 */
    fun build(
        exportedAt: Long,
        appVersion: String,
        zoneId: String,
        tags: List<TagBackup>,
        records: List<RecordBackup>,
    ): FocusBackupData = FocusBackupData(
        schemaVersion = CURRENT_SCHEMA_VERSION,
        exportedAt = exportedAt,
        appVersion = appVersion,
        zoneId = zoneId,
        tags = tags,
        records = records,
    )
}
