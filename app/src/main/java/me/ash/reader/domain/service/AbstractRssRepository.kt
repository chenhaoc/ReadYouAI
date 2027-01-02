package me.ash.reader.domain.service

import android.util.Log
import androidx.paging.PagingSource
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.rometools.rome.feed.synd.SyndFeed
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber
import me.ash.reader.domain.model.account.Account
import me.ash.reader.domain.model.article.ArchivedArticle
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.model.group.GroupWithFeed
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.ArticleRetentionCandidate
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.repository.escapeSqlLikePattern
import me.ash.reader.infrastructure.android.NotificationHelper
import me.ash.reader.infrastructure.preference.AutoMarkReadPreference
import me.ash.reader.infrastructure.preference.KeepArchivedPreference
import me.ash.reader.infrastructure.preference.MaxArticlesPerFeedPreference
import me.ash.reader.infrastructure.preference.SyncIntervalPreference
import me.ash.reader.infrastructure.rss.RssHelper
import me.ash.reader.ui.ext.decodeHTML
import me.ash.reader.ui.ext.spacerDollar

abstract class AbstractRssRepository(
    private val articleDao: ArticleDao,
    private val groupDao: GroupDao,
    private val feedDao: FeedDao,
    private val workManager: WorkManager,
    private val rssHelper: RssHelper,
    private val notificationHelper: NotificationHelper,
    private val dispatcherIO: CoroutineDispatcher,
    private val dispatcherDefault: CoroutineDispatcher,
    private val accountService: AccountService,
) {

    open val importSubscription: Boolean = true
    open val addSubscription: Boolean = true
    open val moveSubscription: Boolean = true
    open val deleteSubscription: Boolean = true
    open val updateSubscription: Boolean = true

    open suspend fun validCredentials(account: Account): Boolean = true

    open suspend fun clearAuthorization() {}

    open suspend fun subscribe(
        feedLink: String,
        searchedFeed: SyndFeed,
        groupId: String,
        isNotification: Boolean,
        isFullContent: Boolean,
        isBrowser: Boolean,
        isTranslationEnabled: Boolean = false,
        isAutoTranslate: Boolean = false,
        isAutoSummary: Boolean = false,
    ) {
        val accountId = accountService.getCurrentAccountId()
        val feed =
            Feed(
                id = accountId.spacerDollar(UUID.randomUUID().toString()),
                name = searchedFeed.title.decodeHTML()!!,
                url = feedLink,
                groupId = groupId,
                accountId = accountId,
                icon = searchedFeed.icon?.link,
                isBrowser = isBrowser,
                isNotification = isNotification,
                isFullContent = isFullContent,
                isTranslationEnabled = isTranslationEnabled,
                isAutoTranslate = isAutoTranslate,
                isAutoSummary = isAutoSummary,
            )
        val articles =
            searchedFeed.entries.map { rssHelper.buildArticleFromSyndEntry(feed, accountId, it) }
        feedDao.insert(feed)
        articleDao.insertList(articles.map { it.copy(feedId = feed.id) })
    }

    open suspend fun addGroup(destFeed: Feed?, newGroupName: String): String {
        accountService.getCurrentAccountId().let { accountId ->
            return accountId.spacerDollar(UUID.randomUUID().toString()).also {
                groupDao.insert(Group(id = it, name = newGroupName, accountId = accountId))
            }
        }
    }

    abstract suspend fun sync(
        accountId: Int,
        feedId: String?,
        groupId: String?,
        syncRunId: String,
    ): ListenableWorker.Result

    open suspend fun markAsRead(
        groupId: String?,
        feedId: String?,
        articleId: String?,
        before: Date?,
        isUnread: Boolean,
    ) {
        val accountId = accountService.getCurrentAccountId()
        when {
            groupId != null -> {
                articleDao.markAllAsReadByGroupId(
                    accountId = accountId,
                    groupId = groupId,
                    isUnread = isUnread,
                    before = before ?: Date(Long.MAX_VALUE),
                )
            }

            feedId != null -> {
                articleDao.markAllAsReadByFeedId(
                    accountId = accountId,
                    feedId = feedId,
                    isUnread = isUnread,
                    before = before ?: Date(Long.MAX_VALUE),
                )
            }

            articleId != null -> {
                articleDao.markAsReadByArticleId(accountId, articleId, isUnread)
            }

            else -> {
                articleDao.markAllAsRead(accountId, isUnread, before ?: Date(Long.MAX_VALUE))
            }
        }
    }

    open suspend fun batchMarkAsRead(articleIds: Set<String>, isUnread: Boolean) {
        val accountId = accountService.getCurrentAccountId()
        articleIds
            .takeIf { it.isNotEmpty() }
            ?.chunked(500)
            ?.forEachIndexed { index, it ->
                articleDao.markAsReadByIdSet(accountId, it.toSet(), isUnread)
            }
    }

    open suspend fun syncReadStatus(
        articleIds: Set<String>,
        isUnread: Boolean,
        accountId: Int = accountService.getCurrentAccountId(),
    ): Set<String> {
        /* no-op */
        return emptySet()
    }

    open suspend fun markAsStarred(articleId: String, isStarred: Boolean) {
        val accountId = accountService.getCurrentAccountId()
        articleDao.markAsStarredByArticleId(accountId, articleId, isStarred)
    }

    private suspend fun insertArchivedArticlesDedup(items: List<ArchivedArticle>) {
        if (items.isEmpty()) return
        val nonNullIds = items.mapNotNull { it.articleId }.toSet()
        val existingIds =
            if (nonNullIds.isNotEmpty()) {
                feedDao.queryExistingArchivedArticleIds(nonNullIds).toSet()
            } else {
                emptySet()
            }
        val toInsert =
            items
                .filter { it.articleId == null || it.articleId !in existingIds }
                .distinctBy { it.articleId?.let { id -> "${it.feedId}:$id" } ?: it }
        if (toInsert.isNotEmpty()) {
            feedDao.insertArchivedArticles(toInsert)
        }
    }

    suspend fun applyRetentionPolicies(
        accountId: Int = accountService.getCurrentAccountId(),
    ): List<String> {
        val currentAccount = accountService.getAccountById(accountId) ?: return emptyList()
        val nowMillis = System.currentTimeMillis()
        val groups = groupDao.queryAll(accountId)
        val feeds = feedDao.queryAll(accountId)
        val fallbackPolicy = resolveEffectiveRetentionPolicy(currentAccount)
        val policyByFeedId = buildRetentionPolicyMapByFeedId(currentAccount, groups, feeds)
        val allPolicies = policyByFeedId.values + fallbackPolicy
        val deletedIds = linkedSetOf<String>()

        // 1. Auto-archive (mark read) non-starred unread articles older than effective age.
        if (allPolicies.any { it.autoMarkRead != AutoMarkReadPreference.Never }) {
            val unreadCandidates = articleDao.queryUnreadNonStarredDateCandidates(accountId)
            val expiredUnreadIds =
                selectExpiredUnreadIds(
                    candidates = unreadCandidates,
                    policyByFeedId = policyByFeedId,
                    fallbackPolicy = fallbackPolicy,
                    nowMillis = nowMillis,
                )
            if (expiredUnreadIds.isNotEmpty()) {
                val archiveTimestamp = Date(nowMillis)
                expiredUnreadIds.chunked(RETENTION_DB_CHUNK_SIZE).forEach { chunk ->
                    articleDao.markAutoArchivedByIdSet(accountId, chunk.toSet(), archiveTimestamp)
                }
                try {
                    syncReadStatus(
                        articleIds = expiredUnreadIds.toSet(),
                        isUnread = false,
                        accountId = accountId,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Failed to sync auto-archived read status for accountId=%d", accountId)
                }
            }
        }

        // 2. Delete archived (read, non-starred) articles older than effective keepArchived.
        if (allPolicies.any { it.keepArchived != KeepArchivedPreference.Always }) {
            val archivedCandidates = articleDao.queryArchivedRetentionCandidates(accountId)
            val expiredArchived =
                selectExpiredArchivedCandidates(
                    candidates = archivedCandidates,
                    policyByFeedId = policyByFeedId,
                    fallbackPolicy = fallbackPolicy,
                    nowMillis = nowMillis,
                )
            if (expiredArchived.isNotEmpty()) {
                expiredArchived.chunked(RETENTION_DB_CHUNK_SIZE).forEach { chunk ->
                    val chunkIds = chunk.map { it.id }.toSet()
                    val eligibleIds = articleDao.queryEligibleArchivedIds(accountId, chunkIds).toSet()
                    if (eligibleIds.isNotEmpty()) {
                        articleDao.deleteArchivedByIdSet(accountId, eligibleIds)
                        val deletedChunk = chunk.filter { it.id in eligibleIds }
                        insertArchivedArticlesDedup(
                            deletedChunk.map {
                                ArchivedArticle(feedId = it.feedId, link = it.link, articleId = it.id)
                            }
                        )
                        deletedChunk.forEach { deletedIds += it.id }
                    }
                }
            }
        }

        // 3. Cap total non-starred articles retained locally per feed (newest first).
        if (allPolicies.any { it.maxArticlesPerFeed != MaxArticlesPerFeedPreference.Unlimited }) {
            val candidates = articleDao.queryNonStarredRetentionCandidates(accountId)
            val overflow =
                selectOverflowRetentionCandidatesByFeed(
                    candidates = candidates,
                    policyByFeedId = policyByFeedId,
                    fallbackPolicy = fallbackPolicy,
                )
            if (overflow.isNotEmpty()) {
                val unreadOverflowIds = overflow.filter { it.isUnread }.map { it.id }
                if (unreadOverflowIds.isNotEmpty()) {
                    unreadOverflowIds.chunked(RETENTION_DB_CHUNK_SIZE).forEach { chunk ->
                        articleDao.markAsReadByIdSet(accountId, chunk.toSet(), isUnread = false)
                    }
                    try {
                        syncReadStatus(
                            articleIds = unreadOverflowIds.toSet(),
                            isUnread = false,
                            accountId = accountId,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to sync overflow read status for accountId=%d", accountId)
                    }
                }
                overflow.chunked(RETENTION_DB_CHUNK_SIZE).forEach { chunk ->
                    val chunkIds = chunk.map { it.id }.toSet()
                    val eligibleIds = articleDao.queryEligibleNonStarredIds(accountId, chunkIds).toSet()
                    if (eligibleIds.isNotEmpty()) {
                        articleDao.deleteNonStarredByIdSet(accountId, eligibleIds)
                        val deletedChunk = chunk.filter { it.id in eligibleIds }
                        insertArchivedArticlesDedup(
                            deletedChunk.map {
                                ArchivedArticle(feedId = it.feedId, link = it.link, articleId = it.id)
                            }
                        )
                        deletedChunk.forEach { deletedIds += it.id }
                    }
                }
            }
        }

        return deletedIds.toList()
    }

    fun cancelSync() {
        SyncWorker.cancelPeriodicWork(workManager)
        SyncWorker.cancelOneTimeWork(workManager)
    }

    open fun doSyncOneTime(
        accountId: Int = accountService.getCurrentAccountId(),
        feedId: String? = null,
        groupId: String? = null,
    ) {
        SyncWorker.enqueueOneTimeWork(
            workManager,
            workDataOf("accountId" to accountId, "feedId" to feedId, "groupId" to groupId),
        )
    }

    fun initSync() {
        accountService.getCurrentAccount().let {
            val syncOnStart = it.syncOnStart.value
            if (syncOnStart) {
                doSyncOneTime(it.id!!)
            }
            if (it.syncInterval.value != SyncIntervalPreference.Manually.value) {
                SyncWorker.enqueuePeriodicWork(account = it, workManager = workManager)
                WidgetUpdateWorker.enqueuePeriodicWork(
                    workManager = workManager,
                    syncInterval = it.syncInterval,
                    syncOnlyWhenCharging = it.syncOnlyWhenCharging,
                    syncOnlyOnWiFi = it.syncOnlyOnWiFi,
                )
            } else {
                SyncWorker.cancelPeriodicWork(workManager)
                WidgetUpdateWorker.cancelPeriodicWork(workManager)
            }
        }
    }

    fun pullGroups(): Flow<MutableList<Group>> =
        groupDao.queryAllGroup(accountService.getCurrentAccountId()).flowOn(dispatcherIO)

    fun pullFeeds(): Flow<MutableList<GroupWithFeed>> =
        groupDao
            .queryAllGroupWithFeedAsFlow(accountService.getCurrentAccountId())
            .flowOn(dispatcherIO)

    fun pullHighValueArticles(
        groupId: String?,
        feedId: String?,
        isStarred: Boolean,
        isUnread: Boolean,
        searchContent: String? = null,
        minValueScore: Int = 4,
    ): PagingSource<Int, ArticleWithFeed> {
        val accountId = accountService.getCurrentAccountId()
        return articleDao.queryHighValueArticles(
            accountId = accountId,
            minValueScore = minValueScore,
            groupId = groupId,
            feedId = feedId,
            isStarred = isStarred,
            isUnread = isUnread,
            searchContent = escapeSqlLikePattern(searchContent),
        )
    }

    fun pullArticles(
        groupId: String?,
        feedId: String?,
        isStarred: Boolean,
        isUnread: Boolean,
        sortAscending: Boolean = false,
    ): PagingSource<Int, ArticleWithFeed> {
        val accountId = accountService.getCurrentAccountId()
        Log.i(
            "RLog",
            "pullArticles: accountId: ${accountId}, groupId: ${groupId}, feedId: ${feedId}, isStarred: ${isStarred}, isUnread: ${isUnread}",
        )
        return when {
            groupId != null ->
                when {
                    isStarred ->
                        articleDao.queryArticleWithFeedByGroupIdWhenIsStarred(
                            accountId,
                            groupId,
                            true,
                        )

                    isUnread ->
                        articleDao.queryArticleWithFeedByGroupIdWhenIsUnread(
                            accountId,
                            groupId,
                            true,
                            sortAscending = sortAscending,
                        )

                    else -> articleDao.queryArticleWithFeedByGroupIdWhenIsAll(accountId, groupId)
                }

            feedId != null ->
                when {
                    isStarred ->
                        articleDao.queryArticleWithFeedByFeedIdWhenIsStarred(
                            accountId,
                            feedId,
                            true,
                        )

                    isUnread ->
                        articleDao.queryArticleWithFeedByFeedIdWhenIsUnread(
                            accountId,
                            feedId,
                            true,
                            sortAscending = sortAscending,
                        )

                    else -> articleDao.queryArticleWithFeedByFeedIdWhenIsAll(accountId, feedId)
                }

            else ->
                when {
                    isStarred -> articleDao.queryArticleWithFeedWhenIsStarred(accountId, true)
                    isUnread ->
                        articleDao.queryArticleWithFeedWhenIsUnread(
                            accountId,
                            true,
                            sortAscending = sortAscending,
                        )

                    else -> articleDao.queryArticleWithFeedWhenIsAll(accountId)
                }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun pullImportant(isStarred: Boolean, isUnread: Boolean): Flow<Map<String, Int>> {
        val accountId = accountService.getCurrentAccountId()
        Log.i(
            "RLog",
            "pullImportant: accountId: ${accountId}, isStarred: ${isStarred}, isUnread: ${isUnread}",
        )
        return when {
            isStarred -> articleDao.queryImportantCountWhenIsStarred(accountId, true)
            isUnread -> articleDao.queryImportantCountWhenIsUnread(accountId, true)
            else -> articleDao.queryImportantCountWhenIsAll(accountId)
        }
    }

    suspend fun findFeedById(id: String): Feed? = feedDao.queryById(id)

    suspend fun findGroupById(id: String): Group? = groupDao.queryById(id)

    suspend fun findArticleById(id: String): ArticleWithFeed? = articleDao.queryById(id)

    suspend fun isFeedExist(url: String): Boolean =
        feedDao.queryByLink(accountService.getCurrentAccountId(), url).isNotEmpty()

    suspend fun queryAllGroupWithFeeds(): List<GroupWithFeed> =
        groupDao.queryAllGroupWithFeed(accountService.getCurrentAccountId())

    open suspend fun renameGroup(group: Group) {
        groupDao.update(group)
    }

    open suspend fun queryArticleDateJumpItems(
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        sortAscending: Boolean = false,
        minValueScore: Int? = null,
    ): List<ArticleDateJumpItem> {
        val accountId = accountService.getCurrentAccountId()
        var articleOffset = 0
        return articleDao
            .queryArticleDateBuckets(
                accountId = accountId,
                groupId = groupId,
                feedId = feedId,
                filterIndex = filterIndex,
                searchContent = searchContent?.trim()?.takeIf { it.isNotEmpty() },
                sortAscending = sortAscending,
                minValueScore = minValueScore,
            )
            .map { row ->
                ArticleDateJumpItem(
                    date = row.date,
                    articleCount = row.articleCount,
                    articleOffset = articleOffset,
                ).also {
                    articleOffset += row.articleCount
                }
            }
    }

    open suspend fun renameFeed(feed: Feed) {
        updateFeed(feed)
    }

    open suspend fun moveFeed(originGroupId: String, feed: Feed) {
        updateFeed(feed)
    }

    open suspend fun changeFeedUrl(feed: Feed) {
        updateFeed(feed)
    }

    internal suspend fun updateFeed(feed: Feed) {
        feedDao.update(feed)
    }

    internal suspend fun updateGroup(group: Group) {
        groupDao.update(group)
    }

    open suspend fun deleteGroup(group: Group, onlyDeleteNoStarred: Boolean? = false) {
        val accountId = accountService.getCurrentAccountId()
        if (
            onlyDeleteNoStarred == true &&
                articleDao.countByGroupIdWhenIsStarred(accountId, group.id, true) > 0
        ) {
            return
        }
        val feedIds = feedDao.queryByGroupId(accountId, group.id).map { it.id }
        deleteArticles(group = group, includeStarred = true)
        feedDao.deleteByGroupId(accountId, group.id)
        rssHelper.clearFeedSyncErrors(accountId, feedIds)
        groupDao.delete(group)
    }

    open suspend fun deleteFeed(feed: Feed, onlyDeleteNoStarred: Boolean? = false) {
        if (
            onlyDeleteNoStarred == true &&
                articleDao.countByFeedIdWhenIsStarred(
                    accountService.getCurrentAccountId(),
                    feed.id,
                    true,
                ) > 0
        ) {
            return
        }
        deleteArticles(feed = feed, includeStarred = true)
        feedDao.delete(feed)
        rssHelper.clearFeedSyncError(feed.accountId, feed.id)
    }

    suspend fun deleteArticles(
        group: Group? = null,
        feed: Feed? = null,
        includeStarred: Boolean = false,
    ) {
        val accountId = accountService.getCurrentAccountId()
        when {
            group != null -> {
                articleDao.deleteByGroupId(
                    accountId,
                    group.id,
                    includeStarred,
                )
                feedDao.deleteArchivedArticlesByGroupId(accountId, group.id)
            }

            feed != null -> {
                articleDao.deleteByFeedId(
                    accountId,
                    feed.id,
                    includeStarred,
                )
                feedDao.deleteArchivedArticlesByFeedId(feed.id)
            }
        }
    }

    suspend fun deleteAccountArticles(accountId: Int) {
        articleDao.deleteByAccountId(accountId)
        feedDao.deleteArchivedArticlesByAccountId(accountId)
        rssHelper.clearFeedSyncErrorsForAccount(accountId)
    }

    suspend fun groupParseFullContent(group: Group, isFullContent: Boolean) {
        feedDao.updateIsFullContentByGroupId(
            accountService.getCurrentAccountId(),
            group.id,
            isFullContent,
        )
    }

    suspend fun groupOpenInBrowser(group: Group, isBrowser: Boolean) {
        feedDao.updateIsBrowserByGroupId(accountService.getCurrentAccountId(), group.id, isBrowser)
    }

    suspend fun groupAllowNotification(group: Group, isNotification: Boolean) {
        feedDao.updateIsNotificationByGroupId(
            accountService.getCurrentAccountId(),
            group.id,
            isNotification,
        )
    }

    suspend fun groupEnableTranslation(group: Group, isTranslationEnabled: Boolean) {
        feedDao.updateIsTranslationEnabledByGroupId(
            accountService.getCurrentAccountId(),
            group.id,
            isTranslationEnabled,
        )
    }

    suspend fun groupAutoTranslate(group: Group, isAutoTranslate: Boolean) {
        feedDao.updateIsAutoTranslateByGroupId(
            accountService.getCurrentAccountId(),
            group.id,
            isAutoTranslate,
        )
    }

    suspend fun groupMoveToTargetGroup(group: Group, targetGroup: Group) {
        feedDao.updateTargetGroupIdByGroupId(
            accountService.getCurrentAccountId(),
            group.id,
            targetGroup.id,
        )
    }

    fun searchArticles(
        content: String,
        groupId: String?,
        feedId: String?,
        isStarred: Boolean,
        isUnread: Boolean,
        sortAscending: Boolean = false,
    ): PagingSource<Int, ArticleWithFeed> {
        val accountId = accountService.getCurrentAccountId()
        Log.i(
            "RLog",
            "searchArticles: content: ${content}, accountId: ${accountId}, groupId: ${groupId}, feedId: ${feedId}, isStarred: ${isStarred}, isUnread: ${isUnread}",
        )
        return when {
            groupId != null ->
                when {
                    isStarred ->
                        articleDao.searchArticleByGroupIdWhenIsStarred(
                            accountId,
                            content,
                            groupId,
                            true,
                        )

                    isUnread ->
                        articleDao.searchArticleByGroupIdWhenIsUnread(
                            accountId,
                            content,
                            groupId,
                            true,
                            sortAscending,
                        )

                    else -> articleDao.searchArticleByGroupIdWhenAll(accountId, content, groupId)
                }

            feedId != null ->
                when {
                    isStarred ->
                        articleDao.searchArticleByFeedIdWhenIsStarred(
                            accountId,
                            content,
                            feedId,
                            true,
                        )

                    isUnread ->
                        articleDao.searchArticleByFeedIdWhenIsUnread(
                            accountId,
                            content,
                            feedId,
                            true,
                            sortAscending,
                        )

                    else -> articleDao.searchArticleByFeedIdWhenAll(accountId, content, feedId)
                }

            else ->
                when {
                    isStarred -> articleDao.searchArticleWhenIsStarred(accountId, content, true)
                    isUnread ->
                        articleDao.searchArticleWhenIsUnread(
                            accountId,
                            content,
                            true,
                            sortAscending,
                        )

                    else -> articleDao.searchArticleWhenAll(accountId, content)
                }
        }
    }

    suspend fun queryUnreadFullContentArticles(
        accountId: Int = accountService.getCurrentAccountId(),
    ) = articleDao.queryUnreadFullContentArticles(accountId)
}

private const val RETENTION_DB_CHUNK_SIZE = 500

internal fun selectOverflowRetentionCandidates(
    candidates: List<ArticleRetentionCandidate>,
    maxPerFeed: Int,
): List<ArticleRetentionCandidate> {
    if (maxPerFeed <= 0 || candidates.isEmpty()) return emptyList()
    return candidates
        .groupBy { it.feedId }
        .values
        .flatMap { feedArticles ->
            if (feedArticles.size <= maxPerFeed) emptyList() else feedArticles.drop(maxPerFeed)
        }
}
