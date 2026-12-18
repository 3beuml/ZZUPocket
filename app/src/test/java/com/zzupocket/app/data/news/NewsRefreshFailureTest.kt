package com.zzupocket.app.data.news

import com.zzupocket.app.core.AppError
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsRefreshFailure
import com.zzupocket.app.domain.news.NewsSection
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 仓库层把按栏目抓取结果归类为类型化失败（AllFailed / NoContent / Partial）的纯逻辑，
 * 以及兼容旧 `lastError` 的字符串口径。
 */
class NewsRefreshFailureTest {

    private val allSections = NewsSection.entries

    private fun article(section: NewsSection, id: String = "a-${section.name}") = NewsArticle(
        id = id,
        title = "标题 $id",
        url = "https://www.zzu.edu.cn/info/1/$id.htm",
        publishedAt = "2026-12-01",
        section = section,
        excerpt = "摘要 $id",
    )

    private fun resultsOf(
        fresh: Map<NewsSection, List<NewsArticle>?>,
    ): List<Pair<NewsSection, List<NewsArticle>?>> =
        allSections.map { section -> section to fresh[section] }

    @Test
    fun `所有栏目请求失败归类为全失败并按栏目顺序列出`() {
        val causes = linkedMapOf<NewsSection, Throwable>(
            NewsSection.RESEARCH to IOException("research timeout"),
            NewsSection.NOTICE to AppError.Network("无法连接通知公告页面"),
            NewsSection.HEADLINES to AppError.Network("无法连接要闻速递页面"),
            NewsSection.CAMPUS to AppError.Network("无法连接基层动态页面"),
            NewsSection.ACADEMIC to AppError.Network("无法连接学术预告页面"),
        )
        val failure = resolveNewsRefreshFailure(
            results = resultsOf(allSections.associateWith { null }),
            causes = causes,
        )
        assertTrue(failure is NewsRefreshFailure.AllFailed)
        failure as NewsRefreshFailure.AllFailed
        assertEquals(
            listOf("通知公告", "要闻速递", "教学科研", "基层动态", "学术预告"),
            failure.failedSections,
        )
        assertTrue("保留原始异常供展开区显示", failure.cause != null)
        assertEquals("网络不可用，请检查网络后重试", failure.legacyMessage)
    }

    @Test
    fun `所有栏目都请求成功但为空归类为没有读到资讯而不是断网`() {
        val failure = resolveNewsRefreshFailure(
            results = resultsOf(allSections.associateWith { emptyList() }),
            causes = emptyMap(),
        )
        assertTrue(failure is NewsRefreshFailure.NoContent)
        failure as NewsRefreshFailure.NoContent
        assertTrue("没有栏目请求失败", failure.failedSections.isEmpty())
        assertEquals(
            listOf("通知公告", "要闻速递", "教学科研", "基层动态", "学术预告"),
            failure.blankSections,
        )
        assertNull(failure.cause)
        assertEquals("没有读到资讯", failure.legacyMessage)
    }

    @Test
    fun `部分栏目请求失败且其余栏目为空仍归类为没有读到资讯并保留失败原因`() {
        val noticeError = IOException("notice timeout")
        val results = resultsOf(
            mapOf(
                NewsSection.NOTICE to null,
                NewsSection.HEADLINES to emptyList(),
                NewsSection.RESEARCH to emptyList(),
                NewsSection.CAMPUS to emptyList(),
                NewsSection.ACADEMIC to emptyList(),
            ),
        )
        val failure = resolveNewsRefreshFailure(results, mapOf(NewsSection.NOTICE to noticeError))
        assertTrue(failure is NewsRefreshFailure.NoContent)
        failure as NewsRefreshFailure.NoContent
        assertEquals(listOf("通知公告"), failure.failedSections)
        assertEquals(listOf("要闻速递", "教学科研", "基层动态", "学术预告"), failure.blankSections)
        assertEquals(noticeError, failure.cause)
        assertEquals("没有读到资讯", failure.legacyMessage)
    }

    @Test
    fun `部分栏目有内容、部分失败归类为部分失败并保留未更新栏目`() {
        val researchError = IOException("research timeout")
        val results = resultsOf(
            mapOf(
                NewsSection.NOTICE to listOf(article(NewsSection.NOTICE)),
                NewsSection.HEADLINES to listOf(article(NewsSection.HEADLINES)),
                NewsSection.RESEARCH to null,
                NewsSection.CAMPUS to listOf(article(NewsSection.CAMPUS)),
                NewsSection.ACADEMIC to null,
            ),
        )
        val failure = resolveNewsRefreshFailure(
            results,
            linkedMapOf(
                NewsSection.RESEARCH to researchError,
                NewsSection.ACADEMIC to AppError.Server(500, "学术预告页面加载失败（HTTP 500）"),
            ),
        )
        assertTrue(failure is NewsRefreshFailure.Partial)
        failure as NewsRefreshFailure.Partial
        assertEquals(listOf("教学科研", "学术预告"), failure.failedSections)
        assertTrue(failure.cause != null)
        assertEquals("部分栏目暂未更新：教学科研、学术预告", failure.legacyMessage)
    }

    @Test
    fun `所有栏目都有内容时不产生失败`() {
        val results = resultsOf(allSections.associateWith { listOf(article(it)) })
        assertNull(resolveNewsRefreshFailure(results, emptyMap()))
    }

    @Test
    fun `个别栏目解析为空但其它栏目有内容时沿用旧行为不提示失败`() {
        val results = resultsOf(
            allSections.associateWith { section ->
                if (section == NewsSection.NOTICE) emptyList() else listOf(article(section))
            },
        )
        assertNull(resolveNewsRefreshFailure(results, emptyMap()))
    }

    @Test
    fun `旧 lastError 口径保留三种提示前缀且部分失败列出栏目`() {
        assertEquals(
            "部分栏目暂未更新：教学科研",
            NewsRefreshFailure.Partial(listOf("教学科研")).legacyMessage,
        )
        assertFalse(NewsRefreshFailure.NoContent(emptyList(), emptyList()).legacyMessage.contains("部分栏目"))
        assertTrue(NewsRefreshFailure.AllFailed(listOf("通知公告")).legacyMessage.contains("网络不可用"))
    }
}
