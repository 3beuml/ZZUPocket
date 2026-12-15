package com.zzupocket.app.ui.news

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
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
import com.zzupocket.app.domain.news.NewsTopic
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
class NewsAiViewModelTest : com.zzupocket.app.ViewModelTestBase() {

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
        created.forEach { runCatching { it.viewModelScope.cancel() } }
        created.clear()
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
    fun `正文与导语都为空时不发请求`() = runBlocking {
        val service = FakeAiService()
        val vm = newViewModel(service)

        vm.generateAiDetail(article("empty").copy(excerpt = ""))

        withTimeout(5_000) {
            vm.aiDetails.first { it["empty"]?.error != null }
        }
        assertEquals(0, service.summarizeCalls.get())
        assertTrue(
            vm.aiDetails.value.getValue("empty").error.orEmpty().contains("正文为空"),
        )
    }

    @Test
    fun `正文加载中禁用 AI 提炼入口`() {
        assertFalse(canOpenAiDetail(loading = true, body = ""))
        assertTrue(canOpenAiDetail(loading = true, body = "完整正文"))
        assertTrue(canOpenAiDetail(loading = false, body = ""))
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
    fun `筛选变化后旧速览标记 stale 且不自动请求`() = runBlocking {
        val oldFilterKey = overviewFilterKey(
            NewsFeedFilter(topics = setOf(NewsTopic.COMPETITION)),
        )
        store.putAiOverview(
            NewsAiOverviewCache(
                text = "旧筛选的速览",
                model = config.effectiveModel,
                at = 1_700_000_000_000L,
                topIds = listOf("1"),
                feedIds = listOf("1"),
                filterKey = oldFilterKey,
            ),
        )
        val service = FakeAiService()
        val articles = listOf(article("1"))
        val vm = newViewModel(service) { articles }
        awaitAiOverview(vm, "旧筛选的速览")
        val currentKey = vm.aiOverviewFilterKey.value
        assertTrue(isOverviewFilterStale(vm.aiOverview.value, currentKey))

        // 旧正文仍展示；打开弹层不自动重新请求。
        vm.openAiOverview()
        assertEquals(0, service.overviewCalls.get())
        assertEquals("旧筛选的速览", vm.aiOverview.value.text)

        // 手动更新后写入当前签名，stale 归零。
        vm.generateAiOverview()
        awaitAiOverview(vm, "速览#1")
        assertEquals(currentKey, vm.aiOverview.value.filterKey)
        assertFalse(isOverviewFilterStale(vm.aiOverview.value, currentKey))
    }

    @Test
    fun `旧版本缓存没有筛选签名时不误报筛选变化`() {
        val currentKey = overviewFilterKey(NewsFeedFilter())
        val legacy = NewsAiOverviewUi(text = "旧版本速览", at = 1_000L, filterKey = "")

        assertFalse(isOverviewFilterStale(legacy, currentKey))

        val tracked = legacy.copy(
            filterKey = overviewFilterKey(NewsFeedFilter(topics = setOf(NewsTopic.COMPETITION))),
        )
        assertTrue(isOverviewFilterStale(tracked, currentKey))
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

    @Test
    fun `冷启动详情缓存未读完时不发请求`() = runBlocking {
        val gate = GatedDataStore()
        val gatedStore = NewsPrefsStore(gate, json)
        val body = "完整的正文。"
        gatedStore.putAiDetail(
            "article-1",
            NewsAiDetailCacheEntry(
                sourceKey = aiDetailSourceKey(config, body),
                text = "磁盘里的摘要",
                model = config.effectiveModel,
                at = 1_000L,
            ),
        )
        val service = FakeAiService()
        val vm = NewsViewModel(
            prefs = gatedStore,
            aiConfig = MutableStateFlow(config),
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("article-1", body)) },
        )

        vm.generateAiDetail(article("article-1", body))
        // 缓存还没读完，先不请求。
        assertEquals(0, service.summarizeCalls.get())

        gate.release()
        awaitAiDetail(vm, "article-1", "磁盘里的摘要")
        assertEquals(0, service.summarizeCalls.get())
    }

    @Test
    fun `冷启动手动更新速览等缓存读完再请求`() = runBlocking {
        val gate = GatedDataStore()
        val gatedStore = NewsPrefsStore(gate, json)
        gatedStore.putAiOverview(
            NewsAiOverviewCache(
                text = "磁盘里的速览",
                model = config.effectiveModel,
                at = 1_700_000_000_000L,
                feedIds = listOf("1"),
                filterKey = overviewFilterKey(NewsFeedFilter()),
            ),
        )
        val service = FakeAiService()
        val vm = NewsViewModel(
            prefs = gatedStore,
            aiConfig = MutableStateFlow(config),
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("1")) },
        )

        vm.openAiOverview()
        vm.generateAiOverview()
        assertEquals(0, service.overviewCalls.get())

        gate.release()
        awaitAiOverview(vm, "速览#1")
        assertEquals(1, service.overviewCalls.get())
    }

    @Test
    fun `旧速览生成中关闭再打开仍保持旧快照与 stale`() = runBlocking {
        val oldFilterKey = overviewFilterKey(
            NewsFeedFilter(topics = setOf(NewsTopic.COMPETITION)),
        )
        store.putAiOverview(
            NewsAiOverviewCache(
                text = "旧速览",
                model = "old-model",
                at = 1_700_000_000_000L,
                topIds = listOf("1"),
                feedIds = listOf("1"),
                filterKey = oldFilterKey,
            ),
        )
        val service = GatedOverviewService()
        val vm = newViewModel(service) { listOf(article("1")) }
        awaitAiOverview(vm, "旧速览")
        val currentKey = vm.aiOverviewFilterKey.value

        vm.openAiOverview()
        vm.generateAiOverview()
        withTimeout(5_000) { service.started.await() }

        // 请求开始只进入 loading，旧 text/model/filterKey 不能被新请求覆盖。
        val loading = vm.aiOverview.value
        assertTrue(loading.loading)
        assertEquals("旧速览", loading.text)
        assertEquals("old-model", loading.model)
        assertEquals(oldFilterKey, loading.filterKey)

        vm.dismissAiOverview()
        service.release.complete(Unit)

        val closed = vm.aiOverview.value
        assertFalse(closed.loading)
        assertEquals("旧速览", closed.text)
        assertEquals("old-model", closed.model)
        assertEquals(oldFilterKey, closed.filterKey)

        vm.openAiOverview()
        assertTrue(isOverviewFilterStale(vm.aiOverview.value, currentKey))
        assertEquals(1, service.overviewCalls.get())
    }

    @Test
    fun `等待缓存时关闭速览不会再发请求`() = runBlocking {
        val gate = GatedDataStore()
        val gatedStore = NewsPrefsStore(gate, json)
        val service = FakeAiService()
        val vm = NewsViewModel(
            prefs = gatedStore,
            aiConfig = MutableStateFlow(config),
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("1")) },
        )

        vm.openAiOverview()
        vm.generateAiOverview()
        vm.dismissAiOverview()

        gate.release()
        withTimeout(5_000) { vm.aiCacheReady.await() }

        assertFalse(vm.aiOverviewOpen.value)
        assertEquals(0, service.overviewCalls.get())
    }

    @Test
    fun `速览失败保留旧结果 重开清掉一次性错误`() = runBlocking {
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
        val service = FakeAiService(failOverview = true)
        val vm = newViewModel(service) { listOf(article("1")) }
        awaitAiOverview(vm, "旧速览")
        vm.openAiOverview()

        vm.generateAiOverview()
        withTimeout(5_000) {
            vm.aiOverview.first { it.error != null }
        }
        val failed = vm.aiOverview.value
        assertEquals("旧速览", failed.text)
        assertEquals("old-model", failed.model)
        assertEquals(filterKey, failed.filterKey)
        assertEquals(1, service.overviewCalls.get())

        // 关闭再打开展示旧缓存：一次性错误清掉，且不再请求。
        vm.dismissAiOverview()
        vm.openAiOverview()
        withTimeout(5_000) {
            vm.aiOverview.first { it.error == null }
        }
        assertEquals("旧速览", vm.aiOverview.value.text)
        assertEquals(1, service.overviewCalls.get())
    }

    @Test
    fun `详情失败保留旧摘要模型来源 重新打开清掉错误`() = runBlocking {
        val body = "完整正文。"
        val sourceKey = aiDetailSourceKey(config, body)
        store.putAiDetail(
            "article-1",
            NewsAiDetailCacheEntry(
                sourceKey = sourceKey,
                text = "旧摘要",
                model = "old-model",
                at = 1_000L,
            ),
        )
        val service = FakeAiService(failSummarize = true)
        val vm = newViewModel(service)
        awaitAiDetail(vm, "article-1", "旧摘要")

        vm.generateAiDetail(article("article-1", body), force = true)

        withTimeout(5_000) {
            vm.aiDetails.first { it["article-1"]?.error != null }
        }
        val failed = vm.aiDetails.value.getValue("article-1")
        assertEquals("旧摘要", failed.text)
        assertEquals("old-model", failed.model)
        assertEquals(sourceKey, failed.sourceKey)
        assertEquals(1_000L, failed.at)
        assertEquals(1, service.summarizeCalls.get())

        // 重新打开命中缓存：错误只属于上一次失败，不能永久粘住。
        vm.generateAiDetail(article("article-1", body))
        withTimeout(5_000) {
            vm.aiDetails.first { entry ->
                entry["article-1"]?.error == null && entry["article-1"]?.loading == false
            }
        }
        assertEquals("旧摘要", vm.aiDetails.value.getValue("article-1").text)
        assertEquals(1, service.summarizeCalls.get())
    }

    @Test
    fun `换模型生成失败时旧摘要不会被标成新模型`() = runBlocking {
        val body = "完整正文。"
        val oldConfig = config.copy(model = "old-model")
        val oldSourceKey = aiDetailSourceKey(oldConfig, body)
        store.putAiDetail(
            "article-1",
            NewsAiDetailCacheEntry(
                sourceKey = oldSourceKey,
                text = "旧模型摘要",
                model = "old-model",
                at = 1_000L,
            ),
        )
        val service = FakeAiService(failSummarize = true)
        val vm = NewsViewModel(
            prefs = store,
            aiConfig = MutableStateFlow(config.copy(model = "new-model")),
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("article-1", body)) },
        )
        awaitAiDetail(vm, "article-1", "旧模型摘要")

        vm.generateAiDetail(article("article-1", body), force = true)

        withTimeout(5_000) {
            vm.aiDetails.first { it["article-1"]?.error != null }
        }
        val failed = vm.aiDetails.value.getValue("article-1")
        assertEquals("旧模型摘要", failed.text)
        assertEquals("old-model", failed.model)
        assertEquals(oldSourceKey, failed.sourceKey)
    }

    @Test
    fun `配置成功后清掉速览的未配置提示`() = runBlocking {
        val aiConfig = MutableStateFlow(AiProviderConfig())
        val service = FakeAiService()
        val vm = NewsViewModel(
            prefs = store,
            aiConfig = aiConfig,
            aiClient = service,
            startFeed = false,
            articlesOverride = { listOf(article("1")) },
        )

        vm.openAiOverview()
        withTimeout(5_000) {
            vm.aiOverview.first { it.error == AI_NOT_CONFIGURED }
        }
        assertEquals(0, service.overviewCalls.get())

        aiConfig.value = config
        withTimeout(5_000) {
            vm.aiOverview.first { it.error == null }
        }
        assertEquals(0, service.overviewCalls.get())
    }

    /**
     * 所有创建的 VM（tearDown 统一 cancel）。
     *
     * 基类 ViewModelTestBase 只吸收「别人留下的异常」；本类用 runBlocking 而不是 runTest，
     * 但 NewsViewModel 内部的 stateIn 协程仍挂在 viewModelScope 上，不清就会活到下一个测试类。
     */
    private val created = mutableListOf<NewsViewModel>()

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
            if (failSummarize) throw IllegalStateException("网络断开")
            return "摘要#${summarizeCalls.get()}"
        }

        override suspend fun overview(
            config: AiProviderConfig,
            articles: List<AiPrompts.OverviewItem>,
        ): String {
            overviewCalls.incrementAndGet()
            if (failOverview) throw IllegalStateException("速览网络断开")
            return "速览#${overviewCalls.get()}"
        }
    }

    /** 把速览请求卡在生成中，用来验证关闭弹层时的中间状态。 */
    private class GatedOverviewService : AiSummaryService {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val overviewCalls = AtomicInteger()

        override suspend fun summarize(
            config: AiProviderConfig,
            title: String,
            body: String,
            publisher: String,
            publishedAt: String,
        ): String = "摘要"

        override suspend fun overview(
            config: AiProviderConfig,
            articles: List<AiPrompts.OverviewItem>,
        ): String {
            overviewCalls.incrementAndGet()
            started.complete(Unit)
            release.await()
            return "新速览"
        }
    }
}
