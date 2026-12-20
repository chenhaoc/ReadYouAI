package me.ash.reader.infrastructure.android

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.ash.reader.BuildConfig
import me.ash.reader.infrastructure.android.ttsqueue.TtsPlaybackEvent
import me.ash.reader.infrastructure.di.ApplicationScope

@Singleton
class EmbeddedAudioPlayer
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val coroutineScope: CoroutineScope,
) {
    private val _events = MutableSharedFlow<TtsPlaybackEvent>(extraBufferCapacity = 32)
    val events: Flow<TtsPlaybackEvent> = _events.asSharedFlow()

    private val audioAttributes: AudioAttributes by lazy(LazyThreadSafetyMode.NONE) {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private var mediaPlayer: MediaPlayer? = null
    private var activeUrl: String? = null
    private var activeSessionId: Long = 0L
    private var isPrepared: Boolean = false
    private var isPausedByUser: Boolean = false
    private var pendingSeekMs: Long = 0L
    private var desiredSpeed: Float = 1.0f
    private var progressJob: Job? = null

    fun play(
        url: String,
        referer: String? = null,
        startPositionMs: Long = 0L,
        speed: Float = 1.0f,
    ) {
        coroutineScope.launch(Dispatchers.Main.immediate) {
            desiredSpeed = speed.coerceIn(0.5f, 3.0f)
            val safeStartMs = startPositionMs.coerceAtLeast(0L)

            val existing = mediaPlayer
            if (existing != null && activeUrl == url && isPrepared && isPausedByUser) {
                isPausedByUser = false
                val currentPos = runCatching { existing.currentPosition.toLong() }.getOrDefault(0L)
                if (kotlin.math.abs(currentPos - safeStartMs) > WARM_RESUME_SEEK_TOLERANCE_MS) {
                    val duration = safeDuration(existing)
                    val target = if (duration > 0L) safeStartMs.coerceIn(0L, duration) else safeStartMs
                    runCatching { existing.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
                }
                val started = runCatching { existing.start() }.isSuccess
                if (started) {
                    applySpeedIfPlaying(existing)
                    emitProgress(existing, isPlaying = true)
                    startProgressPolling(activeSessionId)
                    return@launch
                }
            }

            releasePlayer()
            val sessionId = activeSessionId
            activeUrl = url
            pendingSeekMs = safeStartMs
            isPausedByUser = false

            val player = MediaPlayer()
            mediaPlayer = player

            try {
                player.setAudioAttributes(audioAttributes)
                val headers = buildMap {
                    put("User-Agent", BuildConfig.USER_AGENT_STRING)
                    referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
                }
                player.setDataSource(context, Uri.parse(url), headers)
                player.setOnPreparedListener { preparedPlayer ->
                    if (sessionId != activeSessionId || mediaPlayer !== preparedPlayer) return@setOnPreparedListener
                    isPrepared = true
                    if (isPausedByUser) {
                        emitProgress(preparedPlayer, isPlaying = false)
                        return@setOnPreparedListener
                    }
                    val duration = safeDuration(preparedPlayer)
                    val targetSeekMs =
                        if (duration > 0L) pendingSeekMs.coerceIn(0L, duration) else pendingSeekMs
                    if (targetSeekMs > 0L) {
                        runCatching { preparedPlayer.seekTo(targetSeekMs, MediaPlayer.SEEK_CLOSEST) }
                    }
                    pendingSeekMs = 0L
                    runCatching {
                        preparedPlayer.start()
                        applySpeedIfPlaying(preparedPlayer)
                    }.onSuccess {
                        emitProgress(preparedPlayer, isPlaying = true)
                        startProgressPolling(sessionId)
                    }.onFailure { error ->
                        Log.e(TAG, "Failed to start MediaPlayer", error)
                        releasePlayer()
                        _events.tryEmit(TtsPlaybackEvent.Failed)
                    }
                }
                player.setOnCompletionListener { completedPlayer ->
                    if (sessionId != activeSessionId || mediaPlayer !== completedPlayer) return@setOnCompletionListener
                    releasePlayer()
                    _events.tryEmit(TtsPlaybackEvent.Completed)
                }
                player.setOnErrorListener { errorPlayer, what, extra ->
                    if (sessionId != activeSessionId || mediaPlayer !== errorPlayer) return@setOnErrorListener true
                    Log.e(TAG, "MediaPlayer error what=$what extra=$extra url=$url")
                    releasePlayer()
                    _events.tryEmit(TtsPlaybackEvent.Failed)
                    true
                }
                player.prepareAsync()
            } catch (error: Exception) {
                Log.e(TAG, "Failed to prepare MediaPlayer for $url", error)
                if (sessionId == activeSessionId) {
                    releasePlayer()
                    _events.tryEmit(TtsPlaybackEvent.Failed)
                }
            }
        }
    }

    fun pause() {
        coroutineScope.launch(Dispatchers.Main.immediate) {
            stopProgressPolling()
            val player = mediaPlayer ?: return@launch
            if (isPrepared) {
                val isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
                if (isPlaying) {
                    runCatching { player.pause() }
                }
                isPausedByUser = true
                emitProgress(player, isPlaying = false)
            } else {
                releasePlayer()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        coroutineScope.launch(Dispatchers.Main.immediate) {
            val safeMs = positionMs.coerceAtLeast(0L)
            val player = mediaPlayer
            if (player != null && isPrepared) {
                val duration = safeDuration(player)
                val target = if (duration > 0L) safeMs.coerceIn(0L, duration) else safeMs
                runCatching { player.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
                val isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
                _events.tryEmit(
                    TtsPlaybackEvent.AudioProgress(
                        positionMs = target,
                        durationMs = duration,
                        isPlaying = isPlaying,
                    )
                )
            } else {
                pendingSeekMs = safeMs
            }
        }
    }

    fun setSpeed(speed: Float) {
        coroutineScope.launch(Dispatchers.Main.immediate) {
            desiredSpeed = speed.coerceIn(0.5f, 3.0f)
            val player = mediaPlayer ?: return@launch
            applySpeedIfPlaying(player)
        }
    }

    fun stop() {
        coroutineScope.launch(Dispatchers.Main.immediate) {
            releasePlayer()
        }
    }

    private fun applySpeedIfPlaying(player: MediaPlayer) {
        if (!isPrepared) return
        val isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
        if (!isPlaying) return
        runCatching {
            player.playbackParams = player.playbackParams.setSpeed(desiredSpeed)
        }.onFailure { error ->
            Log.w(TAG, "Failed to apply playback speed $desiredSpeed", error)
        }
    }

    private fun startProgressPolling(sessionId: Long) {
        stopProgressPolling()
        progressJob = coroutineScope.launch(Dispatchers.Main.immediate) {
            while (isActive && sessionId == activeSessionId) {
                val player = mediaPlayer ?: break
                if (!isPrepared) break
                val isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
                emitProgress(player, isPlaying = isPlaying)
                if (!isPlaying) break
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopProgressPolling() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun emitProgress(player: MediaPlayer, isPlaying: Boolean) {
        val positionMs = runCatching { player.currentPosition.toLong() }.getOrDefault(0L).coerceAtLeast(0L)
        val durationMs = safeDuration(player)
        _events.tryEmit(
            TtsPlaybackEvent.AudioProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                isPlaying = isPlaying,
            )
        )
    }

    private fun safeDuration(player: MediaPlayer): Long =
        runCatching { player.duration.toLong() }.getOrDefault(0L).coerceAtLeast(0L)

    private fun releasePlayer() {
        activeSessionId += 1L
        stopProgressPolling()
        val player = mediaPlayer
        mediaPlayer = null
        activeUrl = null
        isPrepared = false
        isPausedByUser = false
        pendingSeekMs = 0L
        if (player != null) {
            runCatching {
                player.setOnPreparedListener(null)
                player.setOnCompletionListener(null)
                player.setOnErrorListener(null)
                player.reset()
                player.release()
            }
        }
    }

    private companion object {
        const val TAG = "EmbeddedAudioPlayer"
        const val PROGRESS_POLL_INTERVAL_MS = 250L
        const val WARM_RESUME_SEEK_TOLERANCE_MS = 1_000L
    }
}
