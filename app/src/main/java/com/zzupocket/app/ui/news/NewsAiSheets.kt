package com.zzupocket.app.ui.news

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.data.news.overviewNewCount
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.ui.components.FailureCard
import com.zzupocket.app.ui.components.LocalOpenAiSettings
import com.zzupocket.app.ui.components.RelativeTime

private val SheetMaxHeight = 600.dp

/** 速览弹层的三个回调；打包成一个参数，避免弹层函数参数过多触发静态检查。 */
internal data class NewsAiOverviewActions(
    val onRegenerate: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onDismiss: () -> Unit,
)

/** 详情弹层的四个回调；同样打包，避免弹层函数参数过多。 */
internal data class NewsAiDetailActions(
    val onGenerate: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onOpenOriginal: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * 详情页的「AI 提炼」弹层：缓存、生成中、真实失败、未配置/正文为空指引都在这里收口。
 *
 * 真实调用失败渲染统一的 [FailureCard]（不显示「数据截至」——AI 摘要不是学校数据快照）；
 * 未配置、正文为空属于操作指引，保留中性文案与「去配置 AI 提供商 / 打开原文」入口，不套失败卡。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewsAiDetailSheet(
    detail: NewsAiDetailUi,
    configured: Boolean,
    actions: NewsAiDetailActions,
) {
    // 不保留半展开档：返回手势一次就把弹层关掉，再退详情。
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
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
                status = if (detail.text != null && detail.at > 0) RelativeTime.ago(detail.at) else null,
                onDismiss = actions.onDismiss,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AiDetailContent(detail, configured, actions)
                AiAttribution(
                    text = detail.text,
                    loading = detail.loading,
                    model = detail.model,
                    disclaimer = "可能有误；具体以官网原文为准。",
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = actions.onGenerate,
                    enabled = configured && !detail.loading,
                    modifier = Modifier.weight(1f),
                ) { Text("重新生成") }
                Button(
                    onClick = actions.onOpenOriginal,
                    modifier = Modifier.weight(1f),
                ) { Text("打开原文") }
            }
        }
    }
}

@Composable
private fun AiDetailContent(
    detail: NewsAiDetailUi,
    configured: Boolean,
    actions: NewsAiDetailActions,
) {
    val failure = detail.failure
    when {
        detail.loading -> AiSheetSkeleton()
        !configured -> AiGuidance(
            text = "配置一个 OpenAI 兼容的摘要服务后，可以把这篇资讯提炼成要点。生成时才把正文发送给服务商。",
            actionLabel = "去配置 AI 提供商",
            onAction = actions.onOpenSettings,
        )
        failure != null -> {
            AiFailureCard(
                failure = failure,
                subtle = detail.text != null,
                onRetry = actions.onGenerate,
                onOpenSettings = actions.onOpenSettings,
            )
            detail.text?.let { MarkdownText(markdown = it, textStyle = MaterialTheme.typography.bodyMedium) }
        }
        detail.error != null -> {
            // 操作指引 / 空态（如正文为空），不是调用失败：用中性文案，不吓人。
            Text(
                detail.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            detail.text?.let { MarkdownText(markdown = it, textStyle = MaterialTheme.typography.bodyMedium) }
        }
        detail.text != null -> MarkdownText(
            markdown = detail.text,
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        else -> Text(
            "还没有生成摘要，点下方「重新生成」开始。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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

/**
 * 列表顶栏「AI 速览」弹层；结果与开关分开，关闭只收起。
 *
 * 与详情弹层同一口径：真实调用失败走 [FailureCard]，未配置 / 当前筛选无可速览资讯
 * 保留操作指引与空态，不显示「数据截至」，也不改变面板底部按钮布局。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewsAiOverviewSheet(
    overview: NewsAiOverviewUi,
    articles: List<NewsArticle>,
    currentFilterKey: String,
    configured: Boolean,
    actions: NewsAiOverviewActions,
) {
    val newCount = if (overview.text != null) {
        overviewNewCount(overview.feedIds, articles)
    } else {
        0
    }
    val filterStale = isOverviewFilterStale(overview, currentFilterKey)

    // 不保留半展开档：返回手势一次就把弹层关掉。
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onDismiss, sheetState = sheetState) {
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
                onDismiss = actions.onDismiss,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AiOverviewContent(overview, configured, actions)
                AiAttribution(
                    text = overview.text,
                    loading = overview.loading,
                    model = overview.model,
                    disclaimer = "可能有误；以官网原文为准。",
                )
            }
            AiOverviewFooter(overview, filterStale, newCount, configured, actions.onRegenerate)
        }
    }
}

@Composable
private fun AiOverviewContent(
    overview: NewsAiOverviewUi,
    configured: Boolean,
    actions: NewsAiOverviewActions,
) {
    val failure = overview.failure
    when {
        overview.loading -> AiSheetSkeleton()
        !configured -> AiGuidance(
            text = "配置一个 OpenAI 兼容的摘要服务后，可以把当前列表提炼成今日速览。",
            actionLabel = "去配置 AI 提供商",
            onAction = actions.onOpenSettings,
        )
        failure != null -> {
            AiFailureCard(
                failure = failure,
                subtle = overview.text != null,
                onRetry = actions.onRegenerate,
                onOpenSettings = actions.onOpenSettings,
            )
            overview.text?.let { MarkdownText(markdown = it, textStyle = MaterialTheme.typography.bodyMedium) }
        }
        overview.error != null -> {
            // 空态（当前筛选下还没有可速览的资讯）或操作指引，不是调用失败。
            Text(
                overview.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            overview.text?.let { MarkdownText(markdown = it, textStyle = MaterialTheme.typography.bodyMedium) }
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
}

@Composable
private fun AiOverviewFooter(
    overview: NewsAiOverviewUi,
    filterStale: Boolean,
    newCount: Int,
    configured: Boolean,
    onRegenerate: () -> Unit,
) {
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

@Composable
private fun AiGuidance(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = onAction) { Text(actionLabel) }
}

/**
 * 失败卡在 AI 弹层里的唯一入口：不显示「数据截至」，并把「去检查 AI 配置」
 * 动作接到弹层自己的 `onOpenSettings`（先收起弹层再跳设置页）。
 */
@Composable
private fun AiFailureCard(
    failure: FailurePresentation,
    subtle: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    CompositionLocalProvider(LocalOpenAiSettings provides onOpenSettings) {
        FailureCard(
            failure = failure,
            subtle = subtle,
            onRetry = onRetry,
        )
    }
}

@Composable
private fun AiAttribution(
    text: String?,
    loading: Boolean,
    model: String,
    disclaimer: String,
) {
    if (text != null && !loading) {
        Text(
            "由 ${model.ifBlank { "AI" }} 生成，$disclaimer",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
