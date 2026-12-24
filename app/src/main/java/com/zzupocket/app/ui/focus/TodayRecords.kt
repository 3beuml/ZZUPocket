package com.zzupocket.app.ui.focus

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusRecord
import com.zzupocket.app.domain.FocusAggregates
import com.zzupocket.app.domain.FocusSegments
import com.zzupocket.app.domain.FocusStats
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.SubjectDot
import com.zzupocket.app.ui.theme.AppMotion
import com.zzupocket.app.ui.theme.AppTokens
import androidx.compose.ui.graphics.Color
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun TodayCard(ui: FocusUiState, onManual: () -> Unit) {
    // D19：今天摘要按"一次学习"折叠计次数；净学习不含休息
    val chains = remember(ui.todayRecords) {
        FocusSegments.groupAdjacent(ui.todayRecords, { it.isBackfilled })
    }
    val todayNet = remember(chains) { chains.sumOf { FocusSegments.chainTotals(it).studySeconds } }
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(AppTokens.SpaceCard), verticalArrangement = Arrangement.spacedBy(AppTokens.SpaceSmall)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("今天", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onManual) {
                    Icon(Icons.Filled.EditNote, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("补录")
                }
            }
            Row(Modifier.fillMaxWidth()) {
                StatCell("次数", "${chains.size} 次", Modifier.weight(1f))
                StatCell("净学习", FocusStats.humanDuration(todayNet), Modifier.weight(1f))
                StatCell("本周", FocusStats.humanDuration(ui.summary.week.seconds), Modifier.weight(1f))
            }
            TodaySubjectBreakdown(ui)
            Text(
                text = "本月净学习 ${FocusStats.humanDuration(ui.summary.month.seconds)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "统计按凌晨 4 点划分一天：学到凌晨 1 点算前一天晚上。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 今日各科迷你分布：总净学习下的各科占比条（与统计页同一聚合口径）。
 * 只列有记录的科目，最多 5 行；没有记录时不渲染。
 */
@Composable
private fun TodaySubjectBreakdown(ui: FocusUiState) {
    val zone = remember { FocusStats.zone() }
    val today = remember { FocusStats.dayKey(System.currentTimeMillis(), zone) }
    val rows = remember(ui.todayRecords, ui.tags, today) {
        val from = FocusStats.dayStart(today, zone)
        val to = FocusStats.dayEnd(today, zone)
        FocusAggregates.dailyByTag(ui.todayRecords, from, to, zone).firstOrNull()?.cells.orEmpty()
    }
    if (rows.isEmpty()) return
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val tagColor = ui.tags.associate { it.id to it.colorArgb }
    val tagIdByName = ui.tags.associate { it.name to it.id }
    val total = rows.sumOf { it.totals.seconds }.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.take(5).forEachIndexed { index, cell ->
            val id = cell.tagId ?: tagIdByName[cell.tagName]
            val explicit = id?.let { tagColor[it] } ?: 0
            val color = if (explicit != 0) Color(explicit) else AppTokens.fallbackSubjectColor(id, index, dark)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SubjectDot(color, size = 8)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = cell.tagName.ifBlank { FocusStats.UNTAGGED },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = FocusStats.humanDuration(cell.totals.seconds),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth((cell.totals.seconds.toFloat() / total).coerceIn(0.02f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(color),
                )
            }
        }
    }
}


@Composable
internal fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.titleMedium)
    }
}

// ── 今天的记录 ────────────────────────────────────────────────────────────


@Composable
internal fun TodayRecords(
    records: List<FocusRecord>,
    onDelete: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onContinue: (FocusRecord) -> Unit,
) {
    if (records.isEmpty()) {
        Text(
            text = "今天还没有记录。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    // D7/D17：相邻段自动折叠成"一次学习"；补录独行；进行中单链
    val chains = remember(records) {
        FocusSegments.groupAdjacent(records, { it.isBackfilled })
    }
    val fmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val zone = remember { ZoneId.systemDefault() }
    // 当天整体折叠：默认展开；次数与合计净学习口径同 TodayCard（按链计次数）。
    var collapsed by remember { mutableStateOf(false) }
    val totalSeconds = remember(chains) { chains.sumOf { FocusSegments.chainTotals(it).studySeconds } }

    // 整段收起/展开加高度过渡（动效统一：AppMotion.normal）
    Column(
        Modifier.animateContentSize(animationSpec = AppMotion.normal()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { collapsed = !collapsed }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "今天的记录",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${chains.size} 次 · 合计 ${FocusStats.humanDuration(totalSeconds)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                contentDescription = if (collapsed) "展开今天的记录" else "收起今天的记录",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (!collapsed) {
            chains.forEach { chain ->
                FoldedChainRow(chain, fmt, zone, onDelete, onEdit, onContinue)
            }
        }
    }
}

/** 折叠行：时间跨度 + 净学习/含休息；多段可展开看各段，单段直接给删除 */

@Composable
internal fun FoldedChainRow(
    chain: FocusSegments.FocusChain,
    fmt: DateTimeFormatter,
    zone: ZoneId,
    onDelete: (Long) -> Unit,
    onEdit: (Long) -> Unit,
    onContinue: (FocusRecord) -> Unit,
) {
    val totals = remember(chain) { FocusSegments.chainTotals(chain) }
    var expanded by remember(chain) { mutableStateOf(false) }
    val first = chain.records.first()
    val running = chain.records.any { it.endedAt == 0L }
    val span = buildString {
        append(Instant.ofEpochMilli(totals.spanStart).atZone(zone).format(fmt))
        append("–")
        append(Instant.ofEpochMilli(totals.spanEnd).atZone(zone).format(fmt))
    }

    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                // 单段折叠行：整行点击进编辑面板（多段走展开图标）
                .then(if (chain.records.size == 1) Modifier.clickable { onEdit(first.id) } else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = span,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(min = 88.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = buildString {
                        append(totals.perTag.firstOrNull()?.tagName ?: "学习")
                        append(" · 净 ")
                        append(FocusStats.humanDuration(totals.studySeconds))
                        if (totals.restSeconds > 0) {
                            append(" · 含休息 ${totals.restSeconds / 60} 分")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = when {
                        running -> "进行中"
                        chain.records.size == 1 && first.isBackfilled -> "补录"
                        else -> "${chain.records.size} 段 · 点按展开"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // 「继续」：沿用这一条（或这一组最后一段）的科目与地点，立刻开始新的一段。
            // 只在空闲时给——计时中引擎会直接忽略 start()，按钮点了没反应是更坏的体验。
            if (!running && chain.records.none { it.endedAt == 0L }) {
                IconButton(onClick = { onContinue(chain.records.maxByOrNull { it.endedAt } ?: first) }) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "按同样的科目和地点继续",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (chain.records.size > 1) {
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        if (expanded) Icons.Filled.Close else Icons.Filled.Add,
                        contentDescription = "展开/收起分段",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                IconButton(onClick = { onDelete(first.id) }) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "删除这条记录",
                        Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (expanded && chain.records.size > 1) {
            chain.records.sortedBy { it.startedAt }.forEach { r ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onEdit(r.id) }
                        .padding(start = 96.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = r.tagName.ifBlank { FocusStats.UNTAGGED } +
                                if (r.phase.isBreak) "（休息）" else "",
                            style = MaterialTheme.typography.bodySmall,
                            // 休息段浅色（D5）
                            color = if (r.phase.isBreak) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = FocusStats.humanDuration(r.actualSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(r.id) }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "删除这条记录",
                            Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

/** 本次提醒（D11）：只影响当前这一段的到点提示，不落库不进统计 */
