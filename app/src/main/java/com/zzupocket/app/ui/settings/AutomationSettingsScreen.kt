package com.zzupocket.app.ui.settings

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zzupocket.app.AppGraph
import com.zzupocket.app.automation.AutomationNotifications
import com.zzupocket.app.automation.AutomationScheduler
import com.zzupocket.app.automation.WakePreview
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.WakeDayPart
import com.zzupocket.app.domain.WakeTier
import com.zzupocket.app.domain.WakeTierSetting
import com.zzupocket.app.domain.formatMinuteOfDay
import com.zzupocket.app.reminder.ClassReminderScheduler
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.HintText
import com.zzupocket.app.core.runCatchingCancellable
import kotlinx.coroutines.launch

/**
 * 「更多 → 通知与提醒 → 闹铃」。
 *
 * 两块：起床闹钟（上午 / 下午 / 晚上三组，五档独立开关与时刻）与考试日。
 * 全部默认关闭；改动后立刻重排闹钟。时刻选择用系统自带的 TimePickerDialog。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    var hasNotif by remember { mutableStateOf(ClassReminderScheduler.hasNotificationPermission(context)) }
    var nextWakeText by remember { mutableStateOf<String?>(null) }
    var wakeHealth by remember {
        mutableStateOf(runCatching { AppGraph.automationNotifications.wakeHealth() }.getOrNull())
    }

    // 每档「实际会响的时刻」：用户没设过的档位由课表推导（该时段第一节课 − 30 分钟）
    var effectiveMinutes by remember { mutableStateOf<Map<WakeTier, Int>>(emptyMap()) }
    var examPreview by remember { mutableStateOf<WakePreview.ExamWakePreview?>(null) }
    var editingExamLead by remember { mutableStateOf(false) }

    fun refresh() {
        hasNotif = ClassReminderScheduler.hasNotificationPermission(context)
        wakeHealth = runCatchingCancellable { AppGraph.automationNotifications.wakeHealth() }.getOrNull()
        scope.launch {
            nextWakeText = runCatchingCancellable { WakePreview.describe() }.getOrNull()
            effectiveMinutes = runCatchingCancellable { WakePreview.effectiveMinutes() }.getOrDefault(emptyMap())
            examPreview = runCatchingCancellable { WakePreview.nextExamWake() }.getOrNull()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasNotif = ClassReminderScheduler.hasNotificationPermission(context)
        if (!it) Toast.makeText(context, "没有通知权限，闹钟不会响", Toast.LENGTH_SHORT).show()
    }
    fun ensureNotif() {
        if (!hasNotif) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    fun apply(action: suspend () -> Unit) {
        scope.launch {
            action()
            AutomationScheduler.reschedule(context)
            refresh()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("闹铃") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DescriptionText(
                "按当天该时段（上午 / 下午 / 晚上）最早一节课的节次选档，到点响铃。" +
                    "无课、假期（非教学周）不响；这是本应用的闹钟，不会写进系统时钟的闹钟列表。",
            )

            wakeHealth?.let { health ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        ListItem(
                            headlineContent = { Text("通知与响铃渠道") },
                            supportingContent = {
                                DescriptionText(
                                    when {
                                        !health.notificationsEnabled -> "本应用通知未开启，闹铃不会显示也不会响"
                                        !health.channelEnabled -> "「起床闹钟」渠道被关闭，闹铃不会响"
                                        !health.importanceHigh || !health.hasSound ->
                                            "「起床闹钟」渠道在系统里被静音或降级，闹铃不会响"
                                        else -> "正常"
                                    },
                                )
                            },
                            trailingContent = {
                                if (!health.ringOk) {
                                    TextButton(onClick = {
                                        val intent = if (!health.notificationsEnabled) {
                                            AppGraph.automationNotifications.appNotificationSettingsIntent()
                                        } else {
                                            AppGraph.automationNotifications.wakeChannelSettingsIntent()
                                        }
                                        runCatching { context.startActivity(intent) }.onFailure {
                                            runCatching { context.startActivity(AppGraph.dndController.appDetailsIntent()) }
                                        }
                                    }) { Text("去设置") }
                                }
                            },
                        )
                        if (!health.dndAccess) {
                            ListItem(
                                headlineContent = { Text("勿扰穿透") },
                                supportingContent = { DescriptionText("未授予勿扰访问权限 · 系统开勿扰时闹铃不会响") },
                                trailingContent = {
                                    TextButton(onClick = {
                                        runCatching {
                                            context.startActivity(AppGraph.dndController.accessSettingsIntent())
                                        }.onFailure {
                                            runCatching { context.startActivity(AppGraph.dndController.appDetailsIntent()) }
                                        }
                                    }) { Text("去开启") }
                                },
                            )
                        }
                        ListItem(
                            headlineContent = { Text("试响一次") },
                            supportingContent = { DescriptionText("用同一个通知渠道发一条测试，确认系统真的出声") },
                            trailingContent = {
                                TextButton(onClick = {
                                    if (!hasNotif) {
                                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        return@TextButton
                                    }
                                    val ok = AppGraph.automationNotifications.notifyWakeTest()
                                    Toast.makeText(
                                        context,
                                        if (ok) "已发出测试通知，听听有没有响" else "通知未发出，请检查通知权限",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }) { Text("试响") }
                            },
                        )
                    }
                }
                if (!health.ringOk) {
                    DescriptionText(
                        "HyperOS 若闹铃不响：系统设置 → 通知与状态栏 → 应用通知 → ZZUPocket，" +
                            "打开允许通知、关闭静音、允许锁屏与悬浮通知；再到「声音与振动」里把通知音调高，" +
                            "省电策略设为无限制。",
                    )
                }
            }

            for (part in WakeDayPart.entries) {
                Text(
                    part.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        WakeTier.entries.filter { it.part == part }.forEach { tier ->
                            val setting = prefs.wakeTierSettings.getValue(tier)
                            ListItem(
                                headlineContent = { Text("最早课在${tier.label}") },
                                supportingContent = {
                                    val eff = effectiveMinutes[tier]
                                    DescriptionText(
                                        wakeSummaryLabel(
                                            enabled = setting.enabled,
                                            effectiveMinute = eff,
                                            isDefault = setting.minuteOfDay == null,
                                        ),
                                    )
                                },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(onClick = {
                                            // 点一下改具体时刻：以当前生效值为初值
                                            val init = effectiveMinutes[tier] ?: 390
                                            pickTimeOfDay(context, init) { minute ->
                                                apply { AppGraph.uiPrefsStore.setWakeTierMinute(tier, minute) }
                                            }
                                        }) {
                                            Text(wakeValueLabel(effectiveMinutes[tier]))
                                        }
                                        Switch(
                                            checked = setting.enabled,
                                            onCheckedChange = { v ->
                                                if (v) ensureNotif()
                                                apply { AppGraph.uiPrefsStore.setWakeTierEnabled(tier, v) }
                                            },
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }

            Text(
                "考试日",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text("考试日单独响") },
                    supportingContent = {
                        val p = examPreview
                        DescriptionText(
                            when {
                                p != null -> {
                                    val prefix = if (prefs.examWakeEnabled) "下次" else "开启后下次"
                                    "$prefix：${p.date.monthValue}月${p.date.dayOfMonth}日 " +
                                        "${formatMinuteOfDay(p.wakeMinute)} 起床（${p.examStartText} 开考 · " +
                                        "${p.examTitle}，提前 ${p.leadMinutes} 分钟）"
                                }
                                prefs.examWakeEnabled ->
                                    "暂无已排定考试；教务发布后按开考时间提前 ${prefs.examWakeLeadMinutes} 分钟响"
                                else -> "不套节次档，按考试开始时间提前 ${prefs.examWakeLeadMinutes} 分钟"
                            },
                        )
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { editingExamLead = true }) {
                                Text("提前 ${prefs.examWakeLeadMinutes} 分")
                            }
                            Switch(
                                checked = prefs.examWakeEnabled,
                                onCheckedChange = { v ->
                                    if (v) ensureNotif()
                                    apply { AppGraph.uiPrefsStore.setExamWakeEnabled(v) }
                                },
                            )
                        }
                    },
                )
            }

            if (prefs.wakeTierSettings.values.any { it.enabled } || prefs.examWakeEnabled) {
                Text(
                    "下次起床",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        val text = nextWakeText
                        if (text == null) HintText("未来两周没有找到需要起床的课或考试")
                        else Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            DescriptionText(
                "闹铃只依赖本机课表、不联网。国产 ROM 若省电限制严格，" +
                    "建议把本应用加入电池白名单，否则闹钟可能被延后。",
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editingExamLead) {
        var text by remember { mutableStateOf(prefs.examWakeLeadMinutes.toString()) }
        AlertDialog(
            onDismissRequest = { editingExamLead = false },
            title = { Text("考试日提前多久") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { s ->
                            if (s.length <= 3 && s.all { it.isDigit() }) text = s
                        },
                        label = { Text("提前") },
                        suffix = { Text("分钟") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    DescriptionText("0–180 分钟，按每场考试的实际开考时间往前推")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val v = text.toIntOrNull()?.coerceIn(0, 180)
                        editingExamLead = false
                        if (v != null) {
                            apply { AppGraph.uiPrefsStore.setExamWakeLeadMinutes(v) }
                        }
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingExamLead = false }) { Text("取消") }
            },
        )
    }
}
