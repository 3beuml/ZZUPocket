package com.zzupocket.app.ui.news

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zzupocket.app.data.news.overviewNewCount
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.ui.components.RelativeTime

private val SheetMaxHeight = 600.dp

/** 详情页的「AI 提炼」弹层：缓存、生成中、失败、未配置都在这里收口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewsAiDetailSheet(
    summary: String?,
    loading: Boolean,
    error: String?,
    model: String,
    at: Long,
    configured: Boolean,
    onGenerate: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenOriginal: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 不保留半展开档：返回手势一次就把弹层关掉，再退详情。
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = SheetMaxHeight)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeader(
                title = "AI 提炼",
                status = if (summary != null && at > 0) RelativeTime.ago(at) else null,
                onDismiss = onDismiss,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    loading -> AiSheetSkeleton()
                    !configured -> {
                        Text(
                            "配置一个 OpenAI 兼容的摘要服务后，可以把这篇资讯提炼成要点。" +
                                "生成时才把正文发送给服务商。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenSettings) { Text("去配置 AI 提供商") }
                    }
                    error != null -> {
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onGenerate) { Text("重试") }
                        summary?.let {
                            MarkdownText(
                                markdown = it,
                                textStyle = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    summary != null -> MarkdownText(
                        markdown = summary,
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                    else -> Text(
                        "还没有生成摘要，点下方「重新生成」开始。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (summary != null && !loading) {
                    Text(
                        "由 ${model.ifBlank { "AI" }} 生成，可能有误；具体以官网原文为准。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onGenerate,
                    enabled = configured && !loading,
                    modifier = Modifier.weight(1f),
                ) { Text("重新生成") }
                Button(
                    onClick = onOpenOriginal,
                    modifier = Modifier.weight(1f),
                ) { Text("打开原文") }
            }
        }
    }
}

/**
 * 速览正文生成后筛选/排序又变了：旧正文仍可读，但必须提示更新。
 *
 * 旧版本缓存没有 filterKey（空串）；那时无法判断筛选是否变化，
 * 不能一律误报“筛选已变化”。
 */
internal fun isOverviewFilterStale(
    overview: NewsAiOverviewUi,
    currentFilterKey: String,
): Boolean = overview.text != null &&
    overview.filterKey.isNotBlank() &&
    overview.filterKey != currentFilterKey

/** 列表顶栏「AI 速览」弹层；结果与开关分开，关闭只收起。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewsAiOverviewSheet(
    overview: NewsAiOverviewUi,
    articles: List<NewsArticle>,
    currentFilterKey: String,
    configured: Boolean,
    onRegenerate: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val newCount = if (overview.text != null) {
        overviewNewCount(overview.feedIds, articles)
    } else {
        0
    }
    val filterStale = isOverviewFilterStale(overview, currentFilterKey)

    // 不保留半展开档：返回手势一次就把弹层关掉。
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = SheetMaxHeight)
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeader(
                title = "AI 速览",
                status = overviewStatus(overview, newCount, filterStale),
                onDismiss = onDismiss,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    overview.loading -> AiSheetSkeleton()
                    !configured -> {
                        Text(
                            "配置一个 OpenAI 兼容的摘要服务后，可以把当前列表提炼成今日速览。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenSettings) { Text("去配置 AI 提供商") }
                    }
                    overview.error != null -> {
                        Text(
                            overview.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onRegenerate) { Text("重试") }
                        overview.text?.let {
                            MarkdownText(
                                markdown = it,
                                textStyle = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    overview.text != null -> MarkdownText(
                        markdown = overview.text,
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                    else -> Text(
                        "正在准备速览…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (overview.text != null && !overview.loading) {
                    Text(
                        "由 ${overview.model.ifBlank { "AI" }} 生成，可能有误；以官网原文为准。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = onRegenerate,
                enabled = configured && !overview.loading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (overview.loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    when {
                        filterStale -> "更新速览"
                        newCount > 0 -> "更新速览（+$newCount）"
                        else -> "重新生成"
                    },
                )
            }
        }
    }
}

@Composable
private fun SheetHeader(
    title: String,
    onDismiss: () -> Unit,
    model: String? = null,
    status: String? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Filled.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (status != null) {
            // 时间/新增条数放在标题右侧、紧挨关闭按钮；过长时单行省略。
            Spacer(Modifier.width(12.dp))
            Text(
                text = status,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (model != null && model.isNotBlank()) {
            ModelChip(model)
            Spacer(Modifier.width(4.dp))
        }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Filled.Close, contentDescription = "关闭")
        }
    }
}

private fun overviewStatus(
    overview: NewsAiOverviewUi,
    newCount: Int,
    filterStale: Boolean,
): String? {
    if (overview.text == null || overview.at <= 0) return null
    if (filterStale) return "筛选/排序已变化，请更新"
    return buildString {
        append(RelativeTime.ago(overview.at))
        append(if (newCount > 0) " · 还有 $newCount 条更新" else " · 暂无新资讯")
    }
}

@Composable
private fun ModelChip(model: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = model,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 150.dp)
                .padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

/** 生成中的轻量骨架，和详情正文骨架同一套呼吸节奏。 */
@Composable
private fun AiSheetSkeleton() {
    val transition = rememberInfiniteTransition(label = "news-ai-skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.10f,
        targetValue = 0.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "news-ai-skeleton-alpha",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1f, 0.96f, 0.88f, 0.72f).forEach { fraction ->
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)),
            )
        }
    }
}
