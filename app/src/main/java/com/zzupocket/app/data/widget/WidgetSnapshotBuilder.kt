package com.zzupocket.app.data.widget

import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.data.widget.WidgetSnapshot.Domain
import com.zzupocket.app.data.widget.WidgetSnapshot.DomainStatus
import com.zzupocket.app.domain.UiPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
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
 * ## 按需取数
 * [build] 的 `domains` 参数指定本轮要读的数据域（默认全部五个 → 与旧调用完全等价）。
 * 未请求的域**不会调用** [WidgetSnapshotSources] 对应方法：不读库、不启动协程、不占 2.5s 超时，
 * 在 [WidgetSnapshot.Completeness] 里记为 [DomainStatus.SKIPPED]。偏好（`prefs`）不是数据域，
 * 无论请求哪些域都会读取（渲染外观与显示开关）。
 * 同时请求日课表 + 周课表、且 source 实现 [WidgetTimetableAggregator] 时，两域合并为一次
 * 课表聚合读取（共享查询只读一遍，正常路径的加速）；聚合超时/失败时**回退**为分别读取
 * （各自 2.5s 超时/失败隔离），未实现聚合接口的 source 始终分别读取 —— 降级语义不变。
 *
 * 纯协程 + 注入 [WidgetSnapshotSources] / [Clock]，可在 `runTest` 虚拟时间里测超时与并行。
 */
class WidgetSnapshotBuilder(
    private val sources: WidgetSnapshotSources,
    private val timeoutMs: Long = DEFAULT_DOMAIN_TIMEOUT_MS,
    private val clock: Clock = Clock.systemDefaultZone(),
) {

    /**
     * 构建一份快照。
     *
     * @param domains 本轮需要读取的数据域；默认全部五个（既有调用/测试零改动）。
     *   未包含的域不调用对应 source、不占用超时窗口，状态记为 [DomainStatus.SKIPPED]。
     */
    suspend fun build(domains: Set<Domain> = Domain.entries.toSet()): WidgetSnapshot {
        val nowMillis = clock.millis()
        val today = LocalDate.now(clock)
        val tomorrow = today.plusDays(1)
        val nowMin = LocalTime.now(clock).let { it.hour * 60 + it.minute }
        val monday = today.minusDays(((today.dayOfWeek.value + 6) % 7).toLong())
        val prefs = loadPrefs()
        return coroutineScope {
            // 日课表 + 周课表：同时请求且 source 支持合并读取时只读一次（见 [loadTimetableDomains]）
            val timetableWork = asyncIf(Domain.SCHEDULE in domains || Domain.WEEK in domains) {
                loadTimetableDomains(domains, today, tomorrow, monday)
            }
            val examsWork = asyncIf(Domain.EXAMS in domains) {
                loadDomain(Domain.EXAMS) { sources.exams() }
            }
            val energyWork = asyncIf(Domain.ENERGY in domains) {
                loadDomain(Domain.ENERGY) { sources.energy(nowMillis, prefs) }
            }
            val cardWork = asyncIf(Domain.BALANCE in domains) {
                loadDomain(Domain.BALANCE) { sources.card(nowMillis) }
            }

            val timetable = timetableWork?.await()
            val scheduleOutcome = timetable?.first
            val weekOutcome = timetable?.second
            val examsOutcome = examsWork?.await()
            val energyOutcome = energyWork?.await()
            val cardOutcome = cardWork?.await()
            val day = scheduleOutcome?.value
            val weekData = weekOutcome?.value
            WidgetSnapshot(
                currentWeek = day?.currentWeek,
                todayCourses = day?.todayCourses,
                tomorrowCourses = day?.tomorrowCourses,
                exams = examsOutcome?.value,
                balance = cardOutcome?.value,
                energy = energyOutcome?.value,
                fetchedAt = nowMillis,
                completeness = WidgetSnapshot.Completeness(
                    schedule = scheduleOutcome.statusOrSkipped(),
                    exams = examsOutcome.statusOrSkipped(),
                    week = weekOutcome.statusOrSkipped(),
                    energy = energyOutcome.statusOrSkipped(),
                    balance = cardOutcome.statusOrSkipped(),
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

    /**
     * 读取日课表 / 周课表两个域。
     *
     * 同时请求且 source 实现 [WidgetTimetableAggregator] → 合并为一次课表聚合读取（不重复读库）；
     * 聚合超时/失败 → 回退到下面的独立读取路径，保持「单域失败/超时不拖累另一域」的语义
     * （失败路径最多多等一个聚合超时窗口，只影响耗时、不影响降级结果）；
     * 只请求其中一个域，或 source 不支持聚合（单测 fake / 旧实现）→ 仍走 [WidgetSnapshotSources.schedule]
     * / [WidgetSnapshotSources.week] 两次独立读取，各自超时、互不拖累的既有语义不变。
     */
    private suspend fun loadTimetableDomains(
        domains: Set<Domain>,
        today: LocalDate,
        tomorrow: LocalDate,
        monday: LocalDate,
    ): Pair<DomainOutcome<WidgetSnapshotSources.ScheduleDay>?, DomainOutcome<WidgetSnapshotSources.Week>?> =
        coroutineScope {
            val aggregate = (sources as? WidgetTimetableAggregator)
                ?.takeIf { Domain.SCHEDULE in domains && Domain.WEEK in domains }
            if (aggregate != null) {
                val outcome = loadTimetableAggregate(aggregate, today, tomorrow, monday)
                if (outcome.status == DomainStatus.OK) {
                    return@coroutineScope outcome.dayOutcome() to outcome.weekOutcome()
                }
                // 合并读取超时/失败：回退到原有独立读取，保持两域各自的超时/失败隔离
                AppLog.w(TAG, "课表合并读取未成功（${outcome.status}），回退为日课表/周课表独立读取")
            }
            val scheduleWork = asyncIf(Domain.SCHEDULE in domains) {
                loadDomain(Domain.SCHEDULE) { sources.schedule(today, tomorrow) }
            }
            val weekWork = asyncIf(Domain.WEEK in domains) {
                loadDomain(Domain.WEEK) { sources.week(today, monday) }
            }
            scheduleWork?.await() to weekWork?.await()
        }

    @Suppress("TooGenericExceptionCaught") // 合并读取失败/超时：由调用方回退为独立读取，其余域不受影响
    private suspend fun loadTimetableAggregate(
        aggregator: WidgetTimetableAggregator,
        today: LocalDate,
        tomorrow: LocalDate,
        monday: LocalDate,
    ): TimetableOutcome {
        val value = try {
            withTimeoutOrNull(timeoutMs) {
                aggregator.timetable(today, tomorrow, monday).also { currentCoroutineContext().ensureActive() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppLog.w(TAG, "小组件课表合并域读取失败，日课表与周课表域留空", t)
            return TimetableOutcome(null, DomainStatus.FAILED)
        }
        return if (value == null) {
            AppLog.w(TAG, "小组件课表合并域读取超时（${timeoutMs}ms），日课表与周课表域留空")
            TimetableOutcome(null, DomainStatus.TIMEOUT)
        } else {
            TimetableOutcome(value, DomainStatus.OK)
        }
    }

    private data class TimetableOutcome(
        val value: WidgetSnapshotSources.Timetable?,
        val status: DomainStatus,
    ) {
        fun dayOutcome(): DomainOutcome<WidgetSnapshotSources.ScheduleDay> = DomainOutcome(value?.day, status)
        fun weekOutcome(): DomainOutcome<WidgetSnapshotSources.Week> = DomainOutcome(value?.week, status)
    }

    /** 只有本轮请求了该域才启动协程；未请求返回 null（不调用 source、不占超时） */
    private fun <T> CoroutineScope.asyncIf(
        enabled: Boolean,
        block: suspend () -> T,
    ): Deferred<T>? = if (enabled) async { block() } else null

    private fun <T : Any> DomainOutcome<T>?.statusOrSkipped(): DomainStatus =
        this?.status ?: DomainStatus.SKIPPED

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
