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

    @Test
    fun decode_automaticallyRepairsCachedRawJsonFallbackBrief() {
        val broken =
            DailyBriefRecord(
                cacheKey = "k-raw-json",
                dayKey = "2027-01-02",
                dateMillis = 1000L,
                scopeLabel = "All",
                generatedAtMillis = 2000L,
                totalArticleCount = 1,
                analyzedArticleCount = 1,
                headline = "",
                topics = emptyList(),
                sourceArticles =
                    listOf(
                        me.ash.reader.domain.model.ai.DailyBriefSourceArticle(
                            articleId = "art-1",
                            title = "Title 1",
                            feedName = "Feed 1",
                            link = "https://example.com/1",
                            publishedAtMillis = 1000L,
                        )
                    ),
                rawFallbackMarkdown =
                    """{"headline":"缓存恢复总览","topics":[{"title":"主题"A"","summary":"内容","articleIndices":[1]}]}""",
            )
        val encoded = DailyBriefCacheCodec.encode(listOf(broken))
        val decoded = DailyBriefCacheCodec.decode(encoded)

        assertEquals(1, decoded.size)
        assertEquals("缓存恢复总览", decoded.first().headline)
        assertEquals(1, decoded.first().topics.size)
        assertEquals("主题\"A\"", decoded.first().topics.first().title)
        assertEquals(listOf("art-1"), decoded.first().topics.first().articleIds)
        assertNull(decoded.first().rawFallbackMarkdown)
    }
}
