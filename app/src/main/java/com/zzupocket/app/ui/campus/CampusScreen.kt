package com.zzupocket.app.ui.campus

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChargingStation
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import com.zzupocket.app.ui.components.GlassCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.AppGraph
import com.zzupocket.app.BuildConfig
import com.zzupocket.app.automation.AutomationScheduler
import com.zzupocket.app.core.AppVersion
import com.zzupocket.app.domain.DockThirdSlot
import com.zzupocket.app.domain.UpdatePhase
import com.zzupocket.app.domain.formatMinuteOfDay
import com.zzupocket.app.domain.summaryLine
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.LocalShowDescriptions
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.launch

/**
 * 「校园」= 分组入口页（空教室已按需求从「课表」移到这里）。
 *
 * 只放用户功能入口；开发期的接口自检收在「登录状态」页里，且只在 debug 包显示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusScreen(
    onOpenLogin: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    /** 更多 → 网关认证：学校统一身份验证网关的状态与手动兜底 */
    onOpenGateway: () -> Unit = {},
    onOpenElectricity: () -> Unit = {},
    onOpenCard: () -> Unit = {},
    onOpenRooms: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    /** 更多 → 考试安排：平时也能查（考试数据本身就只在考前三四周才由教务发布） */
    onOpenExams: () -> Unit = {},
    /** 充电桩：用系统浏览器打开第三方站点（见 core.ExternalLinks.CHARGE_PILE） */
    onOpenCharge: () -> Unit = {},
    /** 「更多」里的固定入口：资讯雷达 / 学习记录。底栏第三格怎么选都不影响它们。 */
    onOpenNews: () -> Unit = {},
    onOpenFocus: () -> Unit = {},
    onOpenClassReminder: () -> Unit = {},
    /** 更多 → 通知与提醒 → 闹铃：按最早一节课叫起床（上午 / 下午 / 晚上 + 考试日） */
    onOpenAutomation: () -> Unit = {},
    onOpenAiProvider: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenWidgetSettings: () -> Unit = {},
    /**
     * 更多 → 开发者工具（仅开发者模式开启后可见）。
     *
     * 开启方式：**这一页页脚的版本号连点 7 次**（也保留关于页的同款入口）。
     * 放在「更多」而不是只有关于页：
     *  - 版本号是"应用元信息"，把它放在应用列表页脚语义正确；
     *  - 开发者工具的定位是"应用级功能入口"，与账号/网关同级更符合它的用法。
     */
    onOpenDeveloperTools: () -> Unit = {},
) {
    var loggedIn by remember { mutableStateOf(AppGraph.authRepository.isLoggedIn()) }
    // 从登录页返回时重新读一次：这一页没有自己的 ViewModel，否则会一直显示"登录 / 切换账号"
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        loggedIn = AppGraph.authRepository.isLoggedIn()
    }

    // 考试入口的副标题：只读本地缓存（不发网络），拿不到就显示空态。
    // 这一页没有 ViewModel，按 loggedIn 同款方式在 ON_RESUME 时刷新。
    var examSummary by remember { mutableStateOf("暂无考试安排") }
    LaunchedEffect(loggedIn) {
        examSummary = runCatchingCancellable {
            val exams = AppGraph.examRepository.cachedExams()
            exams.summaryLine(java.time.LocalDateTime.now())
        }.getOrDefault("暂无考试安排")
    }

    // 顶部状态条要显示的账号标识：优先学号（脱敏），没有就退回"已登录"。
    // 只读本地，不发网络；登录态变化时跟着重读。
    var accountLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(loggedIn) {
        accountLabel = if (!loggedIn) {
            null
        } else {
            runCatchingCancellable { AppGraph.scheduleRepository.settingsAccount() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { maskAccount(it) }
        }
    }

    // ── 检测更新：状态存放在 AppGraph.updateCenter（开屏已静默查过一次）──
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 勿扰访问权限只能跳系统设置授予，开关按下时先判定（见「通知与提醒」那几行）
    var dndAccess by remember { mutableStateOf(AppGraph.dndController.hasAccess()) }
    var permissionTarget by remember { mutableStateOf<AutomationPermissionTarget?>(null) }
    // 「显示描述」是全局偏好：改一下 AppNav 根部的 CompositionLocal 就会全树重组
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val granted = AppGraph.dndController.hasAccess()
        dndAccess = granted
        // 从系统设置授权回来：已打开的免打扰/静音需要重排一次，否则要等下一次系统事件才生效
        if (granted && (prefs.dndAutoEnabled || prefs.muteAutoEnabled)) {
            scope.launch { AutomationScheduler.reschedule(context, applyCurrent = true) }
        }
    }
    val currentVersion = remember { AppGraph.localVersionName() }
    val remoteRelease by AppGraph.updateCenter.release.collectAsState(initial = null)
    val mutedVersion by AppGraph.updateCenter.mutedVersion.collectAsState(initial = null)
    val showDot = AppVersion.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)
    var showUpdateDialog by remember { mutableStateOf(false) }

    // ── 页脚版本号连点 → 开发者模式 ──────────────────────────────────
    // 与关于页同一套交互（连点 7 次），但放在「更多」页页脚：版本号是应用元信息，
    // 放应用列表页脚语义正确，也让「开发者工具」能作为页面里的普通条目出现。
    val developerMode = prefs.developerModeEnabled
    var versionTapCount by remember { mutableIntStateOf(0) }
    var versionHint by remember { mutableStateOf<String?>(null) }

    fun registerVersionTap() {
        if (developerMode) return // 已开启就不用再数
        versionTapCount++
        val remaining = DEVELOPER_TAP_COUNT - versionTapCount
        when {
            remaining <= 0 -> {
                versionTapCount = 0
                versionHint = null
                scope.launch {
                    AppGraph.uiPrefsStore.setDeveloperModeEnabled(true)
                    Toast.makeText(context, "已进入开发者模式", Toast.LENGTH_SHORT).show()
                }
            }
            remaining <= 3 -> versionHint = "再点 $remaining 次进入开发者模式"
            else -> versionHint = null
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("更多") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                // 悬浮 dock 是覆盖层：垫出尾部余量，末尾条目能完整滚出胶囊
                .padding(bottom = DOCK_CLEARANCE),
        ) {
            // ── 顶部账号状态条（2026-12-12）─────────────────────────────
            // 原来要知道"登没登录"必须点进「账号」页。这里一条横条就答完了，
            // 也让下面的「账号」入口不再需要承担"状态展示"的职责。
            AccountStatusBar(
                loggedIn = loggedIn,
                account = accountLabel,
                onOpen = if (loggedIn) onOpenDiagnostics else onOpenLogin,
            )

            GroupTitle("账号与同步")
            EntryCard {
                // 「账号」条目已删除：顶部状态条已经是账号入口（显示学号 + 登录态 + 点击进入），
                // 再列一条同样跳 onOpenDiagnostics 的条目是重复。
                Entry(
                    Icons.Filled.VpnKey,
                    "网关认证",
                    "学校统一身份验证的状态与手动处理",
                    onOpenGateway,
                )
                Entry(
                    Icons.Filled.AutoAwesome,
                    "AI 提供商",
                    "资讯摘要 · DeepSeek 或兼容接口",
                    onOpenAiProvider,
                )
            }

            GroupTitle("通知与提醒")
            EntryCard {
                Entry(
                    Icons.Filled.NotificationsActive,
                    "课程与考试提醒",
                    when {
                        prefs.classReminderEnabled && prefs.examReminderEnabled ->
                            "课程与考试提醒均已开启"
                        prefs.classReminderEnabled ->
                            "课程提醒已开启 · 课前 ${prefs.classReminderLeadMinutes} 分钟通知"
                        prefs.examReminderEnabled ->
                            "考试提醒已开启 · 考前一天 ${formatMinuteOfDay(prefs.examReminderDayBeforeMinute)} " +
                                "与考前 ${prefs.examReminderLeadMinutes} 分钟"
                        else -> "上课前与考试前弹通知（默认关）"
                    },
                    onOpenClassReminder,
                )
                Entry(
                    Icons.Filled.Alarm,
                    "闹铃",
                    "上午 · 下午 · 晚上按最早一节课叫起床",
                    onOpenAutomation,
                )
                // 勿扰 / 静音共用一个特殊权限，不值得单开一页：开启时先弹窗要授权
                ListItem(
                    headlineContent = { Text("上课免打扰") },
                    supportingContent = {
                        val warning = prefs.dndAutoEnabled && !dndAccess
                        if (warning) {
                            DescriptionText("未授予勿扰访问权限 · 自动免打扰不会生效")
                        } else if (prefs.showDescriptions) {
                            DescriptionText("课程时段自动开勿扰，下课还原；你中途手动改过就不再干预")
                        }
                    },
                    trailingContent = {
                        Switch(
                            checked = prefs.dndAutoEnabled,
                            onCheckedChange = { wanted ->
                                if (wanted && !dndAccess) {
                                    permissionTarget = AutomationPermissionTarget.DND
                                } else {
                                    // 必须在同一条协程里先写完偏好再重排，否则重排可能读到旧值
                                    scope.launch {
                                        AppGraph.uiPrefsStore.setDndAutoEnabled(wanted)
                                        AutomationScheduler.reschedule(context, applyCurrent = true)
                                    }
                                }
                            },
                        )
                    },
                )
                ListItem(
                    headlineContent = { Text("上课静音") },
                    supportingContent = {
                        val warning = prefs.muteAutoEnabled && !dndAccess
                        if (warning) {
                            DescriptionText("未授予勿扰访问权限 · 自动静音不会生效")
                        } else if (prefs.showDescriptions) {
                            DescriptionText("课程时段切到静音（不振动），下课还原；你中途手动改过就不再干预")
                        }
                    },
                    trailingContent = {
                        Switch(
                            checked = prefs.muteAutoEnabled,
                            onCheckedChange = { wanted ->
                                if (wanted && !dndAccess) {
                                    permissionTarget = AutomationPermissionTarget.MUTE
                                } else {
                                    scope.launch {
                                        AppGraph.uiPrefsStore.setMuteAutoEnabled(wanted)
                                        AutomationScheduler.reschedule(context, applyCurrent = true)
                                    }
                                }
                            },
                        )
                    },
                )
            }

            GroupTitle("学习")
            EntryCard {
                Entry(Icons.Filled.MeetingRoom, "教室占用", "按楼查空教室", onOpenRooms)
                Entry(Icons.Filled.EventSeat, "图书馆座位预约", "学校原版网页", onOpenLibrary)
                // 考试安排：考试是季节性需求（期末周才密集），所以这里做成**永久入口**
                // ——低流量页面上的一个入口成本极低，保证「想查什么时候考试」时永远找得到；
                // 课表页那边则只让它在临考时浮现，不占日常的顶栏。
                Entry(Icons.AutoMirrored.Filled.EventNote, "考试安排", examSummary, onOpenExams)
                // 学习记录与资讯雷达：底栏可能显示它们（第三格三选一），
                // 但用户可能选「不显示」，所以这里必须保住这两个固定门。
                Entry(Icons.Filled.Timer, "学习记录", "学习时长与统计", onOpenFocus)
            }

            // 资讯雷达单独成组：它是「读资讯」而不是「学习工具」，
            // 和课表/空教室/图书馆放一起语义不搭。
            GroupTitle("资讯")
            EntryCard {
                Entry(Icons.Filled.Radar, "资讯雷达", "五个公开栏目 · 关注主题", onOpenNews)
            }

            GroupTitle("生活服务")
            EntryCard {
                Entry(Icons.Filled.Bolt, "电费", "照明 + 空调用量", onOpenElectricity)
                Entry(Icons.Filled.CreditCard, "校园卡", "余额与流水", onOpenCard)
                // 充电桩：**外链**，用系统浏览器打开第三方站点。
                // 首页也有一行入口，但首页模块可隐藏，这里是永远在的保底入口。
                Entry(
                    Icons.Filled.ChargingStation,
                    "充电桩空位",
                    "第三方站点 · 浏览器打开",
                    onOpenCharge,
                )
            }

            // 「外观」与「界面」合并：两组各只有 1 项和 2 项，分开是过度分组。
            GroupTitle("显示与界面")
            EntryCard {
                Entry(Icons.Filled.Palette, "配色与深色模式", "配色与深浅色", onOpenAppearance)
            }
            EntryCard {
                ListItem(
                    headlineContent = { Text("显示描述") },
                    // 开关自己这行说明也受控：关掉后整行只留标题 + 开关，不占副标题高度
                    supportingContent = if (prefs.showDescriptions) {
                        { DescriptionText("开启时显示原理、例外与错误原因") }
                    } else {
                        null
                    },
                    trailingContent = {
                        Switch(
                            checked = prefs.showDescriptions,
                            onCheckedChange = {
                                scope.launch { AppGraph.uiPrefsStore.setShowDescriptions(it) }
                            },
                        )
                    },
                )
                ListItem(
                    headlineContent = { Text("底栏第三格") },
                    supportingContent = if (prefs.showDescriptions) {
                        {
                            DescriptionText(
                                "记录 / 资讯雷达 / 不显示；两者的入口在「更多」里始终保留",
                            )
                        }
                    } else {
                        null
                    },
                )
                SingleChoiceSegmentedButtonRow(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                ) {
                    DockThirdSlot.entries.forEachIndexed { index, slot ->
                        SegmentedButton(
                            selected = prefs.dockThirdSlot == slot,
                            onClick = {
                                scope.launch { AppGraph.uiPrefsStore.setDockThirdSlot(slot) }
                            },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = DockThirdSlot.entries.size,
                            ),
                            label = {
                                Text(
                                    text = dockThirdSlotLabel(slot),
                                    // 411dp 宽下卡片与行内边距之后每格约 116dp：
                                    // 比 labelLarge 小 1sp，给「资讯雷达」和选中勾留出余量。
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }

            // 「小组件」与「系统」都是"应用自身"的事，合并成「应用」一组。
            // 「关于」也收到这里：它是应用元信息，放在「账号」组里不合语义。
            GroupTitle("应用")
            EntryCard {
                Entry(
                    Icons.Filled.SettingsInputAntenna,
                    "小组件设置",
                    "时间 / 地点 / 行样式 · 各桌面组件",
                    onOpenWidgetSettings,
                )
                // 有新 release 时副标题直接给出结论 + 图标红点；否则留一句"手动检查"的引导。
                Entry(
                    Icons.Filled.SystemUpdate,
                    "检测更新",
                    if (showDot) {
                        "发现新版本 v${remoteRelease?.version} · 点击查看"
                    } else {
                        "当前 v$currentVersion · 点这里手动检查"
                    },
                    { showUpdateDialog = true },
                    // 版本号 / 有无新版是状态，不是描述
                    alwaysShowSubtitle = true,
                    badge = showDot,
                )
                // 开发者模式入口在关于页里（连点版本号 7 次）
                Entry(Icons.Filled.Info, "关于", "数据来源、隐私与致谢", onOpenAbout)
                // 开发者工具：**只在开发者模式开启后出现**，与上面的条目同级。
                // 不开时这一行完全不存在，普通用户看不到任何痕迹。
                if (developerMode) {
                    Entry(
                        Icons.Filled.BugReport,
                        "开发者工具",
                        "接口自检 · 诊断输出 · 危险操作",
                        onOpenDeveloperTools,
                    )
                }
            }

            // ── 页脚版本号（连点 7 次进入开发者模式）────────────────────
            // 放组外面、页面最底部：它是应用元信息，不是功能入口，
            // 视觉重量要低，避免让普通用户以为"这行为什么能点"。
            Spacer(Modifier.height(20.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "ZZUPocket $currentVersion（${BuildConfig.VERSION_CODE}）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable(onClick = ::registerVersionTap)
                        .padding(vertical = 6.dp, horizontal = 12.dp),
                )
                versionHint?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showUpdateDialog) {
        UpdateCheckDialog(
            current = currentVersion,
            onDismiss = { showUpdateDialog = false },
            onMute = { version ->
                scope.launch { AppGraph.updateCenter.setUpdateMutedVersion(version) }
            },
        )
    }

    // 免打扰 / 静音的开关在列表里，权限弹窗挂在这一页：授权页回来后 ON_RESUME 会刷新真实状态
    permissionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { permissionTarget = null },
            title = { Text("需要「勿扰访问权限」") },
            text = {
                Text(
                    "上课自动免打扰与静音要改系统的勿扰模式和铃声模式，安卓要求单独授予这个权限。" +
                        "去系统设置里允许后，开关才会真正生效。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    permissionTarget = null
                    scope.launch {
                        when (target) {
                            AutomationPermissionTarget.DND -> AppGraph.uiPrefsStore.setDndAutoEnabled(true)
                            AutomationPermissionTarget.MUTE -> AppGraph.uiPrefsStore.setMuteAutoEnabled(true)
                        }
                        AutomationScheduler.reschedule(context, applyCurrent = true)
                    }
                    runCatching { context.startActivity(AppGraph.dndController.accessSettingsIntent()) }
                        .onFailure {
                            runCatching { context.startActivity(AppGraph.dndController.appDetailsIntent()) }
                        }
                }) { Text("去开启") }
            },
            dismissButton = {
                TextButton(onClick = { permissionTarget = null }) { Text("取消") }
            },
        )
    }
}

/** 更多页里需要「勿扰访问权限」的两个独立开关，决定授权弹窗确认后打开哪一个 */
private enum class AutomationPermissionTarget { DND, MUTE }

/** 分段按钮的短标签：与底栏 tab 文案对齐（记录 / 资讯雷达），第三项是隐藏 */
private fun dockThirdSlotLabel(slot: DockThirdSlot): String = when (slot) {
    DockThirdSlot.FOCUS -> "记录"
    DockThirdSlot.NEWS -> "资讯雷达"
    DockThirdSlot.NONE -> "隐藏"
}

@Composable
private fun GroupTitle(text: String) {
    // 与卡片的屏幕边距（16dp）对齐；今天/课表页的页边距也是 16dp，全局一个节奏
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun EntryCard(content: @Composable () -> Unit) {
    GlassCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Column(content = { content() })
    }
}

@Composable
private fun Entry(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    /** 登录态、版本号这类状态文案：即使关掉「显示描述」也要常显 */
    alwaysShowSubtitle: Boolean = false,
    /** 「有新东西」角标：图标右上角一枚小圆点（检测更新用） */
    badge: Boolean = false,
) {
    val enabled = onClick != null
    // 描述性副标题受开关控制；关掉时整个 supportingContent 为 null，
    // ListItem 收成单行高度，不是留一块空白。
    val shownSubtitle = subtitle.takeIf { alwaysShowSubtitle || LocalShowDescriptions.current }
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (shownSubtitle != null) {
            {
                Text(
                    shownSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        } else {
            null
        },
        leadingContent = {
            Box {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
                if (badge) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-2).dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.error),
                    )
                }
            }
        },
        trailingContent = {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        },
        modifier = if (enabled) Modifier.clickable(onClick = onClick!!) else Modifier,
    )
}

/**
 * 「检测更新」弹窗：结果三个分支 —— 有新版 / 已是最新 / 网络不通。
 *
 * 权衡过不做的事：
 *  · 不在 App 内下 APK 再装包 —— 那要 REQUEST_INSTALL_PACKAGES 权限和安装确认流，先做到"跳浏览器"；
 *  · 下载直链优先用 release assets 的 .apk（GitHub CDN），没有或打不开就退 release 页。
 */
@Composable
private fun UpdateCheckDialog(
    current: String,
    onDismiss: () -> Unit,
    onMute: (String) -> Unit,
) {
    val context = LocalContext.current
    val release by AppGraph.updateCenter.release.collectAsState(initial = null)
    val phase by AppGraph.updateCenter.phase.collectAsState(initial = UpdatePhase.Idle)

    // 弹窗判断不受「不再提醒」影响：进来了就把当前最新版说完，红点是否还亮由入口条自己管。
    val hasNew = AppVersion.shouldShowDot(current, release?.version, muted = null)

    fun open(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(context, "没有找到可用的浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    hasNew -> "发现新版本"
                    phase == UpdatePhase.Checking -> "正在检查更新"
                    else -> "检测更新"
                },
            )
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                when {
                    hasNew && release != null -> {
                        val r = release!!
                        Text(
                            text = "当前 v$current → 最新 v${r.version}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = r.notes.takeIf { it.isNotBlank() }
                                ?: "（这次 release 没写更新说明）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(10.dp))
                        DescriptionText("下载需能访问 GitHub")
                        Spacer(Modifier.height(120.dp))
                    }

                    phase == UpdatePhase.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp))
                            Text("正在连接 GitHub……", style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(24.dp))
                    }

                    release != null -> {
                        // 查到了但不是更新（比当前版本旧/等）
                        Text(
                            "当前已是最新版本 v$current",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(24.dp))
                    }

                    else -> {
                        Text(
                            text = if (phase == UpdatePhase.Done) {
                                "连不上 GitHub"
                            } else {
                                "点「检查更新」检查一次"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (phase == UpdatePhase.Done) {
                            DescriptionText("校园网可能拦截，可换移动数据再试")
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (hasNew && release != null) {
                TextButton(onClick = { open(release!!.downloadUrl ?: release!!.pageUrl) }) {
                    Text("去下载")
                }
            } else {
                TextButton(
                    onClick = { AppGraph.updateCenter.checkExplicit() },
                    enabled = phase != UpdatePhase.Checking,
                ) {
                    Text(if (phase == UpdatePhase.Checking) "检查中…" else "检查更新")
                }
            }
        },
        dismissButton = {
            if (hasNew && release != null) {
                Row {
                    TextButton(onClick = {
                        onMute(release!!.version)
                        onDismiss()
                    }) {
                        Text("不再提醒此版本")
                    }
                    TextButton(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        },
    )
}

/**
 * 连点多少次版本号进入开发者模式（Android 惯例是 7 次）。
 *
 * 与关于页共用同一个数值：两处都是"点版本号"，次数不同会造成困惑。
 */
private const val DEVELOPER_TAP_COUNT = 7

/**
 * 学号脱敏：保留首 4 位与末 2 位（如 `2024****01`）。
 *
 * 「更多」页顶部状态条用。不显示完整学号：这一页经常被人从旁边看到，
 * 而状态条只需要回答"是不是我自己的账号"。
 */
private fun maskAccount(raw: String): String {
    val t = raw.trim()
    return when {
        t.length >= 8 -> t.take(4) + "****" + t.takeLast(2)
        t.length >= 4 -> t.take(2) + "****"
        else -> t
    }
}

/**
 * 「更多」页顶部的账号状态条。
 *
 * 存在意义：原来判断"登没登录"必须点进「账号」页。一条横条把这件事前置，
 * 同时把「账号」入口的副标题从"状态展示"里解放出来。
 */
@Composable
private fun AccountStatusBar(
    loggedIn: Boolean,
    account: String?,
    onOpen: () -> Unit,
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clickable(onClick = onOpen),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                if (loggedIn) Icons.Filled.Person else Icons.AutoMirrored.Filled.Login,
                contentDescription = null,
                tint = if (loggedIn) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = when {
                        !loggedIn -> "未登录"
                        account != null -> account
                        else -> "已登录"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = if (loggedIn) "点这里查看账号与数据" else "点这里登录统一身份认证",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}
