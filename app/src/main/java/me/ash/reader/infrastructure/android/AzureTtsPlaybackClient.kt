package me.ash.reader.infrastructure.android

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.infrastructure.android.ttsqueue.TtsPlaybackEvent
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueuePlayableArticle
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.di.MainDispatcher
import me.ash.reader.infrastructure.preference.AiConfigPreset
import me.ash.reader.infrastructure.preference.AzureTtsConfig
import me.ash.reader.infrastructure.preference.OnlineTtsProvider
import me.ash.reader.ui.ext.showToast
import timber.log.Timber
import kotlin.coroutines.resume

@Singleton
class AzureTtsPlaybackClient
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val azureTtsService: AzureTtsService,
    private val articleVoiceStore: AzureTtsArticleVoiceStore,
    @ApplicationScope private val coroutineScope: CoroutineScope,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    @MainDispatcher private val mainDispatcher: CoroutineDispatcher,
) {
    private val audioAttributes: AudioAttributes by lazy(LazyThreadSafetyMode.NONE) {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private val eventChannel =
        Channel<TtsPlaybackEvent>(
            capacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val events: Flow<TtsPlaybackEvent> = eventChannel.receiveAsFlow()

    private val generationCounter = AtomicLong(0L)
    @Volatile private var currentSpeed: Float = 1.0f
    private var playbackJob: Job? = null
    private val playerLock = Any()
    private var activeMediaPlayer: MediaPlayer? = null

    private val previewGenerationCounter = AtomicLong(0L)
    private var previewJob: Job? = null
    private val previewLock = Any()
    private var previewMediaPlayer: MediaPlayer? = null

    private val fallbackNoticeLock = Any()
    private var lastFallbackArticleId: String? = null
    private var lastFallbackNoticeAtMs: Long = 0L

    fun play(
        article: TtsQueuePlayableArticle,
        startSegmentIndex: Int,
        speed: Float,
        config: AzureTtsConfig,
        aiPresets: List<AiConfigPreset> = emptyList(),
        onFallbackToSystemTts: suspend (TtsQueuePlayableArticle, Int, Float) -> Unit,
    ) {
        val generation: Long
        val previousJob: Job?
        synchronized(playerLock) {
            generation = generationCounter.incrementAndGet()
            currentSpeed = speed.coerceIn(0.5f, 3.0f)
            previousJob = playbackJob
            playbackJob = null
            releaseMediaPlayerLocked()
        }
        previousJob?.cancel()

        val newJob =
            coroutineScope.launch(ioDispatcher) {
                val plainText = htmlToPlainText(article.htmlContent)
                val segments = splitSpeakableSegments(plainText)
                if (!isCurrent(generation)) return@launch
                if (segments.isEmpty()) {
                    eventChannel.trySend(TtsPlaybackEvent.Completed)
                    return@launch
                }

                val safeStart = startSegmentIndex.coerceIn(0, segments.lastIndex)
                val voicePinKey =
                    if (config.provider == OnlineTtsProvider.AZURE) {
                        article.item.articleId
                    } else {
                        "${config.provider.id}|${article.item.articleId}"
                    }
                val pinnedVoiceName =
                    articleVoiceStore.resolveVoiceForArticle(
                        articleId = voicePinKey,
                        candidateVoices = config.activeSelectedVoices(),
                    )
                val prefetched = HashMap<Int, Deferred<Result<File>>>()

                fun schedulePrefetch(fromIndex: Int) {
                    val endInclusive = (fromIndex + PREFETCH_AHEAD).coerceAtMost(segments.lastIndex)
                    for (idx in fromIndex..endInclusive) {
                        if (!prefetched.containsKey(idx)) {
                            prefetched[idx] =
                                async(ioDispatcher) {
                                    azureTtsService.synthesizeToFile(
                                        config = config,
                                        aiPresets = aiPresets,
                                        voiceName = pinnedVoiceName,
                                        text = segments[idx],
                                    )
                                }
                        }
                    }
                }

                try {
                    for (index in safeStart..segments.lastIndex) {
                        if (!isCurrent(generation)) return@launch
                        schedulePrefetch(index)
                        val fileResult = prefetched.remove(index)?.await()
                        if (!isCurrent(generation)) return@launch

                        val audioFile = fileResult?.getOrNull()
                        if (audioFile == null) {
                            val failure = fileResult?.exceptionOrNull()
                            Timber.tag(TAG).w(
                                failure,
                                "Azure TTS segment %d failed; falling back to system TTS",
                                index,
                            )
                            prefetched.values.forEach { it.cancel() }
                            prefetched.clear()
                            if (isCurrent(generation)) {
                                notifyFallbackOnce(
                                    articleId = article.item.articleId,
                                    reason = conciseFallbackReason(failure, config.resolveEffectiveApiKey(aiPresets)),
                                )
                                onFallbackToSystemTts(article, index, currentSpeed)
                            }
                            return@launch
                        }

                        eventChannel.trySend(
                            TtsPlaybackEvent.Progress(current = index + 1, total = segments.size)
                        )
                        val playedOk = playAudioFile(audioFile, generation)
                        if (!isCurrent(generation)) return@launch
                        if (!playedOk) {
                            Timber.tag(TAG).w(
                                "MediaPlayer failed on Azure TTS segment %d; removing corrupt cache & falling back to system TTS",
                                index,
                            )
                            runCatching { audioFile.delete() }
                            prefetched.values.forEach { it.cancel() }
                            prefetched.clear()
                            if (isCurrent(generation)) {
                                notifyFallbackOnce(
                                    articleId = article.item.articleId,
                                    reason = null,
                                )
                                onFallbackToSystemTts(article, index, currentSpeed)
                            }
                            return@launch
                        }
                    }
                    if (isCurrent(generation)) {
                        eventChannel.trySend(TtsPlaybackEvent.Completed)
                    }
                } catch (e: CancellationException) {
                    prefetched.values.forEach { it.cancel() }
                    throw e
                } finally {
                    prefetched.values.forEach { it.cancel() }
                }
            }
        synchronized(playerLock) {
            if (isCurrent(generation)) {
                playbackJob = newJob
            } else {
                newJob.cancel()
            }
        }
    }

    fun playPreviewFile(file: File, onFinished: () -> Unit = {}) {
        val generation: Long
        val previousJob: Job?
        synchronized(previewLock) {
            generation = previewGenerationCounter.incrementAndGet()
            previousJob = previewJob
            previewJob = null
            releasePreviewMediaPlayerLocked()
        }
        previousJob?.cancel()

        val newJob =
            coroutineScope.launch(ioDispatcher) {
                try {
                    playPreviewAudioFile(file, generation)
                } finally {
                    withContext(NonCancellable + mainDispatcher) { onFinished() }
                }
            }
        synchronized(previewLock) {
            if (previewGenerationCounter.get() == generation) {
                previewJob = newJob
            } else {
                newJob.cancel()
            }
        }
    }

    fun stopPreview() {
        val jobToCancel: Job?
        synchronized(previewLock) {
            previewGenerationCounter.incrementAndGet()
            jobToCancel = previewJob
            previewJob = null
            releasePreviewMediaPlayerLocked()
        }
        jobToCancel?.cancel()
    }

    fun setSpeechRate(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        currentSpeed = clamped
        synchronized(playerLock) {
            val player = activeMediaPlayer ?: return
            applySpeedLocked(player, clamped)
        }
    }

    fun stop() {
        val jobToCancel: Job?
        synchronized(playerLock) {
            generationCounter.incrementAndGet()
            jobToCancel = playbackJob
            playbackJob = null
            releaseMediaPlayerLocked()
        }
        jobToCancel?.cancel()
    }

    private fun isCurrent(generation: Long): Boolean = generationCounter.get() == generation

    private suspend fun playAudioFile(file: File, generation: Long): Boolean =
        withContext(mainDispatcher) {
            if (!isCurrent(generation)) return@withContext false
            suspendCancellableCoroutine { continuation ->
                val player = MediaPlayer()
                var resumed = false
                fun finish(success: Boolean) {
                    if (resumed) return
                    resumed = true
                    releaseSpecificPlayer(player)
                    if (continuation.isActive) {
                        continuation.resume(success)
                    }
                }

                val registered =
                    synchronized(playerLock) {
                        if (!isCurrent(generation)) {
                            false
                        } else {
                            releaseMediaPlayerLocked()
                            activeMediaPlayer = player
                            true
                        }
                    }
                if (!registered) {
                    runCatching { player.release() }
                    if (continuation.isActive) {
                        continuation.resume(false)
                    }
                    return@suspendCancellableCoroutine
                }

                continuation.invokeOnCancellation {
                    releaseSpecificPlayer(player)
                }

                try {
                    player.setAudioAttributes(audioAttributes)
                    player.setDataSource(file.absolutePath)
                    player.setOnPreparedListener { prepared ->
                        val startResult =
                            synchronized(playerLock) {
                                if (!isCurrent(generation) || activeMediaPlayer !== prepared) {
                                    null
                                } else {
                                    applySpeedLocked(prepared, currentSpeed)
                                    runCatching { prepared.start() }
                                }
                            }
                        if (startResult == null || startResult.isFailure) {
                            finish(false)
                        }
                    }
                    player.setOnCompletionListener { finish(true) }
                    player.setOnErrorListener { _, _, _ ->
                        finish(false)
                        true
                    }
                    player.prepareAsync()
                } catch (e: Exception) {
                    Timber.tag(TAG).w(e, "Failed to prepare Azure TTS MediaPlayer")
                    finish(false)
                }
            }
        }

    private suspend fun playPreviewAudioFile(file: File, generation: Long): Boolean =
        withContext(mainDispatcher) {
            if (previewGenerationCounter.get() != generation) return@withContext false
            suspendCancellableCoroutine { continuation ->
                val player = MediaPlayer()
                var resumed = false
                fun finish(success: Boolean) {
                    if (resumed) return
                    resumed = true
                    releaseSpecificPreviewPlayer(player)
                    if (continuation.isActive) {
                        continuation.resume(success)
                    }
                }

                val registered =
                    synchronized(previewLock) {
                        if (previewGenerationCounter.get() != generation) {
                            false
                        } else {
                            releasePreviewMediaPlayerLocked()
                            previewMediaPlayer = player
                            true
                        }
                    }
                if (!registered) {
                    runCatching { player.release() }
                    if (continuation.isActive) {
                        continuation.resume(false)
                    }
                    return@suspendCancellableCoroutine
                }

                continuation.invokeOnCancellation {
                    releaseSpecificPreviewPlayer(player)
                }

                try {
                    player.setAudioAttributes(audioAttributes)
                    player.setDataSource(file.absolutePath)
                    player.setOnPreparedListener { prepared ->
                        val startResult =
                            synchronized(previewLock) {
                                if (
                                    previewGenerationCounter.get() != generation ||
                                        previewMediaPlayer !== prepared
                                ) {
                                    null
                                } else {
                                    applySpeedLocked(prepared, 1.0f)
                                    runCatching { prepared.start() }
                                }
                            }
                        if (startResult == null || startResult.isFailure) {
                            finish(false)
                        }
                    }
                    player.setOnCompletionListener { finish(true) }
                    player.setOnErrorListener { _, _, _ ->
                        finish(false)
                        true
                    }
                    player.prepareAsync()
                } catch (e: Exception) {
                    Timber.tag(TAG).w(e, "Failed to prepare Azure TTS preview MediaPlayer")
                    finish(false)
                }
            }
        }

    private fun applySpeedLocked(player: MediaPlayer, speed: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = player.playbackParams
                params.speed = speed
                player.playbackParams = params
            }
        }
    }

    private fun releaseMediaPlayerLocked() {
        val player = activeMediaPlayer
        activeMediaPlayer = null
        if (player != null) {
            runCatching { player.stop() }
            runCatching { player.release() }
        }
    }

    private fun releasePreviewMediaPlayerLocked() {
        val player = previewMediaPlayer
        previewMediaPlayer = null
        if (player != null) {
            runCatching { player.stop() }
            runCatching { player.release() }
        }
    }

    private fun releaseSpecificPlayer(target: MediaPlayer) {
        synchronized(playerLock) {
            if (activeMediaPlayer === target) {
                activeMediaPlayer = null
            }
        }
        runCatching { target.stop() }
        runCatching { target.release() }
    }

    private fun releaseSpecificPreviewPlayer(target: MediaPlayer) {
        synchronized(previewLock) {
            if (previewMediaPlayer === target) {
                previewMediaPlayer = null
            }
        }
        runCatching { target.stop() }
        runCatching { target.release() }
    }

    private suspend fun notifyFallbackOnce(articleId: String, reason: String?) {
        val now = System.currentTimeMillis()
        val shouldShow =
            synchronized(fallbackNoticeLock) {
                val sameArticleRecently =
                    lastFallbackArticleId == articleId && (now - lastFallbackNoticeAtMs) < FALLBACK_NOTICE_COOLDOWN_MS
                if (sameArticleRecently || (now - lastFallbackNoticeAtMs) < FALLBACK_NOTICE_MIN_GAP_MS) {
                    false
                } else {
                    lastFallbackArticleId = articleId
                    lastFallbackNoticeAtMs = now
                    true
                }
            }
        if (!shouldShow) return
        val message =
            if (!reason.isNullOrBlank()) {
                context.getString(R.string.online_tts_fallback_toast, reason)
            } else {
                context.getString(R.string.online_tts_fallback_toast_generic)
            }
        withContext(mainDispatcher) {
            runCatching { context.showToast(message) }
        }
    }

    private fun conciseFallbackReason(error: Throwable?, secretKey: String = ""): String? {
        val raw = error?.message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val httpMatch = Regex("HTTP\\s+\\d{3}").find(raw)
        if (httpMatch != null) return httpMatch.value
        var sanitized = raw
        val trimmedSecret = secretKey.trim()
        if (trimmedSecret.length >= 6) {
            sanitized = sanitized.replace(trimmedSecret, "***")
        }
        sanitized = sanitized.replace(Regex("(?i)(bearer\\s+|sk-)[a-z0-9._-]{6,}"), "$1***")
        return sanitized.lineSequence().firstOrNull()?.trim()?.take(42)
    }

    companion object {
        private const val TAG = "AzureTtsPlaybackClient"
        private const val PREFETCH_AHEAD = 2
        private const val FALLBACK_NOTICE_COOLDOWN_MS = 60_000L
        private const val FALLBACK_NOTICE_MIN_GAP_MS = 8_000L
    }
}
