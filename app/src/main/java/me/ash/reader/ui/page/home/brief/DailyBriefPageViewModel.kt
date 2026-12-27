package me.ash.reader.ui.page.home.brief

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject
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
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.domain.service.DailyBriefService
import me.ash.reader.domain.service.DailyBriefTaskState
import me.ash.reader.infrastructure.di.IODispatcher

data class DailyBriefListItem(
    val dateItem: ArticleDateJumpItem,
    val dayKey: String,
    val cachedRecord: DailyBriefRecord?,
    val newArticleDelta: Int,
    val isGenerating: Boolean = false,
    val generatingArticleCount: Int = 0,
    val errorMessage: String? = null,
)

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
    val unreadSourceIds: Set<String> = emptySet(),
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

    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var initializedDetailScope: DailyBriefScope? = null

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
                var baseItems: List<DailyBriefListItem> = emptyList()

                combine(dailyBriefService.cacheVersion, dailyBriefService.taskStates) {
                    version,
                    tasks ->
                    version to tasks
                }.collect { (version, tasks) ->
                    if (loadedCacheVersion != version) {
                        val dates =
                            dailyBriefService
                                .queryAvailableDates(scope)
                                .distinctBy { formatDailyBriefDayKey(it.date) }
                                .sortedByDescending { formatDailyBriefDayKey(it.date) }
                        val cachedByDay = dailyBriefService.queryCachedRecordsByDayKey(scope)
                        baseItems =
                            dates.map { dateItem ->
                                val dayKey = formatDailyBriefDayKey(dateItem.date)
                                val cached = cachedByDay[dayKey]
                                DailyBriefListItem(
                                    dateItem = dateItem,
                                    dayKey = dayKey,
                                    cachedRecord = cached,
                                    newArticleDelta =
                                        cached?.let {
                                            computeNewArticleDelta(
                                                currentCount = dateItem.articleCount,
                                                cachedTotalCount = it.totalArticleCount,
                                            )
                                        } ?: 0,
                                )
                            }
                        loadedCacheVersion = version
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
        detailJob?.cancel()
        detailJob =
            viewModelScope.launch(ioDispatcher) {
                val dates =
                    _detailUiState.value.availableDates.ifEmpty {
                        dailyBriefService.queryAvailableDates(scope)
                    }
                val adjacent = resolveAdjacentBriefDates(dates, dayKey)
                val cacheKey = dailyBriefService.buildCacheKey(date = date, scope = scope)
                val initialCached = dailyBriefService.getCachedRecord(date = date, scope = scope)
                val initialTask = dailyBriefService.taskStates.value[cacheKey]

                if (forceRegenerate || (initialCached == null && initialTask !is DailyBriefTaskState.Generating)) {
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
                var latestRecord: DailyBriefRecord? = initialCached
                var latestDelta = 0
                if (initialCached != null) {
                    val currentCount =
                        dailyBriefService.queryArticlesForDate(date = date, scope = scope).size
                    latestDelta =
                        computeNewArticleDelta(
                            currentCount = currentCount,
                            cachedTotalCount = initialCached.totalArticleCount,
                        )
                }

                combine(
                    dailyBriefService.cacheVersion,
                    dailyBriefService.taskStates,
                    dailyBriefService.diffMapSnapshotFlow,
                ) { version, tasks, diffs ->
                    Triple(version, tasks[cacheKey], diffs)
                }.collect { (version, task, _) ->
                    if (loadedCacheVersion != version) {
                        val freshRecord =
                            dailyBriefService.getCachedRecord(date = date, scope = scope)
                        latestRecord = freshRecord
                        latestDelta =
                            if (freshRecord != null) {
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
                    }
                    val unreadSourceIds =
                        latestRecord?.let { rec ->
                            dailyBriefService.queryUnreadSourceArticleIds(
                                rec.sourceArticles.map { it.articleId }
                            )
                        }.orEmpty()

                    when (task) {
                        is DailyBriefTaskState.Generating -> {
                            _detailUiState.value =
                                DailyBriefDetailUiState(
                                    date = date,
                                    dayKey = dayKey,
                                    dateLabel = dateLabel,
                                    scopeLabel = latestRecord?.scopeLabel?.ifBlank { scope.scopeLabel }
                                        ?: scope.scopeLabel,
                                    isLoading = true,
                                    loadingArticleCount = task.candidateCount,
                                    record = latestRecord,
                                    error = null,
                                    availableDates = dates,
                                    adjacentDates = adjacent,
                                    newArticleDelta = 0,
                                    unreadSourceIds = unreadSourceIds,
                                )
                        }
                        is DailyBriefTaskState.Failed -> {
                            _detailUiState.value =
                                DailyBriefDetailUiState(
                                    date = date,
                                    dayKey = dayKey,
                                    dateLabel = dateLabel,
                                    scopeLabel = scope.scopeLabel,
                                    isLoading = false,
                                    record = latestRecord,
                                    error = task.message,
                                    availableDates = dates,
                                    adjacentDates = adjacent,
                                    newArticleDelta = latestDelta,
                                    unreadSourceIds = unreadSourceIds,
                                )
                        }
                        null -> {
                            val record = latestRecord
                            if (record != null) {
                                _detailUiState.value =
                                    DailyBriefDetailUiState(
                                        date = date,
                                        dayKey = dayKey,
                                        dateLabel = dateLabel,
                                        scopeLabel = record.scopeLabel.ifBlank { scope.scopeLabel },
                                        isLoading = false,
                                        record = record,
                                        error = null,
                                        availableDates = dates,
                                        adjacentDates = adjacent,
                                        newArticleDelta = latestDelta,
                                        unreadSourceIds = unreadSourceIds,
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
        val record = _detailUiState.value.record ?: return
        viewModelScope.launch(ioDispatcher) {
            val unread =
                dailyBriefService.queryUnreadSourceArticleIds(
                    record.sourceArticles.map { it.articleId }
                )
            _detailUiState.update { it.copy(unreadSourceIds = unread) }
        }
    }

    fun markBriefSourceArticlesAsRead(
        articleIds: List<String>,
        onComplete: (Int) -> Unit,
    ) {
        viewModelScope.launch(ioDispatcher) {
            val count = dailyBriefService.markSourceArticlesAsRead(articleIds)
            val unread =
                _detailUiState.value.record?.let { rec ->
                    dailyBriefService.queryUnreadSourceArticleIds(
                        rec.sourceArticles.map { it.articleId }
                    )
                }.orEmpty()
            _detailUiState.update { it.copy(unreadSourceIds = unread) }
            withContext(Dispatchers.Main) {
                onComplete(count)
            }
        }
    }

    fun playWithTts(record: DailyBriefRecord, dateLabel: String) {
        dailyBriefService.playWithTts(record = record, dateLabel = dateLabel)
    }

    suspend fun articleExists(articleId: String): Boolean =
        withContext(ioDispatcher) { dailyBriefService.articleExists(articleId) }
}
