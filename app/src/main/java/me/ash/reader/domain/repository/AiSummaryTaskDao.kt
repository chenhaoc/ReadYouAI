package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.util.Date
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.ai.AiSummaryTask

@Dao
abstract class AiSummaryTaskDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(tasks: List<AiSummaryTask>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(tasks: List<AiSummaryTask>)

    @Query("SELECT * FROM ai_summary_task WHERE articleId IN (:articleIds)")
    abstract suspend fun queryByArticleIds(articleIds: List<String>): List<AiSummaryTask>

    @Query(
        """
        UPDATE ai_summary_task
        SET source = 'MANUAL', priority = 300, state = 'PENDING', syncRunId = NULL,
            leaseId = NULL, leaseExpiresAt = NULL, updatedAt = :now
        WHERE articleId IN (:articleIds) AND state IN ('STAGED', 'PENDING')
        """
    )
    protected abstract suspend fun promoteManualCandidates(articleIds: List<String>, now: Date): Int

    @Transaction
    open suspend fun attachManualCandidates(tasks: List<AiSummaryTask>, now: Date) {
        if (tasks.isEmpty()) return
        insert(tasks)
        promoteManualCandidates(tasks.map(AiSummaryTask::articleId), now)
    }

    @Query(
        """
        UPDATE ai_summary_task
        SET syncRunId = :syncRunId, updatedAt = :now
        WHERE articleId IN (:articleIds)
          AND state IN ('STAGED', 'PENDING')
          AND (syncRunId IS NULL OR syncRunId = :syncRunId)
        """
    )
    protected abstract suspend fun tagSyncCandidates(
        articleIds: List<String>,
        syncRunId: String,
        now: Date,
    ): Int

    @Transaction
    open suspend fun stageSyncCandidates(tasks: List<AiSummaryTask>, syncRunId: String, now: Date) {
        if (tasks.isEmpty()) return
        insert(tasks)
        tagSyncCandidates(tasks.map(AiSummaryTask::articleId), syncRunId, now)
    }

    @Query(
        """
        SELECT * FROM ai_summary_task
        WHERE syncRunId = :syncRunId
        ORDER BY createdAt ASC, articleId ASC
        """
    )
    abstract suspend fun queryStaged(syncRunId: String): List<AiSummaryTask>

    @Query("DELETE FROM ai_summary_task WHERE syncRunId = :syncRunId AND state = 'STAGED'")
    protected abstract suspend fun deleteNewStaged(syncRunId: String): Int

    @Query(
        """
        UPDATE ai_summary_task SET syncRunId = NULL, updatedAt = :now
        WHERE syncRunId = :syncRunId
        """
    )
    protected abstract suspend fun clearSyncCandidateTags(syncRunId: String, now: Date): Int

    @Transaction
    open suspend fun discardStaged(syncRunId: String, now: Date): Int {
        val deleted = deleteNewStaged(syncRunId)
        clearSyncCandidateTags(syncRunId, now)
        return deleted
    }

    @Query(
        """
        UPDATE ai_summary_task
        SET source = CASE WHEN priority < 200 THEN 'AUTO_NEW' ELSE source END,
            priority = CASE WHEN priority < 200 THEN 200 ELSE priority END,
            state = 'PENDING', syncRunId = NULL, leaseId = NULL, leaseExpiresAt = NULL,
            updatedAt = :now
        WHERE articleId IN (:articleIds) AND state IN ('STAGED', 'PENDING')
        """
    )
    protected abstract suspend fun activateAutomaticNew(
        articleIds: List<String>,
        now: Date,
    ): Int

    @Query(
        """
        UPDATE ai_summary_task
        SET source = CASE WHEN priority < 100 THEN 'AUTO_BACKFILL' ELSE source END,
            priority = CASE WHEN priority < 100 THEN 100 ELSE priority END,
            state = 'PENDING', syncRunId = NULL, leaseId = NULL, leaseExpiresAt = NULL,
            updatedAt = :now
        WHERE articleId IN (:articleIds) AND state IN ('STAGED', 'PENDING')
        """
    )
    protected abstract suspend fun activateAutomaticBackfill(
        articleIds: List<String>,
        now: Date,
    ): Int

    @Transaction
    open suspend fun activateAutomaticCandidates(
        newTasks: List<AiSummaryTask>,
        backfillTasks: List<AiSummaryTask>,
        syncRunId: String,
        now: Date,
    ) {
        val tasks = newTasks + backfillTasks
        if (tasks.isNotEmpty()) insert(tasks)
        if (newTasks.isNotEmpty()) activateAutomaticNew(newTasks.map(AiSummaryTask::articleId), now)
        if (backfillTasks.isNotEmpty()) {
            activateAutomaticBackfill(backfillTasks.map(AiSummaryTask::articleId), now)
        }
        deleteNewStaged(syncRunId)
        clearSyncCandidateTags(syncRunId, now)
    }

    @Query("SELECT COUNT(*) FROM ai_summary_task WHERE accountId = :accountId AND state = 'PENDING'")
    abstract suspend fun countPending(accountId: Int): Int

    @Query("SELECT EXISTS(SELECT 1 FROM ai_summary_task WHERE accountId = :accountId AND state = 'PENDING')")
    abstract suspend fun hasPending(accountId: Int): Boolean

    @Query("SELECT COUNT(*) FROM ai_summary_task WHERE accountId = :accountId AND state = 'PENDING'")
    abstract fun observePendingCount(accountId: Int): Flow<Int>

    @Query(
        """
        SELECT * FROM ai_summary_task
        WHERE accountId = :accountId AND state = 'PENDING'
        ORDER BY priority DESC, createdAt ASC, articleId ASC
        LIMIT :limit
        """
    )
    abstract suspend fun queryPending(accountId: Int, limit: Int): List<AiSummaryTask>

    @Query(
        """
        SELECT articleId FROM ai_summary_task
        WHERE accountId = :accountId AND state = 'PENDING'
          AND articleId NOT IN (:excludedArticleIds)
        ORDER BY priority DESC, createdAt ASC, articleId ASC
        LIMIT :limit
        """
    )
    protected abstract suspend fun queryPendingIds(
        accountId: Int,
        excludedArticleIds: List<String>,
        limit: Int,
    ): List<String>

    @Query(
        """
        UPDATE ai_summary_task
        SET state = 'RUNNING', leaseId = :leaseId, leaseExpiresAt = :leaseExpiresAt,
            updatedAt = :now
        WHERE articleId IN (:articleIds) AND state = 'PENDING'
        """
    )
    protected abstract suspend fun claimPendingIds(
        articleIds: List<String>,
        leaseId: String,
        now: Date,
        leaseExpiresAt: Date,
    ): Int

    @Query(
        """
        SELECT * FROM ai_summary_task
        WHERE leaseId = :leaseId AND state = 'RUNNING' AND articleId IN (:articleIds)
        ORDER BY priority DESC, createdAt ASC, articleId ASC
        """
    )
    protected abstract suspend fun queryClaimed(leaseId: String, articleIds: List<String>): List<AiSummaryTask>

    @Transaction
    open suspend fun claimPending(
        accountId: Int,
        leaseId: String,
        now: Date,
        leaseExpiresAt: Date,
        limit: Int,
        excludedArticleIds: Set<String> = emptySet(),
    ): List<AiSummaryTask> {
        if (limit <= 0) return emptyList()
        val articleIds =
            queryPendingIds(
                accountId = accountId,
                excludedArticleIds = excludedArticleIds.ifEmpty { setOf(NO_ARTICLE_ID) }.toList(),
                limit = limit,
            )
        if (articleIds.isEmpty()) return emptyList()
        claimPendingIds(articleIds, leaseId, now, leaseExpiresAt)
        return queryClaimed(leaseId, articleIds)
    }

    private companion object {
        const val NO_ARTICLE_ID = "\u0000"
    }

    @Query(
        """
        UPDATE ai_summary_task
        SET leaseExpiresAt = :leaseExpiresAt, updatedAt = :now
        WHERE articleId = :articleId AND state = 'RUNNING' AND leaseId = :leaseId
        """
    )
    abstract suspend fun renewLease(
        articleId: String,
        leaseId: String,
        now: Date,
        leaseExpiresAt: Date,
    ): Int

    @Query(
        """
        SELECT * FROM ai_summary_task
        WHERE accountId = :accountId AND state = 'RUNNING'
          AND leaseExpiresAt IS NOT NULL AND leaseExpiresAt <= :now
        ORDER BY leaseExpiresAt ASC, articleId ASC
        """
    )
    abstract suspend fun queryExpiredLeases(accountId: Int, now: Date): List<AiSummaryTask>

    @Query(
        """
        SELECT MIN(leaseExpiresAt) FROM ai_summary_task
        WHERE accountId = :accountId AND state = 'RUNNING' AND leaseExpiresAt IS NOT NULL
        """
    )
    abstract suspend fun queryEarliestRunningLeaseExpiry(accountId: Int): Date?

    @Query(
        """
        SELECT DISTINCT accountId FROM ai_summary_task
        WHERE state IN ('PENDING', 'RUNNING')
        ORDER BY accountId
        """
    )
    abstract suspend fun queryAccountIdsWithUnfinishedTasks(): List<Int>

    @Query("SELECT * FROM ai_summary_task WHERE articleId = :articleId")
    abstract suspend fun queryByArticleId(articleId: String): AiSummaryTask?

    @Query("DELETE FROM ai_summary_task WHERE articleId = :articleId")
    abstract suspend fun deleteByArticleId(articleId: String): Int

    @Query("DELETE FROM ai_summary_task WHERE articleId IN (:articleIds)")
    abstract suspend fun deleteByArticleIds(articleIds: List<String>): Int

    @Query("DELETE FROM ai_summary_task WHERE accountId = :accountId")
    abstract suspend fun deleteByAccountId(accountId: Int): Int

    @Query(
        """
        DELETE FROM ai_summary_task
        WHERE accountId = :accountId AND state = 'PENDING'
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.articleId = ai_summary_task.articleId
                AND item.state IN ('WAITING', 'RUNNING')
          )
        """
    )
    abstract suspend fun deleteUnreferencedPending(accountId: Int): Int
}
