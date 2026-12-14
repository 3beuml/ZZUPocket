package com.zzupocket.app.core.log

import android.os.Build
import android.os.Process
import android.util.Log

/**
 * 未捕获异常兜底：把崩溃堆栈写进 [RollingLog]，然后交给原来的处理器。
 *
 * ## 为什么值得单独做
 *
 * 用户报「闪退」时，如果日志里什么都没有，开发侧只能靠猜。这里在进程死之前抢一步，
 * 把「机型 + 系统版本 + App 版本 + 堆栈」落到本机文件；用户下次打开 App 就能在
 * 诊断页导出给我们。全程不联网、不上报。
 *
 * ## 注意
 *
 * - **必须调用原来的处理器**：否则系统收不到崩溃，ANR / 应用无响应提示会不正常，
 *   也可能影响厂商的崩溃统计（用户主动上报的那种）。
 * - 写文件是同步的：崩溃时进程随时会死，异步写大概率丢。所以 [RollingLog] 用
 *   `appendText` 直接写，不投递到协程。
 */
object CrashCapture {

    private const val TAG = "CrashCapture"

    @Volatile
    private var installed = false

    /** 在 Application.onCreate 里调一次。重复调用无副作用。 */
    fun install() {
        if (installed) return
        installed = true

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                RollingLog.event(
                    TAG,
                    "崩溃 —— app=${appVersion()} device=${Build.MANUFACTURER}/${Build.MODEL} " +
                        "android=${Build.VERSION.SDK_INT} thread=${thread.name}",
                )
                RollingLog.crash(TAG, throwable)
            }.onFailure { Log.w(TAG, "记录崩溃失败", it) }

            // 一定要还给原来的处理器，否则系统层面的崩溃处理会被我们打断
            previous?.uncaughtException(thread, throwable)
                ?: run {
                    Process.killProcess(Process.myPid())
                    @Suppress("KotlinConstantConditions")
                    kotlin.system.exitProcess(10)
                }
        }
        Log.i(TAG, "崩溃捕获已安装")
    }

    private fun appVersion(): String = runCatching {
        val pkg = com.zzupocket.app.AppGraph.appContextOrNull()?.packageManager
            ?: return@runCatching "unknown"
        val info = pkg.getPackageInfo(
            com.zzupocket.app.AppGraph.appContextOrNull()!!.packageName,
            0,
        )
        "${info.versionName}(${if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()})"
    }.getOrDefault("unknown")
}
