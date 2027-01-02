package me.ash.reader.ui.page.home.brief

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.domain.data.Diff
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.model.group.GroupWithFeed
import me.ash.reader.domain.repository.AiChatStreamPhase
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.domain.service.DailyBriefService
import me.ash.reader.domain.service.DailyBriefTaskState
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.preference.DailyBriefSourceFilter
import me.ash.reader.ui.page.home.reading.AI_CHAT_ROLE_USER
import me.ash.reader.ui.page.home.reading.AiChatNoticeType

data class DailyBriefChatUiState(
    val isOpen: Boolean = false,
    val cacheKey: String = "",
    val focus: DailyBriefChatFocus? = null,
    val messages: List<AiChatMessage> = emptyList(),
    val isSending: Boolean = false,
    val streamingPhase: AiChatStreamPhase? = null,
    val streamingText: String = "",
    val error: String? = null,
    val notice: AiChatNoticeType? = null,
    val webSearchEnabled: Boolean = true,
    val thinkingEnabled: Boolean = false,
    val modelName: String = "",
    val supportsThinkingToggle: Boolean = false,
)

data class DailyBriefAccountSourcesState(
    val isLoaded: Boolean = false,
    val accountId: Int? = null,
    val groupsWithFeeds: List<GroupWithFeed> = emptyList(),
)

data class DailyBriefListItem(
    val dateItem: ArticleDateJumpItem,
    val dayKey: String,
    val cachedRecord: DailyBriefRecord?,
    val newArticleDelta: Int,
    val sourceFilterChanged: Boolean = false,
    val isGenerating: Boolean = false,
    val generatingArticleCount: Int = 0,
    val errorMessage: String? = null,
    val remainingUnreadCount: Int? = null,
)

data class DailyBriefUnreadProgress(
    val referencedUnreadIds: List<String> = emptyList(),
    val remainingScopeUnreadIds: List<String> = emptyList(),
    val unreadAfterMarkingReferencedCount: Int = 0,
) {
    val referencedUnreadCount: Int get() = referencedUnreadIds.size
    val remainingScopeUnreadCount: Int get() = remainingScopeUnreadIds.size
}

internal fun computeDailyBriefUnreadProgress(
    referencedSourceIds: List<String>,
    unreadSourceIds: Set<String>,
    scopeUnreadIds: Set<String>,
): DailyBriefUnreadProgress {
    val referencedSet = referencedSourceIds.toSet()
    val referencedUnread = referencedSourceIds.distinct().filter { it in unreadSourceIds }
    val scopeUnreadList = scopeUnreadIds.toList()
    val remainingAfterMarking = scopeUnreadIds.count { it !in referencedSet }
    return DailyBriefUnreadProgress(
        referencedUnreadIds = referencedUnread,
        remainingScopeUnreadIds = scopeUnreadList,
        unreadAfterMarkingReferencedCount = remainingAfterMarking,
    )
}

internal fun shouldDimCachedBriefCard(
    isBriefRead: Boolean,
    remainingUnreadCount: Int?,
): Boolean = isBriefRead && (remainingUnreadCount == null || remainingUnreadCount == 0)

internal fun DailyBriefScope.toUnreadFollowUpScope(
    globalUnreadLabel: String,
    unreadLabel: String,
    allLabel: String,
): DailyBriefScope {
    if (filterIndex == Filter.Unread.index) return this
    val updatedLabel =
        when {
            isGlobalScope -> globalUnreadLabel
            scopeLabel.endsWith(" · $allLabel") ->
                scopeLabel.removeSuffix(" · $allLabel") + " · $unreadLabel"
            scopeLabel == allLabel -> unreadLabel
            scopeLabel.isBlank() -> unreadLabel
            else -> "$scopeLabel · $unreadLabel"
        }
    return copy(
        filterIndex = Filter.Unread.index,
        scopeLabel = updatedLabel,
    )
}

internal fun isSourceFilterChanged(
    isGlobalScope: Boolean,
    currentFilterSignature: String,
    cachedFilterSignature: String,
): Boolean = isGlobalScope && currentFilterSignature != cachedFilterSignature

internal fun mergeTaskStateIntoListItem(
    item: DailyBriefListItem,
    taskState: DailyBriefTaskState?,
): DailyBriefListItem =
    when (taskState) {
        is DailyBriefTaskState.Generating ->
            item.copy(
                isGenerating = true,
                generatingArticleCount = taskState.candidateCount,
                errorMessage = null,
            )
        is DailyBriefTaskState.Failed ->
            item.copy(
                isGenerating = false,
                generatingArticleCount = 0,
                errorMessage = taskState.message,
            )
        null ->
            item.copy(
                isGenerating = false,
                generatingArticleCount = 0,
                errorMessage = null,
            )
    }

data class DailyBriefListUiState(
    val isLoading: Boolean = true,
    val scopeLabel: String = "",
    val items: List<DailyBriefListItem> = emptyList(),
)

data class AdjacentBriefDates(
    val older: ArticleDateJumpItem? = null,
    val newer: ArticleDateJumpItem? = null,
)

data class DailyBriefDetailUiState(
    val date: Date? = null,
    val dayKey: String = "",
    val dateLabel: String = "",
    val scopeLabel: String = "",
    val isLoading: Boolean = true,
    val loadingArticleCount: Int = 0,
    val record: DailyBriefRecord? = null,
    val error: String? = null,
    val availableDates: List<ArticleDateJumpItem> = emptyList(),
    val adjacentDates: AdjacentBriefDates = AdjacentBriefDates(),
    val newArticleDelta: Int = 0,
    val sourceFilterChanged: Boolean = false,
    val unreadSourceIds: Set<String> = emptySet(),
    val scopeUnreadIds: Set<String> = emptySet(),
    val isMarkingRead: Boolean = false,
)

internal fun computeNewArticleDelta(currentCount: Int, cachedTotalCount: Int): Int =
    (currentCount - cachedTotalCount).coerceAtLeast(0)

internal fun resolveAdjacentBriefDates(
    availableDates: List<ArticleDateJumpItem>,
    currentDayKey: String,
): AdjacentBriefDates {
    if (availableDates.isEmpty() || currentDayKey.isBlank()) return AdjacentBriefDates()
    val sortedNewestFirst =
        availableDates
            .distinctBy { formatDailyBriefDayKey(it.date) }
            .sortedByDescending { formatDailyBriefDayKey(it.date) }
    val index = sortedNewestFirst.indexOfFirst { formatDailyBriefDayKey(it.date) == currentDayKey }
    if (index < 0) return AdjacentBriefDates()
    return AdjacentBriefDates(
        older = sortedNewestFirst.getOrNull(index + 1),
        newer = sortedNewestFirst.getOrNull(index - 1),
    )
}

internal fun Date.formatBriefDisplayDate(context: Context): String {
    val todayKey = formatDailyBriefDayKey(Date())
    val yesterdayKey =
        formatDailyBriefDayKey(
            Calendar.getInstance().apply {
                time = Date()
                add(Calendar.DAY_OF_MONTH, -1)
            }.time
        )
    val monthDay = SimpleDateFormat("M月d日", Locale.getDefault()).format(this)
    val isChinese = Locale.getDefault().language.startsWith("zh", ignoreCase = true)
    val formatted = if (isChinese) monthDay else SimpleDateFormat("MMM d", Locale.getDefault()).format(this)
    return when (formatDailyBriefDayKey(this)) {
        todayKey -> "${context.getString(R.string.today)} · $formatted"
        yesterdayKey -> "${context.getString(R.string.yesterday)} · $formatted"
        else -> formatted
    }
}

internal fun Date.formatBriefShortChipDate(): String {
    val isChinese = Locale.getDefault().language.startsWith("zh", ignoreCase = true)
    return if (isChinese) {
        SimpleDateFormat("M月d日", Locale.getDefault()).format(this)
    } else {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(this)
    }
}

@HiltViewModel
class DailyBriefPageViewModel
@Inject
constructor(
    private val dailyBriefService: DailyBriefService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _listUiState = MutableStateFlow(DailyBriefListUiState())
    val listUiState: StateFlow<DailyBriefListUiState> = _listUiState.asStateFlow()

    private val _detailUiState = MutableStateFlow(DailyBriefDetailUiState())
    val detailUiState: StateFlow<DailyBriefDetailUiState> = _detailUiState.asStateFlow()

    private val _accountSources = MutableStateFlow(DailyBriefAccountSourcesState())
    val accountSources: StateFlow<DailyBriefAccountSourcesState> = _accountSources.asStateFlow()

    private val _chatUiState = MutableStateFlow(DailyBriefChatUiState())
    val chatUiState: StateFlow<DailyBriefChatUiState> = _chatUiState.asStateFlow()

    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var chatJob: Job? = null
    private var chatLoadJob: Job? = null
    private var chatStopSaveJob: Job? = null
    private val chatRequestToken = AtomicLong(0L)
    private var initializedDetailScope: DailyBriefScope? = null
    private var currentDetailScope: DailyBriefScope? = null
    private var loadedDetailDatesScope: DailyBriefScope? = null

    fun loadAccountSources() {
        viewModelScope.launch(ioDispatcher) {
            val (accountId, groupsWithFeeds) = dailyBriefService.queryAccountSources()
            _accountSources.value =
                DailyBriefAccountSourcesState(
                    isLoaded = true,
                    accountId = accountId,
                    groupsWithFeeds = groupsWithFeeds,
                )
        }
    }

    fun loadList(scope: DailyBriefScope) {
        listJob?.cancel()
        listJob =
            viewModelScope.launch(ioDispatcher) {
                val showSpinner = _listUiState.value.items.isEmpty()
                if (showSpinner) {
                    _listUiState.update { it.copy(isLoading = true, scopeLabel = scope.scopeLabel) }
                }
                val scopePrefix = dailyBriefService.buildScopePrefix(scope)
                var loadedCacheVersion: Long? = null
                var loadedSourceFilter: DailyBriefSourceFilter? = null
                var loadedDiffSnapshot: Map<String, Diff>? = null
                var baseItems: List<DailyBriefListItem> = emptyList()

                combine(
                    dailyBriefService.cacheVersion,
                    dailyBriefService.taskStates,
                    dailyBriefService.diffMapSnapshotFlow,
                    dailyBriefService.sourceFilterFlow,
                ) { version, tasks, diffs, sourceFilter ->
                    Quad(version, tasks, diffs, sourceFilter)
                }.collect { (version, tasks, diffs, sourceFilter) ->
                    if (
                        loadedCacheVersion != version ||
                            loadedSourceFilter != sourceFilter ||
                            loadedDiffSnapshot != diffs
                    ) {
                        val dates =
                            dailyBriefService
                                .queryAvailableDates(scope)
                                .distinctBy { formatDailyBriefDayKey(it.date) }
                                .sortedByDescending { formatDailyBriefDayKey(it.date) }
                        val cachedByDay = dailyBriefService.queryCachedRecordsByDayKey(scope)
                        val unreadCountsByDay =
                            if (scope.filterIndex != Filter.Starred.index) {
                                dailyBriefService.queryUnreadCountsByDayKey(scope)
                            } else {
                                emptyMap()
                            }
                        val currentSignature =
                            dailyBriefService.resolveEffectiveSourceFilter(scope).signature()
                        val dateByDay = dates.associateBy { formatDailyBriefDayKey(it.date) }
                        val allDayKeys = (dateByDay.keys + cachedByDay.keys).sortedDescending()
                        baseItems =
                            allDayKeys.map { dayKey ->
                                val cached = cachedByDay[dayKey]
                                val rawDateItem =
                                    dateByDay[dayKey]
                                        ?: ArticleDateJumpItem(
                                            date = Date(requireNotNull(cached).dateMillis),
                                            articleCount = 0,
                                            articleOffset = 0,
                                        )
                                val remainingUnread: Int? =
                                    if (scope.filterIndex == Filter.Starred.index) {
                                        null
                                    } else {
                                        unreadCountsByDay[dayKey] ?: 0
                                    }
                                val dateItem =
                                    if (
                                        scope.filterIndex == Filter.Unread.index &&
                                            remainingUnread != null
                                    ) {
                                        rawDateItem.copy(articleCount = remainingUnread)
                                    } else {
                                        rawDateItem
                                    }
                                val filterChanged =
                                    cached != null &&
                                        isSourceFilterChanged(
                                            isGlobalScope = scope.isGlobalScope,
                                            currentFilterSignature = currentSignature,
                                            cachedFilterSignature = cached.sourceFilterSignature,
                                        )
                                DailyBriefListItem(
                                    dateItem = dateItem,
                                    dayKey = dayKey,
                                    cachedRecord = cached,
                                    newArticleDelta =
                                        if (cached != null && !filterChanged) {
                                            computeNewArticleDelta(
                                                currentCount = dateItem.articleCount,
                                                cachedTotalCount = cached.totalArticleCount,
                                            )
                                        } else {
                                            0
                                        },
                                    sourceFilterChanged = filterChanged,
                                    remainingUnreadCount = remainingUnread,
                                )
                            }
                        loadedCacheVersion = version
                        loadedSourceFilter = sourceFilter
                        loadedDiffSnapshot = diffs
                    }
                    val mergedItems =
                        baseItems.map { item ->
                            mergeTaskStateIntoListItem(
                                item = item,
                                taskState = tasks["$scopePrefix${item.dayKey}"],
                            )
                        }
                    _listUiState.value =
                        DailyBriefListUiState(
                            isLoading = false,
                            scopeLabel = scope.scopeLabel,
                            items = mergedItems,
                        )
                }
            }
    }

    fun generateDate(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        forceRegenerate: Boolean = false,
    ) {
        dailyBriefService.startGeneration(
            date = date,
            dateLabel = dateLabel,
            scope = scope,
            forceRegenerate = forceRegenerate,
        )
    }

    fun initDetail(
        dateMillis: Long,
        scope: DailyBriefScope,
        dateLabelFormatter: (Date) -> String,
    ) {
        if (
            initializedDetailScope == scope &&
                _detailUiState.value.date != null &&
                (_detailUiState.value.record != null || _detailUiState.value.isLoading || _detailUiState.value.error != null)
        ) {
            return
        }
        initializedDetailScope = scope
        val targetDate = Date(dateMillis)
        selectDate(
            date = targetDate,
            dateLabel = dateLabelFormatter(targetDate),
            scope = scope,
            forceRegenerate = false,
        )
    }

    fun selectDate(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        forceRegenerate: Boolean = false,
    ) {
        val dayKey = formatDailyBriefDayKey(date)
        initializedDetailScope = scope
        currentDetailScope = scope
        chatJob?.cancel()
        chatJob = null
        chatLoadJob?.cancel()
        chatLoadJob = null
        chatRequestToken.incrementAndGet()
        _chatUiState.value = DailyBriefChatUiState()
        detailJob?.cancel()
        detailJob =
            viewModelScope.launch(ioDispatcher) {
                var dates =
                    if (loadedDetailDatesScope == scope && _detailUiState.value.availableDates.isNotEmpty()) {
                        _detailUiState.value.availableDates
                    } else {
                        dailyBriefService.queryAvailableDates(scope).also {
                            loadedDetailDatesScope = scope
                        }
                    }
                var adjacent = resolveAdjacentBriefDates(dates, dayKey)
                val cacheKey = dailyBriefService.buildCacheKey(date = date, scope = scope)
                val initialCached = dailyBriefService.getCachedRecord(date = date, scope = scope)
                val initialTask = dailyBriefService.taskStates.value[cacheKey]
                val initialCacheVersion = dailyBriefService.cacheVersion.value
                var initiatedGeneration = false

                if (forceRegenerate || (initialCached == null && initialTask !is DailyBriefTaskState.Generating)) {
                    initiatedGeneration = true
                    _detailUiState.value =
                        DailyBriefDetailUiState(
                            date = date,
                            dayKey = dayKey,
                            dateLabel = dateLabel,
                            scopeLabel = scope.scopeLabel,
                            isLoading = true,
                            loadingArticleCount = 0,
                            record = if (forceRegenerate) _detailUiState.value.record else null,
                            error = null,
                            availableDates = dates,
                            adjacentDates = adjacent,
                            newArticleDelta = 0,
                        )
                    dailyBriefService.startGeneration(
                        date = date,
                        dateLabel = dateLabel,
                        scope = scope,
                        forceRegenerate = forceRegenerate,
                    )
                }

                var loadedCacheVersion: Long? = null
                var loadedSourceFilter: DailyBriefSourceFilter? = null
                var latestRecord: DailyBriefRecord? = initialCached
                var latestDelta = 0
                var latestFilterChanged = false
                if (initialCached != null) {
                    val currentSignature =
                        dailyBriefService.resolveEffectiveSourceFilter(scope).signature()
                    latestFilterChanged =
                        isSourceFilterChanged(
                            isGlobalScope = scope.isGlobalScope,
                            currentFilterSignature = currentSignature,
                            cachedFilterSignature = initialCached.sourceFilterSignature,
                        )
                    latestDelta =
                        if (!latestFilterChanged) {
                            val currentCount =
                                dailyBriefService.queryArticlesForDate(date = date, scope = scope).size
                            computeNewArticleDelta(
                                currentCount = currentCount,
                                cachedTotalCount = initialCached.totalArticleCount,
                            )
                        } else {
                            0
                        }
                }

                combine(
                    dailyBriefService.cacheVersion,
                    dailyBriefService.taskStates,
                    dailyBriefService.diffMapSnapshotFlow,
                    dailyBriefService.sourceFilterFlow,
                ) { version, tasks, diffs, sourceFilter ->
                    Quad(version, tasks[cacheKey], diffs, sourceFilter)
                }.collect { (version, task, _, sourceFilter) ->
                    val filterChangedEvent =
                        loadedSourceFilter != null && loadedSourceFilter != sourceFilter
                    if (filterChangedEvent && scope.isGlobalScope) {
                        dates = dailyBriefService.queryAvailableDates(scope)
                        loadedDetailDatesScope = scope
                        adjacent = resolveAdjacentBriefDates(dates, dayKey)
                    }
                    if (loadedCacheVersion != version || loadedSourceFilter != sourceFilter) {
                        val freshRecord =
                            dailyBriefService.getCachedRecord(date = date, scope = scope)
                        latestRecord = freshRecord
                        val currentSignature =
                            dailyBriefService.resolveEffectiveSourceFilter(scope).signature()
                        latestFilterChanged =
                            freshRecord != null &&
                                isSourceFilterChanged(
                                    isGlobalScope = scope.isGlobalScope,
                                    currentFilterSignature = currentSignature,
                                    cachedFilterSignature = freshRecord.sourceFilterSignature,
                                )
                        latestDelta =
                            if (freshRecord != null && !latestFilterChanged) {
                                val currentCount =
                                    dailyBriefService
                                        .queryArticlesForDate(date = date, scope = scope)
                                        .size
                                computeNewArticleDelta(
                                    currentCount = currentCount,
                                    cachedTotalCount = freshRecord.totalArticleCount,
                                )
                            } else {
                                0
                            }
                        loadedCacheVersion = version
                        loadedSourceFilter = sourceFilter
                    }
                    val unreadSourceIds =
                        latestRecord?.let { rec ->
                            dailyBriefService.queryUnreadSourceArticleIds(
                                rec.sourceArticles.map { it.articleId }
                            )
                        }.orEmpty()
                    val scopeUnreadIds =
                        dailyBriefService.queryUnreadArticleIdsForDate(
                            date = date,
                            scope = scope,
                        )

                    when (task) {
                        is DailyBriefTaskState.Generating -> {
                            initiatedGeneration = false
                            _detailUiState.value =
                                DailyBriefDetailUiState(
                                    date = date,
                                    dayKey = dayKey,
                                    dateLabel = dateLabel,
                                    scopeLabel =
                                        latestRecord?.displayScopeLabel()?.ifBlank { scope.scopeLabel }
                                            ?: scope.scopeLabel,
                                    isLoading = true,
                                    loadingArticleCount = task.candidateCount,
                                    record = latestRecord,
                                    error = null,
                                    availableDates = dates,
                                    adjacentDates = adjacent,
                                    newArticleDelta = 0,
                                    sourceFilterChanged = false,
                                    unreadSourceIds = unreadSourceIds,
                                    scopeUnreadIds = scopeUnreadIds,
                                )
                        }
                        is DailyBriefTaskState.Failed -> {
                            initiatedGeneration = false
                            _detailUiState.value =
                                DailyBriefDetailUiState(
                                    date = date,
                                    dayKey = dayKey,
                                    dateLabel = dateLabel,
                                    scopeLabel =
                                        latestRecord?.displayScopeLabel()?.ifBlank { scope.scopeLabel }
                                            ?: scope.scopeLabel,
                                    isLoading = false,
                                    record = latestRecord,
                                    error = task.message,
                                    availableDates = dates,
                                    adjacentDates = adjacent,
                                    newArticleDelta = latestDelta,
                                    sourceFilterChanged = latestFilterChanged,
                                    unreadSourceIds = unreadSourceIds,
                                    scopeUnreadIds = scopeUnreadIds,
                                )
                        }
                        null -> {
                            val record = latestRecord
                            val waitingForForcedRegenStart =
                                initiatedGeneration &&
                                    forceRegenerate &&
                                    version == initialCacheVersion
                            if (waitingForForcedRegenStart) {
                                _detailUiState.value =
                                    DailyBriefDetailUiState(
                                        date = date,
                                        dayKey = dayKey,
                                        dateLabel = dateLabel,
                                        scopeLabel =
                                            record?.displayScopeLabel()?.ifBlank { scope.scopeLabel }
                                                ?: scope.scopeLabel,
                                        isLoading = true,
                                        loadingArticleCount = 0,
                                        record = record,
                                        error = null,
                                        availableDates = dates,
                                        adjacentDates = adjacent,
                                        newArticleDelta = 0,
                                        sourceFilterChanged = false,
                                        unreadSourceIds = unreadSourceIds,
                                        scopeUnreadIds = scopeUnreadIds,
                                    )
                            } else if (record != null) {
                                initiatedGeneration = false
                                _detailUiState.value =
                                    DailyBriefDetailUiState(
                                        date = date,
                                        dayKey = dayKey,
                                        dateLabel = dateLabel,
                                        scopeLabel =
                                            record.displayScopeLabel().ifBlank { scope.scopeLabel },
                                        isLoading = false,
                                        record = record,
                                        error = null,
                                        availableDates = dates,
                                        adjacentDates = adjacent,
                                        newArticleDelta = latestDelta,
                                        sourceFilterChanged = latestFilterChanged,
                                        unreadSourceIds = unreadSourceIds,
                                        scopeUnreadIds = scopeUnreadIds,
                                    )
                            } else if (!initiatedGeneration) {
                                _detailUiState.value =
                                    DailyBriefDetailUiState(
                                        date = date,
                                        dayKey = dayKey,
                                        dateLabel = dateLabel,
                                        scopeLabel = scope.scopeLabel,
                                        isLoading = false,
                                        record = null,
                                        error = null,
                                        availableDates = dates,
                                        adjacentDates = adjacent,
                                        newArticleDelta = 0,
                                        sourceFilterChanged = false,
                                        unreadSourceIds = emptySet(),
                                        scopeUnreadIds = scopeUnreadIds,
                                    )
                            }
                        }
                    }
                }
            }
    }

    fun regenerate(scope: DailyBriefScope) {
        val current = _detailUiState.value
        val date = current.date ?: return
        selectDate(
            date = date,
            dateLabel = current.dateLabel,
            scope = scope,
            forceRegenerate = true,
        )
    }

    fun setBriefReadState(cacheKey: String, isRead: Boolean) {
        viewModelScope.launch(ioDispatcher) {
            dailyBriefService.setBriefReadState(cacheKey = cacheKey, isRead = isRead)
        }
    }

    fun refreshUnreadSourceIds() {
        val current = _detailUiState.value
        val record = current.record
        val date = current.date
        val scope = currentDetailScope
        if (record == null && (date == null || scope == null)) return
        viewModelScope.launch(ioDispatcher) {
            val unread =
                record?.let { rec ->
                    dailyBriefService.queryUnreadSourceArticleIds(
                        rec.sourceArticles.map { it.articleId }
                    )
                }.orEmpty()
            val scopeUnread =
                if (date != null && scope != null) {
                    dailyBriefService.queryUnreadArticleIdsForDate(date = date, scope = scope)
                } else {
                    emptySet()
                }
            _detailUiState.update {
                it.copy(unreadSourceIds = unread, scopeUnreadIds = scopeUnread)
            }
        }
    }

    fun markBriefSourceArticlesAsRead(
        articleIds: List<String>,
        onComplete: (markedCount: Int, remainingScopeUnreadCount: Int) -> Unit,
    ) {
        if (_detailUiState.value.isMarkingRead) return
        val current = _detailUiState.value
        val record = current.record
        val date = current.date
        val scope = currentDetailScope
        _detailUiState.update { it.copy(isMarkingRead = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val count = dailyBriefService.markSourceArticlesAsRead(articleIds)
                val unread =
                    record?.let { rec ->
                        dailyBriefService.queryUnreadSourceArticleIds(
                            rec.sourceArticles.map { it.articleId }
                        )
                    }.orEmpty()
                val scopeUnread =
                    if (date != null && scope != null) {
                        dailyBriefService.queryUnreadArticleIdsForDate(date = date, scope = scope)
                    } else {
                        emptySet()
                    }
                if (scopeUnread.isEmpty() && record != null && !record.isRead) {
                    dailyBriefService.setBriefReadState(record.cacheKey, isRead = true)
                }
                _detailUiState.update {
                    it.copy(
                        unreadSourceIds = unread,
                        scopeUnreadIds = scopeUnread,
                        isMarkingRead = false,
                    )
                }
                withContext(Dispatchers.Main) {
                    onComplete(count, scopeUnread.size)
                }
            } finally {
                _detailUiState.update {
                    if (it.isMarkingRead) it.copy(isMarkingRead = false) else it
                }
            }
        }
    }

    fun markAndGenerateNextUnreadBatch(
        referencedArticleIds: List<String>,
        targetScope: DailyBriefScope,
        onFinishedWithoutRegenerate: (markedCount: Int) -> Unit,
        onScopeChanged: (DailyBriefScope) -> Unit = {},
    ) {
        val current = _detailUiState.value
        if (current.isMarkingRead || current.isLoading) return
        val date = current.date ?: return
        val dateLabel = current.dateLabel
        val currentRecord = current.record
        val previousScope = currentDetailScope
        _detailUiState.update { it.copy(isMarkingRead = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val markedCount =
                    if (referencedArticleIds.isNotEmpty()) {
                        dailyBriefService.markSourceArticlesAsRead(referencedArticleIds)
                    } else {
                        0
                    }
                val remainingUnreadIds =
                    dailyBriefService.queryUnreadArticleIdsForDate(
                        date = date,
                        scope = targetScope,
                    )
                if (remainingUnreadIds.isEmpty()) {
                    if (currentRecord != null && !currentRecord.isRead) {
                        dailyBriefService.setBriefReadState(
                            cacheKey = currentRecord.cacheKey,
                            isRead = true,
                        )
                    }
                    val unreadSourceIds =
                        currentRecord?.let { rec ->
                            dailyBriefService.queryUnreadSourceArticleIds(
                                rec.sourceArticles.map { it.articleId }
                            )
                        }.orEmpty()
                    _detailUiState.update {
                        it.copy(
                            unreadSourceIds = unreadSourceIds,
                            scopeUnreadIds = emptySet(),
                            isMarkingRead = false,
                        )
                    }
                    withContext(Dispatchers.Main) {
                        onFinishedWithoutRegenerate(markedCount)
                    }
                } else {
                    initializedDetailScope = targetScope
                    currentDetailScope = targetScope
                    _detailUiState.update { it.copy(isMarkingRead = false) }
                    if (targetScope != previousScope) {
                        // Launch on applicationScope before replacing the NavEntry so scope switch
                        // doesn't cancel the forced regeneration before it starts.
                        dailyBriefService.startGeneration(
                            date = date,
                            dateLabel = dateLabel,
                            scope = targetScope,
                            forceRegenerate = true,
                        )
                        withContext(Dispatchers.Main) {
                            onScopeChanged(targetScope)
                        }
                    } else {
                        selectDate(
                            date = date,
                            dateLabel = dateLabel,
                            scope = targetScope,
                            forceRegenerate = true,
                        )
                    }
                }
            } finally {
                _detailUiState.update {
                    if (it.isMarkingRead) it.copy(isMarkingRead = false) else it
                }
            }
        }
    }

    fun markAllRemainingUnreadAsRead(
        scope: DailyBriefScope,
        onComplete: (Int) -> Unit,
    ) {
        val current = _detailUiState.value
        if (current.isMarkingRead) return
        val date = current.date ?: return
        val record = current.record
        _detailUiState.update { it.copy(isMarkingRead = true) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val remainingIds =
                    dailyBriefService.queryUnreadArticleIdsForDate(date = date, scope = scope)
                val count = dailyBriefService.markSourceArticlesAsRead(remainingIds.toList())
                if (record != null && !record.isRead) {
                    dailyBriefService.setBriefReadState(record.cacheKey, isRead = true)
                }
                val unread =
                    record?.let { rec ->
                        dailyBriefService.queryUnreadSourceArticleIds(
                            rec.sourceArticles.map { it.articleId }
                        )
                    }.orEmpty()
                val scopeUnread =
                    dailyBriefService.queryUnreadArticleIdsForDate(date = date, scope = scope)
                _detailUiState.update {
                    it.copy(
                        unreadSourceIds = unread,
                        scopeUnreadIds = scopeUnread,
                        isMarkingRead = false,
                    )
                }
                withContext(Dispatchers.Main) {
                    onComplete(count)
                }
            } finally {
                _detailUiState.update {
                    if (it.isMarkingRead) it.copy(isMarkingRead = false) else it
                }
            }
        }
    }

    fun markDayRemainingUnreadAsRead(
        date: Date,
        scope: DailyBriefScope,
        cachedRecord: DailyBriefRecord?,
        onComplete: (Int) -> Unit,
    ) {
        viewModelScope.launch(ioDispatcher) {
            val remainingIds =
                dailyBriefService.queryUnreadArticleIdsForDate(date = date, scope = scope)
            val count = dailyBriefService.markSourceArticlesAsRead(remainingIds.toList())
            if (cachedRecord != null && !cachedRecord.isRead) {
                dailyBriefService.setBriefReadState(cachedRecord.cacheKey, isRead = true)
            }
            withContext(Dispatchers.Main) {
                onComplete(count)
            }
        }
    }

    fun playWithTts(record: DailyBriefRecord, dateLabel: String) {
        dailyBriefService.playWithTts(record = record, dateLabel = dateLabel)
    }

    private fun mergeChatMessagesById(
        persisted: List<AiChatMessage>,
        current: List<AiChatMessage>,
    ): List<AiChatMessage> {
        if (current.isEmpty()) return persisted
        val byId = LinkedHashMap<Long, AiChatMessage>(persisted.size + current.size)
        persisted.forEach { byId[it.id] = it }
        current.forEach { byId[it.id] = it }
        return byId.values.sortedBy { it.id }
    }

    fun openBriefChat(record: DailyBriefRecord, focus: DailyBriefChatFocus? = null) {
        val cacheKey = record.cacheKey
        val previousCacheKey = _chatUiState.value.cacheKey
        val sameSession = previousCacheKey == cacheKey
        if (!sameSession) {
            chatJob?.cancel()
            chatJob = null
            chatRequestToken.incrementAndGet()
        }
        chatLoadJob?.cancel()
        val (modelName, supportsThinking) = dailyBriefService.currentBriefChatConfigSummary()
        _chatUiState.update { current ->
            val currentSameSession = current.cacheKey == cacheKey
            current.copy(
                isOpen = true,
                cacheKey = cacheKey,
                focus = focus,
                messages = if (currentSameSession) current.messages else emptyList(),
                isSending = if (currentSameSession) current.isSending else false,
                streamingPhase = if (currentSameSession) current.streamingPhase else null,
                streamingText = if (currentSameSession) current.streamingText else "",
                error = null,
                notice = if (currentSameSession) current.notice else null,
                modelName = modelName,
                supportsThinkingToggle = supportsThinking,
            )
        }
        chatLoadJob =
            viewModelScope.launch(ioDispatcher) {
                val loaded = dailyBriefService.getBriefChatMessages(cacheKey)
                _chatUiState.update { current ->
                    if (current.cacheKey != cacheKey) {
                        current
                    } else {
                        current.copy(messages = mergeChatMessagesById(loaded, current.messages))
                    }
                }
            }
    }

    fun clearBriefChatFocus() {
        _chatUiState.update { it.copy(focus = null) }
    }

    fun closeBriefChat() {
        _chatUiState.update { it.copy(isOpen = false, error = null) }
    }

    fun updateBriefChatWebSearchEnabled(enabled: Boolean) {
        _chatUiState.update { it.copy(webSearchEnabled = enabled) }
    }

    fun updateBriefChatThinkingEnabled(enabled: Boolean) {
        _chatUiState.update { it.copy(thinkingEnabled = enabled) }
    }

    fun dismissBriefChatNotice() {
        _chatUiState.update { it.copy(notice = null) }
    }

    fun stopBriefChatGeneration() {
        val state = _chatUiState.value
        if (!state.isSending) return
        val cacheKey = state.cacheKey
        val partialText = state.streamingText.trim()
        val contextType = state.messages.lastOrNull()?.contextType ?: "manual"
        chatRequestToken.incrementAndGet()
        chatJob?.cancel()
        chatJob = null
        _chatUiState.update { current ->
            current.copy(
                isSending = false,
                streamingPhase = null,
                streamingText = "",
                error = null,
                notice = AiChatNoticeType.Stopped,
            )
        }
        if (cacheKey.isNotBlank() && partialText.isNotBlank()) {
            chatStopSaveJob?.cancel()
            chatStopSaveJob =
                viewModelScope.launch(ioDispatcher) {
                    val partialMessage =
                        dailyBriefService.appendBriefChatAssistantMessage(
                            cacheKey = cacheKey,
                            content = partialText,
                            contextType = contextType,
                        )
                    _chatUiState.update { current ->
                        if (current.cacheKey != cacheKey) {
                            current
                        } else {
                            current.copy(
                                messages = mergeChatMessagesById(current.messages, listOf(partialMessage))
                            )
                        }
                    }
                }
        }
    }

    fun retryLastBriefChatMessage(
        record: DailyBriefRecord,
        dateLabel: String,
    ) {
        val state = _chatUiState.value
        if (state.isSending) return
        val lastMessage = state.messages.lastOrNull() ?: return
        if (lastMessage.role != AI_CHAT_ROLE_USER) return
        enqueueBriefChatMessage(
            record = record,
            dateLabel = dateLabel,
            question = lastMessage.content,
            contextType = lastMessage.contextType,
            reuseLastUserMessage = true,
        )
    }

    fun clearBriefChatHistory() {
        val state = _chatUiState.value
        if (state.isSending || state.cacheKey.isBlank()) return
        val cacheKey = state.cacheKey
        chatStopSaveJob?.cancel()
        chatStopSaveJob = null
        viewModelScope.launch(ioDispatcher) {
            dailyBriefService.clearBriefChatMessages(cacheKey)
            _chatUiState.update { current ->
                if (current.cacheKey != cacheKey) {
                    current
                } else {
                    current.copy(
                        messages = emptyList(),
                        error = null,
                        notice = null,
                        streamingPhase = null,
                        streamingText = "",
                    )
                }
            }
        }
    }

    fun sendBriefChatQuickAction(
        action: DailyBriefChatQuickAction,
        record: DailyBriefRecord,
        dateLabel: String,
    ) {
        val question =
            buildDailyBriefChatQuickQuestion(
                action = action,
                focus = _chatUiState.value.focus,
            )
        enqueueBriefChatMessage(
            record = record,
            dateLabel = dateLabel,
            question = question,
            contextType = action.name.lowercase(Locale.US),
        )
    }

    fun sendBriefChatMessage(
        question: String,
        record: DailyBriefRecord,
        dateLabel: String,
    ) {
        enqueueBriefChatMessage(
            record = record,
            dateLabel = dateLabel,
            question = question,
            contextType = "manual",
        )
    }

    private fun enqueueBriefChatMessage(
        record: DailyBriefRecord,
        dateLabel: String,
        question: String,
        contextType: String,
        reuseLastUserMessage: Boolean = false,
    ) {
        val trimmedQuestion = question.trim()
        if (trimmedQuestion.isEmpty()) return

        val cacheKey = record.cacheKey
        if (!dailyBriefService.isBriefChatConfigured()) {
            _chatUiState.update { current ->
                if (current.isSending) {
                    current
                } else {
                    current.copy(
                        cacheKey = cacheKey,
                        error = dailyBriefService.briefChatNotConfiguredErrorMessage(),
                    )
                }
            }
            return
        }

        var accepted = false
        var activeFocus: DailyBriefChatFocus? = null
        var webSearchEnabled = true
        var thinkingEnabled = false
        _chatUiState.update { current ->
            if (current.isSending) {
                current
            } else {
                accepted = true
                activeFocus = if (current.cacheKey == cacheKey) current.focus else null
                webSearchEnabled = current.webSearchEnabled
                thinkingEnabled = current.thinkingEnabled
                current.copy(
                    cacheKey = cacheKey,
                    isSending = true,
                    streamingPhase = AiChatStreamPhase.Connecting,
                    streamingText = "",
                    error = null,
                    notice = null,
                )
            }
        }
        if (!accepted) return

        val token = chatRequestToken.incrementAndGet()
        chatJob?.cancel()
        val pendingStopSave = chatStopSaveJob
        chatJob =
            viewModelScope.launch(ioDispatcher) {
                try {
                    pendingStopSave?.join()
                    val persistedHistory = dailyBriefService.getBriefChatMessages(cacheKey)
                    val shouldReuseLastUser =
                        reuseLastUserMessage && persistedHistory.lastOrNull()?.role == AI_CHAT_ROLE_USER
                    val historyBeforeQuestion =
                        if (shouldReuseLastUser) {
                            persistedHistory.dropLast(1)
                        } else {
                            persistedHistory
                        }
                    if (!shouldReuseLastUser) {
                        val userMessage =
                            dailyBriefService.appendBriefChatUserMessage(
                                cacheKey = cacheKey,
                                question = trimmedQuestion,
                                contextType = contextType,
                            )
                        _chatUiState.update { current ->
                            if (current.cacheKey != cacheKey || chatRequestToken.get() != token) {
                                current
                            } else {
                                current.copy(
                                    messages =
                                        mergeChatMessagesById(
                                            persistedHistory + userMessage,
                                            current.messages,
                                        ),
                                    isSending = true,
                                    error = null,
                                )
                            }
                        }
                    }

                    when (
                        val result =
                            dailyBriefService.requestBriefChatReplyStreaming(
                                record = record,
                                dateLabel = dateLabel,
                                focus = activeFocus,
                                historyBeforeQuestion = historyBeforeQuestion,
                                userQuestion = trimmedQuestion,
                                contextType = contextType,
                                webSearchEnabled = webSearchEnabled,
                                thinkingEnabled = thinkingEnabled,
                                onProgress = { progress ->
                                    _chatUiState.update { current ->
                                        if (
                                            current.cacheKey != cacheKey ||
                                                chatRequestToken.get() != token ||
                                                !current.isSending
                                        ) {
                                            current
                                        } else {
                                            current.copy(
                                                streamingPhase = progress.phase,
                                                streamingText = progress.partialText,
                                            )
                                        }
                                    }
                                },
                            )
                    ) {
                        is ApiResult.Success -> {
                            val (assistantMessage, replyResult) = result.data
                            _chatUiState.update { current ->
                                if (current.cacheKey != cacheKey || chatRequestToken.get() != token) {
                                    current
                                } else {
                                    current.copy(
                                        messages =
                                            mergeChatMessagesById(
                                                current.messages,
                                                listOf(assistantMessage),
                                            ),
                                        isSending = false,
                                        streamingPhase = null,
                                        streamingText = "",
                                        error = null,
                                        notice =
                                            if (replyResult.fellBackToOffline) {
                                                AiChatNoticeType.OfflineFallback
                                            } else {
                                                null
                                            },
                                    )
                                }
                            }
                        }
                        is ApiResult.BizError -> {
                            _chatUiState.update { current ->
                                if (current.cacheKey != cacheKey || chatRequestToken.get() != token) {
                                    current
                                } else {
                                    current.copy(
                                        isSending = false,
                                        streamingPhase = null,
                                        streamingText = "",
                                        error = result.exception.message ?: "Business error",
                                    )
                                }
                            }
                        }
                        is ApiResult.NetworkError -> {
                            _chatUiState.update { current ->
                                if (current.cacheKey != cacheKey || chatRequestToken.get() != token) {
                                    current
                                } else {
                                    current.copy(
                                        isSending = false,
                                        streamingPhase = null,
                                        streamingText = "",
                                        error = result.exception.message ?: "Network error",
                                    )
                                }
                            }
                        }
                        is ApiResult.UnknownError -> {
                            _chatUiState.update { current ->
                                if (current.cacheKey != cacheKey || chatRequestToken.get() != token) {
                                    current
                                } else {
                                    current.copy(
                                        isSending = false,
                                        streamingPhase = null,
                                        streamingText = "",
                                        error = result.throwable.message ?: "Unknown error",
                                    )
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    _chatUiState.update { current ->
                        if (current.cacheKey != cacheKey || chatRequestToken.get() != token) {
                            current
                        } else {
                            current.copy(
                                isSending = false,
                                streamingPhase = null,
                                streamingText = "",
                                error = t.message ?: "Unknown error",
                            )
                        }
                    }
                }
            }
    }

    suspend fun articleExists(articleId: String): Boolean =
        withContext(ioDispatcher) { dailyBriefService.articleExists(articleId) }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
