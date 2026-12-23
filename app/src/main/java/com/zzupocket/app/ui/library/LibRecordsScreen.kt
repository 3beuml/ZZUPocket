package com.zzupocket.app.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.domain.LibRecordsSnapshot
import com.zzupocket.app.domain.LibRecord
import com.zzupocket.app.domain.LibRecordStats
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.FailureCard
import com.zzupocket.app.ui.components.toPageFailure
import com.zzupocket.app.ui.focus.FocusHeatmap
import com.zzupocket.app.ui.focus.HeatmapLegend
import com.zzupocket.app.ui.theme.AppTokens
import com.zzupocket.app.core.runCatchingCancellable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 图书馆「我的预约记录」（原生）：座位 + 空间 + 违约，顶部热力图按天聚合在馆时长（签到→签离）。
 *
 * 设计对齐"番茄钟 → 学习统计"页：GlassCard + FocusHeatmap（同一组件，分档换成在馆时长）。
 * 数据进页面现拉（v1 不落库）：6 个请求串行 ~2 秒，够快；会话过期给出"去图书馆页"指引
 * （WebView 打开会自动完成登录并抓回 token，用户无感）。
 */
data class LibRecordsState(
    val loading: Boolean = false,
    val snapshot: LibRecordsSnapshot? = null,
    /** 本次现拉失败（snapshot 若非空则是**缓存兜底**：内容可看，但要提示"这是旧数据"） */
    val loadFailed: Boolean = false,
    /** 现拉失败的原因（缓存兜底时用于横幅文案区分"会话过期"与"网络不通"） */
    val loadCause: Throwable? = null,
    val showReneges: Boolean = false,
    val selectedDay: LocalDate? = null,
    /** 「在馆习惯」区块是否展开（默认展开；用户可收起）。 */
    val insightsExpanded: Boolean = true,
) {
    /** 整页没内容可看（无缓存且现拉失败）→ 换"去登录"指引 */
    val needRelogin: Boolean get() = snapshot == null && loadFailed
}

class LibRecordsViewModel : ViewModel() {

    private val repo = AppGraph.libRecordRepository

    private val _state = MutableStateFlow(LibRecordsState())
    val state: StateFlow<LibRecordsState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, loadFailed = false, loadCause = null) }
        viewModelScope.launch {
            // 先把本地缓存摆出来（有就先显示，网络回来再被新数据顶掉）——
            // 这就是"不登录也能看历史记录"：记录是历史数据，拉过一次就一直可看。
            runCatchingCancellable { repo.cachedSnapshot() }.getOrNull()?.let { cached ->
                _state.update { if (it.snapshot == null) it.copy(snapshot = cached) else it }
            }
            runCatchingCancellable { repo.fetchAllWithCache() }
                .onSuccess { (snap, fromCache, cause) ->
                    _state.update {
                        it.copy(
                            loading = false,
                            snapshot = snap,
                            loadFailed = fromCache,
                            loadCause = cause,
                        )
                    }
                }
                .onFailure { e ->
                    // 走到这里 = 现拉失败**且**没有缓存：要么引导登录（会话失效），
                    // 要么报网络错误
                    _state.update {
                        it.copy(loading = false, loadFailed = true, loadCause = e)
                    }
                }
        }
    }

    fun toggleTab(reneges: Boolean) = _state.update { it.copy(showReneges = reneges, selectedDay = null) }

    fun selectDay(day: LocalDate?) = _state.update { it.copy(selectedDay = day) }

    fun toggleInsights() = _state.update { it.copy(insightsExpanded = !it.insightsExpanded) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibRecordsScreen(
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    vm: LibRecordsViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("我的预约记录") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                },
            )
        },
    ) { padding ->
        when {
            state.loading && state.snapshot == null -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }

            // 无缓存且拉取失败：统一失败卡。会话过期会映射成「打开图书馆页重新登录」专用指引，
            // 其余（断网 / 网关 / 服务端错误）按各自类型给出对应动作。
            state.snapshot == null -> LibFailurePane(
                padding = padding,
                cause = state.loadCause,
                onRetry = { vm.refresh() },
                onOpenLibrary = onOpenLibrary,
            )

            else -> RecordsBody(
                padding = padding,
                state = state,
                actions = RecordsActions(
                    onSelectDay = { vm.selectDay(it) },
                    onToggleTab = { vm.toggleTab(it) },
                    onToggleInsights = { vm.toggleInsights() },
                    onOpenLibrary = onOpenLibrary,
                    onRetry = { vm.refresh() },
                ),
            )
        }
    }
}

/** 记录列表里的用户动作（打包成对象，避免 composable 参数超过静态检查阈值）。 */
private data class RecordsActions(
    val onSelectDay: (LocalDate?) -> Unit,
    val onToggleTab: (Boolean) -> Unit,
    val onToggleInsights: () -> Unit,
    val onOpenLibrary: () -> Unit,
    val onRetry: () -> Unit,
)

@Composable
private fun RecordsBody(
    padding: androidx.compose.foundation.layout.PaddingValues,
    state: LibRecordsState,
    actions: RecordsActions,
) {
    val snap = state.snapshot ?: return
    val list = if (state.showReneges) snap.reneges else snap.records
    val minutes = snap.minutesByDay
    val today = remember { LocalDate.now() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
    ) {
        // 有缓存但本次没刷新成功：灰底 FailureCard 如实告知数据截至何时 + 按失败类型给下一步
        // （会话过期 → 打开图书馆页重新登录；其余 → 重试）。
        if (state.loadFailed) {
            item {
                FailureCard(
                    failure = libFailure(state.loadCause, snap.fetchedAt),
                    subtle = true,
                    onRetry = actions.onRetry,
                    onRelogin = actions.onOpenLibrary,
                )
            }
        }
        item { RecordsHeatmapCard(state, snap, today, actions.onSelectDay) }
        item { LibVisitInsightsSection(snap.insights, state.insightsExpanded, actions.onToggleInsights) }
        item { RecordsTabs(state, snap, actions.onToggleTab) }
        if (list.isEmpty()) item { RecordsEmptyCard(state.showReneges) }
        items(list) { record -> RecordCard(record) }
        item { RecordsFooter(snap) }
    }
}

/** 在馆时长热力图卡片（与学习统计页同款组件，指标换成在馆分钟数）。 */
@Composable
private fun RecordsHeatmapCard(
    state: LibRecordsState,
    snap: LibRecordsSnapshot,
    today: LocalDate,
    onSelectDay: (LocalDate?) -> Unit,
) {
    val minutes = snap.minutesByDay
    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(vertical = AppTokens.SpaceCard),
            verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall),
        ) {
            Text(
                text = "在馆时长热力图",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
            )
            FocusHeatmap(
                secondsByDay = minutes,
                today = today,
                selectedDay = state.selectedDay,
                onDayClick = { day -> onSelectDay(if (day == state.selectedDay) null else day) },
                tierOf = LibRecordStats::durationTier,
                modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
            )
            state.selectedDay?.let { day ->
                val mins = minutes[day] ?: 0
                val times = snap.countsByDay[day] ?: 0
                Text(
                    text = "${day.format(DateTimeFormatter.ISO_LOCAL_DATE)}：在馆 ${LibRecordStats.formatMinutes(mins)} · 预约 $times 次",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
                )
            }
            HeatmapLegend(
                Modifier.padding(horizontal = AppTokens.SpacePage),
                unitText = "颜色越深，在馆越久（签到→签离）",
            )
            Text(
                text = "按签到日统计；未签到、未签离或违约的记录不计入。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
            )
        }
    }
}

/** 「预约记录 / 违约记录」切换。 */
@Composable
private fun RecordsTabs(state: LibRecordsState, snap: LibRecordsSnapshot, onToggleTab: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = !state.showReneges,
            onClick = { onToggleTab(false) },
            label = { Text("预约记录（${snap.records.size}）") },
        )
        FilterChip(
            selected = state.showReneges,
            onClick = { onToggleTab(true) },
            label = { Text("违约记录（${snap.reneges.size}）") },
        )
    }
}

/** 列表为空时的说明卡。 */
@Composable
private fun RecordsEmptyCard(showReneges: Boolean) {
    GlassCard(Modifier.fillMaxWidth()) {
        Text(
            if (showReneges) {
                "没有违约记录。保持住：累计 3 次违约会被暂停预约权限 7 天。"
            } else {
                "还没有预约记录 —— 去图书馆约一次座位，回来刷新就能看到。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(AppTokens.SpaceCard),
        )
    }
}

/** 列表尾部的汇总说明。 */
@Composable
private fun RecordsFooter(snap: LibRecordsSnapshot) {
    Text(
        text = "共 ${snap.records.size} 条预约、${snap.reneges.size} 条违约 · 数据来自图书馆预约系统" +
            if (snap.complete) "" else " · 本次没有拉全，还有更早的记录没取到，点右上角刷新重试",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 24.dp),
    )
}

@Composable
private fun RecordCard(record: LibRecord) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    record.title.ifBlank { "（无地点信息）" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                StatusBadge(record.statusName)
            }
            Text(
                listOfNotNull(
                    record.kind,
                    record.range,
                    record.signInTime?.let { "签到 $it" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 状态徽章：文本里带"违约/异常"的标红，进行中的标主色，其余中性 */
@Composable
private fun StatusBadge(statusName: String) {
    if (statusName.isBlank()) return
    val (bg, fg) = when {
        statusName.contains("违约") || statusName.contains("异常") ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        statusName.contains("使用中") || statusName.contains("待") || statusName.contains("预约成功") ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        else ->
            MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(statusName, style = MaterialTheme.typography.labelSmall, color = fg)
    }
}

/**
 * 图书馆记录页的失败呈现：把「会话过期」翻译成「打开图书馆页重新登录」的专用指引
 * （图书馆会话来自 WebView，不是去登录页重登 CAS），其余类型走统一映射。
 */
private fun libFailure(cause: Throwable?, dataAsOf: Long?): FailurePresentation {
    val base = (cause ?: IllegalStateException("没有拿到图书馆数据")).toPageFailure(dataAsOf)
    if (base.kind != FailureKind.RELOGIN_REQUIRED) return base
    return base.copy(
        title = "图书馆会话已失效",
        actionLabel = "打开图书馆页重新登录",
        why = "图书馆的登录有效期很短（实测半天到两天就会过期），过期后原生查询会被拒绝；已缓存的记录仍可查看。",
        whatToDo = "点上方按钮打开图书馆页——会自动完成登录并抓回会话；回到这里点刷新，记录会重新拉取并存到本地，以后不登录也能看历史。",
    )
}

/** 没有任何缓存可看时的整页失败卡（统一组件，带可展开解释）。 */
@Composable
private fun LibFailurePane(
    padding: androidx.compose.foundation.layout.PaddingValues,
    cause: Throwable?,
    onRetry: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        FailureCard(
            failure = libFailure(cause, null),
            onRetry = onRetry,
            onRelogin = onOpenLibrary,
        )
    }
}
