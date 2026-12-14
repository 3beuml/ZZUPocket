package com.zzupocket.app.automation

import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.repo.TodayTimetable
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

    /** 三个时段里最早的那次起床；未来两周都没有就返回 null。 */
    suspend fun describe(): String? {
        val prefs = AppGraph.uiPrefsStore.flow.first()
        val repo = AppGraph.scheduleRepository
        val periods = repo.periods().associateBy { it.indexNo }
        val exams = AppGraph.examRepository.cachedExams()
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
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
            val next = plans.values.filter { it.wakeAt > now }.minByOrNull { it.wakeAt } ?: continue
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
        return null
    }
}
