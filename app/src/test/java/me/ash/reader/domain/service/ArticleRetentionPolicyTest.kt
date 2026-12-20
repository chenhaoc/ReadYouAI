package me.ash.reader.domain.service

import java.util.Date
import me.ash.reader.domain.model.account.Account
import me.ash.reader.domain.model.account.AccountType
import me.ash.reader.domain.model.account.AutoMarkReadConverters
import me.ash.reader.domain.model.account.KeepArchivedConverters
import me.ash.reader.domain.model.account.MaxArticlesPerFeedConverters
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.ArchivedArticleRetentionCandidate
import me.ash.reader.domain.repository.ArticleRetentionCandidate
import me.ash.reader.domain.repository.ArticleUnreadDateCandidate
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

    @Test
    fun resolveEffectiveRetentionPolicy_applies_feed_over_group_over_account_including_zero_overrides() {
        val account =
            Account(
                id = 1,
                name = "FreshRSS",
                type = AccountType.FreshRSS,
                keepArchived = KeepArchivedPreference.For1Month,
                autoMarkRead = AutoMarkReadPreference.For2Weeks,
                maxArticlesPerFeed = MaxArticlesPerFeedPreference.Max100,
            )
        val group =
            Group(
                id = "g-flash",
                name = "Flash",
                accountId = 1,
                keepArchivedOverrideMillis = KeepArchivedPreference.For1Week.value,
                autoMarkReadOverrideMillis = AutoMarkReadPreference.For2Days.value,
                maxArticlesPerFeedOverride = MaxArticlesPerFeedPreference.Max500.value,
            )
        val inheritedFeed =
            Feed(
                id = "f-inherited",
                name = "Flash A",
                url = "https://example.com/a",
                groupId = "g-flash",
                accountId = 1,
            )
        val explicitZeroOverrideFeed =
            Feed(
                id = "f-keep-all",
                name = "Deep Interview",
                url = "https://example.com/deep",
                groupId = "g-flash",
                accountId = 1,
                keepArchivedOverrideMillis = KeepArchivedPreference.Always.value,
                autoMarkReadOverrideMillis = AutoMarkReadPreference.Never.value,
                maxArticlesPerFeedOverride = MaxArticlesPerFeedPreference.Unlimited.value,
            )

        val accountPolicy = resolveEffectiveRetentionPolicy(account)
        assertEquals(KeepArchivedPreference.For1Month, accountPolicy.keepArchived)
        assertEquals(AutoMarkReadPreference.For2Weeks, accountPolicy.autoMarkRead)
        assertEquals(MaxArticlesPerFeedPreference.Max100, accountPolicy.maxArticlesPerFeed)

        val groupPolicy = resolveEffectiveRetentionPolicy(account, group, inheritedFeed)
        assertEquals(KeepArchivedPreference.For1Week, groupPolicy.keepArchived)
        assertEquals(AutoMarkReadPreference.For2Days, groupPolicy.autoMarkRead)
        assertEquals(MaxArticlesPerFeedPreference.Max500, groupPolicy.maxArticlesPerFeed)

        val overridePolicy = resolveEffectiveRetentionPolicy(account, group, explicitZeroOverrideFeed)
        assertEquals(KeepArchivedPreference.Always, overridePolicy.keepArchived)
        assertEquals(AutoMarkReadPreference.Never, overridePolicy.autoMarkRead)
        assertEquals(MaxArticlesPerFeedPreference.Unlimited, overridePolicy.maxArticlesPerFeed)
    }

    @Test
    fun computeLongestEffectiveKeepArchivedMillis_returns_always_if_any_feed_is_always_else_max() {
        val account =
            Account(
                id = 1,
                name = "FreshRSS",
                type = AccountType.FreshRSS,
                keepArchived = KeepArchivedPreference.For1Week,
            )
        val group =
            Group(
                id = "g-long",
                name = "Long",
                accountId = 1,
                keepArchivedOverrideMillis = KeepArchivedPreference.For3Months.value,
            )
        val feedLong =
            Feed(id = "f1", name = "F1", url = "u1", groupId = "g-long", accountId = 1)
        val feedShort =
            Feed(
                id = "f2",
                name = "F2",
                url = "u2",
                groupId = "g-long",
                accountId = 1,
                keepArchivedOverrideMillis = KeepArchivedPreference.For1Day.value,
            )
        val feedAlways =
            Feed(
                id = "f3",
                name = "F3",
                url = "u3",
                groupId = "g-long",
                accountId = 1,
                keepArchivedOverrideMillis = KeepArchivedPreference.Always.value,
            )

        assertEquals(
            KeepArchivedPreference.For3Months.value,
            computeLongestEffectiveKeepArchivedMillis(account, listOf(group), listOf(feedLong, feedShort)),
        )
        assertEquals(
            KeepArchivedPreference.Always.value,
            computeLongestEffectiveKeepArchivedMillis(account, listOf(group), listOf(feedLong, feedAlways)),
        )
    }

    @Test
    fun perFeedSelectors_apply_different_policies_for_flash_and_deep_feeds() {
        val now = 1_760_000_000_000L
        val fallback =
            EffectiveRetentionPolicy(
                keepArchived = KeepArchivedPreference.For1Month,
                autoMarkRead = AutoMarkReadPreference.For2Weeks,
                maxArticlesPerFeed = MaxArticlesPerFeedPreference.Max100,
            )
        val flashPolicy =
            EffectiveRetentionPolicy(
                keepArchived = KeepArchivedPreference.For3Days,
                autoMarkRead = AutoMarkReadPreference.For1Day,
                maxArticlesPerFeed = MaxArticlesPerFeedPreference.Max20,
            )
        val deepPolicy =
            EffectiveRetentionPolicy(
                keepArchived = KeepArchivedPreference.Always,
                autoMarkRead = AutoMarkReadPreference.Never,
                maxArticlesPerFeed = MaxArticlesPerFeedPreference.Max200,
            )
        val policyMap = mapOf("flash" to flashPolicy, "deep" to deepPolicy)

        val expiredUnread =
            selectExpiredUnreadIds(
                candidates =
                    listOf(
                        ArticleUnreadDateCandidate("u-flash-old", "flash", Date(now - 2 * 86_400_000L)),
                        ArticleUnreadDateCandidate("u-flash-new", "flash", Date(now - 3_600_000L)),
                        ArticleUnreadDateCandidate("u-deep-old", "deep", Date(now - 90 * 86_400_000L)),
                    ),
                policyByFeedId = policyMap,
                fallbackPolicy = fallback,
                nowMillis = now,
            )
        assertEquals(listOf("u-flash-old"), expiredUnread)

        val expiredArchived =
            selectExpiredArchivedCandidates(
                candidates =
                    listOf(
                        ArchivedArticleRetentionCandidate("a-flash-old", "flash", "l1", Date(now - 5 * 86_400_000L)),
                        ArchivedArticleRetentionCandidate("a-flash-new", "flash", "l2", Date(now - 86_400_000L)),
                        ArchivedArticleRetentionCandidate("a-just-auto-archived", "flash", "l2b", Date(now)),
                        ArchivedArticleRetentionCandidate("a-deep-old", "deep", "l3", Date(now - 365 * 86_400_000L)),
                    ),
                policyByFeedId = policyMap,
                fallbackPolicy = fallback,
                nowMillis = now,
            )
        assertEquals(listOf("a-flash-old"), expiredArchived.map { it.id })

        val smallMap =
            mapOf(
                "flash" to flashPolicy.copy(maxArticlesPerFeed = MaxArticlesPerFeedPreference.Max20),
                "deep" to deepPolicy.copy(maxArticlesPerFeed = MaxArticlesPerFeedPreference.Unlimited),
            )
        val candidates =
            (1..23).map { candidate("fl-$it", "flash", isUnread = it > 20) } +
                (1..25).map { candidate("dp-$it", "deep", isUnread = false) }
        val overflow = selectOverflowRetentionCandidatesByFeed(candidates, smallMap, fallback)
        assertEquals(listOf("fl-21", "fl-22", "fl-23"), overflow.map { it.id })
    }

    private fun candidate(id: String, feedId: String, isUnread: Boolean) =
        ArticleRetentionCandidate(
            id = id,
            feedId = feedId,
            link = "https://example.com/$id",
            isUnread = isUnread,
        )
}
