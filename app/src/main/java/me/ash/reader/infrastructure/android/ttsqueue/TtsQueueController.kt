package me.ash.reader.infrastructure.android.ttsqueue

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.math.abs
import me.ash.reader.infrastructure.android.MediaPlaybackProgressStore

@Serializable
data class TtsQueueSnapshot(
    val articleIds: List<String> = emptyList(),
    val currentArticleId: String? = null,
    val wasPlaying: Boolean = false,
    val currentProgress: Float? = null,
    val currentSegmentIndex: Int? = null,
    val currentSegmentCount: Int? = null,
    val bookmarks: List<TtsPlaybackBookmark> = emptyList(),
    val mode: TtsQueueMode = TtsQueueMode.Normal,
    val normalItems: List<TtsQueueItem> = emptyList(),
    val normalCurrentArticleId: String? = null,
    val normalBookmarks: List<TtsPlaybackBookmark> = emptyList(),
    val commuteItems: List<TtsQueueItem> = emptyList(),
    val commuteCurrentArticleId: String? = null,
    val commuteBookmarks: List<TtsPlaybackBookmark> = emptyList(),
    val commuteMeta: TtsCommuteQueueMeta? = null,
    val dailyBriefItems: List<TtsQueueItem> = emptyList(),
    val dailyBriefCurrentArticleId: String? = null,
    val dailyBriefBookmarks: List<TtsPlaybackBookmark> = emptyList(),
    val audioItems: List<TtsQueueItem> = emptyList(),
    val audioCurrentArticleId: String? = null,
    val audioStandaloneCurrentItem: TtsQueueItem? = null,
    val audioBookmarks: List<TtsPlaybackBookmark> = emptyList(),
    val audioPlaybackSpeed: Float = 1.0f,
    val ttsPlaybackSpeed: Float = 1.0f,
)

data class TtsQueuePlayableArticle(
    val item: TtsQueueItem,
    val htmlContent: String,
    val segmentCharCounts: List<Int> = emptyList(),
)

sealed interface TtsPlaybackEvent {
    data object Completed : TtsPlaybackEvent

    data class Progress(val current: Int, val total: Int) : TtsPlaybackEvent

    data class AudioProgress(
        val positionMs: Long,
        val durationMs: Long,
        val isPlaying: Boolean,
    ) : TtsPlaybackEvent

    data object Failed : TtsPlaybackEvent
}

interface TtsQueueSnapshotStore {
    suspend fun readSnapshot(): TtsQueueSnapshot?

    suspend fun writeSnapshot(snapshot: TtsQueueSnapshot?)
}

interface TtsQueueArticleRepository {
    suspend fun get(item: TtsQueueItem): TtsQueuePlayableArticle?

    suspend fun getById(articleId: String): TtsQueuePlayableArticle?

    suspend fun isUnread(articleId: String): Boolean

    suspend fun markAsRead(articleId: String)

    fun observeIsStarred(articleId: String): Flow<Boolean>

    suspend fun markAsStarred(articleId: String, isStarred: Boolean)
}

interface TtsQueuePlaybackClient {
    val events: Flow<TtsPlaybackEvent>

    suspend fun play(article: TtsQueuePlayableArticle, startSegmentIndex: Int = 0)

    suspend fun play(
        article: TtsQueuePlayableArticle,
        startSegmentIndex: Int = 0,
        speed: Float,
    ) {
        play(article, startSegmentIndex)
    }

    suspend fun playAudio(
        article: TtsQueuePlayableArticle,
        startPositionMs: Long = 0L,
        speed: Float = 1.0f,
    ) {
        play(article, 0)
    }

    fun pause() {
        stop()
    }

    fun seekAudio(positionMs: Long) = Unit

    fun setAudioSpeed(speed: Float) = Unit

    fun setTtsSpeed(speed: Float) = Unit

    fun stop()
}

interface TtsPlaybackServiceLauncher {
    fun startService()
    fun stopService()
}

class TtsQueueController(
    private val snapshotStore: TtsQueueSnapshotStore,
    private val articleRepository: TtsQueueArticleRepository,
    private val playbackClient: TtsQueuePlaybackClient,
    private val serviceLauncher: TtsPlaybackServiceLauncher,
    private val coroutineScope: CoroutineScope,
    private val markReadOnCommuteComplete: () -> Boolean = { false },
    private val mediaProgressStore: MediaPlaybackProgressStore? = null,
) {
    private var normalState = TtsQueueState(mode = TtsQueueMode.Normal)
    private var commuteState = TtsQueueState(mode = TtsQueueMode.Commute)
    private var dailyBriefState = TtsQueueState(mode = TtsQueueMode.DailyBrief)
    private var audioState = TtsQueueState(mode = TtsQueueMode.Audio)
    private val _state = MutableStateFlow(normalState)
    val state = _state.asStateFlow()
    private val _audioState = MutableStateFlow(audioState)
    val audioQueueState = _audioState.asStateFlow()
    private val _completedArticleIds = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val completedArticleIds: SharedFlow<String> = _completedArticleIds.asSharedFlow()
    private val stateLock = Any()
    private val restoreCompleted = CompletableDeferred<Unit>()
    private var lastPersistedAudioPositionMs: Long = -AUDIO_PERSIST_INTERVAL_MS
    private var playJob: Job? = null
    private var playGeneration: Long = 0L
    private var restored: Boolean = false
    private val mutatedModesBeforeRestore = mutableSetOf<TtsQueueMode>()
    private var activeModeMutatedBeforeRestore: Boolean = false

    private var sleepTimerJob: Job? = null
    private var sleepTimerGeneration: Long = 0L
    private val persistMutex = Mutex()
    private val persistLock = Any()
    private var pendingPersistSnapshot: TtsQueueSnapshot? = null

    init {
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            playbackClient.events.collect { event ->
                handlePlaybackEvent(event)
            }
        }
        observeCurrentItemStarred()
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                restore()
            } finally {
                if (!restoreCompleted.isCompleted) {
                    restoreCompleted.complete(Unit)
                }
            }
        }
    }

    val isRestoreCompleted: Boolean
        get() = restoreCompleted.isCompleted

    suspend fun awaitRestore() {
        restoreCompleted.await()
    }

    fun switchMode(mode: TtsQueueMode) {
        synchronized(stateLock) {
            if (_state.value.mode == mode) return
            if (!restored) {
                activeModeMutatedBeforeRestore = true
                mutatedModesBeforeRestore += _state.value.mode
                mutatedModesBeforeRestore += mode
            }
            recordCurrentAudioProgressLocked()
            cancelInFlightPlayLocked()
            playbackClient.stop()
            cancelSleepTimerLocked()
            setActiveStateLocked(
                _state.value.copy(
                    playbackState = TtsQueuePlaybackState.Idle,
                    sleepTimer = TtsSleepTimerState(),
                    currentSegmentStartedAtMillis = null,
                    currentSegmentDurationMs = 0,
                )
            )
            val nextState =
                stateFor(mode).copy(
                    mode = mode,
                    playbackState = TtsQueuePlaybackState.Idle,
                    sleepTimer = TtsSleepTimerState(),
                    currentSegmentStartedAtMillis = null,
                    currentSegmentDurationMs = 0,
                )
            _state.value = nextState
            setActiveStateLocked(nextState)
        }
        persistAsync(wasPlaying = false)
        serviceLauncher.stopService()
    }

    fun enqueue(item: TtsQueueItem, mode: TtsQueueMode = TtsQueueMode.Normal) {
        updateQueue(mode) { TtsQueueReducer.append(it, item) }
        persistAsync()
    }

    fun appendCommuteQueue(items: List<TtsQueueItem>) {
        if (items.isEmpty()) return
        updateQueue(TtsQueueMode.Commute) { state ->
            val updated =
                items.fold(state.copy(commuteMeta = null)) { acc, item ->
                    TtsQueueReducer.append(acc, item)
                }
            if (updated.currentArticleId == null) {
                updated.copy(currentArticleId = updated.items.firstOrNull()?.articleId)
            } else {
                updated
            }
        }
        persistAsync()
    }

    fun replaceCommuteQueue(items: List<TtsQueueItem>, meta: TtsCommuteQueueMeta?) {
        var shouldStopService = false
        var wasPlaying = false
        synchronized(stateLock) {
            val isCommuteActive = _state.value.mode == TtsQueueMode.Commute
            if (isCommuteActive) {
                cancelInFlightPlayLocked()
                playbackClient.stop()
                sleepTimerJob?.cancel()
                sleepTimerJob = null
                shouldStopService = true
            }
            val updated =
                TtsQueueState(
                    items = items,
                    currentArticleId = items.firstOrNull()?.articleId,
                    mode = TtsQueueMode.Commute,
                    commuteMeta = meta,
                    ttsPlaybackSpeed = commuteState.ttsPlaybackSpeed,
                )
            commuteState = updated
            if (isCommuteActive) {
                _state.value = updated
            }
            wasPlaying = !shouldStopService && _state.value.playbackState == TtsQueuePlaybackState.Reading
        }
        persistAsync(wasPlaying = wasPlaying)
        if (shouldStopService) {
            serviceLauncher.stopService()
        }
    }

    fun replaceDailyBriefQueue(items: List<TtsQueueItem>) {
        var shouldStopService = false
        var wasPlaying = false
        synchronized(stateLock) {
            val isDailyBriefActive = _state.value.mode == TtsQueueMode.DailyBrief
            if (isDailyBriefActive) {
                cancelInFlightPlayLocked()
                playbackClient.stop()
                sleepTimerJob?.cancel()
                sleepTimerJob = null
                shouldStopService = true
            }
            val previousItemsById = dailyBriefState.items.associateBy { it.articleId }
            val newItemsById = items.associateBy { it.articleId }
            val preservedBookmarks =
                dailyBriefState.bookmarks.filterKeys { id ->
                    val prev = previousItemsById[id]
                    val next = newItemsById[id]
                    prev != null &&
                        next != null &&
                        prev.summaryHtmlContent == next.summaryHtmlContent &&
                        prev.audioUrl == next.audioUrl
                }
            val nextCurrentArticleId =
                dailyBriefState.currentArticleId?.takeIf { it in newItemsById }
                    ?: items.firstOrNull()?.articleId
            val updated =
                TtsQueueState(
                    items = items,
                    currentArticleId = nextCurrentArticleId,
                    bookmarks = preservedBookmarks,
                    mode = TtsQueueMode.DailyBrief,
                    ttsPlaybackSpeed = dailyBriefState.ttsPlaybackSpeed,
                )
            dailyBriefState = updated
            if (isDailyBriefActive) {
                _state.value = updated
            }
            wasPlaying = !shouldStopService && _state.value.playbackState == TtsQueuePlaybackState.Reading
        }
        persistAsync(wasPlaying = wasPlaying)
        if (shouldStopService) {
            serviceLauncher.stopService()
        }
    }

    fun playNow(item: TtsQueueItem, mode: TtsQueueMode = TtsQueueMode.Normal) {
        synchronized(stateLock) {
            if (!restored) {
                activeModeMutatedBeforeRestore = true
                mutatedModesBeforeRestore += mode
            }
            recordCurrentAudioProgressLocked()
            cancelInFlightPlayLocked()
            playbackClient.stop()
            val previousMode = _state.value.mode
            if (previousMode != mode) {
                cancelSleepTimerLocked()
                setActiveStateLocked(
                    _state.value.copy(
                        playbackState = TtsQueuePlaybackState.Idle,
                        sleepTimer = TtsSleepTimerState(),
                        currentSegmentStartedAtMillis = null,
                        currentSegmentDurationMs = 0,
                    )
                )
            }
            updateQueueLocked(mode) {
                TtsQueueReducer.playNow(it, item).copy(
                    playbackState = TtsQueuePlaybackState.Preparing,
                    currentSegmentStartedAtMillis = null,
                    currentSegmentDurationMs = 0,
                ).syncSleepTimerTarget()
            }
            if (previousMode != mode) {
                _state.value = stateFor(mode)
            }
        }
        persistAsync()
        serviceLauncher.startService()
        launchPlayCurrentArticle()
    }

    fun resumeCurrent() {
        if (_state.value.currentArticleId == null) return
        startCurrentPlayback()
    }

    fun pause() {
        val pausedAudioSnapshot =
            synchronized(stateLock) {
                cancelInFlightPlayLocked()
                playbackClient.pause()
                val current = _state.value
                val audioRecord =
                    if (current.isAudioMode && current.currentArticleId != null && !current.currentItem?.audioUrl.isNullOrBlank()) {
                        Triple(
                            current.currentArticleId,
                            current.currentItem!!.audioUrl!!,
                            current.currentAudioPositionMs to current.currentAudioDurationMs,
                        )
                    } else {
                        null
                    }
                setActiveStateLocked(current.copy(playbackState = TtsQueuePlaybackState.Idle))
                audioRecord
            }
        pausedAudioSnapshot?.let { (articleId, audioUrl, progress) ->
            mediaProgressStore?.record(articleId, audioUrl, progress.first, progress.second)
        }
        persistAsync(wasPlaying = false)
    }

    fun skipToPrevious() {
        val items = _state.value.items
        if (items.isEmpty()) return
        val currentIndex = _state.value.currentIndex
        val previousIndex =
            when {
                currentIndex == null -> items.lastIndex
                currentIndex <= 0 -> items.lastIndex
                else -> currentIndex - 1
            }
        playIndex(previousIndex)
    }

    fun skipToPreviousSegment() {
        if (_state.value.isAudioMode) {
            skipAudioBy(-AUDIO_SKIP_DELTA_MS)
            return
        }
        if (!_state.value.hasPreviousSegment) return
        seekCurrent(_state.value.currentSegmentIndex - 1)
    }

    fun playAudioAt(item: TtsQueueItem, positionMs: Long) {
        val targetMs = positionMs.coerceAtLeast(0L)
        synchronized(stateLock) {
            val isSameTrack =
                _state.value.isAudioMode &&
                    _state.value.currentArticleId == item.articleId &&
                    _state.value.currentItem?.audioUrl == item.audioUrl
            if (isSameTrack && _state.value.isPlayingOrPreparing()) {
                seekCurrentAudio(targetMs)
                return
            }

            cancelInFlightPlayLocked()
            recordCurrentAudioProgressLocked()
            val previousMode = _state.value.mode
            if (!isSameTrack) {
                playbackClient.stop()
            }
            if (previousMode != TtsQueueMode.Audio) {
                cancelSleepTimerLocked()
                setActiveStateLocked(
                    _state.value.copy(
                        playbackState = TtsQueuePlaybackState.Idle,
                        sleepTimer = TtsSleepTimerState(),
                        currentSegmentStartedAtMillis = null,
                        currentSegmentDurationMs = 0,
                    )
                )
            }
            updateQueueLocked(TtsQueueMode.Audio) { current ->
                val updated =
                    TtsQueueReducer.playStandaloneOrExisting(current, item).copy(
                        playbackState = TtsQueuePlaybackState.Preparing,
                        currentSegmentStartedAtMillis = null,
                        currentSegmentDurationMs = 0,
                    ).syncSleepTimerTarget()
                val bookmark =
                    updated.bookmarks[item.articleId]
                        ?: TtsPlaybackBookmark(articleId = item.articleId)
                val clampedMs =
                    if (bookmark.durationMs > 0L) targetMs.coerceIn(0L, bookmark.durationMs) else targetMs
                updated.copy(
                    bookmarks = updated.bookmarks + (item.articleId to bookmark.copy(positionMs = clampedMs)),
                )
            }
            if (previousMode != TtsQueueMode.Audio) {
                _state.value = stateFor(TtsQueueMode.Audio)
            }
            lastPersistedAudioPositionMs = targetMs
        }
        persistAsync(wasPlaying = true)
        serviceLauncher.startService()
        launchPlayCurrentArticle()
    }

    fun updateAudioBookmark(item: TtsQueueItem, positionMs: Long): Boolean {
        val targetMs = positionMs.coerceAtLeast(0L)
        val recordInfo =
            synchronized(stateLock) {
                val matchingInItems =
                    audioState.items.any {
                        it.articleId == item.articleId && it.audioUrl == item.audioUrl
                    }
                val matchingStandalone =
                    audioState.standaloneCurrentItem?.articleId == item.articleId &&
                        audioState.standaloneCurrentItem?.audioUrl == item.audioUrl
                if (!matchingInItems && !matchingStandalone) {
                    return@synchronized null
                }
                var clampedResult = targetMs
                var knownDuration = 0L
                updateQueueLocked(TtsQueueMode.Audio) { current ->
                    val existing =
                        current.bookmarks[item.articleId] ?: TtsPlaybackBookmark(articleId = item.articleId)
                    knownDuration = existing.durationMs
                    clampedResult =
                        if (existing.durationMs > 0L) targetMs.coerceIn(0L, existing.durationMs) else targetMs
                    current.copy(
                        bookmarks = current.bookmarks + (item.articleId to existing.copy(positionMs = clampedResult)),
                    )
                }
                lastPersistedAudioPositionMs = clampedResult
                clampedResult to knownDuration
            }
        if (recordInfo != null) {
            val audioUrl = item.audioUrl
            if (!audioUrl.isNullOrBlank()) {
                mediaProgressStore?.record(item.articleId, audioUrl, recordInfo.first, recordInfo.second)
            }
            persistAsync()
            return true
        }
        return false
    }

    fun seekCurrentAudio(positionMs: Long) {
        val seekInfo =
            synchronized(stateLock) {
                if (!_state.value.isAudioMode) return
                val articleId = _state.value.currentArticleId ?: return
                val audioUrl = _state.value.currentItem?.audioUrl
                val durationMs = _state.value.currentAudioDurationMs
                val clampedMs =
                    if (durationMs > 0L) {
                        positionMs.coerceIn(0L, durationMs)
                    } else {
                        positionMs.coerceAtLeast(0L)
                    }
                updateBookmarkLocked(articleId) { bookmark ->
                    bookmark.copy(positionMs = clampedMs)
                }
                lastPersistedAudioPositionMs = clampedMs
                Triple(clampedMs, _state.value.isPlayingOrPreparing(), articleId to (audioUrl to durationMs))
            }
        val (clampedMs, isPlayingOrPreparing, meta) = seekInfo
        val (articleId, urlAndDuration) = meta
        val audioUrl = urlAndDuration.first
        if (!audioUrl.isNullOrBlank()) {
            mediaProgressStore?.record(articleId, audioUrl, clampedMs, urlAndDuration.second)
        }
        if (isPlayingOrPreparing) {
            playbackClient.seekAudio(clampedMs)
        }
        persistAsync()
    }

    fun skipAudioBy(deltaMs: Long) {
        if (!_state.value.isAudioMode) return
        seekCurrentAudio(_state.value.currentAudioPositionMs + deltaMs)
    }

    fun setAudioPlaybackSpeed(speed: Float) {
        val clampedSpeed = speed.coerceIn(MIN_AUDIO_SPEED, MAX_AUDIO_SPEED)
        updateQueue(TtsQueueMode.Audio) { it.copy(audioPlaybackSpeed = clampedSpeed) }
        if (_state.value.isAudioMode) {
            playbackClient.setAudioSpeed(clampedSpeed)
        }
        persistAsync()
    }

    fun setTtsPlaybackSpeed(speed: Float) {
        val clampedSpeed = speed.coerceIn(MIN_AUDIO_SPEED, MAX_AUDIO_SPEED)
        val shouldRestart =
            synchronized(stateLock) {
                updateQueueLocked(TtsQueueMode.Normal) { it.copy(ttsPlaybackSpeed = clampedSpeed) }
                updateQueueLocked(TtsQueueMode.Commute) { it.copy(ttsPlaybackSpeed = clampedSpeed) }
                updateQueueLocked(TtsQueueMode.DailyBrief) { it.copy(ttsPlaybackSpeed = clampedSpeed) }
                val active = _state.value
                !active.isAudioMode && active.isPlayingOrPreparing() && active.currentArticleId != null
            }
        playbackClient.setTtsSpeed(clampedSpeed)
        persistAsync()
        if (shouldRestart) {
            seekCurrent(_state.value.currentSegmentIndex)
        }
    }

    fun seekCurrent(segmentIndex: Int) {
        synchronized(stateLock) {
            val articleId = _state.value.currentArticleId ?: return
            val safeSegmentIndex =
                if (_state.value.currentSegmentCount > 0) {
                    segmentIndex.coerceIn(0, _state.value.currentSegmentCount - 1)
                } else {
                    segmentIndex.coerceAtLeast(0)
                }
            cancelInFlightPlayLocked()
            playbackClient.stop()
            updateBookmarkLocked(articleId) { bookmark ->
                bookmark.copy(segmentIndex = safeSegmentIndex)
            }
            setActiveStateLocked(
                _state.value.copy(
                    playbackState = TtsQueuePlaybackState.Preparing,
                    currentSegmentStartedAtMillis = null,
                    currentSegmentDurationMs = 0,
                )
            )
        }
        persistAsync()
        serviceLauncher.startService()
        launchPlayCurrentArticle()
    }

    fun remove(articleId: String) {
        val (wasCurrent, shouldStop, wasPlayingOrPreparing) =
            synchronized(stateLock) {
                val isCurrent =
                    _state.value.standaloneCurrentItem == null &&
                        _state.value.currentArticleId == articleId
                val activeBefore = _state.value.isPlayingOrPreparing()
                if (isCurrent) {
                    cancelInFlightPlayLocked()
                }
                setActiveStateLocked(TtsQueueReducer.remove(_state.value, articleId).syncSleepTimerTarget())
                val emptyCurrent = _state.value.currentArticleId == null
                if (isCurrent && emptyCurrent) {
                    cancelSleepTimerLocked()
                    setActiveStateLocked(
                        _state.value.copy(
                            playbackState = TtsQueuePlaybackState.Idle,
                            sleepTimer = TtsSleepTimerState(),
                        )
                    )
                }
                Triple(isCurrent, emptyCurrent, activeBefore)
            }
        persistAsync(wasPlaying = wasCurrent && !shouldStop && wasPlayingOrPreparing)
        if (wasCurrent) {
            playbackClient.stop()
            if (shouldStop) {
                serviceLauncher.stopService()
            } else if (wasPlayingOrPreparing) {
                serviceLauncher.startService()
                launchPlayCurrentArticle()
            }
        }
    }

    fun moveUp(articleId: String) {
        synchronized(stateLock) {
            setActiveStateLocked(TtsQueueReducer.moveUp(_state.value, articleId))
        }
        persistAsync()
    }

    fun moveDown(articleId: String) {
        synchronized(stateLock) {
            setActiveStateLocked(TtsQueueReducer.moveDown(_state.value, articleId))
        }
        persistAsync()
    }

    fun stop() {
        synchronized(stateLock) {
            recordCurrentAudioProgressLocked()
            cancelInFlightPlayLocked()
            playbackClient.stop()
            cancelSleepTimerLocked()
            setActiveStateLocked(
                _state.value.copy(
                    playbackState = TtsQueuePlaybackState.Idle,
                    sleepTimer = TtsSleepTimerState(),
                )
            )
        }
        persistAsync(wasPlaying = false)
        serviceLauncher.stopService()
    }

    private fun stopIfSleepTimerMatches(generation: Long) {
        val matched =
            synchronized(stateLock) {
                if (sleepTimerGeneration != generation) {
                    false
                } else {
                    sleepTimerJob = null
                    recordCurrentAudioProgressLocked()
                    cancelInFlightPlayLocked()
                    playbackClient.stop()
                    setActiveStateLocked(
                        _state.value.copy(
                            playbackState = TtsQueuePlaybackState.Idle,
                            sleepTimer = TtsSleepTimerState(),
                        )
                    )
                    true
                }
            }
        if (matched) {
            persistAsync(wasPlaying = false)
            serviceLauncher.stopService()
        }
    }

    fun skipToNext() {
        val items = _state.value.items
        if (items.isEmpty()) return
        val currentIndex = _state.value.currentIndex
        val nextIndex =
            when {
                currentIndex == null -> 0
                currentIndex >= items.lastIndex -> 0
                else -> currentIndex + 1
            }
        playIndex(nextIndex)
    }

    fun skipToNextSegment() {
        if (_state.value.isAudioMode) {
            skipAudioBy(AUDIO_SKIP_DELTA_MS)
            return
        }
        if (!_state.value.hasNextSegment) return
        seekCurrent(_state.value.currentSegmentIndex + 1)
    }

    fun setSleepTimer(option: TtsSleepTimerOption) {
        synchronized(stateLock) {
            val generation = cancelSleepTimerLocked()

            setActiveStateLocked(
                _state.value.copy(
                    sleepTimer =
                        when (option) {
                            TtsSleepTimerOption.Off -> TtsSleepTimerState()
                            TtsSleepTimerOption.CurrentArticleEnd ->
                                TtsSleepTimerState(
                                    option = option,
                                    targetArticleId = _state.value.currentArticleId,
                                )
                            else ->
                                TtsSleepTimerState(
                                    option = option,
                                    endTimeMillis = System.currentTimeMillis() + (option.durationMs ?: 0L),
                                )
                        },
                )
            )
            option.durationMs?.let { durationMs ->
                sleepTimerJob = coroutineScope.launch {
                    delay(durationMs)
                    stopIfSleepTimerMatches(generation)
                }
            }
        }
        persistAsync()
    }

    fun toggleCurrentStarred() {
        val current = _state.value
        val currentItem = current.currentItem
        val articleId = current.currentArticleId ?: return
        if (
            currentItem?.contentType == TtsQueueContentType.DailyBrief ||
                isSyntheticDailyBriefArticleId(articleId)
        ) {
            return
        }
        val targetStarred = !current.currentItemStarred
        setCurrentItemStarred(targetStarred)
        coroutineScope.launch {
            runCatching {
                articleRepository.markAsStarred(articleId = articleId, isStarred = targetStarred)
            }
        }
    }

    fun clear() {
        synchronized(stateLock) {
            cancelInFlightPlayLocked()
            playbackClient.stop()
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            setActiveStateLocked(TtsQueueReducer.clear(_state.value))
        }
        persistAsync(wasPlaying = false)
        serviceLauncher.stopService()
    }

    suspend fun restore() {
        val snapshot = snapshotStore.readSnapshot()
        if (snapshot == null) {
            synchronized(stateLock) { restored = true }
            return
        }
        val restoredNormal = restoreNormalState(snapshot)
        val restoredCommute = restoreCommuteState(snapshot)
        val restoredDailyBrief = restoreDailyBriefState(snapshot)
        val (restoredAudio, shouldSkipAudioAutoPlay) = restoreAudioState(snapshot)
        val shouldAutoPlay =
            synchronized(stateLock) {
                restored = true
                if (TtsQueueMode.Normal !in mutatedModesBeforeRestore) {
                    normalState = restoredNormal
                }
                if (TtsQueueMode.Commute !in mutatedModesBeforeRestore) {
                    commuteState = restoredCommute
                }
                if (TtsQueueMode.DailyBrief !in mutatedModesBeforeRestore) {
                    dailyBriefState = restoredDailyBrief
                }
                if (TtsQueueMode.Audio !in mutatedModesBeforeRestore) {
                    audioState = restoredAudio
                    _audioState.value = audioState
                }
                if (activeModeMutatedBeforeRestore || playGeneration > 0L) {
                    false
                } else {
                    val active = stateFor(snapshot.mode).copy(playbackState = TtsQueuePlaybackState.Idle)
                    _state.value = active
                    snapshot.wasPlaying &&
                        active.currentArticleId != null &&
                        !(snapshot.mode == TtsQueueMode.Audio && shouldSkipAudioAutoPlay)
                }
            }
        persistAsync(wasPlaying = shouldAutoPlay)

        if (shouldAutoPlay) {
            serviceLauncher.startService()
            launchPlayCurrentArticle()
        }
    }

    suspend fun handlePlaybackEvent(event: TtsPlaybackEvent) {
        var shouldPersist = true
        when (event) {
            TtsPlaybackEvent.Completed -> onPlaybackCompleted()
            is TtsPlaybackEvent.Progress ->
                shouldPersist =
                    synchronized(stateLock) {
                        val current = _state.value
                        if (current.isAudioMode || !current.isPlayingOrPreparing()) {
                            return@synchronized false
                        }
                        val articleId = current.currentArticleId ?: return@synchronized false
                        val segmentIndex = (event.current - 1).coerceAtLeast(0)
                        updateBookmarkLocked(articleId) { bookmark ->
                            bookmark.copy(segmentIndex = segmentIndex)
                        }
                        val segmentDurationMs =
                            charsToMs(_state.value.currentSegmentCharCounts.getOrElse(segmentIndex) { 0 })
                        setActiveStateLocked(
                            _state.value.copy(
                                currentSegmentStartedAtMillis = System.currentTimeMillis(),
                                currentSegmentDurationMs = segmentDurationMs,
                            )
                        )
                        true
                    }
            is TtsPlaybackEvent.AudioProgress -> {
                shouldPersist =
                    synchronized(stateLock) {
                        val current = _state.value
                        val articleId = current.currentArticleId
                        if (articleId == null || !current.isAudioMode) {
                            return@synchronized false
                        }
                        if (!current.isPlayingOrPreparing()) {
                            return@synchronized false
                        }
                        val previousBookmark = current.bookmarks[articleId]
                        val nextDurationMs =
                            if (event.durationMs > 0L) {
                                event.durationMs
                            } else {
                                previousBookmark?.durationMs ?: 0L
                            }
                        val nextPositionMs =
                            if (nextDurationMs > 0L) {
                                event.positionMs.coerceIn(0L, nextDurationMs)
                            } else {
                                event.positionMs.coerceAtLeast(0L)
                            }
                        val nextPlaybackState =
                            when {
                                event.isPlaying && current.playbackState == TtsQueuePlaybackState.Preparing ->
                                    TtsQueuePlaybackState.Reading
                                else -> current.playbackState
                            }
                        val playbackStateChanged = nextPlaybackState != current.playbackState
                        val updatedBookmark =
                            (previousBookmark ?: TtsPlaybackBookmark(articleId = articleId)).copy(
                                positionMs = nextPositionMs,
                                durationMs = nextDurationMs,
                            )
                        setActiveStateLocked(
                            current.copy(
                                playbackState = nextPlaybackState,
                                bookmarks = current.bookmarks + (articleId to updatedBookmark),
                            )
                        )
                        val persist =
                            playbackStateChanged ||
                                abs(nextPositionMs - lastPersistedAudioPositionMs) >= AUDIO_PERSIST_INTERVAL_MS
                        if (persist) {
                            lastPersistedAudioPositionMs = nextPositionMs
                            val audioUrl = current.currentItem?.audioUrl
                            if (!audioUrl.isNullOrBlank()) {
                                mediaProgressStore?.record(
                                    articleId = articleId,
                                    mediaUrl = audioUrl,
                                    positionMs = nextPositionMs,
                                    durationMs = nextDurationMs,
                                )
                            }
                        }
                        persist
                    }
            }
            TtsPlaybackEvent.Failed ->
                shouldPersist =
                    synchronized(stateLock) {
                        if (!_state.value.isPlayingOrPreparing()) {
                            return@synchronized false
                        }
                        setActiveStateLocked(
                            _state.value.copy(
                                playbackState = TtsQueuePlaybackState.Error,
                                currentSegmentStartedAtMillis = null,
                                currentSegmentDurationMs = 0,
                            )
                        )
                        true
                    }
        }
        if (shouldPersist) {
            persistAsync()
        }
    }

    private suspend fun restoreNormalState(snapshot: TtsQueueSnapshot): TtsQueueState {
        val playableArticles =
            if (snapshot.normalItems.isNotEmpty()) {
                snapshot.normalItems.mapNotNull { articleRepository.get(it) }
            } else {
                snapshot.articleIds.mapNotNull { articleRepository.getById(it) }
            }
        val items = playableArticles.map(TtsQueuePlayableArticle::item)
        val currentArticleId =
            (snapshot.normalCurrentArticleId ?: snapshot.currentArticleId)
                ?.takeIf { currentId -> items.any { it.articleId == currentId } }
                ?: items.firstOrNull()?.articleId
        val legacyBookmark =
            snapshot.currentArticleId?.let { articleId ->
                if (snapshot.bookmarks.none { it.articleId == articleId }) {
                    TtsPlaybackBookmark(
                        articleId = articleId,
                        segmentIndex = snapshot.currentSegmentIndex ?: 0,
                        segmentCharCounts = List(snapshot.currentSegmentCount ?: 0) { 1 },
                    )
                } else {
                    null
                }
            }
        val bookmarks =
            (snapshot.normalBookmarks.ifEmpty { snapshot.bookmarks } + listOfNotNull(legacyBookmark))
                .filter { items.any { item -> item.articleId == it.articleId } }
                .associateBy(TtsPlaybackBookmark::articleId)
        return TtsQueueState(
            items = items,
            currentArticleId = currentArticleId,
            bookmarks = bookmarks,
            mode = TtsQueueMode.Normal,
            ttsPlaybackSpeed = snapshot.ttsPlaybackSpeed.coerceIn(MIN_AUDIO_SPEED, MAX_AUDIO_SPEED),
        )
    }

    private suspend fun restoreCommuteState(snapshot: TtsQueueSnapshot): TtsQueueState {
        val playableArticles = snapshot.commuteItems.mapNotNull { articleRepository.get(it) }
        val items = playableArticles.map(TtsQueuePlayableArticle::item)
        val currentArticleId =
            snapshot.commuteCurrentArticleId?.takeIf { currentId -> items.any { it.articleId == currentId } }
                ?: items.firstOrNull()?.articleId
        val bookmarks =
            snapshot.commuteBookmarks
                .filter { items.any { item -> item.articleId == it.articleId } }
                .associateBy(TtsPlaybackBookmark::articleId)
        return TtsQueueState(
            items = items,
            currentArticleId = currentArticleId,
            bookmarks = bookmarks,
            mode = TtsQueueMode.Commute,
            commuteMeta = snapshot.commuteMeta,
            ttsPlaybackSpeed = snapshot.ttsPlaybackSpeed.coerceIn(MIN_AUDIO_SPEED, MAX_AUDIO_SPEED),
        )
    }

    private suspend fun restoreDailyBriefState(snapshot: TtsQueueSnapshot): TtsQueueState {
        val playableArticles = snapshot.dailyBriefItems.mapNotNull { articleRepository.get(it) }
        val items = playableArticles.map(TtsQueuePlayableArticle::item)
        val currentArticleId =
            snapshot.dailyBriefCurrentArticleId
                ?.takeIf { currentId -> items.any { it.articleId == currentId } }
                ?: items.firstOrNull()?.articleId
        val bookmarks =
            snapshot.dailyBriefBookmarks
                .filter { items.any { item -> item.articleId == it.articleId } }
                .associateBy(TtsPlaybackBookmark::articleId)
        return TtsQueueState(
            items = items,
            currentArticleId = currentArticleId,
            bookmarks = bookmarks,
            mode = TtsQueueMode.DailyBrief,
            ttsPlaybackSpeed = snapshot.ttsPlaybackSpeed.coerceIn(MIN_AUDIO_SPEED, MAX_AUDIO_SPEED),
        )
    }

    private suspend fun restoreAudioState(snapshot: TtsQueueSnapshot): Pair<TtsQueueState, Boolean> {
        val playableArticles = snapshot.audioItems.mapNotNull { articleRepository.get(it) }
        val items = playableArticles.map(TtsQueuePlayableArticle::item)
        val restoredStandalone =
            snapshot.audioStandaloneCurrentItem?.let { articleRepository.get(it)?.item }
        val requestedId = snapshot.audioCurrentArticleId
        val matchesItem = requestedId != null && items.any { it.articleId == requestedId }
        val matchesStandalone =
            restoredStandalone != null &&
                (requestedId == null || restoredStandalone.articleId == requestedId)
        val skipAutoPlay =
            (snapshot.audioStandaloneCurrentItem != null && restoredStandalone == null) ||
                (requestedId != null && !matchesItem && !matchesStandalone)
        val currentArticleId =
            when {
                matchesStandalone -> restoredStandalone?.articleId
                matchesItem -> requestedId
                else -> items.firstOrNull()?.articleId
            }
        val activeStandalone = if (matchesStandalone) restoredStandalone else null
        val bookmarks =
            snapshot.audioBookmarks
                .filter { bookmark ->
                    items.any { item -> item.articleId == bookmark.articleId } ||
                        activeStandalone?.articleId == bookmark.articleId
                }
                .associateBy(TtsPlaybackBookmark::articleId)
        val state =
            TtsQueueState(
                items = items,
                currentArticleId = currentArticleId,
                standaloneCurrentItem = activeStandalone,
                bookmarks = bookmarks,
                mode = TtsQueueMode.Audio,
                audioPlaybackSpeed = snapshot.audioPlaybackSpeed.coerceIn(MIN_AUDIO_SPEED, MAX_AUDIO_SPEED),
            )
        return state to skipAutoPlay
    }

    private suspend fun onPlaybackCompleted() {
        val completedItem =
            synchronized(stateLock) {
                if (!_state.value.isPlayingOrPreparing()) {
                    return
                }
                _state.value.currentItem
            }
        val completedArticleId = completedItem?.articleId
        if (completedArticleId != null) {
            if (completedItem.contentType == TtsQueueContentType.EmbeddedAudio) {
                completedItem.audioUrl?.takeIf(String::isNotBlank)?.let { audioUrl ->
                    mediaProgressStore?.clear(completedArticleId, audioUrl)
                }
            }
            synchronized(stateLock) {
                resetBookmarkToBeginningLocked(completedArticleId)
            }
            scheduleAutoMarkAsReadOnCompletion(
                completedItem = completedItem,
                completedArticleId = completedArticleId,
            )
            _completedArticleIds.tryEmit(completedArticleId)
        }

        if (completedArticleId != null && shouldStopAfterCurrentArticle(completedArticleId)) {
            stop()
            return
        }

        playbackClient.stop()

        val shouldStopAfterStandalone =
            synchronized(stateLock) {
                if (_state.value.standaloneCurrentItem != null) {
                    cancelSleepTimerLocked()
                    setActiveStateLocked(
                        _state.value.copy(
                            playbackState = TtsQueuePlaybackState.Idle,
                            sleepTimer = TtsSleepTimerState(),
                            currentSegmentStartedAtMillis = null,
                            currentSegmentDurationMs = 0,
                        )
                    )
                    true
                } else {
                    false
                }
            }
        if (shouldStopAfterStandalone) {
            persistAsync(wasPlaying = false)
            serviceLauncher.stopService()
            return
        }

        val hasNext =
            synchronized(stateLock) {
                val advanced =
                    TtsQueueReducer.advance(_state.value).copy(
                        playbackState = TtsQueuePlaybackState.Preparing,
                    ).syncSleepTimerTarget()
                setActiveStateLocked(advanced)
                if (advanced.currentArticleId == null) {
                    cancelSleepTimerLocked()
                    setActiveStateLocked(
                        advanced.copy(
                            playbackState = TtsQueuePlaybackState.Idle,
                            sleepTimer = TtsSleepTimerState(),
                        )
                    )
                    false
                } else {
                    true
                }
            }
        if (!hasNext) {
            persistAsync(wasPlaying = false)
            serviceLauncher.stopService()
            return
        }

        persistAsync()
        serviceLauncher.startService()
        launchPlayCurrentArticle()
    }

    private fun shouldAutoMarkAsReadOnCompletion(completedItem: TtsQueueItem?): Boolean {
        if (completedItem?.contentType == TtsQueueContentType.DailyBrief) return false
        return when (_state.value.mode) {
            TtsQueueMode.Commute -> markReadOnCommuteComplete()
            TtsQueueMode.Normal -> completedItem?.contentType == TtsQueueContentType.FullArticle
            TtsQueueMode.DailyBrief,
            TtsQueueMode.Audio -> false
        }
    }

    private fun launchPlayCurrentArticle() {
        val (expectedGeneration, expectedMode, expectedItem) =
            synchronized(stateLock) {
                val item = _state.value.currentItem ?: return
                playJob?.cancel()
                playGeneration += 1L
                Triple(playGeneration, _state.value.mode, item)
            }
        playJob =
            coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                playCurrentArticle(
                    expectedGeneration = expectedGeneration,
                    expectedMode = expectedMode,
                    currentItem = expectedItem,
                )
            }
    }

    private fun cancelInFlightPlayLocked() {
        playGeneration += 1L
        playJob?.cancel()
        playJob = null
    }

    private suspend fun playCurrentArticle(
        expectedGeneration: Long,
        expectedMode: TtsQueueMode,
        currentItem: TtsQueueItem,
    ) {
        val playableArticle = articleRepository.get(currentItem)
        val isStale =
            synchronized(stateLock) {
                playGeneration != expectedGeneration ||
                    _state.value.mode != expectedMode ||
                    _state.value.currentArticleId != currentItem.articleId ||
                    _state.value.currentItem?.audioUrl != currentItem.audioUrl
            }
        if (isStale) return

        if (playableArticle == null) {
            synchronized(stateLock) {
                if (_state.value.standaloneCurrentItem != null) {
                    setActiveStateLocked(
                        _state.value.copy(
                            currentArticleId = null,
                            standaloneCurrentItem = null,
                            playbackState = TtsQueuePlaybackState.Error,
                            currentSegmentStartedAtMillis = null,
                            currentSegmentDurationMs = 0,
                        ).syncSleepTimerTarget()
                    )
                } else {
                    setActiveStateLocked(
                        TtsQueueReducer.remove(_state.value, currentItem.articleId).copy(
                            playbackState = TtsQueuePlaybackState.Error,
                            currentSegmentStartedAtMillis = null,
                            currentSegmentDurationMs = 0,
                        ).syncSleepTimerTarget()
                    )
                }
            }
            persistAsync()
            return
        }

        val currentArticleId = playableArticle.item.articleId

        if (playableArticle.item.contentType == TtsQueueContentType.EmbeddedAudio) {
            val (startPositionMs, speed) =
                synchronized(stateLock) {
                    val existingBookmark = _state.value.bookmarks[currentArticleId]
                    val audioUrl = playableArticle.item.audioUrl
                    val savedEntry =
                        if (!audioUrl.isNullOrBlank()) {
                            mediaProgressStore?.getEntry(currentArticleId, audioUrl)
                        } else {
                            null
                        }
                    val startMs =
                        if (existingBookmark != null) {
                            existingBookmark.positionMs.coerceAtLeast(0L)
                        } else {
                            savedEntry?.positionMs?.coerceAtLeast(0L) ?: 0L
                        }
                    val durationMs =
                        existingBookmark?.durationMs?.takeIf { it > 0L }
                            ?: savedEntry?.durationMs?.coerceAtLeast(0L)
                            ?: 0L
                    updateItemMetadataLocked(playableArticle.item)
                    updateBookmarkLocked(currentArticleId) {
                        TtsPlaybackBookmark(
                            articleId = currentArticleId,
                            positionMs = startMs,
                            durationMs = durationMs,
                        )
                    }
                    setActiveStateLocked(
                        _state.value.copy(
                            currentArticleId = currentArticleId,
                            playbackState = TtsQueuePlaybackState.Preparing,
                            currentSegmentStartedAtMillis = null,
                            currentSegmentDurationMs = 0,
                        )
                    )
                    startMs to audioState.audioPlaybackSpeed
                }
            playbackClient.playAudio(
                article = playableArticle,
                startPositionMs = startPositionMs,
                speed = speed,
            )
            persistAsync(wasPlaying = true)
            return
        }

        val safeSegmentIndex =
            synchronized(stateLock) {
                val existingBookmark = _state.value.bookmarks[currentArticleId]
                val segmentCharCounts =
                    when {
                        playableArticle.segmentCharCounts.isNotEmpty() -> playableArticle.segmentCharCounts
                        existingBookmark?.segmentCharCounts?.isNotEmpty() == true ->
                            existingBookmark.segmentCharCounts
                        else -> listOf(1)
                    }
                val safeIndex =
                    existingBookmark?.segmentIndex?.coerceIn(
                        minimumValue = 0,
                        maximumValue = segmentCharCounts.lastIndex.coerceAtLeast(0),
                    ) ?: 0
                updateItemMetadataLocked(playableArticle.item)
                updateBookmarkLocked(currentArticleId) {
                    TtsPlaybackBookmark(
                        articleId = currentArticleId,
                        segmentIndex = safeIndex,
                        segmentCharCounts = segmentCharCounts,
                    )
                }
                safeIndex
            }

        val ttsSpeed = synchronized(stateLock) { stateFor(expectedMode).ttsPlaybackSpeed }
        playbackClient.play(
            article = playableArticle,
            startSegmentIndex = safeSegmentIndex,
            speed = ttsSpeed,
        )
        synchronized(stateLock) {
            if (playGeneration == expectedGeneration && _state.value.mode == expectedMode) {
                setActiveStateLocked(
                    _state.value.copy(
                        currentArticleId = currentArticleId,
                        playbackState = TtsQueuePlaybackState.Reading,
                        currentSegmentStartedAtMillis = null,
                        currentSegmentDurationMs = 0,
                    )
                )
            }
        }
        persistAsync()
    }

    private fun playIndex(index: Int) {
        synchronized(stateLock) {
            val targetItem = _state.value.items.getOrNull(index) ?: return
            recordCurrentAudioProgressLocked()
            val standaloneUrlChanged =
                _state.value.standaloneCurrentItem?.articleId == targetItem.articleId &&
                    _state.value.standaloneCurrentItem?.audioUrl != targetItem.audioUrl
            cancelInFlightPlayLocked()
            playbackClient.stop()
            val nextBookmarks =
                if (standaloneUrlChanged) {
                    _state.value.bookmarks - targetItem.articleId
                } else {
                    _state.value.bookmarks
                }
            setActiveStateLocked(
                _state.value.copy(
                    currentArticleId = targetItem.articleId,
                    standaloneCurrentItem = null,
                    bookmarks = nextBookmarks,
                    playbackState = TtsQueuePlaybackState.Preparing,
                    currentSegmentStartedAtMillis = null,
                    currentSegmentDurationMs = 0,
                ).syncSleepTimerTarget()
            )
        }
        persistAsync()
        serviceLauncher.startService()
        launchPlayCurrentArticle()
    }

    private fun startCurrentPlayback() {
        synchronized(stateLock) {
            setActiveStateLocked(
                _state.value.copy(
                    playbackState = TtsQueuePlaybackState.Preparing,
                    currentSegmentStartedAtMillis = null,
                    currentSegmentDurationMs = 0,
                )
            )
        }
        persistAsync()
        serviceLauncher.startService()
        launchPlayCurrentArticle()
    }

    private fun resetBookmarkToBeginningLocked(articleId: String) {
        updateBookmarkLocked(articleId) { bookmark ->
            bookmark.copy(segmentIndex = 0, positionMs = 0L)
        }
    }

    private fun scheduleAutoMarkAsReadOnCompletion(
        completedItem: TtsQueueItem?,
        completedArticleId: String,
    ) {
        if (!shouldAutoMarkAsReadOnCompletion(completedItem)) return
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (articleRepository.isUnread(completedArticleId)) {
                articleRepository.markAsRead(completedArticleId)
            }
        }
    }

    private fun clearSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (!_state.value.sleepTimer.enabled) return
        setActiveState(_state.value.copy(sleepTimer = TtsSleepTimerState()))
        persistAsync(wasPlaying = false)
    }

    private fun shouldStopAfterCurrentArticle(articleId: String): Boolean {
        val sleepTimer = _state.value.sleepTimer
        return sleepTimer.option == TtsSleepTimerOption.CurrentArticleEnd &&
            sleepTimer.targetArticleId == articleId
    }

    private fun TtsQueueState.syncSleepTimerTarget(): TtsQueueState {
        if (sleepTimer.option != TtsSleepTimerOption.CurrentArticleEnd) return this
        return copy(sleepTimer = sleepTimer.copy(targetArticleId = currentArticleId))
    }

    private fun currentArticleId(): String? = _state.value.currentArticleId

    private fun updateBookmarkLocked(
        articleId: String,
        transform: (TtsPlaybackBookmark) -> TtsPlaybackBookmark,
    ) {
        val current = _state.value.bookmarks[articleId] ?: TtsPlaybackBookmark(articleId = articleId)
        setActiveStateLocked(
            _state.value.copy(
                bookmarks = _state.value.bookmarks + (articleId to transform(current)),
            )
        )
    }

    private fun updateItemMetadataLocked(updatedItem: TtsQueueItem) {
        val current = _state.value
        val updatedStandalone =
            if (current.standaloneCurrentItem?.articleId == updatedItem.articleId &&
                current.standaloneCurrentItem.audioUrl == updatedItem.audioUrl &&
                current.standaloneCurrentItem != updatedItem
            ) {
                updatedItem
            } else {
                current.standaloneCurrentItem
            }
        var itemsChanged = false
        val updatedItems =
            current.items.map { existing ->
                if (existing.articleId == updatedItem.articleId &&
                    existing.audioUrl == updatedItem.audioUrl &&
                    existing != updatedItem
                ) {
                    itemsChanged = true
                    updatedItem
                } else {
                    existing
                }
            }
        if (itemsChanged || updatedStandalone != current.standaloneCurrentItem) {
            setActiveStateLocked(
                current.copy(
                    items = if (itemsChanged) updatedItems else current.items,
                    standaloneCurrentItem = updatedStandalone,
                )
            )
        }
    }

    private fun observeCurrentItemStarred() {
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            _state
                .map { it.mode to it.currentArticleId }
                .distinctUntilChanged()
                .collectLatest { (_, articleId) ->
                    if (articleId == null) {
                        setCurrentItemStarred(false)
                    } else {
                        articleRepository.observeIsStarred(articleId).collectLatest { isStarred ->
                            setCurrentItemStarred(isStarred)
                        }
                    }
                }
        }
    }

    private fun setCurrentItemStarred(isStarred: Boolean) {
        synchronized(stateLock) {
            if (_state.value.currentItemStarred == isStarred) return
            setActiveStateLocked(_state.value.copy(currentItemStarred = isStarred))
        }
    }

    private fun updateQueue(
        mode: TtsQueueMode,
        transform: (TtsQueueState) -> TtsQueueState,
    ) {
        synchronized(stateLock) {
            updateQueueLocked(mode, transform)
        }
    }

    private fun cancelSleepTimerLocked(): Long {
        sleepTimerGeneration += 1L
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        return sleepTimerGeneration
    }

    private fun recordCurrentAudioProgressLocked() {
        val current = _state.value
        val articleId = current.currentArticleId ?: return
        val audioUrl = current.currentItem?.audioUrl
        if (current.isAudioMode && !audioUrl.isNullOrBlank()) {
            mediaProgressStore?.record(
                articleId = articleId,
                mediaUrl = audioUrl,
                positionMs = current.currentAudioPositionMs,
                durationMs = current.currentAudioDurationMs,
            )
        }
    }

    private fun updateQueueLocked(
        mode: TtsQueueMode,
        transform: (TtsQueueState) -> TtsQueueState,
    ) {
        if (!restored) {
            mutatedModesBeforeRestore += mode
            if (_state.value.mode == mode) {
                activeModeMutatedBeforeRestore = true
            }
        }
        val updated = transform(stateFor(mode)).copy(mode = mode)
        when (mode) {
            TtsQueueMode.Normal -> normalState = updated
            TtsQueueMode.Commute -> commuteState = updated
            TtsQueueMode.DailyBrief -> dailyBriefState = updated
            TtsQueueMode.Audio -> {
                audioState = updated
                _audioState.value = updated
            }
        }
        if (_state.value.mode == mode) {
            _state.value = updated
        }
    }

    private fun setActiveState(state: TtsQueueState) {
        synchronized(stateLock) {
            setActiveStateLocked(state)
        }
    }

    private fun setActiveStateLocked(state: TtsQueueState) {
        val normalized = state.copy(mode = _state.value.mode)
        if (!restored) {
            mutatedModesBeforeRestore += normalized.mode
            activeModeMutatedBeforeRestore = true
        }
        _state.value = normalized
        when (normalized.mode) {
            TtsQueueMode.Normal -> normalState = normalized
            TtsQueueMode.Commute -> commuteState = normalized
            TtsQueueMode.DailyBrief -> dailyBriefState = normalized
            TtsQueueMode.Audio -> {
                audioState = normalized
                _audioState.value = normalized
            }
        }
    }

    private fun stateFor(mode: TtsQueueMode): TtsQueueState =
        when (mode) {
            TtsQueueMode.Normal -> normalState
            TtsQueueMode.Commute -> commuteState
            TtsQueueMode.DailyBrief -> dailyBriefState
            TtsQueueMode.Audio -> audioState
        }

    private fun TtsQueueState.isPlayingOrPreparing(): Boolean =
        playbackState == TtsQueuePlaybackState.Reading ||
            playbackState == TtsQueuePlaybackState.Preparing

    private fun persistAsync(
        wasPlaying: Boolean = _state.value.playbackState == TtsQueuePlaybackState.Reading,
    ) {
        val snapshot =
            synchronized(stateLock) {
                TtsQueueSnapshot(
                    articleIds = normalState.items.map(TtsQueueItem::articleId),
                    currentArticleId = normalState.currentArticleId,
                    wasPlaying = wasPlaying,
                    currentSegmentIndex = normalState.currentSegmentIndex,
                    currentSegmentCount = normalState.currentSegmentCount,
                    bookmarks = normalState.bookmarks.values.toList(),
                    mode = _state.value.mode,
                    normalItems = normalState.items,
                    normalCurrentArticleId = normalState.currentArticleId,
                    normalBookmarks = normalState.bookmarks.values.toList(),
                    commuteItems = commuteState.items,
                    commuteCurrentArticleId = commuteState.currentArticleId,
                    commuteBookmarks = commuteState.bookmarks.values.toList(),
                    commuteMeta = commuteState.commuteMeta,
                    dailyBriefItems = dailyBriefState.items,
                    dailyBriefCurrentArticleId = dailyBriefState.currentArticleId,
                    dailyBriefBookmarks = dailyBriefState.bookmarks.values.toList(),
                    audioItems = audioState.items,
                    audioCurrentArticleId = audioState.currentArticleId,
                    audioStandaloneCurrentItem = audioState.standaloneCurrentItem,
                    audioBookmarks = audioState.bookmarks.values.toList(),
                    audioPlaybackSpeed = audioState.audioPlaybackSpeed,
                    ttsPlaybackSpeed = normalState.ttsPlaybackSpeed,
                )
            }
        synchronized(persistLock) {
            pendingPersistSnapshot = snapshot
        }
        coroutineScope.launch {
            persistMutex.withLock {
                while (true) {
                    val toWrite =
                        synchronized(persistLock) {
                            val next = pendingPersistSnapshot
                            pendingPersistSnapshot = null
                            next
                        } ?: break
                    snapshotStore.writeSnapshot(toWrite)
                }
            }
        }
    }

    companion object {
        const val AUDIO_SKIP_DELTA_MS = 15_000L
        const val MIN_AUDIO_SPEED = 0.5f
        const val MAX_AUDIO_SPEED = 3.0f
        const val AUDIO_PERSIST_INTERVAL_MS = 5_000L
        val AUDIO_SPEED_PRESETS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    }
}
