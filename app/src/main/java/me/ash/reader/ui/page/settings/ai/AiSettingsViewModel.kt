package me.ash.reader.ui.page.settings.ai

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import me.ash.reader.infrastructure.android.AiUsageSummary
import me.ash.reader.infrastructure.android.AiUsageTimeRange
import me.ash.reader.infrastructure.android.AzureTtsPlaybackClient
import me.ash.reader.infrastructure.android.AzureTtsService
import me.ash.reader.infrastructure.android.AzureVoiceInfo
import me.ash.reader.infrastructure.android.BUILTIN_AZURE_VOICES
import me.ash.reader.infrastructure.android.builtinVoicesFor
import me.ash.reader.infrastructure.android.resolveOpenAiModelsBaseUrl
import me.ash.reader.infrastructure.android.sortTtsCandidateModels
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.AzureTtsConfig
import me.ash.reader.infrastructure.preference.OnlineTtsProvider
import me.ash.reader.domain.model.ai.AiSummaryWorkerState
import me.ash.reader.domain.model.ai.MissingArticleCursor
import me.ash.reader.domain.model.ai.MissingSummaryArticle
import me.ash.reader.domain.model.ai.toRunWithProgress
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiSummaryRepository
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.AiSummaryPrecomputeWorker
import me.ash.reader.domain.service.DailyBriefService
import me.ash.reader.domain.service.PendingAiSummaryEnqueuer
import me.ash.reader.domain.service.resolveAiSummaryWorkerState
import me.ash.reader.infrastructure.preference.AiConfigPreset
import me.ash.reader.infrastructure.preference.AiConfigPresetState
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.resolvePresetIdAfterDelete
import me.ash.reader.infrastructure.preference.buildAiConfigPreset
import me.ash.reader.infrastructure.preference.readAiConfigPresetState
import me.ash.reader.infrastructure.preference.readLegacyAiConfigPresetState
import me.ash.reader.infrastructure.preference.setAiScenePresetBinding
import me.ash.reader.infrastructure.preference.updateAiConfigPresetState
import me.ash.reader.ui.ext.dataStore
import me.ash.reader.ui.page.home.brief.DailyBriefAccountSourcesState
import me.ash.reader.infrastructure.net.ApiResult

private const val DEFAULT_PRESET_COPY_SUFFIX = "Copy"

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class AiSettingsViewModel @Inject constructor(
    private val aiSummaryRepository: AiSummaryRepository,
    private val aiChatRepository: AiChatRepository,
    private val accountService: AccountService,
    private val pendingAiSummaryEnqueuer: PendingAiSummaryEnqueuer,
    private val workManager: WorkManager,
    private val articleDao: ArticleDao,
    private val aiSummaryRunDao: AiSummaryRunDao,
    private val dailyBriefService: DailyBriefService,
    private val azureTtsService: AzureTtsService,
    private val azureTtsPlaybackClient: AzureTtsPlaybackClient,
    private val aiUsageStatsStore: AiUsageStatsStore,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    val monthlyUsageSummary: StateFlow<AiUsageSummary> =
        aiUsageStatsStore.revision
            .map {
                withContext(ioDispatcher) {
                    aiUsageStatsStore.summarize(AiUsageTimeRange.THIS_MONTH)
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = AiUsageSummary(),
            )

    private val _azureVoices = MutableStateFlow<List<AzureVoiceInfo>>(BUILTIN_AZURE_VOICES)
    val azureVoices: StateFlow<List<AzureVoiceInfo>> = _azureVoices.asStateFlow()

    private val _isLoadingAzureVoices = MutableStateFlow(false)
    val isLoadingAzureVoices: StateFlow<Boolean> = _isLoadingAzureVoices.asStateFlow()

    private val _azureVoicesError = MutableStateFlow<String?>(null)
    val azureVoicesError: StateFlow<String?> = _azureVoicesError.asStateFlow()

    private val _previewingAzureVoice = MutableStateFlow<String?>(null)
    val previewingAzureVoice: StateFlow<String?> = _previewingAzureVoice.asStateFlow()

    private var previewJob: Job? = null
    private val previewToken = AtomicLong(0L)
    private var fetchVoicesJob: Job? = null
    private val fetchVoicesToken = AtomicLong(0L)

    fun resetVoicesForProvider(config: AzureTtsConfig) {
        val token = fetchVoicesToken.incrementAndGet()
        fetchVoicesJob?.cancel()
        fetchVoicesJob = null
        _isLoadingAzureVoices.value = false
        _azureVoicesError.value = null
        _azureVoices.value = builtinVoicesFor(config.provider)
        fetchVoicesJob =
            viewModelScope.launch(ioDispatcher) {
                val loaded = azureTtsService.loadVoicesForProvider(config)
                if (fetchVoicesToken.get() == token) {
                    _azureVoices.value = loaded
                }
            }
    }

    fun loadCachedOrFetchVoices(config: AzureTtsConfig, aiPresets: List<AiConfigPreset>) {
        val token = fetchVoicesToken.incrementAndGet()
        fetchVoicesJob?.cancel()
        fetchVoicesJob = null
        _isLoadingAzureVoices.value = false
        _azureVoicesError.value = null
        fetchVoicesJob =
            viewModelScope.launch(ioDispatcher) {
                val loaded = azureTtsService.loadVoicesForProvider(config)
                if (fetchVoicesToken.get() != token) return@launch
                _azureVoices.value = loaded
                if (config.provider == OnlineTtsProvider.AZURE) {
                    val cached = azureTtsService.loadCachedVoices(config.endpointOrRegion)
                    if (cached.isEmpty() && config.isConfiguredFor(aiPresets)) {
                        fetchVoicesInternal(config, aiPresets, token)
                    }
                }
            }
    }

    fun fetchVoices(config: AzureTtsConfig, aiPresets: List<AiConfigPreset>) {
        val token = fetchVoicesToken.incrementAndGet()
        fetchVoicesJob?.cancel()
        fetchVoicesJob =
            viewModelScope.launch {
                fetchVoicesInternal(config, aiPresets, token)
            }
    }

    private suspend fun fetchVoicesInternal(
        config: AzureTtsConfig,
        aiPresets: List<AiConfigPreset>,
        token: Long,
    ) {
        _isLoadingAzureVoices.value = true
        _azureVoicesError.value = null
        try {
            azureTtsService
                .fetchVoicesForProvider(config = config, aiPresets = aiPresets)
                .onSuccess { voices ->
                    if (fetchVoicesToken.get() == token) {
                        if (voices.isNotEmpty()) {
                            _azureVoices.value = voices
                        }
                        _azureVoicesError.value = null
                    }
                }
                .onFailure { error ->
                    if (fetchVoicesToken.get() == token) {
                        _azureVoicesError.value = error.message ?: "Failed to fetch voices"
                    }
                }
        } finally {
            if (fetchVoicesToken.get() == token) {
                _isLoadingAzureVoices.value = false
            }
        }
    }

    fun fetchTtsModels(
        baseUrl: String,
        apiKey: String,
        onSuccess: (List<String>) -> Unit,
        onError: (String) -> Unit,
    ) {
        val normalizedBaseUrl = resolveOpenAiModelsBaseUrl(baseUrl)
        viewModelScope.launch {
            when (val result = aiSummaryRepository.fetchAvailableModels(normalizedBaseUrl, apiKey)) {
                is ApiResult.Success -> onSuccess(sortTtsCandidateModels(result.data))
                is ApiResult.BizError -> onError(result.exception.message ?: "Business error")
                is ApiResult.NetworkError -> onError(result.exception.message ?: "Network error")
                is ApiResult.UnknownError -> onError(result.throwable.message ?: "Unknown error")
            }
        }
    }

    fun previewVoice(
        config: AzureTtsConfig,
        aiPresets: List<AiConfigPreset>,
        voiceName: String,
        sampleText: String,
        onError: (String) -> Unit,
    ) {
        val token = previewToken.incrementAndGet()
        previewJob?.cancel()
        azureTtsPlaybackClient.stopPreview()
        _previewingAzureVoice.value = voiceName
        previewJob =
            viewModelScope.launch {
                try {
                    val result =
                        azureTtsService.synthesizeToFile(
                            config = config,
                            aiPresets = aiPresets,
                            voiceName = voiceName,
                            text = sampleText,
                        )
                    if (previewToken.get() != token) return@launch
                    result
                        .onSuccess { file ->
                            if (previewToken.get() != token) return@onSuccess
                            azureTtsPlaybackClient.playPreviewFile(file) {
                                if (previewToken.get() == token) {
                                    _previewingAzureVoice.value = null
                                }
                            }
                        }
                        .onFailure { error ->
                            if (previewToken.get() == token) {
                                _previewingAzureVoice.value = null
                                onError(error.message ?: "Preview failed")
                            }
                        }
                } catch (ce: CancellationException) {
                    throw ce
                }
            }
    }

    fun loadCachedOrFetchAzureVoices(endpointOrRegion: String, apiKey: String) {
        loadCachedOrFetchVoices(
            config = AzureTtsConfig(endpointOrRegion = endpointOrRegion, apiKey = apiKey),
            aiPresets = emptyList(),
        )
    }

    fun fetchAzureVoices(endpointOrRegion: String, apiKey: String) {
        fetchVoices(
            config = AzureTtsConfig(endpointOrRegion = endpointOrRegion, apiKey = apiKey),
            aiPresets = emptyList(),
        )
    }

    fun previewAzureVoice(
        endpointOrRegion: String,
        apiKey: String,
        voiceName: String,
        sampleText: String,
        onError: (String) -> Unit,
    ) {
        previewVoice(
            config = AzureTtsConfig(endpointOrRegion = endpointOrRegion, apiKey = apiKey),
            aiPresets = emptyList(),
            voiceName = voiceName,
            sampleText = sampleText,
            onError = onError,
        )
    }

    fun stopAzureVoicePreview() {
        previewToken.incrementAndGet()
        previewJob?.cancel()
        previewJob = null
        azureTtsPlaybackClient.stopPreview()
        _previewingAzureVoice.value = null
    }

    override fun onCleared() {
        stopAzureVoicePreview()
        super.onCleared()
    }

    private val accountId = MutableStateFlow<Int?>(null)
    private val selectedSummaryRunId = MutableStateFlow<String?>(null)
    private val summaryWorkerState =
        accountId
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(AiSummaryWorkerState.FINISHED)
                } else {
                    workManager
                        .getWorkInfosByTagFlow(AiSummaryPrecomputeWorker.accountWorkerTag(id))
                        .map { workInfos ->
                            resolveAiSummaryWorkerState(
                                workInfos.map { it.state }
                            )
                        }
                }
            }
            .distinctUntilChanged()
    val missingSummaryCount =
        accountId
            .flatMapLatest { id ->
                if (id == null) flowOf(0) else articleDao.observeEligibleMissingSummaryCount(id)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val dailyBriefCacheCount =
        combine(
            dailyBriefService.cacheVersion,
            dailyBriefService.retentionConfigFlow,
        ) { _, _ ->
            withContext(ioDispatcher) { dailyBriefService.cachedBriefCount() }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _dailyBriefAccountSources = MutableStateFlow(DailyBriefAccountSourcesState())
    val dailyBriefAccountSources: StateFlow<DailyBriefAccountSourcesState> =
        _dailyBriefAccountSources.asStateFlow()

    fun loadDailyBriefAccountSources() {
        viewModelScope.launch {
            val (currentAccountId, groupsWithFeeds) =
                withContext(ioDispatcher) { dailyBriefService.queryAccountSources() }
            _dailyBriefAccountSources.value =
                DailyBriefAccountSourcesState(
                    isLoaded = true,
                    accountId = currentAccountId,
                    groupsWithFeeds = groupsWithFeeds,
                )
        }
    }

    fun clearDailyBriefCache(onCleared: (Int) -> Unit) {
        viewModelScope.launch {
            val removed = dailyBriefService.clearAllBriefCache()
            onCleared(removed)
        }
    }

    val latestSummaryRun =
        accountId
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(null)
                } else {
                    combine(
                        aiSummaryRunDao.observeRecentRuns(id, 1),
                        aiSummaryRunDao.observeItemsForAccount(id),
                        summaryWorkerState,
                    ) { runs, allItems, workerState ->
                        runs.firstOrNull()?.let { run ->
                            val items = allItems.filter { it.runId == run.id }
                            run.toRunWithProgress(items, workerState)
                        }
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val selectedSummaryRun =
        selectedSummaryRunId
            .flatMapLatest { runId ->
                if (runId == null) {
                    flowOf(null)
                } else {
                    combine(
                        aiSummaryRunDao.observeRun(runId),
                        aiSummaryRunDao.observeItems(runId),
                        summaryWorkerState,
                    ) { run, items, workerState ->
                        run?.toRunWithProgress(items, workerState)
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch { accountId.value = accountService.getCurrentAccountId() }
        loadDailyBriefAccountSources()
    }

    fun selectSummaryRun(runId: String?) {
        selectedSummaryRunId.value = runId
    }

    fun loadMissingSummaryArticles(
        cursor: MissingArticleCursor? = null,
        limit: Int = 50,
        onResult: (List<MissingSummaryArticle>) -> Unit,
    ) {
        viewModelScope.launch {
            val id = accountId.value ?: accountService.getCurrentAccountId()
            onResult(
                articleDao.queryEligibleMissingSummaryArticlePage(
                    accountId = id,
                    beforeDate = cursor?.publishedAt,
                    beforeArticleId = cursor?.articleId,
                    limit = limit.coerceIn(1, 50),
                )
            )
        }
    }

    suspend fun readPresetState(context: Context): AiConfigPresetState {
        val preferences = context.dataStore.data.first()
        return preferences.readAiConfigPresetState()
            ?: preferences.readLegacyAiConfigPresetState()
            ?: AiConfigPresetState(emptyList(), "")
    }

    fun setCurrentPreset(
        context: Context,
        presetId: String,
        onComplete: () -> Unit = {},
    ) {
        viewModelScope.launch {
            context.updateAiConfigPresetState { state ->
                state.copy(currentPresetId = presetId)
            }
            onComplete()
        }
    }

    fun setScenePresetBinding(
        context: Context,
        scene: AiFeatureScene,
        presetId: String?,
        onComplete: () -> Unit = {},
    ) {
        viewModelScope.launch {
            context.setAiScenePresetBinding(scene = scene, presetId = presetId)
            onComplete()
        }
    }

    fun savePreset(
        context: Context,
        preset: AiConfigPreset,
        setAsCurrent: Boolean,
        onComplete: () -> Unit = {},
    ) {
        viewModelScope.launch {
            context.updateAiConfigPresetState(
                fallback = AiConfigPresetState(presets = listOf(preset), currentPresetId = preset.id),
            ) { state ->
                val existingIndex = state.presets.indexOfFirst { it.id == preset.id }
                val updatedPresets =
                    if (existingIndex >= 0) {
                        state.presets.toMutableList().apply { this[existingIndex] = preset }
                    } else {
                        state.presets + preset
                    }
                state.copy(
                    presets = updatedPresets,
                    currentPresetId = if (setAsCurrent || state.currentPresetId.isBlank()) preset.id else state.currentPresetId,
                )
            }
            onComplete()
        }
    }

    fun deletePreset(
        context: Context,
        presetId: String,
        onComplete: () -> Unit = {},
    ) {
        viewModelScope.launch {
            context.updateAiConfigPresetState { state ->
                val remaining = state.presets.filterNot { it.id == presetId }
                state.copy(
                    presets = remaining,
                    currentPresetId = resolvePresetIdAfterDelete(remaining, state.currentPresetId),
                )
            }
            onComplete()
        }
    }

    fun duplicatePreset(source: AiConfigPreset): AiConfigPreset =
        buildAiConfigPreset(
            name = "${source.name} ${DEFAULT_PRESET_COPY_SUFFIX}",
            baseUrl = source.baseUrl,
            apiKey = source.apiKey,
            model = source.model,
        )

    fun fetchModels(
        baseUrl: String,
        apiKey: String,
        onSuccess: (List<String>) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            when (val result = aiSummaryRepository.fetchAvailableModels(baseUrl, apiKey)) {
                is ApiResult.Success -> onSuccess(result.data)
                is ApiResult.BizError -> onError(result.exception.message ?: "Business error")
                is ApiResult.NetworkError -> onError(result.exception.message ?: "Network error")
                is ApiResult.UnknownError -> onError(result.throwable.message ?: "Unknown error")
            }
        }
    }

    fun testConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            when (val result = aiSummaryRepository.testAiServiceConnection(baseUrl, apiKey, model)) {
                is ApiResult.Success -> onSuccess()
                is ApiResult.BizError -> onError(result.exception.message ?: "Business error")
                is ApiResult.NetworkError -> onError(result.exception.message ?: "Network error")
                is ApiResult.UnknownError -> onError(result.throwable.message ?: "Unknown error")
            }
        }
    }

    fun testWebSearch(
        baseUrl: String,
        apiKey: String,
        model: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            when (val result = aiChatRepository.testWebSearch(baseUrl, apiKey, model)) {
                is ApiResult.Success -> onSuccess()
                is ApiResult.BizError -> onError(result.exception.message ?: "Business error")
                is ApiResult.NetworkError -> onError(result.exception.message ?: "Network error")
                is ApiResult.UnknownError -> onError(result.throwable.message ?: "Unknown error")
            }
        }
    }

    fun enqueueUnreadSummaryBackfill(onResult: (PendingAiSummaryEnqueuer.BackfillResult) -> Unit) {
        viewModelScope.launch {
            val accountId = accountService.getCurrentAccountId()
            val result =
                pendingAiSummaryEnqueuer.enqueueUnreadBackfill(
                    accountId = accountId,
                    requireBackfillOnSync = false,
                )
            if (result is PendingAiSummaryEnqueuer.BackfillResult.Enqueued && result.count > 0) {
                AiSummaryPrecomputeWorker.enqueueOneTimeWork(workManager, accountId)
            }
            onResult(result)
        }
    }
}
