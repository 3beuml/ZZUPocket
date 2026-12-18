package com.zzupocket.app.data.widget

import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.data.widget.WidgetSnapshot.Domain
import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * 把各数据域拼成一份 [WidgetSnapshot]。
 *
 * ## 超时与隔离（拾光 WidgetUpdateHelper 的做法）
 *  - 每个数据域单独 `withTimeoutOrNull([timeoutMs])`，默认 **2.5s**（2..3s 档）；
 *  - 各域**并行**取数，一个域卡住不会把整轮刷新拖成 N × 2.5s；
 *  - 某个域超时/抛异常只把该域置空并在 [WidgetSnapshot.Completeness] 记 `TIMEOUT` / `FAILED`，
 *    其余域照常进入快照（组件缺哪块就画「—」，不是整张卡不刷新）；
 *  - 显式 `ensureActive()`：仓库里有些老代码用 `runCatching` 吞掉了 `CancellationException`，
 *    若不补这一下，超时会被误当成"正常返回了半截数据"。
 *
 * 纯协程 + 注入 [WidgetSnapshotSources] / [Clock]，可在 `runTest` 虚拟时间里测超时与并行。
 */
class WidgetSnapshotBuilder(
    private val sources: WidgetSnapshotSources,
    private val timeoutMs: Long = DEFAULT_DOMAIN_TIMEOUT_MS,
    private val clock: Clock = Clock.systemDefaultZone(),
) {

    suspend fun build(): WidgetSnapshot {
        val nowMillis = clock.millis()
        val today = LocalDate.now(clock)
        val tomorrow = today.plusDays(1)
        val nowMin = LocalTime.now(clock).let { it.hour * 60 + it.minute }
        val monday = today.minusDays(((today.dayOfWeek.value + 6) % 7).toLong())
        val prefs = loadPrefs()
        return coroutineScope {
            val scheduleWork = async { loadDomain(Domain.SCHEDULE) { sources.schedule(today, tomorrow) } }
            val examsWork = async { loadDomain(Domain.EXAMS) { sources.exams() } }
            val weekWork = async { loadDomain(Domain.WEEK) { sources.week(today, monday) } }
            val energyWork = async { loadDomain(Domain.ENERGY) { sources.energy(nowMillis, prefs) } }
            val cardWork = async { loadDomain(Domain.BALANCE) { sources.card(nowMillis) } }

            val scheduleOutcome = scheduleWork.await()
            val examsOutcome = examsWork.await()
            val weekOutcome = weekWork.await()
            val energyOutcome = energyWork.await()
            val cardOutcome = cardWork.await()
            val day = scheduleOutcome.value
            val weekData = weekOutcome.value
            WidgetSnapshot(
                currentWeek = day?.currentWeek,
                todayCourses = day?.todayCourses,
                tomorrowCourses = day?.tomorrowCourses,
                exams = examsOutcome.value,
                balance = cardOutcome.value,
                energy = energyOutcome.value,
                fetchedAt = nowMillis,
                completeness = WidgetSnapshot.Completeness(
                    schedule = scheduleOutcome.status,
                    exams = examsOutcome.status,
                    week = weekOutcome.status,
                    energy = energyOutcome.status,
                    balance = cardOutcome.status,
                ),
                today = today,
                tomorrow = tomorrow,
                nowMin = nowMin,
                periods = day?.periods.orEmpty(),
                hasSchedule = day?.hasSchedule ?: false,
                tomorrowWeek = day?.tomorrowWeek,
                weekCoursesByDay = weekData?.coursesByDay,
                weekHasSchedule = weekData?.hasSchedule ?: false,
                weekCurrentWeek = weekData?.currentWeek,
                weekPeriods = weekData?.periods.orEmpty(),
                prefs = prefs,
            )
        }
    }

    @Suppress("TooGenericExceptionCaught") // 偏好读失败也必须降级为默认外观，不能让整轮刷新失败
    private suspend fun loadPrefs(): UiPrefs = try {
        // 偏好不是数据域：读失败/超时就退回默认外观，不让组件整体失败
        val loaded = withTimeoutOrNull(timeoutMs) {
            sources.prefs().also { currentCoroutineContext().ensureActive() }
        }
        loaded ?: UiPrefs()
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        AppLog.w(TAG, "读取小组件偏好失败，使用默认外观", t)
        UiPrefs()
    }

    @Suppress("TooGenericExceptionCaught") // 见 build()：按域隔离异常是这里的职责
    private suspend fun <T : Any> loadDomain(
        domain: Domain,
        block: suspend () -> T,
    ): DomainOutcome<T> {
        val value = try {
            withTimeoutOrNull(timeoutMs) {
                block().also { currentCoroutineContext().ensureActive() }
            }
        } catch (e: CancellationException) {
            // 外层作用域被取消（不是本域超时）→ 正常向上传播
            throw e
        } catch (t: Throwable) {
            AppLog.w(TAG, "小组件数据域 ${domain.name} 读取失败，该域留空", t)
            return DomainOutcome(null, DomainStatus.FAILED)
        }
        return if (value == null) {
            AppLog.w(TAG, "小组件数据域 ${domain.name} 读取超时（${timeoutMs}ms），该域留空")
            DomainOutcome(null, DomainStatus.TIMEOUT)
        } else {
            DomainOutcome(value, DomainStatus.OK)
        }
    }

    private data class DomainOutcome<T : Any>(
        val value: T?,
        val status: DomainStatus,
    )

    companion object {
        private const val TAG = "WidgetSnapshotBuilder"

        /** 每个数据域的读取上限：2.5s（落在调研建议的 2..3s 档内） */
        const val DEFAULT_DOMAIN_TIMEOUT_MS = 2_500L
    }
}
