package com.zzupocket.app.automation

import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.repo.TodayTimetable
import com.zzupocket.app.domain.WakeDayPart
import com.zzupocket.app.domain.WakeTier
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId

/**
 * 「下次起床」预览：下一个真正会响的起床闹钟，供闹铃设置页显示。
 *
 * 放在 automation 包里而不是界面里：要扫两周课表，属于数据侧的事，
 * ui 层不直接碰 data.repo（CI 的架构检查会拦）。
 */
object WakePreview {

    /**
     * 每档「实际会响的时刻」（当天第几分钟），供闹铃设置页显示。
     *
     * 用户没设过的档位按「该时段第一节课 − 30 分钟」推导——界面上因此能显示一个
     * 具体时间（如 `07:30`）而不是「未设」。推导不出来的档位不在结果里。
     *
     * 返回 [WakeTier] → 分钟数。
     */
    suspend fun effectiveMinutes(): Map<WakeTier, Int> {
        val prefs = AppGraph.uiPrefsStore.flow.first()
        val repo = AppGraph.scheduleRepository
        val periods = repo.periods().associateBy { it.indexNo }
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(zone).toLocalDate()

        val out = LinkedHashMap<WakeTier, Int>()
        // 用户设过的先用他的值填满
        for (tier in WakeTier.entries) {
            prefs.wakeTierSettings[tier]?.minuteOfDay?.let { out[tier] = it }
        }
        // 剩下的按「未来两周该档位第一节有课的课 − 30 分钟」推导
        for (offset in 0 until 14) {
            if (out.size == WakeTier.entries.size) break
            val date = today.plusDays(offset.toLong())
            val sessions = TodayTimetable.sessionsOn(repo, AppGraph.uiPrefsStore, date)
            for (tier in WakeTier.entries) {
                if (out.containsKey(tier)) continue
                val setting = prefs.wakeTierSettings[tier] ?: continue
                val earliest = sessions
                    .filter { WakeTier.of(it.startUnit) == tier }
                    .minByOrNull { it.startUnit }
                    ?: continue
                val minute = WakePlanner.wakeMinuteFor(setting, earliest, periods) ?: continue
                out[tier] = minute
            }
        }
        return out
    }

    /** 考试日闹铃预览（给设置页显示「下次考试日几点响」）。 */
    data class ExamWakePreview(
        val date: java.time.LocalDate,
        val wakeMinute: Int,
        val examTitle: String,
        val examStartText: String,
        val leadMinutes: Int,
    )

    /** 下一次会响的考试日闹铃；没有已排定考试或提前量已过返回 null。 */
    suspend fun nextExamWake(now: Long = System.currentTimeMillis()): ExamWakePreview? {
        val prefs = AppGraph.uiPrefsStore.flow.first()
        val exams = AppGraph.examRepository.cachedExams()
        val zone = ZoneId.systemDefault()
        val lead = prefs.examWakeLeadMinutes.coerceIn(0, 180)
        return exams.mapNotNull { exam ->
            val date = exam.date ?: return@mapNotNull null
            val start = exam.startTime ?: return@mapNotNull null
            val startMin = start.hour * 60 + start.minute
            val wakeMinute = (startMin - lead).coerceIn(0, 1439)
            val wakeAt = WakePlanner.epochOf(date, wakeMinute, zone)
            if (wakeAt <= now) return@mapNotNull null
            val startAt = date.atTime(start).atZone(zone).toInstant().toEpochMilli()
            if (startAt <= now) return@mapNotNull null
            ExamWakePreview(
                date = date,
                wakeMinute = wakeMinute,
                examTitle = exam.displayTitle,
                examStartText = formatExamStart(exam.startTime),
                leadMinutes = lead,
            ) to wakeAt
        }.minByOrNull { it.second }?.first
    }

    private fun formatExamStart(t: java.time.LocalTime?): String =
        t?.let { "%02d:%02d".format(it.hour, it.minute) }.orEmpty()

    /** 三个时段里最早的那次起床；未来两周都没有就返回 null。 */
    suspend fun describe(): String? {
        val prefs = AppGraph.uiPrefsStore.flow.first()
        val repo = AppGraph.scheduleRepository
        val periods = repo.periods().associateBy { it.indexNo }
        val exams = AppGraph.examRepository.cachedExams()
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

        fun describeNext(plans: Map<WakeDayPart, WakePlanner.Plan>): String? {
            val next = plans.values.filter { it.wakeAt > now }.minByOrNull { it.wakeAt } ?: return null
            val whenText = Instant.ofEpochMilli(next.wakeAt).atZone(zone)
            val label = when {
                next.fromExam -> "考试日"
                next.tier != null -> "${next.part.label} · 最早课在${next.tier.label}"
                else -> next.part.label
            }
            val cls = if (next.title.isNotBlank()) " · ${next.title}" else ""
            return "${whenText.monthValue}月${whenText.dayOfMonth}日 " +
                "${"%02d:%02d".format(whenText.hour, whenText.minute)} 起床（$label$cls）"
        }

        for (offset in 0 until 14) {
            val date = today.plusDays(offset.toLong())
            val sessions = TodayTimetable.sessionsOn(repo, AppGraph.uiPrefsStore, date)
            val plans = WakePlanner.plansFor(
                date = date,
                sessions = sessions,
                exams = exams,
                periods = periods,
                tiers = prefs.wakeTierSettings,
                examWakeEnabled = prefs.examWakeEnabled,
                examLeadMinutes = prefs.examWakeLeadMinutes,
                zone = zone,
            )
            describeNext(plans)?.let { return it }
        }
        // 与调度器同一口径：考试可能落在 14 天窗口外，这里也要补看
        if (prefs.examWakeEnabled) {
            val extraDates = exams.mapNotNull { it.date }
                .filter { it.isAfter(today.plusDays(13)) }
                .distinct()
                .sorted()
            for (date in extraDates) {
                val plans = WakePlanner.plansFor(
                    date = date,
                    sessions = emptyList(),
                    exams = exams,
                    periods = periods,
                    tiers = prefs.wakeTierSettings,
                    examWakeEnabled = true,
                    examLeadMinutes = prefs.examWakeLeadMinutes,
                    zone = zone,
                )
                describeNext(plans)?.let { return it }
            }
        }
        return null
    }
}
