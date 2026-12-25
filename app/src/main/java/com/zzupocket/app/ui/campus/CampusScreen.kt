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
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SettingsInputAntenna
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
import com.zzupocket.app.domain.AppReleaseRules
import com.zzupocket.app.domain.DockThirdSlot
import com.zzupocket.app.domain.UpdateChannel
import com.zzupocket.app.domain.UpdatePhase
import com.zzupocket.app.domain.formatMinuteOfDay
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.LocalShowDescriptions
import com.zzupocket.app.ui.components.maskStudentId
import com.zzupocket.app.ui.nav.DOCK_CLEARANCE
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.launch

/**
 * 「设置」页：只放账号与设置（2026-12-20 由「更多」改名并重组）。
 *
 * 重组前这一页 20 行里只有 8 行是功能入口，其余 12 行是设置和应用管理，而且入口行和原地生效的
 * 开关长得一模一样。现在功能入口全部挪到首页的功能宫格（教室占用、图书馆、考试安排、学习记录、
 * 资讯雷达、充电桩、电费、校园卡），这一页按四组排：
 *   账号（置顶）→ 账号与登录 → 通知与提醒 → 显示与界面 → 应用。
 * 单个功能自己的设置留在功能页：课表页的课程表设置、电费页的房间与电价、资讯雷达的 AI 提供商。
 *
 * 这一页没有自己的 ViewModel：登录态、偏好都直接读 AppGraph，并在 ON_RESUME 时重读。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CampusScreen(actions: SettingsActions) {
    var loggedIn by remember { mutableStateOf(AppGraph.authRepository.isLoggedIn()) }
    // 顶部账号条要显示的账号标识：优先学号（脱敏），没有就退回"已登录"。
    // 只读本地，不发网络；登录态变化时跟着重读。
    var accountLabel by remember { mutableStateOf<String?>(null) }
    // 登录态什么时候到期：令牌里的 exp。同样只读本地，不发网络。
    var loginExpiresAt by remember { mutableStateOf<Long?>(null) }
    // 回到这一页的次数：学号要跟着它重读。已登录时也能从账号页「重新登录」换一个账号，
    // 那时 loggedIn 一直是 true —— 只盯着登录态，账号条会一直显示上一个账号。
    var resumeCount by remember { mutableIntStateOf(0) }
    // 从登录页返回时重新读一次：这一页没有自己的 ViewModel，否则会一直显示"登录 / 切换账号"
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        loggedIn = AppGraph.authRepository.isLoggedIn()
        loginExpiresAt = AppGraph.authRepository.casTokenExpiresAt()
        resumeCount++
    }
    LaunchedEffect(loggedIn, resumeCount) {
        accountLabel = if (!loggedIn) {
            null
        } else {
            runCatchingCancellable { AppGraph.scheduleRepository.settingsAccount() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { maskStudentId(it) }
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
    val releases by AppGraph.updateCenter.releases.collectAsState(initial = null)
    val mutedVersion by AppGraph.updateCenter.mutedVersion.collectAsState(initial = null)
    val updateChannel = prefs.updateChannel
    val remoteRelease = remember(releases, updateChannel) {
        AppReleaseRules.latestForChannel(releases.orEmpty(), updateChannel)
    }
    val showDot = AppVersion.shouldShowDot(currentVersion, remoteRelease?.version, mutedVersion)
    val updateSummary = if (showDot) {
        buildString {
            append("发现新版本 v${remoteRelease?.version}")
            if (remoteRelease?.isPrerelease == true) append(" · 预发布")
            append(" · 点击查看")
        }
    } else {
        buildString {
            append("当前 v$currentVersion")
            if (AppVersion.isPrerelease(currentVersion)) append(" · 预发布")
            append(" · 点这里手动检查")
        }
    }
    var showUpdateDialog by remember { mutableStateOf(false) }

    // ── 页脚版本号连点 → 开发者模式 ──────────────────────────────────
    // 与关于页同一套交互（连点 7 次），但放在「设置」页页脚：版本号是应用元信息，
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
        topBar = { TopAppBar(title = { Text("设置") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                // 悬浮 dock 是覆盖层：垫出尾部余量，末尾条目能完整滚出胶囊
                .padding(bottom = DOCK_CLEARANCE),
        ) {
            // ── 账号（置顶）：这一页首先回答"我是谁、登录还有效吗" ──────────
            // 一条横条答完"登没登录"，点进去才是账号页（退出登录、研究生教务）。
            AccountStatusBar(
                loggedIn = loggedIn,
                account = accountLabel,
                expiresAt = loginExpiresAt,
                onOpen = if (loggedIn) actions.onOpenAccount else actions.onOpenLogin,
            )

            GroupTitle("账号与登录")
            EntryCard {
                Entry(
                    Icons.Filled.VpnKey,
                    "网关认证",
                    "学校统一身份验证的状态与手动处理",
                    actions.onOpenGateway,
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
                    actions.onOpenClassReminder,
                )
                Entry(
                    Icons.Filled.Alarm,
                    "闹铃",
                    "上午 · 下午 · 晚上按最早一节课叫起床",
                    actions.onOpenAutomation,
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

            // 小组件是"界面上显示什么"的一部分：从「应用」组挪到这里，和配色、底栏放一起
            GroupTitle("显示与界面")
            EntryCard {
                Entry(Icons.Filled.Palette, "配色与深色模式", "配色与深浅色", actions.onOpenAppearance)
                Entry(
                    Icons.Filled.SettingsInputAntenna,
                    "小组件设置",
                    "时间 / 地点 / 行样式 · 各桌面组件",
                    actions.onOpenWidgetSettings,
                )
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
                                "记录 / 资讯雷达 / 不显示；两者在首页功能宫格里始终有入口",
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

            // 「关于」「反馈与诊断」都是"应用自身"的事，和检测更新一起归到「应用」一组。
            // 顺序（2026-12-24）：备份 → 反馈与诊断 → 检测更新 → 关于 → 开发者工具（仅开发者模式）。
            // 遇到问题先找反馈与诊断；更新与关于是元信息放后面；开发者工具最后且默认不可见。
            GroupTitle("应用")
            EntryCard {
                Entry(
                    Icons.Filled.Backup,
                    "学习记录备份",
                    "导出/恢复 JSON · 换机或卸载前保存",
                    actions.onOpenFocusBackup,
                )
                // 普通用户也能进的反馈入口：导出诊断日志、看登录状态详情、清除本地数据。
                // 以前日志导出只在开发者工具里，失败提示写着"导出日志反馈"却走不通。
                Entry(
                    Icons.Filled.Feedback,
                    "反馈与诊断",
                    "导出日志 · 登录状态详情 · 清除本地数据",
                    actions.onOpenFeedback,
                )
                // 有新 release 时副标题直接给出结论 + 图标红点；否则留一句"手动检查"的引导。
                Entry(
                    Icons.Filled.SystemUpdate,
                    "检测更新",
                    updateSummary,
                    { showUpdateDialog = true },
                    // 版本号 / 有无新版是状态，不是描述
                    alwaysShowSubtitle = true,
                    badge = showDot,
                )
                Entry(Icons.Filled.Info, "关于", "数据来源、隐私与致谢", actions.onOpenAbout)
                // 开发者工具：**只在开发者模式开启后出现**，与上面的条目同级。
                // 不开时这一行完全不存在，普通用户看不到任何痕迹。
                if (developerMode) {
                    Entry(
                        Icons.Filled.BugReport,
                        "开发者工具",
                        "接口自检 · 小组件几何 · 退出开发者模式",
                        actions.onOpenDeveloperTools,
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
            channel = updateChannel,
            onChannelChange = { channel ->
                scope.launch { AppGraph.uiPrefsStore.setUpdateChannel(channel) }
            },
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

/** 设置页里需要「勿扰访问权限」的两个独立开关，决定授权弹窗确认后打开哪一个 */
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
    channel: UpdateChannel,
    onChannelChange: (UpdateChannel) -> Unit,
    onDismiss: () -> Unit,
    onMute: (String) -> Unit,
) {
    val context = LocalContext.current
    val releases by AppGraph.updateCenter.releases.collectAsState(initial = null)
    val phase by AppGraph.updateCenter.phase.collectAsState(initial = UpdatePhase.Idle)
    val release = remember(releases, channel) {
        AppReleaseRules.latestForChannel(releases.orEmpty(), channel)
    }

    // 弹窗判断不受「不再提醒」影响：进来了就把当前通道的最新版说完，红点是否还亮由入口条自己管。
    val hasNew = AppVersion.shouldShowDot(current, release?.version, muted = null)
    val currentIsPrerelease = AppVersion.isPrerelease(current)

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
                    hasNew -> if (release?.isPrerelease == true) "发现预发布版本" else "发现新版本"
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
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    UpdateChannel.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = channel == option,
                            onClick = { onChannelChange(option) },
                            shape = SegmentedButtonDefaults.itemShape(index, UpdateChannel.entries.size),
                        ) {
                            Text(if (option == UpdateChannel.STABLE) "正式版" else "预发布")
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "正式版只检查稳定版本；预发布通道会同时接收 RC 候选版，可能不稳定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                when {
                    hasNew && release != null -> {
                        val r = release
                        Text(
                            text = buildString {
                                append("当前 v$current → 最新 v${r.version}")
                                append(if (r.isPrerelease) " · 预发布" else " · 正式版")
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (r.isPrerelease) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "这是预发布版本，可能不稳定；遇到问题欢迎反馈。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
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

                    releases != null -> {
                        when {
                            release == null -> Text(
                                "没有查到可用版本",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            currentIsPrerelease && channel == UpdateChannel.STABLE -> {
                                Text(
                                    "当前是预发布版本 v$current",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "正式版通道最新为 v${release.version}（比当前旧）。" +
                                        "想接收后续 RC，可切换到上面的「预发布」通道。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            channel == UpdateChannel.PRERELEASE -> Text(
                                "当前已是预发布通道最新版本 v$current",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            else -> Text(
                                "当前已是最新正式版 v$current",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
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
            val r = release
            if (hasNew && r != null) {
                TextButton(onClick = { open(r.downloadUrl ?: r.pageUrl) }) {
                    Text(if (r.isPrerelease) "去下载预发布版" else "去下载")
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
            val r = release
            if (hasNew && r != null) {
                Row {
                    TextButton(onClick = {
                        onMute(r.version)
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
 * 「设置」页顶部的账号条（置顶）。
 *
 * 一条横条回答"我是谁、登录还有效吗"：账号、登录态、什么时候到期。点进去才是账号页
 * （退出登录、研究生教务）。不显示完整学号：这一页经常被人从旁边看到，
 * 而状态条只需要回答"是不是我自己的账号"。
 */
@Composable
private fun AccountStatusBar(
    loggedIn: Boolean,
    /** 脱敏学号；null = 本机没记下学号，退回"已登录" */
    account: String?,
    /** 登录令牌的到期时间（毫秒）；null = 读不到到期时间 */
    expiresAt: Long?,
    onOpen: () -> Unit,
) {
    // 到期提示：只剩没几天就提醒一句（令牌约一个月一过期，过期后要重新登录一次）
    val daysLeft = expiresAt?.let { ((it - System.currentTimeMillis()) / DAY_MS).toInt() }
    val expiring = loggedIn && daysLeft != null && daysLeft in 0..EXPIRING_SOON_DAYS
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
                    text = accountSubtitle(loggedIn, expiresAt, daysLeft),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (expiring) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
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

/** 登录还剩几天（含）时，账号条改成提醒 */
private const val EXPIRING_SOON_DAYS = 2

private const val DAY_MS = 24 * 60 * 60 * 1000L

/**
 * 账号条第二行：没登录 → 去登录；登录了 → 什么时候到期（快到期时改成提醒）。
 * 纯函数，单测直接钉文案。
 */
internal fun accountSubtitle(loggedIn: Boolean, expiresAt: Long?, daysLeft: Int?): String = when {
    !loggedIn -> "点这里登录统一身份认证"
    expiresAt == null -> "点这里管理账号与本地数据"
    daysLeft != null && daysLeft in 0..EXPIRING_SOON_DAYS ->
        if (daysLeft <= 0) "登录今天过期 · 点这里重新登录" else "登录将在 $daysLeft 天后过期 · 点这里重新登录"
    else -> "登录有效至 ${java.text.SimpleDateFormat(EXPIRY_PATTERN, java.util.Locale.getDefault()).format(java.util.Date(expiresAt))} · 点这里管理账号"
}

internal const val EXPIRY_PATTERN = "M月d日 HH:mm"

/** 「设置」页各个条目点了去哪儿（导航层 AppNav 提供） */
data class SettingsActions(
    val onOpenLogin: () -> Unit,
    /** 顶部账号条：登录后进账号页（学号、登录态、退出登录、研究生教务） */
    val onOpenAccount: () -> Unit,
    /** 设置 → 应用 → 反馈与诊断：导出日志、登录状态详情、清除本地数据 */
    val onOpenFeedback: () -> Unit,
    /** 设置 → 账号与登录 → 网关认证：学校统一身份验证网关的状态与手动兜底 */
    val onOpenGateway: () -> Unit = {},
    /** 设置 → 通知与提醒 → 课程与考试提醒 */
    val onOpenClassReminder: () -> Unit = {},
    /** 设置 → 通知与提醒 → 闹铃：按最早一节课叫起床（上午 / 下午 / 晚上 + 考试日） */
    val onOpenAutomation: () -> Unit = {},
    val onOpenAbout: () -> Unit = {},
    val onOpenAppearance: () -> Unit = {},
    val onOpenWidgetSettings: () -> Unit = {},
    /** 设置 → 应用 → 学习记录备份：本地版本化 JSON 导出/恢复 */
    val onOpenFocusBackup: () -> Unit = {},
    /**
     * 设置 → 应用 → 开发者工具（仅开发者模式开启后可见）。
     * 开启方式：**这一页页脚的版本号连点 7 次**（也保留关于页的同款入口）。
     */
    val onOpenDeveloperTools: () -> Unit = {},
)
