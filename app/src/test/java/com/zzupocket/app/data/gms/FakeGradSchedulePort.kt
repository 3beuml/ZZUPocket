package com.zzupocket.app.data.gms

import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.domain.GradLesson
import java.time.LocalDate

/**
 * 纯内存的 [GradSchedulePort] 测试替身：**不引用** `GmsScheduleSource` / `GmsScheduleMapper` /
 * `GmsClient` 等任何 gms 实现类（只用到端口约定里的 `GmsClient.TermDto / WeekEntry` 记录类型）。
 *
 * 只实现窄端口 [GradSchedulePort]（会话 + 拉取 + 周次）即可驱动 `TodayTimetable` /
 * 诊断页等消费方；[weekAt] 记录每次调用的日期与 prefs 并返回可编程的周次，
 * 用来证明「今日页/组件合并口径只经端口」。
 */
class FakeGradSchedulePort(
    var week: Int? = null,
    var session: Boolean = false,
    var loginAccepted: Boolean = false,
    var termList: List<GmsClient.TermDto> = emptyList(),
    var entries: List<GmsClient.WeekEntry> = emptyList(),
    var current: List<GradLesson> = emptyList(),
) : GradSchedulePort {

    val weekAtCalls = mutableListOf<Pair<LocalDate, UiPrefsStore>>()
    val loginCookies = mutableListOf<String?>()
    var clearCalls: Int = 0
    var alive: Boolean = session

    override fun hasSession(): Boolean = session

    override fun onWebViewLogin(cookieHeader: String?): Boolean {
        loginCookies += cookieHeader
        return loginAccepted
    }

    override suspend fun sessionAlive(): Boolean = alive

    override fun clear() {
        clearCalls++
        session = false
    }

    override fun loginAt(): Long = 1_700_000_000_000L

    override suspend fun terms(): List<GmsClient.TermDto> = termList

    override suspend fun weekEntries(termCode: String): List<GmsClient.WeekEntry> = entries

    override suspend fun currentWeek(): List<GradLesson> = current

    override suspend fun weekAt(prefs: UiPrefsStore, date: LocalDate): Int? {
        weekAtCalls += date to prefs
        return week
    }
}
