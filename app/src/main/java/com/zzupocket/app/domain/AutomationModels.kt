package com.zzupocket.app.domain

/**
 * 一天里的时段。起床闹钟的"最早一节课"**按这三个时段分别判定**：
 * 上午有早课、下午有课、晚上有课，各自可以有自己的起床时刻（比如午休后赶下午课）。
 */
enum class WakeDayPart(val label: String) {
    MORNING("上午"),
    AFTERNOON("下午"),
    EVENING("晚上"),
}

/**
 * 起床闹钟的五个档位：按「当天该时段最早一节课」的起始节次归入。
 *
 * 为什么要按节次分档而不是按时钟：用户关心的是「第一节有课就早起、上午三四节才上课就晚起」，
 * 而每档具体几点起由用户自己设定（见 [WakeTierSetting.minuteOfDay]），
 * 这样换学期、换作息都不用改逻辑，只改时间。
 */
enum class WakeTier(
    val part: WakeDayPart,
    val startUnitFrom: Int,
    val startUnitTo: Int,
    val label: String,
) {
    T1_2(WakeDayPart.MORNING, 1, 2, "第 1-2 节"),
    T3_4(WakeDayPart.MORNING, 3, 4, "第 3-4 节"),
    T5_6(WakeDayPart.AFTERNOON, 5, 6, "第 5-6 节"),
    T7_8(WakeDayPart.AFTERNOON, 7, 8, "第 7-8 节"),
    T9_10(WakeDayPart.EVENING, 9, 10, "第 9-10 节");

    companion object {
        fun of(startUnit: Int): WakeTier? =
            entries.firstOrNull { startUnit in it.startUnitFrom..it.startUnitTo }
    }
}

/**
 * 一个档位的起床设置。
 *
 * [enabled] 与 [minuteOfDay] 都按档位独立：用户可以只让「第 1-2 节」响，
 * 也可以让第 5-6 节响而第 1-2 节不响（有早课但想赖床的取舍）。关着时该档不产生闹钟。
 */
data class WakeTierSetting(
    val enabled: Boolean = false,
    /**
     * 起床时刻：当天第几分钟（0 = 00:00，450 = 07:30）。
     *
     * **null 表示用户还没设过**，此时按默认规则算：该时段最早一节课的开始时刻往前 [DEFAULT_LEAD_MINUTES] 分钟。
     * 一旦用户手动改过，就存成具体时刻，不再随课表变（用户已经表达了明确意图）。
     */
    val minuteOfDay: Int? = null,
) {
    companion object {
        /** 默认提前量：课前 30 分钟 */
        const val DEFAULT_LEAD_MINUTES = 30
    }
}

/**
 * 五个档位的默认值：全部关闭，时刻未设（走「课前 30 分钟」的默认规则）。
 *
 * 不在这里写死 06:30 这类常量——每档默认时刻取决于用户自己课表里该时段第一节课几点，
 * 由 [com.zzupocket.app.automation.WakeDefaults] 在读到课表后算出来。
 */
fun defaultWakeTierSettings(): Map<WakeTier, WakeTierSetting> =
    WakeTier.entries.associateWith { WakeTierSetting() }

/** 分钟数 → "HH:mm"，给界面与通知文案共用。 */
fun formatMinuteOfDay(minuteOfDay: Int): String {
    val m = minuteOfDay.coerceIn(0, 1439)
    return "%02d:%02d".format(m / 60, m % 60)
}
