package com.zzupocket.app.ui.diag

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.zzupocket.app.core.log.RollingLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「导出诊断日志」：把本机滚动日志打包成一个 txt，交给系统分享面板。
 *
 * 设计边界：
 * - 日志本身在 filesDir/logs（用户不主动导出就一直在本机）；
 * - 导出时复制一份到 cacheDir/diag_logs 再经 FileProvider 分享，避免直接把内部文件路径暴露出去；
 * - 用户看到的是系统分享面板，自己选择发给谁 —— App 不联网、不上传。
 */
object DiagLogExporter {

    private const val AUTHORITY_SUFFIX = ".diagfiles"

    /**
     * 导出并唤起分享面板。
     *
     * @return 导出成功返回 true；没有日志或无分享目标时返回 false 并提示原因。
     */
    fun share(context: Context): Boolean {
        val files = RollingLog.allFiles()
        if (files.isEmpty()) {
            Toast.makeText(context, "还没有日志：遇到问题后再来导出", Toast.LENGTH_SHORT).show()
            return false
        }

        val outFile = runCatching { buildExportFile(context, files) }.getOrNull()
        if (outFile == null) {
            Toast.makeText(context, "打包日志失败", Toast.LENGTH_SHORT).show()
            return false
        }

        val uri: Uri = runCatching {
            FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, outFile)
        }.getOrElse {
            Toast.makeText(context, "无法授权文件访问", Toast.LENGTH_SHORT).show()
            return false
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "ZZUPocket 诊断日志")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "导出诊断日志").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrElse {
            Toast.makeText(context, "没有可用的分享方式", Toast.LENGTH_SHORT).show()
            false
        }
    }

    /** 清空本机日志（用户隐私考虑：可以随时抹掉）。 */
    fun clear(context: Context) {
        RollingLog.clear()
        // 导出的临时副本也一并清掉
        runCatching { exportDir(context).listFiles()?.forEach { it.delete() } }
        Toast.makeText(context, "已清空日志", Toast.LENGTH_SHORT).show()
    }

    /** 当前日志占用（给界面显示一行说明用）。 */
    fun sizeText(): String {
        val bytes = RollingLog.allFiles().sumOf { it.length() }
        return when {
            bytes <= 0 -> "暂无日志"
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
        }
    }

    private fun exportDir(context: Context): File = File(context.cacheDir, "diag_logs").apply { mkdirs() }

    private fun buildExportFile(context: Context, sources: List<File>): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(exportDir(context), "zzupocket-log-$stamp.txt")
        out.bufferedWriter().use { w ->
            w.write("ZZUPocket 诊断日志\n")
            w.write("导出时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
            w.write(
                "设备：${Build.MANUFACTURER}/${Build.MODEL}  " +
                    "Android ${Build.VERSION.SDK_INT}  " +
                    "App ${appVersion(context)}\n",
            )
            w.write("说明：本文件只含关键事件与崩溃堆栈；令牌、cookie、学号、手机号已在写盘前脱敏。\n")
            w.write("=".repeat(60) + "\n\n")
            sources.forEach { f ->
                w.write("──── ${f.name} ────\n")
                runCatching { w.write(f.readText()) }
                w.write("\n")
            }
        }
        return out
    }

    private fun appVersion(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        "${info.versionName}($code)"
    }.getOrDefault("unknown")
}
