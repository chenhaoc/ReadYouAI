package me.ash.reader.ui.page.home.reading.queue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.ash.reader.domain.service.DailyBriefDetailTarget
import me.ash.reader.domain.service.DailyBriefGenerateResult
import me.ash.reader.domain.service.DailyBriefService
import me.ash.reader.domain.service.TtsDailyBriefLoadResult
import me.ash.reader.domain.service.TtsDailyBriefScopeFilter
import me.ash.reader.infrastructure.android.ttsqueue.CommuteBriefBuildResult
import me.ash.reader.infrastructure.android.ttsqueue.CommuteBriefQueueBuilder
import me.ash.reader.infrastructure.android.ttsqueue.TtsCommuteQueueGenerationMode
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueMode
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueuePlaybackState
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueState
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerOption

@HiltViewModel
class TtsQueueOverlayViewModel @Inject constructor(
    private val ttsQueueController: TtsQueueController,
    private val commuteBriefQueueBuilder: CommuteBriefQueueBuilder,
    private val dailyBriefService: DailyBriefService,
) : ViewModel() {
    val queueState: StateFlow<TtsQueueState> = ttsQueueController.state
    private val _commuteBuildResult = MutableStateFlow<CommuteBriefBuildResult?>(null)
    val commuteBuildResult = _commuteBuildResult.asStateFlow()
    private val _commuteBuildGenerationMode = MutableStateFlow<TtsCommuteQueueGenerationMode?>(null)
    val commuteBuildGenerationMode = _commuteBuildGenerationMode.asStateFlow()
    private val _dailyBriefLoadResult = MutableStateFlow<TtsDailyBriefLoadResult?>(null)
    val dailyBriefLoadResult = _dailyBriefLoadResult.asStateFlow()
    private val _dailyBriefQueueActionLoading = MutableStateFlow(false)
    val dailyBriefQueueActionLoading = _dailyBriefQueueActionLoading.asStateFlow()
    val dailyBriefCompletionEvents = dailyBriefService.completionEvents

    fun switchMode(mode: TtsQueueMode) {
        ttsQueueController.switchMode(mode)
    }

    fun loadCachedDailyBriefs(
        scopeFilter: TtsDailyBriefScopeFilter,
        dateLabelFormatter: (Date) -> String,
    ) {
        if (_dailyBriefQueueActionLoading.value) return
        viewModelScope.launch {
            _dailyBriefQueueActionLoading.value = true
            try {
                val items =
                    dailyBriefService.buildCachedTtsQueueItems(
                        dateLabelFormatter = dateLabelFormatter,
                        scopeFilter = scopeFilter,
                    )
                if (items.isNotEmpty()) {
                    ttsQueueController.replaceDailyBriefQueue(items)
                    ttsQueueController.switchMode(TtsQueueMode.DailyBrief)
                }
                _dailyBriefLoadResult.value =
                    TtsDailyBriefLoadResult(loadedCount = items.size, generatedToday = false)
            } finally {
                _dailyBriefQueueActionLoading.value = false
            }
        }
    }

    fun generateAndLoadDailyBriefs(
        scopeFilter: TtsDailyBriefScopeFilter,
        scopeLabel: String,
        dateLabelFormatter: (Date) -> String,
    ) {
        if (_dailyBriefQueueActionLoading.value) return
        viewModelScope.launch {
            _dailyBriefQueueActionLoading.value = true
            try {
                when (
                    val result =
                        dailyBriefService.generateLatestBriefForTts(
                            scopeFilter = scopeFilter,
                            scopeLabel = scopeLabel,
                            dateLabelFormatter = dateLabelFormatter,
                        )
                ) {
                    is DailyBriefGenerateResult.Success -> {
                        val items =
                            dailyBriefService.buildCachedTtsQueueItems(
                                dateLabelFormatter = dateLabelFormatter,
                                scopeFilter = scopeFilter,
                            )
                        if (items.isNotEmpty()) {
                            ttsQueueController.replaceDailyBriefQueue(items)
                            ttsQueueController.switchMode(TtsQueueMode.DailyBrief)
                        }
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = items.size,
                                generatedToday = true,
                            )
                    }
                    DailyBriefGenerateResult.Empty -> {
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = 0,
                                generatedToday = false,
                                errorMessage = "当前范围暂无可用于聚合的文章",
                            )
                    }
                    DailyBriefGenerateResult.NotConfigured -> {
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = 0,
                                generatedToday = false,
                                errorMessage = "请先在 AI 设置中配置 API 地址与密钥",
                            )
                    }
                    is DailyBriefGenerateResult.Error -> {
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = 0,
                                generatedToday = false,
                                errorMessage = result.message,
                            )
                    }
                }
            } finally {
                _dailyBriefQueueActionLoading.value = false
            }
        }
    }

    fun clearDailyBriefLoadResult() {
        _dailyBriefLoadResult.value = null
    }

    suspend fun resolveDailyBriefDetailTarget(ttsArticleId: String): DailyBriefDetailTarget? =
        dailyBriefService.resolveDetailTargetByTtsArticleId(ttsArticleId)

    fun generateCommuteBrief(
        generationMode: TtsCommuteQueueGenerationMode = TtsCommuteQueueGenerationMode.NewestFirst,
    ) {
        if (_commuteBuildGenerationMode.value != null) return
        viewModelScope.launch {
            _commuteBuildGenerationMode.value = generationMode
            try {
                val result = commuteBriefQueueBuilder.build(generationMode)
                _commuteBuildResult.value = result
                if (result.hasSources) {
                    ttsQueueController.replaceCommuteQueue(result.items, result.meta)
                    ttsQueueController.switchMode(TtsQueueMode.Commute)
                }
            } finally {
                _commuteBuildGenerationMode.value = null
            }
        }
    }

    fun clearCommuteBuildResult() {
        _commuteBuildResult.value = null
    }

    fun stopQueuePlayback() {
        ttsQueueController.pause()
    }

    fun skipQueuePlayback() {
        ttsQueueController.skipToNext()
    }

    fun previousQueuePlayback() {
        ttsQueueController.skipToPrevious()
    }


    fun previousQueueSegment() {
        ttsQueueController.skipToPreviousSegment()
    }


    fun nextQueueSegment() {
        ttsQueueController.skipToNextSegment()
    }

    fun setSleepTimer(option: TtsSleepTimerOption) {
        ttsQueueController.setSleepTimer(option)
    }

    fun toggleCurrentStarred() {
        ttsQueueController.toggleCurrentStarred()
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
            queueState.value.standaloneCurrentItem == null &&
            queueState.value.currentArticleId == articleId &&
            queueState.value.playbackState == TtsQueuePlaybackState.Reading
        ) {
            stopQueuePlayback()
            return
        }
        queueState.value.items.firstOrNull { it.articleId == articleId }?.let {
            if (
                queueState.value.standaloneCurrentItem == null &&
                queueState.value.currentArticleId == articleId
            ) {
                ttsQueueController.resumeCurrent()
            } else {
                ttsQueueController.playNow(it, queueState.value.mode)
            }
        }
    }

    fun seekCurrentPlayback(segmentIndex: Int) {
        ttsQueueController.seekCurrent(segmentIndex)
    }

    fun seekCurrentAudio(positionMs: Long) {
        ttsQueueController.seekCurrentAudio(positionMs)
    }

    fun setAudioPlaybackSpeed(speed: Float) {
        ttsQueueController.setAudioPlaybackSpeed(speed)
    }

    fun setTtsPlaybackSpeed(speed: Float) {
        ttsQueueController.setTtsPlaybackSpeed(speed)
    }

    fun toggleQueuePlayback() {
        when (queueState.value.playbackState) {
            TtsQueuePlaybackState.Idle,
            TtsQueuePlaybackState.Error -> {
                queueState.value.currentItem?.let { ttsQueueController.resumeCurrent() }
            }

            TtsQueuePlaybackState.Preparing -> {
                if (queueState.value.isAudioMode) {
                    stopQueuePlayback()
                }
            }
            TtsQueuePlaybackState.Reading -> stopQueuePlayback()
        }
    }
}
