package me.ash.reader.domain.service

import me.ash.reader.domain.model.account.AutoMarkReadConverters
import me.ash.reader.domain.model.account.KeepArchivedConverters
import me.ash.reader.domain.model.account.MaxArticlesPerFeedConverters
import me.ash.reader.domain.repository.ArticleRetentionCandidate
import me.ash.reader.infrastructure.preference.AutoMarkReadPreference
import me.ash.reader.infrastructure.preference.KeepArchivedPreference
import me.ash.reader.infrastructure.preference.MaxArticlesPerFeedPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleRetentionPolicyTest {

    @Test
    fun selectOverflowRetentionCandidates_keeps_newest_n_per_feed_and_returns_overflow() {
        val candidates =
            listOf(
                candidate("f1-1", "f1", isUnread = true),
                candidate("f1-2", "f1", isUnread = false),
                candidate("f1-3", "f1", isUnread = true),
                candidate("f1-4", "f1", isUnread = false),
                candidate("f2-1", "f2", isUnread = true),
                candidate("f2-2", "f2", isUnread = false),
                candidate("f3-1", "f3", isUnread = false),
                candidate("f3-2", "f3", isUnread = true),
                candidate("f3-3", "f3", isUnread = true),
            )

        val overflow = selectOverflowRetentionCandidates(candidates, maxPerFeed = 2)

        assertEquals(listOf("f1-3", "f1-4", "f3-3"), overflow.map { it.id })
        assertEquals(listOf("f1-3", "f3-3"), overflow.filter { it.isUnread }.map { it.id })
    }

    @Test
    fun selectOverflowRetentionCandidates_returns_empty_when_unlimited() {
        val candidates =
            listOf(
                candidate("f1-1", "f1", isUnread = true),
                candidate("f1-2", "f1", isUnread = false),
            )

        assertTrue(selectOverflowRetentionCandidates(candidates, maxPerFeed = 0).isEmpty())
        assertTrue(selectOverflowRetentionCandidates(candidates, maxPerFeed = -1).isEmpty())
    }

    @Test
    fun preferenceConverters_round_trip_and_fallback_to_defaults() {
        val keepConverters = KeepArchivedConverters()
        assertEquals(
            KeepArchivedPreference.For6Months,
            keepConverters.toKeepArchived(keepConverters.fromKeepArchived(KeepArchivedPreference.For6Months)),
        )
        assertEquals(
            KeepArchivedPreference.For1Year,
            keepConverters.toKeepArchived(keepConverters.fromKeepArchived(KeepArchivedPreference.For1Year)),
        )
        assertEquals(KeepArchivedPreference.default, keepConverters.toKeepArchived(999L))

        val autoMarkConverters = AutoMarkReadConverters()
        assertEquals(
            AutoMarkReadPreference.For2Weeks,
            autoMarkConverters.toAutoMarkRead(autoMarkConverters.fromAutoMarkRead(AutoMarkReadPreference.For2Weeks)),
        )
        assertEquals(
            AutoMarkReadPreference.For3Months,
            autoMarkConverters.toAutoMarkRead(autoMarkConverters.fromAutoMarkRead(AutoMarkReadPreference.For3Months)),
        )
        assertEquals(AutoMarkReadPreference.default, autoMarkConverters.toAutoMarkRead(-42L))

        val maxConverters = MaxArticlesPerFeedConverters()
        assertEquals(
            MaxArticlesPerFeedPreference.Max200,
            maxConverters.toMaxArticlesPerFeed(maxConverters.fromMaxArticlesPerFeed(MaxArticlesPerFeedPreference.Max200)),
        )
        assertEquals(
            MaxArticlesPerFeedPreference.Max2000,
            maxConverters.toMaxArticlesPerFeed(maxConverters.fromMaxArticlesPerFeed(MaxArticlesPerFeedPreference.Max2000)),
        )
        assertEquals(MaxArticlesPerFeedPreference.default, maxConverters.toMaxArticlesPerFeed(123))
    }

    private fun candidate(id: String, feedId: String, isUnread: Boolean) =
        ArticleRetentionCandidate(
            id = id,
            feedId = feedId,
            link = "https://example.com/$id",
            isUnread = isUnread,
        )
}
