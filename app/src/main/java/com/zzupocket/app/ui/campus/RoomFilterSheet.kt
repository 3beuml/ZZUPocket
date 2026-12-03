package com.zzupocket.app.ui.campus

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.Building
import com.zzupocket.app.domain.Campus
import com.zzupocket.app.domain.RoomSnapshotSummary
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 筛选面板：校区（单选）+ 楼栋（多选，北1–5/南1–5 置顶）+ 本地快照（哪几天有/手动保存） */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FilterSheet(
    campuses: List<Campus>,
    campusId: Long?,
    buildings: List<Building>,
    selected: Set<Long>,
    localSnapshots: List<RoomSnapshotSummary>,
    savingDay: java.time.LocalDate?,
    saveResult: String?,
    onSaveDay: (java.time.LocalDate) -> Unit,
    onCampus: (Long) -> Unit,
    onApply: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember(selected, buildings) { mutableStateOf(selected) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f),
        ) {
            // ── 固定头部：应用 / 清空 永远看得见（61 栋楼时不用再滑到底）──
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("筛选", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onApply(picked) }, modifier = Modifier.weight(1f)) {
                        Text(if (picked.isEmpty()) "应用（全部）" else "应用（${picked.size} 栋）")
                    }
                    OutlinedButton(onClick = { picked = emptySet() }) { Text("清空") }
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()

            // ── 以下可滚动 ──
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // ── 本地保存（收起一行 / 展开见哪几天 + 按天补存）───────────────
                // 这是给用户看的：只回答"哪几天有、断网能不能看"，
                // 不摆房间数/楼栋数这类开发细节（2026-11-15 用户要求）。
                LocalSnapshotSection(
                    snapshots = localSnapshots,
                    savingDay = savingDay,
                    saveResult = saveResult,
                    onSaveDay = onSaveDay,
                )

                if (campuses.size > 1) {
                    Text(
                        text = "校区",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        campuses.forEach { campus ->
                            FilterChip(
                                selected = campusId == campus.id,
                                onClick = {
                                    picked = emptySet()
                                    onCampus(campus.id)
                                },
                                label = { Text(campus.nameZh.ifBlank { campus.code }) },
                            )
                        }
                    }
                }

                Text(
                    text = "楼栋（北1–5、南1–5 已置顶；不选=全部 ${buildings.size} 栋）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    buildings.forEach { building ->
                        FilterChip(
                            selected = building.id in picked,
                            onClick = {
                                picked = if (building.id in picked) {
                                    picked - building.id
                                } else {
                                    picked + building.id
                                }
                            },
                            label = { Text(building.nameZh.ifBlank { building.code }) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 筛选面板里的「本地保存」区（2026-11-15 用户设计确认）：
 * 收起态只有一行（不挤占 61 栋楼的长列表），展开才看哪几天有/没有，
 * 未保存的日子可以按天补存（复用自动预取的同一条全量管线）。
 *
 * 措辞原则：给用户看的，只说"哪几天有、断网能不能看"，不摆房间数/楼栋数。
 */
@Composable
internal fun LocalSnapshotSection(
    snapshots: List<RoomSnapshotSummary>,
    savingDay: java.time.LocalDate?,
    saveResult: String?,
    onSaveDay: (java.time.LocalDate) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val today = java.time.LocalDate.now()
    // 保留窗口：昨天 ~ 今天+5（与后端 pruneOutside 一致；窗口外永远存不住）
    val window = (-1..5).map { today.plusDays(it.toLong()) }
    val savedDates = snapshots.mapNotNull { runCatching { java.time.LocalDate.parse(it.date) }.getOrNull() }.toSet()
    val savedInWindow = window.filter { it in savedDates }

    fun label(d: java.time.LocalDate): String = when (java.time.temporal.ChronoUnit.DAYS.between(today, d)) {
        0L -> "今天"
        1L -> "明天"
        2L -> "后天"
        -1L -> "昨天"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("M月d日"))
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (savedInWindow.isEmpty()) {
                    "本地未保存快照"
                } else {
                    "本地已存 ${savedInWindow.size} 天" +
                        "（${label(savedInWindow.first())}~${label(savedInWindow.last())}）"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (expanded) "▴" else "▾",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (expanded) {
            window.forEach { d ->
                val saved = d in savedDates
                val saving = savingDay == d
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (saved) "✓" else "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (saved) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${label(d)}（${d.monthValue}-${d.dayOfMonth}）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.weight(1f))
                    when {
                        saved -> {
                            // 诚实标注：完整快照（≥SNAPSHOT_COMPLETE_MIN_ROOMS）显示抓取日期；
                            // 残缺（旧版分页残留/抓取中断留下的部分快照）标"部分 N 间"，
                            // 不再让"已保存"冒充完整——那正是 2026-11-24"以为存完了实际没存完"的教训
                            val summary = snapshotSummaryFor(snapshots, d)
                            Text(
                                text = snapshotSavedLabel(summary?.rooms ?: 0, summary?.fetchedAt ?: 0L),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        saving -> Text(
                            "正在保存…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        else -> TextButton(
                            onClick = { onSaveDay(d) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("保存这一天", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Text(
                "断网也能看已保存的这几天；保存一天需要联网拉取全校区数据",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            saveResult?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
