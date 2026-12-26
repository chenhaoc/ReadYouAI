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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.service.DailyBriefGenerateResult
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.domain.service.DailyBriefService
import me.ash.reader.infrastructure.di.IODispatcher

data class DailyBriefListItem(
    val dateItem: ArticleDateJumpItem,
    val dayKey: String,
    val cachedRecord: DailyBriefRecord?,
    val newArticleDelta: Int,
)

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
                val dates =
                    dailyBriefService
                        .queryAvailableDates(scope)
                        .distinctBy { formatDailyBriefDayKey(it.date) }
                        .sortedByDescending { formatDailyBriefDayKey(it.date) }
                val cachedByDay = dailyBriefService.queryCachedRecordsByDayKey(scope)
                val items =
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
                _listUiState.value =
                    DailyBriefListUiState(
                        isLoading = false,
                        scopeLabel = scope.scopeLabel,
                        items = items,
                    )
            }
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

                if (!forceRegenerate) {
                    val cached = dailyBriefService.getCachedRecord(date = date, scope = scope)
                    if (cached != null) {
                        val currentCount =
                            dailyBriefService.queryArticlesForDate(date = date, scope = scope).size
                        _detailUiState.value =
                            DailyBriefDetailUiState(
                                date = date,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = cached.scopeLabel.ifBlank { scope.scopeLabel },
                                isLoading = false,
                                record = cached,
                                error = null,
                                availableDates = dates,
                                adjacentDates = adjacent,
                                newArticleDelta =
                                    computeNewArticleDelta(
                                        currentCount = currentCount,
                                        cachedTotalCount = cached.totalArticleCount,
                                    ),
                            )
                        return@launch
                    }
                }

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

                val articles = dailyBriefService.queryArticlesForDate(date = date, scope = scope)
                when (
                    val result =
                        dailyBriefService.generateAndCache(
                            date = date,
                            dateLabel = dateLabel,
                            scope = scope,
                            articles = articles,
                            onCandidatesReady = { count ->
                                _detailUiState.update { it.copy(loadingArticleCount = count) }
                            },
                        )
                ) {
                    is DailyBriefGenerateResult.Success -> {
                        _detailUiState.update {
                            if (it.dayKey != dayKey) {
                                it
                            } else {
                                it.copy(
                                    isLoading = false,
                                    record = result.record,
                                    error = null,
                                    newArticleDelta = 0,
                                )
                            }
                        }
                    }
                    DailyBriefGenerateResult.Empty -> {
                        _detailUiState.update {
                            it.copy(isLoading = false, error = "该日期暂无可用于聚合的文章")
                        }
                    }
                    DailyBriefGenerateResult.NotConfigured -> {
                        _detailUiState.update {
                            it.copy(isLoading = false, error = "请先在 AI 设置中配置 API 地址与密钥")
                        }
                    }
                    is DailyBriefGenerateResult.Error -> {
                        _detailUiState.update {
                            it.copy(isLoading = false, error = result.message)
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

    fun playWithTts(record: DailyBriefRecord, dateLabel: String) {
        dailyBriefService.playWithTts(record = record, dateLabel = dateLabel)
    }

    suspend fun articleExists(articleId: String): Boolean =
        withContext(ioDispatcher) { dailyBriefService.articleExists(articleId) }
}
