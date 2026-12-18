package com.zzupocket.app.data.gms

import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import java.time.LocalDate

/**
 * 研究生课表对 ui 的**窄口子**：会话 + 拉取 + DTO→领域映射。
 *
 * ## 为什么要有它
 *
 * `ScheduleViewModel` 原先直接拿 `AppGraph.gmsScheduleSource` / `AppGraph.gmsScheduleMapper`
 * 两个单例。这带来两个问题：
 *  1. data.gms 不在 `tools/check-architecture.sh` 允许 ui 依赖的白名单里；
 *  2. 单例无法替身 → 全仓最大的 `ScheduleViewModel`（1,600+ 行）在 VM 层**没有任何测试**。
 *
 * ## 为什么接口放在 data.gms（而不是像 LoginPorts 放 ui）
 *
 * 返回值里带着 `GmsClient.TermDto` / `GmsClient.WeekEntry` —— 那是这套接口的原始 DTO，
 * 只有 data 层知道。ui 只 `import com.zzupocket.app.data.gms.GmsScheduleGateway`
 * **一个类型**，不 import 任何 DTO（字段访问靠类型推断）。
 * `tools/check-architecture.sh` 对这个接口单独放行 —— 和 `*Repository` / `*Store`
 * 同等处理：它是**边界**，不是 data 内部实现。
 *
 * ## 为什么不拆成更细的 interface
 *
 * 这些方法就是「一次研究生课表加载」的完整数据链路（会话→学期→周表→映射）。
 * 拆碎只会让调用方更啰嗦；单测里一个 fake 网关实现全部即可。
 */
interface GmsScheduleGateway {

    /** 是否已有可用会话（决定直接拉课表还是先弹 WebView 登录） */
    fun hasSession(): Boolean

    /** 从 WebView 的 Cookie 采用会话；成功返回 true */
    fun onWebViewLogin(cookieHeader: String?): Boolean

    suspend fun terms(): List<GmsClient.TermDto>

    suspend fun weekEntries(termCode: String): List<GmsClient.WeekEntry>

    suspend fun currentWeek(): List<GradLesson>

    fun defaultPeriods(): List<Period>

    fun currentWeekGuess(
        termEntries: List<GmsClient.WeekEntry>,
        currentWeekEntries: List<GradLesson>,
    ): Pair<Int?, Boolean>

    fun toSessions(entries: List<GmsClient.WeekEntry>, periods: List<Period> = emptyList()): List<Session>

    fun toCourses(sessions: List<Session>): List<Course>

    fun toSemester(
        term: GmsClient.TermDto,
        entries: List<GmsClient.WeekEntry>,
        current: List<GradLesson>,
        today: LocalDate,
        anchoredMonday: LocalDate? = null,
    ): Semester
}

/** 默认实现：把 [GmsScheduleSource] 与 [GmsScheduleMapper] 合成一个网关。 */
class DefaultGmsScheduleGateway(
    private val source: GmsScheduleSource,
    private val mapper: GmsScheduleMapper,
) : GmsScheduleGateway {
    override fun hasSession(): Boolean = source.hasSession()
    override fun onWebViewLogin(cookieHeader: String?): Boolean = source.onWebViewLogin(cookieHeader)

    // 三处网络/解析调用原先由 ScheduleViewModel 包 withContext(Dispatchers.IO)；
    // 现在这层切换收到实现里（GmsClient 的请求本身也在 IO），ViewModel 只 await。
    override suspend fun terms(): List<GmsClient.TermDto> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.terms() }

    override suspend fun weekEntries(termCode: String): List<GmsClient.WeekEntry> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.weekEntries(termCode) }

    override suspend fun currentWeek(): List<GradLesson> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.currentWeek() }

    override fun defaultPeriods(): List<Period> = mapper.defaultPeriods()
    override fun currentWeekGuess(
        termEntries: List<GmsClient.WeekEntry>,
        currentWeekEntries: List<GradLesson>,
    ): Pair<Int?, Boolean> = mapper.currentWeekGuess(termEntries, currentWeekEntries)
    override fun toSessions(
        entries: List<GmsClient.WeekEntry>,
        periods: List<Period>,
    ): List<Session> = mapper.toSessions(entries, periods)
    override fun toCourses(sessions: List<Session>): List<Course> = mapper.toCourses(sessions)
    override fun toSemester(
        term: GmsClient.TermDto,
        entries: List<GmsClient.WeekEntry>,
        current: List<GradLesson>,
        today: LocalDate,
        anchoredMonday: LocalDate?,
    ): Semester = mapper.toSemester(
        term = term,
        entries = entries,
        current = current,
        today = today,
        anchoredMonday = anchoredMonday,
        // 网关只暴露课表页实际用到的入参（anchoredWeek 恒为 null，见调用方）
        anchoredWeek = null,
    )
}
