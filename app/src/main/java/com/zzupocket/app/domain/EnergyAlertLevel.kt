package com.zzupocket.app.domain

/**
 * 一路表计的余额该不该警示，以及统一叫法。
 *
 * 电费页、首页电费卡、桌面小组件三处必须用同一套词。以前欠费时首页和小组件写「已欠费」，
 * 电费页却写「还能用 0.0 天」—— 同一个余额，两种说法，用户不知道该信哪个。
 */
enum class EnergyAlertLevel(val label: String) {
    /** 正常，或者没有读数 */
    NORMAL(""),

    /** 余额低于偏低阈值（还没欠费）。阈值见 [EnergyStats.LOW_KWH] */
    LOW("电量偏低"),

    /** 余额是负数：学校那边记着欠费 */
    ARREARS("已欠费"),
    ;

    fun alerts(): Boolean = this != NORMAL
}

/** 余额（度）→ 警示级别。欠费优先于偏低；没有读数不警示 */
fun energyAlertLevel(kwh: Double?): EnergyAlertLevel = when {
    kwh == null -> EnergyAlertLevel.NORMAL
    kwh < 0 -> EnergyAlertLevel.ARREARS
    kwh < EnergyStats.LOW_KWH -> EnergyAlertLevel.LOW
    else -> EnergyAlertLevel.NORMAL
}
