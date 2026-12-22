package com.zzupocket.app.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChargingStation
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.zzupocket.app.ui.components.GlassCard

/** 宫格里的一个入口 */
private data class FeatureCell(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
)

/** 每行几个。四列时 360dp 宽的屏幕每格约 76dp，放得下四个字的标签 */
private const val COLUMNS = 4

/** 功能宫格八个入口各自去哪儿（导航层提供） */
data class FeatureGridActions(
    val onOpenRooms: () -> Unit,
    val onOpenLibrary: () -> Unit,
    val onOpenExams: () -> Unit,
    val onOpenFocus: () -> Unit,
    val onOpenNews: () -> Unit,
    val onOpenCharge: () -> Unit,
    val onOpenElectricity: () -> Unit,
    val onOpenCard: () -> Unit,
)
/**
 * 功能宫格：**全 App 功能入口的总入口**（固定显示、不可隐藏）。
 *
 * 「设置」页改成只放账号与设置之后，教室占用、图书馆、考试安排、学习记录、资讯雷达、充电桩
 * 这六个入口集中到这里；电费和校园卡虽然下面还有自己的卡片，也在这里留一格 ——
 * 那两张卡是可隐藏的模块，藏掉之后不能没有入口。
 *
 * 两行四列，用两行手写 Row 而不是 LazyVerticalGrid：这里在可滚动的 Column 里，
 * 嵌套滚动容器只会带来高度约束的麻烦。
 */
@Composable
internal fun FeatureGrid(actions: FeatureGridActions) {
    val cells = listOf(
        FeatureCell(Icons.Filled.MeetingRoom, "教室占用", actions.onOpenRooms),
        FeatureCell(Icons.Filled.LocalLibrary, "图书馆", actions.onOpenLibrary),
        FeatureCell(Icons.AutoMirrored.Filled.EventNote, "考试安排", actions.onOpenExams),
        FeatureCell(Icons.Filled.Timer, "学习记录", actions.onOpenFocus),
        FeatureCell(Icons.Filled.Radar, "资讯雷达", actions.onOpenNews),
        FeatureCell(Icons.Filled.ChargingStation, "充电桩", actions.onOpenCharge),
        FeatureCell(Icons.Filled.Bolt, "电费", actions.onOpenElectricity),
        FeatureCell(Icons.Filled.CreditCard, "校园卡", actions.onOpenCard),
    )
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
            cells.chunked(COLUMNS).forEach { rowCells ->
                Row(Modifier.fillMaxWidth()) {
                    rowCells.forEach { cell ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(onClick = cell.onClick)
                                .padding(vertical = 10.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                cell.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = cell.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                    // 最后一行不满时补空位，列宽才和上一行对齐
                    repeat(COLUMNS - rowCells.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
