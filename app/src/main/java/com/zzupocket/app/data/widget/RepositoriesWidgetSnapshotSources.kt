package com.zzupocket.app.data.widget

import com.zzupocket.app.data.exam.ExamRepository
import com.zzupocket.app.data.prefs.CardBalanceStore
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.CardRepository
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.data.repo.ScheduleRepository
import com.zzupocket.app.data.repo.TodayTimetable
import com.zzupocket.app.data.room.RoomCatalog
import com.zzupocket.app.domain.ACCOUNT_TYPE_AC
import com.zzupocket.app.domain.ACCOUNT_TYPE_LIGHT
import com.zzupocket.app.domain.CardStats
import com.zzupocket.app.domain.EnergySample
import com.zzupocket.app.domain.EnergyStats
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * [WidgetSnapshotSources] 的生产实现：**只读本地数据**，不联网。
 *
 * 这是原 `WidgetData.loadSchedule / loadWeekSchedule / loadBalance` 取数逻辑的迁移目的地，
 * 口径逐项保持：
 *  - 今明课表走 `TodayTimetable`（本科 + 研究生统一口径，和 App 今日页同一套）；
 *  - 电量余额 = Room 最近一条读数；「可用约 N 天」的日均由 `EnergyStats` 算（和电费页同一套）；
 *  - 校园卡余额 = 上次成功查询的缓存（`CardBalanceStore`）；今日/本周消费 = 本地流水（`CardStats`）；
 *  - 组件里**不打任何网络请求**（桌面是系统后台唤醒，发请求等于莫名耗电、网络慢就白屏）。
 *
 * 不在这里吞异常/超时：各域隔离、超时留空、complete 状态统一由 [WidgetSnapshotBuilder] 负责。
 *
 * 依赖都是 data 层真实仓库，保持构造注入（AppGraph 组装）；不引 DI 框架。
 */
@Suppress("LongParameterList") // 仓库依赖较多，保持显式构造注入便于 AppGraph 组装；不引 DI 框架
class RepositoriesWidgetSnapshotSources(
    private val scheduleRepository: ScheduleRepository,
    private val uiPrefsStore: UiPrefsStore,
    private val examRepository: ExamRepository,
    private val electricityRepository: ElectricityRepository,
    private val cardRepository: CardRepository,
    private val cardBalanceStore: CardBalanceStore,
    private val roomCatalog: RoomCatalog,
) : WidgetSnapshotSources {

    override suspend fun prefs(): UiPrefs = uiPrefsStore.flow.first()

    override suspend fun schedule(
        today: LocalDate,
        tomorrow: LocalDate,
    ): WidgetSnapshotSources.ScheduleDay {
        val hasSchedule = TodayTimetable.hasAnySchedule(scheduleRepository, uiPrefsStore)
        val periods = scheduleRepository.periods()
        val currentWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, today)
        val tomorrowWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, tomorrow)
        val todayCourses = TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, today)
        val tomorrowCourses = TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, tomorrow)
        return WidgetSnapshotSources.ScheduleDay(
            hasSchedule = hasSchedule,
            currentWeek = currentWeek,
            tomorrowWeek = tomorrowWeek,
            periods = periods,
            todayCourses = todayCourses,
            tomorrowCourses = tomorrowCourses,
        )
    }

    override suspend fun exams(): List<Exam> = examRepository.cachedExams()

    override suspend fun week(
        today: LocalDate,
        monday: LocalDate,
    ): WidgetSnapshotSources.Week {
        val hasSchedule = TodayTimetable.hasAnySchedule(scheduleRepository, uiPrefsStore)
        val periods = scheduleRepository.periods()
        val currentWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, today)
        val coursesByDay = (1..7).associateWith { day ->
            val date = monday.plusDays((day - 1).toLong())
            TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, date)
        }
        return WidgetSnapshotSources.Week(
            hasSchedule = hasSchedule,
            currentWeek = currentWeek,
            periods = periods,
            coursesByDay = coursesByDay,
        )
    }

    override suspend fun energy(nowMillis: Long, prefs: UiPrefs): WidgetSnapshot.Energy {
        val (lightRoom, acRoom) = electricityRepository.effectiveRooms()
        if (lightRoom.isBlank() && acRoom.isBlank()) {
            return WidgetSnapshot.Energy(roomLabel = fallbackRoomLabel(prefs))
        }
        // 房间名：组件只有一行位置，所以先取照明那一路的名字（两路不同楼时电费页会标出来），
        // 其次用房表按**那一个**房间 ID 反查（得到 "柳园20号楼101" 这种）
        val label = (prefs.lightRoomLabel ?: prefs.acRoomLabel)?.takeIf { it.isNotBlank() }
            ?: roomCatalog.labelForRoom(lightRoom.ifBlank { acRoom }).orEmpty()

        val light = if (lightRoom.isBlank()) null else electricityRepository.latest(ACCOUNT_TYPE_LIGHT, lightRoom)
        val ac = if (acRoom.isBlank()) null else electricityRepository.latest(ACCOUNT_TYPE_AC, acRoom)

        // 「可用约 N 天」的窗口与算法都在 EnergyStats 里（DAYS_LEFT_WINDOW_DAYS / recentDailyAverage），
        // App 电费页用的是同一个 —— 两处各写一份窗口正是"组件说 28 天、App 说 15.9 天"的来源。
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val since = EnergyStats.dayStart(
            today.minusDays((EnergyStats.DAYS_LEFT_WINDOW_DAYS - 1).toLong()),
            zone,
        )
        val lightAvg = if (lightRoom.isBlank()) 0.0 else EnergyStats.recentDailyAverage(
            electricityRepository.readingsSince(ACCOUNT_TYPE_LIGHT, lightRoom, since)
                .map { EnergySample(it.ts, it.kwh) },
            today = today,
            zone = zone,
        )
        val acAvg = if (acRoom.isBlank()) 0.0 else EnergyStats.recentDailyAverage(
            electricityRepository.readingsSince(ACCOUNT_TYPE_AC, acRoom, since)
                .map { EnergySample(it.ts, it.kwh) },
            today = today,
            zone = zone,
        )
        return WidgetSnapshot.Energy(
            roomLabel = label,
            lightKwh = light?.kwh,
            acKwh = ac?.kwh,
            lightAvgDaily = lightAvg,
            acAvgDaily = acAvg,
            lightAt = light?.ts,
            acAt = ac?.ts,
            // 只有一路设了房间号 = 整间一个表那种楼 → 组件也只显示一个「电量」
            singleMeter = (lightRoom.isNotBlank() && acRoom.isBlank()) ||
                (lightRoom.isBlank() && acRoom.isNotBlank()),
        )
    }

    override suspend fun card(nowMillis: Long): WidgetSnapshot.Card {
        val cached = cardBalanceStore.latest()
        val totals = cardTotals(nowMillis)
        return WidgetSnapshot.Card(
            yuan = cached?.yuan,
            at = cached?.at,
            todaySpend = totals?.today,
            weekSpend = totals?.week,
            weekCount = totals?.weekCount,
        )
    }

    private fun fallbackRoomLabel(prefs: UiPrefs): String =
        (prefs.lightRoomLabel ?: prefs.acRoomLabel).orEmpty()

    /** 校园卡的今日/本周消费（元）与本周笔数；本地流水里算，不联网 */
    private suspend fun cardTotals(nowMillis: Long): CardTotals? {
        val all = cardRepository.all()
        if (all.isEmpty()) return null
        val today = CardStats.dayKey(nowMillis)
        val weekStart = CardStats.weekStart(today)
        val spends = all.filter { it.isSpend }
        val todaySpend = spends.filter { CardStats.dayKey(it.ts) == today }.sumOf { -it.amount }
        val weekSpends = spends.filter { CardStats.dayKey(it.ts) >= weekStart }
        return CardTotals(
            today = todaySpend,
            week = weekSpends.sumOf { -it.amount },
            weekCount = weekSpends.size,
        )
    }

    private data class CardTotals(val today: Double, val week: Double, val weekCount: Int)
}
