package com.zzupocket.app.ui.exam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.domain.Exam
import com.zzupocket.app.domain.grouped
import com.zzupocket.app.ui.components.FailureCard
import com.zzupocket.app.ui.components.toPageFailure
import com.zzupocket.app.core.runCatchingCancellable
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 考试安排更新后：考试日闹铃与考试提醒都按新日期/时刻重排。 */
private fun rescheduleAfterExamRefresh() {
    val ctx = AppGraph.appContextOrNull() ?: return
    com.zzupocket.app.reminder.ClassReminderScheduler.rescheduleAsync(ctx)
    com.zzupocket.app.automation.AutomationScheduler.rescheduleAsync(ctx)
}

/**
 * 考试安排页（首页 → 功能宫格 → 考试安排的落点）。
 *
 * 为什么需要独立一页：考试是**季节性**数据（教务考前三四周才发布），
 * 课表页顶栏只在临考时浮现图标，平时不该占地方；但用户「想确认一下到底考几场、
 * 什么时候考」的时刻是随机的，所以这里留一个永久可达的稳定入口。
 *
 * 页面刻意做得极简：只有两张分组清单（已排定 / 待排定），没有图表、没有统计。
 * 考试这件事用户要的就是「哪天、几点、在哪、坐哪」，信息密度比装饰重要。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamListScreen(
    onBack: () -> Unit,
) {
    var exams by remember { mutableStateOf<List<Exam>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<FailurePresentation?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun load(force: Boolean) {
        loading = true
        failure = null
        var cachedAt: Long? = null
        runCatchingCancellable {
            // 首次进来读缓存立即上屏；随后（或用户点刷新时）再联网更新。
            cachedAt = AppGraph.examRepository.cachedFetchedAt()
            val cached = AppGraph.examRepository.cachedExams()
            if (cached.isNotEmpty()) {
                exams = cached
                loading = false
            }
            val fresh = AppGraph.examRepository.refresh(force = force)
            exams = fresh
            rescheduleAfterExamRefresh()
        }.onFailure { cause ->
            // 失败统一走可解释卡片：有缓存时是灰底提示（并告知数据截至何时），无缓存时是主失败卡。
            failure = cause.toPageFailure(dataAsOf = cachedAt)
        }
        loading = false
    }

    LaunchedEffect(Unit) { load(force = false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("考试安排") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { if (!loading) scope.launch { load(force = true) } },
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新考试安排")
                    }
                },
            )
        },
    ) { padding ->
        when {
            loading && exams.isEmpty() -> ExamLoadingPane(padding)
            failure != null && exams.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                FailureCard(
                    failure = failure!!,
                    onRetry = { if (!loading) scope.launch { load(force = true) } },
                )
                Text(
                    "考试安排由教务发布；没登录或教务未发布时这里是空的。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            exams.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("暂无考试安排", style = MaterialTheme.typography.titleMedium)
                Text(
                    "教务通常在考前三四周才发布。到时候这里会自动出现，课表页也会在临考那几天提醒你。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            else -> {
                val groups = exams.grouped()
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 16.dp,
                        vertical = 12.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    failure?.let { f ->
                        item {
                            FailureCard(
                                failure = f,
                                subtle = true,
                                onRetry = { if (!loading) scope.launch { load(force = true) } },
                            )
                        }
                    }
                    items(groups.scheduled, key = { it.key }) { exam -> ExamCard(exam) }
                    if (groups.pending.isNotEmpty()) {
                        item {
                            Text(
                                "待排定",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        items(groups.pending, key = { it.key }) { exam -> ExamCard(exam) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExamLoadingPane(padding: androidx.compose.foundation.layout.PaddingValues) {
    Column(
        modifier = Modifier.fillMaxSize().padding(padding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(10.dp))
        Text("正在读取考试安排…", style = MaterialTheme.typography.bodySmall)
    }
}

private val DateFmt = DateTimeFormatter.ofPattern("M月d日")
private val WeekdayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

@Composable
private fun ExamCard(exam: Exam) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = exam.displayTitle,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        val whenText = buildString {
            exam.date?.let { d ->
                append(d.format(DateFmt))
                append(' ')
                append(WeekdayNames.getOrElse(d.dayOfWeek.value - 1) { "" })
            }
            if (exam.startTime != null && exam.endTime != null) {
                if (isNotEmpty()) append(" · ")
                append("${exam.startTime}-${exam.endTime}")
            } else if (isNotEmpty()) {
                append(" · 时间待定")
            } else {
                append("时间待定")
            }
        }
        Row {
            Text(
                text = listOfNotNull(whenText, exam.placeAndSeat).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
