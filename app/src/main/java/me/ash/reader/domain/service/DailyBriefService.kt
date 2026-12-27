package me.ash.reader.domain.service

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.DiffMapHolder
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefSourceArticle
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.model.group.GroupWithFeed
import me.ash.reader.domain.repository.AiDailyBriefRepository
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.buildDailyBriefCacheKey
import me.ash.reader.domain.repository.buildDailyBriefCacheScopePrefix
import me.ash.reader.domain.repository.buildDailyBriefTtsHtml
import me.ash.reader.domain.repository.convertDailyBriefRecordForDisplay
import me.ash.reader.domain.repository.extractCachedDailyBriefDayKeysForScope
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.repository.parseDailyBriefCacheKey
import me.ash.reader.domain.repository.resolveDailyBriefMaxTotalChars
import me.ash.reader.domain.repository.selectDailyBriefCandidates
import me.ash.reader.infrastructure.android.DailyBriefCacheStore
import me.ash.reader.infrastructure.android.htmlSegmentCharCounts
import me.ash.reader.infrastructure.android.ttsqueue.DAILY_BRIEF_TTS_ID_PREFIX
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueMode
import me.ash.reader.infrastructure.android.ttsqueue.charsToMs
import me.ash.reader.infrastructure.android.ttsqueue.isSyntheticDailyBriefArticleId
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.DailyBriefSourceFilter
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.preference.dailyBriefSourceFilter
import me.ash.reader.infrastructure.preference.formatDailyBriefSourceFilterBadgeText
import me.ash.reader.infrastructure.preference.resolveAiConfig

data class DailyBriefScope(
    val groupId: String? = null,
    val feedId: String? = null,
    val filterIndex: Int,
    val searchContent: String? = null,
    val sortAscending: Boolean = false,
    val scopeLabel: String,
) {
    val isGlobalScope: Boolean
        get() = groupId == null && feedId == null && searchContent.isNullOrBlank()
}

data class DailyBriefDetailTarget(
    val dateMillis: Long,
    val groupId: String?,
    val feedId: String?,
    val filterIndex: Int,
    val searchContent: String?,
    val scopeLabel: String,
)

sealed interface DailyBriefGenerateResult {
    data class Success(val record: DailyBriefRecord) : DailyBriefGenerateResult
    data object Empty : DailyBriefGenerateResult
    data object NotConfigured : DailyBriefGenerateResult
    data class Error(val message: String) : DailyBriefGenerateResult
}

sealed interface DailyBriefTaskState {
    data class Generating(val candidateCount: Int = 0) : DailyBriefTaskState
    data class Failed(val message: String) : DailyBriefTaskState
}

data class DailyBriefCompletionEvent(
    val cacheKey: String,
    val dayKey: String,
    val dateLabel: String,
    val scopeLabel: String,
    val success: Boolean,
    val errorMessage: String? = null,
)

enum class TtsDailyBriefScopeFilter {
    All,
    Unread,
}

data class TtsDailyBriefLoadResult(
    val loadedCount: Int,
    val generatedToday: Boolean = false,
    val errorMessage: String? = null,
)

fun formatDailyBriefTtsTitle(
    dateMillis: Long,
    headline: String,
    scopeLabel: String,
    locale: Locale = Locale.getDefault(),
): String {
    val isChinese = locale.language.startsWith("zh", ignoreCase = true)
    val pattern = if (isChinese) "M月d日" else "MMM d"
    val shortDate = SimpleDateFormat(pattern, locale).format(Date(dateMillis))
    val tail = headline.replace(Regex("\\s+"), " ").trim().ifBlank { scopeLabel.trim() }
    return if (tail.isBlank()) shortDate else "$shortDate · $tail"
}

@Singleton
class DailyBriefService
@Inject
constructor(
    private val rssService: RssService,
    private val accountService: AccountService,
    private val articleDao: ArticleDao,
    private val settingsProvider: SettingsProvider,
    private val aiDailyBriefRepository: AiDailyBriefRepository,
    private val dailyBriefCacheStore: DailyBriefCacheStore,
    private val ttsQueueController: TtsQueueController,
    private val diffMapHolder: DiffMapHolder,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val _taskStates = MutableStateFlow<Map<String, DailyBriefTaskState>>(emptyMap())
    val taskStates: StateFlow<Map<String, DailyBriefTaskState>> = _taskStates.asStateFlow()

    private val _cacheVersion = MutableStateFlow(0L)
    val cacheVersion: StateFlow<Long> = _cacheVersion.asStateFlow()

    val sourceFilterFlow: Flow<DailyBriefSourceFilter> =
        settingsProvider.settingsFlow
            .map { it.dailyBriefSourceFilter }
            .distinctUntilChanged()

    val diffMapSnapshotFlow = diffMapHolder.diffMapSnapshotFlow

    private val _completionEvents =
        MutableSharedFlow<DailyBriefCompletionEvent>(extraBufferCapacity = 16)
    val completionEvents: SharedFlow<DailyBriefCompletionEvent> = _completionEvents.asSharedFlow()

    private val activeJobsLock = Any()
    private val activeJobs = HashMap<String, Job>()

    init {
        applicationScope.launch(ioDispatcher) {
            ttsQueueController.completedArticleIds.collect { completedId ->
                if (isSyntheticDailyBriefArticleId(completedId)) {
                    val cacheKey = completedId.removePrefix(DAILY_BRIEF_TTS_ID_PREFIX)
                    setBriefReadState(cacheKey = cacheKey, isRead = true)
                }
            }
        }
    }

    suspend fun setBriefReadState(cacheKey: String, isRead: Boolean) {
        if (dailyBriefCacheStore.updateReadState(cacheKey = cacheKey, isRead = isRead)) {
            _cacheVersion.update { it + 1L }
        }
    }

    suspend fun queryUnreadSourceArticleIds(articleIds: List<String>): Set<String> {
        val uniqueIds = articleIds.distinct()
        if (uniqueIds.isEmpty()) return emptySet()
        val accountId = accountService.getCurrentAccountId()
        val unread = hashSetOf<String>()
        uniqueIds.chunked(500).forEach { chunk ->
            unread += articleDao.queryUnreadArticleIds(accountId = accountId, ids = chunk)
        }
        val diffs = diffMapHolder.diffMapSnapshotFlow.value
        uniqueIds.forEach { id ->
            val diff = diffs[id] ?: return@forEach
            if (diff.isUnread) {
                unread += id
            } else {
                unread -= id
            }
        }
        return unread
    }

    suspend fun markSourceArticlesAsRead(articleIds: List<String>): Int {
        val unreadIds = queryUnreadSourceArticleIds(articleIds)
        if (unreadIds.isEmpty()) return 0
        val targets = unreadIds.mapNotNull { id -> articleDao.queryById(id) }
        if (targets.isEmpty()) return 0
        diffMapHolder.updateDiff(articleWithFeed = targets.toTypedArray(), isUnread = false)
        diffMapHolder.commitDiffsToDb()
        return targets.size
    }

    suspend fun buildScopePrefix(scope: DailyBriefScope): String =
        buildDailyBriefCacheScopePrefix(
            accountId = accountService.getCurrentAccountId(),
            groupId = scope.groupId,
            feedId = scope.feedId,
            filterIndex = scope.filterIndex,
            searchContent = scope.searchContent,
        )

    suspend fun buildCacheKey(date: Date, scope: DailyBriefScope): String =
        buildDailyBriefCacheKey(
            accountId = accountService.getCurrentAccountId(),
            groupId = scope.groupId,
            feedId = scope.feedId,
            filterIndex = scope.filterIndex,
            searchContent = scope.searchContent,
            dayKey = formatDailyBriefDayKey(date),
        )

    fun startGeneration(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        forceRegenerate: Boolean = false,
    ) {
        applicationScope.launch(ioDispatcher) {
            val dayKey = formatDailyBriefDayKey(date)
            val cacheKey = buildCacheKey(date = date, scope = scope)
            val currentJob = currentCoroutineContext()[Job] ?: return@launch
            val shouldStart =
                synchronized(activeJobsLock) {
                    if (activeJobs[cacheKey]?.isActive == true) {
                        false
                    } else {
                        activeJobs[cacheKey] = currentJob
                        true
                    }
                }
            if (!shouldStart) return@launch

            try {
                if (!forceRegenerate && dailyBriefCacheStore.get(cacheKey) != null) {
                    _taskStates.update { it - cacheKey }
                    return@launch
                }

                _taskStates.update { it + (cacheKey to DailyBriefTaskState.Generating(0)) }
                val articles = queryArticlesForDate(date = date, scope = scope)
                when (
                    val result =
                        generateAndCache(
                            date = date,
                            dateLabel = dateLabel,
                            scope = scope,
                            articles = articles,
                            onCandidatesReady = { count ->
                                _taskStates.update {
                                    it + (cacheKey to DailyBriefTaskState.Generating(count))
                                }
                            },
                        )
                ) {
                    is DailyBriefGenerateResult.Success -> {
                        _taskStates.update { it - cacheKey }
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = true,
                            )
                        )
                    }
                    DailyBriefGenerateResult.Empty -> {
                        val msg = "该日期暂无可用于聚合的文章"
                        _taskStates.update { it + (cacheKey to DailyBriefTaskState.Failed(msg)) }
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = false,
                                errorMessage = msg,
                            )
                        )
                    }
                    DailyBriefGenerateResult.NotConfigured -> {
                        val msg = "请先在 AI 设置中配置 API 地址与密钥"
                        _taskStates.update { it + (cacheKey to DailyBriefTaskState.Failed(msg)) }
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = false,
                                errorMessage = msg,
                            )
                        )
                    }
                    is DailyBriefGenerateResult.Error -> {
                        _taskStates.update {
                            it + (cacheKey to DailyBriefTaskState.Failed(result.message))
                        }
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = false,
                                errorMessage = result.message,
                            )
                        )
                    }
                }
            } finally {
                synchronized(activeJobsLock) {
                    if (activeJobs[cacheKey] === currentJob) {
                        activeJobs.remove(cacheKey)
                    }
                }
            }
        }
    }
    suspend fun queryAccountGroupWithFeeds(): List<GroupWithFeed> =
        rssService.get().queryAllGroupWithFeeds()

    suspend fun resolveEffectiveSourceFilter(scope: DailyBriefScope): DailyBriefSourceFilter {
        if (!scope.isGlobalScope) return DailyBriefSourceFilter()
        val raw = settingsProvider.settings.dailyBriefSourceFilter
        if (!raw.isActive) return DailyBriefSourceFilter()
        val groupsWithFeeds = rssService.get().queryAllGroupWithFeeds()
        val accountGroupIds = groupsWithFeeds.mapTo(hashSetOf()) { it.group.id }
        val accountFeedIds =
            groupsWithFeeds.flatMapTo(hashSetOf()) { gwf -> gwf.feeds.map { it.id } }
        return raw.scopedToAccount(
            accountGroupIds = accountGroupIds,
            accountFeedIds = accountFeedIds,
        )
    }

    suspend fun queryAvailableDates(scope: DailyBriefScope): List<ArticleDateJumpItem> {
        val effectiveFilter = resolveEffectiveSourceFilter(scope)
        val trimmedSearch = scope.searchContent?.trim()?.takeIf { it.isNotEmpty() }
        if (!effectiveFilter.isActive) {
            return rssService
                .get()
                .queryArticleDateJumpItems(
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = trimmedSearch,
                    sortAscending = scope.sortAscending,
                )
        }
        val accountId = accountService.getCurrentAccountId()
        var articleOffset = 0
        return articleDao
            .queryArticleDateBucketsWithSourceFilter(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = trimmedSearch,
                sourceFilterMode = effectiveFilter.mode.value,
                sourceGroupIds = effectiveFilter.sqlGroupIds(),
                sourceFeedIds = effectiveFilter.sqlFeedIds(),
                sortAscending = scope.sortAscending,
            )
            .map { row ->
                ArticleDateJumpItem(
                    date = row.date,
                    articleCount = row.articleCount,
                    articleOffset = articleOffset,
                ).also {
                    articleOffset += row.articleCount
                }
            }
    }

    private suspend fun pruneIfNeeded() {
        val removed =
            dailyBriefCacheStore.pruneExpired(
                globalRetentionDays = settingsProvider.settings.dailyBriefGlobalRetention.days,
                unreadRetentionDays = settingsProvider.settings.dailyBriefUnreadRetention.days,
            )
        if (removed > 0) {
            _cacheVersion.update { it + 1L }
        }
    }

    suspend fun cachedBriefCount(): Int {
        pruneIfNeeded()
        return dailyBriefCacheStore.count()
    }

    suspend fun clearAllBriefCache(): Int {
        val removed = dailyBriefCacheStore.clearAll()
        if (removed > 0) {
            _cacheVersion.update { it + 1L }
        }
        return removed
    }

    suspend fun queryCachedDayKeys(scope: DailyBriefScope): Set<String> {
        pruneIfNeeded()
        val accountId = accountService.getCurrentAccountId()
        val prefix =
            buildDailyBriefCacheScopePrefix(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
            )
        return extractCachedDailyBriefDayKeysForScope(
            cachedKeys = dailyBriefCacheStore.cachedKeys(),
            scopePrefix = prefix,
        )
    }

    suspend fun queryCachedRecordsByDayKey(scope: DailyBriefScope): Map<String, DailyBriefRecord> {
        pruneIfNeeded()
        val accountId = accountService.getCurrentAccountId()
        val prefix =
            buildDailyBriefCacheScopePrefix(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
            )
        return dailyBriefCacheStore
            .listAll()
            .filter { it.cacheKey.startsWith(prefix) }
            .associateBy { it.dayKey }
    }

    suspend fun queryArticlesForDate(
        date: Date,
        scope: DailyBriefScope,
        pendingSummaryResolver: (String) -> String? = { null },
    ): List<ArticleWithFeed> {
        val (start, end) = date.toLocalDayBounds()
        val effectiveFilter = resolveEffectiveSourceFilter(scope)
        val trimmedSearch = scope.searchContent?.trim()?.takeIf { it.isNotEmpty() }
        val accountId = accountService.getCurrentAccountId()
        val rows =
            if (!effectiveFilter.isActive) {
                articleDao.queryArticleWithFeedByDateRange(
                    accountId = accountId,
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = trimmedSearch,
                    start = start,
                    end = end,
                    sortAscending = scope.sortAscending,
                )
            } else {
                articleDao.queryArticleWithFeedByDateRangeWithSourceFilter(
                    accountId = accountId,
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = trimmedSearch,
                    start = start,
                    end = end,
                    sourceFilterMode = effectiveFilter.mode.value,
                    sourceGroupIds = effectiveFilter.sqlGroupIds(),
                    sourceFeedIds = effectiveFilter.sqlFeedIds(),
                    sortAscending = scope.sortAscending,
                )
            }
        return rows
            .map { articleWithFeed ->
                val pending = pendingSummaryResolver(articleWithFeed.article.id)
                if (pending == null || articleWithFeed.article.aiSummary == pending) {
                    articleWithFeed
                } else {
                    articleWithFeed.copy(article = articleWithFeed.article.copy(aiSummary = pending))
                }
            }
    }

    suspend fun getCachedRecord(date: Date, scope: DailyBriefScope): DailyBriefRecord? {
        val accountId = accountService.getCurrentAccountId()
        val cacheKey =
            buildDailyBriefCacheKey(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
                dayKey = formatDailyBriefDayKey(date),
            )
        return dailyBriefCacheStore.get(cacheKey)
    }

    suspend fun generateAndCache(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        articles: List<ArticleWithFeed>,
        onCandidatesReady: (Int) -> Unit = {},
    ): DailyBriefGenerateResult {
        if (articles.isEmpty()) return DailyBriefGenerateResult.Empty
        val aiConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.DAILY_BRIEF)
        if (!aiConfig.isConfigured) return DailyBriefGenerateResult.NotConfigured

        val accountId = accountService.getCurrentAccountId()
        val dayKey = formatDailyBriefDayKey(date)
        val cacheKey =
            buildDailyBriefCacheKey(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
                dayKey = dayKey,
            )

        val effectiveFilter = resolveEffectiveSourceFilter(scope)
        val filterSummary = formatDailyBriefSourceFilterBadgeText(effectiveFilter)
        val effectiveScopeLabel =
            if (filterSummary.isNullOrBlank()) {
                scope.scopeLabel
            } else {
                "${scope.scopeLabel} · $filterSummary"
            }

        val maxArticles = settingsProvider.settings.dailyBriefMaxArticles.count
        val candidates =
            selectDailyBriefCandidates(
                articles = articles,
                maxArticles = maxArticles,
                maxTotalChars = resolveDailyBriefMaxTotalChars(maxArticles),
            )
        onCandidatesReady(candidates.size)

        return when (
            val result =
                aiDailyBriefRepository.generateDailyBrief(
                    baseUrl = aiConfig.baseUrl,
                    apiKey = aiConfig.apiKey,
                    model = aiConfig.effectiveModel,
                    dateLabel = dateLabel,
                    scopeLabel = effectiveScopeLabel,
                    candidates = candidates,
                )
        ) {
            is ApiResult.Success -> {
                val articleById = articles.associateBy { it.article.id }
                val record =
                    DailyBriefRecord(
                        cacheKey = cacheKey,
                        dayKey = dayKey,
                        dateMillis = date.time,
                        scopeLabel = effectiveScopeLabel,
                        generatedAtMillis = System.currentTimeMillis(),
                        totalArticleCount = articles.size,
                        analyzedArticleCount = candidates.size,
                        headline = result.data.headline,
                        topics = result.data.topics,
                        sourceArticles =
                            candidates.map { candidate ->
                                val rawArticle = articleById[candidate.articleId]
                                val isTraditional =
                                    if (rawArticle != null) {
                                        TraditionalChineseConverter.shouldConvert(
                                            rawArticle.article.title,
                                            rawArticle.article.shortDescription,
                                            rawArticle.article.rawDescription,
                                            rawArticle.feed.name,
                                        )
                                    } else {
                                        TraditionalChineseConverter.shouldConvert(
                                            candidate.title,
                                            candidate.feedName,
                                        )
                                    }
                                DailyBriefSourceArticle(
                                    articleId = candidate.articleId,
                                    title = candidate.title,
                                    feedName = candidate.feedName,
                                    link = candidate.link,
                                    publishedAtMillis = candidate.publishedAtMillis,
                                    isTraditionalChinese = isTraditional,
                                )
                            },
                        rawFallbackMarkdown = result.data.rawFallbackMarkdown,
                        sourceFilterSignature = effectiveFilter.signature(),
                    )
                dailyBriefCacheStore.put(
                    record = record,
                    globalRetentionDays = settingsProvider.settings.dailyBriefGlobalRetention.days,
                    unreadRetentionDays = settingsProvider.settings.dailyBriefUnreadRetention.days,
                )
                _cacheVersion.update { it + 1L }
                DailyBriefGenerateResult.Success(record)
            }
            is ApiResult.BizError ->
                DailyBriefGenerateResult.Error(result.exception.message ?: "生成简报失败")
            is ApiResult.NetworkError ->
                DailyBriefGenerateResult.Error(result.exception.message ?: "网络请求失败")
            is ApiResult.UnknownError ->
                DailyBriefGenerateResult.Error(result.throwable.message ?: "未知错误")
        }
    }

    suspend fun articleExists(articleId: String): Boolean =
        rssService.get().findArticleById(articleId) != null

    fun buildTtsQueueItem(record: DailyBriefRecord, dateLabel: String): TtsQueueItem {
        val conversionMode = settingsProvider.settings.readingTraditionalChineseConversion
        val effectiveRecord = convertDailyBriefRecordForDisplay(record, conversionMode)
        val html = buildDailyBriefTtsHtml(record = effectiveRecord, dateLabel = dateLabel)
        return TtsQueueItem(
            articleId = "$DAILY_BRIEF_TTS_ID_PREFIX${record.cacheKey}",
            title =
                formatDailyBriefTtsTitle(
                    dateMillis = effectiveRecord.dateMillis,
                    headline = effectiveRecord.headline,
                    scopeLabel = effectiveRecord.scopeLabel,
                ),
            feedName = effectiveRecord.scopeLabel,
            publishedAtMillis = effectiveRecord.dateMillis,
            contentType = TtsQueueContentType.DailyBrief,
            summaryHtmlContent = html,
            estimatedDurationMs = charsToMs(htmlSegmentCharCounts(html).sum()),
        )
    }

    fun playWithTts(record: DailyBriefRecord, dateLabel: String) {
        val queueItem = buildTtsQueueItem(record = record, dateLabel = dateLabel)
        ttsQueueController.playNow(queueItem, mode = TtsQueueMode.DailyBrief)
    }

    suspend fun buildCachedTtsQueueItems(
        dateLabelFormatter: (Date) -> String,
        scopeFilter: TtsDailyBriefScopeFilter? = null,
    ): List<TtsQueueItem> {
        pruneIfNeeded()
        val accountId = accountService.getCurrentAccountId()
        val accountPrefix = "acc=$accountId|"
        return dailyBriefCacheStore
            .listAll()
            .filter { record ->
                if (!record.cacheKey.startsWith(accountPrefix)) return@filter false
                if (scopeFilter == null) return@filter true
                val parsed = parseDailyBriefCacheKey(record.cacheKey) ?: return@filter false
                val isGlobal =
                    parsed.groupId == null &&
                        parsed.feedId == null &&
                        parsed.searchContent == null
                if (!isGlobal) return@filter false
                when (scopeFilter) {
                    TtsDailyBriefScopeFilter.All -> parsed.filterIndex == Filter.All.index
                    TtsDailyBriefScopeFilter.Unread -> parsed.filterIndex == Filter.Unread.index
                }
            }
            .sortedWith(
                compareByDescending<DailyBriefRecord> { it.dayKey }
                    .thenByDescending { it.generatedAtMillis }
            )
            .map { record ->
                buildTtsQueueItem(
                    record = record,
                    dateLabel = dateLabelFormatter(Date(record.dateMillis)),
                )
            }
    }

    suspend fun generateLatestBriefForTts(
        scopeFilter: TtsDailyBriefScopeFilter,
        scopeLabel: String,
        dateLabelFormatter: (Date) -> String,
    ): DailyBriefGenerateResult {
        val filterIndex =
            when (scopeFilter) {
                TtsDailyBriefScopeFilter.All -> Filter.All.index
                TtsDailyBriefScopeFilter.Unread -> Filter.Unread.index
            }
        val sortAscending =
            scopeFilter == TtsDailyBriefScopeFilter.Unread &&
                settingsProvider.settings.flowSortUnreadArticles.value
        val scope =
            DailyBriefScope(
                groupId = null,
                feedId = null,
                filterIndex = filterIndex,
                searchContent = null,
                sortAscending = sortAscending,
                scopeLabel = scopeLabel,
            )
        val effectiveFilter = resolveEffectiveSourceFilter(scope)
        val dates = queryAvailableDates(scope)
        val targetDate = dates.firstOrNull()?.date ?: return DailyBriefGenerateResult.Empty
        val cached = getCachedRecord(date = targetDate, scope = scope)
        if (cached != null && cached.sourceFilterSignature == effectiveFilter.signature()) {
            return DailyBriefGenerateResult.Success(cached)
        }
        val articles = queryArticlesForDate(date = targetDate, scope = scope)
        return generateAndCache(
            date = targetDate,
            dateLabel = dateLabelFormatter(targetDate),
            scope = scope,
            articles = articles,
        )
    }

    suspend fun resolveDetailTargetByTtsArticleId(
        ttsArticleId: String,
    ): DailyBriefDetailTarget? {
        if (!isSyntheticDailyBriefArticleId(ttsArticleId)) return null
        val cacheKey = ttsArticleId.removePrefix(DAILY_BRIEF_TTS_ID_PREFIX)
        val parsed = parseDailyBriefCacheKey(cacheKey) ?: return null
        val record = dailyBriefCacheStore.get(cacheKey) ?: return null
        return DailyBriefDetailTarget(
            dateMillis = record.dateMillis,
            groupId = parsed.groupId,
            feedId = parsed.feedId,
            filterIndex = parsed.filterIndex,
            searchContent = parsed.searchContent,
            scopeLabel = record.scopeLabel,
        )
    }

    private fun Date.toLocalDayBounds(): Pair<Date, Date> {
        val calendar =
            Calendar.getInstance().apply {
                time = this@toLocalDayBounds
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val start = calendar.time
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        return start to calendar.time
    }
}
