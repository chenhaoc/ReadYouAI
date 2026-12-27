package me.ash.reader.infrastructure.android.ttsqueue

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TtsQueueControllerTest {

    @Test
    fun queueSnapshot_is_serializable() {
        val encoded =
            Json.encodeToString(
                TtsQueueSnapshot(
                    articleIds = listOf("a", "b"),
                    currentArticleId = "a",
                    wasPlaying = true,
                    currentSegmentIndex = 1,
                    currentSegmentCount = 3,
                )
            )

        assertTrue(encoded.contains("\"articleIds\""))
        assertTrue(encoded.contains("\"currentArticleId\":\"a\""))
    }

    @Test
    fun restore_filters_missing_articles_and_keeps_first_surviving_current() = runTest {
        val snapshotStore =
            FakeSnapshotStore(
                TtsQueueSnapshot(
                    articleIds = listOf("missing", "b", "c"),
                    currentArticleId = "missing",
                    wasPlaying = false,
                )
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "b" to playableArticle("b", segmentCharCounts = listOf(10)),
                    "c" to playableArticle("c", segmentCharCounts = listOf(10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        advanceUntilIdle()

        assertEquals(listOf("b", "c"), controller.state.value.items.map(TtsQueueItem::articleId))
        assertEquals("b", controller.state.value.currentArticleId)
        assertEquals(emptyList<String>(), playbackClient.playedArticleIds)
    }

    @Test
    fun playback_completion_advances_to_next_article_and_starts_it() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10)),
                    "b" to playableArticle("b", segmentCharCounts = listOf(10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        controller.enqueue(playableArticle("b").item)
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals("b", controller.state.value.currentArticleId)
        assertEquals(listOf("a", "b"), playbackClient.playedArticleIds)
    }

    @Test
    fun audioMode_stays_isolated_from_normal_and_commute_queues() = runTest(UnconfinedTestDispatcher()) {
        val snapshotStore = FakeSnapshotStore(null)
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10)),
                    "ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item, TtsQueueMode.Normal)
        advanceUntilIdle()

        controller.playAudioAt(audioItem, positionMs = 30_000L)
        advanceUntilIdle()

        assertEquals(TtsQueueMode.Audio, controller.state.value.mode)
        assertEquals("ep1", controller.state.value.currentItem?.articleId)
        assertNull(controller.state.value.currentIndex)
        assertEquals(emptyList<String>(), controller.state.value.items.map(TtsQueueItem::articleId))
        assertEquals(emptyList<String>(), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))
        assertEquals(emptyList<String>(), snapshotStore.snapshot?.audioItems?.map(TtsQueueItem::articleId))
        assertEquals(30_000L, playbackClient.lastPlayedAudioPositionMs)

        controller.switchMode(TtsQueueMode.Normal)
        advanceUntilIdle()

        assertEquals(TtsQueueMode.Normal, controller.state.value.mode)
        assertEquals(listOf("a"), controller.state.value.items.map(TtsQueueItem::articleId))
        assertEquals(emptyList<String>(), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))
    }

    @Test
    fun enqueue_standalone_playing_audio_promotes_into_playlist_without_interrupting() = runTest(UnconfinedTestDispatcher()) {
        val snapshotStore = FakeSnapshotStore(null)
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf("ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""))
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playAudioAt(audioItem, positionMs = 0L)
        advanceUntilIdle()
        controller.handlePlaybackEvent(
            TtsPlaybackEvent.AudioProgress(positionMs = 45_000L, durationMs = 300_000L, isPlaying = true)
        )
        advanceUntilIdle()
        assertEquals(emptyList<String>(), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))

        controller.enqueue(audioItem, TtsQueueMode.Audio)
        advanceUntilIdle()

        assertEquals(listOf("ep1"), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))
        assertNull(controller.state.value.standaloneCurrentItem)
        assertEquals(0, controller.state.value.currentIndex)
        assertEquals(TtsQueuePlaybackState.Reading, controller.state.value.playbackState)
        assertEquals(45_000L, controller.state.value.currentAudioPositionMs)
        assertEquals(1, playbackClient.playAudioCallCount)
        assertEquals(listOf("ep1"), snapshotStore.snapshot?.audioItems?.map(TtsQueueItem::articleId))
    }

    @Test
    fun standalone_audio_completion_stops_cleanly_without_advancing_playlist() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val queuedItem =
            TtsQueueItem(
                articleId = "queued1",
                title = "Queued Podcast",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/queued1.mp3",
            )
        val standaloneItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Standalone Podcast",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "queued1" to TtsQueuePlayableArticle(item = queuedItem, htmlContent = ""),
                    "ep1" to TtsQueuePlayableArticle(item = standaloneItem, htmlContent = ""),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.enqueue(queuedItem, TtsQueueMode.Audio)
        controller.playAudioAt(standaloneItem, positionMs = 20_000L)
        advanceUntilIdle()
        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
        assertEquals("ep1", controller.state.value.currentItem?.articleId)
        assertEquals(0L, controller.state.value.currentAudioPositionMs)
        assertEquals(listOf("queued1"), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))
        assertEquals(1, playbackClient.playAudioCallCount)
    }

    @Test
    fun playAudioAt_existing_queued_track_uses_playlist_index() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf("ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""))
            )
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = FakePlaybackClient(),
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.enqueue(audioItem, TtsQueueMode.Audio)
        controller.playAudioAt(audioItem, positionMs = 15_000L)
        advanceUntilIdle()

        assertNull(controller.state.value.standaloneCurrentItem)
        assertEquals(0, controller.state.value.currentIndex)
        assertEquals(listOf("ep1"), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))
    }

    @Test
    fun standalone_audio_resumes_after_pause_without_entering_playlist() = runTest(UnconfinedTestDispatcher()) {
        val snapshotStore = FakeSnapshotStore(null)
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf("ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""))
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playAudioAt(audioItem, positionMs = 0L)
        advanceUntilIdle()
        controller.handlePlaybackEvent(
            TtsPlaybackEvent.AudioProgress(positionMs = 60_000L, durationMs = 300_000L, isPlaying = true)
        )
        advanceUntilIdle()

        controller.pause()
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)

        controller.resumeCurrent()
        advanceUntilIdle()

        assertEquals(2, playbackClient.playAudioCallCount)
        assertEquals(60_000L, playbackClient.lastPlayedAudioPositionMs)
        assertEquals(TtsQueuePlaybackState.Preparing, controller.state.value.playbackState)
        assertEquals(emptyList<String>(), controller.audioQueueState.value.items.map(TtsQueueItem::articleId))
    }

    @Test
    fun audioProgress_transitions_preparing_to_reading_and_updates_seek_and_speed() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.setAudioPlaybackSpeed(1.5f)
        controller.playAudioAt(audioItem, positionMs = 10_000L)
        advanceUntilIdle()
        assertEquals(TtsQueuePlaybackState.Preparing, controller.state.value.playbackState)
        assertEquals(1.5f, playbackClient.lastPlayedAudioSpeed)

        controller.handlePlaybackEvent(
            TtsPlaybackEvent.AudioProgress(
                positionMs = 12_000L,
                durationMs = 120_000L,
                isPlaying = true,
            )
        )
        advanceUntilIdle()

        assertEquals(TtsQueuePlaybackState.Reading, controller.state.value.playbackState)
        assertEquals(12_000L, controller.state.value.currentAudioPositionMs)
        assertEquals(120_000L, controller.state.value.currentAudioDurationMs)

        controller.skipAudioBy(TtsQueueController.AUDIO_SKIP_DELTA_MS)
        assertEquals(27_000L, controller.state.value.currentAudioPositionMs)
        assertEquals(27_000L, playbackClient.lastSeekAudioMs)

        controller.pause()
        assertEquals(1, playbackClient.pauseCount)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
    }

    @Test
    fun playAudioAt_same_active_track_seeks_without_recreating_stream() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playAudioAt(audioItem, positionMs = 0L)
        advanceUntilIdle()
        controller.handlePlaybackEvent(
            TtsPlaybackEvent.AudioProgress(positionMs = 5_000L, durationMs = 600_000L, isPlaying = true)
        )
        advanceUntilIdle()

        controller.playAudioAt(audioItem, positionMs = 120_000L)
        advanceUntilIdle()

        assertEquals(1, playbackClient.playAudioCallCount)
        assertEquals(120_000L, playbackClient.lastSeekAudioMs)
        assertEquals(120_000L, controller.state.value.currentAudioPositionMs)
    }

    @Test
    fun audioSnapshot_restores_items_bookmarks_and_speed() = runTest {
        val audioItem =
            TtsQueueItem(
                articleId = "ep1",
                title = "Podcast 1",
                feedName = "Show",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://cdn.example.com/ep1.mp3",
            )
        val encoded =
            Json.encodeToString(
                TtsQueueSnapshot(
                    mode = TtsQueueMode.Audio,
                    audioItems = listOf(audioItem),
                    audioCurrentArticleId = "ep1",
                    audioBookmarks =
                        listOf(
                            TtsPlaybackBookmark(articleId = "ep1", positionMs = 45_000L, durationMs = 300_000L)
                        ),
                    audioPlaybackSpeed = 1.25f,
                )
            )
        val decoded = Json.decodeFromString<TtsQueueSnapshot>(encoded)
        val snapshotStore = FakeSnapshotStore(decoded)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "ep1" to TtsQueuePlayableArticle(item = audioItem, htmlContent = ""),
                )
            )
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = FakePlaybackClient(),
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        advanceUntilIdle()

        assertEquals(TtsQueueMode.Audio, controller.state.value.mode)
        assertEquals(45_000L, controller.state.value.currentAudioPositionMs)
        assertEquals(300_000L, controller.state.value.currentAudioDurationMs)
        assertEquals(1.25f, controller.state.value.audioPlaybackSpeed)
    }

    @Test
    fun playNow_uses_repository_content_for_existing_article() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", html = "<p>db</p>", segmentCharCounts = listOf(10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(
            TtsQueueItem(
                articleId = "a",
                title = "title-a",
                feedName = "feed-a",
                htmlContent = "<p>inline</p>",
            )
        )
        advanceUntilIdle()

        assertEquals(listOf("<p>db</p>"), playbackClient.playedHtmlContents)
    }

    @Test
    fun commute_queue_is_separate_from_normal_queue_and_uses_summary_content() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository = FakeArticleRepository(mapOf("a" to playableArticle("a")))
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.enqueue(playableArticle("a").item)
        controller.replaceCommuteQueue(
            items =
                listOf(
                    TtsQueueItem(
                        articleId = "summary-a",
                        title = "summary-title",
                        feedName = "feed",
                        contentType = TtsQueueContentType.AiSummary,
                        summaryHtmlContent = "<p>summary</p>",
                    )
                ),
            meta = null,
        )
        controller.switchMode(TtsQueueMode.Commute)
        controller.resumeCurrent()
        advanceUntilIdle()

        assertEquals(TtsQueueMode.Commute, controller.state.value.mode)
        assertEquals(listOf("summary-a"), controller.state.value.items.map(TtsQueueItem::articleId))
        assertEquals(listOf("<p>summary</p>"), playbackClient.playedHtmlContents)

        controller.switchMode(TtsQueueMode.Normal)
        advanceUntilIdle()

        assertEquals(listOf("a"), controller.state.value.items.map(TtsQueueItem::articleId))
    }

    @Test
    fun commute_completion_marks_read_only_when_enabled() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository = FakeArticleRepository(emptyMap(), unreadArticleIds = setOf("summary-a"))
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
                markReadOnCommuteComplete = { true },
            )

        controller.replaceCommuteQueue(
            items =
                listOf(
                    TtsQueueItem(
                        articleId = "summary-a",
                        title = "summary-title",
                        feedName = "feed",
                        contentType = TtsQueueContentType.AiSummary,
                        summaryHtmlContent = "<p>summary</p>",
                    )
                ),
            meta = null,
        )
        controller.switchMode(TtsQueueMode.Commute)
        controller.resumeCurrent()
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals(listOf("summary-a"), repository.markedReadArticleIds)
    }

    @Test
    fun normal_full_article_completion_marks_read_when_article_is_unread() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository = FakeArticleRepository(mapOf("a" to playableArticle("a")))
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals(listOf("a"), repository.markedReadArticleIds)
    }

    @Test
    fun normal_full_article_completion_starts_next_article_without_waiting_mark_read_sync() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val markAsReadGate = CompletableDeferred<Unit>()
        val repository =
            FakeArticleRepository(
                articles =
                    mapOf(
                        "a" to playableArticle("a", segmentCharCounts = listOf(10)),
                        "b" to playableArticle("b", segmentCharCounts = listOf(10)),
                    ),
                markAsReadGate = markAsReadGate,
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        controller.enqueue(playableArticle("b").item)
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals("b", controller.state.value.currentArticleId)
        assertEquals(listOf("a", "b"), playbackClient.playedArticleIds)
        assertEquals(listOf("a"), repository.markedReadArticleIds)

        markAsReadGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("a"), repository.markedReadArticleIds)
    }

    @Test
    fun normal_full_article_completion_skips_mark_read_when_article_is_already_read() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository = FakeArticleRepository(mapOf("a" to playableArticle("a")), unreadArticleIds = emptySet())
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals(emptyList<String>(), repository.markedReadArticleIds)
    }

    @Test
    fun restore_resumes_playback_when_snapshot_was_playing() = runTest {
        val snapshotStore =
            FakeSnapshotStore(
                TtsQueueSnapshot(
                    articleIds = listOf("a"),
                    currentArticleId = "a",
                    wasPlaying = true,
                    currentSegmentIndex = 2,
                    currentSegmentCount = 4,
                )
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", html = "<p>db</p>", segmentCharCounts = listOf(10, 10, 10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        advanceUntilIdle()

        assertEquals(listOf("a"), playbackClient.playedArticleIds)
        assertEquals(listOf(2), playbackClient.playedStartSegmentIndices)
        assertEquals(TtsQueuePlaybackState.Reading, controller.state.value.playbackState)
    }

    @Test
    fun awaitRestore_completes_after_snapshot_state_is_loaded() = runTest {
        val snapshotStore =
            FakeSnapshotStore(
                TtsQueueSnapshot(
                    articleIds = listOf("a"),
                    currentArticleId = "a",
                    wasPlaying = false,
                )
            )
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.awaitRestore()
        advanceUntilIdle()

        assertTrue(controller.isRestoreCompleted)
        assertEquals("a", controller.state.value.currentArticleId)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
    }

    @Test
    fun progress_event_is_persisted_and_resume_continues_from_last_segment() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", html = "<p>db</p>", segmentCharCounts = listOf(10, 10, 10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 4))
        advanceUntilIdle()
        controller.stop()
        advanceUntilIdle()
        controller.resumeCurrent()
        advanceUntilIdle()

        assertEquals(listOf(0, 1), playbackClient.playedStartSegmentIndices)
        assertEquals(1, controller.state.value.currentSegmentIndex)
    }


    @Test
    fun pause_keeps_current_article_and_service_running() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val serviceLauncher = RecordingServiceLauncher()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = serviceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()
        controller.pause()
        advanceUntilIdle()

        assertEquals("a", controller.state.value.currentArticleId)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
        assertEquals(1, serviceLauncher.startCount)
        assertEquals(0, serviceLauncher.stopCount)
    }

    @Test
    fun skipToNextSegment_restarts_playback_from_next_segment() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()
        controller.skipToNextSegment()
        advanceUntilIdle()

        assertEquals(listOf(0, 1), playbackClient.playedStartSegmentIndices)
        assertEquals(1, controller.state.value.currentSegmentIndex)
    }

    @Test
    fun sleepTimer_stops_playback_after_selected_duration() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val serviceLauncher = RecordingServiceLauncher()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = serviceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()
        controller.setSleepTimer(TtsSleepTimerOption.FiveMinutes)

        advanceTimeBy((TtsSleepTimerOption.FiveMinutes.durationMs ?: 0L) + 1L)
        advanceUntilIdle()

        assertEquals(TtsSleepTimerOption.Off, controller.state.value.sleepTimer.option)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
        assertEquals(1, serviceLauncher.stopCount)
    }

    @Test
    fun sleepTimer_currentArticleEnd_stops_before_advancing_queue() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10)),
                    "b" to playableArticle("b", segmentCharCounts = listOf(10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val serviceLauncher = RecordingServiceLauncher()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = serviceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        controller.enqueue(playableArticle("b").item)
        advanceUntilIdle()
        controller.setSleepTimer(TtsSleepTimerOption.CurrentArticleEnd)
        advanceUntilIdle()

        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals("a", controller.state.value.currentArticleId)
        assertEquals(TtsSleepTimerOption.Off, controller.state.value.sleepTimer.option)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
        assertEquals(listOf("a"), playbackClient.playedArticleIds)
        assertEquals(1, serviceLauncher.stopCount)
    }

    @Test
    fun seekCurrent_restarts_playback_from_requested_segment() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", html = "<p>db</p>", segmentCharCounts = listOf(10, 10, 10, 10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()
        controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 5))
        advanceUntilIdle()

        controller.seekCurrent(segmentIndex = 3)
        advanceUntilIdle()

        assertEquals(listOf(0, 3), playbackClient.playedStartSegmentIndices)
        assertEquals(3, controller.state.value.currentSegmentIndex)
        assertEquals(5, controller.state.value.currentSegmentCount)
    }

    @Test
    fun skipToPrevious_wraps_from_first_item_to_last_item() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10)),
                    "b" to playableArticle("b", segmentCharCounts = listOf(10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        controller.enqueue(playableArticle("b").item)
        advanceUntilIdle()

        controller.skipToPrevious()
        advanceUntilIdle()

        assertEquals("b", controller.state.value.currentArticleId)
        assertEquals(listOf("a", "b"), playbackClient.playedArticleIds)
    }

    @Test
    fun skipToNext_wraps_from_last_item_to_first_item() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10)),
                    "b" to playableArticle("b", segmentCharCounts = listOf(10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        controller.enqueue(playableArticle("b").item)
        advanceUntilIdle()
        controller.playNow(playableArticle("b").item)
        advanceUntilIdle()

        controller.skipToNext()
        advanceUntilIdle()

        assertEquals("a", controller.state.value.currentArticleId)
        assertEquals(listOf("a", "b", "a"), playbackClient.playedArticleIds)
    }

    @Test
    fun ttsAndAudioPlaybackSpeedsAreIndependentAndPersisted() = runTest(UnconfinedTestDispatcher()) {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", segmentCharCounts = listOf(10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.setTtsPlaybackSpeed(1.5f)
        controller.setAudioPlaybackSpeed(1.25f)
        advanceUntilIdle()

        assertEquals(1.5f, controller.state.value.ttsPlaybackSpeed, 0.001f)
        assertEquals(1.25f, controller.audioQueueState.value.audioPlaybackSpeed, 0.001f)
        assertEquals(1.5f, snapshotStore.snapshot?.ttsPlaybackSpeed ?: 0f, 0.001f)
        assertEquals(1.25f, snapshotStore.snapshot?.audioPlaybackSpeed ?: 0f, 0.001f)
        assertEquals(1.5f, playbackClient.lastTtsSpeed ?: 0f, 0.001f)

        val restoredController =
            TtsQueueController(
                snapshotStore = FakeSnapshotStore(snapshotStore.snapshot),
                articleRepository = repository,
                playbackClient = FakePlaybackClient(),
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )
        restoredController.awaitRestore()
        assertEquals(1.5f, restoredController.state.value.ttsPlaybackSpeed, 0.001f)
        assertEquals(1.25f, restoredController.audioQueueState.value.audioPlaybackSpeed, 0.001f)
    }

    @Test
    fun completed_article_restarts_from_first_segment_when_played_again() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", html = "<p>a1</p>\n<p>a2</p>\n<p>a3</p>", segmentCharCounts = listOf(10, 10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()
        controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 3, total = 3))
        advanceUntilIdle()
        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()

        assertEquals(listOf(0, 0), playbackClient.playedStartSegmentIndices)
        assertEquals(0, controller.state.value.currentSegmentIndex)
    }

    @Test
    fun switching_articles_preserves_each_articles_bookmark() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository =
            FakeArticleRepository(
                mapOf(
                    "a" to playableArticle("a", html = "<p>a1</p>\n<p>a2</p>\n<p>a3</p>", segmentCharCounts = listOf(10, 10, 10)),
                    "b" to playableArticle("b", html = "<p>b1</p>\n<p>b2</p>", segmentCharCounts = listOf(10, 10)),
                )
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = NoOpServiceLauncher,
                coroutineScope = backgroundScope,
            )

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()
        controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 3))
        advanceUntilIdle()

        controller.playNow(playableArticle("b").item)
        advanceUntilIdle()
        controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 2))
        advanceUntilIdle()

        controller.playNow(playableArticle("a").item)
        advanceUntilIdle()

        assertEquals(listOf("a", "b", "a"), playbackClient.playedArticleIds)
        assertEquals(listOf(0, 0, 1), playbackClient.playedStartSegmentIndices)
        assertEquals(listOf("a", "b"), controller.state.value.items.map(TtsQueueItem::articleId))
    }

    @Test
    fun resolvePlayableHtmlContent_falls_back_to_short_description_then_title() {
        assertEquals(
            "<p>short</p>",
            resolvePlayableHtmlContent(
                rawDescription = "",
                shortDescription = "short",
                title = "title",
            ),
        )
        assertEquals(
            "<p>title</p>",
            resolvePlayableHtmlContent(
                rawDescription = "",
                shortDescription = "",
                title = "title",
            ),
        )
    }

    @Test
    fun resolvePlayableHtmlContent_strips_video_control_block_after_media_anchor() {
        val html =
            """
            <div>
              <p><img src="https://example.com/cover.jpg" alt="video cover" /></p>
              <p>已关注 关注 直播 分享 赞 关闭</p>
              <p>倍速播放中 0.5倍 1.0倍 超清 流畅</p>
              <p>视频详情</p>
              <p>真正的正文从这里开始。</p>
            </div>
            """.trimIndent()

        val resolved =
            resolvePlayableHtmlContent(
                rawDescription = html,
                shortDescription = "",
                title = "title",
            )

        assertTrue(resolved!!.contains("cover.jpg"))
        assertTrue(resolved.contains("真正的正文从这里开始"))
        assertTrue(!resolved.contains("倍速播放中"))
        assertTrue(!resolved.contains("视频详情"))
    }

    @Test
    fun stop_calls_playbackClient_stop_not_pause() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository = FakeArticleRepository(emptyMap())
        val playbackClient = FakePlaybackClient()
        val serviceLauncher = RecordingServiceLauncher()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = serviceLauncher,
                coroutineScope = backgroundScope,
            )

        val item =
            TtsQueueItem(
                articleId = "aud-stop",
                title = "Stop test",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/a.mp3",
            )
        controller.playAudioAt(item, 5_000L)
        advanceUntilIdle()
        val stopBefore = playbackClient.stopCount
        val pauseBefore = playbackClient.pauseCount

        controller.stop()
        advanceUntilIdle()

        assertEquals(stopBefore + 1, playbackClient.stopCount)
        assertEquals(pauseBefore, playbackClient.pauseCount)
    }

    @Test
    fun sleepTimer_currentArticleEnd_resets_audio_bookmark_before_stopping() = runTest {
        val snapshotStore = FakeSnapshotStore(null)
        val repository = FakeArticleRepository(emptyMap())
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = snapshotStore,
                articleRepository = repository,
                playbackClient = playbackClient,
                serviceLauncher = RecordingServiceLauncher(),
                coroutineScope = backgroundScope,
            )

        val item =
            TtsQueueItem(
                articleId = "aud-end",
                title = "End test",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/end.mp3",
            )
        controller.playAudioAt(item, 10_000L)
        advanceUntilIdle()
        controller.handlePlaybackEvent(
            TtsPlaybackEvent.AudioProgress(positionMs = 60_000L, durationMs = 60_000L, isPlaying = true)
        )
        controller.setSleepTimer(TtsSleepTimerOption.CurrentArticleEnd)
        controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
        advanceUntilIdle()

        assertEquals(0L, controller.state.value.bookmarks["aud-end"]?.positionMs)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
        assertEquals(TtsSleepTimerOption.Off, controller.state.value.sleepTimer.option)
    }

    @Test
    fun restore_preserves_standalone_audio_instead_of_auto_playing_first_queue_item() = runTest {
        val queuedItem =
            TtsQueueItem(
                articleId = "q1",
                title = "Queued",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/q1.mp3",
            )
        val standaloneItem =
            TtsQueueItem(
                articleId = "s1",
                title = "Standalone",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/s1.mp3",
            )
        val snapshot =
            TtsQueueSnapshot(
                mode = TtsQueueMode.Audio,
                wasPlaying = true,
                audioItems = listOf(queuedItem),
                audioCurrentArticleId = "s1",
                audioStandaloneCurrentItem = standaloneItem,
                audioBookmarks = listOf(TtsPlaybackBookmark(articleId = "s1", positionMs = 12_000L, durationMs = 60_000L)),
            )
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = FakeSnapshotStore(snapshot),
                articleRepository = FakeArticleRepository(emptyMap()),
                playbackClient = playbackClient,
                serviceLauncher = RecordingServiceLauncher(),
                coroutineScope = backgroundScope,
            )
        advanceUntilIdle()

        assertEquals("s1", controller.state.value.currentArticleId)
        assertEquals(standaloneItem, controller.state.value.standaloneCurrentItem)
        assertEquals(listOf("s1"), playbackClient.playedArticleIds)
        assertEquals(12_000L, playbackClient.lastPlayedAudioPositionMs)
    }

    @Test
    fun append_active_standalone_track_preserves_its_bookmark_and_playNow_clears_mismatched_standalone_bookmark() {
        val track1 =
            TtsQueueItem(
                articleId = "multi",
                title = "Track 1",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/1.mp3",
            )
        val track2 =
            TtsQueueItem(
                articleId = "multi",
                title = "Track 2",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/2.mp3",
            )
        val baseState =
            TtsQueueState(
                items = listOf(track1),
                currentArticleId = "multi",
                standaloneCurrentItem = track2,
                bookmarks = mapOf("multi" to TtsPlaybackBookmark("multi", positionMs = 42_000L, durationMs = 120_000L)),
                mode = TtsQueueMode.Audio,
            )

        val appended = TtsQueueReducer.append(baseState, track2)
        assertEquals(track2, appended.items.single())
        assertEquals(null, appended.standaloneCurrentItem)
        assertEquals(42_000L, appended.bookmarks["multi"]?.positionMs)

        val switched = TtsQueueReducer.playNow(baseState, track1)
        assertEquals(null, switched.standaloneCurrentItem)
        assertEquals(null, switched.bookmarks["multi"])
    }

    @Test
    fun playAudioAt_same_mode_keeps_active_timed_sleep_timer() = runTest {
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = FakeSnapshotStore(null),
                articleRepository = FakeArticleRepository(emptyMap()),
                playbackClient = playbackClient,
                serviceLauncher = RecordingServiceLauncher(),
                coroutineScope = backgroundScope,
            )
        val first =
            TtsQueueItem(
                articleId = "a1",
                title = "A1",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/a1.mp3",
            )
        val second =
            TtsQueueItem(
                articleId = "a2",
                title = "A2",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/a2.mp3",
            )
        controller.playAudioAt(first, 0L)
        advanceUntilIdle()
        controller.setSleepTimer(TtsSleepTimerOption.FiveMinutes)
        controller.playAudioAt(second, 0L)
        advanceUntilIdle()

        assertEquals(TtsSleepTimerOption.FiveMinutes, controller.state.value.sleepTimer.option)
        advanceTimeBy((TtsSleepTimerOption.FiveMinutes.durationMs ?: 0L) + 1L)
        advanceUntilIdle()
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
    }

    @Test
    fun playCurrentArticle_aborts_if_paused_while_repository_suspends() = runTest {
        val repoGate = CompletableDeferred<Unit>()
        val slowRepo =
            object : TtsQueueArticleRepository {
                override suspend fun get(item: TtsQueueItem): TtsQueuePlayableArticle? {
                    repoGate.await()
                    return TtsQueuePlayableArticle(item = item, htmlContent = "")
                }

                override suspend fun getById(articleId: String): TtsQueuePlayableArticle? = null
                override suspend fun isUnread(articleId: String): Boolean = false
                override suspend fun markAsRead(articleId: String) = Unit
                override fun observeIsStarred(articleId: String): Flow<Boolean> = flowOf(false)
                override suspend fun markAsStarred(articleId: String, isStarred: Boolean) = Unit
            }
        val playbackClient = FakePlaybackClient()
        val controller =
            TtsQueueController(
                snapshotStore = FakeSnapshotStore(null),
                articleRepository = slowRepo,
                playbackClient = playbackClient,
                serviceLauncher = RecordingServiceLauncher(),
                coroutineScope = backgroundScope,
            )
        val item =
            TtsQueueItem(
                articleId = "slow-audio",
                title = "Slow",
                feedName = "feed",
                contentType = TtsQueueContentType.EmbeddedAudio,
                audioUrl = "https://example.com/slow.mp3",
            )
        controller.playAudioAt(item, 0L)
        controller.pause()
        repoGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(0, playbackClient.playAudioCallCount)
        assertEquals(TtsQueuePlaybackState.Idle, controller.state.value.playbackState)
    }

    @Test
    fun dailyBriefMode_isIsolatedFromCommute_preservesBookmarksOnReplace_restoresAndNeverMarksRead() =
        runTest(UnconfinedTestDispatcher()) {
            val brief1Id = "${DAILY_BRIEF_TTS_ID_PREFIX}acc=1|g=|f=|flt=1|q=|d=2026-12-26"
            val brief2Id = "${DAILY_BRIEF_TTS_ID_PREFIX}acc=1|g=|f=|flt=1|q=|d=2026-12-25"
            val brief1 =
                TtsQueueItem(
                    articleId = brief1Id,
                    title = "AI 每日简报 · 2026-12-26",
                    feedName = "全部未读",
                    contentType = TtsQueueContentType.DailyBrief,
                    summaryHtmlContent = "<p>brief 1</p>",
                )
            val brief2 =
                TtsQueueItem(
                    articleId = brief2Id,
                    title = "AI 每日简报 · 2026-12-25",
                    feedName = "全部未读",
                    contentType = TtsQueueContentType.DailyBrief,
                    summaryHtmlContent = "<p>brief 2</p>",
                )
            val commuteItem =
                TtsQueueItem(
                    articleId = "c1",
                    title = "Commute 1",
                    feedName = "Feed C",
                    contentType = TtsQueueContentType.AiSummary,
                    summaryHtmlContent = "<p>summary</p>",
                )
            val repository =
                FakeArticleRepository(
                    mapOf(
                        brief1Id to
                            TtsQueuePlayableArticle(
                                item = brief1,
                                htmlContent = "<p>brief 1</p>",
                                segmentCharCounts = listOf(10, 12, 14),
                            ),
                        brief2Id to
                            TtsQueuePlayableArticle(
                                item = brief2,
                                htmlContent = "<p>brief 2</p>",
                                segmentCharCounts = listOf(8, 9),
                            ),
                        "c1" to
                            TtsQueuePlayableArticle(
                                item = commuteItem,
                                htmlContent = "<p>summary</p>",
                                segmentCharCounts = listOf(10),
                            ),
                    )
                )
            val snapshotStore = FakeSnapshotStore(null)
            val playbackClient = FakePlaybackClient()
            val controller =
                TtsQueueController(
                    snapshotStore = snapshotStore,
                    articleRepository = repository,
                    playbackClient = playbackClient,
                    serviceLauncher = NoOpServiceLauncher,
                    coroutineScope = backgroundScope,
                    markReadOnCommuteComplete = { true },
                )

            controller.playNow(brief1, TtsQueueMode.DailyBrief)
            advanceUntilIdle()
            controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 3))
            controller.setTtsPlaybackSpeed(1.5f)
            advanceUntilIdle()

            assertEquals(TtsQueueMode.DailyBrief, controller.state.value.mode)
            assertEquals(1.5f, controller.state.value.ttsPlaybackSpeed, 0.001f)
            assertEquals(1, controller.state.value.currentSegmentIndex)

            // Updating commute queue must not clear or disturb daily brief queue.
            controller.replaceCommuteQueue(listOf(commuteItem), meta = null)
            advanceUntilIdle()
            assertEquals(listOf(brief1Id), controller.state.value.items.map(TtsQueueItem::articleId))

            // Replacing daily brief queue keeps matching bookmark & current item & speed.
            controller.replaceDailyBriefQueue(listOf(brief2, brief1))
            advanceUntilIdle()
            assertEquals(
                listOf(brief2Id, brief1Id),
                controller.state.value.items.map(TtsQueueItem::articleId),
            )
            assertEquals(brief1Id, controller.state.value.currentArticleId)
            assertEquals(1, controller.state.value.bookmarks[brief1Id]?.segmentIndex)
            assertEquals(1.5f, controller.state.value.ttsPlaybackSpeed, 0.001f)

            // Snapshot restores DailyBrief mode, items, current id, and bookmarks cleanly.
            val savedSnapshot = requireNotNull(snapshotStore.snapshot)
            val restoredController =
                TtsQueueController(
                    snapshotStore = FakeSnapshotStore(savedSnapshot),
                    articleRepository = repository,
                    playbackClient = FakePlaybackClient(),
                    serviceLauncher = NoOpServiceLauncher,
                    coroutineScope = backgroundScope,
                )
            restoredController.awaitRestore()
            assertEquals(TtsQueueMode.DailyBrief, restoredController.state.value.mode)
            assertEquals(
                listOf(brief2Id, brief1Id),
                restoredController.state.value.items.map(TtsQueueItem::articleId),
            )
            assertEquals(brief1Id, restoredController.state.value.currentArticleId)
            assertEquals(1, restoredController.state.value.bookmarks[brief1Id]?.segmentIndex)
            assertEquals(1.5f, restoredController.state.value.ttsPlaybackSpeed, 0.001f)

            // Completing a daily brief must never mark anything as read, yet emits completedArticleIds.
            controller.resumeCurrent()
            advanceUntilIdle()
            val completedIds = mutableListOf<String>()
            val collectJob =
                backgroundScope.launch {
                    controller.completedArticleIds.collect { completedIds += it }
                }
            controller.handlePlaybackEvent(TtsPlaybackEvent.Completed)
            advanceUntilIdle()
            collectJob.cancel()
            assertTrue(repository.markedReadArticleIds.isEmpty())
            assertEquals(listOf(brief1Id), completedIds)
        }

    @Test
    fun regeneratedDailyBrief_replacesContentClearsBookmarkAndGuardsStarAndCommuteSpeed() =
        runTest(UnconfinedTestDispatcher()) {
            val briefId = "${DAILY_BRIEF_TTS_ID_PREFIX}acc=1|g=|f=|flt=1|q=|d=2026-12-27"
            val briefV1 =
                TtsQueueItem(
                    articleId = briefId,
                    title = "12月27日 · 旧版总览",
                    feedName = "全部未读",
                    contentType = TtsQueueContentType.DailyBrief,
                    summaryHtmlContent = "<p>旧版内容第一段</p><p>旧版内容第二段</p>",
                )
            val briefV2 =
                briefV1.copy(
                    title = "12月27日 · 新版总览",
                    summaryHtmlContent = "<p>全新生成的内容</p>",
                )
            val commuteItem =
                TtsQueueItem(
                    articleId = "commute-1",
                    title = "Commute",
                    feedName = "Feed",
                    contentType = TtsQueueContentType.AiSummary,
                    summaryHtmlContent = "<p>commute summary</p>",
                )
            val repository =
                object : TtsQueueArticleRepository {
                    override suspend fun get(item: TtsQueueItem): TtsQueuePlayableArticle =
                        TtsQueuePlayableArticle(
                            item = item,
                            htmlContent = item.summaryHtmlContent.orEmpty(),
                            segmentCharCounts = listOf(10, 10),
                        )

                    override suspend fun getById(articleId: String): TtsQueuePlayableArticle? = null
                    override suspend fun isUnread(articleId: String): Boolean = false
                    override suspend fun markAsRead(articleId: String) {}
                    override fun observeIsStarred(articleId: String): kotlinx.coroutines.flow.Flow<Boolean> =
                        kotlinx.coroutines.flow.flowOf(false)
                    override suspend fun markAsStarred(articleId: String, isStarred: Boolean) {}
                }
            val playbackClient = FakePlaybackClient()
            val controller =
                TtsQueueController(
                    snapshotStore = FakeSnapshotStore(null),
                    articleRepository = repository,
                    playbackClient = playbackClient,
                    serviceLauncher = NoOpServiceLauncher,
                    coroutineScope = backgroundScope,
                )

            // Set commute speed first, then switch to DailyBrief and play V1.
            controller.switchMode(TtsQueueMode.Commute)
            controller.setTtsPlaybackSpeed(1.5f)
            controller.playNow(briefV1, TtsQueueMode.DailyBrief)
            advanceUntilIdle()
            controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 2))
            assertEquals(1, controller.state.value.currentSegmentIndex)

            // toggleCurrentStarred must no-op for DailyBrief items.
            controller.toggleCurrentStarred()
            assertEquals(false, controller.state.value.currentItemStarred)

            // Replacing commute queue while DailyBrief is reading must not stop DailyBrief or reset commute speed.
            val stopsBeforeCommuteReplace = playbackClient.stopCount
            controller.replaceCommuteQueue(listOf(commuteItem), meta = null)
            advanceUntilIdle()
            assertEquals(stopsBeforeCommuteReplace, playbackClient.stopCount)
            assertEquals(TtsQueuePlaybackState.Reading, controller.state.value.playbackState)

            // Playing regenerated briefV2 with same articleId must replace content and reset bookmark to 0.
            controller.playNow(briefV2, TtsQueueMode.DailyBrief)
            advanceUntilIdle()
            assertEquals("12月27日 · 新版总览", controller.state.value.currentItem?.title)
            assertEquals("<p>全新生成的内容</p>", controller.state.value.currentItem?.summaryHtmlContent)
            assertEquals(0, controller.state.value.currentSegmentIndex)

            // replaceDailyBriefQueue clears bookmark if content changed, keeps if unchanged.
            controller.handlePlaybackEvent(TtsPlaybackEvent.Progress(current = 2, total = 2))
            assertEquals(1, controller.state.value.bookmarks[briefId]?.segmentIndex)
            controller.replaceDailyBriefQueue(listOf(briefV2))
            assertEquals(1, controller.state.value.bookmarks[briefId]?.segmentIndex)
            controller.replaceDailyBriefQueue(listOf(briefV2.copy(summaryHtmlContent = "<p>V3</p>")))
            assertNull(controller.state.value.bookmarks[briefId])

            // Commute mode still kept its 1.5f speed after replaceCommuteQueue.
            controller.switchMode(TtsQueueMode.Commute)
            assertEquals(1.5f, controller.state.value.ttsPlaybackSpeed, 0.001f)
        }

    private fun playableArticle(
        id: String,
        html: String = "<p>$id</p>",
        segmentCharCounts: List<Int> = listOf(10),
    ) =
        TtsQueuePlayableArticle(
            item =
                TtsQueueItem(
                    articleId = id,
                    title = "title-$id",
                    feedName = "feed-$id",
                ),
            htmlContent = html,
            segmentCharCounts = segmentCharCounts,
        )
}

private class FakeSnapshotStore(
    initialSnapshot: TtsQueueSnapshot?,
) : TtsQueueSnapshotStore {
    private var snapshotValue: TtsQueueSnapshot? = initialSnapshot
    val snapshot: TtsQueueSnapshot?
        get() = snapshotValue

    override suspend fun readSnapshot(): TtsQueueSnapshot? = snapshotValue

    override suspend fun writeSnapshot(snapshot: TtsQueueSnapshot?) {
        snapshotValue = snapshot
    }
}

private class FakeArticleRepository(
    private val articles: Map<String, TtsQueuePlayableArticle>,
    unreadArticleIds: Set<String> = articles.keys,
    private val markAsReadGate: CompletableDeferred<Unit>? = null,
) : TtsQueueArticleRepository {
    val markedReadArticleIds = mutableListOf<String>()
    private val unreadArticleIds = unreadArticleIds.toMutableSet()

    override suspend fun get(item: TtsQueueItem): TtsQueuePlayableArticle? {
        if (item.contentType == TtsQueueContentType.EmbeddedAudio) {
            return articles[item.articleId] ?: TtsQueuePlayableArticle(item = item, htmlContent = "")
        }
        if (item.contentType == TtsQueueContentType.AiSummary) {
            val html = item.summaryHtmlContent ?: return null
            return TtsQueuePlayableArticle(
                item = item,
                htmlContent = html,
                segmentCharCounts = listOf(10),
            )
        }
        return articles[item.articleId]
    }

    override suspend fun getById(articleId: String): TtsQueuePlayableArticle? = articles[articleId]

    override suspend fun isUnread(articleId: String): Boolean = articleId in unreadArticleIds

    override suspend fun markAsRead(articleId: String) {
        markedReadArticleIds += articleId
        markAsReadGate?.await()
        unreadArticleIds.remove(articleId)
    }

    override fun observeIsStarred(articleId: String): Flow<Boolean> = flowOf(false)

    override suspend fun markAsStarred(articleId: String, isStarred: Boolean) = Unit
}

private class FakePlaybackClient : TtsQueuePlaybackClient {
    private val _events = MutableSharedFlow<TtsPlaybackEvent>(replay = 1, extraBufferCapacity = 1)
    val playedArticleIds = mutableListOf<String>()
    val playedHtmlContents = mutableListOf<String>()
    val playedStartSegmentIndices = mutableListOf<Int>()
    var playAudioCallCount: Int = 0
    var lastPlayedAudioPositionMs: Long? = null
    var lastPlayedAudioSpeed: Float? = null
    var lastSeekAudioMs: Long? = null
    var lastTtsSpeed: Float? = null
    var pauseCount: Int = 0
    var stopCount: Int = 0

    override val events: Flow<TtsPlaybackEvent> = _events

    override suspend fun play(article: TtsQueuePlayableArticle, startSegmentIndex: Int) {
        playedArticleIds += article.item.articleId
        playedHtmlContents += article.htmlContent
        playedStartSegmentIndices += startSegmentIndex
    }

    override suspend fun playAudio(
        article: TtsQueuePlayableArticle,
        startPositionMs: Long,
        speed: Float,
    ) {
        playAudioCallCount += 1
        playedArticleIds += article.item.articleId
        lastPlayedAudioPositionMs = startPositionMs
        lastPlayedAudioSpeed = speed
    }

    override fun pause() {
        pauseCount += 1
    }

    override fun seekAudio(positionMs: Long) {
        lastSeekAudioMs = positionMs
    }

    override fun setTtsSpeed(speed: Float) {
        lastTtsSpeed = speed
    }

    override fun stop() {
        stopCount += 1
    }
}

private object NoOpServiceLauncher : TtsPlaybackServiceLauncher {
    override fun startService() = Unit
    override fun stopService() = Unit
}

private class RecordingServiceLauncher : TtsPlaybackServiceLauncher {
    var startCount: Int = 0
    var stopCount: Int = 0

    override fun startService() {
        startCount += 1
    }

    override fun stopService() {
        stopCount += 1
    }
}
