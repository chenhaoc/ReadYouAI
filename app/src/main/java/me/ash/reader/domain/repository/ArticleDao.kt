package me.ash.reader.domain.repository

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.MapColumn
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RewriteQueriesToDropUnusedColumns
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleDateBucketRow
import me.ash.reader.domain.model.article.ArticleMeta
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.ai.MissingSummaryArticle
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.feed.ImportantNum
import java.util.Date

@Dao
interface ArticleDao {

    @Query(
        """
        UPDATE article SET isStarred = :isStarred 
        WHERE accountId = :accountId
        AND id in (:ids)
        """
    )
    fun markAsStarredByIdSet(
        accountId: Int,
        ids: Set<String>,
        isStarred: Boolean,
    ): Int

    @Query(
        """
        UPDATE article SET isUnread = :isUnread 
        WHERE accountId = :accountId
        AND id in (:ids)
        """
    )
    fun markAsReadByIdSet(
        accountId: Int,
        ids: Set<String>,
        isUnread: Boolean,
    ): Int

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT count(1)
        FROM article
        WHERE feedId = :feedId
        AND isStarred = :isStarred
        AND accountId = :accountId
        """
    )
    fun countByFeedIdWhenIsStarred(
        accountId: Int,
        feedId: String,
        isStarred: Boolean,
    ): Int

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT count(1)
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        LEFT JOIN `group` AS c ON c.id = b.groupId
        WHERE c.id = :groupId
        AND a.isStarred = :isStarred
        AND a.accountId = :accountId
        """
    )
    fun countByGroupIdWhenIsStarred(
        accountId: Int,
        groupId: String,
        isStarred: Boolean,
    ): Int


    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND feedId IN (
            SELECT id FROM feed WHERE groupId = :groupId
        )
        AND isUnread = :isUnread
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleByGroupIdWhenIsUnread(
        accountId: Int,
        text: String,
        groupId: String,
        isUnread: Boolean,
        sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND feedId IN (
            SELECT id FROM feed WHERE groupId = :groupId
        )
        AND isStarred = :isStarred
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleByGroupIdWhenIsStarred(
        accountId: Int,
        text: String,
        groupId: String,
        isStarred: Boolean,
        sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND feedId IN (
            SELECT id FROM feed WHERE groupId = :groupId
        )
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleByGroupIdWhenAll(
        accountId: Int, text: String, groupId: String, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND feedId = :feedId
        AND isUnread = :isUnread
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleByFeedIdWhenIsUnread(
        accountId: Int,
        text: String,
        feedId: String,
        isUnread: Boolean,
        sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND feedId = :feedId
        AND isStarred = :isStarred
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleByFeedIdWhenIsStarred(
        accountId: Int,
        text: String,
        feedId: String,
        isStarred: Boolean,
        sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND feedId = :feedId 
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleByFeedIdWhenAll(
        accountId: Int, text: String, feedId: String, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND isUnread = :isUnread
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleWhenIsUnread(
        accountId: Int, text: String, isUnread: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND isStarred = :isStarred
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleWhenIsStarred(
        accountId: Int, text: String, isStarred: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId 
        AND isHidden = 0
        AND (
            title LIKE '%' || :text || '%'
            OR shortDescription LIKE '%' || :text || '%'
            OR fullContent LIKE '%' || :text || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun searchArticleWhenAll(
        accountId: Int, text: String, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>


    @Query(
        """
        DELETE FROM article
        WHERE accountId = :accountId
        AND updateAt < :before
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun deleteAllArchivedBeforeThan(
        accountId: Int,
        before: Date,
    )

    @Query(
        """
        select * FROM article
        WHERE accountId = :accountId
        AND updateAt < :before
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun queryArchivedArticleBefore(
        accountId: Int,
        before: Date,
    ): List<Article>

    @Query(
        """
        UPDATE article SET isUnread = 0, updateAt = :updateAt
        WHERE accountId = :accountId
        AND id IN (:ids)
        AND isUnread = 1
        AND isStarred = 0
        """
    )
    suspend fun markAutoArchivedByIdSet(
        accountId: Int,
        ids: Set<String>,
        updateAt: Date,
    ): Int

    @Query(
        """
        SELECT id, feedId, date FROM article
        WHERE accountId = :accountId
        AND isUnread = 1
        AND isStarred = 0
        """
    )
    suspend fun queryUnreadNonStarredDateCandidates(
        accountId: Int,
    ): List<ArticleUnreadDateCandidate>

    @Query(
        """
        SELECT id, feedId, link, updateAt FROM article
        WHERE accountId = :accountId
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun queryArchivedRetentionCandidates(
        accountId: Int,
    ): List<ArchivedArticleRetentionCandidate>

    @Query(
        """
        SELECT id, feedId, link, date, updateAt FROM article
        WHERE accountId = :accountId
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun queryReadNonStarredCleanupCandidates(
        accountId: Int,
    ): List<ReadArticleCleanupCandidate>

    @Query(
        """
        SELECT
            feedId AS feedId,
            COUNT(*) AS totalArticles,
            SUM(CASE WHEN isUnread = 1 THEN 1 ELSE 0 END) AS unreadArticles,
            SUM(CASE WHEN date >= :thirtyDaysAgo THEN 1 ELSE 0 END) AS recent30dCount,
            SUM(CASE WHEN date >= :thirtyDaysAgo AND isUnread = 0 THEN 1 ELSE 0 END) AS recent30dReadCount,
            SUM(CASE WHEN date >= :sevenDaysAgo THEN 1 ELSE 0 END) AS recent7dCount,
            MAX(date) AS lastArticleDate,
            SUM(CASE WHEN aiValueScore IS NOT NULL THEN 1 ELSE 0 END) AS scoredCount,
            AVG(aiValueScore) AS avgValueScore,
            SUM(CASE WHEN aiValueScore >= 4 THEN 1 ELSE 0 END) AS highValueCount,
            SUM(CASE WHEN aiValueScore <= 2 THEN 1 ELSE 0 END) AS lowValueCount
        FROM article
        WHERE accountId = :accountId
        AND isHidden = 0
        GROUP BY feedId
        """
    )
    suspend fun queryFeedDiagnosticsStats(
        accountId: Int,
        thirtyDaysAgo: Date,
        sevenDaysAgo: Date,
    ): List<FeedDiagnosticsArticleStats>

    @Query(
        """
        SELECT COUNT(*) FROM article
        WHERE accountId = :accountId
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun countReadNonStarred(
        accountId: Int,
    ): Int

    @Query(
        """
        SELECT id, feedId, link, isUnread FROM article
        WHERE accountId = :accountId
        AND isStarred = 0
        ORDER BY feedId ASC, date DESC, id DESC
        """
    )
    suspend fun queryNonStarredRetentionCandidates(
        accountId: Int,
    ): List<ArticleRetentionCandidate>

    @Query(
        """
        SELECT id FROM article
        WHERE accountId = :accountId
        AND id IN (:ids)
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun queryEligibleArchivedIds(
        accountId: Int,
        ids: Set<String>,
    ): List<String>

    @Query(
        """
        DELETE FROM article
        WHERE accountId = :accountId
        AND id IN (:ids)
        AND isUnread = 0
        AND isStarred = 0
        """
    )
    suspend fun deleteArchivedByIdSet(
        accountId: Int,
        ids: Set<String>,
    ): Int

    @Query(
        """
        SELECT id FROM article
        WHERE accountId = :accountId
        AND id IN (:ids)
        AND isStarred = 0
        """
    )
    suspend fun queryEligibleNonStarredIds(
        accountId: Int,
        ids: Set<String>,
    ): List<String>

    @Query(
        """
        DELETE FROM article
        WHERE accountId = :accountId
        AND id IN (:ids)
        AND isStarred = 0
        """
    )
    suspend fun deleteNonStarredByIdSet(
        accountId: Int,
        ids: Set<String>,
    ): Int

    @Query(
        """
        DELETE FROM article
        WHERE accountId = :accountId
        AND id IN (:ids)
        """
    )
    suspend fun deleteByIdSet(
        accountId: Int,
        ids: Set<String>,
    )

    @Transaction
    @Query(
        """
        UPDATE article SET isUnread = :isUnread 
        WHERE accountId = :accountId
        AND date < :before
        AND isUnread != :isUnread
        """
    )
    suspend fun markAllAsRead(
        accountId: Int,
        isUnread: Boolean,
        before: Date,
    )

    @Transaction
    @Query(
        """
        UPDATE article SET isUnread = :isUnread 
        WHERE feedId IN (
            SELECT id FROM feed 
            WHERE groupId = :groupId
        )
        AND accountId = :accountId
        AND isUnread != :isUnread
        AND date < :before
        """
    )
    suspend fun markAllAsReadByGroupId(
        accountId: Int,
        groupId: String,
        isUnread: Boolean,
        before: Date,
    )

    @Transaction
    @Query(
        """
        UPDATE article SET isUnread = :isUnread 
        WHERE feedId = :feedId
        AND accountId = :accountId
        AND isUnread != :isUnread
        AND date < :before
        """
    )
    suspend fun markAllAsReadByFeedId(
        accountId: Int,
        feedId: String,
        isUnread: Boolean,
        before: Date,
    )

    @Transaction
    @Query(
        """
        UPDATE article SET isUnread = :isUnread 
        WHERE id = :articleId
        AND accountId = :accountId
        """
    )
    suspend fun markAsReadByArticleId(
        accountId: Int,
        articleId: String,
        isUnread: Boolean,
    )

    @Query(
        """
        UPDATE article SET isStarred = :isStarred 
        WHERE id = :articleId
        AND accountId = :accountId
        """
    )
    suspend fun markAsStarredByArticleId(
        accountId: Int,
        articleId: String,
        isStarred: Boolean,
    )

    @Query(
        """
        SELECT isStarred FROM article
        WHERE id = :articleId
        LIMIT 1
        """
    )
    fun queryIsStarredByArticleId(articleId: String): Flow<Boolean?>

    @Query(
        """
        SELECT isUnread FROM article
        WHERE id = :articleId
        LIMIT 1
        """
    )
    suspend fun queryIsUnreadByArticleId(articleId: String): Boolean?

    @Query(
        """
        SELECT id FROM article
        WHERE accountId = :accountId
        AND isUnread = 1
        AND id IN (:ids)
        """
    )
    suspend fun queryUnreadArticleIds(accountId: Int, ids: List<String>): List<String>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription,
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId,
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason
        FROM article AS a
        WHERE a.accountId = :accountId
        AND a.id IN (:ids)
        """
    )
    suspend fun queryArticleWithFeedByIds(accountId: Int, ids: List<String>): List<ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT
        a.id, a.date, a.title, a.author, a.rawDescription,
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId,
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason
        FROM article AS a
        INNER JOIN feed AS b ON a.feedId = b.id
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND a.aiValueScore >= :minValueScore
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:isStarred = 0 OR a.isStarred = 1)
        AND (:isUnread = 0 OR a.isUnread = 1)
        AND (
            :searchContent IS NULL OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%' ESCAPE '\'
            OR a.shortDescription LIKE '%' || :searchContent || '%' ESCAPE '\'
            OR a.rawDescription LIKE '%' || :searchContent || '%' ESCAPE '\'
            OR a.aiSummary LIKE '%' || :searchContent || '%' ESCAPE '\'
            OR a.aiValueReason LIKE '%' || :searchContent || '%' ESCAPE '\'
            OR a.highlightLabel LIKE '%' || :searchContent || '%' ESCAPE '\'
        )
        ORDER BY a.date DESC, a.aiValueScore DESC
        """
    )
    fun queryHighValueArticles(
        accountId: Int,
        minValueScore: Int = 4,
        groupId: String? = null,
        feedId: String? = null,
        isStarred: Boolean = false,
        isUnread: Boolean = false,
        searchContent: String? = null,
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT
        a.id, a.date, a.title, a.author, a.rawDescription,
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId,
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason
        FROM article AS a
        INNER JOIN feed AS b ON a.feedId = b.id
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:onlyUnread = 0 OR a.isUnread = 1)
        AND (:onlyStarred = 0 OR a.isStarred = 1)
        AND (:minValueScore IS NULL OR a.aiValueScore >= :minValueScore)
        AND (:sinceDate IS NULL OR a.date >= :sinceDate)
        AND (
            :query IS NULL OR :query = ''
            OR a.title LIKE '%' || :query || '%' ESCAPE '\'
            OR a.shortDescription LIKE '%' || :query || '%' ESCAPE '\'
            OR a.rawDescription LIKE '%' || :query || '%' ESCAPE '\'
            OR a.author LIKE '%' || :query || '%' ESCAPE '\'
            OR a.aiSummary LIKE '%' || :query || '%' ESCAPE '\'
            OR a.translationBlocksZh LIKE '%' || :query || '%' ESCAPE '\'
            OR a.highlightLabel LIKE '%' || :query || '%' ESCAPE '\'
            OR a.aiValueReason LIKE '%' || :query || '%' ESCAPE '\'
        )
        ORDER BY
            CASE WHEN :sortByValueScore = 1 THEN COALESCE(a.aiValueScore, 0) ELSE 0 END DESC,
            a.date DESC
        LIMIT :limit
        """
    )
    suspend fun searchArticlesAdvanced(
        accountId: Int,
        query: String? = null,
        groupId: String? = null,
        feedId: String? = null,
        onlyUnread: Boolean = false,
        onlyStarred: Boolean = false,
        minValueScore: Int? = null,
        sinceDate: Date? = null,
        sortByValueScore: Boolean = false,
        limit: Int = 120,
    ): List<ArticleWithFeed>

    @Query(
        """
        UPDATE article SET aiSummary = :aiSummary
        WHERE id = :articleId
        """
    )
    suspend fun updateAiSummary(articleId: String, aiSummary: String?)

    @Query(
        """
        UPDATE article
        SET aiSummary = :aiSummary,
            aiValueScore = :aiValueScore,
            aiValueReason = :aiValueReason
        WHERE id = :articleId
        """
    )
    suspend fun updateAiSummaryAndValueScore(
        articleId: String,
        aiSummary: String?,
        aiValueScore: Int?,
        aiValueReason: String?,
    )

    @Query(
        """
        UPDATE article
        SET translationBlocksZh = :translationBlocksZh,
            translationSourceHash = :translationSourceHash
        WHERE id = :articleId
        """
    )
    suspend fun updateTranslation(
        articleId: String,
        translationBlocksZh: String?,
        translationSourceHash: String?,
    )

    @Query(
        """
        DELETE FROM article
        WHERE accountId = :accountId
        AND feedId = :feedId
        AND (isStarred = :includeStarred OR :includeStarred = 1)
        """
    )
    suspend fun deleteByFeedId(accountId: Int, feedId: String, includeStarred: Boolean = false)

    @Query(
        """
        DELETE FROM article
        WHERE id IN (
            SELECT a.id FROM article AS a, feed AS b, `group` AS c
            WHERE a.accountId = :accountId
            AND a.feedId = b.id
            AND b.groupId = c.id
            AND c.id = :groupId
            AND (a.isStarred = :includeStarred OR :includeStarred = 1)
        )
        """
    )
    suspend fun deleteByGroupId(accountId: Int, groupId: String, includeStarred: Boolean = false)

    @Query(
        """
        DELETE FROM article
        WHERE accountId = :accountId
        """
    )
    suspend fun deleteByAccountId(accountId: Int)


    @Transaction
    @Query(
        """
        SELECT feedId, COUNT(*) AS important
        FROM article
        WHERE isUnread = :isUnread
        AND accountId = :accountId
        AND isHidden = 0
        GROUP BY feedId
        """
    )
    fun queryImportantCountWhenIsUnread(
        accountId: Int,
        isUnread: Boolean,
    ): Flow<Map<@MapColumn("feedId") String, @MapColumn("important") Int>>

    @Transaction
    @Query(
        """
        SELECT feedId, COUNT(*) AS important
        FROM article
        WHERE isStarred = :isStarred
        AND accountId = :accountId
        AND isHidden = 0
        GROUP BY feedId
        """
    )
    fun queryImportantCountWhenIsStarred(
        accountId: Int,
        isStarred: Boolean,
    ): Flow<Map<@MapColumn("feedId") String, @MapColumn("important") Int>>

    @Transaction
    @Query(
        """
        SELECT feedId, COUNT(*) AS important
        FROM article
        WHERE accountId = :accountId
        AND isHidden = 0
        GROUP BY feedId
        """
    )
    fun queryImportantCountWhenIsAll(accountId: Int):
            Flow<Map<@MapColumn("feedId") String, @MapColumn("important") Int>>


    @Transaction
    @Query(
        """
        SELECT * FROM article 
        WHERE accountId = :accountId
        AND isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryArticleWithFeedWhenIsAll(
        accountId: Int, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE isStarred = :isStarred 
        AND accountId = :accountId
        AND isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryArticleWithFeedWhenIsStarred(
        accountId: Int, isStarred: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article 
        WHERE isUnread = :isUnread 
        AND accountId = :accountId
        AND isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryArticleWithFeedWhenIsUnread(
        accountId: Int, isUnread: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Query(
        """
        SELECT
            MIN(a.date) AS date,
            COUNT(*) AS articleCount
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:filterIndex != 0 OR a.isStarred = 1)
        AND (:filterIndex != 1 OR a.isUnread = 1)
        AND (:minValueScore IS NULL OR a.aiValueScore >= :minValueScore)
        AND (
            :searchContent IS NULL
            OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%'
            OR a.shortDescription LIKE '%' || :searchContent || '%'
            OR a.fullContent LIKE '%' || :searchContent || '%'
        )
        GROUP BY strftime('%Y-%m-%d', a.date / 1000, 'unixepoch', 'localtime')
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN MIN(a.date) END ASC,
            CASE WHEN :sortAscending = 0 THEN MIN(a.date) END DESC
        """
    )
    suspend fun queryArticleDateBuckets(
        accountId: Int,
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        sortAscending: Boolean = false,
        minValueScore: Int? = null,
    ): List<ArticleDateBucketRow>

    @Query(
        """
        SELECT
            MIN(a.date) AS date,
            COUNT(*) AS articleCount
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:filterIndex != 0 OR a.isStarred = 1)
        AND (:filterIndex != 1 OR a.isUnread = 1)
        AND (
            :searchContent IS NULL
            OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%'
            OR a.shortDescription LIKE '%' || :searchContent || '%'
            OR a.fullContent LIKE '%' || :searchContent || '%'
        )
        AND a.feedId IN (:includedFeedIds)
        GROUP BY strftime('%Y-%m-%d', a.date / 1000, 'unixepoch', 'localtime')
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN MIN(a.date) END ASC,
            CASE WHEN :sortAscending = 0 THEN MIN(a.date) END DESC
        """
    )
    suspend fun queryArticleDateBucketsByIncludedFeeds(
        accountId: Int,
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        includedFeedIds: List<String>,
        sortAscending: Boolean = false,
    ): List<ArticleDateBucketRow>

    @Query(
        """
        SELECT
            MIN(a.date) AS date,
            COUNT(*) AS articleCount
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:filterIndex != 0 OR a.isStarred = 1)
        AND (:filterIndex != 1 OR a.isUnread = 1)
        AND (
            :searchContent IS NULL
            OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%'
            OR a.shortDescription LIKE '%' || :searchContent || '%'
            OR a.fullContent LIKE '%' || :searchContent || '%'
        )
        AND a.feedId NOT IN (:excludedFeedIds)
        GROUP BY strftime('%Y-%m-%d', a.date / 1000, 'unixepoch', 'localtime')
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN MIN(a.date) END ASC,
            CASE WHEN :sortAscending = 0 THEN MIN(a.date) END DESC
        """
    )
    suspend fun queryArticleDateBucketsByExcludedFeeds(
        accountId: Int,
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        excludedFeedIds: List<String>,
        sortAscending: Boolean = false,
    ): List<ArticleDateBucketRow>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription, 
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId, 
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND a.date >= :start
        AND a.date < :end
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:filterIndex != 0 OR a.isStarred = 1)
        AND (:filterIndex != 1 OR a.isUnread = 1)
        AND (:minValueScore IS NULL OR a.aiValueScore >= :minValueScore)
        AND (
            :searchContent IS NULL
            OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%'
            OR a.shortDescription LIKE '%' || :searchContent || '%'
            OR a.fullContent LIKE '%' || :searchContent || '%'
        )
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    suspend fun queryArticleWithFeedByDateRange(
        accountId: Int,
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        start: Date,
        end: Date,
        sortAscending: Boolean = false,
        minValueScore: Int? = null,
    ): List<ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription, 
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId, 
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND a.date >= :start
        AND a.date < :end
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:filterIndex != 0 OR a.isStarred = 1)
        AND (:filterIndex != 1 OR a.isUnread = 1)
        AND (
            :searchContent IS NULL
            OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%'
            OR a.shortDescription LIKE '%' || :searchContent || '%'
            OR a.fullContent LIKE '%' || :searchContent || '%'
        )
        AND a.feedId IN (:includedFeedIds)
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    suspend fun queryArticleWithFeedByDateRangeByIncludedFeeds(
        accountId: Int,
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        start: Date,
        end: Date,
        includedFeedIds: List<String>,
        sortAscending: Boolean = false,
    ): List<ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription,
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId,
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isHidden = 0
        AND a.date >= :start
        AND a.date < :end
        AND (:groupId IS NULL OR b.groupId = :groupId)
        AND (:feedId IS NULL OR a.feedId = :feedId)
        AND (:filterIndex != 0 OR a.isStarred = 1)
        AND (:filterIndex != 1 OR a.isUnread = 1)
        AND (
            :searchContent IS NULL
            OR :searchContent = ''
            OR a.title LIKE '%' || :searchContent || '%'
            OR a.shortDescription LIKE '%' || :searchContent || '%'
            OR a.fullContent LIKE '%' || :searchContent || '%'
        )
        AND a.feedId NOT IN (:excludedFeedIds)
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    suspend fun queryArticleWithFeedByDateRangeByExcludedFeeds(
        accountId: Int,
        groupId: String?,
        feedId: String?,
        filterIndex: Int,
        searchContent: String?,
        start: Date,
        end: Date,
        excludedFeedIds: List<String>,
        sortAscending: Boolean = false,
    ): List<ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription, 
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId, 
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        LEFT JOIN `group` AS c ON c.id = b.groupId
        WHERE c.id = :groupId
        AND a.accountId = :accountId
        AND a.isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    fun queryArticleWithFeedByGroupIdWhenIsAll(
        accountId: Int, groupId: String, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription, 
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId, 
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        LEFT JOIN `group` AS c ON c.id = b.groupId
        WHERE c.id = :groupId
        AND a.isStarred = :isStarred
        AND a.accountId = :accountId
        AND a.isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    fun queryArticleWithFeedByGroupIdWhenIsStarred(
        accountId: Int, groupId: String, isStarred: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription, 
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId, 
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        LEFT JOIN `group` AS c ON c.id = b.groupId
        WHERE c.id = :groupId
        AND a.isUnread = :isUnread
        AND a.accountId = :accountId
        AND a.isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    fun queryArticleWithFeedByGroupIdWhenIsUnread(
        accountId: Int, groupId: String, isUnread: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE feedId = :feedId
        AND accountId = :accountId
        AND isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryArticleWithFeedByFeedIdWhenIsAll(
        accountId: Int, feedId: String, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * from article 
        WHERE feedId = :feedId 
        AND isStarred = :isStarred
        AND accountId = :accountId
        AND isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryArticleWithFeedByFeedIdWhenIsStarred(
        accountId: Int, feedId: String, isStarred: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>

    @Transaction
    @Query(
        """
        SELECT * FROM article 
        WHERE feedId = :feedId 
        AND isUnread = :isUnread
        AND accountId = :accountId
        AND isHidden = 0
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryArticleWithFeedByFeedIdWhenIsUnread(
        accountId: Int, feedId: String, isUnread: Boolean, sortAscending: Boolean = false
    ): PagingSource<Int, ArticleWithFeed>


    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT a.id, a.date, a.title, a.author, a.rawDescription, 
        a.shortDescription, a.fullContent, a.img, a.link, a.feedId, 
        a.accountId, a.isUnread, a.isStarred, a.isReadLater, a.aiSummary,
        a.translationBlocksZh, a.translationSourceHash, a.updateAt, a.isHidden, a.highlightLabel, a.aiValueScore, a.aiValueReason 
        FROM article AS a LEFT JOIN feed AS b 
        ON a.feedId = b.id
        WHERE a.feedId = :feedId 
        AND a.accountId = :accountId
        ORDER BY date DESC LIMIT 1
        """
    )
    suspend fun queryLatestByFeedId(accountId: Int, feedId: String): Article?


    @Query(
        """
        SELECT * from article 
        WHERE link in (:linkList)
        AND feedId = :feedId
        AND accountId = :accountId
        """
    )
    suspend fun queryArticlesByLinks(
        linkList: List<String>,
        feedId: String,
        accountId: Int,
    ): List<Article>

    @Query(
        """
        SELECT a.*
        FROM article AS a
        LEFT JOIN feed AS f ON a.feedId = f.id
        WHERE f.accountId = :accountId
        AND f.isFullContent = 1
        AND a.isUnread = 1
        """
    )
    suspend fun queryUnreadFullContentArticles(
        accountId: Int,
    ): List<Article>

    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE id = :id
        """
    )
    suspend fun queryById(id: String): ArticleWithFeed?

    @Query(
        """
        SELECT a.* FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND b.isAutoSummary = 1
        AND (a.aiSummary IS NULL OR TRIM(a.aiSummary) = '')
        ORDER BY a.date DESC
        LIMIT :limit
        """
    )
    suspend fun queryUnreadAutoSummaryMissingAiSummary(
        accountId: Int,
        limit: Int,
    ): List<Article>

    @Query(
        """
        SELECT a.id, a.title, a.feedId, b.name AS feedName, a.date AS publishedAt
        FROM article AS a
        INNER JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND b.isAutoSummary = 1
        AND (a.aiSummary IS NULL OR TRIM(a.aiSummary) = '')
        ORDER BY a.date DESC, a.id DESC
        LIMIT :limit
        """
    )
    suspend fun queryEligibleMissingSummaryArticles(
        accountId: Int,
        limit: Int,
    ): List<MissingSummaryArticle>

    @Query(
        """
        SELECT a.id, a.title, a.feedId, b.name AS feedName, a.date AS publishedAt
        FROM article AS a
        INNER JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.id IN (:articleIds)
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND b.isAutoSummary = 1
        AND (a.aiSummary IS NULL OR TRIM(a.aiSummary) = '')
        ORDER BY a.date DESC, a.id DESC
        """
    )
    suspend fun queryEligibleMissingSummaryArticlesByIds(
        accountId: Int,
        articleIds: List<String>,
    ): List<MissingSummaryArticle>

    @Query(
        """
        SELECT a.id, a.title, a.feedId, b.name AS feedName, a.date AS publishedAt
        FROM article AS a
        INNER JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND b.isAutoSummary = 1
        AND (a.aiSummary IS NULL OR TRIM(a.aiSummary) = '')
        AND NOT EXISTS (
            SELECT 1 FROM ai_summary_task task
            WHERE task.articleId = a.id AND task.state IN ('RUNNING', 'STAGED')
        )
        ORDER BY a.date DESC, a.id DESC
        LIMIT :limit
        """
    )
    suspend fun queryEligibleMissingSummaryArticlesNotRunning(
        accountId: Int,
        limit: Int,
    ): List<MissingSummaryArticle>

    @Query(
        """
        SELECT a.id, a.title, a.feedId, b.name AS feedName, a.date AS publishedAt
        FROM article AS a
        INNER JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND b.isAutoSummary = 1
        AND (a.aiSummary IS NULL OR TRIM(a.aiSummary) = '')
        AND (
            :beforeDate IS NULL
            OR a.date < :beforeDate
            OR (a.date = :beforeDate AND a.id < :beforeArticleId)
        )
        ORDER BY a.date DESC, a.id DESC
        LIMIT :limit
        """
    )
    suspend fun queryEligibleMissingSummaryArticlePage(
        accountId: Int,
        beforeDate: Date?,
        beforeArticleId: String?,
        limit: Int,
    ): List<MissingSummaryArticle>

    @Query(
        """
        SELECT COUNT(*)
        FROM article AS a
        INNER JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND b.isAutoSummary = 1
        AND (a.aiSummary IS NULL OR TRIM(a.aiSummary) = '')
        """
    )
    fun observeEligibleMissingSummaryCount(accountId: Int): Flow<Int>

    @Transaction
    @Query(
        """
        SELECT a.* FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        WHERE a.accountId = :accountId
        AND a.isUnread = 1
        AND a.isHidden = 0
        AND a.aiSummary IS NOT NULL
        AND a.aiSummary != ''
        AND (
            a.feedId IN (:feedIds)
            OR b.groupId IN (:groupIds)
        )
        ORDER BY a.date DESC
        LIMIT :limit
        """
    )
    suspend fun queryCommuteBriefCandidates(
        accountId: Int,
        groupIds: List<String>,
        feedIds: List<String>,
        limit: Int,
    ): List<ArticleWithFeed>


    @Transaction
    @Query(
        """
        SELECT id, isUnread, isStarred FROM article
        WHERE accountId = :accountId
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryMetadataAll(
        accountId: Int, sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT id, isUnread, isStarred FROM article
        WHERE accountId = :accountId
        AND isUnread = :isUnread
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryMetadataAll(
        accountId: Int, isUnread: Boolean, sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT id, isUnread, isStarred FROM article
        WHERE accountId = :accountId
        AND date < :before
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryMetadataAll(
        accountId: Int, before: Date, sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT id, isUnread, isStarred FROM article
        WHERE accountId = :accountId
        AND isUnread = :isUnread
        AND date < :before
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryMetadataAll(
        accountId: Int, isUnread: Boolean, before: Date, sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT id, isUnread, isStarred FROM article
        WHERE accountId = :accountId
        AND feedId = :feedId
        AND isUnread = :isUnread
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryMetadataByFeedId(
        accountId: Int, feedId: String, isUnread: Boolean, sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT id, isUnread, isStarred FROM article
        WHERE accountId = :accountId
        AND feedId = :feedId
        AND isUnread = :isUnread
        AND date < :before
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN date END ASC,
            CASE WHEN :sortAscending = 0 THEN date END DESC
        """
    )
    fun queryMetadataByFeedId(
        accountId: Int,
        feedId: String,
        isUnread: Boolean,
        before: Date,
        sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT a.id, a.isUnread, a.isStarred 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        LEFT JOIN `group` AS c ON c.id = b.groupId
        WHERE c.id = :groupId
        AND a.accountId = :accountId
        AND a.isUnread = :isUnread
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    fun queryMetadataByGroupIdWhenIsUnread(
        accountId: Int, groupId: String, isUnread: Boolean, sortAscending: Boolean = false
    ): List<ArticleMeta>

    @Transaction
    @Query(
        """
        SELECT a.id, a.isUnread, a.isStarred 
        FROM article AS a
        LEFT JOIN feed AS b ON b.id = a.feedId
        LEFT JOIN `group` AS c ON c.id = b.groupId
        WHERE c.id = :groupId
        AND a.accountId = :accountId
        AND a.isUnread = :isUnread
        AND a.date < :before
        ORDER BY
            CASE WHEN :sortAscending = 1 THEN a.date END ASC,
            CASE WHEN :sortAscending = 0 THEN a.date END DESC
        """
    )
    fun queryMetadataByGroupIdWhenIsUnread(
        accountId: Int,
        groupId: String,
        isUnread: Boolean,
        before: Date,
        sortAscending: Boolean = false
    ): List<ArticleMeta>


    /**
     * query the latest unread articles from account with id, limit count
     */
    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId
        AND isUnread = 1
        ORDER BY date desc
        LIMIT :limit
        """
    )
    fun queryLatestUnreadArticles(accountId: Int, limit: Int = 15): Flow<List<ArticleWithFeed>>


    /**
     * query the latest unread articles from feed with id, limit count
     */
    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE feedId = :feedId
        AND isUnread = 1
        ORDER BY date desc
        LIMIT :limit
        """
    )
    fun queryLatestUnreadArticlesFromFeed(feedId: String, limit: Int = 15): Flow<List<ArticleWithFeed>>


    /**
     * query the latest unread articles from group with id, limit count
     */
    @Transaction
    @Query(
        """
        SELECT a.* FROM article AS a
        LEFT JOIN feed AS f ON a.feedId = f.id
        WHERE f.groupId = :groupId
        AND a.isUnread = 1
        ORDER BY a.date DESC
        LIMIT :limit
        """
    )
    fun queryLatestUnreadArticlesFromGroup(groupId: String, limit: Int = 15): Flow<List<ArticleWithFeed>>


    /**
     * query the latest unread articles from account with id, limit count
     */
    @Transaction
    @Query(
        """
        SELECT * FROM article
        WHERE accountId = :accountId
        AND isUnread = 1
        ORDER BY date desc
        LIMIT :limit
        """
    )
    fun queryLatestUnreadArticleFlow(accountId: Int, limit: Int): Flow<List<ArticleWithFeed>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(vararg article: Article)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOnConflictIgnore(vararg article: Article)

    @Insert
    suspend fun insertList(articles: List<Article>)

    @Delete
    suspend fun delete(vararg article: Article)

    @Update
    suspend fun update(vararg article: Article)

    @Transaction
    suspend fun insertListIfNotExist(articles: List<Article>, feed: Feed): List<Article> {
        if (articles.isEmpty()) return articles

        val existingArticles = queryArticlesByLinks(
            linkList = articles.map { it.link },
            feedId = feed.id,
            accountId = feed.accountId
        ).associateBy { it.link }

        return articles.filterNot { existingArticles.containsKey(it.link) }.also { insertList(it) }
    }

    @Query(
        """
        SELECT id, feedId, title, author, isUnread, isStarred, isHidden, highlightLabel
        FROM article
        WHERE accountId = :accountId
        AND (isUnread = 1 OR isHidden = 1 OR highlightLabel IS NOT NULL)
        AND id > :afterId
        ORDER BY id ASC
        LIMIT :limit
        """
    )
    suspend fun queryLightArticlesForFilterRulesBatch(
        accountId: Int,
        afterId: String,
        limit: Int,
    ): List<FilterRuleLightCandidate>

    @Query(
        """
        SELECT id, feedId, title, author, isUnread, isStarred, isHidden, highlightLabel
        FROM article
        WHERE accountId = :accountId
        AND id > :afterId
        ORDER BY id ASC
        LIMIT :limit
        """
    )
    suspend fun queryAllLightArticlesForFilterRulesBatch(
        accountId: Int,
        afterId: String,
        limit: Int,
    ): List<FilterRuleLightCandidate>

    @Query(
        """
        SELECT id, feedId, title, shortDescription, rawDescription, author, isUnread, isStarred, isHidden, highlightLabel
        FROM article
        WHERE accountId = :accountId
        AND (isUnread = 1 OR isHidden = 1 OR highlightLabel IS NOT NULL)
        AND id > :afterId
        ORDER BY id ASC
        LIMIT :limit
        """
    )
    suspend fun queryFullArticlesForFilterRulesBatch(
        accountId: Int,
        afterId: String,
        limit: Int,
    ): List<FilterRuleFullCandidate>

    @Query(
        """
        SELECT id, feedId, title, shortDescription, rawDescription, author, isUnread, isStarred, isHidden, highlightLabel
        FROM article
        WHERE accountId = :accountId
        AND id > :afterId
        ORDER BY id ASC
        LIMIT :limit
        """
    )
    suspend fun queryAllFullArticlesForFilterRulesBatch(
        accountId: Int,
        afterId: String,
        limit: Int,
    ): List<FilterRuleFullCandidate>

    @Query(
        """
        UPDATE article
        SET isUnread = CASE WHEN :forceMarkRead = 1 AND isStarred = 0 THEN 0 ELSE isUnread END,
            isHidden = :isHidden,
            highlightLabel = :highlightLabel
        WHERE id = :articleId
        """
    )
    suspend fun updateArticleFilterState(
        articleId: String,
        forceMarkRead: Boolean,
        isHidden: Boolean,
        highlightLabel: String?,
    )

    @Transaction
    suspend fun updateArticleFilterStates(updates: List<ArticleFilterStateUpdate>) {
        for (update in updates) {
            updateArticleFilterState(
                articleId = update.articleId,
                forceMarkRead = update.forceMarkRead,
                isHidden = update.isHidden,
                highlightLabel = update.highlightLabel,
            )
        }
    }
}

internal fun escapeSqlLikePattern(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return buildString(trimmed.length + 4) {
        for (ch in trimmed) {
            when (ch) {
                '\\', '%', '_' -> {
                    append('\\')
                    append(ch)
                }
                else -> append(ch)
            }
        }
    }
}

data class FilterRuleLightCandidate(
    val id: String,
    val feedId: String,
    val title: String,
    val author: String?,
    val isUnread: Boolean,
    val isStarred: Boolean,
    val isHidden: Boolean,
    val highlightLabel: String?,
)

data class FilterRuleFullCandidate(
    val id: String,
    val feedId: String,
    val title: String,
    val shortDescription: String,
    val rawDescription: String,
    val author: String?,
    val isUnread: Boolean,
    val isStarred: Boolean,
    val isHidden: Boolean,
    val highlightLabel: String?,
)

data class ArticleFilterStateUpdate(
    val articleId: String,
    val forceMarkRead: Boolean,
    val isHidden: Boolean,
    val highlightLabel: String?,
)

data class ArticleRetentionCandidate(
    val id: String,
    val feedId: String,
    val link: String,
    val isUnread: Boolean,
)

data class ArticleUnreadDateCandidate(
    val id: String,
    val feedId: String,
    val date: Date,
)

data class ArchivedArticleRetentionCandidate(
    val id: String,
    val feedId: String,
    val link: String,
    val updateAt: Date?,
)

data class ReadArticleCleanupCandidate(
    val id: String,
    val feedId: String,
    val link: String,
    val date: Date,
    val updateAt: Date?,
)

data class FeedDiagnosticsArticleStats(
    val feedId: String,
    val totalArticles: Int,
    val unreadArticles: Int,
    val recent30dCount: Int,
    val recent30dReadCount: Int,
    val recent7dCount: Int,
    val lastArticleDate: Date?,
    val scoredCount: Int,
    val avgValueScore: Double?,
    val highValueCount: Int,
    val lowValueCount: Int,
)
