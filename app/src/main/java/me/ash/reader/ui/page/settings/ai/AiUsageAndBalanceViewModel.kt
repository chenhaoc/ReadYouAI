package me.ash.reader.ui.page.settings.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.domain.service.AiBalanceQueryResult
import me.ash.reader.domain.service.AiBalanceQueryService
import me.ash.reader.domain.service.detectAiBalanceProvider
import me.ash.reader.domain.service.isKnownAutoBalanceProvider
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import me.ash.reader.infrastructure.android.AiUsageSummary
import me.ash.reader.infrastructure.android.AiUsageTimeRange
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.AiConfigPreset

data class BalanceQueryTarget(
    val key: String,
    val displayName: String,
    val baseUrl: String,
    val apiKey: String,
)

sealed interface PresetBalanceUiState {
    data object Idle : PresetBalanceUiState

    data object Loading : PresetBalanceUiState

    data class Result(val result: AiBalanceQueryResult) : PresetBalanceUiState
}

@HiltViewModel
class AiUsageAndBalanceViewModel
@Inject
constructor(
    private val usageStatsStore: AiUsageStatsStore,
    private val balanceQueryService: AiBalanceQueryService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _llmRange = MutableStateFlow(AiUsageTimeRange.THIS_WEEK)
    val llmRange: StateFlow<AiUsageTimeRange> = _llmRange.asStateFlow()

    private val _ttsRange = MutableStateFlow(AiUsageTimeRange.THIS_MONTH)
    val ttsRange: StateFlow<AiUsageTimeRange> = _ttsRange.asStateFlow()

    val llmSummary: StateFlow<AiUsageSummary> =
        combine(
            _llmRange,
            usageStatsStore.revision,
        ) { range, _ ->
            withContext(ioDispatcher) { usageStatsStore.summarize(range) }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AiUsageSummary(range = AiUsageTimeRange.THIS_WEEK),
        )

    val ttsSummary: StateFlow<AiUsageSummary> =
        combine(
            _ttsRange,
            usageStatsStore.revision,
        ) { range, _ ->
            withContext(ioDispatcher) { usageStatsStore.summarize(range) }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AiUsageSummary(range = AiUsageTimeRange.THIS_MONTH),
        )

    private val _balanceStates = MutableStateFlow<Map<String, PresetBalanceUiState>>(emptyMap())
    val balanceStates: StateFlow<Map<String, PresetBalanceUiState>> = _balanceStates.asStateFlow()

    fun selectLlmRange(range: AiUsageTimeRange) {
        _llmRange.value = range
    }

    fun selectTtsRange(range: AiUsageTimeRange) {
        _ttsRange.value = range
    }

    fun queryBalance(target: BalanceQueryTarget) {
        val current = _balanceStates.value[target.key]
        if (current is PresetBalanceUiState.Loading) return
        _balanceStates.update { it + (target.key to PresetBalanceUiState.Loading) }
        viewModelScope.launch {
            val result =
                balanceQueryService.queryBalance(
                    baseUrl = target.baseUrl,
                    apiKey = target.apiKey,
                )
            _balanceStates.update { it + (target.key to PresetBalanceUiState.Result(result)) }
        }
    }

    fun refreshUsage() {
        usageStatsStore.notifyTimeBoundaryRefresh()
    }

    fun queryMissingKnownBalances(targets: List<BalanceQueryTarget>) {
        val currentStates = _balanceStates.value
        targets
            .filter { target ->
                val state = currentStates[target.key]
                state == null && isKnownAutoBalanceProvider(detectAiBalanceProvider(target.baseUrl))
            }
            .forEach { queryBalance(it) }
    }

    fun queryAllBalances(targets: List<BalanceQueryTarget>) {
        targets.forEach { queryBalance(it) }
    }

    fun clearAllUsage(onComplete: () -> Unit = {}) {
        viewModelScope.launch(ioDispatcher) {
            usageStatsStore.clearAll()
            withContext(Dispatchers.Main) {
                onComplete()
            }
        }
    }
}

internal fun buildBalanceQueryTargets(
    presets: List<AiConfigPreset>,
    fallbackBaseUrl: String,
    fallbackApiKey: String,
    fallbackName: String,
): List<BalanceQueryTarget> {
    val validPresets =
        presets.filter { it.baseUrl.isNotBlank() && it.apiKey.isNotBlank() }
    if (validPresets.isNotEmpty()) {
        val grouped = LinkedHashMap<Pair<String, String>, MutableList<AiConfigPreset>>()
        for (preset in validPresets) {
            val groupKey = preset.baseUrl.trim() to preset.apiKey.trim()
            grouped.getOrPut(groupKey) { mutableListOf() }.add(preset)
        }
        return grouped.entries.map { (pair, items) ->
            val names =
                items.map { it.name.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(" / ")
                    .ifBlank { fallbackName }
            BalanceQueryTarget(
                key = "${pair.first}|${pair.second.hashCode()}",
                displayName = names,
                baseUrl = pair.first,
                apiKey = pair.second,
            )
        }
    }
    val url = fallbackBaseUrl.trim()
    val key = fallbackApiKey.trim()
    if (url.isNotEmpty() && key.isNotEmpty()) {
        return listOf(
            BalanceQueryTarget(
                key = "$url|${key.hashCode()}",
                displayName = fallbackName,
                baseUrl = url,
                apiKey = key,
            )
        )
    }
    return emptyList()
}
