package me.ash.reader.domain.service

import java.util.Date
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.FeedDiagnosticsArticleStats
import me.ash.reader.infrastructure.android.FeedSyncErrorRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedDiagnosticsServiceTest {

    private val dayMs = 24L * 60L * 60L * 1000L

    @Test
    fun buildFeedDiagnosticsReport_classifiesFeedsAccurately() {
        val now = 200L * dayMs
        val group = Group(id = "g1", name = "Tech", accountId = 1)
        val noisyFeed = Feed(id = "f-noisy", name = "Car Flash", url = "https://a.com", groupId = "g1", accountId = 1)
        val gemFeed = Feed(id = "f-gem", name = "Deep Eng", url = "https://b.com", groupId = "g1", accountId = 1)
        val staleFeed = Feed(id = "f-stale", name = "Old Blog", url = "https://c.com", groupId = "g1", accountId = 1)
        val errorFeed = Feed(id = "f-err", name = "Broken RSS", url = "https://d.com", groupId = "g1", accountId = 1)

        val stats =
            listOf(
                FeedDiagnosticsArticleStats(
                    feedId = "f-noisy",
                    totalArticles = 120,
                    unreadArticles = 115,
                    recent30dCount = 100,
                    recent30dReadCount = 5,
                    recent7dCount = 28,
                    lastArticleDate = Date(now - dayMs),
                    scoredCount = 10,
                    avgValueScore = 2.1,
                    highValueCount = 0,
                    lowValueCount = 8,
                ),
                FeedDiagnosticsArticleStats(
                    feedId = "f-gem",
                    totalArticles = 12,
                    unreadArticles = 2,
                    recent30dCount = 8,
                    recent30dReadCount = 6,
                    recent7dCount = 2,
                    lastArticleDate = Date(now - 2 * dayMs),
                    scoredCount = 6,
                    avgValueScore = 4.6,
                    highValueCount = 6,
                    lowValueCount = 0,
                ),
                FeedDiagnosticsArticleStats(
                    feedId = "f-stale",
                    totalArticles = 5,
                    unreadArticles = 0,
                    recent30dCount = 0,
                    recent30dReadCount = 0,
                    recent7dCount = 0,
                    lastArticleDate = Date(now - 65 * dayMs),
                    scoredCount = 0,
                    avgValueScore = null,
                    highValueCount = 0,
                    lowValueCount = 0,
                ),
            )

        val errors =
            mapOf(
                "f-err" to
                    FeedSyncErrorRecord(
                        accountId = 1,
                        feedId = "f-err",
                        consecutiveFailures = 4,
                        lastFailedAtMillis = now - 1000L,
                        lastErrorMessage = "HTTP 404 Not Found",
                    )
            )

        val report =
            buildFeedDiagnosticsReport(
                feeds = listOf(noisyFeed, gemFeed, staleFeed, errorFeed),
                groups = listOf(group),
                stats = stats,
                syncErrors = errors,
                nowMillis = now,
            )

        assertEquals(4, report.totalFeeds)
        assertEquals(1, report.highVolumeCount)
        assertEquals(1, report.lowEngagementCount)
        assertEquals(1, report.highValueCount)
        assertEquals(2, report.staleCount) // f-stale (65d) + f-err (0 articles)
        assertEquals(1, report.syncErrorCount)

        val noisy = report.filterBy(FeedDiagnosticCategory.HIGH_VOLUME).single()
        assertEquals("f-noisy", noisy.feed.id)
        assertTrue(noisy.isLowEngagementOrLowValue)
        assertFalse(noisy.isHighValueGem)

        val gem = report.filterBy(FeedDiagnosticCategory.HIGH_VALUE).single()
        assertEquals("f-gem", gem.feed.id)

        val err = report.filterBy(FeedDiagnosticCategory.SYNC_ERROR).single()
        assertEquals("f-err", err.feed.id)
        assertEquals(4, err.syncError?.consecutiveFailures)
    }
}
