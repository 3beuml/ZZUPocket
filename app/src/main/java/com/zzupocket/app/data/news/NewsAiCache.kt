package com.zzupocket.app.data.news

import com.zzupocket.app.data.ai.AiProviderConfig
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsFeedFilter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 详情页摘要缓存条目；[sourceKey] 变了就说明正文或模型已变化，不能复用。 */
@Serializable
data class NewsAiDetailCacheEntry(
    val sourceKey: String,
    val text: String,
    val model: String,
    val at: Long,
)

/**
 * 速览缓存。
 *
 * [topIds] 是喂给模型的前 5 条，[feedIds] 是生成时的整份筛选列表，
 * 用来算「还有 N 条更新」；[filterKey] 是生成时的筛选/排序签名，
 * 用来判断当前列表条件是否已经变化。旧版本 JSON 没有该字段，默认空串。
 */
@Serializable
data class NewsAiOverviewCache(
    val text: String,
    val model: String,
    val at: Long,
    val topIds: List<String> = emptyList(),
    val feedIds: List<String> = emptyList(),
    val filterKey: String = "",
)

/**
 * 当前筛选条件的稳定签名。
 *
 * 主题集合必须排序后再拼接，不能依赖 Set 的遍历顺序；没有关注主题时
 * 「关注优先」没有实际效果，统一按 [NewsFeedFilter.effectiveSortMode] 计算。
 */
fun overviewFilterKey(filter: NewsFeedFilter): String {
    val normalized = filter.normalized()
    val topics = normalized.topics.sortedBy { it.name }.joinToString(",") { it.name }
    // 没有关注主题时「只看关注」不会收窄列表，不应因此判为筛选变化。
    val onlyFollowed = if (normalized.topics.isNotEmpty() && normalized.onlyFollowed) "1" else "0"
    return "v1|topics=$topics|only=$onlyFollowed|sort=${normalized.effectiveSortMode.name}"
}

/** 详情摘要最多留 30 条，超出按生成时间淘汰最旧。 */
const val MAX_AI_DETAIL_CACHE = 30

/** 速览记录生成时的筛选列表，最多 300 条，保留最新（列表本身已按时间排序）。 */
const val MAX_AI_OVERVIEW_FEED_IDS = 300

/** 地址 + 模型 + 正文指纹；任一变化都不能复用旧摘要。 */
fun aiDetailSourceKey(baseUrl: String, model: String, body: String): String =
    "$baseUrl|$model|${body.hashCode()}"

fun aiDetailSourceKey(config: AiProviderConfig, body: String): String =
    aiDetailSourceKey(config.effectiveBaseUrl, config.effectiveModel, body)

internal fun encodeDetailCache(
    json: Json,
    cache: Map<String, NewsAiDetailCacheEntry>,
): String = json.encodeToString(cache)

internal fun decodeDetailCache(
    json: Json,
    raw: String?,
): Map<String, NewsAiDetailCacheEntry> {
    if (raw.isNullOrBlank()) return emptyMap()
    return runCatching {
        json.decodeFromString<Map<String, NewsAiDetailCacheEntry>>(raw)
    }.getOrDefault(emptyMap())
}

/** 写入一条详情缓存并裁到上限；同 id 覆盖，淘汰按 at 最旧。 */
internal fun mergeDetailCache(
    current: Map<String, NewsAiDetailCacheEntry>,
    id: String,
    entry: NewsAiDetailCacheEntry,
    limit: Int = MAX_AI_DETAIL_CACHE,
): Map<String, NewsAiDetailCacheEntry> {
    val next = LinkedHashMap(current)
    next[id] = entry
    if (next.size <= limit) return next
    return next.entries
        .sortedByDescending { it.value.at }
        .take(limit)
        .associateTo(LinkedHashMap()) { it.key to it.value }
}

/** 列表 id 去重后保留前 [limit] 条（调用方已按时间倒序）。 */
internal fun trimFeedIds(
    ids: List<String>,
    limit: Int = MAX_AI_OVERVIEW_FEED_IDS,
): List<String> = ids.asSequence().filter { it.isNotBlank() }.distinct().take(limit).toList()

/** 当前筛选列表里不在速览缓存 feedIds 里的条数。只在 300 条快照窗口内比较。 */
fun overviewNewCount(feedIds: List<String>, articles: List<NewsArticle>): Int {
    val window = articles.take(MAX_AI_OVERVIEW_FEED_IDS)
    if (feedIds.isEmpty()) return window.size
    val seen = feedIds.toHashSet()
    return window.count { it.id !in seen }
}
