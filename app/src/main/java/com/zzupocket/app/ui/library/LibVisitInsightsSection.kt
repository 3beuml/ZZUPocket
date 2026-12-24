package com.zzupocket.app.ui.library

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.LibRecordStats
import com.zzupocket.app.domain.LibVisitInsights
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.SectionHeader
import com.zzupocket.app.ui.components.StudyEmptyText
import com.zzupocket.app.ui.components.SubjectDot
import com.zzupocket.app.ui.theme.AppSemanticColors
import com.zzupocket.app.ui.theme.AppMotion
import com.zzupocket.app.ui.theme.AppTokens
import java.time.DayOfWeek
import kotlin.math.roundToInt

/** 一个环形图切片：图例标题、明细文案、分钟数、颜色。 */
private data class VisitSlice(val title: String, val detail: String, val minutes: Int, val color: Color)

/**
 * 「在馆习惯」区块（内嵌在「我的预约记录」页）：常去时段（环形图）、星期分布（柱状图）、
 * 常去区域（环形图）。可折叠，默认展开；数据来自 [LibVisitInsights]，口径同热力图。
 */
@Composable
internal fun LibVisitInsightsSection(
    insights: LibVisitInsights.Insights,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    // 折叠展开加高度过渡（动效统一）
    GlassCard(
        Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = AppMotion.normal()),
    ) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            SectionHeader(
                title = "在馆习惯",
                subtitle = "只统计签到且签离的座位记录",
                action = { TextButton(onClick = onToggle) { Text(if (expanded) "收起" else "展开") } },
            )
            if (expanded) {
                if (insights.isEmpty) {
                    StudyEmptyText("还没有有效的在馆记录。签到并签离后才会统计。")
                } else {
                    HorizontalDivider()
                    TimeSlotBlock(insights)
                    HorizontalDivider()
                    WeekdayBlock(insights)
                    HorizontalDivider()
                    VenueBlock(insights)
                }
            }
        }
    }
}

/** 常去时段：四段环形图 + 图例。 */
@Composable
private fun TimeSlotBlock(insights: LibVisitInsights.Insights) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = AppTokens.subjectPalette(dark)
    val total = insights.totalMinutes.coerceAtLeast(1)
    val slices = insights.timeSlots.map { slice ->
        val idx = LibVisitInsights.TimeSlot.entries.indexOfFirst { it.label == slice.name }.coerceAtLeast(0)
        val range = LibVisitInsights.TimeSlot.entries.getOrNull(idx)?.range.orEmpty()
        VisitSlice(
            title = "${slice.name} $range",
            detail = "${LibRecordStats.formatMinutes(slice.minutes)} · ${slice.visits} 次 · ${percent(slice.minutes, total)}%",
            minutes = slice.minutes,
            color = palette[idx % palette.size],
        )
    }
    SectionHeader(title = "常去时段", subtitle = "按签到时刻 · 在馆时长占比")
    VisitDonutChart(slices = slices, centerValue = LibRecordStats.formatMinutes(insights.totalMinutes), centerLabel = "总在馆时长")
    slices.forEach { VisitLegendRow(it) }
}

/** 星期分布：周一→周日 7 根柱，默认选中在馆最久的一天。 */
@Composable
private fun WeekdayBlock(insights: LibVisitInsights.Insights) {
    SectionHeader(title = "星期分布", subtitle = "按签到日期 · 每柱为在馆时长合计")
    WeekdayBarChart(bars = insights.weekdays)
}

/** 常去区域：TOP 5 + 其他环形图 + 图例。 */
@Composable
private fun VenueBlock(insights: LibVisitInsights.Insights) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = AppTokens.subjectPalette(dark)
    val total = insights.totalMinutes.coerceAtLeast(1)
    val slices = insights.venues.mapIndexed { index, slice ->
        VisitSlice(
            title = slice.name,
            detail = "${LibRecordStats.formatMinutes(slice.minutes)} · ${slice.visits} 次 · ${percent(slice.minutes, total)}%",
            minutes = slice.minutes,
            color = if (slice.name == OTHER_SLICE) AppTokens.othersColor(dark) else palette[index % palette.size],
        )
    }
    SectionHeader(title = "常去区域", subtitle = "按预约区域 · 前 5 名 + 其他")
    VisitDonutChart(slices = slices, centerValue = LibRecordStats.formatMinutes(insights.totalMinutes), centerLabel = "总在馆时长")
    slices.forEach { VisitLegendRow(it) }
}

private const val OTHER_SLICE = "其他"

private fun percent(part: Int, total: Int): Int = (part * 100f / total).roundToInt()

// ── 环形图 ────────────────────────────────────────────────────────────────

@Composable
private fun VisitDonutChart(slices: List<VisitSlice>, centerValue: String, centerLabel: String) {
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(180.dp)) {
            val strokeWidth = 22.dp.toPx()
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
            )
            val total = slices.sumOf { it.minutes }.coerceAtLeast(1)
            var start = -90f
            slices.forEach { slice ->
                val sweep = 360f * slice.minutes / total
                if (sweep > 0f) {
                    drawArc(
                        color = slice.color,
                        startAngle = start,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Butt),
                    )
                }
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerValue,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = centerLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 图例行：色点 + 标题（第一行）+ 明细（第二行，时长/次数/占比）。 */
@Composable
private fun VisitLegendRow(slice: VisitSlice) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall),
    ) {
        Box(Modifier.padding(top = 5.dp)) { SubjectDot(slice.color) }
        Column(Modifier.weight(1f)) {
            Text(text = slice.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = slice.detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ── 星期柱状图 ────────────────────────────────────────────────────────────

@Composable
private fun WeekdayBarChart(bars: List<LibVisitInsights.WeekdayBar>) {
    val maxMinutes = bars.maxOfOrNull { it.minutes }?.coerceAtLeast(1) ?: 1
    var selected by remember(bars) {
        mutableStateOf(bars.filter { it.minutes > 0 }.maxByOrNull { it.minutes }?.day)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        bars.forEach { bar ->
            WeekdayBar(
                bar = bar,
                maxMinutes = maxMinutes,
                selected = bar.day == selected,
                onClick = { selected = if (selected == bar.day) null else bar.day },
                modifier = Modifier.weight(1f),
            )
        }
    }
    val picked = bars.firstOrNull { it.day == selected }
    Text(
        text = if (picked != null) {
            "${picked.label} · 在馆 ${picked.visits} 次 · 合计 ${LibRecordStats.formatMinutes(picked.minutes)}"
        } else {
            "点柱子查看某天的在馆时长"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun WeekdayBar(
    bar: LibVisitInsights.WeekdayBar,
    maxMinutes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = when {
        selected -> MaterialTheme.colorScheme.primary
        bar.minutes > 0 -> AppSemanticColors.chartBar()
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier.height(110.dp).fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val ratio = bar.minutes.toFloat() / maxMinutes.toFloat()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height((110.dp * ratio).coerceAtLeast(if (bar.minutes > 0) 3.dp else 1.dp))
                    .clip(RoundedCornerShape(topStart = AppTokens.SmallCorner, topEnd = AppTokens.SmallCorner))
                    .background(color),
            )
        }
        Text(
            text = bar.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
