package com.zzupocket.app.data.news

import com.zzupocket.app.data.db.NewsArticleEntity
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsCategory
import com.zzupocket.app.domain.news.NewsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsCachePolicyTest {

    private fun article(
        id: String,
        title: String = "标题 $id",
        publishedAt: String = "2026-11-23",
        section: NewsSection = NewsSection.NOTICE,
        category: NewsCategory = NewsCategory.OTHER,
        keyPoints: List<String> = emptyList(),
    ) = NewsArticle(
        id = id,
        title = title,
        url = "https://www.zzu.edu.cn/info/1/$id.htm",
        publishedAt = publishedAt,
        section = section,
        publisher = "教务处",
        excerpt = "摘要 $id",
        body = "正文 $id",
        category = category,
        keyPoints = keyPoints,
    )

    @Test
    fun `没有缓存时所有文章都算新`() {
        val fresh = listOf(article("a"), article("b"))
        assertEquals(listOf("a", "b"), newArticleIds(emptyList(), fresh))
    }

    @Test
    fun `只返回当前列表没有的 id 且保持新列表顺序`() {
        val previous = listOf(article("a"), article("b"))
        val fresh = listOf(article("d"), article("b"), article("c"), article("a"))
        assertEquals(listOf("d", "c"), newArticleIds(previous, fresh))
    }

    @Test
    fun `文章被下架不算新新闻`() {
        val previous = listOf(article("a"), article("b"), article("c"))
        val fresh = listOf(article("a"), article("b"))
        assertTrue(newArticleIds(previous, fresh).isEmpty())
    }

    @Test
    fun `详情补出的发布日期在刷新合并后仍保留`() {
        // 学术预告列表项没有发布日期，日期只由详情页回填；下一次刷新必须留在合并结果里。
        val detailed = article("academic", publishedAt = "2026-11-20", section = NewsSection.ACADEMIC)
        val fresh = article("academic", publishedAt = "", section = NewsSection.ACADEMIC)

        val merged = mergeRefreshedArticle(fresh, detailed)

        assertEquals("2026-11-20", merged.publishedAt)
    }

    @Test
    fun `刷新合并时新列表的发布日期优先于缓存`() {
        val cached = article("notice", publishedAt = "2026-11-20")
        val fresh = article("notice", publishedAt = "2026-11-23")

        assertEquals("2026-11-23", mergeRefreshedArticle(fresh, cached).publishedAt)
    }

    @Test
    fun `缓存映射保留要点正文和活动信息并可往返`() {
        val original = article(
            id = "roundtrip",
            category = NewsCategory.LECTURE,
            keyPoints = listOf("报名截止：11 月 30 日", "地点：主校区 \"报告厅\"，请提前 10 分钟入场"),
        ).copy(eventDate = "2026-11-30", eventPlace = "主校区报告厅")

        val entity = original.toNewsEntity(fetchedAt = 1_700_000_000_000L)
        val restored = entity.toNewsArticle()

        assertEquals(original.copy(matchScore = 0, matchReasons = emptyList()), restored)
        assertEquals(original.keyPoints, restored.keyPoints)
        assertEquals("2026-11-30", restored.eventDate)
        assertEquals("主校区报告厅", restored.eventPlace)
    }

    @Test
    fun `空要点映射为空串而不是空 JSON 数组`() {
        val entity = article("empty").toNewsEntity(fetchedAt = 1L)
        assertEquals("", entity.keyPoints)
        assertTrue(entity.toNewsArticle().keyPoints.isEmpty())
    }

    @Test
    fun `未知栏目和分类名回退默认值不让整张缓存作废`() {
        val entity = NewsArticleEntity(
            id = "legacy",
            title = "旧缓存",
            url = "https://www.zzu.edu.cn/info/1/legacy.htm",
            publishedAt = "2026-11-20",
            section = "REMOVED_SECTION",
            publisher = "",
            excerpt = "",
            body = "",
            category = "REMOVED_CATEGORY",
            keyPoints = "",
            eventDate = null,
            eventPlace = null,
            fetchedAt = 1L,
        )
        val restored = entity.toNewsArticle()
        assertEquals(NewsSection.NOTICE, restored.section)
        assertEquals(NewsCategory.OTHER, restored.category)
    }

    @Test
    fun `损坏的要点 JSON 回退为空列表`() {
        val entity = article("broken").toNewsEntity(fetchedAt = 1L).copy(keyPoints = "[not json")
        assertTrue(entity.toNewsArticle().keyPoints.isEmpty())
    }

    @Test
    fun `解析为空的栏目保留旧缓存其余栏目更新`() {
        val current = listOf(
            article("notice-old"),
            article("headline-old", section = NewsSection.HEADLINES),
        )

        val merge = mergeSectionResults(
            current = current,
            results = listOf(
                NewsSection.NOTICE to emptyList(),
                NewsSection.HEADLINES to listOf(
                    article("headline-new", section = NewsSection.HEADLINES),
                ),
            ),
        )

        assertTrue(merge.hasFreshContent)
        assertEquals(
            listOf("notice-old", "headline-new"),
            merge.articles.map { it.id },
        )
    }

    @Test
    fun `所有栏目都没有内容时不覆盖缓存`() {
        val current = listOf(article("notice-old"))

        val merge = mergeSectionResults(
            current = current,
            results = NewsSection.entries.map { it to emptyList<NewsArticle>() },
        )

        assertFalse(merge.hasFreshContent)
        assertEquals(listOf("notice-old"), merge.articles.map { it.id })
    }

    @Test
    fun `正常返回的栏目以新列表为准`() {
        val merge = mergeSectionResults(
            current = listOf(article("a"), article("b")),
            results = listOf(
                NewsSection.NOTICE to listOf(article("a"), article("c")),
            ),
        )

        assertTrue(merge.hasFreshContent)
        // b 已下架，不能因为其他栏目回退旧缓存而被一起保留。
        assertEquals(listOf("a", "c"), merge.articles.map { it.id })
    }

    @Test
    fun `网络失败与解析为空都按栏目回退`() {
        val current = listOf(
            article("notice-old"),
            article("headline-old", section = NewsSection.HEADLINES),
            article("campus-old", section = NewsSection.CAMPUS),
        )

        val merge = mergeSectionResults(
            current = current,
            results = listOf(
                NewsSection.NOTICE to null,
                NewsSection.HEADLINES to emptyList(),
                NewsSection.CAMPUS to listOf(
                    article("campus-new", section = NewsSection.CAMPUS),
                ),
            ),
        )

        assertTrue(merge.hasFreshContent)
        assertEquals(
            listOf("notice-old", "headline-old", "campus-new"),
            merge.articles.map { it.id },
        )
    }
}
