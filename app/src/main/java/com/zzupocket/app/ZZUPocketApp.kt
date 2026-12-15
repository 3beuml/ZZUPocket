package com.zzupocket.app

import android.app.Application
import android.os.Build
import com.zzupocket.app.core.log.CrashCapture
import com.zzupocket.app.core.log.RollingLog
import com.zzupocket.app.data.work.EnergySamplingWorker
import com.zzupocket.app.reminder.ClassReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ZZUPocketApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()

        // 最先装崩溃捕获与日志：后面任何初始化出错都能留下现场。
        // 两者都只写本机，不联网不上报；用户报障时在诊断页主动导出。
        RollingLog.init(filesDir)
        CrashCapture.install()

        // 每次启动记一条。这不只是「留个时间戳」：
        //  1. 日志的其它接入点全是失败路径（接口失败、闹钟失败、崩溃），
        //     正常使用时一条都不会产生 —— 用户点「导出日志」只会看到「还没有日志」，
        //     功能等于摆设，也没法自证它工作；
        //  2. 用户报障时，第一条就能确认「哪个版本、什么设备、什么时候启动的」，
        //     比追问「你装的哪版」可靠得多。
        RollingLog.event(
            "App",
            "启动 v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) " +
                "设备=${Build.MANUFACTURER}/${Build.MODEL} " +
                "Android=${Build.VERSION.SDK_INT}",
        )

        AppGraph.init(this)
        AppGraph.pomodoroNotifications.ensureChannels()
        AppGraph.classReminderNotifications.ensureChannel()
        AppGraph.automationNotifications.ensureChannels()

        // 课程提醒：启动时重排一次（闹钟可能被 ROM 清掉、课表可能在别处更新过）。
        // 开关默认关；关着的时候 reschedule 只会撤销旧闹钟，不留任何后台唤醒。
        ClassReminderScheduler.rescheduleAsync(this)
        // 起床 / 预告 / 免打扰：同上，且开关默认关。
        com.zzupocket.app.automation.AutomationScheduler.rescheduleAsync(this)

        // 电量定时采样：学校不给历史用电量，只能靠按点采样差分算（尽力而为）
        EnergySamplingWorker.schedule(this)

        // 番茄钟可能在上一轮进程里就被杀了 —— 启动时把状态接回来。
        // 剩余时间是用墙钟算的，所以"接回来"之后不用做任何补偿。
        appScope.launch {
            runCatching { AppGraph.pomodoroEngine.restore() }
        }
    }
}
