package com.zzupocket.app.ui.focus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.FocusTag
import com.zzupocket.app.domain.Phase
import com.zzupocket.app.ui.components.SubjectDot
import com.zzupocket.app.ui.theme.AppTokens
import com.zzupocket.app.ui.theme.rememberEffectiveDark

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagSection(
    ui: FocusUiState,
    onPickForNext: (String) -> Unit,
    onChangeSubject: (String) -> Unit,
    onNew: () -> Unit,
    onManage: () -> Unit,
) {
    val tags = ui.tags.map { it.name }
    val tagByName = ui.tags.associateBy { it.name }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // 课名候选默认收起：一次性铺 30 个芯片只会让人找不到重点
    var showCourseNames by remember { mutableStateOf(false) }
    // 休息中不提供换科目（4.7）：引擎的 changeSubject 会直接忽略，chip 也就跟着置灰，
    // 免得点了没反应。要换科目先点「继续学习」回到专注段。
    val chipsEnabled = ui.timer.idle || ui.timer.phase == Phase.FOCUS
    // 「当前科目」的权威来源：计时中的专注段看快照（从课表直接开的段、通知栏换的段
    // 都可能没经过 ui.tagName），空闲态才看预选值。选中态一律跟它走，否则计时盘
    // 副标题写着新科目、chip 还高亮着旧科目。
    val currentName = currentSubjectName(
        idle = ui.timer.idle,
        phase = ui.timer.phase,
        snapshotTagName = ui.timer.snapshot.tagName,
        preselected = ui.tagName,
    )
    val onPick: (String) -> Unit = { name ->
        when (tagChipAction(ui.timer.idle, ui.timer.phase, currentName, name)) {
            TagChipAction.PICK_ONLY -> onPickForNext(name)
            TagChipAction.CHANGE_SUBJECT -> onChangeSubject(name)
            TagChipAction.IGNORED -> Unit
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "标签",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onManage) { Text("管理") }
        }
        // 空态：一张标签都没有时给一句引导，不让人对着空芯片区发呆
        if (tags.isEmpty() && ui.courseCandidates.isEmpty()) {
            Text(
                text = "还没有科目标签。点「＋ 新建」建一个，或从课表选课名。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tags.forEach { name ->
                val tag = tagByName[name]
                val color = when {
                    tag != null && tag.colorArgb != 0 -> Color(tag.colorArgb)
                    else -> AppTokens.fallbackSubjectColor(tag?.id, tags.indexOf(name), dark)
                }
                FilterChip(
                    selected = currentName == name,
                    onClick = { onPick(name) },
                    enabled = chipsEnabled,
                    label = { Text(name) },
                    leadingIcon = { SubjectDot(color, size = 8) },
                )
            }
            // 选中的是课名（不在标签表里）时也画出来，否则看不出自己选了什么
            if (currentName.isNotBlank() && currentName !in tags) {
                FilterChip(
                    selected = true,
                    onClick = { onPick(currentName) },
                    enabled = chipsEnabled,
                    label = { Text(currentName) },
                )
            }
            FilterChip(
                selected = false,
                onClick = onNew,
                label = { Text("＋ 新建") },
                leadingIcon = {
                    Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(16.dp))
                },
            )
            if (ui.courseCandidates.isNotEmpty()) {
                FilterChip(
                    selected = showCourseNames,
                    onClick = { showCourseNames = !showCourseNames },
                    label = { Text(if (showCourseNames) "收起课名" else "从课表选") },
                )
            }
        }
        if (showCourseNames) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ui.courseCandidates.forEach { name ->
                    FilterChip(
                        selected = currentName == name,
                        onClick = { onPick(name) },
                        enabled = chipsEnabled,
                        label = { Text(name) },
                    )
                }
            }
        }
        if (!chipsEnabled) {
            Text(
                text = "休息中不能换科目，点「继续学习」回到学习状态后可选。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (currentName.isNotBlank()) {
            Text(
                // 计时中换了科目，这句说的是"接下来这段"；空闲时是"下一次记录"
                text = if (ui.timer.idle) {
                    "本次记录会记到「$currentName」"
                } else {
                    "当前这段记到「$currentName」，点其他科目当秒切换"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 标签管理：改名 / 删除。删除是归档 —— 历史记录里的标签名照旧显示 */

@Composable
internal fun TagManageDialog(
    tags: List<FocusTag>,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
    onSetColor: (Long, Int) -> Unit = { _, _ -> },
) {
    var editing by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var pendingDelete by remember { mutableStateOf<FocusTag?>(null) }
    var colorTarget by remember { mutableStateOf<FocusTag?>(null) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    TagManageDialogBody(
        tags = tags,
        dark = dark,
        editing = editing,
        onEditingChange = { editing = it },
        actions = TagManageCallbacks(
            onRename = onRename,
            onPickColor = { colorTarget = it },
            onAskDelete = { pendingDelete = it },
            onDismiss = onDismiss,
        ),
    )

    pendingDelete?.let { tag ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除标签「${tag.name}」？") },
            text = {
                Text(
                    text = "以后不再出现在选择列表里。已经记下的学习记录不受影响，" +
                        "那些记录里还会显示这个名字。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(tag.id)
                    pendingDelete = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    colorTarget?.let { tag ->
        TagColorDialog(
            tag = tag,
            dark = dark,
            onSetColor = onSetColor,
            onDismiss = { colorTarget = null },
        )
    }
}

/** 标签管理的回调集合（打包后避免超长参数列表）。 */
private data class TagManageCallbacks(
    val onRename: (Long, String) -> Unit,
    val onPickColor: (FocusTag) -> Unit,
    val onAskDelete: (FocusTag) -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
private fun TagManageDialogBody(
    tags: List<FocusTag>,
    dark: Boolean,
    editing: Pair<Long, String>?,
    onEditingChange: (Pair<Long, String>?) -> Unit,
    actions: TagManageCallbacks,
) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text("管理标签") },
        text = {
            TagManageList(
                tags = tags,
                dark = dark,
                editing = editing,
                onEditingChange = onEditingChange,
                actions = actions,
            )
        },
        confirmButton = { TextButton(onClick = actions.onDismiss) { Text("完成") } },
    )
}

/** 标签管理列表：改名 / 删除 / 点色块改颜色。从 [TagManageDialog] 拆出以控制方法长度。 */
@Composable
private fun TagManageList(
    tags: List<FocusTag>,
    dark: Boolean,
    editing: Pair<Long, String>?,
    onEditingChange: (Pair<Long, String>?) -> Unit,
    actions: TagManageCallbacks,
) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (tags.isEmpty()) {
            Text("还没有标签，先新建一个。", style = MaterialTheme.typography.bodyMedium)
        }
        tags.forEach { tag ->
            if (editing?.first == tag.id) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = editing.second,
                        onValueChange = { onEditingChange(tag.id to it.take(16)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            if (editing.second.trim().isNotEmpty()) actions.onRename(tag.id, editing.second)
                            onEditingChange(null)
                        },
                        enabled = editing.second.trim().isNotEmpty(),
                    ) { Text("保存") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val color = if (tag.colorArgb != 0) {
                        Color(tag.colorArgb)
                    } else {
                        AppTokens.fallbackSubjectColor(tag.id, tags.indexOf(tag), dark)
                    }
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { actions.onPickColor(tag) },
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = tag.name,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onEditingChange(tag.id to tag.name) }) { Text("改名") }
                    TextButton(onClick = { actions.onAskDelete(tag) }) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** 科目标签颜色选择：色块 + 跟随主题色。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagColorDialog(
    tag: FocusTag,
    dark: Boolean,
    onSetColor: (Long, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择颜色 · ${tag.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "点色块即可设置；不选则跟随主题色。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AppTokens.subjectPalette(dark).forEach { c ->
                        val selected = tag.colorArgb != 0 && tag.colorArgb == c.toArgb()
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                    shape = CircleShape,
                                )
                                .clickable {
                                    onSetColor(tag.id, c.toArgb())
                                    onDismiss()
                                },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSetColor(tag.id, 0)
                onDismiss()
            }) { Text("跟随主题色") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ── 今日统计 ──────────────────────────────────────────────────────────────


@Composable
internal fun NewTagDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val duplicate = name.trim().isNotEmpty() && existing.any { it.equals(name.trim(), ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建标签") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(16) },
                    label = { Text("标签名") },
                    singleLine = true,
                    isError = duplicate,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (duplicate) {
                    Text(
                        text = "已经有同名标签了，直接在上面选它就行。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty() && !duplicate,
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 补录（D16 改版）：日历选日期 + 填起止时刻（废弃"倒推 N 分钟"） */
