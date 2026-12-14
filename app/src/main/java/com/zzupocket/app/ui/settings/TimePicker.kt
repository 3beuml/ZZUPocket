package com.zzupocket.app.ui.settings

import android.app.TimePickerDialog
import android.content.Context
import com.zzupocket.app.domain.formatMinuteOfDay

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

/**
 * 档位当前时刻的展示文案（列表行右侧按钮用）。
 *
 * [effectiveMinute] 是「实际会响的时刻」——用户没设过时由课表推导出来，
 * 所以即使设置里存的是 null，界面也能显示一个具体时间。
 */
internal fun wakeValueLabel(effectiveMinute: Int?): String =
    effectiveMinute?.let { formatMinuteOfDay(it) } ?: "未定"

/**
 * 档位当前设置的说明文案（列表行副标题用）。
 *
 * @param isDefault true 表示时刻是按「课前 30 分钟」自动算的，还没被用户改过
 */
internal fun wakeSummaryLabel(
    enabled: Boolean,
    effectiveMinute: Int?,
    isDefault: Boolean,
): String = when {
    !enabled -> "已关闭"
    effectiveMinute == null -> "上课时间未知，暂不排闹钟"
    isDefault -> "默认 ${formatMinuteOfDay(effectiveMinute)}（课前 30 分钟）· 点击可改"
    else -> "${formatMinuteOfDay(effectiveMinute)} 起床"
}
