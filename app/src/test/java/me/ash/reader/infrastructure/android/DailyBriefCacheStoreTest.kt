package me.ash.reader.infrastructure.android

import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.repository.buildDailyBriefCacheKey
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyBriefCacheStoreTest {

    private fun record(
        filterIndex: Int,
        dayKey: String,
        generatedAtMillis: Long,
        dateMillis: Long = generatedAtMillis,
    ): DailyBriefRecord =
        DailyBriefRecord(
            cacheKey = buildDailyBriefCacheKey(1, null, null, filterIndex, null, dayKey),
            dayKey = dayKey,
            dateMillis = dateMillis,
            scopeLabel = if (filterIndex == 1) "全部未读" else "全部",
            generatedAtMillis = generatedAtMillis,
            totalArticleCount = 10,
            analyzedArticleCount = 10,
            headline = "headline $dayKey",
            topics = emptyList(),
            sourceArticles = emptyList(),
        )

    @Test
    fun pruneExpired_respectsSeparateGlobalAndUnreadRetentionAndSpecialValues() {
        val dayMs = 86_400_000L
        val now = 100 * dayMs
        val globalRecent = record(filterIndex = 2, dayKey = "2026-12-20", generatedAtMillis = now - 20 * dayMs)
        val globalOld = record(filterIndex = 2, dayKey = "2026-11-01", generatedAtMillis = now - 40 * dayMs)
        val unreadRecent = record(filterIndex = 1, dayKey = "2026-12-25", generatedAtMillis = now - 5 * dayMs)
        val unreadExpired = record(filterIndex = 1, dayKey = "2026-12-10", generatedAtMillis = now - 10 * dayMs)
        val freshlyGeneratedOldDate =
            record(
                filterIndex = 1,
                dayKey = "2026-10-01",
                generatedAtMillis = now - 1 * dayMs,
                dateMillis = now - 80 * dayMs,
            )

        val all = listOf(globalRecent, globalOld, unreadRecent, unreadExpired, freshlyGeneratedOldDate)

        // Default: global 30d, unread 7d
        val defaultPruned =
            DailyBriefCacheCodec.pruneExpired(
                records = all,
                nowMillis = now,
                globalRetentionDays = 30,
                unreadRetentionDays = 7,
            )
        assertEquals(
            listOf(globalRecent.cacheKey, unreadRecent.cacheKey, freshlyGeneratedOldDate.cacheKey),
            defaultPruned.map { it.cacheKey },
        )

        // Unread follows global (-1), global 30d
        val followGlobal =
            DailyBriefCacheCodec.pruneExpired(
                records = all,
                nowMillis = now,
                globalRetentionDays = 30,
                unreadRetentionDays = -1,
            )
        assertEquals(
            listOf(
                globalRecent.cacheKey,
                unreadRecent.cacheKey,
                unreadExpired.cacheKey,
                freshlyGeneratedOldDate.cacheKey,
            ),
            followGlobal.map { it.cacheKey },
        )

        // Global forever (0), unread follows global (-1)
        val forever =
            DailyBriefCacheCodec.pruneExpired(
                records = all,
                nowMillis = now,
                globalRetentionDays = 0,
                unreadRetentionDays = -1,
            )
        assertEquals(all.size, forever.size)

        // Max entries cap enforced
        val capped =
            DailyBriefCacheCodec.pruneExpired(
                records = all,
                nowMillis = now,
                globalRetentionDays = 0,
                unreadRetentionDays = -1,
                maxEntries = 2,
            )
        assertEquals(2, capped.size)
    }

    @Test
    fun codec_defaultsIsReadFalseForLegacyJsonAndRoundTripsTrue() {
        val legacyJson =
            """[{"cacheKey":"acc=1|g=|f=|flt=2|q=|d=2026-12-27","dayKey":"2026-12-27","dateMillis":1000,"scopeLabel":"全部","generatedAtMillis":1000,"totalArticleCount":2,"analyzedArticleCount":2,"headline":"h","topics":[],"sourceArticles":[]}]"""
        val decoded = DailyBriefCacheCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        assertEquals(false, decoded.first().isRead)

        val readRecord = decoded.first().copy(isRead = true)
        val reDecoded = DailyBriefCacheCodec.decode(DailyBriefCacheCodec.encode(listOf(readRecord)))
        assertEquals(true, reDecoded.first().isRead)
    }

    @Test
    fun upsertUnboundedThenPrune_doesNotEvictValidRecordBehindExpiredOnes() {
        val dayMs = 86_400_000L
        val now = 100 * dayMs
        val expiredUnread = record(filterIndex = 1, dayKey = "2026-12-01", generatedAtMillis = now - 20 * dayMs)
        val validGlobal = record(filterIndex = 2, dayKey = "2026-12-20", generatedAtMillis = now - 5 * dayMs)
        val newlyInserted = record(filterIndex = 2, dayKey = "2026-12-27", generatedAtMillis = now)

        val upserted =
            DailyBriefCacheCodec.upsert(
                existing = listOf(expiredUnread, validGlobal),
                record = newlyInserted,
                maxEntries = Int.MAX_VALUE,
            )
        val pruned =
            DailyBriefCacheCodec.pruneExpired(
                records = upserted,
                nowMillis = now,
                globalRetentionDays = 30,
                unreadRetentionDays = 7,
                maxEntries = 2,
            )
        assertEquals(listOf(newlyInserted.cacheKey, validGlobal.cacheKey), pruned.map { it.cacheKey })
    }
}
