package me.ash.reader.infrastructure.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaPlaybackProgressCacheTest {

    @Test
    fun recordsValidProgressAndIgnoresTinyInitialPositions() {
        val cache = MediaPlaybackProgressCache(maxEntries = 10)

        assertFalse(cache.record("a1", "https://example.com/1.mp3", positionMs = 2_000L, durationMs = 120_000L, nowMillis = 1L))
        assertEquals(0L, cache.getPositionMs("a1", "https://example.com/1.mp3"))

        assertTrue(cache.record("a1", "https://example.com/1.mp3", positionMs = 45_000L, durationMs = 120_000L, nowMillis = 2L))
        val entry = cache.getEntry("a1", "https://example.com/1.mp3")
        assertNotNull(entry)
        assertEquals(45_000L, entry?.positionMs)
        assertEquals(120_000L, entry?.durationMs)
    }

    @Test
    fun clearsProgressNearCompletionByRatioOrTail() {
        val cache = MediaPlaybackProgressCache(maxEntries = 10)

        assertTrue(cache.record("a1", "https://example.com/1.mp3", positionMs = 50_000L, durationMs = 100_000L, nowMillis = 1L))
        assertTrue(cache.record("a1", "https://example.com/1.mp3", positionMs = 96_000L, durationMs = 100_000L, nowMillis = 2L))
        assertNull(cache.getEntry("a1", "https://example.com/1.mp3"))

        assertTrue(cache.record("a2", "https://example.com/2.mp3", positionMs = 20_000L, durationMs = 60_000L, nowMillis = 3L))
        assertTrue(cache.record("a2", "https://example.com/2.mp3", positionMs = 52_000L, durationMs = 60_000L, nowMillis = 4L))
        assertNull(cache.getEntry("a2", "https://example.com/2.mp3"))
    }

    @Test
    fun evictsOldestEntriesBeyondMaxEntries() {
        val cache = MediaPlaybackProgressCache(maxEntries = 2)

        cache.record("a1", "https://example.com/1.mp3", positionMs = 10_000L, durationMs = 100_000L, nowMillis = 10L)
        cache.record("a2", "https://example.com/2.mp3", positionMs = 20_000L, durationMs = 100_000L, nowMillis = 20L)
        cache.record("a3", "https://example.com/3.mp3", positionMs = 30_000L, durationMs = 100_000L, nowMillis = 30L)

        assertNull(cache.getEntry("a1", "https://example.com/1.mp3"))
        assertEquals(20_000L, cache.getPositionMs("a2", "https://example.com/2.mp3"))
        assertEquals(30_000L, cache.getPositionMs("a3", "https://example.com/3.mp3"))
    }

    @Test
    fun clearsExistingProgressWhenSeekingBackBelowMinResumeThreshold() {
        val cache = MediaPlaybackProgressCache(maxEntries = 10)

        assertTrue(cache.record("a1", "https://example.com/1.mp3", positionMs = 45_000L, durationMs = 120_000L, nowMillis = 1L))
        assertTrue(cache.record("a1", "https://example.com/1.mp3", positionMs = 0L, durationMs = 120_000L, nowMillis = 2L))
        assertNull(cache.getEntry("a1", "https://example.com/1.mp3"))
        assertFalse(cache.record("a1", "https://example.com/1.mp3", positionMs = 1_000L, durationMs = 120_000L, nowMillis = 3L))
    }
}
