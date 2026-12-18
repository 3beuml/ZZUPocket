package com.zzupocket.app.data.repo

import com.zzupocket.app.AppGraph
import com.zzupocket.app.data.gms.GradSchedulePort
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.domain.GRAD_SEMESTER_ID
import com.zzupocket.app.domain.SOURCE_GMS
import com.zzupocket.app.domain.ScheduleBlock
import com.zzupocket.app.domain.Session
import com.zzupocket.app.domain.scheduleBlocks
import com.zzupocket.app.core.runCatchingCancellable
import java.time.LocalDate

/**
 * 「某一天有哪些课」的**唯一口径**：本科 + 研究生合并。
 *
 * 为什么必须只有一个入口：今日页和桌面小组件都在问同一个问题。以前各自写一套
 * （都只看本科学期），研究生账号就会在今日页看到"今天没有课"、组件也空着 ——
 * 而课表页明明有课。两处口径分开写，迟早再次不一致。
 *
 * ## 研究生部分只经端口与领域常量
 *
 *  - 合成学期 ID 用 `domain.GRAD_SEMESTER_ID`、来源用 `domain.SOURCE_GMS`；
 *  - 某天属于第几教学周问 [GradSchedulePort.weekAt]（gms 默认实现 = 用户周次设置换算；
 *    换代后可由新实现直接给周次）；
 *  - 本文件不 import 任何 `data.gms` 实现类（`GmsScheduleMapper` / `GmsScheduleSource` 等），
 *    `GradSchedulePortBoundaryTest` 与 `tools/check-architecture.sh` 守着这条边界。
 *
 * [GradSchedulePort] 通过方法参数注入（默认 = `AppGraph.gradSchedulePort` 的真实绑定），
 * 单测可传只实现周次口径的替身，从而在不碰 gms 任何实现的情况下验证今日页/组件合并口径。
 */
object TodayTimetable {

    /**
     * 某天的全部课程，按节次排序。
     *
     * - 本科：当前学期 + `resolveCurrentWeek`
     * - 研究生：端口给出的教学周（`grad.weekAt`）；研究生没有学期行，也能算
     *
     * 两边都没有数据就返回空表。
     */
    suspend fun sessionsOn(
        repo: ScheduleRepository,
        prefs: UiPrefsStore,
        date: LocalDate,
        /** 研究生周次端口；默认 = AppGraph 绑定的真实实现，单测/替换实现时传替身 */
        grad: GradSchedulePort = AppGraph.gradSchedulePort,
    ): List<Session> {
        val out = ArrayList<Session>()

        runCatchingCancellable {
            val semester = repo.currentSemester() ?: return@runCatchingCancellable
            val week = repo.resolveCurrentWeek(semester, date)
            out += repo.sessionsOn(semester.id, date, week)
        }

        runCatchingCancellable {
            val week = gradWeekAt(prefs, date, grad) ?: return@runCatchingCancellable
            out += repo.sessionsOn(GRAD_SEMESTER_ID, date, week)
        }

        return out.distinctBy { it.id }.sortedBy { it.startUnit }
    }

    /** 首页沿用周课表的冲突分段与逐周选择；[sessionsOn] 仍返回完整原始日程。 */
    suspend fun displayBlocks(
        repo: ScheduleRepository,
        sessions: List<Session>,
        /** 课内安排的全局开关（设置页那项）；null = 内置默认 */
        nestedMode: com.zzupocket.app.domain.NestedDisplayMode? = null,
    ): List<ScheduleBlock> {
        // 日期匹配到的临时补课可能没有有效周号/节次，仍保留原先的首页显示。
        val (indexed, unindexed) = sessions.partition {
            it.weekIndex > 0 && it.weekday in 1..7 && it.startUnit in 1..10 && it.endUnit in it.startUnit..10
        }
        val blocks = indexed.groupBy { it.semesterId }.flatMap { (semesterId, day) ->
            val choices = repo.conflictDisplayChoices(semesterId)
            val scope = if (semesterId == GRAD_SEMESTER_ID) repo.timetableScope(SOURCE_GMS, semesterId) else null
            scheduleBlocks(day, choices, scopeKey = scope, nestedMode = nestedMode)
        }
        return blocks + unindexed.map { ScheduleBlock(it.startUnit, it.endUnit, listOf(it)) }
    }

    /**
     * 研究生在 [date] 那天属于第几周；没有周次基准（没设置过）返回 null。
     *
     * 口径已经收到 [GradSchedulePort.weekAt]：gms 默认实现 = 用户周次设置 + 周次换算，
     * 其他实现可自行决定（例如新系统直接返回周次）；[prefs] 透传给端口。
     */
    suspend fun gradWeekAt(
        prefs: UiPrefsStore,
        date: LocalDate,
        grad: GradSchedulePort = AppGraph.gradSchedulePort,
    ): Int? = grad.weekAt(prefs, date)

    /**
     * [date] 属于第几教学周：**本科优先**，没有本科学期再用研究生周次。
     *
     * ⚠️ 这个值不只是"显示第几周"：今日页与组件用它判断"是不是在学期内"，
     * `null` 会被当成**假期**。所以绝不能"只取研究生周次" —— 本科账号会因此
     * 被误判成放假（2026-10-20 的回归就是这样来的）。
     */
    suspend fun currentWeekAt(
        repo: ScheduleRepository,
        prefs: UiPrefsStore,
        date: LocalDate,
        grad: GradSchedulePort = AppGraph.gradSchedulePort,
    ): Int? {
        val semester = runCatchingCancellable { repo.currentSemester() }.getOrNull()
        if (semester != null) {
            val week = runCatchingCancellable { repo.resolveCurrentWeek(semester, date) }.getOrNull()
            if (week != null) return week
        }
        return gradWeekAt(prefs, date, grad)
    }

    /**
     * 有没有"任何"课表数据（本科缓存或研究生缓存）。
     *
     * 组件用它区分「还没同步过」和「今天没课」——这两种情况显示不同文案，不能混。
     */
    suspend fun hasAnySchedule(
        repo: ScheduleRepository,
        prefs: UiPrefsStore,
        grad: GradSchedulePort = AppGraph.gradSchedulePort,
    ): Boolean {
        val undergrad = runCatchingCancellable { repo.currentSemester()?.let { repo.hasCourseData(it.id) } }
            .getOrNull() == true
        if (undergrad) return true
        return gradWeekAt(prefs, LocalDate.now(), grad) != null
    }
}
