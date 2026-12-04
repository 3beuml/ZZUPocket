package com.zzupocket.app.data.news

import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsFeedFilter
import com.zzupocket.app.domain.news.NewsSection
import com.zzupocket.app.domain.news.NewsSortMode
import com.zzupocket.app.domain.news.NewsTopic
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI 摘要/速览缓存的 JSON 往返、容量淘汰与失效判定。 */
class NewsAiCacheTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `详情缓存 JSON 往返保留全部字段`() {
        val original = mapOf(
            "a" to NewsAiDetailCacheEntry("src-a", "摘要 A", "deepseek-chat", 1_000L),
            "b" to NewsAiDetailCacheEntry("src-b", "摘要 B", "deepseek-reasoner", 2_000L),
        )

        val decoded = decodeDetailCache(json, encodeDetailCache(json, original))

        assertEquals(original, decoded)
    }

    @Test
    fun `损坏的缓存 JSON 回退为空而不是崩溃`() {
        assertEquals(emptyMap<String, NewsAiDetailCacheEntry>(), decodeDetailCache(json, "{not-json"))
        assertEquals(emptyMap<String, NewsAiDetailCacheEntry>(), decodeDetailCache(json, null))
    }

    @Test
    fun `详情缓存超过上限淘汰最旧`() {
        var cache = emptyMap<String, NewsAiDetailCacheEntry>()
        (1..35).forEach { index ->
            cache = mergeDetailCache(
                current = cache,
                id = "id$index",
                entry = NewsAiDetailCacheEntry("src", "摘要 $index", "m", index.toLong()),
            )
        }

        assertEquals(MAX_AI_DETAIL_CACHE, cache.size)
        assertFalse(cache.containsKey("id1"))
        assertFalse(cache.containsKey("id5"))
        assertTrue(cache.containsKey("id6"))
        assertTrue(cache.containsKey("id35"))
    }

    @Test
    fun `同 id 重写只保留最新条目`() {
        var cache = mergeDetailCache(
            emptyMap(),
            "same",
            NewsAiDetailCacheEntry("old", "旧", "m", 1L),
        )
        cache = mergeDetailCache(
            cache,
            "same",
            NewsAiDetailCacheEntry("new", "新", "m", 2L),
        )

        assertEquals(1, cache.size)
        assertEquals("new", cache.getValue("same").sourceKey)
        assertEquals("新", cache.getValue("same").text)
    }

    @Test
    fun `sourceKey 随正文模型或地址变化而失效`() {
        val base = aiDetailSourceKey("https://api.deepseek.com", "deepseek-chat", "同一篇正文")

        assertEquals(base, aiDetailSourceKey("https://api.deepseek.com", "deepseek-chat", "同一篇正文"))
        assertNotEquals(base, aiDetailSourceKey("https://api.deepseek.com", "deepseek-chat", "正文改了"))
        assertNotEquals(base, aiDetailSourceKey("https://api.deepseek.com", "deepseek-reasoner", "同一篇正文"))
        assertNotEquals(base, aiDetailSourceKey("https://example.com", "deepseek-chat", "同一篇正文"))
    }

    @Test
    fun `feedIds 去重并保留最新 300 条`() {
        val ids = (1..305).map { "id$it" } + listOf("id1", "id2", "")

        val trimmed = trimFeedIds(ids)

        assertEquals(MAX_AI_OVERVIEW_FEED_IDS, trimmed.size)
        assertEquals("id1", trimmed.first())
        assertEquals("id300", trimmed.last())
    }

    @Test
    fun `新增条数只统计不在缓存 feedIds 里的资讯`() {
        val articles = listOf(article("1"), article("2"), article("3"), article("4"))

        assertEquals(2, overviewNewCount(listOf("1", "2", "9"), articles))
        assertEquals(0, overviewNewCount(listOf("1", "2", "3", "4"), articles))
        assertEquals(4, overviewNewCount(emptyList(), articles))
    }

    @Test
    fun `新增条数只在 300 条快照窗口内比较`() {
        val articles = (1..350).map { article("id$it") }
        val feedIds = articles.take(MAX_AI_OVERVIEW_FEED_IDS).map { it.id }

        assertEquals(0, overviewNewCount(feedIds, articles))
        assertEquals(MAX_AI_OVERVIEW_FEED_IDS, overviewNewCount(emptyList(), articles))
    }

    @Test
    fun `速览筛选签名稳定且能区分条件`() {
        val a = NewsFeedFilter(
            topics = linkedSetOf(NewsTopic.COMPETITION, NewsTopic.FUNDING),
            onlyFollowed = true,
            sortMode = NewsSortMode.RELEVANCE,
        )
        val b = NewsFeedFilter(
            topics = linkedSetOf(NewsTopic.FUNDING, NewsTopic.COMPETITION),
            onlyFollowed = true,
            sortMode = NewsSortMode.RELEVANCE,
        )

        assertEquals(overviewFilterKey(a), overviewFilterKey(b))
        assertNotEquals(overviewFilterKey(a), overviewFilterKey(a.copy(topics = setOf(NewsTopic.COMPETITION))))
        assertNotEquals(overviewFilterKey(a), overviewFilterKey(a.copy(onlyFollowed = false)))
        assertNotEquals(overviewFilterKey(a), overviewFilterKey(a.copy(sortMode = NewsSortMode.DATE)))
        // 没有关注主题时「关注优先」没有实际效果，与默认签名一致。
        assertEquals(
            overviewFilterKey(NewsFeedFilter()),
            overviewFilterKey(NewsFeedFilter(sortMode = NewsSortMode.RELEVANCE)),
        )
        // 没有关注主题时「只看关注」也不会收窄列表，不应因此判为筛选变化。
        assertEquals(
            overviewFilterKey(NewsFeedFilter()),
            overviewFilterKey(NewsFeedFilter(onlyFollowed = true)),
        )
    }

    @Test
    fun `旧速览 JSON 没有 filterKey 时默认空串`() {
        val raw = """{"text":"旧速览","model":"m","at":1000,"topIds":["1"],"feedIds":["1"]}"""

        val decoded = json.decodeFromString<NewsAiOverviewCache>(raw)

        assertEquals("", decoded.filterKey)
        assertEquals("旧速览", decoded.text)
    }

    private fun article(id: String) = NewsArticle(
        id = id,
        title = "标题 $id",
        url = "https://example.com/$id",
        publishedAt = "2026-12-01",
        section = NewsSection.NOTICE,
    )
}
