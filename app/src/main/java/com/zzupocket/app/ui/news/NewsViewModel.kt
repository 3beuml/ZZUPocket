package com.zzupocket.app.ui.news

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zzupocket.app.AppGraph
import com.zzupocket.app.core.FailurePresentation
import com.zzupocket.app.data.ai.AiException
import com.zzupocket.app.data.ai.AiPrompts
import com.zzupocket.app.data.ai.AiProviderConfig
import com.zzupocket.app.data.ai.AiSummaryClient
import com.zzupocket.app.data.ai.AiSummaryService
import com.zzupocket.app.data.news.NewsAiDetailCacheEntry
import com.zzupocket.app.data.news.NewsAiOverviewCache
import com.zzupocket.app.data.news.NewsRefreshMode
import com.zzupocket.app.data.news.NewsRepository
import com.zzupocket.app.data.news.NewsRequestPriority
import com.zzupocket.app.data.news.aiDetailSourceKey
import com.zzupocket.app.data.news.overviewFilterKey
import com.zzupocket.app.data.news.overviewNewCount
import com.zzupocket.app.data.news.trimFeedIds
import com.zzupocket.app.data.prefs.NewsPrefsStore
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsCategory
import com.zzupocket.app.domain.news.NewsClassifier
import com.zzupocket.app.domain.news.NewsDigestExtractor
import com.zzupocket.app.domain.news.NewsFeedFilter
import com.zzupocket.app.domain.news.NewsFeedPolicy
import com.zzupocket.app.domain.news.NewsRefreshFailure
import com.zzupocket.app.domain.news.NewsSortMode
import com.zzupocket.app.domain.news.NewsTopic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NewsAiDetailUi(
    val text: String? = null,
    val loading: Boolean = false,
    /** 兼容旧口径：真实调用失败时仍是原始 message；未配置/正文为空等指引也放这里 */
    val error: String? = null,
    /** 真实调用失败的统一呈现；配置指引 / 空态 / 正文为空时为 null（不是失败卡） */
    val failure: FailurePresentation? = null,
    val model: String = "",
    /** 地址 + 模型 + 正文指纹；任一变化都不能复用旧摘要 */
    val sourceKey: String = "",
    /** 生成时间；0 = 没有缓存 */
    val at: Long = 0,
)

data class NewsAiOverviewUi(
    val text: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** 真实调用失败的统一呈现；未配置 / 当前筛选无可速览资讯时为 null（不是失败卡） */
    val failure: FailurePresentation? = null,
    val model: String = "",
    /** 生成时间；0 = 没有缓存 */
    val at: Long = 0,
    /** 喂给模型的前 5 条 id */
    val topIds: List<String> = emptyList(),
    /** 生成时当前筛选列表的全部 id（最多 300） */
    val feedIds: List<String> = emptyList(),
    /** 生成时的筛选/排序签名；空串 = 旧版本缓存 */
    val filterKey: String = "",
)

internal const val AI_NOT_CONFIGURED = "请先在「更多 → AI 提供商」配置 API Key"

/** 预取只补列表里没有摘要的最近几条，且数量有限；用户点开详情时整批取消。 */
internal fun prefetchTargets(articles: List<NewsArticle>, limit: Int): List<NewsArticle> =
    articles.sortedByDescending { it.publishedAt }
        .filter { it.excerpt.isBlank() }
        .take(limit)

/** 把公开网页、兴趣偏好与本地规则接成页面状态；正文按需加载并回到列表缓存。 */
class NewsViewModel(
    private val prefs: NewsPrefsStore = AppGraph.newsPrefsStore,
    private val aiConfig: StateFlow<AiProviderConfig> = AppGraph.aiProviderStore.config,
    private val aiClient: AiSummaryService = AiSummaryClient(),
    /** 单元测试注入空实现；默认走 AppGraph 的资讯仓。 */
    private val repositoryFactory: (() -> NewsRepository)? = null,
    /** 单元测试可以关掉整页数据启动，只测 AI 缓存状态。 */
    private val startFeed: Boolean = true,
    /**
     * 生成速览时读取「当前」筛选列表。
     *
     * 不能在点击时就把列表传进来：等缓存读完再生成时列表可能已经刷新，
     * 用旧快照会让 feedIds 落后，刚生成就出现「还有几十条更新」。
     */
    private val articlesOverride: (() -> List<NewsArticle>)? = null,
) : ViewModel() {
    private fun currentArticles(): List<NewsArticle> =
        articlesOverride?.invoke() ?: state.value.articles

    private val repository: NewsRepository by lazy {
        repositoryFactory?.invoke() ?: AppGraph.newsRepository
    }
    private val filterOverride = MutableStateFlow<NewsFeedFilter?>(null)

    /** 后台预取任务；用户点开任一详情时取消，避免正文排队。 */
    private var prefetchJob: Job? = null

    /** AI 速览请求；关闭弹层或重新生成时取消，避免完成后把弹层重新打开。 */
    private var aiOverviewJob: Job? = null

    /**
     * 两份缓存都从 DataStore 读完前，先不要判断「有没有缓存」。
     * 测试可见，用来在门控 DataStore 下等待缓存真正读完。
     */
    internal val aiCacheReady = CompletableDeferred<Unit>()
    private var detailCacheLoaded = false
    private var overviewCacheLoaded = false

    private val _aiDetails = MutableStateFlow<Map<String, NewsAiDetailUi>>(emptyMap())
    val aiDetails: StateFlow<Map<String, NewsAiDetailUi>> = _aiDetails.asStateFlow()

    private val _aiOverview = MutableStateFlow(NewsAiOverviewUi())
    val aiOverview: StateFlow<NewsAiOverviewUi> = _aiOverview.asStateFlow()

    /** 弹层开关与结果分开：关闭只收起弹层，不清已生成的速览。 */
    private val _aiOverviewOpen = MutableStateFlow(false)
    val aiOverviewOpen: StateFlow<Boolean> = _aiOverviewOpen.asStateFlow()

    val aiConfigured = aiConfig
        .map { it.configured }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            aiConfig.value.configured,
        )

    private val base: Flow<BaseState> by lazy {
        combine(
            repository.articles,
            repository.refreshing,
            repository.lastError,
            repository.lastUpdated,
            repository.lastFailure,
        ) { articles, refreshing, error, updated, failure ->
            BaseState(articles, refreshing, error, updated, failure)
        }
    }

    private val filter = combine(prefs.filter, filterOverride) { saved, local -> local ?: saved }

    /**
     * 速览生成与 UI 共用的筛选签名。
     *
     * 统一从 [filter] 派生，避免生成用一份快照、UI 用 `state.filter` 另一份快照，
     * 刚生成完就因两路 Flow 的短暂时差显示“筛选已变化”。
     */
    val aiOverviewFilterKey: StateFlow<String> = filter
        .map { overviewFilterKey(it) }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            overviewFilterKey(NewsFeedFilter()),
        )

    val state: StateFlow<NewsUiState> by lazy {
        combine(
            base,
            filter,
            repository.cacheState,
        ) { base, filter, cache ->
            NewsUiState(
                articles = NewsFeedPolicy.build(base.articles, filter),
                refreshing = base.refreshing,
                error = base.error,
                failure = base.failure?.let { failure ->
                    newsFailureUi(
                        failure = failure,
                        hasCache = base.articles.isNotEmpty(),
                        dataAsOf = base.updated,
                        isOnline = AppGraph.isOnline(),
                    )
                },
                lastUpdated = base.updated,
                filter = filter,
                pendingCount = cache.pendingCount,
                usingCache = cache.usingCache,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            NewsUiState(refreshing = true),
        )
    }

    init {
        observeAiCaches()
        observeAiConfiguration()
        if (startFeed) {
            viewModelScope.launch {
                // 先出缓存，再后台拉最新；首次安装没有缓存时就是正常的 loading。
                repository.loadCached()
                repository.refresh(NewsRefreshMode.AUTO)
                schedulePrefetch()
            }
        }
    }

    /** 启动时把落盘的 AI 摘要/速览读进内存；之后每次写回也会合并进来。 */
    private fun observeAiCaches() {
        viewModelScope.launch {
            prefs.aiDetailCache.collect { cache ->
                _aiDetails.update { current ->
                    val next = current.toMutableMap()
                    cache.forEach { (id, entry) ->
                        val existing = next[id]
                    if (existing == null ||
                        (existing.text == null && existing.error == null && !existing.loading)
                    ) {
                            next[id] = NewsAiDetailUi(
                                text = entry.text,
                                model = entry.model,
                                sourceKey = entry.sourceKey,
                                at = entry.at,
                            )
                        }
                    }
                    next
                }
                markCacheLoaded(detail = true)
            }
        }
        viewModelScope.launch {
            prefs.aiOverviewCache.collect { cache ->
                if (cache != null) {
                    _aiOverview.update { current ->
                        if (current.loading || current.text != null) {
                            current
                        } else {
                            current.copy(
                                text = cache.text,
                                model = cache.model,
                                at = cache.at,
                                topIds = cache.topIds,
                                feedIds = cache.feedIds,
                                filterKey = cache.filterKey,
                            )
                        }
                    }
                }
                markCacheLoaded(detail = false)
            }
        }
    }

    private fun markCacheLoaded(detail: Boolean) {
        if (detail) detailCacheLoaded = true else overviewCacheLoaded = true
        if (detailCacheLoaded && overviewCacheLoaded) aiCacheReady.complete(Unit)
    }

    /**
     * 用户从「未配置」去设置页配置成功后返回：旧速览正文继续保留，
     * 但一次性的「未配置」错误要清掉，否则会一直贴在已配置的弹层上。
     */
    private fun observeAiConfiguration() {
        viewModelScope.launch {
            aiConfig.collect { config ->
                if (config.configured) {
                                _aiOverview.update { current ->
                                    if (current.error == AI_NOT_CONFIGURED) {
                                        current.copy(error = null, failure = null)
                                    } else {
                                        current
                                    }
                    }
                }
            }
        }
    }

    fun toggleTopic(topic: NewsTopic) {
        val current = filterOverride.value ?: state.value.filter
        filterOverride.value = current.toggleTopic(topic)
        viewModelScope.launch {
            prefs.updateFilter { saved -> saved.toggleTopic(topic) }
            filterOverride.value = null
        }
    }

    fun setOnlyFollowed(onlyFollowed: Boolean) {
        val current = filterOverride.value ?: state.value.filter
        filterOverride.value = current.copy(onlyFollowed = onlyFollowed)
        viewModelScope.launch {
            prefs.updateFilter { it.copy(onlyFollowed = onlyFollowed) }
            filterOverride.value = null
        }
    }

    fun setSortMode(sortMode: NewsSortMode) {
        val current = filterOverride.value ?: state.value.filter
        filterOverride.value = current.withSortMode(sortMode)
        viewModelScope.launch {
            prefs.updateFilter { it.withSortMode(sortMode) }
            filterOverride.value = null
        }
    }

    fun refresh() {
        if (repository.refreshing.value) return
        viewModelScope.launch {
            // 用户主动刷新：直接应用，不弹「有新新闻」。
            repository.refresh(NewsRefreshMode.MANUAL)
            schedulePrefetch()
        }
    }

    /** 用户点「有新新闻」：应用后台已经拉好的列表。 */
    fun applyPendingNews() {
        viewModelScope.launch {
            repository.applyPending()
            schedulePrefetch()
        }
    }

    fun resetFilters() {
        filterOverride.value = NewsFeedFilter()
        viewModelScope.launch {
            prefs.setFilter(NewsFeedFilter())
            filterOverride.value = null
        }
    }

    fun clearFilters() {
        val current = filterOverride.value ?: state.value.filter
        filterOverride.value = current.copy(topics = emptySet(), onlyFollowed = false)
        viewModelScope.launch {
            prefs.setFilter(NewsFeedFilter(topics = emptySet()))
            filterOverride.value = null
        }
    }

    /**
     * 用户点开详情：先取消后台预取，再走用户通道。
     *
     * 预取是串行且受 1 秒限速的；不取消的话，点开一篇要排在剩余预取后面。
     */
    suspend fun detail(article: NewsArticle): NewsArticle {
        prefetchJob?.cancel()
        prefetchJob = null
        return enrich(article, NewsRequestPriority.USER)
    }

    /**
     * 用户点「AI 提炼」才调用；同一文章 + 模型 + 正文已有缓存时直接复用。
     *
     * 先等两份磁盘缓存读完再判断，避免冷启动时磁盘里已有摘要却先发一次请求。
     * [force] = true 时忽略缓存重新生成（弹层里的「重新生成」）。
     */
    fun generateAiDetail(article: NewsArticle, force: Boolean = false) {
        viewModelScope.launch {
            aiCacheReady.await()
            generateAiDetailNow(article, force)
        }
    }

    private fun generateAiDetailNow(article: NewsArticle, force: Boolean = false) {
        val config = aiConfig.value
        val body = article.body.ifBlank { article.excerpt }
        val sourceKey = aiDetailSourceKey(config, body)
        val cached = _aiDetails.value[article.id]
        if (!force && cached?.text != null && cached.sourceKey == sourceKey) {
            // 一次失败留下的 error 不应永久粘在缓存摘要上；重新打开命中缓存时清掉。
            if (cached.error != null) {
                _aiDetails.update { current ->
                    val entry = current[article.id] ?: return@update current
                            if (entry.text != null && entry.sourceKey == sourceKey && entry.error != null) {
                                current + (article.id to entry.copy(error = null, failure = null))
                            } else {
                        current
                    }
                }
            }
            return
        }
        if (cached?.loading == true) return

        if (!config.configured) {
            _aiDetails.update {
                it + (article.id to NewsAiDetailUi(
                    error = AI_NOT_CONFIGURED,
                    sourceKey = sourceKey,
                    at = cached?.at ?: 0,
                    text = cached?.text,
                ))
            }
            return
        }
        if (body.isBlank()) {
            _aiDetails.update {
                it + (article.id to NewsAiDetailUi(
                    error = "正文为空，暂时无法生成摘要，可打开官网原文",
                    sourceKey = sourceKey,
                    at = cached?.at ?: 0,
                    text = cached?.text,
                ))
            }
            return
        }

        _aiDetails.update {
            it + (article.id to NewsAiDetailUi(
                text = cached?.text,
                loading = true,
                model = config.effectiveModel,
                sourceKey = sourceKey,
                at = cached?.at ?: 0,
            ))
        }
        viewModelScope.launch {
            try {
                val text = aiClient.summarize(
                    config = config,
                    title = article.title,
                    body = body,
                    publisher = article.publisher,
                    publishedAt = article.publishedAt,
                )
                val at = System.currentTimeMillis()
                _aiDetails.update {
                    it + (article.id to NewsAiDetailUi(
                        text = text,
                        model = config.effectiveModel,
                        sourceKey = sourceKey,
                        at = at,
                    ))
                }
                prefs.putAiDetail(
                    article.id,
                    NewsAiDetailCacheEntry(
                        sourceKey = sourceKey,
                        text = text,
                        model = config.effectiveModel,
                        at = at,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiDetails.update {
                    // 失败时保留旧摘要，但 model/sourceKey/at 也必须保留旧值；
                    // 否则旧正文会被标成新模型，或被误认为新正文的缓存命中。
                    val keepsPrevious = cached?.text != null
                    it + (article.id to NewsAiDetailUi(
                        text = cached?.text,
                        error = e.message ?: "AI 摘要生成失败",
                        failure = aiFailureFor(e),
                        model = if (keepsPrevious) cached.model else config.effectiveModel,
                        sourceKey = if (keepsPrevious) cached.sourceKey else sourceKey,
                        at = cached?.at ?: 0,
                    ))
                }
            }
        }
    }

    /**
     * 打开速览弹层。
     *
     * 有缓存只展示、不发请求；没缓存才生成。缓存还没从 DataStore 读完时先等一会儿，
     * 避免冷启动把「有缓存」误判成「没缓存」而多打一次 AI 请求。
     */
    fun openAiOverview() {
        _aiOverviewOpen.value = true
        val current = _aiOverview.value
        if (current.text != null) {
            // 上次失败留下的 error 只属于那一次请求；重开展示旧缓存时清掉。
            if (current.error != null) {
                _aiOverview.update { it.copy(error = null, failure = null) }
            }
            return
        }
        if (current.loading) return
        viewModelScope.launch {
            aiCacheReady.await()
            if (_aiOverviewOpen.value &&
                _aiOverview.value.text == null &&
                !_aiOverview.value.loading
            ) {
                // 缓存读完时再取列表：这期间列表可能已经刷新过。
                startOverviewGeneration(currentArticles())
            }
        }
    }

    /**
     * 弹层底部「更新速览 / 重新生成」：无论有没有缓存都重新请求。
     *
     * 等待磁盘缓存读完的阶段也是一个可取消 Job：用户关掉弹层时不能
     * 等缓存读完又偷偷发出请求。
     */
    fun generateAiOverview() {
        aiOverviewJob?.cancel()
        // LAZY 保证先挂上 aiOverviewJob 再开始执行；否则缓存已就绪时
        // startOverviewGeneration 可能先完成，把 Job 引用覆盖回等待 Job。
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            aiCacheReady.await()
            if (!_aiOverviewOpen.value) return@launch
            // 请求 Job 由 startOverviewGeneration 重新挂；先清掉自己，
            // 避免它在开头 cancel 掉正在执行的当前协程。
            aiOverviewJob = null
            startOverviewGeneration(currentArticles())
        }
        aiOverviewJob = job
        job.start()
    }

    /** 关闭弹层：可取消进行中的请求，但保留已经生成/缓存的速览。 */
    fun dismissAiOverview() {
        _aiOverviewOpen.value = false
        aiOverviewJob?.cancel()
        aiOverviewJob = null
        _aiOverview.update { it.copy(loading = false) }
    }

    /** 当前筛选列表相对速览缓存新增的条数；没有缓存时返回 0。 */
    fun overviewUpdateCount(articles: List<NewsArticle>): Int {
        val overview = _aiOverview.value
        if (overview.text == null) return 0
        return overviewNewCount(overview.feedIds, articles)
    }

    private fun startOverviewGeneration(articles: List<NewsArticle>) {
        if (_aiOverview.value.loading) return
        val config = aiConfig.value
        val targets = articles.take(5)
        if (!config.configured) {
            showOverviewGuidance(AI_NOT_CONFIGURED)
            return
        }
        if (targets.isEmpty()) {
            showOverviewGuidance("当前筛选下还没有可速览的资讯")
            return
        }
        val items = overviewItems(targets)
        // 生成时整份筛选列表的 id，最多 300 条；列表已按时间倒序，保留最新。
        val feedIds = trimFeedIds(articles.map { it.id })
        val topIds = targets.map { it.id }
        val filterKey = aiOverviewFilterKey.value

        // 请求开始只进入 loading；旧的 text/model/filterKey/at/feedIds/topIds
        // 全部原样保留。成功才一次性写入新快照，失败/取消自然回到旧快照。
        _aiOverview.update { it.copy(loading = true, error = null, failure = null) }
        aiOverviewJob?.cancel()
        aiOverviewJob = viewModelScope.launch {
            try {
                val text = aiClient.overview(config, items)
                val at = System.currentTimeMillis()
                _aiOverview.value = NewsAiOverviewUi(
                    text = text,
                    model = config.effectiveModel,
                    at = at,
                    topIds = topIds,
                    feedIds = feedIds,
                    filterKey = filterKey,
                )
                prefs.putAiOverview(
                    NewsAiOverviewCache(
                        text = text,
                        model = config.effectiveModel,
                        at = at,
                        topIds = topIds,
                        feedIds = feedIds,
                        filterKey = filterKey,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _aiOverview.update {
                    // loading 开始时没有覆盖旧快照，这里只落 error；
                    // 旧 text/model/filterKey/at/feedIds/topIds 保持原样。
                    it.copy(
                        loading = false,
                        error = e.message ?: "AI 速览生成失败",
                        failure = aiFailureFor(e),
                    )
                }
            }
        }
    }

    /**
     * 进列表后先让用户看几秒，再补最近两条没有摘要的正文。
     *
     * 延迟是为了避开「刚进页面就点第一条」的窗口；数量从 6 降到 2，
     * 剩下的用户点开时走用户通道，不再预先占满限速队列。
     */
    private fun schedulePrefetch() {
        prefetchJob?.cancel()
        prefetchJob = viewModelScope.launch {
            delay(PREFETCH_DELAY_MS)
            prefetchRecent(PREFETCH_LIMIT)
        }
    }

    private suspend fun prefetchRecent(limit: Int) {
        prefetchTargets(repository.articles.value, limit).forEach { article ->
            try {
                enrich(article, NewsRequestPriority.BACKGROUND)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 单篇补摘要失败不影响列表；用户点开时还会再试一次。
            }
        }
    }

    private suspend fun enrich(
        article: NewsArticle,
        priority: NewsRequestPriority = NewsRequestPriority.USER,
    ): NewsArticle {
        val detailed = repository.detail(article, priority)
        val digest = NewsDigestExtractor.extract(detailed.body)
        val enriched = detailed.copy(
            excerpt = detailed.excerpt.ifBlank { digest.excerpt },
            category = NewsClassifier.classify(detailed.title, detailed.body),
            keyPoints = digest.keyPoints,
            eventDate = detailed.eventDate ?: digest.eventDate,
            eventPlace = detailed.eventPlace ?: digest.eventPlace,
        )
        repository.update(enriched)
        return enriched
    }

    /**
     * AI 调用失败 → 统一失败呈现。AI 摘要没有「本次数据截至时间」：
     * 生成失败时不拿旧摘要的生成时间冒充，`dataAsOf` 恒为 null 且卡片不显示该行。
     */
    private fun aiFailureFor(e: Exception): FailurePresentation = aiFailurePresentation(
        cause = e,
        aiFailure = (e as? AiException)?.aiFailure,
        isOnline = AppGraph.isOnline(),
    )

    /** 展示速览的操作指引/空态（不是失败卡）；同时清掉上一次真实失败留下的 failure。 */
    private fun showOverviewGuidance(message: String) {
        _aiOverview.update { it.copy(error = message, failure = null) }
    }

    private fun overviewItems(targets: List<NewsArticle>): List<AiPrompts.OverviewItem> =
        targets.map {
            AiPrompts.OverviewItem(
                title = it.title,
                publisher = it.publisher,
                publishedAt = it.publishedAt,
                excerpt = it.excerpt,
            )
        }

    private data class BaseState(
        val articles: List<NewsArticle>,
        val refreshing: Boolean,
        val error: String?,
        val updated: Long?,
        val failure: NewsRefreshFailure?,
    )

    private companion object {
        /** 首屏最多补两条正文；更多靠用户点开时按需加载。 */
        const val PREFETCH_LIMIT = 2

        /** 等列表稳定、用户开始阅读后再预取，避开刚进页面就点击的窗口。 */
        const val PREFETCH_DELAY_MS = 3_000L
    }
}
