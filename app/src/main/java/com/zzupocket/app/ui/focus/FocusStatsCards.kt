package com.zzupocket.app.ui.focus

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusAggregates
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.TagTotal
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.SectionHeader
import com.zzupocket.app.ui.components.StatTile
import com.zzupocket.app.ui.components.StudyEmptyText
import com.zzupocket.app.ui.components.SubjectLegendRow
import com.zzupocket.app.ui.theme.AppMotion
import com.zzupocket.app.ui.theme.AppTokens
import java.time.LocalDate
import kotlin.math.roundToInt

/** 概览卡：本期净学习 / 学习次数 / 日均 / 连续学习。 */
@Composable
internal fun StatsOverviewCard(overview: FocusAggregates.PeriodOverview, streak: Int) {
    // 明细表折叠展开加高度过渡（动效统一）
    GlassCard(
        Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = AppMotion.normal()),
    ) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                StatTile(
                    label = "本期净学习",
                    value = FocusStats.humanDuration(overview.seconds),
                    modifier = Modifier.weight(1f),
                    emphasize = true,
                )
                StatTile(
                    label = "学习次数",
                    value = if (overview.sessions > 0) "${overview.sessions} 次" else "—",
                    modifier = Modifier.weight(1f),
                    emphasize = true,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
                StatTile(
                    label = "日均（按有记录天数）",
                    value = if (overview.activeDays > 0) FocusStats.humanDuration(overview.averageSeconds) else "—",
                    modifier = Modifier.weight(1f),
                )
                StatTile(
                    label = "连续学习",
                    value = if (streak > 0) "$streak 天" else "—",
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = "共 ${overview.activeDays} 天有学习记录；日均 = 净学习时长 ÷ 有记录天数。一天从凌晨 4 点算起。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 学科复习分布：环形图 + 图例。 */
@Composable
internal fun StatsSubjectCard(slices: List<SubjectSlice>, netSeconds: Int) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            SectionHeader(title = "学科复习分布", subtitle = "净学习时长 · 按科目")
            if (slices.isEmpty()) {
                StudyEmptyText("这个周期还没有学习记录。")
            } else {
                SubjectDonut(slices = slices, netSeconds = netSeconds)
                val totalSeconds = slices.sumOf { it.seconds }.coerceAtLeast(1)
                slices.forEach { slice ->
                    SubjectLegendRow(
                        name = slice.name,
                        color = slice.color,
                        trailing = "${FocusStats.humanDuration(slice.seconds)} · ${(slice.seconds * 100f / totalSeconds).roundToInt()}%",
                    )
                }
            }
        }
    }
}

/** 每日净学习趋势柱状图。 */
@Composable
internal fun StatsTrendCard(
    buckets: List<FocusAggregates.TrendBucket>,
    selectedStart: LocalDate?,
    onPick: (FocusAggregates.TrendBucket) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            SectionHeader(title = "学习时长趋势", subtitle = "净学习 · 每柱为当日或当月合计")
            if (buckets.all { it.seconds <= 0 }) {
                StudyEmptyText("这个周期还没有学习记录。")
            } else {
                TrendBarChart(buckets = buckets, selectedStart = selectedStart, onPick = onPick)
                val picked = buckets.firstOrNull { it.start == selectedStart }
                Text(
                    text = if (picked != null) {
                        "${bucketLabel(picked.start, picked.unit)} · 净学习 ${FocusStats.humanDuration(picked.seconds)}"
                    } else {
                        "点柱子查看具体时长"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 53 周热力图 + 轻提示（点格子只显示日期与当天总时长）。 */
@Composable
internal fun StatsHeatmapCard(
    secondsByDay: Map<LocalDate, Int>,
    today: LocalDate,
    heatDay: LocalDate?,
    onPickDay: (LocalDate) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(vertical = AppTokens.SpaceCard),
            verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall),
        ) {
            SectionHeader(
                title = "学习热力图",
                subtitle = "每天净学习时长 · 颜色越深时长越多",
                modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
            )
            FocusHeatmap(
                secondsByDay = secondsByDay,
                today = today,
                selectedDay = heatDay,
                onDayClick = onPickDay,
                modifier = Modifier.padding(start = 12.dp),
            )
            HeatmapLegend(Modifier.padding(horizontal = AppTokens.SpacePage))
            heatDay?.let { day ->
                HeatDayTooltip(day = day, seconds = secondsByDay[day] ?: 0)
            }
        }
    }
}

/** 日 × 科明细表（折叠）。 */
@Composable
internal fun StatsDetailTableCard(
    rows: List<FocusAggregates.DailyTagRow>,
    columns: List<TagTotal>,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(
                    title = "每日各科明细",
                    subtitle = "净学习时长",
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onToggle) {
                    Text(if (expanded) "收起" else "展开")
                }
            }
            if (expanded) {
                if (rows.isEmpty()) {
                    StudyEmptyText("这个周期还没有学习记录。")
                } else {
                    DailyTagTable(rows = rows, columns = columns)
                }
            }
        }
    }
}
