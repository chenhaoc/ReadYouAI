package me.ash.reader.ui.page.home.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Calendar
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.infrastructure.android.AndroidStringsHelper
import me.ash.reader.infrastructure.android.GlobalSearchHistoryStore
import me.ash.reader.infrastructure.di.IODispatcher

enum class SearchTimeRange {
    ALL,
    TODAY,
    LAST_7_DAYS,
    LAST_30_DAYS,
}

data class GlobalSearchUiState(
    val query: String = "",
    val timeRange: SearchTimeRange = SearchTimeRange.ALL,
    val onlyUnread: Boolean = false,
    val onlyStarred: Boolean = false,
    val onlyHighValue: Boolean = false,
    val selectedGroupId: String? = null,
    val selectedFeedId: String? = null,
    val groups: List<Group> = emptyList(),
    val feeds: List<Feed> = emptyList(),
    val history: List<String> = emptyList(),
    val results: List<ArticleWithFeed> = emptyList(),
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
) {
    val hasActiveFilters: Boolean
        get() =
            timeRange != SearchTimeRange.ALL ||
                onlyUnread ||
                onlyStarred ||
                onlyHighValue ||
                selectedGroupId != null ||
                selectedFeedId != null

    val shouldShowResults: Boolean
        get() = query.isNotBlank() || hasActiveFilters
}

@HiltViewModel
class GlobalSearchViewModel
@Inject
constructor(
    private val accountService: AccountService,
    private val articleDao: ArticleDao,
    private val groupDao: GroupDao,
    private val feedDao: FeedDao,
    private val historyStore: GlobalSearchHistoryStore,
    private val stringsHelper: AndroidStringsHelper,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GlobalSearchUiState())
    val uiState: StateFlow<GlobalSearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        loadInitialData()
    }

    private fun loadInitialData() {
        viewModelScope.launch(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            val groups = groupDao.queryAll(accountId)
            val feeds = feedDao.queryAll(accountId)
            val history = historyStore.load()
            _uiState.update {
                it.copy(
                    groups = groups,
                    feeds = feeds,
                    history = history,
                )
            }
        }
    }

    fun updateQuery(query: String) {
        _uiState.update { it.copy(query = query) }
        scheduleSearch(debounceMs = 220L)
    }

    fun submitQuery(query: String = _uiState.value.query) {
        val trimmed = query.trim()
        _uiState.update { it.copy(query = trimmed) }
        if (trimmed.isNotEmpty()) {
            viewModelScope.launch(ioDispatcher) {
                val updated = historyStore.record(trimmed)
                _uiState.update { it.copy(history = updated) }
            }
        }
        scheduleSearch(debounceMs = 0L)
    }

    fun selectHistoryItem(item: String) {
        submitQuery(item)
    }

    fun removeHistoryItem(item: String) {
        viewModelScope.launch(ioDispatcher) {
            val updated = historyStore.remove(item)
            _uiState.update { it.copy(history = updated) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch(ioDispatcher) {
            historyStore.clear()
            _uiState.update { it.copy(history = emptyList()) }
        }
    }

    fun setTimeRange(timeRange: SearchTimeRange) {
        _uiState.update { it.copy(timeRange = timeRange) }
        scheduleSearch(debounceMs = 0L)
    }

    fun toggleUnread() {
        _uiState.update { it.copy(onlyUnread = !it.onlyUnread) }
        scheduleSearch(debounceMs = 0L)
    }

    fun toggleStarred() {
        _uiState.update { it.copy(onlyStarred = !it.onlyStarred) }
        scheduleSearch(debounceMs = 0L)
    }

    fun toggleHighValue() {
        _uiState.update { it.copy(onlyHighValue = !it.onlyHighValue) }
        scheduleSearch(debounceMs = 0L)
    }

    fun selectScope(groupId: String?, feedId: String?) {
        _uiState.update {
            it.copy(
                selectedGroupId = groupId,
                selectedFeedId = feedId,
            )
        }
        scheduleSearch(debounceMs = 0L)
    }

    fun resetFilters() {
        _uiState.update {
            it.copy(
                timeRange = SearchTimeRange.ALL,
                onlyUnread = false,
                onlyStarred = false,
                onlyHighValue = false,
                selectedGroupId = null,
                selectedFeedId = null,
            )
        }
        scheduleSearch(debounceMs = 0L)
    }

    private fun scheduleSearch(debounceMs: Long) {
        searchJob?.cancel()
        val snapshot = _uiState.value
        if (!snapshot.shouldShowResults) {
            _uiState.update { it.copy(results = emptyList(), isSearching = false, hasSearched = false) }
            return
        }
        searchJob =
            viewModelScope.launch(ioDispatcher) {
                if (debounceMs > 0L) delay(debounceMs)
                _uiState.update { it.copy(isSearching = true) }
                val accountId = accountService.getCurrentAccountId()
                val sinceDate = resolveSearchSinceDate(snapshot.timeRange)
                val rows =
                    articleDao.searchArticlesAdvanced(
                        accountId = accountId,
                        query = snapshot.query.trim().takeIf { it.isNotEmpty() },
                        groupId = snapshot.selectedGroupId,
                        feedId = snapshot.selectedFeedId,
                        onlyUnread = snapshot.onlyUnread,
                        onlyStarred = snapshot.onlyStarred,
                        minValueScore = if (snapshot.onlyHighValue) 4 else null,
                        sinceDate = sinceDate,
                        sortByValueScore = snapshot.onlyHighValue,
                        limit = 120,
                    )
                val formatted =
                    rows.map { item ->
                        item.copy(
                            article =
                                item.article.apply {
                                    dateString = stringsHelper.formatAsString(date)
                                }
                        )
                    }
                _uiState.update {
                    it.copy(
                        results = formatted,
                        isSearching = false,
                        hasSearched = true,
                    )
                }
            }
    }
}

internal fun resolveSearchSinceDate(
    range: SearchTimeRange,
    nowMillis: Long = System.currentTimeMillis(),
): Date? {
    return when (range) {
        SearchTimeRange.ALL -> null
        SearchTimeRange.TODAY -> {
            Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.time
        }
        SearchTimeRange.LAST_7_DAYS -> Date(nowMillis - 7L * 24L * 60L * 60L * 1000L)
        SearchTimeRange.LAST_30_DAYS -> Date(nowMillis - 30L * 24L * 60L * 60L * 1000L)
    }
}
