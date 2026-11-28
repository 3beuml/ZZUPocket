package com.zzupocket.app.ui.focus

import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * 通知栏「换科目」→ 拉起计时页并自动展开科目选择（4.7）。
 * 前台服务与 Compose 之间最省事的一次性信号。
 */
object SubjectPickerBus {
    val openRequest = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun requestOpen() {
        openRequest.tryEmit(Unit)
    }
}
