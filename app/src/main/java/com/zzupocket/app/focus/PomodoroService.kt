package com.zzupocket.app.focus

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.zzupocket.app.MainActivity
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.ui.focus.SubjectPickerBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 番茄钟前台服务。
 *
 * 只用它做两件事：让系统别在后台把进程回收掉，以及把常驻通知显示出来。
 * **计时逻辑完全不在这里** —— 时间由墙钟算，服务被杀也只是通知没了，
 * 重新打开 App 后剩余时间照旧正确。
 */
class PomodoroService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing: Job? = null
    private var foregroundStarted = false

    private val engine get() = AppGraph.pomodoroEngine
    private val notifier get() = AppGraph.pomodoroNotifications

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifier.ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> engine.pause()
            ACTION_RESUME -> engine.resume()
            ACTION_STOP -> engine.stop()
            // A1b：ACTION_SKIP / ACTION_NEXT / ACTION_BREAK_DONE 已随阶段机删除。
            // 它们都以"下一段可能是休息"为前提，休息段不再可能产生后语义消失。
            ACTION_CHANGE_SUBJECT -> {
                // 拉起计时页并展开科目选择（4.7）；选择器在 App 内做
                SubjectPickerBus.requestOpen()
                runCatching {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            }
            ACTION_SYNC -> Unit // 只是把服务叫起来（比如进程恢复后）
        }

        val snapshot = engine.state.value
        if (snapshot.idle) {
            // 已经空闲了（比如"结束"按钮点完）：前台服务没有存在的意义。
            // ⚠️ 在 startForeground 之前 stopSelf 是允许的，系统只在"迟迟不调 startForeground"时才报错。
            stopSelfSafely()
            return START_NOT_STICKY
        }

        if (!foregroundStarted) {
            val notification = notifier.buildTimerNotification(
                snapshot = snapshot.snapshot,
                remainingSeconds = snapshot.remainingSeconds,
                elapsedSeconds = snapshot.elapsedSeconds,
                running = snapshot.running,
            )
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    PomodoroNotifications.NOTIF_ID_TIMER,
                    notification,
                    type,
                )
            }
            foregroundStarted = true
        }

        if (observing == null) {
            observing = scope.launch {
                var lastRendered: String? = null
                engine.state.collect { ui ->
                    if (ui.idle) {
                        stopSelfSafely()
                        return@collect
                    }
                    // 运行中：通知走系统 chronometer 正计时（见 PomodoroNotifications），
                    // 秒数变化**不触发通知重写**——只在运行状态/阶段/段落/到点标记变了才更新；
                    // 暂停时已用时长冻结，指纹含秒数（同样只在变化时更新）。
                    val fingerprint = if (ui.running) {
                        "run|${ui.phase}|${ui.snapshot.tagName}|${ui.snapshot.plannedSeconds}|" +
                            "${ui.snapshot.endless}|${ui.snapshot.endNotified}|${ui.snapshot.placeKind}"
                    } else {
                        "pause|${ui.elapsedSeconds}|${ui.phase}|" +
                            "${ui.snapshot.tagName}|${ui.snapshot.plannedSeconds}|" +
                            "${ui.snapshot.endless}|${ui.snapshot.endNotified}|${ui.snapshot.placeKind}"
                    }
                    if (fingerprint == lastRendered) return@collect
                    lastRendered = fingerprint

                    val notification = notifier.buildTimerNotification(
                        snapshot = ui.snapshot,
                        remainingSeconds = ui.remainingSeconds,
                        elapsedSeconds = ui.elapsedSeconds,
                        running = ui.running,
                    )
                    if (!foregroundStarted) {
                        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        } else {
                            0
                        }
                        runCatching {
                            ServiceCompat.startForeground(
                                this@PomodoroService,
                                PomodoroNotifications.NOTIF_ID_TIMER,
                                notification,
                                type,
                            )
                        }
                        foregroundStarted = true
                    } else {
                        runCatching {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                                ContextCompat.checkSelfPermission(
                                    this@PomodoroService,
                                    android.Manifest.permission.POST_NOTIFICATIONS,
                                ) == PackageManager.PERMISSION_GRANTED
                            ) {
                                NotificationManagerCompat.from(this@PomodoroService)
                                    .notify(PomodoroNotifications.NOTIF_ID_TIMER, notification)
                            }
                        }
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    private fun stopSelfSafely() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        foregroundStarted = false
        stopSelf()
    }

    override fun onDestroy() {
        observing?.cancel()
        observing = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SYNC = "com.zzupocket.app.focus.SYNC"
        const val ACTION_PAUSE = "com.zzupocket.app.focus.PAUSE"
        const val ACTION_RESUME = "com.zzupocket.app.focus.RESUME"
        const val ACTION_STOP = "com.zzupocket.app.focus.STOP"
        const val ACTION_CHANGE_SUBJECT = "com.zzupocket.app.focus.CHANGE_SUBJECT"
        // A1b：ACTION_SKIP / ACTION_NEXT / ACTION_BREAK_DONE 三个常量已删。
        // 旧版本发出去的通知里可能还挂着这些 action，但通知会随 App 更新重建，
        // 且 onStartCommand 对未知 action 是 no-op，不会崩。
    }
}
