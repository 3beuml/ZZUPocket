package com.zzupocket.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import com.zzupocket.app.automation.AutomationScheduler
import com.zzupocket.app.domain.UiPrefs
import com.zzupocket.app.domain.formatMinuteOfDay
import com.zzupocket.app.reminder.ClassReminderScheduler
import com.zzupocket.app.reminder.ExamReminderPoint
import com.zzupocket.app.core.runCatchingCancellable
import com.zzupocket.app.ui.components.DescriptionText
import com.zzupocket.app.ui.components.GlassCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/**
 * 「设置 → 通知与提醒 → 课程与考试提醒」设置页。
 *
 * 只弹普通通知（默认提示音）。开关默认关；打开时按需申请通知权限，
 * 并在底部如实显示定时权限的授权状态。时间与分钟数改动都延迟落盘，停下来才重排闹钟。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassReminderSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by AppGraph.uiPrefsStore.flow.collectAsStateWithLifecycle(initialValue = UiPrefs())

    var hasNotif by remember { mutableStateOf(ClassReminderScheduler.hasNotificationPermission(context)) }
    var canExact by remember { mutableStateOf(ClassReminderScheduler.canScheduleExact(context)) }

    // 两个分钟数共用一个草稿策略：输入期间只改文本，稳定 350ms 后再写盘（避免每敲一位就扫一次课表）
    val savedLead = prefs.classReminderLeadMinutes
    var leadText by remember { mutableStateOf(savedLead.toString()) }
    val savedLate = prefs.classReminderLateMinutes
    var lateText by remember { mutableStateOf(savedLate.toString()) }
    val savedExamLead = prefs.examReminderLeadMinutes
    var examLeadText by remember { mutableStateOf(savedExamLead.toString()) }
    var examPreview by remember { mutableStateOf<List<ExamReminderPoint>>(emptyList()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasNotif = ClassReminderScheduler.hasNotificationPermission(context)
        canExact = ClassReminderScheduler.canScheduleExact(context)
    }
    // 外部改了值（设置了别处 / 重进页面）→ 同步回输入框
    LaunchedEffect(savedLead) {
        if (leadText.toIntOrNull() != savedLead) leadText = savedLead.toString()
    }
    LaunchedEffect(savedLate) {
        if (lateText.toIntOrNull() != savedLate) lateText = savedLate.toString()
    }
    LaunchedEffect(savedExamLead) {
        if (examLeadText.toIntOrNull() != savedExamLead) examLeadText = savedExamLead.toString()
    }
    LaunchedEffect(prefs.examReminderEnabled, prefs.examReminderLeadMinutes, prefs.examReminderDayBeforeMinute) {
        examPreview = runCatchingCancellable { ClassReminderScheduler.upcomingExamReminders() }
            .getOrDefault(emptyList())
    }
    LaunchedEffect(leadText) {
        val v = leadText.toIntOrNull()?.coerceIn(1, 60) ?: return@LaunchedEffect
        if (v == savedLead) return@LaunchedEffect
        delay(350)
        AppGraph.uiPrefsStore.setClassReminderLeadMinutes(v)
        ClassReminderScheduler.reschedule(context)
    }
    // 迟到容忍只影响 Receiver 的丢弃阈值，不涉及闹钟时刻，落盘即可
    LaunchedEffect(lateText) {
        val v = lateText.toIntOrNull()?.coerceIn(0, 60) ?: return@LaunchedEffect
        if (v == savedLate) return@LaunchedEffect
        delay(350)
        AppGraph.uiPrefsStore.setClassReminderLateMinutes(v)
    }
    LaunchedEffect(examLeadText) {
        val v = examLeadText.toIntOrNull()?.coerceIn(1, 180) ?: return@LaunchedEffect
        if (v == savedExamLead) return@LaunchedEffect
        delay(350)
        AppGraph.uiPrefsStore.setExamReminderLeadMinutes(v)
        ClassReminderScheduler.reschedule(context)
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasNotif = ClassReminderScheduler.hasNotificationPermission(context)
        if (it) scope.launch { ClassReminderScheduler.reschedule(context) }
        else Toast.makeText(context, "没有通知权限，提醒不会显示", Toast.LENGTH_SHORT).show()
    }

    fun setEnabled(v: Boolean) {
        scope.launch {
            AppGraph.uiPrefsStore.setClassReminderEnabled(v)
            ClassReminderScheduler.reschedule(context)
        }
        if (v && !hasNotif) notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    fun setExamEnabled(v: Boolean) {
        scope.launch {
            AppGraph.uiPrefsStore.setExamReminderEnabled(v)
            ClassReminderScheduler.reschedule(context)
        }
        if (v && !hasNotif) notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    fun setPreviewEnabled(v: Boolean) {
        scope.launch {
            AppGraph.uiPrefsStore.setTomorrowPreviewEnabled(v)
            AutomationScheduler.reschedule(context)
        }
        if (v && !hasNotif) notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("课程与考试提醒") },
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
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text("上课前提醒") },
                    supportingContent = { DescriptionText("在上课前弹出一条通知") },
                    trailingContent = {
                        Switch(checked = prefs.classReminderEnabled, onCheckedChange = { setEnabled(it) })
                    },
                )
            }

            // 考试提醒：与课程提醒**共用同一枚闹钟**（同一时刻只允许一个 PendingIntent），
            // 所以两者各自独立开关，任一方开着都能工作；关掉一个不会连带关掉另一个。
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text("考试提醒") },
                    supportingContent = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            DescriptionText(
                                "考前一天 ${formatMinuteOfDay(prefs.examReminderDayBeforeMinute)} 与考前 " +
                                    "${prefs.examReminderLeadMinutes} 分钟各提醒一次，含考场与座位号。",
                            )
                            if (prefs.examReminderEnabled) {
                                val points = examPreview
                                DescriptionText(
                                    if (points.isEmpty()) {
                                        "暂无已排定考试；发布后按以上时刻提醒"
                                    } else {
                                        "下次：" + points.joinToString(" · ") { reminderPointLabel(it) }
                                    },
                                )
                            }
                        }
                    },
                    trailingContent = {
                        Switch(
                            checked = prefs.examReminderEnabled,
                            onCheckedChange = { setExamEnabled(it) },
                        )
                    },
                )
            }

            // 考试提醒的自定义：考前提前量与考前一天提醒时刻
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = examLeadText,
                            onValueChange = { s -> if (s.length <= 3 && s.all { it.isDigit() }) examLeadText = s },
                            label = { Text("考前提前") },
                            placeholder = { Text("60") },
                            suffix = { Text("分钟") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            pickTimeOfDay(context, prefs.examReminderDayBeforeMinute) { minute ->
                                scope.launch {
                                    AppGraph.uiPrefsStore.setExamReminderDayBeforeMinute(minute)
                                    ClassReminderScheduler.reschedule(context)
                                }
                            }
                        }) {
                            Text("考前一天 ${formatMinuteOfDay(prefs.examReminderDayBeforeMinute)}")
                        }
                    }
                    DescriptionText("考前提前 1–180 分钟（默认 60）；考前一天默认 20:00，点右侧时刻可改")
                }
            }

            Text(
                "提前时间",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = leadText,
                            onValueChange = { s -> if (s.length <= 2 && s.all { it.isDigit() }) leadText = s },
                            label = { Text("提前") },
                            placeholder = { Text("15") },
                            suffix = { Text("分钟") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = lateText,
                            onValueChange = { s -> if (s.length <= 2 && s.all { it.isDigit() }) lateText = s },
                            label = { Text("迟到容忍") },
                            placeholder = { Text("5") },
                            suffix = { Text("分钟") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    DescriptionText(
                        "提前 1–60 分钟弹通知，默认 15；系统把定时延迟到开课之后时，" +
                            "超过「迟到容忍」分钟就丢弃，0 表示一上课就不再提醒。",
                    )
                }
            }

            // 每晚预告读的是同一套课表：放在这里，用户想"被提醒"时只进这一页
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                ListItem(
                    headlineContent = { Text("每晚预告明日第一节课") },
                    supportingContent = {
                        DescriptionText("含课名、时间与地点；第二天没课就不推")
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                pickTimeOfDay(context, prefs.tomorrowPreviewMinute) { minute ->
                                    scope.launch {
                                        AppGraph.uiPrefsStore.setTomorrowPreviewMinute(minute)
                                        AutomationScheduler.reschedule(context)
                                    }
                                }
                            }) { Text(formatMinuteOfDay(prefs.tomorrowPreviewMinute)) }
                            Switch(
                                checked = prefs.tomorrowPreviewEnabled,
                                onCheckedChange = { setPreviewEnabled(it) },
                            )
                        }
                    },
                )
            }

            Text(
                "权限",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    ListItem(
                        headlineContent = { Text("通知权限") },
                        supportingContent = { Text(if (hasNotif) "已开启" else "未开启") },
                        trailingContent = {
                            if (!hasNotif) {
                                TextButton(onClick = {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    runCatching { context.startActivity(intent) }
                                }) { Text("去开启") }
                            }
                        },
                    )
                    ListItem(
                        headlineContent = { Text("准时提醒权限") },
                        supportingContent = {
                            DescriptionText(
                                if (canExact) "已开启 · 提醒会准时弹出"
                                else "未开启 · 仍会提醒，但省电时系统可能延后几分钟",
                            )
                        },
                        trailingContent = {
                            if (!canExact) {
                                TextButton(onClick = {
                                    runCatching {
                                        context.startActivity(ClassReminderScheduler.exactAlarmSettingsIntent(context))
                                    }.onFailure {
                                        // 少数 ROM 没有这个设置页：退到应用详情
                                        runCatching {
                                            context.startActivity(
                                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                                    .setData(Uri.parse("package:${context.packageName}"))
                                            )
                                        }
                                    }
                                }) { Text("去开启") }
                            }
                        },
                    )
                }
            }

            DescriptionText(
                "提醒只依赖本机课表缓存，不联网、不常驻后台。上课时刻由系统定时唤醒，"
                    + "到点弹一条通知后自动排下一节；国产 ROM 若做了严格的省电限制，"
                    + "可能仍会延迟，建议把本 App 加入电池白名单。"
            )
        }
    }
}

/** 考试提醒点预览文案：「12月27日 20:00（考前一天）」 */
private fun reminderPointLabel(p: ExamReminderPoint): String {
    val t = Instant.ofEpochMilli(p.notifyAt).atZone(ZoneId.systemDefault())
    val whenText = "${t.monthValue}月${t.dayOfMonth}日 %02d:%02d".format(t.hour, t.minute)
    val what = if (p.isDayBefore) "考前一天" else "考前 ${p.leadMinutes} 分钟"
    return "$whenText（$what）"
}
