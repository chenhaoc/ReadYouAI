package me.ash.reader.ui.page.home.reading.queue

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.R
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
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.DailyBriefSourceFilter

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class TtsQueueOverlayViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ttsQueueController: TtsQueueController,
    private val commuteBriefQueueBuilder: CommuteBriefQueueBuilder,
    private val dailyBriefService: DailyBriefService,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {
    val queueState: StateFlow<TtsQueueState> = ttsQueueController.state
    private val _commuteBuildResult = MutableStateFlow<CommuteBriefBuildResult?>(null)
    val commuteBuildResult = _commuteBuildResult.asStateFlow()
    private val _commuteBuildGenerationMode = MutableStateFlow<TtsCommuteQueueGenerationMode?>(null)
    val commuteBuildGenerationMode = _commuteBuildGenerationMode.asStateFlow()
    private val _commuteActionCompletedSeq = MutableStateFlow(0L)
    val commuteActionCompletedSeq = _commuteActionCompletedSeq.asStateFlow()
    private val _dailyBriefLoadResult = MutableStateFlow<TtsDailyBriefLoadResult?>(null)
    val dailyBriefLoadResult = _dailyBriefLoadResult.asStateFlow()
    private val _dailyBriefQueueActionLoading = MutableStateFlow(false)
    val dailyBriefQueueActionLoading = _dailyBriefQueueActionLoading.asStateFlow()
    private val _dailyBriefActionCompletedSeq = MutableStateFlow(0L)
    val dailyBriefActionCompletedSeq = _dailyBriefActionCompletedSeq.asStateFlow()
    val activeDailyBriefSourceFilter: StateFlow<DailyBriefSourceFilter> =
        dailyBriefService.sourceFilterFlow
            .mapLatest {
                withContext(ioDispatcher) {
                    runCatching { dailyBriefService.queryCurrentEffectiveSourceFilter() }
                        .getOrDefault(DailyBriefSourceFilter())
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = DailyBriefSourceFilter(),
            )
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
                    withContext(ioDispatcher) {
                        dailyBriefService.buildCachedTtsQueueItems(
                            dateLabelFormatter = dateLabelFormatter,
                            scopeFilter = scopeFilter,
                        )
                    }
                if (items.isNotEmpty()) {
                    ttsQueueController.replaceDailyBriefQueue(items)
                    switchToDailyBriefIfSafe()
                }
                _dailyBriefLoadResult.value =
                    TtsDailyBriefLoadResult(loadedCount = items.size, generatedToday = false)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _dailyBriefLoadResult.value =
                    TtsDailyBriefLoadResult(
                        loadedCount = 0,
                        generatedToday = false,
                        errorMessage =
                            t.message?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.daily_brief_error_unknown),
                    )
            } finally {
                _dailyBriefQueueActionLoading.value = false
                _dailyBriefActionCompletedSeq.update { it + 1L }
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
                val result =
                    withContext(ioDispatcher) {
                        dailyBriefService.generateLatestBriefForTts(
                            scopeFilter = scopeFilter,
                            scopeLabel = scopeLabel,
                            dateLabelFormatter = dateLabelFormatter,
                        )
                    }
                when (result) {
                    is DailyBriefGenerateResult.Success -> {
                        val items =
                            withContext(ioDispatcher) {
                                dailyBriefService.buildCachedTtsQueueItems(
                                    dateLabelFormatter = dateLabelFormatter,
                                    scopeFilter = scopeFilter,
                                )
                            }
                        if (items.isNotEmpty()) {
                            ttsQueueController.replaceDailyBriefQueue(items)
                            switchToDailyBriefIfSafe()
                        }
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = items.size,
                                generatedToday = !result.fromCache,
                            )
                    }
                    DailyBriefGenerateResult.Empty -> {
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = 0,
                                generatedToday = false,
                                errorMessage =
                                    context.getString(R.string.daily_brief_error_empty_scope),
                            )
                    }
                    DailyBriefGenerateResult.NotConfigured -> {
                        _dailyBriefLoadResult.value =
                            TtsDailyBriefLoadResult(
                                loadedCount = 0,
                                generatedToday = false,
                                errorMessage =
                                    context.getString(R.string.daily_brief_error_not_configured),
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
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _dailyBriefLoadResult.value =
                    TtsDailyBriefLoadResult(
                        loadedCount = 0,
                        generatedToday = false,
                        errorMessage =
                            t.message?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.daily_brief_error_unknown),
                    )
            } finally {
                _dailyBriefQueueActionLoading.value = false
                _dailyBriefActionCompletedSeq.update { it + 1L }
            }
        }
    }

    private fun switchToDailyBriefIfSafe() {
        val current = queueState.value
        val anotherModeIsPlaying =
            current.mode != TtsQueueMode.DailyBrief &&
                (current.playbackState == TtsQueuePlaybackState.Reading ||
                    current.playbackState == TtsQueuePlaybackState.Preparing)
        if (!anotherModeIsPlaying) {
            ttsQueueController.switchMode(TtsQueueMode.DailyBrief)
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
                val result =
                    withContext(ioDispatcher) {
                        commuteBriefQueueBuilder.build(generationMode)
                    }
                _commuteBuildResult.value = result
                if (result.hasSources) {
                    ttsQueueController.replaceCommuteQueue(result.items, result.meta)
                    switchToCommuteIfSafe()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                timber.log.Timber.w(t, "Failed to generate commute brief")
            } finally {
                _commuteBuildGenerationMode.value = null
                _commuteActionCompletedSeq.update { it + 1L }
            }
        }
    }

    private fun switchToCommuteIfSafe() {
        val current = queueState.value
        val anotherModeIsPlaying =
            current.mode != TtsQueueMode.Commute &&
                (current.playbackState == TtsQueuePlaybackState.Reading ||
                    current.playbackState == TtsQueuePlaybackState.Preparing)
        if (!anotherModeIsPlaying) {
            ttsQueueController.switchMode(TtsQueueMode.Commute)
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
