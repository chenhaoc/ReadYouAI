package me.ash.reader.infrastructure.android

import me.ash.reader.domain.model.ai.DailyBriefRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyBriefCacheCodecTest {

    private fun record(key: String, headline: String = "H-$key") =
        DailyBriefRecord(
            cacheKey = key,
            dayKey = "2026-12-26",
            dateMillis = 1000L,
            scopeLabel = "All",
            generatedAtMillis = 2000L,
            totalArticleCount = 5,
            analyzedArticleCount = 5,
            headline = headline,
            topics = emptyList(),
            sourceArticles = emptyList(),
        )

    @Test
    fun upsert_movesExistingToFrontAndEnforcesMaxEntries() {
        var list = emptyList<DailyBriefRecord>()
        repeat(35) { i ->
            list = DailyBriefCacheCodec.upsert(list, record("k-$i"), maxEntries = 30)
        }
        assertEquals(30, list.size)
        assertEquals("k-34", list.first().cacheKey)
        assertNull(DailyBriefCacheCodec.find(list, "k-0"))

        list = DailyBriefCacheCodec.upsert(list, record("k-10", "Updated"), maxEntries = 30)
        assertEquals(30, list.size)
        assertEquals("k-10", list.first().cacheKey)
        assertEquals("Updated", list.first().headline)
    }

    @Test
    fun encodeAndDecode_roundTripAndRecoverFromCorruptJson() {
        val original = listOf(record("a"), record("b"))
        val encoded = DailyBriefCacheCodec.encode(original)
        assertEquals(original, DailyBriefCacheCodec.decode(encoded))
        assertTrue(DailyBriefCacheCodec.decode("{broken").isEmpty())
        assertTrue(DailyBriefCacheCodec.decode(null).isEmpty())
    }
}
