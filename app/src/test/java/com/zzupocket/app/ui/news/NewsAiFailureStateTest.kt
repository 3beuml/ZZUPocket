package com.zzupocket.app.ui.news

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.ViewModelTestBase
import com.zzupocket.app.core.FailureAction
import com.zzupocket.app.core.FailureKind
import com.zzupocket.app.data.ai.AiPrompts
import com.zzupocket.app.data.ai.AiProviderConfig
import com.zzupocket.app.data.ai.AiSummaryService
import com.zzupocket.app.data.news.NewsAiDetailCacheEntry
import com.zzupocket.app.data.news.NewsAiOverviewCache
import com.zzupocket.app.data.news.aiDetailSourceKey
import com.zzupocket.app.data.news.overviewFilterKey
import com.zzupocket.app.data.prefs.NewsPrefsStore
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsFeedFilter
import com.zzupocket.app.domain.news.NewsSection
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * AI 摘要失败状态：真实调用失败带统一 FailureCard 呈现（且保留旧结果/重新打开清除）；
 * 未配置、正文为空、当前筛选无可速览资讯只是操作指引/空态，不套失败卡。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewsAiFailureStateTest : ViewModelTestBase() {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val config = AiProviderConfig(apiKey = "test-key")
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var store: NewsPrefsStore
    private val created = mutableListOf<NewsViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = NewsPrefsStore(
            PreferenceDataStoreFactory.create(
                scope = dataStoreScope,
                produceFile = { File(temporaryFolder.root, "news_prefs.preferences_pb") },
            ),
            json,
        )
    }

    @After
    fun tearDown() {
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
        dataStoreScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `详情真实调用失败带统一失败卡，重新打开清掉失败与 error`() = runBlocking {
        val body = "完整正文。"
        val sourceKey = aiDetailSourceKey(config, body)
        store.putAiDetail(
            "article-1",
            NewsAiDetailCacheEntry(
                sourceKey = sourceKey,
                text = "旧摘要",
                model = config.effectiveModel,
                at = 1_000L,
            ),
        )
        val vm = newViewModel(FakeAiService(failSummarize = true))
        awaitAiDetail(vm, "article-1", "旧摘要")

        vm.generateAiDetail(article("article-1", body), force = true)
        val failed = withTimeout(5_000) {
            vm.aiDetails.first { it["article-1"]?.failure != null }
        }.getValue("article-1")

        assertNotNull("真实调用失败必须有失败呈现", failed.failure)
        assertEquals(FailureKind.AI_SERVICE_ERROR, failed.failure!!.kind)
        assertEquals("AI 摘要生成失败", failed.failure!!.title)
        assertEquals(FailureAction.RETRY, failed.failure!!.action)
        assertNull("AI 摘要不显示数据截至", failed.failure!!.dataAsOf)
        assertTrue("不拿旧摘要生成时间冒充本次数据截至", !failed.failure!!.showDataAsOf)
        assertEquals("旧摘要保留", "旧摘要", failed.text)
        assertNotNull("旧 error 字段仍保留兼容", failed.error)

        // 命中旧缓存重新打开：失败只属于上一次请求，failure 与 error 一起清掉。
        vm.generateAiDetail(article("article-1", body))
        val cleared = withTimeout(5_000) {
            vm.aiDetails.first { entry ->
                entry["article-1"]?.failure == null && entry["article-1"]?.error == null
            }
        }.getValue("article-1")
        assertNull(cleared.failure)
        assertNull(cleared.error)
        assertEquals("旧摘要", cleared.text)
    }

    @Test
    fun `正文为空是操作指引而不是失败卡`() = runBlocking {
        val service = FakeAiService()
        val vm = newViewModel(service)

        vm.generateAiDetail(article("empty").copy(excerpt = ""))
        val entry = withTimeout(5_000) {
            vm.aiDetails.first { it["empty"]?.error != null }
        }.getValue("empty")

        assertNull("正文为空属于指引/空态，不应生成失败卡", entry.failure)
        assertTrue(entry.error.orEmpty().contains("正文为空"))
        assertEquals(0, service.summarizeCalls.get())
    }

    @Test
    fun `未配置 API Key 是操作指引而不是失败卡`() = runBlocking {
        val aiConfig = MutableStateFlow(AiProviderConfig())
        val service = FakeAiService()
        val vm = NewsViewModel(
            prefs = store,
            aiConfig = aiConfig,
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("1")) },
        ).also { created += it }

        vm.openAiOverview()
        val overview = withTimeout(5_000) {
            vm.aiOverview.first { it.error == AI_NOT_CONFIGURED }
        }

        assertNull("未配置只是指引，不该套失败卡", overview.failure)
        assertEquals(0, service.overviewCalls.get())
    }

    @Test
    fun `当前筛选下没有可速览资讯是空态而不是失败卡`() = runBlocking {
        val service = FakeAiService()
        val vm = newViewModel(service) { emptyList() }

        vm.openAiOverview()
        val overview = withTimeout(5_000) {
            vm.aiOverview.first { it.error != null }
        }

        assertEquals("当前筛选下还没有可速览的资讯", overview.error)
        assertNull("空态不该套失败卡", overview.failure)
        assertEquals(0, service.overviewCalls.get())
    }

    @Test
    fun `速览真实调用失败带统一失败卡并保留旧结果，重开清掉`() = runBlocking {
        val filterKey = overviewFilterKey(NewsFeedFilter())
        store.putAiOverview(
            NewsAiOverviewCache(
                text = "旧速览",
                model = "old-model",
                at = 1_700_000_000_000L,
                topIds = listOf("1"),
                feedIds = listOf("1"),
                filterKey = filterKey,
            ),
        )
        val vm = newViewModel(FakeAiService(failOverview = true)) { listOf(article("1")) }
        awaitAiOverview(vm, "旧速览")
        vm.openAiOverview()
        vm.generateAiOverview()

        val failed = withTimeout(5_000) {
            vm.aiOverview.first { it.failure != null }
        }
        assertNotNull(failed.failure)
        assertEquals(FailureKind.AI_SERVICE_ERROR, failed.failure!!.kind)
        assertEquals(FailureAction.RETRY, failed.failure!!.action)
        assertNull("不拿旧速览生成时间冒充数据截至", failed.failure!!.dataAsOf)
        assertTrue(!failed.failure!!.showDataAsOf)
        assertEquals("旧速览", failed.text)
        assertEquals("old-model", failed.model)
        assertEquals(filterKey, failed.filterKey)
        assertNotNull("旧 error 字段仍保留兼容", failed.error)

        vm.dismissAiOverview()
        vm.openAiOverview()
        val cleared = withTimeout(5_000) {
            vm.aiOverview.first { it.failure == null && it.error == null }
        }
        assertNull(cleared.failure)
        assertNull(cleared.error)
        assertEquals("旧速览", cleared.text)
    }

    private fun newViewModel(
        service: AiSummaryService,
        articles: () -> List<NewsArticle> = { emptyList() },
    ) = NewsViewModel(
        prefs = store,
        aiConfig = MutableStateFlow(config),
        aiClient = service,
        startFeed = false,
        articlesOverride = articles,
    ).also { created += it }

    private suspend fun awaitAiDetail(vm: NewsViewModel, id: String, text: String) {
        withTimeout(5_000) {
            vm.aiDetails.first { it[id]?.text == text }
        }
    }

    private suspend fun awaitAiOverview(vm: NewsViewModel, text: String) {
        withTimeout(5_000) {
            vm.aiOverview.first { it.text == text }
        }
    }

    private fun article(id: String, body: String = "") = NewsArticle(
        id = id,
        title = "标题 $id",
        url = "https://example.com/$id",
        publishedAt = "2026-12-01",
        section = NewsSection.NOTICE,
        excerpt = "摘要 $id",
        body = body,
    )

    private class FakeAiService(
        private val failSummarize: Boolean = false,
        private val failOverview: Boolean = false,
    ) : AiSummaryService {
        val summarizeCalls = AtomicInteger()
        val overviewCalls = AtomicInteger()

        override suspend fun summarize(
            config: AiProviderConfig,
            title: String,
            body: String,
            publisher: String,
            publishedAt: String,
        ): String {
            summarizeCalls.incrementAndGet()
            if (failSummarize) error("网络断开")
            return "摘要#${summarizeCalls.get()}"
        }

        override suspend fun overview(
            config: AiProviderConfig,
            articles: List<AiPrompts.OverviewItem>,
        ): String {
            overviewCalls.incrementAndGet()
            if (failOverview) error("速览网络断开")
            return "速览#${overviewCalls.get()}"
        }
    }
}
