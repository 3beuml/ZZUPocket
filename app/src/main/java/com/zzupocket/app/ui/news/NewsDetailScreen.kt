package com.zzupocket.app.ui.news

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import com.zzupocket.app.ui.theme.AppMotion
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsCategory
import com.zzupocket.app.domain.news.NewsSection
import com.zzupocket.app.ui.components.GlassCard
import com.zzupocket.app.ui.components.HintText
import com.zzupocket.app.ui.theme.ZZUPocketTheme
import com.zzupocket.app.ui.theme.AppSurfaceColors
import kotlinx.coroutines.delay

private const val SLOW_HINT_MS = 4_000L

/**
 * 正文还没到（loading 且 body 为空）时不能生成摘要。
 *
 * 此时 VM 只能拿列表里约 180 字的导语兜底，甚至把「正文为空」误报给用户；
 * 等正文加载完成再放开按钮。
 */
internal fun canOpenAiDetail(loading: Boolean, body: String): Boolean =
    !(loading && body.isBlank())

/** 正文由主流程更新到 article.body；加载失败时保留已有正文。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewsDetailScreen(
    article: NewsArticle,
    loading: Boolean = false,
    error: String? = null,
    aiLoading: Boolean = false,
    onOpenAi: () -> Unit = {},
    onRetryDetail: () -> Unit = {},
    onBack: () -> Unit,
    onOpenOriginal: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 4 秒还没回来就提示可以读摘要/打开原文，避免看起来像卡死。
    var slow by remember(article.id) { mutableStateOf(false) }
    LaunchedEffect(article.id, loading) {
        slow = false
        if (loading) {
            delay(SLOW_HINT_MS)
            slow = true
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("资讯详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 2.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = article.title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = listOf(
                    article.section.label,
                    article.publisher.ifBlank { "校园官网" },
                    article.publishedAt,
                    article.category.label,
                ).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { onOpenOriginal(article.url) },
                    enabled = article.url.isNotBlank(),
                ) {
                    Text("打开官网原文")
                }
                OutlinedButton(
                    onClick = onOpenAi,
                    enabled = canOpenAiDetail(loading, article.body),
                ) {
                    if (aiLoading) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("AI 提炼")
                }
            }
            if (loading && article.body.isBlank()) {
                Text(
                    text = "正文加载中，完成后才能生成 AI 提炼",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(
                visible = loading && article.body.isBlank(),
                enter = fadeIn(AppMotion.normal()),
                exit = fadeOut(AppMotion.fast()),
            ) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            SpacedText("正在加载正文…")
                        }
                        LoadingParagraphSkeleton()
                        // 列表已经拿到摘要：正文没回来前先把摘要显示出来，
                        // 点开不是一片空白，也不会因为限速队列看起来像卡死。
                        article.excerpt.takeIf { it.isNotBlank() }?.let { excerpt ->
                            Text(
                                text = excerpt,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            HintText("先显示列表摘要，完整正文加载完成后替换")
                        }
                        if (slow) {
                            Text(
                                text = "官网响应较慢，可以先读上面的摘要，或点「打开官网原文」。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            error?.takeIf { it.isNotBlank() }?.let { message ->
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = if (article.body.isBlank()) "正文加载失败" else "暂时无法更新，已保留已有正文",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = onRetryDetail) { Text("重试") }
                            TextButton(onClick = { onOpenOriginal(article.url) }) { Text("打开原文") }
                        }
                    }
                }
            }

            if (article.keyPoints.isNotEmpty() || !article.eventDate.isNullOrBlank() ||
                !article.eventPlace.isNullOrBlank()
            ) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "本地要点",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        article.eventDate?.takeIf { it.isNotBlank() }?.let {
                            DetailInfo("活动时间", it)
                        }
                        article.eventPlace?.takeIf { it.isNotBlank() }?.let {
                            DetailInfo("活动地点", it)
                        }
                        article.keyPoints.forEach { point ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = point,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            ArticleBody(
                article = article,
                loading = loading,
                hasError = !error.isNullOrBlank(),
            )
        }
    }
}

@Composable
private fun SpacedText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp),
    )
}

/** 正文请求期间的轻量骨架，避免标题下方只剩一个转圈。 */
@Composable
private fun LoadingParagraphSkeleton() {
    val transition = rememberInfiniteTransition(label = "news-detail-skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.10f,
        targetValue = 0.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(AppMotion.BREATH),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "news-detail-skeleton-alpha",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(1f, 0.94f, 0.72f).forEach { fraction ->
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(AppSurfaceColors.skeleton(MaterialTheme.colorScheme.onSurfaceVariant, alpha)),
            )
        }
    }
}

@Composable
private fun DetailInfo(label: String, value: String) {
    Row {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ArticleBody(
    article: NewsArticle,
    loading: Boolean,
    hasError: Boolean,
) {
    val paragraphs = article.body
        .split(Regex("\\r?\\n\\s*\\r?\\n"))
        .flatMap { block ->
            // 单行换行通常来自官网排版；保留独立段落，不把全文挤成一大段。
            if (block.contains('\n')) block.lines() else listOf(block)
        }
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            paragraphs.isNotEmpty() -> paragraphs.forEach { paragraph ->
                Text(
                    text = paragraph,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            loading -> Unit
            hasError -> Text(
                text = "可点击「打开官网原文」阅读完整内容。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Text(
                text = article.excerpt.ifBlank { "暂未获取到正文，可打开官网原文查看。" },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Preview(name = "资讯详情 · 浅色", showBackground = true)
@Preview(
    name = "资讯详情 · 深色",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun NewsDetailScreenPreview() {
    ZZUPocketTheme {
        NewsDetailScreen(
            article = NewsArticle(
                id = "detail-preview",
                title = "关于举办大学生创新竞赛校内选拔赛的通知",
                url = "https://www.zzu.edu.cn/",
                publishedAt = "2026-11-23",
                section = NewsSection.NOTICE,
                publisher = "教务处",
                excerpt = "校内选拔赛报名安排、作品要求与评审流程。",
                body = "各学院、各参赛团队：\n\n现将校内选拔赛有关安排通知如下。\n请按要求提交报名材料。",
                category = NewsCategory.COMPETITION,
                keyPoints = listOf("报名截止：11 月 30 日", "以团队形式提交作品"),
                eventDate = "2026-11-30 14:30",
                eventPlace = "主校区综合管理中心",
            ),
            onBack = {},
            onOpenOriginal = {},
        )
    }
}
