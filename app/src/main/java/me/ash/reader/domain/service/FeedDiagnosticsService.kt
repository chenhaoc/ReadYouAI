package me.ash.reader.domain.service

import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FeedDiagnosticsArticleStats
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.infrastructure.android.FeedSyncErrorRecord
import me.ash.reader.infrastructure.android.FeedSyncErrorStore
import me.ash.reader.infrastructure.di.IODispatcher

enum class FeedDiagnosticCategory {
    ALL,
    HIGH_VOLUME,
    LOW_ENGAGEMENT,
    HIGH_VALUE,
    STALE,
    SYNC_ERROR,
}

data class FeedDiagnosticItem(
    val feed: Feed,
    val groupName: String,
    val totalArticles: Int,
    val unreadArticles: Int,
    val recent30dCount: Int,
    val recent30dReadCount: Int,
    val recent7dCount: Int,
    val avgPerDay7d: Double,
    val readRate30d: Double?,
    val lastArticleDate: Date?,
    val daysSinceLastArticle: Int?,
    val scoredCount: Int,
    val avgValueScore: Double?,
    val highValueCount: Int,
    val lowValueCount: Int,
    val syncError: FeedSyncErrorRecord?,
    val isHighVolume: Boolean,
    val isLowEngagementOrLowValue: Boolean,
    val isHighValueGem: Boolean,
    val isStale: Boolean,
    val hasSyncError: Boolean,
)

data class FeedDiagnosticsReport(
    val items: List<FeedDiagnosticItem> = emptyList(),
) {
    val totalFeeds: Int
        get() = items.size

    val highVolumeCount: Int
        get() = items.count { it.isHighVolume }

    val lowEngagementCount: Int
        get() = items.count { it.isLowEngagementOrLowValue }

    val highValueCount: Int
        get() = items.count { it.isHighValueGem }

    val staleCount: Int
        get() = items.count { it.isStale }

    val syncErrorCount: Int
        get() = items.count { it.hasSyncError }

    fun filterBy(category: FeedDiagnosticCategory): List<FeedDiagnosticItem> =
        when (category) {
            FeedDiagnosticCategory.ALL ->
                items.sortedWith(
                    compareByDescending<FeedDiagnosticItem> { it.hasSyncError }
                        .thenByDescending { it.isHighVolume }
                        .thenByDescending { it.recent30dCount }
                        .thenBy { it.feed.name.lowercase() }
                )
            FeedDiagnosticCategory.HIGH_VOLUME ->
                items
                    .filter { it.isHighVolume }
                    .sortedWith(
                        compareByDescending<FeedDiagnosticItem> { it.recent30dCount }
                            .thenByDescending { it.unreadArticles }
                    )
            FeedDiagnosticCategory.LOW_ENGAGEMENT ->
                items
                    .filter { it.isLowEngagementOrLowValue }
                    .sortedWith(
                        compareBy<FeedDiagnosticItem> { it.avgValueScore ?: 99.0 }
                            .thenBy { it.readRate30d ?: 1.0 }
                            .thenByDescending { it.recent30dCount }
                    )
            FeedDiagnosticCategory.HIGH_VALUE ->
                items
                    .filter { it.isHighValueGem }
                    .sortedWith(
                        compareByDescending<FeedDiagnosticItem> { it.avgValueScore ?: 0.0 }
                            .thenByDescending { it.highValueCount }
                    )
            FeedDiagnosticCategory.STALE ->
                items
                    .filter { it.isStale }
                    .sortedByDescending { it.daysSinceLastArticle ?: Int.MAX_VALUE }
            FeedDiagnosticCategory.SYNC_ERROR ->
                items
                    .filter { it.hasSyncError }
                    .sortedWith(
                        compareByDescending<FeedDiagnosticItem> {
                            it.syncError?.consecutiveFailures ?: 0
                        }.thenByDescending { it.syncError?.lastFailedAtMillis ?: 0L }
                    )
        }
}

@Singleton
class FeedDiagnosticsService
@Inject
constructor(
    private val accountService: AccountService,
    private val feedDao: FeedDao,
    private val groupDao: GroupDao,
    private val articleDao: ArticleDao,
    private val feedSyncErrorStore: FeedSyncErrorStore,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun inspectCurrentAccount(
        nowMillis: Long = System.currentTimeMillis(),
    ): FeedDiagnosticsReport =
        withContext(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            val feeds = feedDao.queryAll(accountId)
            val groups = groupDao.queryAll(accountId)
            val thirtyDaysAgo = Date(nowMillis - 30L * DAY_MILLIS)
            val sevenDaysAgo = Date(nowMillis - 7L * DAY_MILLIS)
            val stats = articleDao.queryFeedDiagnosticsStats(accountId, thirtyDaysAgo, sevenDaysAgo)
            val syncErrors = feedSyncErrorStore.loadForAccount(accountId)
            buildFeedDiagnosticsReport(
                feeds = feeds,
                groups = groups,
                stats = stats,
                syncErrors = syncErrors,
                nowMillis = nowMillis,
            )
        }

    suspend fun clearSyncErrors() =
        withContext(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            feedSyncErrorStore.clearAllForAccount(accountId)
        }

    companion object {
        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }
}

private const val DIAGNOSTIC_DAY_MILLIS = 24L * 60L * 60L * 1000L

internal fun buildFeedDiagnosticsReport(
    feeds: List<Feed>,
    groups: List<Group>,
    stats: List<FeedDiagnosticsArticleStats>,
    syncErrors: Map<String, FeedSyncErrorRecord>,
    nowMillis: Long = System.currentTimeMillis(),
): FeedDiagnosticsReport {
    val groupNameById = groups.associate { it.id to it.name }
    val statsByFeedId = stats.associateBy { it.feedId }

    val items =
        feeds.map { feed ->
            val st = statsByFeedId[feed.id]
            val totalArticles = st?.totalArticles ?: 0
            val unreadArticles = st?.unreadArticles ?: 0
            val recent30dCount = st?.recent30dCount ?: 0
            val recent30dReadCount = st?.recent30dReadCount ?: 0
            val recent7dCount = st?.recent7dCount ?: 0
            val avgPerDay7d = recent7dCount / 7.0
            val readRate30d =
                if (recent30dCount > 0) recent30dReadCount.toDouble() / recent30dCount else null
            val lastDate = st?.lastArticleDate
            val daysSinceLast =
                lastDate?.let { ((nowMillis - it.time).coerceAtLeast(0L) / DIAGNOSTIC_DAY_MILLIS).toInt() }
            val scoredCount = st?.scoredCount ?: 0
            val avgValueScore = st?.avgValueScore
            val highValueCount = st?.highValueCount ?: 0
            val lowValueCount = st?.lowValueCount ?: 0
            val syncError = syncErrors[feed.id]

            val isHighVolume =
                avgPerDay7d >= 3.0 || recent30dCount >= 40 || unreadArticles >= 50
            val isLowEngagementOrLowValue =
                (recent30dCount >= 10 && (readRate30d ?: 1.0) < 0.15) ||
                    (scoredCount >= 3 && (avgValueScore ?: 5.0) < 2.8)
            val isHighValueGem = scoredCount >= 2 && (avgValueScore ?: 0.0) >= 3.8
            val isStale = totalArticles == 0 || (daysSinceLast != null && daysSinceLast >= 30)
            val hasSyncError = syncError != null

            FeedDiagnosticItem(
                feed = feed,
                groupName = groupNameById[feed.groupId].orEmpty(),
                totalArticles = totalArticles,
                unreadArticles = unreadArticles,
                recent30dCount = recent30dCount,
                recent30dReadCount = recent30dReadCount,
                recent7dCount = recent7dCount,
                avgPerDay7d = avgPerDay7d,
                readRate30d = readRate30d,
                lastArticleDate = lastDate,
                daysSinceLastArticle = daysSinceLast,
                scoredCount = scoredCount,
                avgValueScore = avgValueScore,
                highValueCount = highValueCount,
                lowValueCount = lowValueCount,
                syncError = syncError,
                isHighVolume = isHighVolume,
                isLowEngagementOrLowValue = isLowEngagementOrLowValue,
                isHighValueGem = isHighValueGem,
                isStale = isStale,
                hasSyncError = hasSyncError,
            )
        }

    return FeedDiagnosticsReport(items = items)
}
