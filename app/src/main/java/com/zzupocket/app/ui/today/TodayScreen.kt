package com.zzupocket.app.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.FailureCard
import com.zzupocket.app.ui.theme.AppTokens
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zzupocket.app.AppGraph
import com.zzupocket.app.domain.energyAlertLevel
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private val TIME_FMT = SimpleDateFormat("HH:mm", Locale.getDefault())

/**
 * 「首页」页（原「今天」）。
 *
 * 结构：**今天的时间轴**（上课 / 已完成的专注）+ 今天的日程 + 几张现成数据的卡片（电费、校园卡）。
 * 时间轴只做"我这一天长什么样"，不做成就/打卡那套通用番茄钟的东西，
 * 也不画课间空档、不提示"够不够一个番茄"—— 那些是替用户做安排，属于噪音。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    onOpenLogin: () -> Unit,
    actions: TodayActions,
    vm: TodayViewModel = viewModel(),
    timelineVm: TodayTimelineViewModel = viewModel(),
    cardVm: TodayCardViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val timeline by timelineVm.state.collectAsStateWithLifecycle()
    val card by cardVm.state.collectAsStateWithLifecycle()

    // 首页模块自定义（issue #19）：顺序 + 隐藏，从 UiPrefs 读
    val scope = rememberCoroutineScope()
    val uiPrefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = null)
    val moduleLayout = remember(uiPrefs) {
        TodayModules.resolved(uiPrefs?.todayModuleOrder.orEmpty(), uiPrefs?.todayModulesHidden.orEmpty())
    }
    var showModuleEditor by remember { mutableStateOf(false) }

    // 从登录页返回、或从后台切回来时重新确认登录态并补一次刷新。
    // 少了这一步，登录成功回到「今天」仍会显示"未登录"——因为 ViewModel 不会重建。
    // 时间轴和校园卡也要重算：刚在专注页记完一笔，回到这里就该看到。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.onResume()
        timelineVm.reload()
        cardVm.reload()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("首页") },
                actions = {
                    IconButton(onClick = { showModuleEditor = true }) {
                        Icon(Icons.Filled.Tune, contentDescription = "自定义首页模块")
                    }
                    // 这一格进的是「账号」页（不是「更多」菜单）：图标用账号头像，读屏描述跟着页面名走
                    IconButton(onClick = actions.onOpenDiagnostics) {
                        Icon(Icons.Filled.AccountCircle, contentDescription = "账号")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = AppTokens.SpacePage)
                .verticalScroll(rememberScrollState())
                // 悬浮 dock 是覆盖层：内容从胶囊底下穿过，这里垫出尾部余量，
                // 让"校园卡"那最后一个卡能完整滚出胶囊（见 DOCK_CLEARANCE）。
                .padding(bottom = DOCK_CLEARANCE),
            verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceBetweenCards),
        ) {
            Spacer(Modifier.height(4.dp))

            if (!state.loggedIn && state.light.kwh == null && state.ac.kwh == null) {
                LoginPromptCard(onOpenLogin)
            }

            // 模块按用户自定义的顺序渲染（issue #19）；隐藏的模块直接不出现。
            // 每个模块的加载/数据逻辑不变，这里只管"排不排、排哪"。
            moduleLayout.forEach { (moduleId, visible) ->
                if (!visible) return@forEach
                when (moduleId) {
                    TodayModules.TODAY_MODULE_TIMELINE ->
                        // ① 今天的时间轴：上课 / 已完成的专注（课间空档不画，见 TodayTimelineCard 的注释）
                        TodayTimelineCard(state = timeline, onOpenSchedule = actions.onOpenSchedule)

                    TodayModules.TODAY_MODULE_SCHEDULE ->
                        // ② 今天的日程：自己在课表里加的（没有就不显示这张卡）
                        TodayCustomScheduleCard(
                            entries = timeline.customEntries,
                            onOpenSchedule = actions.onOpenSchedule,
                        )

                    TodayModules.TODAY_MODULE_GRID ->
                        // ①.5 功能宫格：全 App 功能入口的总入口，固定显示。
                        // 原来这里是三行单独的快速入口（图书馆 / 空教室 / 充电桩），现在并成一张两行四列的宫格。
                        // 充电桩是**外链**，用系统浏览器打开第三方站点：不在 App 内 WebView 打开是刻意的 ——
                        // 那是第三方站点，可能随时改版/失效，App 侧只提供入口，不承担渲染与数据准确性。
                        FeatureGrid(
                            actions = FeatureGridActions(
                                onOpenRooms = actions.onOpenRooms,
                                onOpenLibrary = actions.onOpenLibrary,
                                onOpenExams = actions.onOpenExams,
                                onOpenFocus = actions.onOpenFocus,
                                onOpenNews = actions.onOpenNews,
                                onOpenCharge = actions.onOpenCharge,
                                onOpenElectricity = actions.onOpenElectricity,
                                onOpenCard = actions.onOpenCard,
                            ),
                        )

                    TodayModules.TODAY_MODULE_ELECTRICITY ->
                        // ③ 宿舍电量（底部带"近 7 天"摘要行，完整的趋势图在电费页）
                        ElectricityCard(
                            state = state,
                            onRefresh = vm::refresh,
                            onOpenLogin = onOpenLogin,
                            onOpen = actions.onOpenElectricity,
                        )

                    TodayModules.TODAY_MODULE_CARD ->
                        // ④ 校园卡：余额 + 今日消费
                        TodayCardBalanceCard(state = card, onOpen = actions.onOpenCard)
                }
            }

            Spacer(Modifier.height(4.dp))
        }
    }

    if (showModuleEditor) {
        TodayModuleEditorSheet(
            layout = moduleLayout,
            onDismiss = { showModuleEditor = false },
            onSave = { order, hidden ->
                showModuleEditor = false
                scope.launch {
                    AppGraph.uiPrefsStore.setTodayModules(order, hidden)
                }
            },
        )
    }
}

/** 首页各个入口的去向（导航层 AppNav 提供） */
data class TodayActions(
    /** 顶栏右上角的账号入口（进「账号」页：登录态、重新登录、退出登录、研究生教务） */
    val onOpenDiagnostics: () -> Unit = {},
    val onOpenSchedule: () -> Unit = {},
    val onOpenElectricity: () -> Unit = {},
    val onOpenCard: () -> Unit = {},
    val onOpenLibrary: () -> Unit = {},
    val onOpenRooms: () -> Unit = {},
    /** 充电桩：用系统浏览器打开第三方站点（宫格里的入口，见 FeatureGrid） */
    val onOpenCharge: () -> Unit = {},
    /** 功能宫格里的另外三个入口：考试安排、学习记录、资讯雷达（设置页只放账号与设置） */
    val onOpenExams: () -> Unit = {},
    val onOpenFocus: () -> Unit = {},
    val onOpenNews: () -> Unit = {},
)

/**
 * 首页模块自定义编辑器（issue #19）：每行一个模块——可见开关 + 上/下移按钮。
 *
 * 「今天的时间轴」恒显示、固定第一，不出现在这个列表里；
 * 其余模块（功能宫格、今天的日程、宿舍电量、校园卡）都出现在列表里、都能调序；
 * 其中「功能宫格」是功能入口总入口，勾选框禁用（不可隐藏），但上/下移可用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TodayModuleEditorSheet(
    layout: List<Pair<String, Boolean>>,
    onDismiss: () -> Unit,
    onSave: (order: List<String>, hidden: Set<String>) -> Unit,
) {
    // 本地编辑态：确认时才落盘
    val items = remember(layout) {
        mutableStateListOf<Pair<String, Boolean>>().apply {
            addAll(layout.filter { it.first !in TodayModules.FIXED_TOP })
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = AppTokens.SpacePage)
                .padding(bottom = 24.dp),
        ) {
            Text("自定义首页模块", style = MaterialTheme.typography.titleLarge)
            Text(
                "「今天的时间轴」固定在最前；其余模块可调序。「功能宫格」是功能入口总入口，" +
                    "始终显示、不可隐藏，但可以调整顺序。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            items.forEachIndexed { index, (id, visible) ->
                val alwaysVisible = id in TodayModules.ALWAYS_VISIBLE
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = visible,
                        enabled = !alwaysVisible,
                        onCheckedChange = { v ->
                            items[index] = id to v
                        },
                    )
                    Text(
                        TodayModules.LABELS[id].orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (visible) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (index > 0) {
                        IconButton(onClick = {
                            if (index > 0) items.move(index, index - 1)
                        }) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "上移")
                        }
                    } else {
                        Spacer(Modifier.width(48.dp))
                    }
                    if (index < items.size - 1) {
                        IconButton(onClick = { items.move(index, index + 1) }) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "下移")
                        }
                    } else {
                        Spacer(Modifier.width(48.dp))
                    }
                }
            }
            Button(
                // 存盘时把固定第一的模块写回顺序表开头：顺序表自洽，不依赖解析时再钉一遍；
                // 不可隐藏的模块（功能宫格）不进隐藏集合，即便旧数据里曾有也不怕（resolved 会兜底）
                onClick = {
                    onSave(
                        TodayModules.FIXED_TOP + items.map { it.first },
                        items.filter { !it.second && it.first !in TodayModules.ALWAYS_VISIBLE }
                            .map { it.first }
                            .toSet(),
                    )
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("保存") }
        }
    }
}

/** Compose 的 StateList 没有现成的 move：摘出再插回去 */
private fun SnapshotStateList<Pair<String, Boolean>>.move(from: Int, to: Int) {
    if (from == to || from !in indices || to !in indices) return
    val item = removeAt(from)
    add(to, item)
}

@Composable
private fun LoginPromptCard(onOpenLogin: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("未登录", style = MaterialTheme.typography.titleMedium)
            Text("登录后可以查看电费、校园卡、课表与图书馆。", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onOpenLogin) {
                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("登录")
            }
        }
    }
}

@Composable
private fun ElectricityCard(
    state: TodayUiState,
    onRefresh: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpen: () -> Unit,
) {
    val allEmpty = state.light.kwh == null && state.ac.kwh == null

    GlassCard(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(8.dp))
                Text("宿舍电量", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                if (state.loading) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                } else {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                    }
                }
            }

            if (allEmpty && state.light.error == null && state.ac.error == null) {
                Text(
                    if (state.loggedIn) "还没有读数，点右上角刷新试试" else "登录后查看",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!state.loggedIn) {
                    OutlinedButton(onClick = onOpenLogin) { Text("去登录") }
                }
                return@Column
            }

            // 只有一路表计的楼（亿达学生公寓、洛阳校区、留学生公寓）就显示一行「电量」，
            // 别摆一个空的空调行；两套表计时才分开显示（独立账户，余额不能互抵，不做合计）
            val single = (state.light.roomId.isNotBlank() && state.ac.roomId.isBlank()) ||
                (state.light.roomId.isBlank() && state.ac.roomId.isNotBlank())
            if (single) {
                val meter = state.light.takeIf { it.roomId.isNotBlank() } ?: state.ac
                MeterRow(
                    icon = Icons.Filled.Bolt,
                    label = "电量",
                    meter = meter,
                )
            } else {
                MeterRow(
                    icon = Icons.Filled.Lightbulb,
                    label = "照明",
                    meter = state.light,
                )
                MeterRow(
                    icon = Icons.Filled.AcUnit,
                    label = "空调",
                    meter = state.ac,
                )
            }

            if (state.roomHint.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = state.roomHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    val newest = listOfNotNull(state.light.fetchedAt, state.ac.fetchedAt).maxOrNull()
                    val oldest = listOfNotNull(state.light.fetchedAt, state.ac.fetchedAt).minOrNull()
                    val label = when {
                        newest == null -> "尚无数据"
                        oldest == null || newest == oldest -> "数据截至 ${TIME_FMT.format(Date(newest))}"
                        else -> "数据截至 ${TIME_FMT.format(Date(oldest))} ~ ${TIME_FMT.format(Date(newest))}"
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.stale) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            // 近 7 天迷你趋势 + 摘要行：数字给在门口，完整柱状图去电费页看（整卡可点）
            if (state.trendTotalKwh > 0.0) {
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                MiniTrend(state.trend)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "近 7 天合计 ${formatKwh(state.trendTotalKwh)} 度 · 约 ¥${formatKwh(state.trendCost)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // 统一失败提示：标题 / 原因 / 一个可执行动作 / 数据截至 / 可展开的「为什么会这样 · 我该怎么办」。
            // 逐表计的「查询失败」仍由 MeterRow 标出；这里只给整张卡一份可操作的说明。
            state.failure?.let { failure ->
                FailureCard(
                    failure = failure,
                    modifier = Modifier.padding(top = 6.dp),
                    onRetry = onRefresh,
                    onRelogin = onOpenLogin,
                )
            }
        }
    }
}

@Composable
private fun MeterRow(icon: ImageVector, label: String, meter: MeterUi) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(48.dp))

        if (meter.kwh == null) {
            Text(
                text = if (meter.error != null) "查询失败" else "—",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = "${formatKwh(meter.kwh)} 度",
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.width(8.dp))
            // 「已欠费」「电量偏低」与电费页、桌面小组件是同一个词（energyAlertLevel）
            energyAlertLevel(meter.kwh).takeIf { it.alerts() }?.let { alert ->
                Text(
                    alert.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun formatKwh(v: Double): String =
    if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

/**
 * 7 天用电迷你柱：照明（主色）在上、空调（第三色）在下，双色堆叠、无轴无标签。
 * 高度按 7 天里"照明+空调"最大的那天归一化 —— 只求一眼看出哪天用得多。
 */
@Composable
private fun MiniTrend(bars: List<UsageTrendBar>) {
    val maxTotal = bars.maxOf { it.light + it.ac }.coerceAtLeast(0.1)
    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        bars.forEach { bar ->
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val totalDp = 32.0 * (bar.light + bar.ac) / maxTotal
                if (totalDp > 0.5) {
                    val lightDp = 32.0 * bar.light / maxTotal
                    if (lightDp >= 1.0) {
                        Box(
                            Modifier
                                .fillMaxWidth(0.55f)
                                .height(lightDp.dp)
                                .clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth(0.55f)
                            .height((32.0 * bar.ac / maxTotal).dp)
                            .background(MaterialTheme.colorScheme.tertiary),
                    )
                } else {
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
    }
}
