package com.zzupocket.app.data.widget

import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.UiPrefs
import java.time.LocalDate

/**
 * 小组件**一次刷新**用到的全部数据快照。
 *
 * ## 为什么要有快照
 * 以前 4 个组件各查各的库（`WidgetData.loadSchedule/loadWeekSchedule/loadBalance`）：
 * 同一轮刷新里课表、电量、校园卡可能来自不同时刻；而且任一域读库失败，整张卡就不刷新。
 * 现在一次刷新只构建**一份** [WidgetSnapshot]，所有组件都读它：
 *  - 数据口径一致（同一份 `todayCourses`，同一套周次）；
 *  - 单个域超时/失败只把该域留空（[Completeness.missingDomains] 记录），其余域照常画；
 *  - 按需取数：只构建本轮请求的域（[WidgetSnapshotBuilder.build] 的 `domains` 参数；
 *    生产上由 ui 协调层经 AppGraph 按桌面实际挂载的组件传入），
 *    未请求的域不读库、不占超时，状态记为 [DomainStatus.SKIPPED]；
 *  - 后续"组件做减法"时，只需改快照消费者，不用再动取数。
 *
 * ## 字段与缺失语义
 *  - `currentWeek / todayCourses / tomorrowCourses / exams`：原始**领域模型**（`Session` / `Exam`），
 *    不在 data 层做 UI 换算（`Session → WidgetCourse` 需要 `Period` + 显示偏好 + 排版口径，
 *    统一交给 ui 层的 `WidgetSchedule.toCourse`，避免两处时间解析/地点清洗）；
 *  - `energy`（宿舍电量）与 `balance`（校园卡余额/消费）是 `data/widget` 里的纯数据模型：
 *    它们来自 Room / DataStore 的零散字段（最近一条读数、近 7 天日均、缓存余额…），
 *    domain 里没有刚好对应的聚合类型，硬塞 `Session` 之类反而扭曲语义；
 *  - **可空集合 / null 聚合 = 该域本次没读到**（超时或异常），空集合 / 字段为 null 但聚合非空 = 读到了但本来没数据；
 *  - `prefs` 是渲染要用的界面偏好（主题、行样式、显示开关），随快照一起冻结，
 *    renderer 不再自己读 `UiPrefsStore`。
 *
 * 本文件只依赖 `domain` + JDK，不碰 Android / Room，纯 JVM 可测。
 */
data class WidgetSnapshot(
    /** 今天属于第几教学周；假期/学期外或课表域缺失时为 null */
    val currentWeek: Int? = null,
    /** 今天的课（含真实日期匹配的调休）；null = 课表域本次没读到 */
    val todayCourses: List<Session>? = null,
    /** 明天的课；null = 课表域本次没读到 */
    val tomorrowCourses: List<Session>? = null,
    /** 待考安排；null = 考试域本次没读到（空列表 = 读到了但没考试） */
    val exams: List<Exam>? = null,
    /** 校园卡余额与今日/本周消费；null = 校园卡域本次没读到 */
    val balance: Card? = null,
    /** 宿舍电量余额与近 7 天日均；null = 电量域本次没读到 */
    val energy: Energy? = null,
    /** 本次快照的取数时刻（毫秒时间戳） */
    val fetchedAt: Long = 0L,
    /** 各数据域的读取结果（全部成功 / 超时 / 失败） */
    val completeness: Completeness = Completeness(),

    // ── 以下是渲染计划需要的上下文（同一轮冻结） ─────────────────────────
    /** 今天 / 明天（由构建时的时钟决定，渲染不再调 LocalDate.now） */
    val today: LocalDate = LocalDate.now(),
    val tomorrow: LocalDate = today.plusDays(1),
    /** 现在几点（当天第几分钟） */
    val nowMin: Int = 0,
    /** 作息表（把节次换成起止时刻）；课表域缺失时为空 */
    val periods: List<Period> = emptyList(),
    /** 库里有没有课表数据（区分「还没同步」与「今天没课」）；课表域缺失时为 false */
    val hasSchedule: Boolean = false,
    /** 明天属于第几教学周（跨周时「明日预告」表头用） */
    val tomorrowWeek: Int? = null,
    /** 周一..周日（1..7）各自的课；null = 周课表域本次没读到 */
    val weekCoursesByDay: Map<Int, List<Session>>? = null,
    val weekHasSchedule: Boolean = false,
    val weekCurrentWeek: Int? = null,
    /** 周课表自己的作息表（与日课表域独立取数，任一域单独成功也能正确换算） */
    val weekPeriods: List<Period> = emptyList(),
    /** 本轮冻结的界面偏好 */
    val prefs: UiPrefs = UiPrefs(),
) {
    /** 课表域是否可用（今天/明天都读到；两者由同一个域一次性读取，不会只成功一半） */
    val isScheduleAvailable: Boolean
        get() = todayCourses != null && tomorrowCourses != null

    /** 周课表域是否可用 */
    val isWeekAvailable: Boolean
        get() = weekCoursesByDay != null

    /** 快照里的数据域；`Completeness` 按它逐项记录状态 */
    enum class Domain {
        SCHEDULE,
        EXAMS,
        WEEK,
        ENERGY,
        BALANCE,
    }

    /** 单个数据域的读取结果：成功 / 超时 / 抛异常 / 本次未请求 */
    enum class DomainStatus {
        OK,
        TIMEOUT,
        FAILED,

        /** 本次按需取数没有请求该域（例如桌面上没挂对应组件）——既不成功也不算缺失 */
        SKIPPED,
    }

    /**
     * 一次快照的完整性：每个域各自成败，互不拖累。
     *
     * 按需取数时，未请求的域为 [DomainStatus.SKIPPED]；它不算缺失也不算成功：
     *  - [isComplete]：**本次请求的域**全部读到（没有超时/失败，且至少有一个域成功）；
     *    默认构建全部五域时，等价于「五个域都读到」；
     *  - [isPartial]：有请求的域缺失、但并非全军覆没（至少一个域读到）；
     *  - [missingDomains]：只列请求了但没读到的域（超时或失败），不含 [DomainStatus.SKIPPED]；
     *  - [skippedDomains]：本次没请求的域。
     *
     * 「读到了但数据为空」（没课 / 没考试 / 没配房间 / 没同步过流水）仍是 `OK` ——
     * 那是真实的空状态，不是读取故障。
     */
    data class Completeness(
        val schedule: DomainStatus = DomainStatus.OK,
        val exams: DomainStatus = DomainStatus.OK,
        val week: DomainStatus = DomainStatus.OK,
        val energy: DomainStatus = DomainStatus.OK,
        val balance: DomainStatus = DomainStatus.OK,
    ) {
        /** 本次请求的域全部成功读取（未请求的 SKIPPED 不计入；全部 SKIPPED 时为 false） */
        val isComplete: Boolean get() = missingDomains.isEmpty() && okCount > 0

        /** 有请求的域缺失、但并非全军覆没（至少一个域成功） */
        val isPartial: Boolean get() = missingDomains.isNotEmpty() && okCount > 0

        /** 本次读取成功的域数量（SKIPPED 不计） */
        val okCount: Int get() = Domain.entries.count { status(it) == DomainStatus.OK }

        /** 本次请求了但没读到的域（超时或失败）；未请求的 SKIPPED 不算缺失 */
        val missingDomains: Set<Domain>
            get() = Domain.entries.filter {
                status(it) == DomainStatus.TIMEOUT || status(it) == DomainStatus.FAILED
            }.toSet()

        /** 本次没有请求的域（按需取数时未挂载组件对应的数据域） */
        val skippedDomains: Set<Domain>
            get() = Domain.entries.filter { status(it) == DomainStatus.SKIPPED }.toSet()

        fun status(domain: Domain): DomainStatus = when (domain) {
            Domain.SCHEDULE -> schedule
            Domain.EXAMS -> exams
            Domain.WEEK -> week
            Domain.ENERGY -> energy
            Domain.BALANCE -> balance
        }
    }

    /** 宿舍电量域：照明/空调读数、近 7 天日均与房间名（`WidgetBalance` 左半） */
    data class Energy(
        val roomLabel: String = "",
        val lightKwh: Double? = null,
        val acKwh: Double? = null,
        /** 近 7 天日均用量（0 = 还没有样本） */
        val lightAvgDaily: Double = 0.0,
        val acAvgDaily: Double = 0.0,
        val lightAt: Long? = null,
        val acAt: Long? = null,
        /** 只有一路表计（整间一个表）→ 左半只显示一个「电量」块 */
        val singleMeter: Boolean = false,
    )

    /** 校园卡域：余额缓存 + 本地流水算出的今日/本周消费（`WidgetBalance` 右半） */
    data class Card(
        val yuan: Double? = null,
        val at: Long? = null,
        /** 今日消费；null = 本地还没有流水（从没同步过） */
        val todaySpend: Double? = null,
        /** 本周消费；null = 本地还没有流水 */
        val weekSpend: Double? = null,
        val weekCount: Int? = null,
    )
}
