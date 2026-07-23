package me.ash.reader.ui.page.settings.troubleshooting

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.data.Log
import me.ash.reader.domain.data.SyncLogger
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryRunTrigger
import me.ash.reader.domain.model.ai.AiSummaryRunProgress
import me.ash.reader.domain.model.ai.AiSummaryRunWithProgress
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.OpmlService
import me.ash.reader.domain.service.RssService
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.DefaultDispatcher
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.di.MainDispatcher
import me.ash.reader.ui.ext.fromDataStoreToJSONString
import me.ash.reader.ui.ext.fromJSONStringToDataStore

@HiltViewModel
class TroubleshootingViewModel
@Inject
constructor(
    private val accountService: AccountService,
    private val rssService: RssService,
    private val opmlService: OpmlService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
    @MainDispatcher private val mainDispatcher: CoroutineDispatcher,
    @ApplicationScope private val applicationScope: CoroutineScope,
    val workManager: WorkManager,
    private val syncLogger: SyncLogger,
    private val aiSummaryRunDao: AiSummaryRunDao,
) : ViewModel() {

    private val _troubleshootingUiState = MutableStateFlow(TroubleshootingUiState())
    val troubleshootingUiState: StateFlow<TroubleshootingUiState> =
        _troubleshootingUiState.asStateFlow()

    private val accountId = MutableStateFlow<Int?>(null)
    val aiSummaryRuns =
        accountId.flatMapLatest { currentAccountId ->
            if (currentAccountId == null) {
                flowOf(emptyList())
            } else {
                combine(
                    aiSummaryRunDao.observeRecentRuns(currentAccountId, 20),
                    aiSummaryRunDao.observeItemsForAccount(currentAccountId),
                ) { runs, allItems ->
                    val itemsByRun = allItems.groupBy { it.runId }
                    runs.map { run ->
                        val items = itemsByRun[run.id].orEmpty()
                        AiSummaryRunWithProgress(
                            run = run,
                            progress =
                                AiSummaryRunProgress(
                                    total = items.size,
                                    waiting = items.count { it.state == AiSummaryRunItemState.WAITING },
                                    running = items.count { it.state == AiSummaryRunItemState.RUNNING },
                                    succeeded = items.count { it.state == AiSummaryRunItemState.SUCCEEDED },
                                    failed = items.count { it.state == AiSummaryRunItemState.FAILED },
                                    skipped = items.count { it.state == AiSummaryRunItemState.SKIPPED },
                                    superseded = items.count { it.state == AiSummaryRunItemState.SUPERSEDED },
                                ),
                            items = items,
                        )
                    }
                }
            }
        }

    init {
        viewModelScope.launch { accountId.value = accountService.getCurrentAccountId() }
    }

    fun showWarningDialog() {
        _troubleshootingUiState.update { it.copy(warningDialogVisible = true) }
    }

    fun hideWarningDialog() {
        _troubleshootingUiState.update { it.copy(warningDialogVisible = false) }
    }

    fun tryImport(context: Context, byteArray: ByteArray) {
        //        if (!byteArray.isProbableProtobuf()) {
        //            showWarningDialog()
        //        } else {
        importPreferencesFromJSON(context, byteArray)
        //        }
    }

    fun importPreferencesFromJSON(context: Context, byteArray: ByteArray) {
        viewModelScope.launch(ioDispatcher) { String(byteArray).fromJSONStringToDataStore(context) }
    }

    fun exportPreferencesAsJSON(context: Context, callback: (ByteArray) -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            callback(context.fromDataStoreToJSONString().toByteArray())
        }
    }

    suspend fun getSyncLogs(): List<Log> = syncLogger.list()

    fun clearSyncLogs() = viewModelScope.launch { syncLogger.clear() }
}

enum class AiSummaryRunFilter {
    ALL,
    AUTOMATIC,
    MANUAL,
}

fun filterAiSummaryRuns(
    runs: List<AiSummaryRunWithProgress>,
    filter: AiSummaryRunFilter,
): List<AiSummaryRunWithProgress> =
    when (filter) {
        AiSummaryRunFilter.ALL -> runs
        AiSummaryRunFilter.AUTOMATIC ->
            runs.filter { it.run.trigger == AiSummaryRunTrigger.AUTO_SYNC }
        AiSummaryRunFilter.MANUAL ->
            runs.filter { it.run.trigger == AiSummaryRunTrigger.MANUAL }
    }

data class TroubleshootingUiState(
    val isLoading: Boolean = false,
    val warningDialogVisible: Boolean = false,
)
