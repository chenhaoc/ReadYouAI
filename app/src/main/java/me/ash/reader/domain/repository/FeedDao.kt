package me.ash.reader.domain.repository

import androidx.room.*
import me.ash.reader.domain.model.article.ArchivedArticle
import me.ash.reader.domain.model.feed.Feed
import timber.log.Timber

@Dao
interface FeedDao {

    @Query(
        """
        UPDATE feed SET groupId = :targetGroupId
        WHERE groupId = :groupId
        AND accountId = :accountId
        """
    )
    suspend fun updateTargetGroupIdByGroupId(accountId: Int, groupId: String, targetGroupId: String)

    @Query(
        """
        UPDATE feed SET isFullContent = :isFullContent
        WHERE accountId = :accountId
        AND groupId = :groupId
        """
    )
    suspend fun updateIsFullContentByGroupIdInternal(
        accountId: Int,
        groupId: String,
        isFullContent: Boolean,
    )

    @Transaction
    suspend fun updateIsFullContentByGroupId(
        accountId: Int,
        groupId: String,
        isFullContent: Boolean,
    ) {
        updateIsFullContentByGroupIdInternal(accountId, groupId, isFullContent)
        if (isFullContent) {
            updateIsBrowserByGroupIdInternal(
                accountId = accountId,
                groupId = groupId,
                isBrowser = false,
            )
        }
    }

    @Query(
        """
        UPDATE feed SET isBrowser = :isBrowser
        WHERE accountId = :accountId
        AND groupId = :groupId
        """
    )
    suspend fun updateIsBrowserByGroupIdInternal(
        accountId: Int,
        groupId: String,
        isBrowser: Boolean,
    )

    @Transaction
    suspend fun updateIsBrowserByGroupId(accountId: Int, groupId: String, isBrowser: Boolean) {
        updateIsBrowserByGroupIdInternal(accountId, groupId, isBrowser)
        if (isBrowser) {
            updateIsFullContentByGroupIdInternal(
                accountId = accountId,
                groupId = groupId,
                isFullContent = false,
            )
        }
    }

    @Query(
        """
        UPDATE feed SET isNotification = :isNotification
        WHERE accountId = :accountId
        AND groupId = :groupId
        """
    )
    suspend fun updateIsNotificationByGroupId(
        accountId: Int,
        groupId: String,
        isNotification: Boolean,
    )

    @Query(
        """
        UPDATE feed SET isTranslationEnabled = :isTranslationEnabled
        WHERE accountId = :accountId
        AND groupId = :groupId
        """
    )
    suspend fun updateIsTranslationEnabledByGroupIdInternal(
        accountId: Int,
        groupId: String,
        isTranslationEnabled: Boolean,
    )

    @Query(
        """
        UPDATE feed SET isAutoTranslate = :isAutoTranslate
        WHERE accountId = :accountId
        AND groupId = :groupId
        """
    )
    suspend fun updateIsAutoTranslateByGroupIdInternal(
        accountId: Int,
        groupId: String,
        isAutoTranslate: Boolean,
    )

    @Transaction
    suspend fun updateIsTranslationEnabledByGroupId(
        accountId: Int,
        groupId: String,
        isTranslationEnabled: Boolean,
    ) {
        updateIsTranslationEnabledByGroupIdInternal(accountId, groupId, isTranslationEnabled)
        if (!isTranslationEnabled) {
            updateIsAutoTranslateByGroupIdInternal(
                accountId = accountId,
                groupId = groupId,
                isAutoTranslate = false,
            )
        }
    }

    @Transaction
    suspend fun updateIsAutoTranslateByGroupId(
        accountId: Int,
        groupId: String,
        isAutoTranslate: Boolean,
    ) {
        updateIsAutoTranslateByGroupIdInternal(accountId, groupId, isAutoTranslate)
        if (isAutoTranslate) {
            updateIsTranslationEnabledByGroupIdInternal(
                accountId = accountId,
                groupId = groupId,
                isTranslationEnabled = true,
            )
        }
    }

    @Query(
        """
        SELECT * FROM feed
        WHERE groupId = :groupId
        AND accountId = :accountId
        """
    )
    suspend fun queryByGroupId(accountId: Int, groupId: String): List<Feed>

    @Query(
        """
        DELETE FROM feed
        WHERE groupId = :groupId
        AND accountId = :accountId
        """
    )
    suspend fun deleteByGroupId(accountId: Int, groupId: String)

    @Query(
        """
        DELETE FROM feed
        WHERE accountId = :accountId
        """
    )
    suspend fun deleteByAccountId(accountId: Int)

    @Query(
        """
        SELECT * FROM feed
        WHERE id = :id
        """
    )
    suspend fun queryById(id: String): Feed?

    @Query(
        """
        SELECT * FROM feed
        WHERE id in (:idList)
        """
    )
    suspend fun queryByIds(idList: List<String>): List<Feed>

    @Query(
        """
        SELECT * FROM feed
        WHERE accountId = :accountId
        """
    )
    suspend fun queryAll(accountId: Int): List<Feed>

    @Query(
        """
        SELECT * FROM feed
        WHERE accountId = :accountId
        AND (icon IS NUll OR icon = '')
        """
    )
    suspend fun queryNoIcon(accountId: Int): List<Feed>

    @Query(
        """
        SELECT * FROM feed
        WHERE accountId = :accountId
        AND isNotification = 1
        """
    )
    suspend fun queryNotificationEnabled(accountId: Int): List<Feed>

    @Query(
        """
        SELECT * FROM feed
        WHERE accountId = :accountId
        AND url = :url
        """
    )
    suspend fun queryByLink(accountId: Int, url: String): List<Feed>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(vararg feed: Feed)

    @Insert suspend fun insertList(feeds: List<Feed>): List<Long>

    @Update suspend fun update(vararg feed: Feed)

    @Delete suspend fun delete(vararg feed: Feed)

    @Insert suspend fun insertAll(feeds: List<Feed>)

    @Update suspend fun updateAll(feeds: List<Feed>)

    @Transaction
    suspend fun insertOrUpdate(feeds: List<Feed>) {
        val localFeeds = queryByIds(feeds.map { it.id }).associateBy { it.id }
        val (newFeeds, feedsToUpdate) = feeds.partition { !localFeeds.contains(it.id) }

        if (newFeeds.isNotEmpty()) insertAll(newFeeds)

        feedsToUpdate
            .mapNotNull { new ->
                val existing = localFeeds[new.id] ?: return@mapNotNull null
                val updated =
                    new.copy(
                        icon = if (new.icon.isNullOrEmpty()) existing.icon else new.icon,
                        isNotification = existing.isNotification,
                        isFullContent = existing.isFullContent,
                        isBrowser = existing.isBrowser,
                        isTranslationEnabled = existing.isTranslationEnabled,
                        isAutoTranslate = existing.isAutoTranslate,
                        isAutoSummary = existing.isAutoSummary,
                        keepArchivedOverrideMillis = existing.keepArchivedOverrideMillis,
                        autoMarkReadOverrideMillis = existing.autoMarkReadOverrideMillis,
                        maxArticlesPerFeedOverride = existing.maxArticlesPerFeedOverride,
                    )
                if (updated == existing) {
                    null
                } else {
                    Timber.d("Update ${new.name}")
                    updated
                }
            }
            .let { updateAll(it) }
    }

    @Insert suspend fun insertArchivedArticles(links: List<ArchivedArticle>)

    @Query(
        """
        SELECT * FROM archived_article
        WHERE feedId = :feedId
        """
    )
    suspend fun queryArchivedArticles(feedId: String): List<ArchivedArticle>

    @Query(
        """
        SELECT aa.articleId FROM archived_article aa
        INNER JOIN feed f ON aa.feedId = f.id
        WHERE f.accountId = :accountId
        AND aa.articleId IS NOT NULL
        """
    )
    suspend fun queryArchivedArticleIdsByAccount(accountId: Int): List<String>

    @Query(
        """
        SELECT articleId FROM archived_article
        WHERE feedId = :feedId
        AND articleId IS NOT NULL
        """
    )
    suspend fun queryArchivedArticleIdsByFeed(feedId: String): List<String>

    @Query(
        """
        SELECT articleId FROM archived_article
        WHERE articleId IN (:articleIds)
        AND articleId IS NOT NULL
        """
    )
    suspend fun queryExistingArchivedArticleIds(articleIds: Set<String>): List<String>

    @Query(
        """
        DELETE FROM archived_article
        WHERE feedId = :feedId
        """
    )
    suspend fun deleteArchivedArticlesByFeedId(feedId: String)

    @Query(
        """
        DELETE FROM archived_article
        WHERE feedId IN (
            SELECT id FROM feed
            WHERE accountId = :accountId AND groupId = :groupId
        )
        """
    )
    suspend fun deleteArchivedArticlesByGroupId(accountId: Int, groupId: String)

    @Query(
        """
        DELETE FROM archived_article
        WHERE feedId IN (
            SELECT id FROM feed
            WHERE accountId = :accountId
        )
        """
    )
    suspend fun deleteArchivedArticlesByAccountId(accountId: Int)
}
