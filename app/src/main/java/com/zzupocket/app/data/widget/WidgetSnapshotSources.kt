package com.zzupocket.app.data.widget

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import java.time.LocalDate

/**
 * 快照取数的**窄口子**：每个数据域一个 suspend 方法，由 `WidgetSnapshotBuilder` 各自加超时/隔离。
 *
 * 生产实现见 [RepositoriesWidgetSnapshotSources]（只读本地 Room / DataStore，不联网）；
 * 单测用假实现注入延迟/异常，不需要 Room 或 Robolectric。
 *
 * 约定：
 *  - 方法正常返回即「读到」（哪怕是空列表）；超时由 builder 的 `withTimeoutOrNull` 判定；
 *  - 抛异常 = 该域失败（[WidgetSnapshot.DomainStatus.FAILED]），不会影响其它域。
 */
interface WidgetSnapshotSources {

    /** 日课表域一次取齐：有没有课表、周次、作息表、今明两天的课（口径与 App 今日页一致） */
    data class ScheduleDay(
        val hasSchedule: Boolean,
        val currentWeek: Int?,
        val tomorrowWeek: Int?,
        val periods: List<Period>,
        val todayCourses: List<Session>,
        val tomorrowCourses: List<Session>,
    )

    /** 周课表域：本周一..周日各自的课（口径与 `WidgetSchedule.weekPlan` 一致） */
    data class Week(
        val hasSchedule: Boolean,
        val currentWeek: Int?,
        val periods: List<Period>,
        val coursesByDay: Map<Int, List<Session>>,
    )

    /** 界面偏好（主题、行样式、组件显示开关、房间可读名） */
    suspend fun prefs(): UiPrefs

    /** 今天 / 明天的课（含周次、是否有课表数据） */
    suspend fun schedule(today: LocalDate, tomorrow: LocalDate): ScheduleDay

    /** 待考安排（本地缓存） */
    suspend fun exams(): List<Exam>

    /** 本周每天的课 */
    suspend fun week(today: LocalDate, monday: LocalDate): Week

    /** 宿舍电量：房间、最近读数、近 7 天日均 */
    suspend fun energy(nowMillis: Long, prefs: UiPrefs): WidgetSnapshot.Energy

    /** 校园卡：余额缓存 + 本地流水今日/本周消费 */
    suspend fun card(nowMillis: Long): WidgetSnapshot.Card
}
