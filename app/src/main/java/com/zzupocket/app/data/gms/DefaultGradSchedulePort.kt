package com.zzupocket.app.data.gms

import com.zzupocket.app.domain.Course
import com.zzupocket.app.domain.GradLesson
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.Semester
import com.zzupocket.app.domain.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * [GradScheduleGateway] 的**当前默认实现**：把 gms 数据源（[GmsSourcePort]）与 gms 映射
 * （[GmsScheduleMapper]）合成一个对象。
 *
 * ## 它在边界上的位置
 *
 * 这个类就是「换代边界」的内侧：gms 的会话、请求、解析、周次反推、DTO→领域映射都经它
 * 暴露给端口/网关；端口外侧的消费方（今日页/组件、课表 VM、诊断页、课表仓储）不 import
 * 任何 gms 实现类型。
 *
 * 换系统时：写一个新的 `GradSchedulePort`（+ 映射）实现类，然后只改 `AppGraph.kt` 里
 * `gradScheduleGateway` 的绑定（一个既有文件）。本类与 `GmsSourcePort`、
 * `GmsScheduleSource` / `GmsScheduleMapper` / `GmsClient` 等 gms 专属代码一并留在
 * `data/gms/` 里退役。
 *
 * ## 为什么拆成两个类
 *
 * [GradSchedulePort] 的 9 个方法由 [GmsSourcePort] 提供，本类只负责 5 个映射方法；
 * 职责清楚（会话/网络 vs 记录映射），也避免单个类函数过多触发 detekt 的
 * `TooManyFunctions`（阈值 11）。端口方法通过 Kotlin 的 `by` 委托转发。
 */
class DefaultGradSchedulePort(
    source: GmsScheduleSource,
    private val mapper: GmsScheduleMapper,
) : GradScheduleGateway, GradSchedulePort by GmsSourcePort(source) {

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
        // 端口只暴露课表页实际用到的入参（anchoredWeek 恒为 null，见调用方）
        anchoredWeek = null,
    )
}

/**
 * gms 的 [GradSchedulePort] 实现：会话生命周期 + 学期/周表拉取，全部委托给
 * [GmsScheduleSource]；[GradSchedulePort.weekAt] 沿用接口默认实现（gms 不返回当前周，
 * 用本地周次设置换算）。
 */
internal class GmsSourcePort(private val source: GmsScheduleSource) : GradSchedulePort {

    override fun hasSession(): Boolean = source.hasSession()

    override fun onWebViewLogin(cookieHeader: String?): Boolean = source.onWebViewLogin(cookieHeader)

    // 会话检查会真发一次请求；IO 切换同样收在端口实现里，调用方（诊断页）只 await。
    override suspend fun sessionAlive(): Boolean =
        withContext(Dispatchers.IO) { source.sessionAlive() }

    override fun clear() = source.clear()

    override fun loginAt(): Long = source.loginAt()

    // 三处网络/解析调用原先由 ScheduleViewModel 包 withContext(Dispatchers.IO)；
    // 现在这层切换收到实现里（GmsClient 的请求本身也在 IO），ViewModel 只 await。
    override suspend fun terms(): List<GmsClient.TermDto> =
        withContext(Dispatchers.IO) { source.terms() }

    override suspend fun weekEntries(termCode: String): List<GmsClient.WeekEntry> =
        withContext(Dispatchers.IO) { source.weekEntries(termCode) }

    override suspend fun currentWeek(): List<GradLesson> =
        withContext(Dispatchers.IO) { source.currentWeek() }
}
