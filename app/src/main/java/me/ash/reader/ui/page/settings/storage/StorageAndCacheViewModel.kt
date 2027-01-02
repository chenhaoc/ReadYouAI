package me.ash.reader.ui.page.settings.storage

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
import kotlinx.coroutines.withContext
import me.ash.reader.domain.service.OldReadArticleRetentionWindow
import me.ash.reader.domain.service.StorageCleanupResult
import me.ash.reader.domain.service.StorageCleanupService
import me.ash.reader.domain.service.StorageUsageSummary
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.di.MainDispatcher

enum class StorageCleanupAction {
    ALL_CACHES,
    IMAGE_CACHE,
    FULL_CONTENT_CACHE,
    HTTP_CACHE,
    ONLINE_TTS_CACHE,
    TEMP_AND_LOGS,
    OLD_READ_ARTICLES,
    AI_SUMMARY_RUNS,
    COMPACT_DATABASE,
}

data class StorageAndCacheUiState(
    val usage: StorageUsageSummary = StorageUsageSummary(),
    val isLoading: Boolean = true,
    val activeAction: StorageCleanupAction? = null,
) {
    val isBusy: Boolean
        get() = activeAction != null
}

@HiltViewModel
class StorageAndCacheViewModel
@Inject
constructor(
    private val storageCleanupService: StorageCleanupService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    @MainDispatcher private val mainDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(StorageAndCacheUiState())
    val uiState: StateFlow<StorageAndCacheUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null

    init {
        refreshUsage()
    }

    fun refreshUsage() {
        if (_uiState.value.isBusy) return
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch(ioDispatcher) {
                val usage = runCatching { storageCleanupService.inspectUsage() }.getOrNull()
                if (!_uiState.value.isBusy) {
                    _uiState.update { state ->
                        state.copy(
                            usage = usage ?: state.usage,
                            isLoading = false,
                        )
                    }
                }
            }
    }

    fun clearAllCaches(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.ALL_CACHES, onComplete) {
            storageCleanupService.clearAllCaches()
        }
    }

    fun clearImageCache(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.IMAGE_CACHE, onComplete) {
            storageCleanupService.clearImageCache()
        }
    }

    fun clearFullContentCache(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.FULL_CONTENT_CACHE, onComplete) {
            storageCleanupService.clearFullContentCache()
        }
    }

    fun clearHttpCache(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.HTTP_CACHE, onComplete) {
            storageCleanupService.clearHttpCache()
        }
    }

    fun clearOnlineTtsCache(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.ONLINE_TTS_CACHE, onComplete) {
            storageCleanupService.clearOnlineTtsCache()
        }
    }

    fun clearTempAndLogs(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.TEMP_AND_LOGS, onComplete) {
            storageCleanupService.clearTempAndLogs()
        }
    }

    fun clearOldReadArticles(
        window: OldReadArticleRetentionWindow,
        onComplete: (Result<StorageCleanupResult>) -> Unit,
    ) {
        runCleanup(StorageCleanupAction.OLD_READ_ARTICLES, onComplete) {
            storageCleanupService.clearOldReadArticles(window)
        }
    }

    fun clearAiSummaryRunHistory(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.AI_SUMMARY_RUNS, onComplete) {
            storageCleanupService.clearAiSummaryRunHistory()
        }
    }

    fun compactDatabase(onComplete: (Result<StorageCleanupResult>) -> Unit) {
        runCleanup(StorageCleanupAction.COMPACT_DATABASE, onComplete) {
            storageCleanupService.compactDatabase()
        }
    }

    private fun runCleanup(
        action: StorageCleanupAction,
        onComplete: (Result<StorageCleanupResult>) -> Unit,
        block: suspend () -> StorageCleanupResult,
    ) {
        if (_uiState.value.isBusy) return
        refreshJob?.cancel()
        _uiState.update { it.copy(activeAction = action) }
        viewModelScope.launch(ioDispatcher) {
            val result = runCatching { block() }
            val updatedUsage = runCatching { storageCleanupService.inspectUsage() }.getOrNull()
            _uiState.update { state ->
                state.copy(
                    usage = updatedUsage ?: state.usage,
                    isLoading = false,
                    activeAction = null,
                )
            }
            withContext(mainDispatcher) {
                onComplete(result)
            }
        }
    }
}
