package com.zzupocket.app.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.core.AppError
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.core.toFailurePresentation
import com.zzupocket.app.core.toUserMessage
import com.zzupocket.app.ui.components.toPageFailure
import com.zzupocket.app.data.prefs.UiPrefsStore
import com.zzupocket.app.data.repo.ElectricityRepository
import com.zzupocket.app.domain.DayUsage
import com.zzupocket.app.domain.EnergySample
import com.zzupocket.app.domain.EnergyStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.zzupocket.app.domain.ACCOUNT_TYPE_LIGHT
import com.zzupocket.app.domain.ACCOUNT_TYPE_AC
import com.zzupocket.app.core.runCatchingCancellable

/** 单个表计的界面状态 */
data class MeterUi(
    val kwh: Double? = null,
    val fetchedAt: Long? = null,
    val error: String? = null,
    /** 这一路的房间 ID；空 = 没设置（只有一路有值时，今天页就只显示一行「电量」） */
    val roomId: String = "",
)

data class TodayUiState(
    val loggedIn: Boolean = false,
    val light: MeterUi = MeterUi(),
    val ac: MeterUi = MeterUi(),
    val loading: Boolean = false,
    /** 任一表计用的是旧数据（离线 / 令牌失效） */
    val stale: Boolean = false,
    /**
     * 本次刷新失败时的**统一失败呈现**（标题 / 原因 / 动作 / 数据截至 / 可展开解释）。
     * null = 没有失败。旧字段 `error` 仍保留给逐表计的小字与既有测试。
     */
    val failure: FailurePresentation? = null,
    val roomHint: String = "",
    /** 近 7 天每天用了多少度（照明 + 空调分开，用来画堆叠小柱） */
    val trend: List<UsageTrendBar> = emptyList(),
    val trendTotalKwh: Double = 0.0,
    val trendCost: Double = 0.0,
    val trendAvgKwh: Double = 0.0,
    /** 电价（元/度），用来把用电量折算成钱 */
    val price: Double = EnergyStats.DEFAULT_PRICE_PER_KWH.toDouble(),
)

/** 趋势卡里的一根柱子 */
data class UsageTrendBar(
    val label: String,
    val light: Double,
    val ac: Double,
) {
    val total: Double get() = light + ac
}

private const val TREND_DAYS = 7
private val TREND_DAY_FMT = DateTimeFormatter.ofPattern("d", Locale.getDefault())

/** 当前页面可展示缓存的最新时间：兜底失败卡据此显示「数据截至」，不能谎称没有缓存。 */
private fun TodayUiState.cachedAt(): Long? =
    listOfNotNull(light.fetchedAt, ac.fetchedAt).maxOrNull()

/**
 * 今天页。构造参数带默认值，`viewModel()` 照常可用；单测可传假实现。
 *
 * [uiPrefs] 用 `by lazy` 包一层：`init {}` 的协程会用到它，
 * 而 Kotlin 的 `init` 先于构造参数赋值执行，直接读会编译报错。
 *
 * [auth]、[roomCatalog] 仍从 [AppGraph] 取：它们所在的包（`data.auth` / `data.room`）
 * 不在 `tools/check-architecture.sh` 允许 ui 直接依赖的白名单里。
 */
class TodayViewModel(
    private val repo: ElectricityRepository = AppGraph.electricityRepository,
    uiPrefsProvider: () -> UiPrefsStore = { AppGraph.uiPrefsStore },
    // 登录判断 + 房间表：与电费页是同一组依赖，复用同一个窄接口见 ElectricityPorts
    private val ports: com.zzupocket.app.ui.campus.ElectricityPorts = AppGraph.electricityPorts,
) : ViewModel() {
    private val uiPrefs: UiPrefsStore by lazy(uiPrefsProvider)
    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            // 首页是打开 App 第一眼看到的东西：任何一步失败都只能降级显示，
            // 不能让异常把协程打断（否则 loading 永远收不回、整页卡在转圈）。
            runCatchingCancellable {
                // 先从库里读 —— 断网也有东西显示
                loadFromDb()
            }.onFailure {
                _state.update { s ->
                    s.copy(loading = false, failure = it.toPageFailure(dataAsOf = s.cachedAt()))
                }
            }
            runCatchingCancellable { autoRefreshIfStale() }
                .onFailure { e ->
                    _state.update { s ->
                        s.copy(loading = false, failure = e.toPageFailure(dataAsOf = s.cachedAt()))
                    }
                }
        }
    }

    private suspend fun rooms(): Pair<String, String> {
        // 没有默认房间：用户设置优先，没设置就从本机已有读数反推（早期版本会把开发者自己的宿舍写死）
        return repo.effectiveRooms()
    }

    private suspend fun loadFromDb() {
        val (lightRoom, acRoom) = rooms()
        val light = repo.latest(ACCOUNT_TYPE_LIGHT, lightRoom)
        val ac = repo.latest(ACCOUNT_TYPE_AC, acRoom)
        _state.update {
            it.copy(
                loggedIn = ports.isLoggedIn(),
                light = MeterUi(light?.kwh, light?.ts, roomId = lightRoom),
                ac = MeterUi(ac?.kwh, ac?.ts, roomId = acRoom),
                roomHint = roomLabel(lightRoom, acRoom),
            )
        }
        loadTrend(lightRoom, acRoom)
    }

    /**
     * 近 7 天用电趋势。
     *
     * 学校不提供历史用电量接口，这里全用**本机采样**算出来（和电费页同一套口径），
     * 所以断网也有东西看；采样越频繁越准。
     */
    private suspend fun loadTrend(lightRoom: String, acRoom: String) {
        val prefs = uiPrefs.flow.first()
        val price = prefs.energyPricePerKwh.toDouble()
        if (lightRoom.isBlank() && acRoom.isBlank()) {
            _state.update { it.copy(trend = emptyList(), price = price) }
            return
        }
        val today = LocalDate.now()
        val since = EnergyStats.dayStart(today.minusDays(TREND_DAYS - 1L))
        val lightSamples = repo.readingsSince(ACCOUNT_TYPE_LIGHT, lightRoom, since)
            .map { EnergySample(it.ts, it.kwh) }
        val acSamples = repo.readingsSince(ACCOUNT_TYPE_AC, acRoom, since)
            .map { EnergySample(it.ts, it.kwh) }
        val daily = EnergyStats.mergeDaily(lightSamples, acSamples)
        val bars = (TREND_DAYS - 1 downTo 0).map { back ->
            val day = today.minusDays(back.toLong())
            val usage = daily[day] ?: DayUsage()
            UsageTrendBar(label = TREND_DAY_FMT.format(day), light = usage.light, ac = usage.ac)
        }
        val total = bars.sumOf { it.total }
        _state.update {
            it.copy(
                price = price,
                trend = bars,
                trendTotalKwh = total,
                trendCost = EnergyStats.cost(total, price),
                trendAvgKwh = EnergyStats.combinedDailyRate(lightSamples, acSamples),
            )
        }
    }

    private suspend fun autoRefreshIfStale() {
        if (!ports.isLoggedIn()) return
        val s = _state.value
        val newest = listOfNotNull(s.light.fetchedAt, s.ac.fetchedAt).maxOrNull()
        val age = newest?.let { System.currentTimeMillis() - it }
        if (age == null || age > AUTO_REFRESH_AFTER_MS) {
            doRefresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            runCatchingCancellable { doRefresh() }.onFailure {
                _state.update { s ->
                    s.copy(
                        loading = false,
                        stale = true,
                        failure = it.toPageFailure(dataAsOf = s.cachedAt()),
                    )
                }
            }
        }
    }

    /** 从登录页返回、或从后台切回来时调用 */
    fun onResume() {
        viewModelScope.launch {
            _state.update { it.copy(loggedIn = ports.isLoggedIn()) }
            runCatchingCancellable { autoRefreshIfStale() }.onFailure {
                _state.update { s ->
                    s.copy(loading = false, failure = it.toPageFailure(dataAsOf = s.cachedAt()))
                }
            }
        }
    }

    private suspend fun doRefresh() {
        _state.update { it.copy(loading = true) }
        // 整个刷新包在 runCatching 里：任何一步抛异常都要把 loading 收回来，
        // 否则刷新按钮会被 `if (loading) return` 永久拦下（0.36.x 同类事故）。
        runCatchingCancellable {
            val (lightRoom, acRoom) = rooms()
            val snap = repo.refreshAll(lightRoom, acRoom)

            val needRelogin = listOfNotNull(snap.light.error, snap.ac.error)
                .any { it is AppError.ReLoginRequired }

            // 统一失败呈现：取两路里第一个失败；「数据截至」用成功（或缓存）的那一路的最新时间
            val firstError = snap.light.error ?: snap.ac.error
            val dataAsOf = listOfNotNull(snap.light.fetchedAt, snap.ac.fetchedAt).maxOrNull()
            val failure = firstError?.toFailurePresentation(dataAsOf = dataAsOf, isOnline = AppGraph.isOnline())

            _state.update {
                it.copy(
                    loading = false,
                    loggedIn = ports.isLoggedIn() && !needRelogin,
                    light = MeterUi(
                        snap.light.kwh,
                        snap.light.fetchedAt,
                        snap.light.error?.toUserMessage(),
                        roomId = lightRoom,
                    ),
                    ac = MeterUi(
                        snap.ac.kwh,
                        snap.ac.fetchedAt,
                        snap.ac.error?.toUserMessage(),
                        roomId = acRoom,
                    ),
                    stale = snap.light.error != null || snap.ac.error != null,
                    failure = failure,
                    roomHint = roomLabel(lightRoom, acRoom),
                )
            }
            // 新读数落库了，趋势跟着重算
            loadTrend(lightRoom, acRoom)
        }.onFailure {
            _state.update { s ->
                s.copy(
                    loading = false,
                    stale = true,
                    failure = it.toPageFailure(dataAsOf = s.cachedAt()),
                )
            }
        }
    }

    /**
     * 房间的显示文案（今日页只有一行位置，所以这里是**一个**名字）：
     * 优先用照明那一路的可读名（空调那路若不同楼，电费页会明确标出来），
     * 其次是两串内部 ID，都没设置就什么都不显示（去电费页设置）。
     */
    private suspend fun roomLabel(lightRoom: String, acRoom: String): String {
        if (lightRoom.isBlank() && acRoom.isBlank()) return ""
        val prefs = uiPrefs.flow.first()
        val picked = (prefs.lightRoomLabel ?: prefs.acRoomLabel).orEmpty()
        if (picked.isNotBlank()) return picked
        // 没选过房间也不给用户看内部代码：用房表反查出寝室号（柳20-101）
        return ports.roomLabel(lightRoom.ifBlank { acRoom })
            ?: "照明 ${lightRoom.ifBlank { "未设置" }} / 空调 ${acRoom.ifBlank { "未设置" }}"
    }

    companion object {
        /** 超过这个时间就自动刷新一次（避免每次切 tab 都打接口） */
        private const val AUTO_REFRESH_AFTER_MS = 5 * 60 * 1000L
    }
}
