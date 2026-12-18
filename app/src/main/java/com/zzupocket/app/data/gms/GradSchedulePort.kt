package com.zzupocket.app.data.gms

import com.zzupocket.app.core.WeekMath
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.domain.GRAD_SEMESTER_ID
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.core.runCatchingCancellable
import java.time.LocalDate

/**
 * 研究生课表的**可替换边界**（端口）：App 对研究生教务的依赖都收口在这里。
 *
 * ## 为什么要有它
 *
 * 研究生教务（gmsstu，南软）合同 2026 年内到期，系统有较大概率换代。原先
 * `TodayTimetable` / `ScheduleRepository` 从 `GmsScheduleMapper` 取合成学期 ID，
 * `ScheduleViewModel` 依赖 gms 的网关，诊断页直接拿 `GmsScheduleSource` ——
 * 换一套教务就得全仓找引用。现在：
 *
 *  - 协议细节（请求路径、`z1..z7` 单元格解析、周次反推）仍全部关在 `data/gms/` 的实现里；
 *  - 消费方只认本接口（以及它的超集 [GradScheduleGateway]）+ `domain.ScheduleSources`
 *    的领域常量（`GRAD_SEMESTER_ID` / `SOURCE_GMS`）；
 *  - 当前默认实现是 [DefaultGradSchedulePort]（gms 的 `GmsScheduleSource` + `GmsScheduleMapper`）。
 *
 * ## 换代时改哪里（验收：只改 1 个文件）
 *
 * 1. 新增一个 `GradSchedulePort` 实现类（新文件），把新教务系统的会话/拉取结果适配成
 *    端口记录；若新系统的周次口径不同，覆盖 [weekAt]；
 * 2. 只改 `AppGraph.kt` 里 `gradScheduleGateway` 的绑定，把 `DefaultGradSchedulePort(...)`
 *    换成新实现；
 * 3. `TodayTimetable` / `ScheduleRepository` / `ScheduleViewModel` / `DiagnosticsScreen` /
 *    `CalendarExport*` 全部不需要动（`GradSchedulePortBoundaryTest` 与
 *    `tools/check-architecture.sh` 会拦住这些文件对 gms 实现类名的引用）。
 *
 * ## 为什么接口放 data.gms 而不是 domain
 *
 * [terms] / [weekEntries] 的返回值是这套接口的传输记录 `GmsClient.TermDto / WeekEntry`；
 * 接口若放 domain 会让 domain 反向依赖 data。所以按既有 `GmsScheduleGateway` 的做法放
 * data.gms，并作为架构护栏放行的唯一边界（同 `*Repository` / `*Store`）。
 * 将来若新系统的记录结构不同，由新实现类在内部适配成这些记录，或另立领域模型再迁移；
 * 无论如何，消费方今天只认识本接口。
 *
 * ## 与 [GradScheduleGateway] 的关系
 *
 * [GradScheduleGateway] 是本接口的**超集**：在会话/拉取/周次之上补了 5 个
 * 「协议记录 → 领域模型」的映射方法，给 `ScheduleViewModel` 用；它的旧名
 * `GmsScheduleGateway` 以 `typealias` 保留，既有 `ScheduleViewModelTest` 的
 * `FakeGms : GmsScheduleGateway` 零改动即可编译。只需要课表数据的消费方
 * （`TodayTimetable`、诊断页）直接依赖本接口即可。
 *
 * ## 测试替身与默认方法
 *
 * [sessionAlive] / [clear] / [loginAt] / [weekAt] 给了默认实现，好让既有 VM 测试的 fake
 * 不必逐个实现；真实实现 [DefaultGradSchedulePort] 对前三个全部覆盖为真实会话操作，
 * [weekAt] 的默认实现就是 gms 的本地周次口径（用户设置换算）。
 */
interface GradSchedulePort {

    // ── 会话生命周期（登录 / 诊断 / 退出登录用） ─────────────────────────

    /** 是否已有可用会话（决定直接拉课表还是先弹 WebView 登录） */
    fun hasSession(): Boolean

    /** 从 WebView 的 Cookie 采用会话；成功返回 true */
    fun onWebViewLogin(cookieHeader: String?): Boolean

    /**
     * 会话是否还活着（真实实现会发一次请求；未登录返回 false，网络问题照常上抛）。
     *
     * 默认实现只按本地会话判断 —— 给单测替身用；真实实现 [DefaultGradSchedulePort] 覆盖为网络探测。
     */
    suspend fun sessionAlive(): Boolean = hasSession()

    /**
     * 退出登录：清掉内存与持久化会话。
     *
     * 默认实现直接抛错：漏实现时宁可让退出登录失败，也不能静默把会话留在设备上。
     */
    fun clear() {
        throw UnsupportedOperationException("GradSchedulePort.clear() 未实现")
    }

    /** 上次登录研究生系统的时间（毫秒；0 = 从没登录过） */
    fun loginAt(): Long = 0L

    // ── 数据拉取（协议记录） ─────────────────────────────────────────────

    /** 学期列表（`selected=true` 是当前学期） */
    suspend fun terms(): List<GmsClient.TermDto>

    /** 某学期的整学期课表，已按「一周一条」展开；[termCode] 是学期下拉里的 `value` */
    suspend fun weekEntries(termCode: String): List<GmsClient.WeekEntry>

    /** 本周课表（服务端按当前周返回），已压平成 [GradLesson] */
    suspend fun currentWeek(): List<GradLesson>

    // ── 本地周次口径 ─────────────────────────────────────────────────────

    /**
     * [date] 属于研究生第几教学周；没有周次基准（没设置过 / 设置读失败）返回 null。
     *
     * gms 这套不返回当前周，基准来自用户设置（[UiPrefsStore.weekSettings]）：
     * 第 1 周起始日 + [WeekMath.weekIndexAt]。这是 `TodayTimetable` / 今日页 / 组件
     * 判断「今天研究生有没有课、是不是在学期内」的唯一口径。
     *
     * 默认实现就是上面的本地口径；将来新系统若直接给出周次，实现类覆盖它即可，
     * 消费方（`TodayTimetable`）不用动。
     */
    suspend fun weekAt(prefs: UiPrefsStore, date: LocalDate): Int? {
        val settings = runCatchingCancellable { prefs.weekSettings(GRAD_SEMESTER_ID) }.getOrNull() ?: return null
        val start = settings.weekOneStart ?: return null
        val week = WeekMath.weekIndexAt(start, date)
        return week.takeIf { it >= 1 }
    }
}
