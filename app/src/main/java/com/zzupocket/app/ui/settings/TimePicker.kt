package com.zzupocket.app.ui.settings

import android.app.TimePickerDialog
import android.content.Context

/**
 * 系统自带的时分选择对话框（24 小时制）。
 *
 * 时刻统一用「当天第几分钟」进出，跟 [com.zzupocket.app.domain.UiPrefs] 里存分钟数的口径一致，
 * 省得每个设置页各自把 8 点 40 拆成两个字段。
 */
internal fun pickTimeOfDay(context: Context, initialMinute: Int, onPick: (Int) -> Unit) {
    val hour = (initialMinute / 60).coerceIn(0, 23)
    val minute = (initialMinute % 60).coerceIn(0, 59)
    TimePickerDialog(context, { _, h, m -> onPick(h * 60 + m) }, hour, minute, true).show()
}
