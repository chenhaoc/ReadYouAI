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
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.collections.any
import kotlinx.coroutines.CancellationException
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
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.general.MarkAsReadConditions
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiChatSessionRepository
import me.ash.reader.domain.repository.AiChatStreamPhase
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.AiSummaryRepository
import me.ash.reader.domain.repository.AiTranslationRepository
import me.ash.reader.infrastructure.net.openai.supportsThinkingToggle
import me.ash.reader.ui.page.home.reading.AiChatNoticeType
import me.ash.reader.ui.page.home.reading.formatAiChatPublishedDate
import me.ash.reader.domain.repository.buildDailyBriefCacheScopePrefix
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.domain.service.DailyBriefService
import me.ash.reader.domain.service.extractGeneratingDailyBriefCountsByDayKey
import me.ash.reader.domain.service.GoogleReaderRssService
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.LocalRssService
import me.ash.reader.domain.service.RssService
import me.ash.reader.domain.service.SyncWorker
import me.ash.reader.infrastructure.android.AndroidImageDownloader
import me.ash.reader.infrastructure.android.MediaPlaybackProgressEntry
import me.ash.reader.infrastructure.android.MediaPlaybackProgressStore
import me.ash.reader.infrastructure.android.TextToSpeechManager
import me.ash.reader.infrastructure.android.htmlSegmentCharCounts
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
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
import me.ash.reader.ui.page.home.flow.ListTranslationJobCoordinator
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
    private val dailyBriefService: DailyBriefService,
    workManager: WorkManager,
) : ViewModel() {

    val ttsQueueState: StateFlow<TtsQueueState> = ttsQueueController.state
    val audioQueueState: StateFlow<TtsQueueState> = ttsQueueController.audioQueueState
    val dailyBriefCacheVersion: StateFlow<Long> = dailyBriefService.cacheVersion
    private val _mediaProgressRevision = MutableStateFlow(0)
    val mediaProgressRevision: StateFlow<Int> = _mediaProgressRevision.asStateFlow()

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

    val dailyBriefGeneratingByDayKey: StateFlow<Map<String, Int>> =
        combine(
            flowUiState,
            accountService.currentAccountFlow,
            dailyBriefService.taskStates,
        ) { flowState, account, tasks ->
            val filterState = flowState?.pagerData?.filterState ?: return@combine emptyMap()
            val accountId = account?.id ?: return@combine emptyMap()
            val prefix =
                buildDailyBriefCacheScopePrefix(
                    accountId = accountId,
                    groupId = filterState.group?.id,
                    feedId = filterState.feed?.id,
                    filterIndex = filterState.filter.index,
                    searchContent = filterState.searchContent,
                )
            extractGeneratingDailyBriefCountsByDayKey(tasks, prefix)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val syncWorkerStatusFlow =
        workManager
            .getWorkInfosByTagFlow(SyncWorker.SYNC_TAG)
            .map { it.any { workInfo -> workInfo.state == WorkInfo.State.RUNNING } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _isSyncingFlow = MutableStateFlow(false)
    val isSyncingFlow = _isSyncingFlow.asStateFlow()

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
                    minValueScore = if (filterState.onlyHighValue) 4 else null,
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

    fun requestDateJump(initialKey: Int): Long =
        articleListUseCase.requestDateJump(dateJumpInitialKey(initialKey))

    fun resetToTop(): Long = articleListUseCase.resetToTop()

    private fun currentDailyBriefScope(scopeLabel: String): DailyBriefScope? {
        val filterState = flowUiState.value?.pagerData?.filterState ?: return null
        return DailyBriefScope(
            groupId = filterState.group?.id,
            feedId = filterState.feed?.id,
            filterIndex = filterState.filter.index,
            searchContent = filterState.searchContent,
            sortAscending = shouldSortAscending(filterState),
            scopeLabel = scopeLabel,
        )
    }

    suspend fun queryCachedDailyBriefDayKeysForCurrentScope(): Set<String> {
        val scope = currentDailyBriefScope("") ?: return emptySet()
        return withContext(ioDispatcher) { dailyBriefService.queryCachedDayKeys(scope) }
    }

    fun startDailyBriefGeneration(
        date: Date,
        dateLabel: String,
        scopeLabel: String,
        forceRegenerate: Boolean = false,
    ) {
        val scope = currentDailyBriefScope(scopeLabel) ?: return
        dailyBriefService.startGeneration(
            date = date,
            dateLabel = dateLabel,
            scope = scope,
            forceRegenerate = forceRegenerate,
        )
    }

    suspend fun queryCachedDailyBriefDayKeys(dates: List<Date>): Set<String> {
        val allCached = queryCachedDailyBriefDayKeysForCurrentScope()
        if (allCached.isEmpty()) return emptySet()
        val requested = dates.mapTo(hashSetOf()) { formatDailyBriefDayKey(it) }
        return allCached.intersect(requested)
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
                minValueScore = if (filterState.onlyHighValue) 4 else null,
            ).map { articleWithFeed ->
                articleWithFeed.withPendingAiSummary(pending = pendingAiSummaryWrite(articleWithFeed.article.id))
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
            onlyHighValue = filterState.onlyHighValue,
        )
    }

    fun toggleHighValueFilter() {
        val current = filterStateUseCase.filterStateFlow.value
        filterStateUseCase.updateFilterState(onlyHighValue = !current.onlyHighValue)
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
    private var fullContentJob: Job? = null
    private var aiChatSessionJob: Job? = null
    private var aiChatRequestJob: Job? = null
    private val aiChatRequestToken = AtomicLong(0L)
    private var initDataJob: Job? = null
    private var pendingAiSummaryFlushJob: Job? = null
    private val listTranslationCoordinator =
        ListTranslationJobCoordinator(
            maxConcurrency = MAX_LIST_TRANSLATION_CONCURRENCY,
            launchJob = { articleId ->
                viewModelScope.launch {
                    translateArticleFromList(articleId)
                }
            },
        )
    private val pendingAiSummaryWrites = LinkedHashMap<String, PendingAiSummaryWrite>()

    private val currentArticle: Article?
        get() = readingUiState.value.articleWithFeed?.article

    private val currentFeed: Feed?
        get() = readingUiState.value.articleWithFeed?.feed

    fun initData(articleId: String, listIndex: Int? = null) {
        cancelPendingAiSummaryFlush()
        cancelTranslationJob()
        cancelFullContentJob()
        aiChatSessionJob?.cancel()
        aiChatSessionJob = null
        aiChatRequestJob?.cancel()
        aiChatRequestJob = null
        aiChatRequestToken.incrementAndGet()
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
                    ?: run {
                        Timber.w("Article %s not found during initData", articleId)
                        return@launch
                    }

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
        cancelFullContentJob()
        translationStateJob?.cancel()
        translationStateJob = null
        aiChatSessionJob?.cancel()
        aiChatSessionJob = null
        aiChatRequestJob?.cancel()
        aiChatRequestJob = null
        aiChatRequestToken.incrementAndGet()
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
        cancelFullContentJob()
        cancelTranslationJob()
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
                    isTranslationLoading = false,
                    isTranslationInlineLoading = false,
                    hasAutoTranslationAttempted = false,
                )
            } else {
                it.copy(
                    isTranslationLoading = false,
                    isTranslationInlineLoading = false,
                    hasAutoTranslationAttempted = false,
                )
            }
        }
        syncTranslationStateForContent(content)
    }

    fun renderFullContent() {
        val article = currentArticle ?: return
        val articleId = article.id
        cancelFullContentJob()
        cancelTranslationJob()
        translationStateJob?.cancel()
        translationStateJob = null
        _readingUiState.update {
            if (it.articleWithFeed?.article?.id != articleId) {
                it
            } else {
                it.copy(
                    translatedContentBlocks = null,
                    isTranslationLoading = false,
                    isTranslationInlineLoading = false,
                    shouldRenderTranslationInline = false,
                    hasAutoTranslationAttempted = false,
                    translatedBlockCount = 0,
                    translatableBlockCount = 0,
                )
            }
        }
        val fetchJob =
            viewModelScope.launch {
                readerCacheHelper
                    .readOrFetchFullContent(article)
                    .onSuccess { content ->
                        if (currentArticle?.id != articleId) return@onSuccess
                        _readerState.update {
                            if (it.articleId != articleId) {
                                it
                            } else {
                                it.copy(content = ReaderState.FullContent(content = content))
                            }
                        }
                        _readingUiState.update {
                            if (it.articleWithFeed?.article?.id != articleId) {
                                it
                            } else if (it.isAiSummaryArticleTooShort && it.aiSummary == null) {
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
                        if (currentArticle?.id != articleId) return@onFailure
                        _readerState.update {
                            if (it.articleId != articleId) {
                                it
                            } else {
                                it.copy(content = ReaderState.Error(th.message.toString()))
                            }
                        }
                        syncTranslationStateForContent(null)
                    }
            }
        fullContentJob = fetchJob
        fetchJob.invokeOnCompletion {
            if (fullContentJob === fetchJob) {
                fullContentJob = null
            }
        }
        viewModelScope.launch {
            delay(100L)
            if (fetchJob.isActive && fullContentJob === fetchJob && currentArticle?.id == articleId) {
                setLoading()
            }
        }
    }

    private fun cancelFullContentJob() {
        fullContentJob?.cancel()
        fullContentJob = null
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

            val result = aiSummaryRepository.summarizeArticleWithMetadata(
                baseUrl = summaryConfig.baseUrl,
                apiKey = summaryConfig.apiKey,
                model = summaryConfig.effectiveModel,
                prompt = resolveAiSummarizationPrompt(settings.aiSummarizationPrompt.value),
                articleContent = articleContent,
                enableValueScore = settings.aiValueScoreEnabled.value,
                valueScoreCriteria = settings.aiValueScoreCriteria.value,
            )

            when (result) {
                is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                    val summaryText = result.data.summary
                    val valueScore = result.data.valueScore
                    val valueReason = result.data.valueReason
                    rememberPendingAiSummary(
                        articleId = articleId,
                        aiSummary = summaryText,
                        aiValueScore = valueScore,
                        aiValueReason = valueReason,
                    )
                    val updatedArticleWithFeed =
                        readingUiState.value.articleWithFeed?.copy(
                            article =
                                (currentArticle ?: return@launch).copy(
                                    aiSummary = summaryText,
                                    aiValueScore = valueScore ?: currentArticle?.aiValueScore,
                                    aiValueReason = valueReason ?: currentArticle?.aiValueReason,
                                )
                        )
                    updateAiSummaryStateIfCurrent(articleId) { state ->
                        val shouldExpandInlineSummary = isAiSummaryCardVisible.value
                        state.copy(
                            articleWithFeed = updatedArticleWithFeed,
                            aiSummary = summaryText,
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

    private fun updateTranslationStateIfCurrent(
        articleId: String,
        transform: (ReadingUiState) -> ReadingUiState,
    ) {
        _readingUiState.update { state ->
            if (state.articleWithFeed?.article?.id != articleId) state else transform(state)
        }
    }

    private fun requestTranslation(trigger: TranslationTrigger) {
        if (translationJob?.isActive == true || readingUiState.value.isTranslationLoading) return
        var activeArticleId: String? = null
        val job =
            viewModelScope.launch {
                try {
            if (currentFeed?.isTranslationEnabled != true) return@launch
            val articleId = currentArticle?.id ?: return@launch
            activeArticleId = articleId
            listTranslationCoordinator.cancelArticle(articleId)
            val article = currentArticle ?: return@launch
            val content = resolveActiveTranslationContent(readerStateStateFlow.value.content)
                ?: return@launch
            val blocks = ArticleContentBlockParser.parse(content = content, baseUrl = article.link)
            val eligibleBlocks = ArticleContentBlockParser.translationSourcePayload(blocks)
            if (eligibleBlocks.isEmpty()) return@launch
            val translatableCount = translatableBlockCount(blocks)
            val sourceHash = ArticleContentBlockParser.translationSourceHash(blocks)
            val isAutoTrigger = trigger == TranslationTrigger.AUTO
            val latestDbArticle =
                withContext(ioDispatcher) { rssService.get().findArticleById(articleId)?.article }
                    ?: article
            val storedTranslations =
                if (latestDbArticle.translationSourceHash == sourceHash) {
                    decodeStoredTranslationBlocks(latestDbArticle.translationBlocksZh)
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
                updateTranslationStateIfCurrent(articleId) { state ->
                    state.copy(
                        isTranslationLoading = false,
                        isTranslationInlineLoading = false,
                        translationError =
                            if (isAutoTrigger) null else "Please configure API URL and key first",
                    )
                }
                return@launch
            }

            val accumulatedTranslations = existingTranslations.associateBy { it.id }.toMutableMap()
            val accumulatedExtraTranslations = storedExtraTranslations.associateBy { it.id }.toMutableMap()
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
                        val freshDbArticle =
                            withContext(ioDispatcher) { rssService.get().findArticleById(articleId)?.article }
                        if (freshDbArticle != null && freshDbArticle.translationSourceHash == sourceHash) {
                            val freshStored = decodeStoredTranslationBlocks(freshDbArticle.translationBlocksZh)
                            selectExtraTranslations(blocks = blocks, storedBlocks = freshStored)
                                .forEach { extra -> accumulatedExtraTranslations.putIfAbsent(extra.id, extra) }
                        }
                        val mergedTranslations =
                            accumulatedExtraTranslations.values.toList() +
                                blocks.mapNotNull { block -> accumulatedTranslations[block.id] }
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
                        Timber.tag(TAG).w(
                            result.exception,
                            "Translation business error for article %s (trigger=%s): %s",
                            articleId,
                            trigger,
                            result.exception.message,
                        )
                        updateTranslationStateIfCurrent(articleId) { state ->
                            state.copy(
                                isTranslationLoading = false,
                                isTranslationInlineLoading = false,
                                translationError =
                                    if (isAutoTrigger) null
                                    else result.exception.message ?: "Business error",
                            )
                        }
                        return@launch
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                        Timber.tag(TAG).w(
                            result.exception,
                            "Translation network error for article %s (trigger=%s): %s",
                            articleId,
                            trigger,
                            result.exception.message,
                        )
                        updateTranslationStateIfCurrent(articleId) { state ->
                            state.copy(
                                isTranslationLoading = false,
                                isTranslationInlineLoading = false,
                                translationError =
                                    if (isAutoTrigger) null
                                    else result.exception.message ?: "Network error",
                            )
                        }
                        return@launch
                    }
                    is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                        Timber.tag(TAG).w(
                            result.throwable,
                            "Translation unknown error for article %s (trigger=%s): %s",
                            articleId,
                            trigger,
                            result.throwable.message,
                        )
                        updateTranslationStateIfCurrent(articleId) { state ->
                            state.copy(
                                isTranslationLoading = false,
                                isTranslationInlineLoading = false,
                                translationError =
                                    if (isAutoTrigger) null
                                    else result.throwable.message ?: "Unknown error",
                            )
                        }
                        return@launch
                    }
                }
            }
            if (!isTranslationRequestCurrent(articleId)) return@launch
            val serializedTranslation =
                serializeTranslatedBlocks(
                    accumulatedExtraTranslations.values.toList() +
                        blocks.mapNotNull { block -> accumulatedTranslations[block.id] }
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
                } finally {
                    val finishedArticleId = activeArticleId
                    if (finishedArticleId != null) {
                        updateTranslationStateIfCurrent(finishedArticleId) { state ->
                            if (state.isTranslationLoading || state.isTranslationInlineLoading) {
                                state.copy(
                                    isTranslationLoading = false,
                                    isTranslationInlineLoading = false,
                                )
                            } else {
                                state
                            }
                        }
                    }
                }
        }
        translationJob = job
        job.invokeOnCompletion {
            if (translationJob === job) {
                translationJob = null
            }
        }
    }

    private fun syncTranslationStateForContent(content: String?) {
        translationStateJob?.cancel()
        if (currentFeed?.isTranslationEnabled != true || content.isNullOrBlank()) {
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
        val articleWithPendingSummary = item.withPendingAiSummary(pending = pendingAiSummaryWrite(item.article.id))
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
                aiChatStreamingPhase = null,
                aiChatStreamingText = "",
                aiChatError = null,
                aiChatNotice = null,
                aiChatSelectedSnippet = null,
                includeFullContentInAiChat = false,
            )
        }
        listTranslationCoordinator.cancelArticle(articleWithPendingSummary.article.id)
        val cachedFullContent =
            if (articleWithPendingSummary.feed.isFullContent) {
                readerCacheHelper.readFullContent(articleWithPendingSummary.article.id).getOrNull()
            } else {
                null
            }
        val shouldFetchFullContent =
            articleWithPendingSummary.feed.isFullContent && cachedFullContent == null
        val initialContent =
            when {
                !articleWithPendingSummary.feed.isFullContent ->
                    ReaderState.Description(articleWithPendingSummary.article.rawDescription)
                cachedFullContent != null -> ReaderState.FullContent(cachedFullContent)
                else -> ReaderState.Loading
            }
        _readerState.update {
            it.copy(
                    articleId = articleWithPendingSummary.article.id,
                    feedName = articleWithPendingSummary.feed.name,
                    title = articleWithPendingSummary.article.title,
                    author = articleWithPendingSummary.article.author,
                    link = articleWithPendingSummary.article.link,
                    publishedDate = articleWithPendingSummary.article.date,
                    content = initialContent,
                )
                .prefetchArticleId()
        }
        if (shouldFetchFullContent) {
            renderFullContent()
        } else {
            syncTranslationStateForContent(resolveActiveTranslationContent(_readerState.value.content))
        }
    }

    private fun refreshOpenedArticle(item: ArticleWithFeed) {
        val articleWithPendingSummary = item.withPendingAiSummary(pending = pendingAiSummaryWrite(item.article.id))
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
        syncTranslationStateForContent(resolveActiveTranslationContent(_readerState.value.content))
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
        val chatConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.CHAT)
        _readingUiState.update {
            it.copy(
                isAiChatSheetOpen = true,
                aiChatSelectedSnippet = normalizedSnippet,
                aiChatError = null,
                aiChatModelName = chatConfig.effectiveModel,
                aiChatSupportsThinkingToggle = supportsThinkingToggle(chatConfig.baseUrl),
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
                        val loadedMessages = session?.messages.orEmpty()
                        val mergedMessages =
                            if (it.isAiChatSending && it.aiChatMessages.isNotEmpty()) {
                                val byId = LinkedHashMap<Long, AiChatMessage>(loadedMessages.size + it.aiChatMessages.size)
                                loadedMessages.forEach { msg -> byId[msg.id] = msg }
                                it.aiChatMessages.forEach { msg -> byId[msg.id] = msg }
                                byId.values.sortedWith(compareBy({ msg -> msg.createdAt.time }, { msg -> msg.id }))
                            } else {
                                loadedMessages
                            }
                        it.copy(
                            aiChatMessages = mergedMessages,
                            includeFullContentInAiChat =
                                session?.session?.includeFullContent ?: false,
                            aiChatSelectedSnippet = normalizedSnippet,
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
                conversionMode = settingsProvider.settings.readingTraditionalChineseConversion,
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
                    aiChatNotice = null,
                    aiChatStreamingPhase = null,
                    aiChatStreamingText = "",
                )
            }
        }
    }

    fun updateAiChatWebSearchEnabled(enabled: Boolean) {
        _readingUiState.update { it.copy(aiChatWebSearchEnabled = enabled) }
    }

    fun updateAiChatThinkingEnabled(enabled: Boolean) {
        _readingUiState.update { it.copy(aiChatThinkingEnabled = enabled) }
    }

    fun dismissAiChatNotice() {
        _readingUiState.update { it.copy(aiChatNotice = null) }
    }

    fun stopAiChatGeneration() {
        val state = readingUiState.value
        if (!state.isAiChatSending) return
        val articleId = state.articleWithFeed?.article?.id
        val partialText = state.aiChatStreamingText.trim()
        val contextType = state.aiChatMessages.lastOrNull()?.contextType ?: AI_CHAT_CONTEXT_MANUAL
        aiChatRequestToken.incrementAndGet()
        aiChatRequestJob?.cancel()
        aiChatRequestJob = null
        _readingUiState.update {
            it.copy(
                isAiChatSending = false,
                aiChatStreamingPhase = null,
                aiChatStreamingText = "",
                aiChatError = null,
                aiChatNotice = AiChatNoticeType.Stopped,
            )
        }
        if (articleId != null && partialText.isNotBlank()) {
            viewModelScope.launch(ioDispatcher) {
                val partialMessage =
                    aiChatSessionRepository.appendMessage(
                        articleId = articleId,
                        role = AI_CHAT_ROLE_ASSISTANT,
                        content = partialText,
                        contextType = contextType,
                    )
                _readingUiState.update {
                    if (it.articleWithFeed?.article?.id != articleId) {
                        it
                    } else {
                        it.copy(aiChatMessages = it.aiChatMessages + partialMessage)
                    }
                }
            }
        }
    }

    fun retryLastAiChatMessage() {
        val state = readingUiState.value
        if (state.isAiChatSending) return
        val lastMessage = state.aiChatMessages.lastOrNull() ?: return
        if (lastMessage.role != AI_CHAT_ROLE_USER) return
        enqueueAiChatMessage(
            question = lastMessage.content,
            contextType = lastMessage.contextType,
            reuseLastUserMessage = true,
        )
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
        reuseLastUserMessage: Boolean = false,
    ) {
        if (readingUiState.value.isAiChatSending) return
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) return
        val articleWithFeed = readingUiState.value.articleWithFeed ?: return
        val articleId = articleWithFeed.article.id
        val settings = settingsProvider.settings
        val includeFullContent = readingUiState.value.includeFullContentInAiChat
        val selectedSnippet = readingUiState.value.aiChatSelectedSnippet
        val webSearchEnabled = readingUiState.value.aiChatWebSearchEnabled
        val thinkingEnabled = readingUiState.value.aiChatThinkingEnabled
        val existingMessages = readingUiState.value.aiChatMessages
        val historyForRequest =
            if (reuseLastUserMessage && existingMessages.isNotEmpty()) {
                existingMessages.dropLast(1)
            } else {
                existingMessages
            }
        val token = aiChatRequestToken.incrementAndGet()
        aiChatRequestJob?.cancel()
        val job =
            viewModelScope.launch {
                try {
                    if (!reuseLastUserMessage) {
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
                            if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                it
                            } else {
                                it.copy(
                                    aiChatMessages = it.aiChatMessages + userMessage,
                                    isAiChatSending = true,
                                    aiChatStreamingPhase = AiChatStreamPhase.Connecting,
                                    aiChatStreamingText = "",
                                    aiChatError = null,
                                    aiChatNotice = null,
                                )
                            }
                        }
                    } else {
                        _readingUiState.update {
                            if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                it
                            } else {
                                it.copy(
                                    isAiChatSending = true,
                                    aiChatStreamingPhase = AiChatStreamPhase.Connecting,
                                    aiChatStreamingText = "",
                                    aiChatError = null,
                                    aiChatNotice = null,
                                )
                            }
                        }
                    }

                    val chatConfig = settings.resolveAiConfig(AiFeatureScene.CHAT)
                    if (!chatConfig.isConfigured) {
                        _readingUiState.update {
                            if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                it
                            } else {
                                it.copy(
                                    isAiChatSending = false,
                                    aiChatStreamingPhase = null,
                                    aiChatStreamingText = "",
                                    aiChatError = "Please configure API URL and key first",
                                )
                            }
                        }
                        return@launch
                    }

                    when (
                        val result =
                            aiChatRepository.requestReplyStreaming(
                                baseUrl = chatConfig.baseUrl,
                                apiKey = chatConfig.apiKey,
                                model = chatConfig.effectiveModel,
                                prompt = resolveAiChatPrompt(settings.aiChatPrompt.value),
                                articleTitle = articleWithFeed.article.title,
                                feedName = articleWithFeed.feed.name,
                                articleLink = articleWithFeed.article.link,
                                articlePublishedAt = formatAiChatPublishedDate(articleWithFeed.article.date),
                                articleContent = currentArticleContent(),
                                includeFullContent = includeFullContent,
                                selectedSnippet = selectedSnippet,
                                history = historyForRequest,
                                userQuestion = trimmedQuestion,
                                webSearchEnabled = webSearchEnabled,
                                thinkingEnabled = thinkingEnabled,
                                onProgress = { progress ->
                                    _readingUiState.update { current ->
                                        if (
                                            current.articleWithFeed?.article?.id != articleId ||
                                                aiChatRequestToken.get() != token ||
                                                !current.isAiChatSending
                                        ) {
                                            current
                                        } else {
                                            current.copy(
                                                aiChatStreamingPhase = progress.phase,
                                                aiChatStreamingText = progress.partialText,
                                            )
                                        }
                                    }
                                },
                            )
                    ) {
                        is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                            val assistantMessage =
                                aiChatSessionRepository.appendMessage(
                                    articleId = articleId,
                                    role = AI_CHAT_ROLE_ASSISTANT,
                                    content = result.data.content,
                                    contextType = contextType,
                                )
                            aiChatSessionRepository.upsertSession(
                                articleId = articleId,
                                includeFullContent = includeFullContent,
                            )
                            _readingUiState.update {
                                if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                    it
                                } else {
                                    it.copy(
                                        aiChatMessages = it.aiChatMessages + assistantMessage,
                                        isAiChatSending = false,
                                        aiChatStreamingPhase = null,
                                        aiChatStreamingText = "",
                                        aiChatError = null,
                                        aiChatNotice =
                                            if (result.data.fellBackToOffline) {
                                                AiChatNoticeType.OfflineFallback
                                            } else {
                                                null
                                            },
                                    )
                                }
                            }
                        }

                        is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                            _readingUiState.update {
                                if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                    it
                                } else {
                                    it.copy(
                                        isAiChatSending = false,
                                        aiChatStreamingPhase = null,
                                        aiChatStreamingText = "",
                                        aiChatError = result.exception.message ?: "Business error",
                                    )
                                }
                            }
                        }

                        is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                            _readingUiState.update {
                                if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                    it
                                } else {
                                    it.copy(
                                        isAiChatSending = false,
                                        aiChatStreamingPhase = null,
                                        aiChatStreamingText = "",
                                        aiChatError = result.exception.message ?: "Network error",
                                    )
                                }
                            }
                        }

                        is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                            _readingUiState.update {
                                if (it.articleWithFeed?.article?.id != articleId || aiChatRequestToken.get() != token) {
                                    it
                                } else {
                                    it.copy(
                                        isAiChatSending = false,
                                        aiChatStreamingPhase = null,
                                        aiChatStreamingText = "",
                                        aiChatError = result.throwable.message ?: "Unknown error",
                                    )
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
        aiChatRequestJob = job
        job.invokeOnCompletion {
            if (aiChatRequestJob === job) {
                aiChatRequestJob = null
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

    fun updateListTranslationTargets(
        articleIds: List<String>,
        cancelActiveWhenEmpty: Boolean = false,
        owner: Any? = null,
    ) {
        listTranslationCoordinator.updateTargets(
            articleIds = articleIds,
            cancelActiveWhenEmpty = cancelActiveWhenEmpty,
            owner = owner,
        )
    }

    fun updateAiSummaryCardVisible(isVisible: Boolean) {
        isAiSummaryCardVisible.value = isVisible
    }

    private fun cancelTranslationJob() {
        translationJob?.cancel()
        translationJob = null
    }

    private fun rememberPendingAiSummary(
        articleId: String,
        aiSummary: String,
        aiValueScore: Int? = null,
        aiValueReason: String? = null,
    ) {
        synchronized(pendingAiSummaryWrites) {
            pendingAiSummaryWrites[articleId] =
                PendingAiSummaryWrite(
                    aiSummary = aiSummary,
                    aiValueScore = aiValueScore,
                    aiValueReason = aiValueReason,
                )
        }
    }

    private fun pendingAiSummaryWrite(articleId: String): PendingAiSummaryWrite? =
        synchronized(pendingAiSummaryWrites) { pendingAiSummaryWrites[articleId] }

    private fun pendingAiSummary(articleId: String): String? =
        pendingAiSummaryWrite(articleId)?.aiSummary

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
        snapshot.forEach { (articleId, pending) ->
            runCatching {
                if (pending.aiValueScore != null || pending.aiValueReason != null) {
                    articleDao.updateAiSummaryAndValueScore(
                        articleId = articleId,
                        aiSummary = pending.aiSummary,
                        aiValueScore = pending.aiValueScore,
                        aiValueReason = pending.aiValueReason,
                    )
                } else {
                    articleDao.updateAiSummary(articleId = articleId, aiSummary = pending.aiSummary)
                }
            }.onFailure {
                Timber.tag(TAG).w(it, "Failed to flush pending AI summary for %s", articleId)
            }.onSuccess {
                synchronized(pendingAiSummaryWrites) {
                    if (pendingAiSummaryWrites[articleId] == pending) {
                        pendingAiSummaryWrites.remove(articleId)
                    }
                }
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
                if (
                    currentArticle?.id == articleId &&
                        (translationJob?.isActive == true || readingUiState.value.isTranslationLoading)
                ) {
                    return
                }
                val freshArticle = rssService.get().findArticleById(articleId)?.article
                val latestExisting =
                    if (freshArticle != null && freshArticle.translationSourceHash == sourceHash) {
                        decodeStoredTranslationBlocks(freshArticle.translationBlocksZh)
                    } else {
                        existingTranslations
                    }
                val mergedMap = linkedMapOf<String, me.ash.reader.domain.repository.TranslatedArticleBlock>()
                latestExisting.forEach { mergedMap[it.id] = it }
                result.data.forEach { mergedMap.putIfAbsent(it.id, it) }
                val serializedTranslation = serializeTranslatedBlocks(mergedMap.values.toList()) ?: return
                articleDao.updateTranslation(
                    articleId = articleId,
                    translationBlocksZh = serializedTranslation,
                    translationSourceHash = sourceHash,
                )
            }
            is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                Timber.tag(TAG).w(
                    result.exception,
                    "List translation business error for article %s: %s",
                    articleId,
                    result.exception.message,
                )
                return
            }
            is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                Timber.tag(TAG).w(
                    result.exception,
                    "List translation network error for article %s: %s",
                    articleId,
                    result.exception.message,
                )
                return
            }
            is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                Timber.tag(TAG).w(
                    result.throwable,
                    "List translation unknown error for article %s: %s",
                    articleId,
                    result.throwable.message,
                )
                return
            }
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
            val handled = ttsQueueController.updateAudioBookmark(item, positionMs)
            if (!handled) {
                val savedDuration = mediaProgressStore.getEntry(item.articleId, audioUrl)?.durationMs ?: 0L
                val safeTarget =
                    if (savedDuration > 0L) {
                        positionMs.coerceIn(0L, savedDuration)
                    } else {
                        positionMs.coerceAtLeast(0L)
                    }
                mediaProgressStore.record(item.articleId, audioUrl, safeTarget, savedDuration)
                _mediaProgressRevision.update { it + 1 }
            }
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

internal data class PendingAiSummaryWrite(
    val aiSummary: String,
    val aiValueScore: Int? = null,
    val aiValueReason: String? = null,
)

internal fun ArticleWithFeed.withPendingAiSummary(aiSummary: String?): ArticleWithFeed =
    if (aiSummary == null || article.aiSummary == aiSummary) {
        this
    } else {
        copy(article = article.copy(aiSummary = aiSummary))
    }

internal fun ArticleWithFeed.withPendingAiSummary(pending: PendingAiSummaryWrite?): ArticleWithFeed {
    if (pending == null) return this
    val nextScore = pending.aiValueScore ?: article.aiValueScore
    val nextReason = pending.aiValueReason ?: article.aiValueReason
    if (
        article.aiSummary == pending.aiSummary &&
            article.aiValueScore == nextScore &&
            article.aiValueReason == nextReason
    ) {
        return this
    }
    return copy(
        article =
            article.copy(
                aiSummary = pending.aiSummary,
                aiValueScore = nextScore,
                aiValueReason = nextReason,
            )
    )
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
    val aiChatStreamingPhase: AiChatStreamPhase? = null,
    val aiChatStreamingText: String = "",
    val aiChatError: String? = null,
    val aiChatNotice: AiChatNoticeType? = null,
    val aiChatSelectedSnippet: String? = null,
    val includeFullContentInAiChat: Boolean = true,
    val aiChatWebSearchEnabled: Boolean = true,
    val aiChatThinkingEnabled: Boolean = false,
    val aiChatModelName: String = "",
    val aiChatSupportsThinkingToggle: Boolean = false,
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

internal fun resolveActiveTranslationContent(contentState: ReaderState.ContentState): String? =
    when (contentState) {
        is ReaderState.Description -> contentState.content.takeIf { it.isNotBlank() }
        is ReaderState.FullContent -> contentState.content.takeIf { it.isNotBlank() }
        is ReaderState.Error,
        ReaderState.Loading -> null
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
