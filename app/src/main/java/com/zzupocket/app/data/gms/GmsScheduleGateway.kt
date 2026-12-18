package com.zzupocket.app.data.gms

import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import java.time.LocalDate

/**
 * 研究生课表对 ui（`ScheduleViewModel`）的**窄口子**：在 [GradSchedulePort] 的
 * 会话 / 拉取 / 周次之上，补上「协议记录 → 领域模型」的 5 个映射方法。
 *
 * ## 与 [GradSchedulePort] 的关系
 *
 * 本接口是端口的**超集**（`GradScheduleGateway : GradSchedulePort`）：
 *  - 只需要专科课表数据/周次的消费方（`TodayTimetable`、诊断页）注入 [GradSchedulePort]；
 *  - `ScheduleViewModel` 还要把记录映射成 `Session / Course / Semester`，所以注入本接口。
 *
 * 默认实现 [DefaultGmsScheduleGateway] = 一个 [GradSchedulePort] 实现（gms 数据源）
 * + [GmsScheduleMapper]（gms 映射规则）。换代时替换的是端口实现类与 `AppGraph` 的绑定
 * （见 [GradSchedulePort] 的 KDoc），本接口与消费方不动。
 *
 * ## 为什么还留在这个文件里
 *
 * 上一轮为 `ScheduleViewModel` 可测性加的 `GmsScheduleGateway` 就是它的旧名。本轮把它
 * 升级为「端口 + 映射」的 UI 窄口子，并用 `typealias GmsScheduleGateway` 保留旧名，
 * 既有 `ScheduleViewModelTest.FakeGms : GmsScheduleGateway` 零改动仍可编译。
 * 返回值里的 `GmsClient.TermDto / WeekEntry` 是端口的规范化记录，只有 data 层知道；
 * ui 只 `import` 本接口（及端口）这一个边界类型，不 import 任何 DTO。
 */
interface GradScheduleGateway : GradSchedulePort {

    /** 研究生系统页面只给「第N节」，用学校作息时间表补全时刻（10 节） */
    fun defaultPeriods(): List<Period>

    /** 「当前第几周 + 是否唯一解」；只在没有用户设置时兜底，结果不可信，必须让用户可校正 */
    fun currentWeekGuess(
        termEntries: List<GmsClient.WeekEntry>,
        currentWeekEntries: List<GradLesson>,
    ): Pair<Int?, Boolean>

    /** 整学期条目 → 网格可用的 [Session]（同一天连续节次合并） */
    fun toSessions(entries: List<GmsClient.WeekEntry>, periods: List<Period> = emptyList()): List<Session>

    /** 同一门课的多个时段聚成 [Course] */
    fun toCourses(sessions: List<Session>): List<Course>

    /** 研究生学期：周次区间来自整学期条目，起始日来自锚点 / 周次反推 */
    fun toSemester(
        term: GmsClient.TermDto,
        entries: List<GmsClient.WeekEntry>,
        current: List<GradLesson>,
        today: LocalDate,
        anchoredMonday: LocalDate? = null,
    ): Semester
}

/**
 * 兼容旧名：`GmsScheduleGateway` = [GradScheduleGateway]（同一个类型）。
 *
 * 仅用于既有测试/旧引用的源码兼容；新代码请直接使用 [GradScheduleGateway] /
 * [GradSchedulePort]。
 */
typealias GmsScheduleGateway = GradScheduleGateway
