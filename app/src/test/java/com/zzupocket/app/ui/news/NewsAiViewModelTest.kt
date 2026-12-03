package com.zzupocket.app.ui.news

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.zzupocket.app.data.ai.AiPrompts
import com.zzupocket.app.data.ai.AiProviderConfig
import com.zzupocket.app.data.ai.AiSummaryService
import com.zzupocket.app.data.news.NewsAiDetailCacheEntry
import com.zzupocket.app.data.news.NewsAiOverviewCache
import com.zzupocket.app.data.news.aiDetailSourceKey
import com.zzupocket.app.data.prefs.NewsPrefsStore
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsSection
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 详情摘要与速览的缓存行为：命中不请求、force 才请求、关闭速览保留结果、
 * 重新打开不重复请求、新增条数按 feedIds 计算。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NewsAiViewModelTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var store: NewsPrefsStore

    private val config = AiProviderConfig(apiKey = "test-key")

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
        dataStoreScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `详情缓存命中不发请求 force 才请求`() = runBlocking {
        val body = "这是一篇完整的正文。"
        store.putAiDetail(
            "article-1",
            NewsAiDetailCacheEntry(
                sourceKey = aiDetailSourceKey(config, body),
                text = "缓存里的摘要",
                model = config.effectiveModel,
                at = 1_000L,
            ),
        )
        val service = FakeAiService()
        val vm = newViewModel(service)

        awaitAiDetail(vm, "article-1", "缓存里的摘要")

        vm.generateAiDetail(article("article-1", body))
        assertEquals(0, service.summarizeCalls.get())

        vm.generateAiDetail(article("article-1", body), force = true)
        awaitAiDetail(vm, "article-1", "摘要#1")
        assertEquals(1, service.summarizeCalls.get())
    }

    @Test
    fun `正文变化后旧缓存不再命中`() = runBlocking {
        val oldBody = "旧正文。"
        store.putAiDetail(
            "article-1",
            NewsAiDetailCacheEntry(
                sourceKey = aiDetailSourceKey(config, oldBody),
                text = "旧摘要",
                model = config.effectiveModel,
                at = 1_000L,
            ),
        )
        val service = FakeAiService()
        val vm = newViewModel(service)
        awaitAiDetail(vm, "article-1", "旧摘要")

        vm.generateAiDetail(article("article-1", "新正文。"))

        awaitAiDetail(vm, "article-1", "摘要#1")
        assertEquals(1, service.summarizeCalls.get())
    }

    @Test
    fun `速览关闭保留结果重开不请求并计算新增条数`() = runBlocking {
        val at = System.currentTimeMillis() - 5 * 60_000L
        store.putAiOverview(
            NewsAiOverviewCache(
                text = "缓存的速览",
                model = config.effectiveModel,
                at = at,
                topIds = listOf("1", "2"),
                feedIds = listOf("1", "2"),
            ),
        )
        val service = FakeAiService()
        val articles = listOf(article("1"), article("2"), article("3"))
        val vm = newViewModel(service) { articles }
        awaitAiOverview(vm, "缓存的速览")

        vm.openAiOverview()
        assertTrue(vm.aiOverviewOpen.value)
        assertEquals(0, service.overviewCalls.get())

        vm.dismissAiOverview()
        assertFalse(vm.aiOverviewOpen.value)
        assertEquals("缓存的速览", vm.aiOverview.value.text)

        vm.openAiOverview()
        assertEquals(0, service.overviewCalls.get())
        assertEquals(1, vm.overviewUpdateCount(articles))

        vm.generateAiOverview()
        awaitAiOverview(vm, "速览#1")
        assertEquals(1, service.overviewCalls.get())
        assertEquals(0, vm.overviewUpdateCount(articles))
        assertEquals(listOf("1", "2", "3"), vm.aiOverview.value.feedIds)
        assertEquals(listOf("1", "2", "3"), vm.aiOverview.value.topIds)
    }

    @Test
    fun `速览换了模型仍先显示旧缓存且不请求`() = runBlocking {
        store.putAiOverview(
            NewsAiOverviewCache(
                text = "旧模型的速览",
                model = "old-model",
                at = 1_700_000_000_000L,
                topIds = listOf("1"),
                feedIds = listOf("1"),
            ),
        )
        val service = FakeAiService()
        val vm = NewsViewModel(
            prefs = store,
            aiConfig = MutableStateFlow(config.copy(model = "new-model")),
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("1")) },
        )
        awaitAiOverview(vm, "旧模型的速览")

        vm.openAiOverview()

        assertEquals("旧模型的速览", vm.aiOverview.value.text)
        assertEquals("old-model", vm.aiOverview.value.model)
        assertEquals(0, service.overviewCalls.get())
    }

    @Test
    fun `打开速览期间列表从 A 变成 A+B 时用最新列表生成`() = runBlocking {
        val gate = GatedDataStore()
        val gatedStore = NewsPrefsStore(gate, json)
        val service = FakeAiService()
        var current = listOf(article("1"), article("2"))
        val vm = NewsViewModel(
            prefs = gatedStore,
            aiConfig = MutableStateFlow(config),
            aiClient = service,
            startFeed = false,
            articlesOverride = { current },
        )

        // 缓存还没读完时打开速览，随后列表刷新出 B。
        vm.openAiOverview()
        current = current + listOf(article("3"), article("4"))
        gate.release()

        awaitAiOverview(vm, "速览#1")
        assertEquals(listOf("1", "2", "3", "4"), vm.aiOverview.value.feedIds)
        assertEquals(listOf("1", "2", "3", "4"), vm.aiOverview.value.topIds)
        assertEquals(0, vm.overviewUpdateCount(current))
    }

    @Test
    fun `没有缓存的速览打开时生成一次`() = runBlocking {
        val service = FakeAiService()
        val articles = listOf(article("1"), article("2"))
        val vm = newViewModel(service) { articles }

        vm.openAiOverview()
        awaitAiOverview(vm, "速览#1")
        assertEquals(1, service.overviewCalls.get())

        // 已生成后关闭再开，直接用结果，不再请求。
        vm.dismissAiOverview()
        vm.openAiOverview()
        assertEquals(1, service.overviewCalls.get())
    }

    private fun newViewModel(
        service: FakeAiService,
        articles: () -> List<NewsArticle> = { emptyList() },
    ) = NewsViewModel(
        prefs = store,
        aiConfig = MutableStateFlow(config),
        aiClient = service,
        startFeed = false,
        articlesOverride = articles,
    )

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

    /** 门控版 DataStore：缓存读取要等测试放行，用来模拟「打开速览时列表已刷新」。 */
    private class GatedDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val gate = CompletableDeferred<Unit>()

        override val data: Flow<Preferences> = flow {
            gate.await()
            emitAll(state)
        }

        fun release() {
            gate.complete(Unit)
        }

        override suspend fun updateData(
            transform: suspend (Preferences) -> Preferences,
        ): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    private class FakeAiService : AiSummaryService {
        val summarizeCalls = AtomicInteger()
        val overviewCalls = AtomicInteger()

        override suspend fun summarize(
            config: AiProviderConfig,
            title: String,
            body: String,
            publisher: String,
            publishedAt: String,
        ): String = "摘要#${summarizeCalls.incrementAndGet()}"

        override suspend fun overview(
            config: AiProviderConfig,
            articles: List<AiPrompts.OverviewItem>,
        ): String = "速览#${overviewCalls.incrementAndGet()}"
    }
}
