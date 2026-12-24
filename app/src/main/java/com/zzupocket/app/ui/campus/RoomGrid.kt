package com.zzupocket.app.ui.campus

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zzupocket.app.domain.Period
import com.zzupocket.app.domain.RoomRow
import com.zzupocket.app.ui.theme.AppSemanticColors

/** 表头：教室号列 + 各节次序号；序号上方按会话组标出上午/下午/晚上；当前时间的节次高亮 */
@Composable
internal fun UnitHeaderRow(periods: List<Period>, marks: List<UnitDivider?>, currentUnit: Int) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (periods.isNotEmpty()) {
            // ── 时段标签行：上午/下午/晚上按会话组居中，列数越多权重越大；
            // 组间垫实线分隔带同宽的空隙。组宽用纯 weight 对齐，与格子行相差的
            // 1-2dp 花在小标签的居中上，肉眼可忽略。
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(CODE_COL_WIDTH.dp))
                sessionGroups(periods, marks).forEachIndexed { index, (label, columns) ->
                    if (index > 0) Spacer(Modifier.width(UNIT_SESSION_GAP))
                    Text(
                        text = label,
                        // 行高压到字高（labelSmall 默认 16sp 行高）：表头收 ~3dp
                        style = MaterialTheme.typography.labelSmall.copy(lineHeight = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(columns.toFloat()),
                    )
                }
            }
        }
        // ── 节次序号行：与占格行同构（同权重格子 + 同宽分隔带），列列对齐 ──
        Row {
            Text(
                text = "教室",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(CODE_COL_WIDTH.dp),
            )
            periods.forEachIndexed { index, period ->
                marks.getOrNull(index)?.let { UnitDividerMark(height = 14.dp, kind = it) }
                Text(
                    text = "${period.indexNo}",
                    style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
                    color = if (period.indexNo == currentUnit) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (period.indexNo == currentUnit) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * 节次列分界处的一道竖线，两级强度（视觉口径沿用课表网格：
 * outlineVariant + Compose 没有内置虚线、drawBehind + dashPathEffect 自绘这同一套）：
 * - SESSION（上/下午/晚上）：更宽的缝 + 实线，重一点的笔画才像"换段落"；
 * - PAIR（两节连排）：窄缝 + 虚线，把"同一次课"的两节圈在一起。
 * dash 用 3/3 比课表的 4/4 密一点——20dp 高的短线密节距才读得出"虚线"而非两点。
 */
@Composable
internal fun UnitDividerMark(height: Dp, kind: UnitDivider) {
    val session = kind == UnitDivider.SESSION
    val lineColor = if (session) AppSemanticColors.unitDividerStrong() else AppSemanticColors.unitDividerWeak()
    Box(
        Modifier
            .width(if (session) UNIT_SESSION_GAP else UNIT_PAIR_GAP)
            .height(height)
            .drawBehind {
                if (session) {
                    drawLine(lineColor, Offset(center.x, 0f), Offset(center.x, size.height), strokeWidth = 1.dp.toPx())
                } else {
                    drawLine(
                        lineColor,
                        Offset(center.x, 0f),
                        Offset(center.x, size.height),
                        strokeWidth = 0.7.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                    )
                }
            },
    )
}

@Composable
internal fun BuildingHeader(name: String, count: Int) {
    Text(
        text = "$name（$count 间）",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RoomRowView(
    room: RoomRow,
    unitMarks: List<UnitDivider?>,
    currentUnit: Int,
    onLongPress: () -> Unit,
    onRecord: () -> Unit = {},
) {
    val occupiedColor = MaterialTheme.colorScheme.primary
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant
    val highlight = AppSemanticColors.roomHighlight()
    val cells = if (room.occupied.size >= unitMarks.size) {
        room.occupied
    } else {
        room.occupied + List(unitMarks.size - room.occupied.size) { false }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = room.code,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            modifier = Modifier
                .width(CODE_COL_WIDTH.dp)
                // 点教室号 = 记一次「我去了这间」（到访记录，进「我的空教室」统计）；
                // 长按仍是看接口原始字段（排查用），两者互不冲突。
                .combinedClickable(onClick = onRecord, onLongClick = onLongPress),
        )
        cells.forEachIndexed { index, occupied ->
            // 两节连排 = 窄虚线；上/下午/晚上 = 宽实线
            unitMarks.getOrNull(index)?.let { UnitDividerMark(height = 20.dp, kind = it) }
            Box(Modifier.weight(1f).height(20.dp).padding(horizontal = 1.dp)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (occupied) occupiedColor else emptyColor),
                )
                // 当前节次那一列盖一层浅色，扫一眼就知道"现在"
                if (index == currentUnit - 1) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(3.dp))
                            .background(highlight),
                    )
                }
            }
        }
    }
}

@Composable
internal fun LoadingRow() {
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    }
}
