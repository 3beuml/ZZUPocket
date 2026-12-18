package com.zzupocket.app.ui.news

import androidx.lifecycle.viewModelScope
import com.zzupocket.app.ViewModelTestBase
import com.zzupocket.app.core.AppError
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.data.ai.AiProviderConfig
import com.zzupocket.app.data.ai.AiSummaryService
import com.zzupocket.app.data.news.NewsCacheState
import com.zzupocket.app.data.news.NewsRefreshMode
import com.zzupocket.app.data.news.NewsRefreshResult
import com.zzupocket.app.data.news.NewsRepository
import com.zzupocket.app.data.prefs.NewsPrefsStore
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsFeedFilter
import com.zzupocket.app.domain.news.NewsRefreshFailure
import com.zzupocket.app.domain.news.NewsSection
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 资讯 ViewModel 把仓库的类型化失败映射进 `NewsUiState.failure`，并保证
 * 失败卡上的「重试」走 `refresh()` → 仓库 MANUAL 刷新，而不是只改 UI 状态。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewsViewModelFailureTest : ViewModelTestBase() {

    private val dispatcher = UnconfinedTestDispatcher()
    private val cachedAt = 1_766_000_000_000L
    private val created = mutableListOf<NewsViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun `全失败且无缓存时状态带统一失败卡，保留旧 error 字符串兼容`() = runBlocking {
        val repo = mockRepository(
            articles = emptyList(),
            lastUpdated = null,
            failure = NewsRefreshFailure.AllFailed(
                failedSections = listOf("通知公告", "要闻速递"),
                cause = AppError.Network("无法连接通知公告页面，请检查网络后重试", IOException("timeout")),
            ),
            legacyError = "网络不可用，请检查网络后重试",
        )
        val vm = newViewModel(repo)

        val state = withTimeout(5_000) { vm.state.first { it.failure != null } }
        val cast = state.failure!!
        assertEquals(FailureKind.UNKNOWN, cast.presentation.kind)
        assertEquals("暂时访问不到学校资讯站点", cast.presentation.title)
        assertEquals(FailureAction.RETRY, cast.presentation.action)
        assertEquals("重试", cast.presentation.actionLabel)
        assertEquals(null, cast.presentation.dataAsOf)
        assertFalse("没有缓存时用醒目的失败卡", cast.subtle)
        assertEquals("旧字段保留原字符串口径", "网络不可用，请检查网络后重试", state.error)
        assertNotNull("展开说明应完整带入状态", cast.presentation.why)
    }

    @Test
    fun `部分栏目失败有缓存时是灰底卡，数据截至取 lastUpdated，重试回调触发手动刷新`() = runBlocking {
        val repo = mockRepository(
            articles = listOf(
                NewsArticle(
                    id = "a1",
                    title = "示例资讯",
                    url = "https://www.zzu.edu.cn/info/1/a1.htm",
                    publishedAt = "2026-12-01",
                    section = NewsSection.NOTICE,
                ),
            ),
            lastUpdated = cachedAt,
            failure = NewsRefreshFailure.Partial(
                failedSections = listOf("教学科研"),
                cause = AppError.Server(500, "教学科研页面加载失败（HTTP 500）"),
            ),
            legacyError = "部分栏目暂未更新：教学科研",
        )
        val vm = newViewModel(repo)

        val state = withTimeout(5_000) { vm.state.first { it.failure != null } }
        val cast = state.failure!!
        assertEquals(FailureKind.PARTIAL_REFRESH, cast.presentation.kind)
        assertEquals("部分栏目暂未更新", cast.presentation.title)
        assertEquals(FailureAction.RETRY, cast.presentation.action)
        assertEquals(cachedAt, cast.presentation.dataAsOf)
        assertTrue("有缓存可看时用灰底", cast.subtle)
        assertTrue(state.articles.isNotEmpty())

        // 失败卡动作 RETRY → NewsScreen(onRetry = onRefresh) → AppNav(vm::refresh) → MANUAL 刷新。
        vm.refresh()
        coVerify(timeout = 5_000) { repo.refresh(NewsRefreshMode.MANUAL) }
    }

    @Test
    fun `没有失败时状态不带失败卡`() = runBlocking {
        val repo = mockRepository(
            articles = listOf(
                NewsArticle(
                    id = "a1",
                    title = "示例资讯",
                    url = "https://www.zzu.edu.cn/info/1/a1.htm",
                    publishedAt = "2026-12-01",
                    section = NewsSection.NOTICE,
                ),
            ),
            lastUpdated = cachedAt,
            failure = null,
            legacyError = null,
        )
        val vm = newViewModel(repo)
        val state = withTimeout(5_000) { vm.state.first { it.articles.isNotEmpty() } }
        assertEquals(null, state.failure)
        assertEquals(null, state.error)
        assertEquals(cachedAt, state.lastUpdated)
    }

    private fun newViewModel(repo: NewsRepository): NewsViewModel {
        val prefs = mockk<NewsPrefsStore>(relaxed = true).also {
            every { it.filter } returns MutableStateFlow(NewsFeedFilter())
            every { it.aiDetailCache } returns MutableStateFlow(emptyMap())
            every { it.aiOverviewCache } returns MutableStateFlow(null)
        }
        return NewsViewModel(
            prefs = prefs,
            aiConfig = MutableStateFlow(AiProviderConfig(apiKey = "fake-key")),
            aiClient = mockk<AiSummaryService>(relaxed = true),
            repositoryFactory = { repo },
            startFeed = false,
        ).also { created += it }
    }

    private fun mockRepository(
        articles: List<NewsArticle>,
        lastUpdated: Long?,
        failure: NewsRefreshFailure?,
        legacyError: String?,
    ): NewsRepository = mockk<NewsRepository>(relaxed = true).also { repo ->
        every { repo.articles } returns MutableStateFlow(articles)
        every { repo.refreshing } returns MutableStateFlow(false)
        every { repo.lastError } returns MutableStateFlow(legacyError)
        every { repo.lastUpdated } returns MutableStateFlow(lastUpdated)
        every { repo.lastFailure } returns MutableStateFlow(failure)
        every { repo.cacheState } returns MutableStateFlow(NewsCacheState())
        coEvery { repo.refresh(any()) } returns NewsRefreshResult(applied = false, newCount = 0)
        coEvery { repo.applyPending() } returns false
        coEvery { repo.loadCached() } returns articles
    }
}
