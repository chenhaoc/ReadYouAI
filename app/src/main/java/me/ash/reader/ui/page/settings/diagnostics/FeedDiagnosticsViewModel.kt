package me.ash.reader.ui.page.settings.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.FilterStateUseCase
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.service.FeedDiagnosticCategory
import me.ash.reader.domain.service.FeedDiagnosticItem
import me.ash.reader.domain.service.FeedDiagnosticsReport
import me.ash.reader.domain.service.FeedDiagnosticsService
import me.ash.reader.infrastructure.di.IODispatcher

data class FeedDiagnosticsUiState(
    val report: FeedDiagnosticsReport = FeedDiagnosticsReport(),
    val selectedCategory: FeedDiagnosticCategory = FeedDiagnosticCategory.ALL,
    val isLoading: Boolean = true,
) {
    val visibleItems: List<FeedDiagnosticItem>
        get() = report.filterBy(selectedCategory)
}

@HiltViewModel
class FeedDiagnosticsViewModel
@Inject
constructor(
    private val diagnosticsService: FeedDiagnosticsService,
    private val filterStateUseCase: FilterStateUseCase,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedDiagnosticsUiState())
    val uiState: StateFlow<FeedDiagnosticsUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch(ioDispatcher) {
                _uiState.update { it.copy(isLoading = true) }
                val report = runCatching { diagnosticsService.inspectCurrentAccount() }.getOrNull()
                _uiState.update { state ->
                    state.copy(
                        report = report ?: state.report,
                        isLoading = false,
                    )
                }
            }
    }

    fun selectCategory(category: FeedDiagnosticCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun clearSyncErrors() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch(ioDispatcher) {
                diagnosticsService.clearSyncErrors()
                val report = runCatching { diagnosticsService.inspectCurrentAccount() }.getOrNull()
                _uiState.update { state ->
                    state.copy(
                        report = report ?: state.report,
                        isLoading = false,
                    )
                }
            }
    }

    fun focusFeedInFlow(feed: Feed) {
        filterStateUseCase.updateFilterState(
            feed = feed,
            group = null,
            filter = Filter.All,
            searchContent = null,
            onlyHighValue = false,
        )
    }
}
