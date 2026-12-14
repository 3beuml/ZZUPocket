package com.zzupocket.app.automation

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.WakeDayPart
import com.zzupocket.app.domain.WakeTier
import com.zzupocket.app.domain.WakeTierSetting
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 起床闹钟的**纯计算层**：按**上午 / 下午 / 晚上**分别判定"该时段最早一节课"，
 * 各自算出该不该响、几点响。
 *
 * 为什么分开：只取"全天最早"会让下午/晚上的课被上午的课盖掉 —— 有早课的日子，
 * 午休后赶下午课、晚上赶晚课的起床点就永远排不出来。三个时段各有独立档位与时刻。
 *
 * 无 Android 依赖，跨周、假期、考试日、多档位、时段划分全部能在 JVM 单测里覆盖。
 */
object WakePlanner {

    /** 一次起床计划：时刻 + 来源（课程档位 / 考试）+ 时段，外加通知文案信息。 */
    data class Plan(
        val date: LocalDate,
        val part: WakeDayPart,
        /** 响铃时刻（epoch 毫秒，本地时区） */
        val wakeAt: Long,
        /** 命中的课表档位；考试早于课上时可为 null */
        val tier: WakeTier?,
        /** 是否由考试触发 */
        val fromExam: Boolean,
        /** 触发者标题：考试名或首节课名 */
        val title: String,
        /** 触发者时刻文案 */
        val timeText: String,
        /** 触发者地点 */
        val place: String,
    )

    /**
     * 计算某天**每个时段**的起床计划。某时段没有课、也没有考试，或命中的档位关着，则该时段无条目。
     *
     * @param sessions 当天全部课程（本科 + 研究生已合并）
     * @param exams 全部待考安排（可空；这里按 date 过滤）
     * @param periods 节次字典（indexNo → Period），用于把节次翻成时刻文案
     * @param tiers 五档设置
     * @param examWakeEnabled 考试日是否单独响
     * @param examLeadMinutes 考试日提前多久起（默认 60）
     */
    fun plansFor(
        date: LocalDate,
        sessions: List<Session>,
        exams: List<Exam>,
        periods: Map<Int, Period>,
        tiers: Map<WakeTier, WakeTierSetting>,
        examWakeEnabled: Boolean,
        examLeadMinutes: Int,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<WakeDayPart, Plan> {
        val valid = sessions.filter { it.startUnit in 1..10 }
        val out = LinkedHashMap<WakeDayPart, Plan>()

        for (part in WakeDayPart.entries) {
            // ① 该时段最早的课：落在哪个节次档，就套哪档设置
            val earliest = valid
                .filter { WakeTier.of(it.startUnit)?.part == part }
                .minByOrNull { it.startUnit }
            val tier = earliest?.let { WakeTier.of(it.startUnit) }
            val classWakeAt: Long? = tier?.let { t ->
                val setting = tiers[t]
                if (setting != null && setting.enabled) {
                    wakeMinuteFor(setting, earliest, periods)?.let { epochOf(date, it, zone) }
                } else {
                    null
                }
            }
            // ② 该时段的考试：按「考试开始 − 提前量」单独排，不套节次档
            val exam = if (examWakeEnabled) {
                exams.filter { it.date == date && it.startTime != null && partOfExam(it.startTime!!) == part }
                    .minByOrNull { it.startTime!! }
            } else {
                null
            }
            val examWakeAt: Long? = exam?.let {
                val startMin = it.startTime!!.toSecondOfDay() / 60
                epochOf(date, (startMin - examLeadMinutes).coerceIn(0, 1439), zone)
            }

            // 该时段若课与考试都有，取更早的那个作为起床点
            val wakeAt = listOfNotNull(classWakeAt, examWakeAt).minOrNull() ?: continue
            val fromExam = examWakeAt != null && (classWakeAt == null || examWakeAt <= classWakeAt)

            // 文案取触发者：考试更早就写考试，否则写首节课
            val title: String
            val timeText: String
            val place: String
            if (fromExam) {
                title = exam!!.displayTitle
                timeText = "%02d:%02d".format(exam.startTime!!.hour, exam.startTime!!.minute)
                place = exam.placeAndSeat.orEmpty()
            } else {
                title = earliest?.courseName.orEmpty()
                timeText = earliest?.let { s -> periods[s.startUnit]?.startText ?: s.startTime.orEmpty() }.orEmpty()
                place = earliest?.roomText ?: earliest?.campusText.orEmpty()
            }

            out[part] = Plan(
                date = date,
                part = part,
                wakeAt = wakeAt,
                tier = tier,
                fromExam = fromExam,
                title = title,
                timeText = timeText,
                place = place,
            )
        }
        return out
    }

    /** 考试开始时刻落在哪个时段：12 点前算上午，18 点前算下午，其余算晚上。 */
    fun partOfExam(time: LocalTime): WakeDayPart = when {
        time.hour < 12 -> WakeDayPart.MORNING
        time.hour < 18 -> WakeDayPart.AFTERNOON
        else -> WakeDayPart.EVENING
    }

    /**
     * 算出该档的起床分钟数（当天第几分钟）。
     *
     * 用户设过就用他设的具体时刻；没设过则按默认规则算：
     * 该时段最早一节课的开始时刻往前 [WakeTierSetting.DEFAULT_LEAD_MINUTES] 分钟。
     *
     * 课程开始时刻从节次字典取，取不到就退回课程自带的 `startTime` 字符串；
     * 两者都拿不到则返回 null（不排这次闹钟，宁可不响也不要瞎猜一个时刻）。
     */
    internal fun wakeMinuteFor(
        setting: WakeTierSetting,
        session: Session?,
        periods: Map<Int, Period>,
    ): Int? {
        // 用户手动设过时刻 → 用他的，不再随课表变
        setting.minuteOfDay?.let { return it }

        // 没设过 → 该课时间往前 30 分钟
        val courseStartMin = session?.let { s ->
            periods[s.startUnit]?.let { it.startTime / 100 * 60 + it.startTime % 100 }
                ?: parseHhmmToMinute(s.startTime)
        } ?: return null

        // 提前量可能跨到前一天（课 00:20 开始、提前 30 分钟）→ 夹到当天 0 点，宁可早响也别漏
        return (courseStartMin - WakeTierSetting.DEFAULT_LEAD_MINUTES).coerceIn(0, 1439)
    }

    /** "08:00" / "8:00" → 480；解析不出来返回 null。 */
    private fun parseHhmmToMinute(text: String?): Int? {
        val raw = text?.trim().orEmpty()
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(raw) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: return null
        val mm = m.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || mm !in 0..59) return null
        return h * 60 + mm
    }

    internal fun epochOf(date: LocalDate, minuteOfDay: Int, zone: ZoneId): Long =
        date.atStartOfDay(zone).plusMinutes(minuteOfDay.toLong()).toInstant().toEpochMilli()
}
