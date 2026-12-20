package me.ash.reader.domain.service

import me.ash.reader.domain.model.account.Account
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.ArchivedArticleRetentionCandidate
import me.ash.reader.domain.repository.ArticleRetentionCandidate
import me.ash.reader.domain.repository.ArticleUnreadDateCandidate
import me.ash.reader.infrastructure.preference.AutoMarkReadPreference
import me.ash.reader.infrastructure.preference.KeepArchivedPreference
import me.ash.reader.infrastructure.preference.MaxArticlesPerFeedPreference

data class EffectiveRetentionPolicy(
    val keepArchived: KeepArchivedPreference,
    val autoMarkRead: AutoMarkReadPreference,
    val maxArticlesPerFeed: MaxArticlesPerFeedPreference,
)

fun Long?.toKeepArchivedOverride(): KeepArchivedPreference? =
    this?.let { raw -> KeepArchivedPreference.values.find { it.value == raw } }

fun Long?.toAutoMarkReadOverride(): AutoMarkReadPreference? =
    this?.let { raw -> AutoMarkReadPreference.values.find { it.value == raw } }

fun Int?.toMaxArticlesPerFeedOverride(): MaxArticlesPerFeedPreference? =
    this?.let { raw -> MaxArticlesPerFeedPreference.values.find { it.value == raw } }

fun resolveEffectiveRetentionPolicy(
    account: Account,
    group: Group? = null,
    feed: Feed? = null,
): EffectiveRetentionPolicy =
    EffectiveRetentionPolicy(
        keepArchived =
            feed?.keepArchivedOverrideMillis.toKeepArchivedOverride()
                ?: group?.keepArchivedOverrideMillis.toKeepArchivedOverride()
                ?: account.keepArchived,
        autoMarkRead =
            feed?.autoMarkReadOverrideMillis.toAutoMarkReadOverride()
                ?: group?.autoMarkReadOverrideMillis.toAutoMarkReadOverride()
                ?: account.autoMarkRead,
        maxArticlesPerFeed =
            feed?.maxArticlesPerFeedOverride.toMaxArticlesPerFeedOverride()
                ?: group?.maxArticlesPerFeedOverride.toMaxArticlesPerFeedOverride()
                ?: account.maxArticlesPerFeed,
    )

fun buildRetentionPolicyMapByFeedId(
    account: Account,
    groups: List<Group>,
    feeds: List<Feed>,
): Map<String, EffectiveRetentionPolicy> {
    val groupById = groups.associateBy { it.id }
    return feeds.associate { feed ->
        feed.id to resolveEffectiveRetentionPolicy(account, groupById[feed.groupId], feed)
    }
}

fun computeLongestEffectiveKeepArchivedMillis(
    account: Account,
    groups: List<Group>,
    feeds: List<Feed>,
): Long {
    val effectiveValues =
        if (feeds.isEmpty()) {
            listOf(account.keepArchived.value)
        } else {
            val groupById = groups.associateBy { it.id }
            feeds.map { feed ->
                resolveEffectiveRetentionPolicy(account, groupById[feed.groupId], feed)
                    .keepArchived
                    .value
            }
        }
    return if (effectiveValues.any { it == KeepArchivedPreference.Always.value }) {
        KeepArchivedPreference.Always.value
    } else {
        effectiveValues.maxOrNull() ?: account.keepArchived.value
    }
}

internal fun selectExpiredUnreadIds(
    candidates: List<ArticleUnreadDateCandidate>,
    policyByFeedId: Map<String, EffectiveRetentionPolicy>,
    fallbackPolicy: EffectiveRetentionPolicy,
    nowMillis: Long,
): List<String> =
    candidates.mapNotNull { candidate ->
        val autoMarkRead = (policyByFeedId[candidate.feedId] ?: fallbackPolicy).autoMarkRead
        if (autoMarkRead == AutoMarkReadPreference.Never) return@mapNotNull null
        if (candidate.date.time < nowMillis - autoMarkRead.value) candidate.id else null
    }

internal fun selectExpiredArchivedCandidates(
    candidates: List<ArchivedArticleRetentionCandidate>,
    policyByFeedId: Map<String, EffectiveRetentionPolicy>,
    fallbackPolicy: EffectiveRetentionPolicy,
    nowMillis: Long,
): List<ArchivedArticleRetentionCandidate> =
    candidates.filter { candidate ->
        val keepArchived = (policyByFeedId[candidate.feedId] ?: fallbackPolicy).keepArchived
        if (keepArchived == KeepArchivedPreference.Always) return@filter false
        val updatedAt = candidate.updateAt ?: return@filter false
        updatedAt.time < nowMillis - keepArchived.value
    }

internal fun selectOverflowRetentionCandidatesByFeed(
    candidates: List<ArticleRetentionCandidate>,
    policyByFeedId: Map<String, EffectiveRetentionPolicy>,
    fallbackPolicy: EffectiveRetentionPolicy,
): List<ArticleRetentionCandidate> {
    if (candidates.isEmpty()) return emptyList()
    return candidates
        .groupBy { it.feedId }
        .flatMap { (feedId, feedArticles) ->
            val maxPerFeed =
                (policyByFeedId[feedId] ?: fallbackPolicy).maxArticlesPerFeed.value
            if (maxPerFeed <= 0 || feedArticles.size <= maxPerFeed) {
                emptyList()
            } else {
                feedArticles.drop(maxPerFeed)
            }
        }
}
