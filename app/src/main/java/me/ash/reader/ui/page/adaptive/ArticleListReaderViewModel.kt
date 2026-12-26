package me.ash.reader.ui.page.adaptive

import android.net.Uri
import androidx.compose.ui.util.fastFirstOrNull
import com.google.gson.Gson
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Calendar
import java.util.Date
import javax.inject.Inject
import kotlin.collections.any
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.domain.data.ArticlePagingListUseCase
import me.ash.reader.domain.data.DiffMapHolder
import me.ash.reader.domain.data.FilterState
import me.ash.reader.domain.data.FilterStateUseCase
import me.ash.reader.domain.data.GroupWithFeedsListUseCase
import me.ash.reader.domain.data.PagerData
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefSourceArticle
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.general.MarkAsReadConditions
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiChatSessionRepository
import me.ash.reader.domain.repository.AiDailyBriefRepository
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.AiSummaryRepository
import me.ash.reader.domain.repository.AiTranslationRepository
import me.ash.reader.domain.repository.buildDailyBriefCacheKey
import me.ash.reader.domain.repository.buildDailyBriefTtsHtml
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.repository.selectDailyBriefCandidates
import me.ash.reader.domain.service.GoogleReaderRssService
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.LocalRssService
import me.ash.reader.domain.service.RssService
import me.ash.reader.domain.service.SyncWorker
import me.ash.reader.infrastructure.android.AndroidImageDownloader
import me.ash.reader.infrastructure.android.DailyBriefCacheStore
import me.ash.reader.infrastructure.android.MediaPlaybackProgressEntry
import me.ash.reader.infrastructure.android.MediaPlaybackProgressStore
import me.ash.reader.infrastructure.android.TextToSpeechManager
import me.ash.reader.infrastructure.android.htmlSegmentCharCounts
import me.ash.reader.infrastructure.android.ttsqueue.DAILY_BRIEF_TTS_ID_PREFIX
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueMode
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueuePlaybackState
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueState
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerOption
import me.ash.reader.infrastructure.android.ttsqueue.buildSummaryHtmlContent
import me.ash.reader.infrastructure.android.ttsqueue.charsToMs
import me.ash.reader.infrastructure.android.ttsqueue.toAudioQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.toQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.toSummaryQueueItem
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.PullToLoadNextFeedPreference
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.resolveAiConfig
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
import me.ash.reader.ui.page.home.flow.buildListTranslationSourceBlocks
import me.ash.reader.ui.page.home.reading.ArticleContentBlockParser
import me.ash.reader.ui.page.home.reading.AI_CHAT_CONTEXT_MANUAL
import me.ash.reader.ui.page.home.reading.AI_CHAT_ROLE_ASSISTANT
import me.ash.reader.ui.page.home.reading.AI_CHAT_ROLE_USER
import me.ash.reader.ui.page.home.reading.AiChatQuickAction
import me.ash.reader.ui.page.home.reading.buildPrioritizedTranslationBatch
import me.ash.reader.ui.page.home.reading.buildAiChatQuickQuestion
import me.ash.reader.ui.page.home.reading.contextTypeForQuickAction
import me.ash.reader.ui.page.home.reading.decodeStoredTranslationBlocks
import me.ash.reader.ui.page.home.reading.isArticleTooShortForAiSummary
import me.ash.reader.ui.page.home.reading.resolveAiChatPrompt
import me.ash.reader.ui.page.home.reading.resolveAiSummarizationPrompt
import me.ash.reader.ui.page.home.reading.resolveAiTranslationPrompt
import me.ash.reader.ui.page.home.reading.selectExtraTranslations
import me.ash.reader.ui.page.home.reading.selectTranslationsForCurrentBlocks
import me.ash.reader.ui.page.home.reading.translatableBlockCount
import me.ash.reader.ui.page.home.reading.translatedBlockCount
import timber.log.Timber

private const val TAG = "FlowViewModel"
private const val MAX_LIST_TRANSLATION_CONCURRENCY = 5
private const val PENDING_AI_SUMMARY_FLUSH_DELAY_MILLIS = 600L

private enum class SummaryTrigger {
    MANUAL,
    AUTO,
}

private enum class TranslationTrigger {
    MANUAL,
    AUTO,
}

private data class TranslationContentState(
    val payload: String?,
    val translatedBlockCount: Int,
    val translatableBlockCount: Int,
)

@OptIn(FlowPreview::class)
@HiltViewModel()
class ArticleListReaderViewModel
@Inject
constructor(
    private val rssService: RssService,
    private val accountService: AccountService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
    val diffMapHolder: DiffMapHolder,
    private val filterStateUseCase: FilterStateUseCase,
    private val groupWithFeedsListUseCase: GroupWithFeedsListUseCase,
    private val settingsProvider: SettingsProvider,
    private val readerCacheHelper: ReaderCacheHelper,
    val textToSpeechManager: TextToSpeechManager,
    val ttsQueueController: TtsQueueController,
    private val mediaProgressStore: MediaPlaybackProgressStore,
    private val imageDownloader: AndroidImageDownloader,
    private val articleListUseCase: ArticlePagingListUseCase,
    private val articleDao: ArticleDao,
    private val aiSummaryRepository: AiSummaryRepository,
    private val aiTranslationRepository: AiTranslationRepository,
    private val aiChatRepository: AiChatRepository,
    private val aiChatSessionRepository: AiChatSessionRepository,
    private val aiDailyBriefRepository: AiDailyBriefRepository,
    private val dailyBriefCacheStore: DailyBriefCacheStore,
    workManager: WorkManager,
) : ViewModel() {

    val ttsQueueState: StateFlow<TtsQueueState> = ttsQueueController.state
    val audioQueueState: StateFlow<TtsQueueState> = ttsQueueController.audioQueueState

    val flowUiState: StateFlow<FlowUiState?> =
        articleListUseCase.pagerFlow
            .combine(groupWithFeedsListUseCase.groupWithFeedListFlow) {
                pagerData,
                groupWithFeedsList ->
                val filterState = pagerData.filterState
                var nextFilterState: FilterState? = null
                if (filterState.group != null) {
                    val groupList = groupWithFeedsList.map { it.group }
                    val index = groupList.indexOfFirst { it.id == filterState.group.id }
                    if (index != -1) {
                        val nextGroup = groupList.getOrNull(index + 1)
                        if (nextGroup != null) {
                            nextFilterState = filterState.copy(group = nextGroup)
                        }
                    } else {
                        val allGroupList =
                            rssService.get().queryAllGroupWithFeeds().map { it.group }
                        val index = allGroupList.indexOfFirst { it.id == filterState.group.id }
                        if (index != -1) {
                            val nextGroup =
                                allGroupList.subList(index, allGroupList.size).fastFirstOrNull {
                                    groupList.map { it.id }.contains(it.id)
                                }
                            if (nextGroup != null) {
                                nextFilterState = filterState.copy(group = nextGroup)
                            }
                        }
                    }
                } else if (filterState.feed != null) {
                    val feedList = groupWithFeedsList.flatMap { it.feeds }
                    val index = feedList.indexOfFirst { it.id == filterState.feed.id }
                    if (index != -1) {
                        val nextFeed = feedList.getOrNull(index + 1)
                        if (nextFeed != null) {
                            nextFilterState = filterState.copy(feed = nextFeed)
                        }
                    } else {
                        val allFeedList =
                            rssService.get().queryAllGroupWithFeeds().flatMap { it.feeds }
                        val index = allFeedList.indexOfFirst { it.id == filterState.feed.id }
                        if (index != -1) {
                            val nextFeed =
                                allFeedList.subList(index, allFeedList.size).fastFirstOrNull {
                                    feedList.map { it.id }.contains(it.id)
                                }
                            if (nextFeed != null) {
                                nextFilterState = filterState.copy(feed = nextFeed)
                            }
                        }
                    }
                }
                FlowUiState(nextFilterState = nextFilterState, pagerData = pagerData)
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val syncWorkerStatusFlow =
        workManager
            .getWorkInfosByTagFlow(SyncWorker.SYNC_TAG)
            .map { it.any { workInfo -> workInfo.state == WorkInfo.State.RUNNING } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _isSyncingFlow = MutableStateFlow(false)
    val isSyncingFlow = _isSyncingFlow.asStateFlow()

    private val _dailyBriefUiState = MutableStateFlow(DailyBriefUiState())
    val dailyBriefUiState = _dailyBriefUiState.asStateFlow()
    private var dailyBriefJob: Job? = null

    init {
        viewModelScope.launch {
            syncWorkerStatusFlow.debounce(500L).collect { _isSyncingFlow.value = it }
        }
    }

    fun updateReadStatus(
        groupId: String?,
        feedId: String?,
        articleId: String?,
        conditions: MarkAsReadConditions,
        isUnread: Boolean,
    ) {
        applicationScope.launch(ioDispatcher) {
            rssService
                .get()
                .markAsRead(
                    groupId = groupId,
                    feedId = feedId,
                    articleId = articleId,
                    before = conditions.toDate(),
                    isUnread = isUnread,
                )
        }
    }

    suspend fun queryDateJumpItems(): List<ArticleDateJumpItem> {
        val flowState = flowUiState.value ?: return emptyList()
        val filterState = flowState.pagerData.filterState
        val sortAscending = shouldSortAscending(filterState)
        return withContext(ioDispatcher) {
            rssService
                .get()
                .queryArticleDateJumpItems(
                    groupId = filterState.group?.id,
                    feedId = filterState.feed?.id,
                    filterIndex = filterState.filter.index,
                    searchContent = filterState.searchContent,
                    sortAscending = sortAscending,
                )
        }
    }

    fun addDateArticlesToPlaylist(date: Date, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            val items = queryCurrentDateArticles(date)
            items.forEach(::addArticleToPlaylist)
            withContext(Dispatchers.Main) {
                onComplete(items.size)
            }
        }
    }

    fun appendDateArticlesToSummaryList(date: Date, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            val items = queryCurrentDateArticles(date).mapNotNull { it.toDateSummaryQueueItemOrNull() }
            if (items.isNotEmpty()) {
                ttsQueueController.appendCommuteQueue(items)
            }
            withContext(Dispatchers.Main) {
                onComplete(items.size)
            }
        }
    }

    fun replaceDateArticlesToSummaryList(date: Date, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            val items = queryCurrentDateArticles(date).mapNotNull { it.toDateSummaryQueueItemOrNull() }
            if (items.isNotEmpty()) {
                ttsQueueController.replaceCommuteQueue(items, meta = null)
            }
            withContext(Dispatchers.Main) {
                onComplete(items.size)
            }
        }
    }

    fun updateDateArticlesReadStatus(date: Date, isUnread: Boolean, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            val items =
                queryCurrentDateArticles(date)
                    .filter { diffMapHolder.checkIfUnread(it) != isUnread }
                    .distinctBy { it.article.id }
            if (items.isNotEmpty()) {
                diffMapHolder.updateDiff(articleWithFeed = items.toTypedArray(), isUnread = isUnread)
            }
            withContext(Dispatchers.Main) {
                onComplete(items.size)
            }
        }
    }

    fun markDateArticlesAsRead(dates: Collection<Date>, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            val collected = mutableListOf<ArticleWithFeed>()
            dates
                .distinctBy { it.toLocalDayRange().first.time }
                .forEach { date ->
                    collected += queryCurrentDateArticles(date)
                }
            val items = collected.distinctBy { it.article.id }.filter { diffMapHolder.checkIfUnread(it) }
            if (items.isNotEmpty()) {
                diffMapHolder.updateDiff(articleWithFeed = items.toTypedArray(), isUnread = false)
                diffMapHolder.commitDiffsToDb()
            }
            withContext(Dispatchers.Main) {
                onComplete(items.size)
            }
        }
    }

    fun requestDateJump(initialKey: Int) {
        articleListUseCase.requestDateJump(dateJumpInitialKey(initialKey))
    }

    suspend fun queryCachedDailyBriefDayKeys(dates: List<Date>): Set<String> {
        val flowState = flowUiState.value ?: return emptySet()
        val filterState = flowState.pagerData.filterState
        val accountId = accountService.getCurrentAccountId()
        val cachedKeys = dailyBriefCacheStore.cachedKeys()
        return dates
            .map { formatDailyBriefDayKey(it) }
            .distinct()
            .filter { dayKey ->
                buildDailyBriefCacheKey(
                    accountId = accountId,
                    groupId = filterState.group?.id,
                    feedId = filterState.feed?.id,
                    filterIndex = filterState.filter.index,
                    searchContent = filterState.searchContent,
                    dayKey = dayKey,
                ) in cachedKeys
            }
            .toSet()
    }

    fun openDailyBriefForDate(
        date: Date,
        dateLabel: String,
        scopeLabel: String,
        forceRegenerate: Boolean = false,
    ) {
        val flowState = flowUiState.value ?: return
        val filterState = flowState.pagerData.filterState
        val dayKey = formatDailyBriefDayKey(date)
        dailyBriefJob?.cancel()
        dailyBriefJob =
            viewModelScope.launch(ioDispatcher) {
                val accountId = accountService.getCurrentAccountId()
                val cacheKey =
                    buildDailyBriefCacheKey(
                        accountId = accountId,
                        groupId = filterState.group?.id,
                        feedId = filterState.feed?.id,
                        filterIndex = filterState.filter.index,
                        searchContent = filterState.searchContent,
                        dayKey = dayKey,
                    )

                if (!forceRegenerate) {
                    val cached = dailyBriefCacheStore.get(cacheKey)
                    if (cached != null) {
                        _dailyBriefUiState.value =
                            DailyBriefUiState(
                                isOpen = true,
                                date = date,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = cached.scopeLabel,
                                isLoading = false,
                                record = cached,
                                error = null,
                            )
                        return@launch
                    }
                }

                _dailyBriefUiState.value =
                    DailyBriefUiState(
                        isOpen = true,
                        date = date,
                        dayKey = dayKey,
                        dateLabel = dateLabel,
                        scopeLabel = scopeLabel,
                        isLoading = true,
                        loadingArticleCount = 0,
                        record = if (forceRegenerate) _dailyBriefUiState.value.record else null,
                        error = null,
                    )

                val articles = queryCurrentDateArticles(date)
                if (articles.isEmpty()) {
                    _dailyBriefUiState.update {
                        it.copy(
                            isLoading = false,
                            error = "该日期暂无可用于聚合的文章",
                        )
                    }
                    return@launch
                }

                val aiConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.DAILY_BRIEF)
                if (!aiConfig.isConfigured) {
                    _dailyBriefUiState.update {
                        it.copy(
                            isLoading = false,
                            error = "请先在 AI 设置中配置 API 地址与密钥",
                        )
                    }
                    return@launch
                }

                val candidates = selectDailyBriefCandidates(articles)
                _dailyBriefUiState.update {
                    it.copy(loadingArticleCount = candidates.size)
                }

                when (
                    val result =
                        aiDailyBriefRepository.generateDailyBrief(
                            baseUrl = aiConfig.baseUrl,
                            apiKey = aiConfig.apiKey,
                            model = aiConfig.effectiveModel,
                            dateLabel = dateLabel,
                            scopeLabel = scopeLabel,
                            candidates = candidates,
                        )
                ) {
                    is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                        val record =
                            DailyBriefRecord(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateMillis = date.time,
                                scopeLabel = scopeLabel,
                                generatedAtMillis = System.currentTimeMillis(),
                                totalArticleCount = articles.size,
                                analyzedArticleCount = candidates.size,
                                headline = result.data.headline,
                                topics = result.data.topics,
                                sourceArticles =
                                    candidates.map { candidate ->
                                        DailyBriefSourceArticle(
                                            articleId = candidate.articleId,
                                            title = candidate.title,
                                            feedName = candidate.feedName,
                                            link = candidate.link,
                                            publishedAtMillis = candidate.publishedAtMillis,
                                        )
                                    },
                                rawFallbackMarkdown = result.data.rawFallbackMarkdown,
                            )
                        dailyBriefCacheStore.put(record)
                        _dailyBriefUiState.update {
                            if (it.dayKey != dayKey) {
                                it
                            } else {
                                it.copy(
                                    isLoading = false,
                                    record = record,
                                    error = null,
                                )
                            }
                        }
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                        _dailyBriefUiState.update {
                            it.copy(
                                isLoading = false,
                                error = result.exception.message ?: "生成简报失败",
                            )
                        }
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                        _dailyBriefUiState.update {
                            it.copy(
                                isLoading = false,
                                error = result.exception.message ?: "网络请求失败",
                            )
                        }
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                        _dailyBriefUiState.update {
                            it.copy(
                                isLoading = false,
                                error = result.throwable.message ?: "未知错误",
                            )
                        }
                    }
                }
            }
    }

    fun closeDailyBriefSheet() {
        _dailyBriefUiState.update { it.copy(isOpen = false) }
    }

    suspend fun articleExists(articleId: String): Boolean =
        withContext(ioDispatcher) {
            rssService.get().findArticleById(articleId) != null
        }

    fun playDailyBriefWithTts(record: DailyBriefRecord, dateLabel: String) {
        val html = buildDailyBriefTtsHtml(record = record, dateLabel = dateLabel)
        val queueItem =
            TtsQueueItem(
                articleId = "$DAILY_BRIEF_TTS_ID_PREFIX${record.cacheKey}",
                title = "AI 每日简报 · $dateLabel",
                feedName = record.scopeLabel,
                publishedAtMillis = record.dateMillis,
                contentType = TtsQueueContentType.DailyBrief,
                summaryHtmlContent = html,
                estimatedDurationMs = charsToMs(htmlSegmentCharCounts(html).sum()),
            )
        ttsQueueController.playNow(queueItem, mode = TtsQueueMode.Commute)
    }

    private fun shouldSortAscending(filterState: FilterState): Boolean =
        filterState.filter.isUnread() && settingsProvider.settings.flowSortUnreadArticles.value

    private suspend fun queryCurrentDateArticles(date: Date): List<ArticleWithFeed> {
        val flowState = flowUiState.value ?: return emptyList()
        val filterState = flowState.pagerData.filterState
        val (start, end) = date.toLocalDayRange()
        return articleDao
            .queryArticleWithFeedByDateRange(
                accountId = accountService.getCurrentAccountId(),
                groupId = filterState.group?.id,
                feedId = filterState.feed?.id,
                filterIndex = filterState.filter.index,
                searchContent = filterState.searchContent?.trim()?.takeIf { it.isNotEmpty() },
                start = start,
                end = end,
                sortAscending = shouldSortAscending(filterState),
            ).map { articleWithFeed ->
                articleWithFeed.withPendingAiSummary(aiSummary = pendingAiSummary(articleWithFeed.article.id))
            }
    }

    private fun ArticleWithFeed.toDateSummaryQueueItemOrNull() =
        article.aiSummary
            ?.takeIf { it.isNotBlank() }
            ?.let { summary ->
                val summaryHtml =
                    buildSummaryHtmlContent(
                        title = article.title,
                        feedName = feed.name,
                        summary = summary,
                    )
                toSummaryQueueItem(
                    summaryHtmlContent = summaryHtml,
                    estimatedDurationMs = charsToMs(htmlSegmentCharCounts(summaryHtml).sum()),
                )
            }

    fun updateStarredStatus(articleId: String?, isStarred: Boolean) {
        applicationScope.launch(ioDispatcher) {
            if (articleId != null) {
                rssService.get().markAsStarred(articleId = articleId, isStarred = isStarred)
            }
        }
    }

    fun markAsReadFromListByDate(date: Date, isBefore: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            val items =
                articleListUseCase.itemSnapshotList
                    .filterIsInstance<ArticleFlowItem.Article>()
                    .map { it.articleWithFeed }
                    .filter {
                        if (isBefore) {
                            date > it.article.date && it.article.isUnread
                        } else {
                            date < it.article.date && it.article.isUnread
                        }
                    }
                    .distinctBy { it.article.id }

            diffMapHolder.updateDiff(articleWithFeed = items.toTypedArray(), isUnread = false)
        }
    }

    fun loadNextFeedOrGroup() {
        viewModelScope.launch {
            if (
                settingsProvider.settings.pullToSwitchFeed ==
                    PullToLoadNextFeedPreference.MarkAsReadAndLoadNextFeed
            ) {
                markAllAsRead()
            }
            flowUiState.value?.nextFilterState?.let { filterStateUseCase.updateFilterState(it) }
        }
    }

    fun markAllAsRead() {
        viewModelScope.launch {
            val items =
                articleListUseCase.itemSnapshotList.items
                    .filterIsInstance<ArticleFlowItem.Article>()
                    .map { it.articleWithFeed }

            diffMapHolder.updateDiff(articleWithFeed = items.toTypedArray(), isUnread = false)
        }
    }

    fun sync() {
        diffMapHolder.commitDiffsToDb()
        viewModelScope.launch {
            _isSyncingFlow.value = true
            val isSyncing = syncWorkerStatusFlow.value
            if (!isSyncing) {
                delay(1000L)
                if (syncWorkerStatusFlow.value == false) {
                    _isSyncingFlow.value = false
                }
            }
        }
        applicationScope.launch(ioDispatcher) {
            val filterState = filterStateUseCase.filterStateFlow.value
            val service = rssService.get()
            when (service) {
                is LocalRssService ->
                    service.doSyncOneTime(
                        feedId = filterState.feed?.id,
                        groupId = filterState.group?.id,
                    )

                is GoogleReaderRssService ->
                    service.doSyncOneTime(
                        feedId = filterState.feed?.id,
                        groupId = filterState.group?.id,
                    )

                else -> service.doSyncOneTime()
            }
        }
    }

    fun resetFilter() =
        filterStateUseCase.updateFilterState(feed = null, group = null, searchContent = null)

    fun changeFilter(filterState: FilterState) {
        filterStateUseCase.updateFilterState(
            filterState.feed,
            filterState.group,
            filterState.filter,
        )
    }

    fun inputSearchContent(content: String? = null) {
        if (content != filterStateUseCase.filterStateFlow.value.searchContent)
            filterStateUseCase.updateFilterState(searchContent = content)
    }

    private val _readingUiState = MutableStateFlow(ReadingUiState())
    val readingUiState: StateFlow<ReadingUiState> = _readingUiState.asStateFlow()

    private val _readerState: MutableStateFlow<ReaderState> = MutableStateFlow(ReaderState())
    val readerStateStateFlow = _readerState.asStateFlow()
    private val isAiSummaryCardVisible = MutableStateFlow(true)
    private val translationFocusIndex = MutableStateFlow(0)
    private var translationJob: Job? = null
    private var translationStateJob: Job? = null
    private var aiChatSessionJob: Job? = null
    private var initDataJob: Job? = null
    private var pendingAiSummaryFlushJob: Job? = null
    private val pendingListTranslationArticleIds = linkedSetOf<String>()
    private val listTranslationJobs = mutableMapOf<String, Job>()
    private val activeListTranslationArticleIds = mutableSetOf<String>()
    private val pendingAiSummaryWrites = LinkedHashMap<String, String>()

    private val currentArticle: Article?
        get() = readingUiState.value.articleWithFeed?.article

    private val currentFeed: Feed?
        get() = readingUiState.value.articleWithFeed?.feed

    fun initData(articleId: String, listIndex: Int? = null) {
        cancelPendingAiSummaryFlush()
        cancelTranslationJob()
        aiChatSessionJob?.cancel()
        aiChatSessionJob = null
        initDataJob?.cancel()
        initDataJob =
            viewModelScope.launch {
            val snapshotList = articleListUseCase.itemSnapshotList

            val itemByIndex =
                listIndex?.let { snapshotList.getOrNull(it) as? ArticleFlowItem.Article }

            val itemFromList =
                if (itemByIndex != null && itemByIndex.articleWithFeed.article.id != articleId) {
                    itemByIndex
                } else {
                    snapshotList.find { item ->
                        item is ArticleFlowItem.Article &&
                            item.articleWithFeed.article.id == articleId
                    } as? ArticleFlowItem.Article
                }

            val cachedItem = itemByIndex?.articleWithFeed ?: itemFromList?.articleWithFeed
            val item =
                cachedItem
                    ?: rssService.get().findArticleById(articleId)
                    ?: error("Article $articleId not found")

            if (diffMapHolder.checkIfUnread(item)) {
                diffMapHolder.updateDiff(item, isUnread = false)
            }
            openArticle(item)
            if (cachedItem != null) {
                val latestItem = rssService.get().findArticleById(articleId)
                if (latestItem != null && latestItem != item) {
                    refreshOpenedArticle(latestItem)
                }
            }
        }
    }

    fun clearReadingData() {
        cancelTranslationJob()
        translationStateJob?.cancel()
        translationStateJob = null
        aiChatSessionJob?.cancel()
        aiChatSessionJob = null
        initDataJob?.cancel()
        initDataJob = null
        _readingUiState.update { ReadingUiState() }
        _readerState.update { ReaderState() }
        schedulePendingAiSummaryFlush()
    }

    suspend fun ReaderState.renderContent(articleWithFeed: ArticleWithFeed): ReaderState {
        val contentState =
            if (articleWithFeed.feed.isFullContent) {
                val fullContent =
                    readerCacheHelper.readFullContent(articleWithFeed.article.id).getOrNull()
                if (fullContent != null) ReaderState.FullContent(fullContent)
                else {
                    renderFullContent()
                    ReaderState.Loading
                }
            } else ReaderState.Description(articleWithFeed.article.rawDescription)

        return copy(content = contentState)
    }

    fun renderDescriptionContent() {
        val content = currentArticle?.rawDescription ?: ""
        _readerState.update {
            it.copy(content = ReaderState.Description(content = content))
        }
        _readingUiState.update {
            if (it.isAiSummaryArticleTooShort && it.aiSummary == null) {
                it.copy(
                    isAiSummaryArticleTooShort = false,
                    hasAutoAiSummaryAttempted = false,
                    isAiSummaryExpanded = false,
                    shouldRenderAiSummaryInline = false,
                )
            } else {
                it
            }
        }
        syncTranslationStateForContent(content)
    }

    fun renderFullContent() {
        val fetchJob =
            viewModelScope.launch {
                readerCacheHelper
                    .readOrFetchFullContent(currentArticle!!)
                    .onSuccess { content ->
                        _readerState.update {
                            it.copy(content = ReaderState.FullContent(content = content))
                        }
                        _readingUiState.update {
                            if (it.isAiSummaryArticleTooShort && it.aiSummary == null) {
                                it.copy(
                                    isAiSummaryArticleTooShort = false,
                                    hasAutoAiSummaryAttempted = false,
                                    isAiSummaryExpanded = false,
                                    shouldRenderAiSummaryInline = false,
                                )
                            } else {
                                it
                            }
                        }
                        syncTranslationStateForContent(content)
                    }
                    .onFailure { th ->
                        _readerState.update {
                            it.copy(content = ReaderState.Error(th.message.toString()))
                        }
                    }
            }
        viewModelScope.launch {
            delay(100L)
            if (fetchJob.isActive) {
                setLoading()
            }
        }
    }

    fun updateReadStatus(isUnread: Boolean) {
        readingUiState.value.articleWithFeed?.let {
            diffMapHolder.updateDiff(it, isUnread = isUnread)
        }
        _readingUiState.update {
            it.copy(isUnread = diffMapHolder.checkIfUnread(it.articleWithFeed!!))
        }
    }

    fun updateStarredStatus(isStarred: Boolean) {
        applicationScope.launch(ioDispatcher) {
            _readingUiState.update { it.copy(isStarred = isStarred) }
            currentArticle?.let {
                rssService.get().markAsStarred(articleId = it.id, isStarred = isStarred)
            }
        }
    }

    private fun setLoading() {
        _readerState.update { it.copy(content = ReaderState.Loading) }
    }

    fun ReaderState.prefetchArticleId(): ReaderState {
        val items = articleListUseCase.itemSnapshotList
        val currentId = currentArticle?.id
        val index =
            items.indexOfFirst { item ->
                item is ArticleFlowItem.Article && item.articleWithFeed.article.id == currentId
            }
        var previousArticle: ReaderState.PrefetchResult? = null
        var nextArticle: ReaderState.PrefetchResult? = null

        if (index != -1 || currentId == null) {
            val prevIterator = items.listIterator(index)
            while (prevIterator.hasPrevious()) {
                val previousIndex = prevIterator.previousIndex()
                val prev = prevIterator.previous()
                if (prev is ArticleFlowItem.Article) {
                    previousArticle =
                        ReaderState.PrefetchResult(
                            articleId = prev.articleWithFeed.article.id,
                            index = previousIndex,
                        )
                    break
                }
            }
            val nextIterator = items.listIterator(index + 1)
            while (nextIterator.hasNext()) {
                val nextIndex = nextIterator.nextIndex()
                val next = nextIterator.next()
                if (
                    next is ArticleFlowItem.Article && next.articleWithFeed.article.id != currentId
                ) {
                    nextArticle =
                        ReaderState.PrefetchResult(
                            articleId = next.articleWithFeed.article.id,
                            index = nextIndex,
                        )
                    break
                }
            }
        }

        Timber.d("$previousArticle, $nextArticle, $listIndex")
        return copy(nextArticle = nextArticle, previousArticle = previousArticle, listIndex = index)
    }

    fun downloadImage(
        url: String,
        onSuccess: (Uri) -> Unit = {},
        onFailure: (Throwable) -> Unit = {},
    ) {
        viewModelScope.launch {
            imageDownloader.downloadImage(url).onSuccess(onSuccess).onFailure(onFailure)
        }
    }

    fun summarizeCurrentArticle() {
        requestAiSummary(SummaryTrigger.MANUAL)
    }

    fun autoSummarizeCurrentArticle() {
        requestAiSummary(SummaryTrigger.AUTO)
    }

    fun translateCurrentArticle() {
        requestTranslation(TranslationTrigger.MANUAL)
    }

    fun autoTranslateCurrentArticle() {
        requestTranslation(TranslationTrigger.AUTO)
    }

    private fun requestAiSummary(trigger: SummaryTrigger) {
        if (readingUiState.value.isAiSummaryLoading) return
        viewModelScope.launch {
            val articleId = currentArticle?.id ?: return@launch
            val currentState = readingUiState.value
            val articleContent =
                readerStateStateFlow.value.content.text?.takeIf { it.isNotBlank() }
                    ?: currentArticle?.rawDescription
                    ?: ""
            val settings = settingsProvider.settings
            val keepInlineVisible = currentState.shouldRenderAiSummaryInline
            val keepInlineExpanded = keepInlineVisible && currentState.isAiSummaryExpanded
            val isAutoTrigger = trigger == SummaryTrigger.AUTO

            if (isArticleTooShortForAiSummary(articleContent, settings.aiSummaryMinLength.value)) {
                updateAiSummaryStateIfCurrent(articleId) { state ->
                    state.copy(
                        isAiSummaryLoading = false,
                        isAiSummaryInlineLoading = false,
                        aiSummaryError = null,
                        isAiSummaryArticleTooShort = true,
                        shouldRenderAiSummaryInline = true,
                        isAiSummaryExpanded = true,
                        shouldShowAiSummaryReadyPrompt = false,
                        hasAutoAiSummaryAttempted =
                            state.hasAutoAiSummaryAttempted || isAutoTrigger,
                        aiSummaryTooShortToastNonce =
                            if (!isAutoTrigger && !isAiSummaryCardVisible.value) {
                                state.aiSummaryTooShortToastNonce + 1L
                            } else {
                                state.aiSummaryTooShortToastNonce
                            },
                    )
                }
                return@launch
            }

            _readingUiState.update {
                it.copy(
                    isAiSummaryLoading = true,
                    isAiSummaryInlineLoading = keepInlineExpanded,
                    aiSummaryError = null,
                    isAiSummaryArticleTooShort = false,
                    isAiSummaryExpanded = keepInlineExpanded,
                    shouldShowAiSummaryReadyPrompt = false,
                    hasAutoAiSummaryAttempted = it.hasAutoAiSummaryAttempted || isAutoTrigger,
                )
            }

            val summaryConfig = settings.resolveAiConfig(AiFeatureScene.SUMMARY)
            if (!summaryConfig.isConfigured) {
                updateAiSummaryStateIfCurrent(articleId) { state ->
                    state.copy(
                        isAiSummaryLoading = false,
                        isAiSummaryInlineLoading = false,
                        aiSummaryError =
                            if (isAutoTrigger) null else "Please configure API URL and key first",
                    )
                }
                return@launch
            }

            val result = aiSummaryRepository.summarizeArticle(
                baseUrl = summaryConfig.baseUrl,
                apiKey = summaryConfig.apiKey,
                model = summaryConfig.effectiveModel,
                prompt = resolveAiSummarizationPrompt(settings.aiSummarizationPrompt.value),
                articleContent = articleContent
            )

            when (result) {
                is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                    rememberPendingAiSummary(articleId = articleId, aiSummary = result.data)
                    val updatedArticleWithFeed =
                        readingUiState.value.articleWithFeed?.copy(
                            article = (currentArticle ?: return@launch).copy(aiSummary = result.data)
                        )
                    updateAiSummaryStateIfCurrent(articleId) { state ->
                        val shouldExpandInlineSummary = isAiSummaryCardVisible.value
                        state.copy(
                            articleWithFeed = updatedArticleWithFeed,
                            aiSummary = result.data,
                            isAiSummaryLoading = false,
                            isAiSummaryInlineLoading = false,
                            aiSummaryError = null,
                            isAiSummaryExpanded = shouldExpandInlineSummary,
                            shouldRenderAiSummaryInline = shouldExpandInlineSummary,
                            shouldShowAiSummaryReadyPrompt = !shouldExpandInlineSummary,
                        )
                    }
                }
                is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                    updateAiSummaryStateIfCurrent(articleId) { state ->
                        state.copy(
                            isAiSummaryLoading = false,
                            isAiSummaryInlineLoading = false,
                            aiSummaryError =
                                if (isAutoTrigger) null
                                else result.exception.message ?: "Business error",
                        )
                    }
                }
                is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                    updateAiSummaryStateIfCurrent(articleId) { state ->
                        state.copy(
                            isAiSummaryLoading = false,
                            isAiSummaryInlineLoading = false,
                            aiSummaryError =
                                if (isAutoTrigger) null
                                else result.exception.message ?: "Network error",
                        )
                    }
                }
                is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                    updateAiSummaryStateIfCurrent(articleId) { state ->
                        state.copy(
                            isAiSummaryLoading = false,
                            isAiSummaryInlineLoading = false,
                            aiSummaryError =
                                if (isAutoTrigger) null
                                else result.throwable.message ?: "Unknown error",
                        )
                    }
                }
            }
        }
    }

    private fun updateAiSummaryStateIfCurrent(
        articleId: String,
        transform: (ReadingUiState) -> ReadingUiState,
    ) {
        _readingUiState.update { state ->
            if (state.articleWithFeed?.article?.id != articleId) state else transform(state)
        }
    }

    private fun requestTranslation(trigger: TranslationTrigger) {
        if (translationJob?.isActive == true || readingUiState.value.isTranslationLoading) return
        val job =
            viewModelScope.launch {
            if (currentFeed?.isTranslationEnabled != true) return@launch
            val articleId = currentArticle?.id ?: return@launch
            val article = currentArticle ?: return@launch
            val content = readerStateStateFlow.value.content.text?.takeIf { it.isNotBlank() }
                ?: article.rawDescription
            val blocks = ArticleContentBlockParser.parse(content = content, baseUrl = article.link)
            val eligibleBlocks = ArticleContentBlockParser.translationSourcePayload(blocks)
            if (eligibleBlocks.isEmpty()) return@launch
            val translatableCount = translatableBlockCount(blocks)
            val sourceHash = ArticleContentBlockParser.translationSourceHash(blocks)
            val isAutoTrigger = trigger == TranslationTrigger.AUTO
            val storedTranslations =
                if (article.translationSourceHash == sourceHash) {
                    decodeStoredTranslationBlocks(article.translationBlocksZh)
                } else {
                    emptyList()
                }
            val existingTranslations =
                selectTranslationsForCurrentBlocks(blocks = blocks, storedBlocks = storedTranslations)
            val storedExtraTranslations =
                selectExtraTranslations(blocks = blocks, storedBlocks = storedTranslations)
            val existingTranslatedCount =
                translatedBlockCount(blocks, existingTranslations.map { it.id }.toSet())

            if (
                isAutoTrigger &&
                    existingTranslatedCount == translatableCount
            ) {
                if (!isTranslationRequestCurrent(articleId)) return@launch
                _readingUiState.update {
                    it.copy(
                        translatedContentBlocks =
                            serializeTranslatedBlocks(storedExtraTranslations + existingTranslations),
                        shouldRenderTranslationInline = true,
                        hasAutoTranslationAttempted = true,
                        translatedBlockCount = existingTranslatedCount,
                        translatableBlockCount = translatableCount,
                    )
                }
                return@launch
            }

            if (!isTranslationRequestCurrent(articleId)) return@launch
            _readingUiState.update {
                it.copy(
                    isTranslationLoading = true,
                    isTranslationInlineLoading = it.shouldRenderTranslationInline,
                    translationError = null,
                    hasAutoTranslationAttempted = it.hasAutoTranslationAttempted || isAutoTrigger,
                    translatedBlockCount = existingTranslatedCount,
                    translatableBlockCount = translatableCount,
                )
            }

            val settings = settingsProvider.settings
            val translationConfig = settings.resolveAiConfig(AiFeatureScene.TRANSLATION)
            if (!translationConfig.isConfigured) {
                _readingUiState.update {
                    it.copy(
                        isTranslationLoading = false,
                        isTranslationInlineLoading = false,
                        translationError =
                            if (isAutoTrigger) null else "Please configure API URL and key first",
                    )
                }
                return@launch
            }

            val accumulatedTranslations = existingTranslations.associateBy { it.id }.toMutableMap()
            while (true) {
                if (!isTranslationRequestCurrent(articleId)) return@launch
                val nextBatch =
                    buildPrioritizedTranslationBatch(
                        blocks = blocks,
                        translatedBlockIds = accumulatedTranslations.keys,
                        preferredStartIndex = translationFocusIndex.value,
                    )
                if (nextBatch.isEmpty()) break

                when (
                    val result =
                        aiTranslationRepository.translateBlocks(
                            baseUrl = translationConfig.baseUrl,
                            apiKey = translationConfig.apiKey,
                            model = translationConfig.effectiveModel,
                            prompt = resolveAiTranslationPrompt(settings.aiTranslationPrompt.value),
                            sourceBlocks = nextBatch,
                        )
                ) {
                    is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                        if (!isTranslationRequestCurrent(articleId)) return@launch
                        result.data.forEach { accumulatedTranslations[it.id] = it }
                        val mergedTranslations =
                            storedExtraTranslations + blocks.mapNotNull { block -> accumulatedTranslations[block.id] }
                        val serializedTranslation = serializeTranslatedBlocks(mergedTranslations)
                            ?: return@launch
                        val translatedCount =
                            translatedBlockCount(blocks, accumulatedTranslations.keys)
                        articleDao.updateTranslation(
                            articleId = articleId,
                            translationBlocksZh = serializedTranslation,
                            translationSourceHash = sourceHash,
                        )
                        val updatedArticle =
                            (readingUiState.value.articleWithFeed?.article ?: article).copy(
                                translationBlocksZh = serializedTranslation,
                                translationSourceHash = sourceHash,
                            )
                        _readingUiState.update {
                            if (it.articleWithFeed?.article?.id != articleId) {
                                return@update it
                            }
                            it.copy(
                                articleWithFeed =
                                    it.articleWithFeed?.copy(article = updatedArticle),
                                translatedContentBlocks = serializedTranslation,
                                shouldRenderTranslationInline = true,
                                translationError = null,
                                translatedBlockCount = translatedCount,
                                translatableBlockCount = translatableCount,
                            )
                        }
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                        _readingUiState.update {
                            it.copy(
                                isTranslationLoading = false,
                                isTranslationInlineLoading = false,
                                translationError = result.exception.message ?: "Business error",
                            )
                        }
                        return@launch
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                        _readingUiState.update {
                            it.copy(
                                isTranslationLoading = false,
                                isTranslationInlineLoading = false,
                                translationError = result.exception.message ?: "Network error",
                            )
                        }
                        return@launch
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                        _readingUiState.update {
                            it.copy(
                                isTranslationLoading = false,
                                isTranslationInlineLoading = false,
                                translationError = result.throwable.message ?: "Unknown error",
                            )
                        }
                        return@launch
                    }
                }
            }
            if (!isTranslationRequestCurrent(articleId)) return@launch
            val serializedTranslation =
                serializeTranslatedBlocks(
                    storedExtraTranslations + blocks.mapNotNull { block -> accumulatedTranslations[block.id] }
                )
            _readingUiState.update {
                it.copy(
                    isTranslationLoading = false,
                    isTranslationInlineLoading = false,
                    translationError = null,
                    translatedContentBlocks = serializedTranslation,
                    shouldRenderTranslationInline = accumulatedTranslations.isNotEmpty(),
                    translatedBlockCount = translatedBlockCount(blocks, accumulatedTranslations.keys),
                    translatableBlockCount = translatableCount,
                )
            }
        }
        translationJob = job
        job.invokeOnCompletion {
            if (translationJob === job) {
                translationJob = null
            }
        }
    }

    private fun syncTranslationStateForContent(content: String) {
        translationStateJob?.cancel()
        if (currentFeed?.isTranslationEnabled != true) {
            _readingUiState.update {
                it.copy(
                    translatedContentBlocks = null,
                    shouldRenderTranslationInline = false,
                    translatedBlockCount = 0,
                    translatableBlockCount = 0,
                )
            }
            return
        }
        val article = currentArticle ?: return
        val articleId = article.id
        val job =
            viewModelScope.launch {
                val translationState =
                    withContext(ioDispatcher) {
                        translationContentStateForContent(content = content, article = article)
                    }
                _readingUiState.update {
                    if (it.articleWithFeed?.article?.id != articleId) {
                        it
                    } else {
                        it.copy(
                            translatedContentBlocks = translationState.payload,
                            shouldRenderTranslationInline = translationState.payload != null,
                            translatedBlockCount = translationState.translatedBlockCount,
                            translatableBlockCount = translationState.translatableBlockCount,
                        )
                    }
                }
            }
        translationStateJob = job
        job.invokeOnCompletion {
            if (translationStateJob === job) {
                translationStateJob = null
            }
        }
    }

    private suspend fun openArticle(item: ArticleWithFeed) {
        val articleWithPendingSummary = item.withPendingAiSummary(aiSummary = pendingAiSummary(item.article.id))
        _readingUiState.update {
            it.copy(
                articleWithFeed = articleWithPendingSummary,
                isStarred = articleWithPendingSummary.article.isStarred,
                isUnread = false,
                aiSummary = articleWithPendingSummary.article.aiSummary,
                isAiSummaryLoading = false,
                isAiSummaryInlineLoading = false,
                aiSummaryError = null,
                isAiSummaryArticleTooShort = false,
                aiSummaryTooShortToastNonce = 0L,
                isAiSummaryExpanded = articleWithPendingSummary.article.aiSummary != null,
                shouldRenderAiSummaryInline = articleWithPendingSummary.article.aiSummary != null,
                shouldShowAiSummaryReadyPrompt = false,
                hasAutoAiSummaryAttempted = false,
                translatedContentBlocks = null,
                isTranslationLoading = false,
                isTranslationInlineLoading = false,
                translationError = null,
                shouldRenderTranslationInline = false,
                hasAutoTranslationAttempted = false,
                translatedBlockCount = 0,
                translatableBlockCount = 0,
                isAiChatSheetOpen = false,
                aiChatMessages = emptyList(),
                isAiChatSending = false,
                aiChatError = null,
                aiChatSelectedSnippet = null,
                includeFullContentInAiChat = false,
            )
        }
        _readerState.update {
            it.copy(
                    articleId = articleWithPendingSummary.article.id,
                    feedName = articleWithPendingSummary.feed.name,
                    title = articleWithPendingSummary.article.title,
                    author = articleWithPendingSummary.article.author,
                    link = articleWithPendingSummary.article.link,
                    publishedDate = articleWithPendingSummary.article.date,
                )
                .prefetchArticleId()
                .renderContent(articleWithPendingSummary)
        }
        syncTranslationStateForContent(
            _readerState.value.content.text ?: articleWithPendingSummary.article.rawDescription
        )
    }

    private fun refreshOpenedArticle(item: ArticleWithFeed) {
        val articleWithPendingSummary = item.withPendingAiSummary(aiSummary = pendingAiSummary(item.article.id))
        val articleId = articleWithPendingSummary.article.id
        _readingUiState.update {
            if (it.articleWithFeed?.article?.id != articleId) {
                it
            } else {
                it.copy(
                    articleWithFeed = articleWithPendingSummary,
                    isStarred = articleWithPendingSummary.article.isStarred,
                    aiSummary = articleWithPendingSummary.article.aiSummary,
                )
            }
        }
        _readerState.update {
            if (it.articleId != articleId) {
                it
            } else {
                it.copy(
                    feedName = articleWithPendingSummary.feed.name,
                    title = articleWithPendingSummary.article.title,
                    author = articleWithPendingSummary.article.author,
                    link = articleWithPendingSummary.article.link,
                    publishedDate = articleWithPendingSummary.article.date,
                )
            }
        }
        syncTranslationStateForContent(
            _readerState.value.content.text ?: articleWithPendingSummary.article.rawDescription
        )
    }

    private fun translationContentStateForContent(
        content: String,
        article: Article,
    ): TranslationContentState {
        val blocks = ArticleContentBlockParser.parse(content = content, baseUrl = article.link)
        val translatableCount = translatableBlockCount(blocks)
        if (
            article.translationBlocksZh.isNullOrBlank() || article.translationSourceHash.isNullOrBlank()
        ) {
            return TranslationContentState(
                payload = null,
                translatedBlockCount = 0,
                translatableBlockCount = translatableCount,
            )
        }
        val sourceHash = ArticleContentBlockParser.translationSourceHash(blocks)
        if (article.translationSourceHash != sourceHash) {
            return TranslationContentState(
                payload = null,
                translatedBlockCount = 0,
                translatableBlockCount = translatableCount,
            )
        }
        val storedBlocks = decodeStoredTranslationBlocks(article.translationBlocksZh)
        val storedTranslations =
            selectTranslationsForCurrentBlocks(blocks = blocks, storedBlocks = storedBlocks)
        val storedExtraTranslations =
            selectExtraTranslations(blocks = blocks, storedBlocks = storedBlocks)
        val translatedCount =
            translatedBlockCount(blocks, storedTranslations.map { it.id }.toSet())
        return TranslationContentState(
            payload = serializeTranslatedBlocks(storedExtraTranslations + storedTranslations),
            translatedBlockCount = translatedCount,
            translatableBlockCount = translatableCount,
        )
    }

    private fun currentArticleContent(): String =
        when (val contentState = readerStateStateFlow.value.content) {
            is ReaderState.Description -> contentState.content
            is ReaderState.FullContent -> contentState.content
            is ReaderState.Error,
            ReaderState.Loading -> currentArticle?.rawDescription ?: ""
        }

    fun openAiChatSheet(selectedSnippet: String?) {
        val articleId = currentArticle?.id ?: return
        val normalizedSnippet = selectedSnippet?.trim()?.takeIf(String::isNotEmpty)
        _readingUiState.update {
            it.copy(
                isAiChatSheetOpen = true,
                aiChatSelectedSnippet = normalizedSnippet,
                aiChatError = null,
            )
        }
        aiChatSessionJob?.cancel()
        val job =
            viewModelScope.launch(ioDispatcher) {
                val session = aiChatSessionRepository.querySession(articleId)
                _readingUiState.update {
                    if (it.articleWithFeed?.article?.id != articleId || !it.isAiChatSheetOpen) {
                        it
                    } else {
                        it.copy(
                            aiChatMessages = session?.messages.orEmpty(),
                            includeFullContentInAiChat =
                                session?.session?.includeFullContent ?: false,
                            aiChatSelectedSnippet = normalizedSnippet,
                            isAiChatSending = false,
                            aiChatError = null,
                        )
                    }
                }
            }
        aiChatSessionJob = job
        job.invokeOnCompletion {
            if (aiChatSessionJob === job) {
                aiChatSessionJob = null
            }
        }
    }

    suspend fun prepareMarkdownExportInput(): me.ash.reader.ui.page.home.reading.ArticleMarkdownExportInput? =
        withContext(ioDispatcher) {
            val state = readingUiState.value
            val articleWithFeed = state.articleWithFeed ?: return@withContext null
            val article = articleWithFeed.article
            val chatMessages =
                aiChatSessionRepository.querySession(article.id)?.messages.orEmpty()
            val htmlContent =
                currentArticleContent().takeIf { it.isNotBlank() } ?: article.rawDescription
            val resolvedSummary =
                state.aiSummary ?: pendingAiSummary(article.id) ?: article.aiSummary
            val resolvedTranslationJson =
                state.translatedContentBlocks ?: article.translationBlocksZh
            me.ash.reader.ui.page.home.reading.ArticleMarkdownExportInput(
                title = article.title,
                feedName = articleWithFeed.feed.name,
                author = article.author,
                link = article.link,
                publishedAt = article.date,
                isStarred = state.isStarred,
                aiSummary = resolvedSummary,
                htmlContent = htmlContent,
                translatedBlocksJson = resolvedTranslationJson,
                translationSourceHash = article.translationSourceHash,
                chatMessages = chatMessages,
            )
        }

    fun clearAiChatSelectedSnippet() {
        _readingUiState.update { it.copy(aiChatSelectedSnippet = null) }
    }

    fun closeAiChatSheet() {
        _readingUiState.update { it.copy(isAiChatSheetOpen = false, aiChatError = null) }
    }

    fun clearAiChatHistory() {
        if (readingUiState.value.isAiChatSending) return
        val articleId = currentArticle?.id ?: return
        viewModelScope.launch(ioDispatcher) {
            aiChatSessionRepository.clearMessages(articleId)
            _readingUiState.update {
                it.copy(
                    aiChatMessages = emptyList(),
                    aiChatError = null,
                )
            }
        }
    }

    fun updateAiChatIncludeFullContent(enabled: Boolean) {
        val articleId = currentArticle?.id ?: return
        _readingUiState.update { it.copy(includeFullContentInAiChat = enabled) }
        viewModelScope.launch(ioDispatcher) {
            aiChatSessionRepository.upsertSession(
                articleId = articleId,
                includeFullContent = enabled,
            )
        }
    }

    fun sendAiChatMessage(question: String) {
        enqueueAiChatMessage(
            question = question,
            contextType = AI_CHAT_CONTEXT_MANUAL,
        )
    }

    fun sendAiChatQuickAction(action: AiChatQuickAction) {
        val hasSelection = !readingUiState.value.aiChatSelectedSnippet.isNullOrBlank()
        if (action == AiChatQuickAction.ExplainSelection && !hasSelection) return
        enqueueAiChatMessage(
            question = buildAiChatQuickQuestion(action = action, hasSelection = hasSelection),
            contextType = contextTypeForQuickAction(action),
        )
    }

    private fun enqueueAiChatMessage(
        question: String,
        contextType: String,
    ) {
        if (readingUiState.value.isAiChatSending) return
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) return
        val articleWithFeed = readingUiState.value.articleWithFeed ?: return
        val articleId = articleWithFeed.article.id
        val settings = settingsProvider.settings
        val includeFullContent = readingUiState.value.includeFullContentInAiChat
        val selectedSnippet = readingUiState.value.aiChatSelectedSnippet
        val existingMessages = readingUiState.value.aiChatMessages

        viewModelScope.launch {
            aiChatSessionRepository.upsertSession(
                articleId = articleId,
                includeFullContent = includeFullContent,
            )
            val userMessage =
                aiChatSessionRepository.appendMessage(
                    articleId = articleId,
                    role = AI_CHAT_ROLE_USER,
                    content = trimmedQuestion,
                    contextType = contextType,
                )
            _readingUiState.update {
                if (it.articleWithFeed?.article?.id != articleId) {
                    it
                } else {
                    it.copy(
                        aiChatMessages = it.aiChatMessages + userMessage,
                        isAiChatSending = true,
                        aiChatError = null,
                    )
                }
            }

            val chatConfig = settings.resolveAiConfig(AiFeatureScene.CHAT)
            if (!chatConfig.isConfigured) {
                _readingUiState.update {
                    if (it.articleWithFeed?.article?.id != articleId) {
                        it
                    } else {
                        it.copy(
                            isAiChatSending = false,
                            aiChatError = "Please configure API URL and key first",
                        )
                    }
                }
                return@launch
            }

            when (
                val result =
                    aiChatRepository.requestReply(
                        baseUrl = chatConfig.baseUrl,
                        apiKey = chatConfig.apiKey,
                        model = chatConfig.effectiveModel,
                        prompt = resolveAiChatPrompt(settings.aiChatPrompt.value),
                        articleTitle = articleWithFeed.article.title,
                        feedName = articleWithFeed.feed.name,
                        articleLink = articleWithFeed.article.link,
                        articleContent = currentArticleContent(),
                        includeFullContent = includeFullContent,
                        selectedSnippet = selectedSnippet,
                        history = existingMessages,
                        userQuestion = trimmedQuestion,
                    )
            ) {
                is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                    val assistantMessage =
                        aiChatSessionRepository.appendMessage(
                            articleId = articleId,
                            role = AI_CHAT_ROLE_ASSISTANT,
                            content = result.data,
                            contextType = contextType,
                        )
                    aiChatSessionRepository.upsertSession(
                        articleId = articleId,
                        includeFullContent = includeFullContent,
                    )
                    _readingUiState.update {
                        if (it.articleWithFeed?.article?.id != articleId) {
                            it
                        } else {
                            it.copy(
                                aiChatMessages = it.aiChatMessages + assistantMessage,
                                isAiChatSending = false,
                                aiChatError = null,
                            )
                        }
                    }
                }

                is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                    _readingUiState.update {
                        if (it.articleWithFeed?.article?.id != articleId) {
                            it
                        } else {
                            it.copy(
                                isAiChatSending = false,
                                aiChatError = result.exception.message ?: "Business error",
                            )
                        }
                    }
                }

                is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                    _readingUiState.update {
                        if (it.articleWithFeed?.article?.id != articleId) {
                            it
                        } else {
                            it.copy(
                                isAiChatSending = false,
                                aiChatError = result.exception.message ?: "Network error",
                            )
                        }
                    }
                }

                is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                    _readingUiState.update {
                        if (it.articleWithFeed?.article?.id != articleId) {
                            it
                        } else {
                            it.copy(
                                isAiChatSending = false,
                                aiChatError = result.throwable.message ?: "Unknown error",
                            )
                        }
                    }
                }
            }
        }
    }

    fun toggleAiSummaryExpanded() {
        if (readingUiState.value.aiSummary == null && readingUiState.value.isAiSummaryLoading) {
            return
        }
        if (readingUiState.value.isAiSummaryArticleTooShort) {
            _readingUiState.update {
                it.copy(isAiSummaryExpanded = !it.isAiSummaryExpanded)
            }
            return
        }
        if (readingUiState.value.aiSummary == null && !readingUiState.value.isAiSummaryLoading) {
            requestAiSummary(SummaryTrigger.MANUAL)
            return
        }
        _readingUiState.update {
            it.copy(isAiSummaryExpanded = !it.isAiSummaryExpanded)
        }
    }

    fun showAiSummaryFromPrompt() {
        _readingUiState.update {
            it.copy(
                shouldShowAiSummaryReadyPrompt = false,
                shouldRenderAiSummaryInline = true,
                isAiSummaryExpanded = true,
            )
        }
    }

    fun clearHiddenAiSummaryError() {
        _readingUiState.update {
            if (it.shouldRenderAiSummaryInline) it else it.copy(aiSummaryError = null)
        }
    }

    fun clearHiddenTranslationError() {
        _readingUiState.update {
            if (it.shouldRenderTranslationInline) it else it.copy(translationError = null)
        }
    }

    fun clearTranslationError() {
        _readingUiState.update { it.copy(translationError = null) }
    }

    fun updateTranslationFocusIndex(index: Int) {
        translationFocusIndex.value = index.coerceAtLeast(0)
    }

    fun updateListTranslationTargets(feed: Feed?, articleIds: List<String>) {
        if (feed?.isTranslationEnabled != true || feed.isBrowser) {
            clearListTranslationTargets(cancelActive = true)
            return
        }
        pendingListTranslationArticleIds.clear()
        pendingListTranslationArticleIds.addAll(
            articleIds.distinct().filter { it !in activeListTranslationArticleIds }
        )
        ensureListTranslationJobs()
    }

    fun updateAiSummaryCardVisible(isVisible: Boolean) {
        isAiSummaryCardVisible.value = isVisible
    }

    private fun cancelTranslationJob() {
        translationJob?.cancel()
        translationJob = null
    }

    private fun rememberPendingAiSummary(articleId: String, aiSummary: String) {
        synchronized(pendingAiSummaryWrites) { pendingAiSummaryWrites[articleId] = aiSummary }
    }

    private fun pendingAiSummary(articleId: String): String? =
        synchronized(pendingAiSummaryWrites) { pendingAiSummaryWrites[articleId] }

    private fun cancelPendingAiSummaryFlush() {
        pendingAiSummaryFlushJob?.cancel()
        pendingAiSummaryFlushJob = null
    }

    private fun schedulePendingAiSummaryFlush() {
        val hasPendingEntries = synchronized(pendingAiSummaryWrites) { pendingAiSummaryWrites.isNotEmpty() }
        if (!hasPendingEntries) return
        cancelPendingAiSummaryFlush()
        pendingAiSummaryFlushJob =
            applicationScope.launch(ioDispatcher) {
                delay(PENDING_AI_SUMMARY_FLUSH_DELAY_MILLIS)
                flushPendingAiSummaries()
            }
    }

    private suspend fun flushPendingAiSummaries() {
        val snapshot = synchronized(pendingAiSummaryWrites) { pendingAiSummaryWrites.toMap() }
        snapshot.forEach { (articleId, aiSummary) ->
            runCatching {
                articleDao.updateAiSummary(articleId = articleId, aiSummary = aiSummary)
            }.onFailure {
                Timber.tag(TAG).w(it, "Failed to flush pending AI summary for %s", articleId)
            }.onSuccess {
                synchronized(pendingAiSummaryWrites) {
                    if (pendingAiSummaryWrites[articleId] == aiSummary) {
                        pendingAiSummaryWrites.remove(articleId)
                    }
                }
            }
        }
    }

    private fun clearListTranslationTargets(cancelActive: Boolean) {
        pendingListTranslationArticleIds.clear()
        if (cancelActive) {
            listTranslationJobs.values.forEach { it.cancel() }
            listTranslationJobs.clear()
            activeListTranslationArticleIds.clear()
        }
    }

    private fun ensureListTranslationJobs() {
        while (
            pendingListTranslationArticleIds.isNotEmpty() &&
                activeListTranslationArticleIds.size < MAX_LIST_TRANSLATION_CONCURRENCY
        ) {
            val nextArticleId = pendingListTranslationArticleIds.firstOrNull() ?: break
            pendingListTranslationArticleIds.remove(nextArticleId)
            activeListTranslationArticleIds += nextArticleId
            val job =
                viewModelScope.launch {
                    translateArticleFromList(nextArticleId)
                }
            listTranslationJobs[nextArticleId] = job
            job.invokeOnCompletion {
                listTranslationJobs.remove(nextArticleId)
                activeListTranslationArticleIds.remove(nextArticleId)
                ensureListTranslationJobs()
            }
        }
    }

    private fun isTranslationRequestCurrent(articleId: String): Boolean {
        return currentArticle?.id == articleId &&
            readerStateStateFlow.value.articleId == articleId &&
            readingUiState.value.articleWithFeed?.article?.id == articleId
    }

    override fun onCleared() {
        cancelPendingAiSummaryFlush()
        applicationScope.launch(ioDispatcher) { flushPendingAiSummaries() }
        super.onCleared()
    }

    private fun serializeTranslatedBlocks(
        blocks: List<me.ash.reader.domain.repository.TranslatedArticleBlock>,
    ): String? = blocks.takeIf { it.isNotEmpty() }?.let { Gson().toJson(it) }

    private suspend fun translateArticleFromList(articleId: String) {
        if (currentArticle?.id == articleId && (translationJob?.isActive == true || readingUiState.value.isTranslationLoading)) {
            return
        }
        val articleWithFeed = rssService.get().findArticleById(articleId) ?: return
        if (!articleWithFeed.feed.isTranslationEnabled || articleWithFeed.feed.isBrowser) return

        val settings = settingsProvider.settings
        val translationConfig = settings.resolveAiConfig(AiFeatureScene.TRANSLATION)
        if (!translationConfig.isConfigured) return

        val content =
            if (articleWithFeed.feed.isFullContent) {
                readerCacheHelper.readFullContent(articleId).getOrNull()?.takeIf { it.isNotBlank() }
            } else {
                articleWithFeed.article.rawDescription
            } ?: return

        val blocks =
            ArticleContentBlockParser.parse(
                content = content,
                baseUrl = articleWithFeed.article.link,
            )
        val eligibleBlocks = ArticleContentBlockParser.translationSourcePayload(blocks)
        if (eligibleBlocks.isEmpty()) return

        val sourceHash = ArticleContentBlockParser.translationSourceHash(blocks)
        val existingTranslations =
            if (articleWithFeed.article.translationSourceHash == sourceHash) {
                decodeStoredTranslationBlocks(articleWithFeed.article.translationBlocksZh)
            } else {
                emptyList()
            }

        val nextBatch =
            buildListTranslationSourceBlocks(
                articleTitle = articleWithFeed.article.title,
                blocks = blocks,
            ).filter { sourceBlock ->
                existingTranslations.none { it.id == sourceBlock.id }
            }
        if (nextBatch.isEmpty()) return

        when (
            val result =
                aiTranslationRepository.translateBlocks(
                    baseUrl = translationConfig.baseUrl,
                    apiKey = translationConfig.apiKey,
                    model = translationConfig.effectiveModel,
                    prompt = resolveAiTranslationPrompt(settings.aiTranslationPrompt.value),
                    sourceBlocks = nextBatch,
                )
        ) {
            is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                val mergedTranslations =
                    (existingTranslations + result.data)
                        .associateBy { it.id }
                        .values
                        .toList()
                val serializedTranslation = serializeTranslatedBlocks(mergedTranslations) ?: return
                articleDao.updateTranslation(
                    articleId = articleId,
                    translationBlocksZh = serializedTranslation,
                    translationSourceHash = sourceHash,
                )
            }
            else -> return
        }
    }

    fun addArticleToPlaylist(articleWithFeed: ArticleWithFeed) {
        ttsQueueController.enqueue(articleWithFeed.toQueueItem())
    }

    fun playArticleNow(articleWithFeed: ArticleWithFeed) {
        val item = articleWithFeed.toQueueItem()
        if (
            ttsQueueState.value.mode == TtsQueueMode.Normal &&
            ttsQueueState.value.currentArticleId == item.articleId &&
            ttsQueueState.value.playbackState != TtsQueuePlaybackState.Reading
        ) {
            ttsQueueController.resumeCurrent()
        } else {
            ttsQueueController.playNow(item, TtsQueueMode.Normal)
        }
    }

    fun toggleCurrentArticleEmbeddedAudio(audioUrl: String, audioTitle: String? = null) {
        val articleWithFeed = readingUiState.value.articleWithFeed ?: return
        val item = articleWithFeed.toAudioQueueItem(audioUrl = audioUrl, audioTitle = audioTitle)
        val activeState = ttsQueueState.value
        val isSameActiveTrack =
            activeState.mode == TtsQueueMode.Audio &&
                activeState.currentArticleId == item.articleId &&
                activeState.currentItem?.audioUrl == audioUrl
        if (
            isSameActiveTrack &&
            (activeState.playbackState == TtsQueuePlaybackState.Reading ||
                activeState.playbackState == TtsQueuePlaybackState.Preparing)
        ) {
            ttsQueueController.pause()
        } else if (isSameActiveTrack) {
            ttsQueueController.resumeCurrent()
        } else {
            val audioState = audioQueueState.value
            val hasMatchingAudio =
                audioState.items.any {
                    it.articleId == item.articleId && it.audioUrl == audioUrl
                } ||
                    (audioState.standaloneCurrentItem?.articleId == item.articleId &&
                        audioState.standaloneCurrentItem.audioUrl == audioUrl)
            val savedPositionMs =
                if (hasMatchingAudio) {
                    audioState.bookmarks[item.articleId]?.positionMs ?: 0L
                } else {
                    mediaProgressStore.getPositionMs(item.articleId, audioUrl)
                }
            ttsQueueController.playAudioAt(item, savedPositionMs)
        }
    }

    fun seekCurrentArticleEmbeddedAudio(
        audioUrl: String,
        positionMs: Long,
        audioTitle: String? = null,
        autoPlay: Boolean = false,
    ) {
        val articleWithFeed = readingUiState.value.articleWithFeed ?: return
        val item = articleWithFeed.toAudioQueueItem(audioUrl = audioUrl, audioTitle = audioTitle)
        val activeState = ttsQueueState.value
        val isSameActiveTrack =
            activeState.mode == TtsQueueMode.Audio &&
                activeState.currentArticleId == item.articleId &&
                activeState.currentItem?.audioUrl == audioUrl
        if (isSameActiveTrack && !autoPlay) {
            ttsQueueController.seekCurrentAudio(positionMs)
        } else if (!autoPlay) {
            ttsQueueController.updateAudioBookmark(item, positionMs)
        } else {
            ttsQueueController.playAudioAt(item, positionMs)
        }
    }

    fun skipCurrentArticleEmbeddedAudio(
        audioUrl: String,
        deltaMs: Long,
        audioTitle: String? = null,
    ) {
        val articleWithFeed = readingUiState.value.articleWithFeed ?: return
        val audioState = audioQueueState.value
        val hasMatchingAudio =
            audioState.items.any {
                it.articleId == articleWithFeed.article.id && it.audioUrl == audioUrl
            } ||
                (audioState.standaloneCurrentItem?.articleId == articleWithFeed.article.id &&
                    audioState.standaloneCurrentItem.audioUrl == audioUrl)
        val currentBookmark =
            if (hasMatchingAudio) {
                audioState.bookmarks[articleWithFeed.article.id]
            } else {
                null
            }
        val savedEntry =
            if (currentBookmark == null) {
                mediaProgressStore.getEntry(articleWithFeed.article.id, audioUrl)
            } else {
                null
            }
        val basePos = currentBookmark?.positionMs ?: savedEntry?.positionMs ?: 0L
        val knownDuration = currentBookmark?.durationMs ?: savedEntry?.durationMs ?: 0L
        val targetPos =
            if (knownDuration > 0L) {
                (basePos + deltaMs).coerceIn(0L, knownDuration)
            } else {
                (basePos + deltaMs).coerceAtLeast(0L)
            }
        seekCurrentArticleEmbeddedAudio(
            audioUrl = audioUrl,
            positionMs = targetPos,
            audioTitle = audioTitle,
            autoPlay = false,
        )
    }

    fun enqueueCurrentArticleEmbeddedAudio(audioUrl: String, audioTitle: String? = null): Boolean {
        val articleWithFeed = readingUiState.value.articleWithFeed ?: return false
        val alreadyExists =
            audioQueueState.value.items.any {
                it.articleId == articleWithFeed.article.id && it.audioUrl == audioUrl
            }
        if (alreadyExists) return false
        val item = articleWithFeed.toAudioQueueItem(audioUrl = audioUrl, audioTitle = audioTitle)
        ttsQueueController.enqueue(item, TtsQueueMode.Audio)
        return true
    }

    fun setAudioPlaybackSpeed(speed: Float) {
        ttsQueueController.setAudioPlaybackSpeed(speed)
    }

    fun setSleepTimer(option: TtsSleepTimerOption) {
        ttsQueueController.setSleepTimer(option)
    }

    fun getSavedMediaProgress(articleId: String?, mediaUrl: String): MediaPlaybackProgressEntry? =
        mediaProgressStore.getEntry(articleId, mediaUrl)

    fun addCurrentArticleToPlaylist() {
        readingUiState.value.articleWithFeed?.let(::addArticleToPlaylist)
    }

    fun playCurrentArticleNow() {
        readingUiState.value.articleWithFeed?.let(::playArticleNow)
    }

    fun stopQueuePlayback() {
        ttsQueueController.stop()
    }

    fun skipQueuePlayback() {
        ttsQueueController.skipToNext()
    }

    fun previousQueuePlayback() {
        ttsQueueController.skipToPrevious()
    }

    fun clearPlaylist() {
        ttsQueueController.clear()
    }

    fun removeFromPlaylist(articleId: String) {
        ttsQueueController.remove(articleId)
    }

    fun movePlaylistItemUp(articleId: String) {
        ttsQueueController.moveUp(articleId)
    }

    fun movePlaylistItemDown(articleId: String) {
        ttsQueueController.moveDown(articleId)
    }

    fun playPlaylistItem(articleId: String) {
        if (
            ttsQueueState.value.standaloneCurrentItem == null &&
            ttsQueueState.value.currentArticleId == articleId &&
            ttsQueueState.value.playbackState == TtsQueuePlaybackState.Reading
        ) {
            stopQueuePlayback()
            return
        }
        ttsQueueState.value.items.firstOrNull { it.articleId == articleId }?.let {
            if (
                ttsQueueState.value.standaloneCurrentItem == null &&
                ttsQueueState.value.currentArticleId == articleId
            ) {
                ttsQueueController.resumeCurrent()
            } else {
                ttsQueueController.playNow(it)
            }
        }
    }

    fun seekCurrentPlayback(segmentIndex: Int) {
        ttsQueueController.seekCurrent(segmentIndex)
    }

    fun toggleQueuePlayback() {
        when (ttsQueueState.value.playbackState) {
            TtsQueuePlaybackState.Idle,
            TtsQueuePlaybackState.Error -> {
                ttsQueueState.value.currentItem?.let { ttsQueueController.resumeCurrent() }
            }

            TtsQueuePlaybackState.Preparing -> Unit
            TtsQueuePlaybackState.Reading -> stopQueuePlayback()
        }
    }
}

internal fun dateJumpInitialKey(articleOffset: Int): Int =
    // Load one article before the target date when possible so Paging can materialize
    // the date separator/header for sticky mode during the first refresh window.
    if (articleOffset > 0) {
        articleOffset - 1
    } else {
        0
    }

internal fun ArticleWithFeed.withPendingAiSummary(aiSummary: String?): ArticleWithFeed =
    if (aiSummary == null || article.aiSummary == aiSummary) {
        this
    } else {
        copy(article = article.copy(aiSummary = aiSummary))
    }

internal fun Date.toLocalDayRange(): Pair<Date, Date> {
    val calendar =
        Calendar.getInstance().apply {
            time = this@toLocalDayRange
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val start = calendar.time
    calendar.add(Calendar.DAY_OF_MONTH, 1)
    return start to calendar.time
}

data class FlowUiState(val pagerData: PagerData, val nextFilterState: FilterState? = null)

data class DailyBriefUiState(
    val isOpen: Boolean = false,
    val date: Date? = null,
    val dayKey: String = "",
    val dateLabel: String = "",
    val scopeLabel: String = "",
    val isLoading: Boolean = false,
    val loadingArticleCount: Int = 0,
    val record: DailyBriefRecord? = null,
    val error: String? = null,
)

data class ReadingUiState(
    val articleWithFeed: ArticleWithFeed? = null,
    val isUnread: Boolean = false,
    val isStarred: Boolean = false,
    val aiSummary: String? = null,
    val isAiSummaryLoading: Boolean = false,
    val isAiSummaryInlineLoading: Boolean = false,
    val aiSummaryError: String? = null,
    val isAiSummaryArticleTooShort: Boolean = false,
    val aiSummaryTooShortToastNonce: Long = 0L,
    val isAiSummaryExpanded: Boolean = false,
    val shouldRenderAiSummaryInline: Boolean = false,
    val shouldShowAiSummaryReadyPrompt: Boolean = false,
    val hasAutoAiSummaryAttempted: Boolean = false,
    val translatedContentBlocks: String? = null,
    val isTranslationLoading: Boolean = false,
    val isTranslationInlineLoading: Boolean = false,
    val translationError: String? = null,
    val shouldRenderTranslationInline: Boolean = false,
    val hasAutoTranslationAttempted: Boolean = false,
    val translatedBlockCount: Int = 0,
    val translatableBlockCount: Int = 0,
    val isAiChatSheetOpen: Boolean = false,
    val aiChatMessages: List<AiChatMessage> = emptyList(),
    val isAiChatSending: Boolean = false,
    val aiChatError: String? = null,
    val aiChatSelectedSnippet: String? = null,
    val includeFullContentInAiChat: Boolean = true,
) {
    val isAiSummaryVisible: Boolean
        get() =
            shouldRenderAiSummaryInline &&
                (aiSummary != null ||
                    isAiSummaryInlineLoading ||
                    aiSummaryError != null ||
                    isAiSummaryArticleTooShort)

    val shouldAutoGenerateAiSummary: Boolean
        get() =
            aiSummary == null &&
                !hasAutoAiSummaryAttempted &&
                !isAiSummaryLoading &&
                !isAiSummaryArticleTooShort

    val isTranslationVisible: Boolean
        get() =
            shouldRenderTranslationInline &&
                (translatedContentBlocks != null ||
                    isTranslationInlineLoading ||
                    translationError != null)

    val shouldAutoGenerateTranslation: Boolean
        get() =
            translatableBlockCount > 0 &&
                translatedBlockCount < translatableBlockCount &&
                !hasAutoTranslationAttempted &&
                !isTranslationLoading
}

data class ReaderState(
    val articleId: String? = null,
    val feedName: String = "",
    val title: String? = null,
    val author: String? = null,
    val link: String? = null,
    val publishedDate: Date = Date(0L),
    val content: ContentState = Loading,
    val listIndex: Int? = null,
    val nextArticle: PrefetchResult? = null,
    val previousArticle: PrefetchResult? = null,
) {
    data class PrefetchResult(val articleId: String, val index: Int)

    sealed interface ContentState {
        val text: String?
            get() {
                return when (this) {
                    is Description -> content
                    is Error -> message
                    is FullContent -> content
                    Loading -> null
                }
            }
    }

    data class FullContent(val content: String) : ContentState

    data class Description(val content: String) : ContentState

    data class Error(val message: String) : ContentState

    data object Loading : ContentState
}
