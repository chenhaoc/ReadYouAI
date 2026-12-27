package me.ash.reader.ui.page.home.reading

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.delay
import me.ash.reader.R
import me.ash.reader.infrastructure.android.MediaPlaybackProgressStore
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueuePlaybackState
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerOption
import me.ash.reader.infrastructure.android.ttsqueue.TtsSleepTimerState
import me.ash.reader.infrastructure.html.EmbeddedVideoHtmlProcessor
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.home.reading.queue.TtsSleepTimerDropdown

@OptIn(UnstableApi::class)
@AndroidEntryPoint
class VideoPlayerActivity : AppCompatActivity() {

    @Inject lateinit var ttsQueueController: TtsQueueController
    @Inject lateinit var mediaProgressStore: MediaPlaybackProgressStore

    private var exoPlayer: ExoPlayer? = null
    private var currentVideos: List<EmbeddedVideoHtmlProcessor.EmbeddedVideoItem> = emptyList()
    private var currentArticleId: String? = null
    private var handedOffToBackgroundAudio = false
    private var userManuallyToggledOrientation = false
    private var lastControlsVisible = false
    private val isLandscapeState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureSystemBars(visible = false)

        val urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        val titles = intent.getStringArrayListExtra(EXTRA_TITLES).orEmpty()
        val posters = intent.getStringArrayListExtra(EXTRA_POSTERS).orEmpty()
        val mimeTypes = intent.getStringArrayListExtra(EXTRA_MIME_TYPES).orEmpty()
        if (urls.isEmpty()) {
            finish()
            return
        }

        val initialIndex = intent.getIntExtra(EXTRA_INITIAL_INDEX, 0).coerceIn(0, urls.lastIndex)
        val initialPositionMs = intent.getLongExtra(EXTRA_INITIAL_POSITION_MS, 0L).coerceAtLeast(0L)
        isLandscapeState.value =
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        when (intent.getIntExtra(EXTRA_IS_LANDSCAPE_HINT, ORIENTATION_HINT_UNKNOWN)) {
            ORIENTATION_HINT_LANDSCAPE -> applyOrientation(landscape = true)
            ORIENTATION_HINT_PORTRAIT -> applyOrientation(landscape = false)
        }
        val referer = intent.getStringExtra(EXTRA_REFERER)?.takeIf(String::isNotBlank)
        val articleId = intent.getStringExtra(EXTRA_ARTICLE_ID)?.takeIf(String::isNotBlank)
        val articleTitle = intent.getStringExtra(EXTRA_ARTICLE_TITLE)?.takeIf(String::isNotBlank)
        val feedName = intent.getStringExtra(EXTRA_FEED_NAME).orEmpty()
        val articleImageUrl = intent.getStringExtra(EXTRA_ARTICLE_IMAGE_URL)?.takeIf(String::isNotBlank)

        val videos =
            urls.mapIndexed { index, url ->
                EmbeddedVideoHtmlProcessor.EmbeddedVideoItem(
                    url = url,
                    posterUrl = posters.getOrNull(index)?.takeIf(String::isNotBlank),
                    title = titles.getOrNull(index)?.takeIf(String::isNotBlank),
                    mimeType = mimeTypes.getOrNull(index)?.takeIf(String::isNotBlank),
                )
            }
        currentVideos = videos
        currentArticleId = articleId
        val initialSpeed = mediaProgressStore.getVideoPlaybackSpeed()
        val resolvedInitialPositionMs =
            if (initialPositionMs > 0L) {
                initialPositionMs
            } else {
                mediaProgressStore.getPositionMs(articleId, videos[initialIndex].url)
            }

        val dataSourceFactory =
            DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setUserAgent(USER_AGENT)
                .apply {
                    if (referer != null) {
                        setDefaultRequestProperties(mapOf("Referer" to referer))
                    }
                }

        val player =
            ExoPlayer.Builder(this)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true,
                )
                .setHandleAudioBecomingNoisy(true)
                .build()
                .apply {
                    val mediaItems =
                        videos.map { video ->
                            val builder =
                                MediaItem.Builder()
                                    .setUri(video.url)
                                    .setMediaMetadata(
                                        MediaMetadata.Builder()
                                            .setTitle(video.title ?: articleTitle)
                                            .build(),
                                    )
                            if (!video.mimeType.isNullOrBlank()) {
                                builder.setMimeType(video.mimeType)
                            }
                            builder.build()
                        }
                    setMediaItems(mediaItems, initialIndex, resolvedInitialPositionMs)
                    playbackParameters = PlaybackParameters(initialSpeed)
                    prepare()
                    playWhenReady = true
                }
        exoPlayer = player

        pauseActiveAudioIfNeeded()

        setContent {
            MaterialTheme {
                VideoPlayerScreen(
                    player = player,
                    videos = videos,
                    articleTitle = articleTitle,
                    canListenInBackground = articleId != null,
                    isLandscape = isLandscapeState.value,
                    initialPlaybackSpeed = initialSpeed,
                    onPlaybackSpeedChanged = { speed ->
                        mediaProgressStore.setVideoPlaybackSpeed(speed)
                    },
                    onProgressSnapshot = { index, posMs, durMs ->
                        videos.getOrNull(index)?.url?.let { url ->
                            mediaProgressStore.record(articleId, url, posMs, durMs)
                        }
                    },
                    onVideoCompleted = { index ->
                        videos.getOrNull(index)?.url?.let { url ->
                            mediaProgressStore.clear(articleId, url)
                        }
                    },
                    onSleepTimerTriggered = {
                        showToast(getString(R.string.sleep_timer_stopped))
                    },
                    onKeepScreenOnChanged = { keepOn ->
                        if (keepOn) {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        } else {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        }
                    },
                    onToggleOrientation = {
                        userManuallyToggledOrientation = true
                        applyOrientation(landscape = !isLandscapeState.value)
                    },
                    onAutoOrientation = { shouldLandscape ->
                        if (!userManuallyToggledOrientation) {
                            applyOrientation(landscape = shouldLandscape)
                        }
                    },
                    onResetManualOrientation = {
                        userManuallyToggledOrientation = false
                    },
                    onControlsVisibilityChanged = { visible ->
                        lastControlsVisible = visible
                        configureSystemBars(visible = visible)
                    },
                    onListenInBackground = { currentIndex, positionMs ->
                        val video = videos.getOrNull(currentIndex) ?: return@VideoPlayerScreen
                        if (articleId == null || video.url.isBlank()) return@VideoPlayerScreen
                        val item =
                            TtsQueueItem(
                                articleId = articleId,
                                title = video.title ?: articleTitle ?: video.url,
                                feedName = feedName,
                                imageUrl = video.posterUrl ?: articleImageUrl,
                                contentType = TtsQueueContentType.EmbeddedAudio,
                                audioUrl = video.url,
                                audioReferer = referer,
                            )
                        handedOffToBackgroundAudio = true
                        player.pause()
                        player.stop()
                        ttsQueueController.playAudioAt(item, positionMs.coerceAtLeast(0L))
                        showToast(getString(R.string.video_switched_to_background_audio))
                        finish()
                    },
                    onOpenExternally = { url ->
                        openUrlExternally(url)
                    },
                    onBack = { finish() },
                    onPlaybackStarted = ::pauseActiveAudioIfNeeded,
                )
            }
        }
    }

    private fun applyOrientation(landscape: Boolean) {
        val targetOrientation =
            if (landscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        if (requestedOrientation != targetOrientation) {
            requestedOrientation = targetOrientation
        }
        isLandscapeState.value = landscape
    }

    private fun pauseActiveAudioIfNeeded() {
        val state = ttsQueueController.state.value.playbackState
        if (state == TtsQueuePlaybackState.Reading || state == TtsQueuePlaybackState.Preparing) {
            ttsQueueController.pause()
        }
    }

    private fun configureSystemBars(visible: Boolean) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false
        if (visible) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() {
        super.onResume()
        configureSystemBars(visible = lastControlsVisible)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            configureSystemBars(visible = lastControlsVisible)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            isLandscapeState.value = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        configureSystemBars(visible = lastControlsVisible)
    }

    private fun openUrlExternally(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        }.onFailure {
            showToast(getString(R.string.video_play_error))
        }
    }

    private fun saveCurrentVideoProgress() {
        if (handedOffToBackgroundAudio) return
        val player = exoPlayer ?: return
        val index = player.currentMediaItemIndex
        val videoUrl = currentVideos.getOrNull(index)?.url ?: return
        if (player.playbackState == Player.STATE_ENDED) {
            mediaProgressStore.clear(currentArticleId, videoUrl)
            return
        }
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val durationMs = player.duration.takeIf { it > 0L } ?: 0L
        mediaProgressStore.record(currentArticleId, videoUrl, positionMs, durationMs)
    }

    override fun onStop() {
        super.onStop()
        saveCurrentVideoProgress()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        saveCurrentVideoProgress()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URLS = "extra_video_urls"
        private const val EXTRA_TITLES = "extra_video_titles"
        private const val EXTRA_POSTERS = "extra_video_posters"
        private const val EXTRA_MIME_TYPES = "extra_video_mime_types"
        private const val EXTRA_INITIAL_INDEX = "extra_initial_index"
        private const val EXTRA_INITIAL_POSITION_MS = "extra_initial_position_ms"
        private const val EXTRA_IS_LANDSCAPE_HINT = "extra_is_landscape_hint"
        private const val ORIENTATION_HINT_UNKNOWN = -1
        private const val ORIENTATION_HINT_PORTRAIT = 0
        private const val ORIENTATION_HINT_LANDSCAPE = 1
        private const val EXTRA_REFERER = "extra_referer"
        private const val EXTRA_ARTICLE_ID = "extra_article_id"
        private const val EXTRA_ARTICLE_TITLE = "extra_article_title"
        private const val EXTRA_FEED_NAME = "extra_feed_name"
        private const val EXTRA_ARTICLE_IMAGE_URL = "extra_article_image_url"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private const val SKIP_MS = 10_000L
        private const val CONTROLS_AUTO_HIDE_MS = 3_500L
        private val SPEED_OPTIONS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

        fun createIntent(
            context: Context,
            videos: List<EmbeddedVideoHtmlProcessor.EmbeddedVideoItem>,
            initialIndex: Int = 0,
            initialPositionMs: Long = 0L,
            isLandscapeHint: Boolean? = null,
            referer: String? = null,
            articleId: String? = null,
            articleTitle: String? = null,
            feedName: String? = null,
            articleImageUrl: String? = null,
        ): Intent =
            Intent(context, VideoPlayerActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_URLS, ArrayList(videos.map { it.url }))
                putStringArrayListExtra(EXTRA_TITLES, ArrayList(videos.map { it.title.orEmpty() }))
                putStringArrayListExtra(EXTRA_POSTERS, ArrayList(videos.map { it.posterUrl.orEmpty() }))
                putStringArrayListExtra(EXTRA_MIME_TYPES, ArrayList(videos.map { it.mimeType.orEmpty() }))
                putExtra(EXTRA_INITIAL_INDEX, initialIndex)
                putExtra(EXTRA_INITIAL_POSITION_MS, initialPositionMs.coerceAtLeast(0L))
                putExtra(
                    EXTRA_IS_LANDSCAPE_HINT,
                    when (isLandscapeHint) {
                        true -> ORIENTATION_HINT_LANDSCAPE
                        false -> ORIENTATION_HINT_PORTRAIT
                        null -> ORIENTATION_HINT_UNKNOWN
                    },
                )
                putExtra(EXTRA_REFERER, referer)
                putExtra(EXTRA_ARTICLE_ID, articleId)
                putExtra(EXTRA_ARTICLE_TITLE, articleTitle)
                putExtra(EXTRA_FEED_NAME, feedName)
                putExtra(EXTRA_ARTICLE_IMAGE_URL, articleImageUrl)
            }
    }
}

internal fun shouldUseLandscapeForVideoSize(
    width: Int,
    height: Int,
    pixelWidthHeightRatio: Float = 1f,
    unappliedRotationDegrees: Int = 0,
): Boolean? {
    if (width <= 0 || height <= 0) return null
    val normalizedRatio = if (pixelWidthHeightRatio > 0f) pixelWidthHeightRatio else 1f
    val rawWidth = width * normalizedRatio
    val rawHeight = height.toFloat()
    val rotation = ((unappliedRotationDegrees % 360) + 360) % 360
    val (displayWidth, displayHeight) =
        if (rotation == 90 || rotation == 270) {
            rawHeight to rawWidth
        } else {
            rawWidth to rawHeight
        }
    return displayWidth > displayHeight
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoPlayerScreen(
    player: ExoPlayer,
    videos: List<EmbeddedVideoHtmlProcessor.EmbeddedVideoItem>,
    articleTitle: String?,
    canListenInBackground: Boolean,
    isLandscape: Boolean,
    initialPlaybackSpeed: Float,
    onPlaybackSpeedChanged: (Float) -> Unit,
    onProgressSnapshot: (index: Int, positionMs: Long, durationMs: Long) -> Unit,
    onVideoCompleted: (index: Int) -> Unit,
    onSleepTimerTriggered: () -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onToggleOrientation: () -> Unit,
    onAutoOrientation: (Boolean) -> Unit,
    onResetManualOrientation: () -> Unit,
    onControlsVisibilityChanged: (Boolean) -> Unit,
    onListenInBackground: (currentIndex: Int, positionMs: Long) -> Unit,
    onOpenExternally: (String) -> Unit,
    onBack: () -> Unit,
    onPlaybackStarted: () -> Unit,
) {
    var isPlaying by remember { mutableStateOf(player.isPlaying) }
    var isBuffering by remember { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var currentIndex by remember { mutableIntStateOf(player.currentMediaItemIndex.coerceIn(0, videos.lastIndex)) }
    var currentPositionMs by remember { mutableLongStateOf(player.currentPosition.coerceAtLeast(0L)) }
    var durationMs by remember { mutableLongStateOf(player.duration.takeIf { it > 0L } ?: 0L) }
    var playbackError by remember {
        mutableStateOf(player.playerError?.let { it.localizedMessage ?: it.errorCodeName })
    }
    var controlsVisible by remember { mutableStateOf(playbackError != null) }
    var resizeFill by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var sleepTimerMenuExpanded by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(initialPlaybackSpeed) }
    var sleepTimer by remember { mutableStateOf(TtsSleepTimerState()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubTargetMs by remember { mutableLongStateOf(0L) }
    var gestureBadgeText by remember { mutableStateOf<String?>(null) }
    var containerWidthPx by remember { mutableIntStateOf(1) }
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestPositionMs by rememberUpdatedState(currentPositionMs)
    val latestSleepTimer by rememberUpdatedState(sleepTimer)

    val currentVideo = videos.getOrNull(currentIndex) ?: videos.first()
    val displayTitle = currentVideo.title ?: articleTitle ?: currentVideo.url

    DisposableEffect(player) {
        val applyVideoSizeOrientation: (VideoSize) -> Unit = { videoSize ->
            val shouldLandscape =
                shouldUseLandscapeForVideoSize(
                    width = videoSize.width,
                    height = videoSize.height,
                    pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio,
                    unappliedRotationDegrees = videoSize.unappliedRotationDegrees,
                )
            if (shouldLandscape != null) {
                onAutoOrientation(shouldLandscape)
            }
        }
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    onKeepScreenOnChanged(playing)
                    if (playing) {
                        playbackError = null
                        onPlaybackStarted()
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        durationMs = player.duration.takeIf { it > 0L } ?: 0L
                        playbackError = null
                    } else if (playbackState == Player.STATE_ENDED) {
                        isBuffering = false
                        controlsVisible = true
                        onVideoCompleted(currentIndex)
                        if (latestSleepTimer.option == TtsSleepTimerOption.CurrentArticleEnd) {
                            sleepTimer = TtsSleepTimerState()
                            onSleepTimerTriggered()
                        }
                    }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val previousIndex = currentIndex
                    val newIndex = player.currentMediaItemIndex.coerceIn(0, videos.lastIndex)
                    val isAutoTransition = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                    if (newIndex != previousIndex) {
                        if (isAutoTransition) {
                            onVideoCompleted(previousIndex)
                        } else {
                            onProgressSnapshot(previousIndex, latestPositionMs, latestDurationMs)
                        }
                    }
                    if (isAutoTransition && latestSleepTimer.option == TtsSleepTimerOption.CurrentArticleEnd && newIndex != previousIndex) {
                        player.pause()
                        sleepTimer = TtsSleepTimerState()
                        controlsVisible = true
                        onSleepTimerTriggered()
                    }
                    currentIndex = newIndex
                    durationMs = player.duration.takeIf { it > 0L } ?: 0L
                    currentPositionMs = player.currentPosition.coerceAtLeast(0L)
                    isScrubbing = false
                    playbackError = null
                    onResetManualOrientation()
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    applyVideoSizeOrientation(videoSize)
                }

                override fun onPlayerError(error: PlaybackException) {
                    isScrubbing = false
                    playbackError = error.localizedMessage ?: error.errorCodeName
                    controlsVisible = true
                    isBuffering = false
                }
            }
        player.addListener(listener)
        applyVideoSizeOrientation(player.videoSize)
        player.playerError?.let { error ->
            isScrubbing = false
            playbackError = error.localizedMessage ?: error.errorCodeName
            controlsVisible = true
            isBuffering = false
        }
        onDispose {
            player.removeListener(listener)
        }
    }

    LaunchedEffect(player, isScrubbing) {
        while (true) {
            if (!isScrubbing) {
                currentPositionMs = player.currentPosition.coerceAtLeast(0L)
                val reportedDuration = player.duration
                if (reportedDuration > 0L) {
                    durationMs = reportedDuration
                }
            }
            delay(250L)
        }
    }

    LaunchedEffect(sleepTimer) {
        val endTimeMillis = sleepTimer.endTimeMillis ?: return@LaunchedEffect
        val remainingMs = endTimeMillis - System.currentTimeMillis()
        if (remainingMs > 0L) {
            delay(remainingMs)
        }
        player.pause()
        sleepTimer = TtsSleepTimerState()
        controlsVisible = true
        onSleepTimerTriggered()
    }

    LaunchedEffect(controlsVisible, playbackError) {
        onControlsVisibilityChanged(controlsVisible || playbackError != null)
    }

    LaunchedEffect(controlsVisible, isPlaying, isScrubbing, speedMenuExpanded, sleepTimerMenuExpanded, playbackError) {
        if (controlsVisible && isPlaying && !isScrubbing && !speedMenuExpanded && !sleepTimerMenuExpanded && playbackError == null) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    LaunchedEffect(gestureBadgeText) {
        if (gestureBadgeText != null) {
            delay(800L)
            gestureBadgeText = null
        }
    }

    val seekBy: (Long) -> Unit = { deltaMs ->
        val maxDuration = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        val target = (player.currentPosition + deltaMs).coerceIn(0L, maxDuration)
        player.seekTo(target)
        currentPositionMs = target
        gestureBadgeText = if (deltaMs < 0) "-10s" else "+10s"
    }

    val effectivePositionMs = if (isScrubbing) scrubTargetMs else currentPositionMs
    val sliderMax = durationMs.coerceAtLeast(1L).toFloat()

    Box(
        modifier =
            Modifier.fillMaxSize()
                .background(Color.Black)
                .onSizeChanged { size -> containerWidthPx = size.width.coerceAtLeast(1) },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    layoutParams =
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                }
            },
            update = { view ->
                view.resizeMode =
                    if (resizeFill) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
            },
        )

        // Gesture layer
        Box(
            modifier =
                Modifier.fillMaxSize()
                    .pointerInput(videos.size, durationMs) {
                        detectTapGestures(
                            onTap = { controlsVisible = !controlsVisible },
                            onDoubleTap = { offset ->
                                val ratio = offset.x / containerWidthPx.toFloat()
                                when {
                                    ratio < 0.33f -> seekBy(-10_000L)
                                    ratio > 0.67f -> seekBy(10_000L)
                                    else -> {
                                        if (player.isPlaying) {
                                            player.pause()
                                        } else {
                                            if (player.playbackState == Player.STATE_ENDED) {
                                                player.seekTo(0L)
                                            }
                                            player.play()
                                        }
                                        controlsVisible = true
                                    }
                                }
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        var dragStartPosMs = 0L
                        var accumulatedPx = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                if (latestDurationMs <= 0L) return@detectHorizontalDragGestures
                                isScrubbing = true
                                dragStartPosMs = player.currentPosition.coerceAtLeast(0L)
                                scrubTargetMs = dragStartPosMs
                                accumulatedPx = 0f
                                controlsVisible = true
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                val activeDuration = latestDurationMs
                                if (!isScrubbing || activeDuration <= 0L) return@detectHorizontalDragGestures
                                change.consume()
                                accumulatedPx += dragAmount
                                val fraction = accumulatedPx / containerWidthPx.toFloat()
                                val deltaMs = (fraction * minOf(activeDuration, 180_000L)).toLong()
                                scrubTargetMs = (dragStartPosMs + deltaMs).coerceIn(0L, activeDuration)
                            },
                            onDragEnd = {
                                if (isScrubbing) {
                                    player.seekTo(scrubTargetMs)
                                    currentPositionMs = scrubTargetMs
                                    isScrubbing = false
                                }
                            },
                            onDragCancel = {
                                isScrubbing = false
                            },
                        )
                    },
        )

        // Transient gesture feedback badge
        val badge =
            when {
                isScrubbing && durationMs > 0L ->
                    "${formatDurationMs(scrubTargetMs)} / ${formatDurationMs(durationMs)}"
                gestureBadgeText != null -> gestureBadgeText
                else -> null
            }
        if (badge != null) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                color = Color.Black.copy(alpha = 0.7f),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = badge,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        // Loading indicator when controls hidden
        if (isBuffering && playbackError == null && !controlsVisible) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(48.dp),
                color = Color.White,
            )
        }

        // Controls overlay
        AnimatedVisibility(
            visible = controlsVisible && playbackError == null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top gradient & bar
                Row(
                    modifier =
                        Modifier.align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors =
                                        listOf(
                                            Color.Black.copy(alpha = 0.75f),
                                            Color.Transparent,
                                        ),
                                )
                            )
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                                )
                            )
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = Color.White,
                        )
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = displayTitle,
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (videos.size > 1) {
                            Text(
                                text = "${currentIndex + 1} / ${videos.size}",
                                color = Color.White.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    if (canListenInBackground) {
                        IconButton(
                            onClick = { onListenInBackground(currentIndex, player.currentPosition) },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = stringResource(R.string.video_listen_in_background),
                                tint = Color.White,
                            )
                        }
                    }
                    IconButton(onClick = { onOpenExternally(currentVideo.url) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = stringResource(R.string.video_open_externally),
                            tint = Color.White,
                        )
                    }
                }

                // Center playback buttons
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (videos.size > 1) {
                        IconButton(
                            onClick = { if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem() },
                            enabled = player.hasPreviousMediaItem(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipPrevious,
                                contentDescription = stringResource(R.string.video_previous),
                                tint = if (player.hasPreviousMediaItem()) Color.White else Color.White.copy(alpha = 0.38f),
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                    IconButton(onClick = { seekBy(-10_000L) }) {
                        Icon(
                            imageVector = Icons.Rounded.Replay10,
                            contentDescription = stringResource(R.string.video_rewind_10s),
                            tint = Color.White,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.55f),
                        shape = CircleShape,
                        modifier = Modifier.size(68.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(36.dp),
                                    color = Color.White,
                                    strokeWidth = 3.dp,
                                )
                            } else {
                                IconButton(
                                    onClick = {
                                        if (player.isPlaying) {
                                            player.pause()
                                        } else {
                                            if (player.playbackState == Player.STATE_ENDED) {
                                                player.seekTo(0L)
                                            }
                                            player.play()
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Icon(
                                        imageVector =
                                            if (isPlaying) {
                                                Icons.Rounded.Pause
                                            } else {
                                                Icons.Rounded.PlayArrow
                                            },
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(42.dp),
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = { seekBy(10_000L) }) {
                        Icon(
                            imageVector = Icons.Rounded.Forward10,
                            contentDescription = stringResource(R.string.video_forward_10s),
                            tint = Color.White,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    if (videos.size > 1) {
                        IconButton(
                            onClick = { if (player.hasNextMediaItem()) player.seekToNextMediaItem() },
                            enabled = player.hasNextMediaItem(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SkipNext,
                                contentDescription = stringResource(R.string.video_next),
                                tint = if (player.hasNextMediaItem()) Color.White else Color.White.copy(alpha = 0.38f),
                                modifier = Modifier.size(32.dp),
                            )
                        }
                    }
                }

                // Bottom gradient & bar
                Column(
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors =
                                        listOf(
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.8f),
                                        ),
                                )
                            )
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                                )
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Slider(
                        value = effectivePositionMs.toFloat().coerceIn(0f, sliderMax),
                        valueRange = 0f..sliderMax,
                        onValueChange = { value ->
                            isScrubbing = true
                            scrubTargetMs = value.toLong()
                        },
                        onValueChangeFinished = {
                            player.seekTo(scrubTargetMs)
                            currentPositionMs = scrubTargetMs
                            isScrubbing = false
                        },
                        enabled = durationMs > 0L,
                        colors =
                            SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                            ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${formatDurationMs(effectivePositionMs)} / ${formatDurationMs(durationMs)}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Box {
                            TextButton(onClick = { speedMenuExpanded = true }) {
                                Text(
                                    text = formatSpeedLabel(playbackSpeed),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            DropdownMenu(
                                expanded = speedMenuExpanded,
                                onDismissRequest = { speedMenuExpanded = false },
                            ) {
                                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text(formatSpeedLabel(speed)) },
                                        onClick = {
                                            playbackSpeed = speed
                                            player.playbackParameters = PlaybackParameters(speed)
                                            onPlaybackSpeedChanged(speed)
                                            speedMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                        TtsSleepTimerDropdown(
                            sleepTimer = sleepTimer,
                            enabled = true,
                            contentColor = Color.White,
                            onExpandedChange = { sleepTimerMenuExpanded = it },
                            onSelect = { option ->
                                sleepTimer =
                                    when (option) {
                                        TtsSleepTimerOption.Off -> TtsSleepTimerState()
                                        TtsSleepTimerOption.CurrentArticleEnd ->
                                            TtsSleepTimerState(option = option)
                                        else ->
                                            TtsSleepTimerState(
                                                option = option,
                                                endTimeMillis =
                                                    System.currentTimeMillis() + (option.durationMs ?: 0L),
                                            )
                                    }
                            },
                        )
                        IconButton(onClick = { resizeFill = !resizeFill }) {
                            Icon(
                                imageVector = Icons.Rounded.AspectRatio,
                                contentDescription =
                                    stringResource(
                                        if (resizeFill) R.string.video_resize_fit else R.string.video_resize_fill,
                                    ),
                                tint = Color.White,
                            )
                        }
                        IconButton(
                            onClick = onToggleOrientation,
                        ) {
                            Icon(
                                imageVector =
                                    if (isLandscape) {
                                        Icons.Rounded.FullscreenExit
                                    } else {
                                        Icons.Rounded.Fullscreen
                                    },
                                contentDescription = stringResource(R.string.video_toggle_orientation),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }

        // Error overlay
        if (playbackError != null) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(48.dp),
                    )
                    Text(
                        text = stringResource(R.string.video_play_error),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = {
                                playbackError = null
                                player.prepare()
                                player.play()
                            },
                        ) {
                            Text(stringResource(R.string.video_retry))
                        }
                        OutlinedButton(onClick = { onOpenExternally(currentVideo.url) }) {
                            Text(
                                text = stringResource(R.string.video_open_externally),
                                color = Color.White,
                            )
                        }
                    }
                    if (videos.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(
                                onClick = {
                                    if (player.hasPreviousMediaItem()) {
                                        playbackError = null
                                        player.seekToPreviousMediaItem()
                                        player.prepare()
                                        player.play()
                                    }
                                },
                                enabled = player.hasPreviousMediaItem(),
                            ) {
                                Text(
                                    text = stringResource(R.string.video_previous),
                                    color =
                                        if (player.hasPreviousMediaItem()) {
                                            Color.White
                                        } else {
                                            Color.White.copy(alpha = 0.38f)
                                        },
                                )
                            }
                            TextButton(
                                onClick = {
                                    if (player.hasNextMediaItem()) {
                                        playbackError = null
                                        player.seekToNextMediaItem()
                                        player.prepare()
                                        player.play()
                                    }
                                },
                                enabled = player.hasNextMediaItem(),
                            ) {
                                Text(
                                    text = stringResource(R.string.video_next),
                                    color =
                                        if (player.hasNextMediaItem()) {
                                            Color.White
                                        } else {
                                            Color.White.copy(alpha = 0.38f)
                                        },
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(1.dp))
                    TextButton(onClick = onBack) {
                        Text(text = stringResource(R.string.ai_summary_close), color = Color.White.copy(alpha = 0.8f))
                    }
                }
            }
        }
    }
}

private fun formatDurationMs(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

internal fun formatSpeedLabel(speed: Float): String =
    if (speed == 1.0f || speed == 2.0f) {
        String.format(Locale.US, "%.1fx", speed)
    } else {
        String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "x"
    }
