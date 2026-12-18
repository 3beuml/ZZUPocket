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
 *  - 按需取数时 builder 只调用本轮请求的域对应的方法；未请求的域**不会被调用**
 *    （例如只挂了电量组件时，[schedule] / [exams] / [week] 不会读库）。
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

    /** 合并读取的结果：同一批底层读数组装出的日课表域 + 周课表域（见 [WidgetTimetableAggregator]） */
    data class Timetable(
        val day: ScheduleDay,
        val week: Week,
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

/**
 * [WidgetSnapshotSources] 的**可选能力**：同一轮同时需要「日课表」与「周课表」两个域时，
 * 合并为**一次课表聚合读取**（共享 hasSchedule / periods / 周次，周一..周日课程只查一遍，
 * 今天的课直接取自本周今天，明天在本周内也直接复用）。
 *
 * 为什么可选：日课表域与周课表域原本各自独立超时/失败、互不拖累，单测也靠两个 fake 方法
 * 分别注入延迟/异常。实现本接口的 source（生产 [RepositoriesWidgetSnapshotSources]）在
 * **两个域同时被请求**时走合并路径；只请求其中一个域仍只读对应域。
 * 未实现本接口的 source（单测 fake / 旧实现）builder 仍按原来的两次独立读取处理，
 * 行为与测试零变化。
 */
interface WidgetTimetableAggregator {

    /**
     * 一次读取同时产出日课表域与周课表域。
     *
     * 口径必须与分别调用 [WidgetSnapshotSources.schedule] / [WidgetSnapshotSources.week] 完全一致。
     * 任一步抛异常/超时：builder 会回退到分别调用 `schedule()` / `week()` 的独立读取路径
     * （各自 2.5s 超时、互不拖累），因此合并读取只是正常路径的性能优化，不改变降级语义；
     * 失败路径最多多等一个聚合超时窗口，只影响耗时。
     */
    suspend fun timetable(
        today: LocalDate,
        tomorrow: LocalDate,
        monday: LocalDate,
    ): WidgetSnapshotSources.Timetable
}
