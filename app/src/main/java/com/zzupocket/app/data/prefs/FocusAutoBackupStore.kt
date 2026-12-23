package com.zzupocket.app.data.prefs

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 恢复前自动快照的本地存储（P2-A 补充：把「恢复前快照」真正落盘）。
 *
 * 每次确认恢复前，把当前全部学习记录 + 标签写成一份 JSON 留在 App 私有目录
 * （`filesDir/focus_backup_auto/`），最多保留 [MAX_KEEP] 份；用户可以在备份页
 * 选任意一份再走一次「校验 → 确认 → 恢复」回滚回去。
 *
 * 与用户主动导出的备份（SAF 文件）分开：这里不经过系统文件选择器、只在本机；
 * 该目录已在 backup_rules.xml / data_extraction_rules.xml 里排除，不进系统云备份或换机迁移。
 * 文件名带毫秒时间戳避免同一秒内互相覆盖。
 */
class FocusAutoBackupStore(
    private val dir: File,
    private val maxKeep: Int = MAX_KEEP,
) {

    /** 一份自动快照的元信息（不含内容，列表用）。 */
    data class Snapshot(
        val name: String,
        val savedAt: Long,
        val sizeBytes: Long,
    )

    /** 写入一份快照；返回元信息，失败（磁盘满/目录不可写等）返回 null。 */
    fun save(text: String, now: Long): Snapshot? {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val name = fileNameFor(now)
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            val target = File(dir, name)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            prune()
            Snapshot(name = name, savedAt = target.lastModified(), sizeBytes = target.length())
        }.getOrNull()
    }

    /** 列出自动快照，新的在前。只认本类写出的文件名，不碰目录里其他文件。 */
    fun list(): List<Snapshot> {
        val files = dir.listFiles { file ->
            file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX)
        } ?: return emptyList()
        return files.sortedByDescending { it.name }
            .map { Snapshot(name = it.name, savedAt = it.lastModified(), sizeBytes = it.length()) }
    }

    /** 读取某份快照内容；文件名必须来自 [list] 的合法名字（防路径穿越）。 */
    fun read(name: String): String? {
        if (!isValidName(name)) return null
        val file = File(dir, name)
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun prune() {
        val files = dir.listFiles { file ->
            file.isFile && file.name.startsWith(PREFIX) && file.name.endsWith(SUFFIX)
        } ?: return
        files.sortedByDescending { it.name }.drop(maxKeep).forEach { it.delete() }
    }

    private fun isValidName(name: String): Boolean =
        name.startsWith(PREFIX) && name.endsWith(SUFFIX) && File(name).name == name

    companion object {
        const val MAX_KEEP = 5
        const val PREFIX = "focus_auto_before_restore_"
        const val SUFFIX = ".json"

        private val NAME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")

        fun fileNameFor(now: Long): String {
            val stamp = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).format(NAME_FMT)
            return "$PREFIX$stamp$SUFFIX"
        }
    }
}
