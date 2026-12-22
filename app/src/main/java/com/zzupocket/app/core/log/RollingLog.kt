package com.zzupocket.app.core.log

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 落盘滚动日志。
 *
 * ## 为什么需要它
 *
 * 项目之前只有 `Log.*` 走 logcat —— 用户报「闪退 / 一直转圈」时，开发侧拿不到现场：
 * logcat 需要连着电脑，用户在外面遇到问题，一次进程重启就把证据冲掉了。
 * 而且本项目承诺「不采集、不上报」，不能接 Crashlytics 这类三方，只能自己写。
 *
 * ## 边界（重要）
 *
 * - **只写本机**，不联网、不上传；由用户主动在设置里导出。
 * - **写盘前强制脱敏**：令牌、cookie、Authorization、学号、手机号一律抹掉；
 *   完整房间 ID 只抹房号（楼栋和层级留着排查用）。
 *   脱敏做在这一层而不是调用方，是为了将来加日志时不会漏。
 * - 单个文件上限 [MAX_BYTES]，超过就轮转，最多保留 [MAX_FILES] 个，总占用可控。
 * - 超过 [RETENTION_DAYS] 天自动清空。
 *
 * ## 用法
 *
 * 关键路径（接口失败、刷新、闹钟、免打扰、崩溃）用 [event]；
 * 普通 debug 输出仍走 `Log.*`，不落盘 —— 151 处 `Log.d` 全落盘只会淹没真正的信息。
 */
object RollingLog {

    private const val TAG = "RollingLog"

    /** 单文件上限：512 KB。够放几天的关键事件，也不至于占用户空间 */
    private const val MAX_BYTES = 512L * 1024L

    /** 保留几个文件（当前 + 1 个历史） */
    private const val MAX_FILES = 2

    /** 超过这个天数就整批清掉 */
    private const val RETENTION_DAYS = 7L

    private const val DIR_NAME = "logs"
    private const val BASE_NAME = "app.log"

    private val timeFmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    @Volatile
    private var dir: File? = null

    /**
     * 初始化。在 [android.app.Application.onCreate] 里调一次。
     *
     * 拿不到目录（外部存储不可用等）时静默降级为「只写 logcat」，不影响 App 运行。
     */
    fun init(filesDir: File) {
        runCatching {
            val target = File(filesDir, DIR_NAME)
            if (!target.exists()) target.mkdirs()
            dir = target
            pruneOld()
        }.onFailure { Log.w(TAG, "日志目录初始化失败，将只写 logcat", it) }
    }

    /** 记一条关键事件。任何异常都不允许影响业务。 */
    fun event(tag: String, message: String) {
        append("I", tag, message, null)
    }

    /** 记一条关键事件，附带异常堆栈。 */
    fun event(tag: String, message: String, throwable: Throwable?) {
        append("E", tag, message, throwable)
    }

    /** 记一条崩溃。与 [event] 同一出口，单独开一个名字让导出时好筛。 */
    fun crash(tag: String, throwable: Throwable) {
        append("C", tag, "未捕获异常", throwable)
    }

    /** 日志目录（导出时用）。未初始化返回 null。 */
    fun logDir(): File? = dir

    /** 当前日志文件（导出时优先给这个）。 */
    fun currentFile(): File? = dir?.let { File(it, BASE_NAME) }?.takeIf { it.exists() }

    /** 历史日志文件（轮转出来的），导出时一并打包。 */
    fun archivedFiles(): List<File> =
        dir?.listFiles { f -> f.name.startsWith("$BASE_NAME.") }?.sortedBy { it.name }.orEmpty()

    /** 全部日志文件，按时间从旧到新。 */
    fun allFiles(): List<File> = archivedFiles() + listOfNotNull(currentFile())

    /** 用户主动「清空日志」时调用。 */
    fun clear() {
        runCatching { dir?.listFiles()?.forEach { it.delete() } }
    }

    // ── 内部实现 ────────────────────────────────────────────────────

    private fun append(level: String, tag: String, message: String, throwable: Throwable?) {
        // logcat 始终写一份：开发时连电脑仍然方便
        if (throwable != null) {
            Log.println(levelPriority(level), tag, message + "\n" + Log.getStackTraceString(throwable))
        } else {
            Log.println(levelPriority(level), tag, message)
        }

        val target = dir ?: return
        runCatching {
            val sanitized = sanitize(message)
            val sb = StringBuilder()
            sb.append(timeFmt.format(Date()))
                .append(' ').append(level)
                .append(' ').append(tag)
                .append(": ").append(sanitized)
            if (throwable != null) {
                sb.append('\n').append(sanitize(Log.getStackTraceString(throwable)))
            }
            sb.append('\n')

            val file = File(target, BASE_NAME)
            if (file.exists() && file.length() + sb.length > MAX_BYTES) {
                rotate(target, file)
            }
            file.appendText(sb.toString())
        }.onFailure { Log.w(TAG, "写日志失败", it) }
    }

    /** 当前文件 → app.log.1，旧的 .1 → .2，最多保留 MAX_FILES 个。 */
    private fun rotate(target: File, current: File) {
        for (i in MAX_FILES - 1 downTo 1) {
            val from = File(target, "$BASE_NAME.$i")
            if (from.exists()) {
                val to = File(target, "$BASE_NAME.${i + 1}")
                from.renameTo(to)
            }
        }
        current.renameTo(File(target, "$BASE_NAME.1"))
    }

    /** 超过保留天数的文件直接删掉。 */
    private fun pruneOld() {
        val target = dir ?: return
        val cutoff = System.currentTimeMillis() - RETENTION_DAYS * 24 * 3600 * 1000L
        target.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) {
                runCatching { f.delete() }
            }
        }
    }

    private fun levelPriority(level: String): Int = when (level) {
        "E", "C" -> Log.ERROR
        "W" -> Log.WARN
        "D" -> Log.DEBUG
        else -> Log.INFO
    }

    // ── 脱敏 ────────────────────────────────────────────────────────

    /**
     * 写盘前脱敏。
     *
     * 这里使用「宽松匹配」而不是精确解析：宁可多抹一些，也不能把令牌写进文件。
     * 行内出现的敏感片段会替换成 `***`。
     */
    internal fun sanitize(text: String): String {
        var out = text
        // 顺序很重要：先抹「Bearer <令牌>」这整段，再处理 Authorization 头。
        // 反过来的话 `authorization\s*[:=]\s*(\S+)` 只会吃掉 "Bearer" 这一个词，
        // 后面的令牌反而留在原文里（这条是写测试时才发现的）。
        out = out.replace(
            Regex("(?i)\\bbearer\\s+[A-Za-z0-9._\\-]{6,}"),
            "bearer ***",
        )
        // Authorization: xxx / 其它任意 scheme 的凭据头
        out = out.replace(
            Regex("(?i)(authorization\\s*[:=]\\s*)(\\S+(?:\\s+\\S+)?)"),
            "$1***",
        )
        out = out.replace(
            Regex("(?i)\\b(token|cookie|password|pwd|secret|ticket|session)\\b\\s*[:=]\\s*(\"?)([^\\s,;&\"\\]}]+)"),
            "$1=***",
        )
        // JWT：eyJ 开头的三段式
        out = out.replace(Regex("eyJ[A-Za-z0-9_\\-]{6,}\\.[A-Za-z0-9_\\-]{6,}\\.[A-Za-z0-9_\\-]{6,}"), "***JWT***")
        // 12 位学号（本项目学号口径）
        out = out.replace(Regex("\\b20\\d{10}\\b"), "***学号***")
        // 11 位手机号
        out = out.replace(Regex("\\b1[3-9]\\d{9}\\b"), "***手机号***")
        // 完整房间 ID（area-building--level-room，如 99-16--31-101）：最后一段能定位到具体宿舍，抹掉；
        // 楼栋和层级留着 —— 排查"哪个片区的接口不对"靠它们。老版本的短房间号（纯数字）不受影响
        out = out.replace(Regex("(\\d+-\\d+--\\d+-)\\d+"), "$1***")
        return out
    }
}
