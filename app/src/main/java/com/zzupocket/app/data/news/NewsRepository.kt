package com.zzupocket.app.data.news


import androidx.room.withTransaction
import com.zzupocket.app.core.log.AppLog
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.NewsArticleEntity
import com.zzupocket.app.domain.news.NewsArticle
import com.zzupocket.app.domain.news.NewsCategory
import com.zzupocket.app.domain.news.NewsRefreshFailure
import com.zzupocket.app.domain.news.NewsSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class NewsRefreshMode { AUTO, MANUAL }

data class NewsRefreshResult(
    val applied: Boolean,
    val newCount: Int,
)

/** 缓存展示状态：是否正在看旧快照、有多少条待应用的新资讯。 */
data class NewsCacheState(
    val pendingCount: Int = 0,
    val usingCache: Boolean = false,
)

private val newsCacheJson = Json { ignoreUnknownKeys = true }

/** 后台刷新与当前已显示列表比较，返回用户还没见过的文章 id（保持新列表顺序）。 */
internal fun newArticleIds(previous: List<NewsArticle>, fresh: List<NewsArticle>): List<String> {
    if (previous.isEmpty()) return fresh.map { it.id }
    val known = previous.mapTo(HashSet()) { it.id }
    return fresh.mapNotNull { article -> article.id.takeIf { it !in known } }
}

internal data class SectionMerge(
    val articles: List<NewsArticle>,
    /** 至少一个栏目解析出了内容；false 时不能覆盖缓存。 */
    val hasFreshContent: Boolean,
)

/**
 * 按栏目合并本轮抓取结果。
 *
 * null（网络失败）和空列表（模板改版后解析不到条目）都视为该栏目本轮没有可用内容，
 * 保留旧缓存；否则一次解析异常会把整栏资讯从列表和 Room 里一起清掉。
 */
internal fun mergeSectionResults(
    current: List<NewsArticle>,
    results: List<Pair<NewsSection, List<NewsArticle>?>>,
): SectionMerge {
    var hasFreshContent = false
    val merged = LinkedHashMap<String, NewsArticle>()
    results.forEach { (section, fresh) ->
        if (fresh.isNullOrEmpty()) {
            current.filter { it.section == section }
                .forEach { merged.putIfAbsent(it.id, it) }
        } else {
            hasFreshContent = true
            fresh.forEach { merged.putIfAbsent(it.id, it) }
        }
    }
    return SectionMerge(merged.values.toList(), hasFreshContent)
}

/**
 * 把一轮按栏目的抓取结果归类成类型化失败（纯函数，便于单测）。
 *
 * @param results 每个栏目 -> 本轮抓到的列表；null 表示该栏目请求/解析抛了异常
 * @param causes 失败栏目 -> 异常（按完成顺序记录）；只有 results 里为 null 的栏目才会出现
 * @return 全部成功（含「个别栏目为空但其它栏目有内容」的旧行为）时返回 null
 */
internal fun resolveNewsRefreshFailure(
    results: List<Pair<NewsSection, List<NewsArticle>?>>,
    causes: Map<NewsSection, Throwable>,
): NewsRefreshFailure? {
    val failedSections = results.filter { it.second == null }.map { it.first.label }
    val hasFreshContent = results.any { !it.second.isNullOrEmpty() }
    val firstCause = causes.values.firstOrNull()
    if (hasFreshContent) {
        // 个别栏目解析为空但其它栏目有内容时沿用旧行为：不提示失败。
        if (failedSections.isEmpty()) return null
        return NewsRefreshFailure.Partial(failedSections, firstCause)
    }
    val blankSections = results.filter { it.second?.isEmpty() == true }.map { it.first.label }
    return if (results.none { it.second != null }) {
        NewsRefreshFailure.AllFailed(failedSections, firstCause)
    } else {
        NewsRefreshFailure.NoContent(failedSections, blankSections, firstCause)
    }
}

/**
 * 刷新列表与已显示的旧条目合并：新列表缺字段时保留详情回填或缓存里的旧值。
 *
 * 学术预告列表没有发布日期，日期只在详情页回填；如果这里不保留 [NewsArticle.publishedAt]，
 * 下一次刷新会把刚补出的日期冲掉，条目也会被重新排到列表底部。
 */
internal fun mergeRefreshedArticle(fresh: NewsArticle, old: NewsArticle): NewsArticle = fresh.copy(
    publisher = fresh.publisher.ifBlank { old.publisher },
    excerpt = fresh.excerpt.ifBlank { old.excerpt },
    body = fresh.body.ifBlank { old.body },
    publishedAt = fresh.publishedAt.ifBlank { old.publishedAt },
    category = if (fresh.category == NewsCategory.OTHER) old.category else fresh.category,
    keyPoints = fresh.keyPoints.ifEmpty { old.keyPoints },
    eventDate = fresh.eventDate ?: old.eventDate,
    eventPlace = fresh.eventPlace ?: old.eventPlace,
)

/** 资讯 → Room 行。keyPoints 用 JSON 存，避免再建一张子表。 */
internal fun NewsArticle.toNewsEntity(fetchedAt: Long): NewsArticleEntity = NewsArticleEntity(
    id = id,
    title = title,
    url = url,
    publishedAt = publishedAt,
    section = section.name,
    publisher = publisher,
    excerpt = excerpt,
    body = body,
    category = category.name,
    keyPoints = if (keyPoints.isEmpty()) {
        ""
    } else {
        newsCacheJson.encodeToString(ListSerializer(String.serializer()), keyPoints)
    },
    eventDate = eventDate,
    eventPlace = eventPlace,
    fetchedAt = fetchedAt,
)

/** Room 行 → 资讯。枚举名对不上（未来删了某个栏目）时退回默认值，不让缓存整张作废。 */
internal fun NewsArticleEntity.toNewsArticle(): NewsArticle = NewsArticle(
    id = id,
    title = title,
    url = url,
    publishedAt = publishedAt,
    section = NewsSection.entries.firstOrNull { it.name == section } ?: NewsSection.NOTICE,
    publisher = publisher,
    excerpt = excerpt,
    body = body,
    category = NewsCategory.entries.firstOrNull { it.name == category } ?: NewsCategory.OTHER,
    keyPoints = if (keyPoints.isBlank()) {
        emptyList()
    } else {
        runCatching {
            newsCacheJson.decodeFromString(ListSerializer(String.serializer()), keyPoints)
        }.getOrDefault(emptyList())
    },
    eventDate = eventDate,
    eventPlace = eventPlace,
)

/**
 * 资讯雷达仓库：Room 快照 + 后台刷新 + 待应用的新资讯。
 *
 * 打开页面先读缓存；自动刷新只把新列表存成 pending，等用户点「有新新闻」再应用。
 * 手动刷新（[NewsRefreshMode.MANUAL]）则直接应用并覆盖缓存。
 */
class NewsRepository(
    private val db: AppDatabase,
    private val client: NewsClient = NewsClient(),
) {
    private val dao = db.newsArticleDao()

    private val _articles = MutableStateFlow<List<NewsArticle>>(emptyList())
    val articles: StateFlow<List<NewsArticle>> = _articles.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    /** 兼容旧字段：内容与 [lastFailure] 的 legacyMessage 一致。 */
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** 类型化失败：界面层据此渲染 [FailureCard]；成功时清空。 */
    private val _lastFailure = MutableStateFlow<NewsRefreshFailure?>(null)
    val lastFailure: StateFlow<NewsRefreshFailure?> = _lastFailure.asStateFlow()

    /** 最近一次**已经应用**的刷新时间；有待应用新资讯时仍是缓存时间。 */
    private val _lastUpdated = MutableStateFlow<Long?>(null)
    val lastUpdated: StateFlow<Long?> = _lastUpdated.asStateFlow()

    private val _cacheState = MutableStateFlow(NewsCacheState())
    val cacheState: StateFlow<NewsCacheState> = _cacheState.asStateFlow()

    private var pending: List<NewsArticle>? = null
    private var lastAutoRefreshAt = 0L
    private val refreshMutex = Mutex()

    /**
     * 同一篇文章的详情只发一次请求。
     *
     * 预取与用户点开可能同时命中同一篇：先到的那次请求在仓库自己的 scope 里跑，
     * 后到的直接 await 结果；用户取消预取也不会把已经在途的请求一起取消。
     */
    private val detailScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val detailFlights = mutableMapOf<String, Deferred<NewsArticle>>()
    private val detailFlightsLock = Mutex()

    /** 打开雷达时先调用：有缓存就立刻显示，不等待网络。 */
    suspend fun loadCached(): List<NewsArticle> = withContext(Dispatchers.IO) {
        val rows = dao.all()
        if (rows.isEmpty()) return@withContext emptyList()
        val list = rows.map { it.toNewsArticle() }.sortedWith(
            compareByDescending<NewsArticle> { it.publishedAt }.thenByDescending { it.id },
        )
        _articles.value = list
        _lastUpdated.value = rows.maxOfOrNull { it.fetchedAt }
        _cacheState.update { it.copy(usingCache = true) }
        list
    }

    /**
     * 拉取五个栏目并合并。
     *
     * AUTO 模式下，如果本地已有内容且发现新 id，只存成 pending，等待用户点击；
     * MANUAL 模式、首次无缓存、或没有新 id 时直接应用。
     */
    suspend fun refresh(mode: NewsRefreshMode = NewsRefreshMode.AUTO): NewsRefreshResult =
        refreshMutex.withLock {
            val now = System.currentTimeMillis()
            if (mode == NewsRefreshMode.AUTO && _articles.value.isNotEmpty() &&
                now - lastAutoRefreshAt < AUTO_COOLDOWN_MS
            ) {
                return@withLock NewsRefreshResult(applied = false, newCount = 0)
            }
            if (mode == NewsRefreshMode.AUTO) lastAutoRefreshAt = now

            _refreshing.value = true
            try {
                val failureCauses = mutableMapOf<NewsSection, Throwable>()
                val results = coroutineScope {
                    NewsSource.ALL.map { source ->
                        async {
                            try {
                                source.section to client.list(source)
                                    .distinctBy { it.id }
                                    .take(PER_SECTION_LIMIT)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                AppLog.w(TAG, "${source.section.label}刷新失败", e)
                                synchronized(failureCauses) {
                                    failureCauses[source.section] = e
                                }
                                source.section to null
                            }
                        }
                    }.map { it.await() }
                }

                val failure = resolveNewsRefreshFailure(results, synchronized(failureCauses) {
                    failureCauses.toMap()
                })
                setFailure(failure)
                val merge = mergeSectionResults(_articles.value, results)
                if (!merge.hasFreshContent) {
                    // 有缓存时保留；无缓存时失败也不写空列表。
                    return@withLock NewsRefreshResult(applied = false, newCount = 0)
                }
                val freshList = merge.articles.sortedWith(
                    compareByDescending<NewsArticle> { it.publishedAt }.thenByDescending { it.id },
                )

                val newCount = newArticleIds(_articles.value, freshList).size
                val shouldWaitForUser = mode == NewsRefreshMode.AUTO &&
                    _articles.value.isNotEmpty() &&
                    newCount > 0

                if (shouldWaitForUser) {
                    pending = freshList
                    _cacheState.update { it.copy(pendingCount = newCount, usingCache = true) }
                    NewsRefreshResult(applied = false, newCount = newCount)
                } else {
                    applyList(freshList)
                    NewsRefreshResult(applied = true, newCount = newCount)
                }
            } finally {
                _refreshing.value = false
            }
        }

    private fun setFailure(failure: NewsRefreshFailure?) {
        _lastFailure.value = failure
        _lastError.value = failure?.legacyMessage
    }

    /** 用户点「有新新闻」：应用已经拉好的 pending，不再请求网络。 */
    suspend fun applyPending(): Boolean = refreshMutex.withLock {
        val next = pending ?: return@withLock false
        applyList(next)
        true
    }

    /** 补齐真实信息来源、正文及摘要；学校未提供摘要时取正文首段。 */
    suspend fun detail(
        article: NewsArticle,
        priority: NewsRequestPriority = NewsRequestPriority.USER,
    ): NewsArticle {
        val flight = detailFlightsLock.withLock {
            detailFlights[article.id] ?: detailScope
                .async(start = CoroutineStart.LAZY) {
                    try {
                        fetchDetail(article, priority)
                    } finally {
                        detailFlightsLock.withLock { detailFlights.remove(article.id) }
                    }
                }
                .also { deferred ->
                    detailFlights[article.id] = deferred
                    deferred.start()
                }
        }
        return flight.await()
    }

    private suspend fun fetchDetail(
        article: NewsArticle,
        priority: NewsRequestPriority,
    ): NewsArticle {
        val parsed = client.detail(article.url, priority)
        val detailed = article.copy(
            title = parsed.title.ifBlank { article.title },
            // 列表可能已有摘要/来源/正文；详情页缺字段时不要用空值把已有内容冲掉。
            publisher = parsed.publisher.ifBlank { article.publisher },
            excerpt = parsed.excerpt.ifBlank { article.excerpt },
            body = parsed.body.ifBlank { article.body },
            publishedAt = parsed.publishedAt.ifBlank { article.publishedAt },
            eventDate = article.eventDate ?: parsed.eventDate,
            eventPlace = article.eventPlace ?: parsed.eventPlace,
        )
        update(detailed)
        return detailed
    }

    /** 回填同 id 条目（详情的分类/摘要/要点），并同步更新缓存。 */
    suspend fun update(article: NewsArticle) {
        _articles.value = _articles.value.map { if (it.id == article.id) article else it }
        pending = pending?.map { if (it.id == article.id) article else it }
        // 用当前快照时间而不是 now：单独补一篇详情不该让「更新于」看起来刚刷新过。
        val fetchedAt = _lastUpdated.value ?: System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            dao.upsert(article.toNewsEntity(fetchedAt))
        }
    }

    private suspend fun applyList(fresh: List<NewsArticle>) = withContext(Dispatchers.IO) {
        val cached = _articles.value.associateBy { it.id }
        val pendingMap = pending?.associateBy { it.id }.orEmpty()
        val merged = fresh.map { item ->
            val old = cached[item.id] ?: pendingMap[item.id]
            if (old == null) item else mergeRefreshedArticle(item, old)
        }.sortedWith(
            compareByDescending<NewsArticle> { it.publishedAt }.thenByDescending { it.id },
        ).take(MAX_CACHE_ITEMS)

        val fetchedAt = System.currentTimeMillis()
        val entities = merged.map { it.toNewsEntity(fetchedAt) }
        db.withTransaction {
            dao.clear()
            dao.upsertAll(entities)
        }
        _articles.value = merged
        _lastUpdated.value = fetchedAt
        pending = null
        _cacheState.value = NewsCacheState(pendingCount = 0, usingCache = false)
    }

    private companion object {
        const val TAG = "NewsRepository"
        const val PER_SECTION_LIMIT = 30
        const val MAX_CACHE_ITEMS = 250
        const val AUTO_COOLDOWN_MS = 60_000L
    }
}
