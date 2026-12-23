package com.zzupocket.app.ui.focus

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusAggregates
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.domain.TagTotal
import com.zzupocket.app.ui.theme.AppSemanticColors
import com.zzupocket.app.ui.theme.AppTokens
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// ── 学科环形图 ─────────────────────────────────────────────────────────────

@Composable
internal fun SubjectDonut(slices: List<SubjectSlice>, netSeconds: Int) {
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
            val total = slices.sumOf { it.seconds }.coerceAtLeast(1)
            var start = -90f
            slices.forEach { slice ->
                val sweep = 360f * slice.seconds / total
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
                text = FocusStats.humanDuration(netSeconds),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "净学习",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ── 每日净学习柱状图 ───────────────────────────────────────────────────────

@Composable
internal fun TrendBarChart(
    buckets: List<FocusAggregates.TrendBucket>,
    selectedStart: LocalDate?,
    onPick: (FocusAggregates.TrendBucket) -> Unit,
) {
    val maxSeconds = buckets.maxOfOrNull { it.seconds }?.coerceAtLeast(1) ?: 1
    val scroll = rememberScrollState()
    val barWidth = if (buckets.size <= 12) 28.dp else 18.dp
    val showValueOnAll = buckets.size <= 12
    // 初始滚到最新一端（年视图 12 个月里，最近有数据的月份在右侧）。
    LaunchedEffect(buckets.size) {
        // 等首帧布局完成、maxValue 有值后再滚，否则 scrollTo 无效；放得下时 maxValue 为 0，不滚。
        snapshotFlow { scroll.maxValue }.filter { it > 0 }.first()
        scroll.scrollTo(scroll.maxValue)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        buckets.forEach { bucket ->
            TrendBar(
                spec = TrendBarSpec(
                    bucket = bucket,
                    maxSeconds = maxSeconds,
                    selected = bucket.start == selectedStart,
                    showValue = showValueOnAll,
                    barWidth = barWidth,
                ),
                onPick = onPick,
            )
        }
    }
}

@Composable
private fun TrendBar(
    spec: TrendBarSpec,
    onPick: (FocusAggregates.TrendBucket) -> Unit,
) {
    val bucket = spec.bucket
    val selected = spec.selected
    val color = when {
        selected -> MaterialTheme.colorScheme.primary
        bucket.seconds > 0 -> AppSemanticColors.chartBar()
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Column(
        modifier = Modifier
            .width(spec.barWidth)
            .clickable { onPick(bucket) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (spec.showValue || selected) {
            Text(
                text = shortDuration(bucket.seconds),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        } else {
            Spacer(Modifier.height(14.dp))
        }
        Box(
            modifier = Modifier.height(110.dp).fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val ratio = bucket.seconds.toFloat() / spec.maxSeconds.toFloat()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height((110.dp * ratio).coerceAtLeast(if (bucket.seconds > 0) 3.dp else 1.dp))
                    .clip(RoundedCornerShape(topStart = AppTokens.SmallCorner, topEnd = AppTokens.SmallCorner))
                    .background(color),
            )
        }
        Text(
            text = bucketAxisLabel(bucket.start, bucket.unit),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private data class TrendBarSpec(
    val bucket: FocusAggregates.TrendBucket,
    val maxSeconds: Int,
    val selected: Boolean,
    val showValue: Boolean,
    val barWidth: Dp,
)

private fun shortDuration(seconds: Int): String {
    if (seconds <= 0) return "0"
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return when {
        h > 0 && m > 0 -> "${h}h${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

private fun bucketAxisLabel(start: LocalDate, unit: FocusAggregates.TrendUnit): String =
    when (unit) {
        FocusAggregates.TrendUnit.MONTH -> "${start.monthValue}月"
        FocusAggregates.TrendUnit.DAY -> "${start.dayOfMonth}日"
    }

internal fun bucketLabel(start: LocalDate, unit: FocusAggregates.TrendUnit): String =
    when (unit) {
        FocusAggregates.TrendUnit.MONTH -> "${start.year}年${start.monthValue}月"
        FocusAggregates.TrendUnit.DAY -> "${start.monthValue}月${start.dayOfMonth}日"
    }

// ── 热力图轻提示 ───────────────────────────────────────────────────────────

/** 点热力图格子后的轻提示：只有日期 + 当天总净学习时长，不展开各科/记录。 */
@Composable
internal fun HeatDayTooltip(day: LocalDate, seconds: Int) {
    val fmt = remember { DateTimeFormatter.ofPattern("M月d日") }
    val weekday = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 3.dp,
        modifier = Modifier.padding(horizontal = AppTokens.SpacePage),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "${day.format(fmt)} $weekday",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "净学习 ${FocusStats.humanDuration(seconds)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

// ── 日 × 科明细表 ──────────────────────────────────────────────────────────

@Composable
internal fun DailyTagTable(
    rows: List<FocusAggregates.DailyTagRow>,
    columns: List<TagTotal>,
) {
    val fmt = remember { DateTimeFormatter.ofPattern("M/d") }
    val scroll = rememberScrollState()
    val dateWidth = 64.dp
    val cellWidth = 84.dp
    val totalWidth = 84.dp
    Column(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("日期", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(dateWidth))
            columns.forEach { col ->
                Text(
                    text = col.tagName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(cellWidth),
                )
            }
            Text(
                text = "合计",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(totalWidth),
            )
        }
        rows.sortedByDescending { it.day }.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.day.format(fmt),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.width(dateWidth),
                )
                val byKey = row.cells.associateBy { FocusAggregates.tagKey(it) }
                columns.forEach { col ->
                    val cell = byKey[FocusAggregates.tagKey(col)]?.totals?.seconds ?: 0
                    Text(
                        text = if (cell > 0) FocusStats.humanDuration(cell) else "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (cell > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(cellWidth),
                        maxLines = 1,
                    )
                }
                Text(
                    text = FocusStats.humanDuration(row.totalSeconds),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(totalWidth),
                    maxLines = 1,
                )
            }
        }
    }
}
