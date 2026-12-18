package com.zzupocket.app.data.widget

import com.zzupocket.app.data.exam.ExamRepository
import com.zzupocket.app.data.gms.GradSchedulePort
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
import java.time.DayOfWeek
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
    private val gradSchedulePort: GradSchedulePort,
) : WidgetSnapshotSources, WidgetTimetableAggregator {

    override suspend fun prefs(): UiPrefs = uiPrefsStore.flow.first()

    override suspend fun schedule(
        today: LocalDate,
        tomorrow: LocalDate,
    ): WidgetSnapshotSources.ScheduleDay {
        val hasSchedule = TodayTimetable.hasAnySchedule(scheduleRepository, uiPrefsStore, gradSchedulePort)
        val periods = scheduleRepository.periods()
        val currentWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, today, gradSchedulePort)
        val tomorrowWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, tomorrow, gradSchedulePort)
        val todayCourses = TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, today, gradSchedulePort)
        val tomorrowCourses = TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, tomorrow, gradSchedulePort)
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
        val hasSchedule = TodayTimetable.hasAnySchedule(scheduleRepository, uiPrefsStore, gradSchedulePort)
        val periods = scheduleRepository.periods()
        val currentWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, today, gradSchedulePort)
        val coursesByDay = (1..7).associateWith { day ->
            val date = monday.plusDays((day - 1).toLong())
            TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, date, gradSchedulePort)
        }
        return WidgetSnapshotSources.Week(
            hasSchedule = hasSchedule,
            currentWeek = currentWeek,
            periods = periods,
            coursesByDay = coursesByDay,
        )
    }

    /**
     * 同时需要日课表 + 周课表时的合并读取：两域共享的底层查询只做一遍。
     *
     *  - `hasAnySchedule` / `periods` / `currentWeekAt(today)` 原本日、周各读一次 → 这里各读一次；
     *  - `currentWeekAt(tomorrow)` 只给日课表用（算明日预告周次），读一次；
     *  - 周一..周日 7 天的 `sessionsOn` 只读一遍；今天的课就是本周「今天 weekday」那一格，
     *    明天只要还在本周（周二..周日）也直接复用那一格；
     *  - 只有当今天是周日、明天是下周一（不在本周周一到周日里）时，明天才单独再读一次。
     *
     * 用的是与 [schedule] / [week] 完全相同的 [TodayTimetable] 函数，口径不变；
     * 等价性由 `RepositoriesWidgetSnapshotSourcesTest` 对仓库调用次数与快照字段逐项钉住。
     */
    override suspend fun timetable(
        today: LocalDate,
        tomorrow: LocalDate,
        monday: LocalDate,
    ): WidgetSnapshotSources.Timetable {
        val hasSchedule = TodayTimetable.hasAnySchedule(scheduleRepository, uiPrefsStore, gradSchedulePort)
        val periods = scheduleRepository.periods()
        val currentWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, today, gradSchedulePort)
        val tomorrowWeek = TodayTimetable.currentWeekAt(scheduleRepository, uiPrefsStore, tomorrow, gradSchedulePort)
        val coursesByDay = (1..7).associateWith { day ->
            val date = monday.plusDays((day - 1).toLong())
            TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, date, gradSchedulePort)
        }
        // 今天必在本周（monday..sunday）内；明天只有「今天周日 → 明天是下周一」时才不在本周
        val todayCourses = coursesByDay.getValue(today.dayOfWeek.value)
        val tomorrowCourses = if (tomorrow.dayOfWeek == DayOfWeek.MONDAY) {
            TodayTimetable.sessionsOn(scheduleRepository, uiPrefsStore, tomorrow, gradSchedulePort)
        } else {
            coursesByDay.getValue(tomorrow.dayOfWeek.value)
        }
        return WidgetSnapshotSources.Timetable(
            day = WidgetSnapshotSources.ScheduleDay(
                hasSchedule = hasSchedule,
                currentWeek = currentWeek,
                tomorrowWeek = tomorrowWeek,
                periods = periods,
                todayCourses = todayCourses,
                tomorrowCourses = tomorrowCourses,
            ),
            week = WidgetSnapshotSources.Week(
                hasSchedule = hasSchedule,
                currentWeek = currentWeek,
                periods = periods,
                coursesByDay = coursesByDay,
            ),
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
