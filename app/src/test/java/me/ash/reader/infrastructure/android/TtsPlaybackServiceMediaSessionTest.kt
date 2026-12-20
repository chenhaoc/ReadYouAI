package me.ash.reader.infrastructure.android

import android.support.v4.media.session.PlaybackStateCompat
import me.ash.reader.infrastructure.android.ttsqueue.TtsPlaybackBookmark
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueMode
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueuePlaybackState
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsPlaybackServiceMediaSessionTest {

    @Test
    fun queueWithCurrentArticle_keeps_headset_transport_actions_available() {
        val state =
            TtsQueueState(
                items = listOf(queueItem("a")),
                currentArticleId = "a",
                playbackState = TtsQueuePlaybackState.Idle,
            )

        val actions = state.supportedMediaSessionActions()

        assertTrue(state.hasActiveMediaSession())
        assertEquals(PlaybackStateCompat.STATE_PAUSED, state.toMediaSessionPlaybackState())
        assertTrue(actions and PlaybackStateCompat.ACTION_PLAY != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_PAUSE != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_PLAY_PAUSE != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS != 0L)
        assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT != 0L)
    }

    @Test
    fun playingQueue_reports_playing_state_for_media_session() {
        val state =
            TtsQueueState(
                items = listOf(queueItem("a")),
                currentArticleId = "a",
                playbackState = TtsQueuePlaybackState.Reading,
            )

        assertTrue(state.isPlaying())
        assertEquals(PlaybackStateCompat.STATE_PLAYING, state.toMediaSessionPlaybackState())
    }

    @Test
    fun emptyQueue_releases_media_session_state() {
        val state = TtsQueueState()

        assertFalse(state.hasActiveMediaSession())
        assertEquals(PlaybackStateCompat.STATE_STOPPED, state.toMediaSessionPlaybackState())
    }

    @Test
    fun audioMode_reports_buffering_and_real_position_and_duration() {
        val state =
            TtsQueueState(
                items =
                    listOf(
                        TtsQueueItem(
                            articleId = "ep1",
                            title = "Episode 1",
                            feedName = "Podcast",
                            contentType = TtsQueueContentType.EmbeddedAudio,
                            audioUrl = "https://cdn.example.com/ep1.mp3",
                        )
                    ),
                currentArticleId = "ep1",
                mode = TtsQueueMode.Audio,
                playbackState = TtsQueuePlaybackState.Preparing,
                bookmarks =
                    mapOf(
                        "ep1" to TtsPlaybackBookmark(articleId = "ep1", positionMs = 90_000L, durationMs = 3_600_000L)
                    ),
            )

        assertEquals(PlaybackStateCompat.STATE_BUFFERING, state.toMediaSessionPlaybackState())
        assertEquals(90_000L, state.resolvedMediaSessionPositionMs())
        assertEquals(3_600_000L, state.resolvedMediaSessionDurationMs())
    }

    private fun queueItem(id: String) =
        TtsQueueItem(
            articleId = id,
            title = "title-$id",
            feedName = "feed-$id",
        )
}
