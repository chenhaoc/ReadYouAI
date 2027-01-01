package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.util.Date
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryErrorType

@Dao
abstract class AiSummaryRunDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertRun(run: AiSummaryRun)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertRuns(runs: List<AiSummaryRun>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertItems(items: List<AiSummaryRunItem>)

    @Query(
        """
        UPDATE ai_summary_run_item
        SET state = 'SKIPPED', completedAt = :completedAt,
            errorType = 'CONFIG_UNAVAILABLE', errorMessage = :errorMessage
        WHERE state IN ('WAITING', 'RUNNING')
          AND runId IN (
              SELECT id FROM ai_summary_run WHERE accountId = :accountId AND status = 'ACTIVE'
          )
        """
    )
    protected abstract suspend fun settleUnavailableItems(
        accountId: Int,
        completedAt: Date,
        errorMessage: String,
    ): Int

    @Query(
        """
        UPDATE ai_summary_run
        SET status = CASE WHEN supersededAt IS NULL THEN 'COMPLETED' ELSE 'SUPERSEDED' END,
            completedAt = :completedAt
        WHERE accountId = :accountId AND status = 'ACTIVE'
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = ai_summary_run.id AND item.state IN ('WAITING', 'RUNNING')
          )
        """
    )
    protected abstract suspend fun finishUnavailableRuns(accountId: Int, completedAt: Date): Int

    @Query("DELETE FROM ai_summary_task WHERE accountId = :accountId")
    protected abstract suspend fun deleteUnavailableTasks(accountId: Int): Int

    // Cascades to ai_summary_run_item via FK. Used when an account is deleted or its data cleared,
    // so AI summary run history does not outlive the account.
    @Query("DELETE FROM ai_summary_run WHERE accountId = :accountId")
    abstract suspend fun deleteRunsByAccountId(accountId: Int): Int

    @Transaction
    open suspend fun settleUnavailableAccount(accountId: Int, completedAt: Date): Int {
        val updated =
            settleUnavailableItems(
                accountId = accountId,
                completedAt = completedAt,
                errorMessage = "AI summary is disabled or not configured",
            )
        finishUnavailableRuns(accountId, completedAt)
        deleteUnavailableTasks(accountId)
        pruneHistoryAfterSettlement(accountId)
        return updated
    }

    @Query(
        """
        SELECT id FROM ai_summary_run
        WHERE accountId = :accountId AND trigger = :trigger
          AND status = 'ACTIVE' AND supersededAt IS NULL
        """
    )
    protected abstract suspend fun queryOpenRunIds(accountId: Int, trigger: String): List<String>

    @Query(
        """
        UPDATE ai_summary_run_item
        SET state = 'SUPERSEDED', completedAt = :now
        WHERE runId IN (:runIds) AND state = 'WAITING'
        """
    )
    protected abstract suspend fun supersedeWaitingItems(runIds: List<String>, now: Date): Int

    @Query("UPDATE ai_summary_run SET supersededAt = :now WHERE id IN (:runIds)")
    protected abstract suspend fun markRunsSuperseded(runIds: List<String>, now: Date): Int

    @Query(
        """
        UPDATE ai_summary_run
        SET status = 'SUPERSEDED', completedAt = :now
        WHERE id IN (:runIds)
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = ai_summary_run.id AND item.state IN ('WAITING', 'RUNNING')
          )
        """
    )
    protected abstract suspend fun finishSupersededRunsWithoutLiveItems(
        runIds: List<String>,
        now: Date,
    ): Int

    @Transaction
    open suspend fun supersedeOpenManualRuns(accountId: Int, now: Date): List<String> {
        return supersedeOpenRuns(accountId, "MANUAL", now)
    }

    @Transaction
    open suspend fun supersedeOpenAutomaticRuns(accountId: Int, now: Date): List<String> {
        return supersedeOpenRuns(accountId, "AUTO_SYNC", now)
    }

    private suspend fun supersedeOpenRuns(accountId: Int, trigger: String, now: Date): List<String> {
        val runIds = queryOpenRunIds(accountId, trigger)
        if (runIds.isEmpty()) return emptyList()
        supersedeWaitingItems(runIds, now)
        markRunsSuperseded(runIds, now)
        finishSupersededRunsWithoutLiveItems(runIds, now)
        return runIds
    }

    @Query("SELECT * FROM ai_summary_run WHERE id = :runId")
    abstract suspend fun queryRun(runId: String): AiSummaryRun?

    @Query(
        """
        SELECT * FROM ai_summary_run
        WHERE accountId = :accountId
          AND trigger = 'AUTO_SYNC'
          AND status IN ('COMPLETED', 'SUPERSEDED')
          AND notificationSentAt IS NULL
          AND EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = ai_summary_run.id AND item.requestStartedAt IS NOT NULL
          )
        ORDER BY completedAt ASC, id ASC
        """
    )
    protected abstract suspend fun queryUnnotifiedSettledAutomaticRuns(
        accountId: Int,
    ): List<AiSummaryRun>

    @Query(
        """
        UPDATE ai_summary_run
        SET notificationSentAt = :sentAt
        WHERE id = :runId AND notificationSentAt IS NULL
        """
    )
    protected abstract suspend fun markNotificationSent(runId: String, sentAt: Date): Int

    @Transaction
    open suspend fun claimUnnotifiedSettledAutomaticRuns(
        accountId: Int,
        sentAt: Date,
    ): List<AiSummaryRun> {
        return queryUnnotifiedSettledAutomaticRuns(accountId).filter {
            markNotificationSent(it.id, sentAt) == 1
        }
    }

    @Query("SELECT * FROM ai_summary_run WHERE id = :runId")
    abstract fun observeRun(runId: String): Flow<AiSummaryRun?>

    @Query("SELECT * FROM ai_summary_run_item WHERE runId = :runId ORDER BY articlePublishedAt DESC, articleId DESC")
    abstract suspend fun queryItems(runId: String): List<AiSummaryRunItem>

    @Query("SELECT * FROM ai_summary_run_item WHERE runId = :runId ORDER BY articlePublishedAt DESC, articleId DESC")
    abstract fun observeItems(runId: String): Flow<List<AiSummaryRunItem>>

    @Query("SELECT * FROM ai_summary_run_item WHERE articleId = :articleId ORDER BY createdAt ASC, runId ASC")
    abstract suspend fun queryItemsByArticleId(articleId: String): List<AiSummaryRunItem>

    @Query(
        """
        SELECT * FROM ai_summary_run
        WHERE accountId = :accountId
        ORDER BY createdAt DESC, id DESC
        LIMIT :limit
        """
    )
    abstract fun observeRecentRuns(accountId: Int, limit: Int): Flow<List<AiSummaryRun>>

    @Query(
        """
        SELECT item.* FROM ai_summary_run_item item
        INNER JOIN ai_summary_run run ON run.id = item.runId
        WHERE run.accountId = :accountId
        ORDER BY run.createdAt DESC, run.id DESC, item.articlePublishedAt DESC, item.articleId DESC
        """
    )
    abstract fun observeItemsForAccount(accountId: Int): Flow<List<AiSummaryRunItem>>

    @Query(
        """
        SELECT DISTINCT item.articleId FROM ai_summary_run_item item
        INNER JOIN ai_summary_run run ON run.id = item.runId
        WHERE item.articleId IN (:articleIds)
          AND item.state = 'RUNNING' AND item.requestStartedAt IS NOT NULL
          AND run.status = 'ACTIVE'
        """
    )
    abstract suspend fun queryRequestStartedArticleIds(articleIds: List<String>): List<String>

    @Query(
        """
        UPDATE ai_summary_run_item
        SET state = 'RUNNING'
        WHERE articleId = :articleId AND state = 'WAITING'
        """
    )
    abstract suspend fun markLinkedItemsRunning(articleId: String): Int

    @Query(
        """
        UPDATE ai_summary_run_item
        SET state = 'RUNNING', clientRequestId = :clientRequestId,
            requestStartedAt = :startedAt
        WHERE articleId = :articleId AND state IN ('WAITING', 'RUNNING')
          AND EXISTS (
              SELECT 1 FROM ai_summary_task task
              WHERE task.articleId = :articleId AND task.state = 'RUNNING'
                AND task.leaseId = :leaseId
                AND task.leaseExpiresAt > :startedAt
          )
        """
    )
    protected abstract suspend fun markRequestStartedItems(
        articleId: String,
        leaseId: String,
        clientRequestId: String,
        startedAt: Date,
    ): Int

    @Query(
        """
        UPDATE ai_summary_run
        SET startedAt = COALESCE(startedAt, :startedAt)
        WHERE id IN (
            SELECT runId FROM ai_summary_run_item WHERE articleId = :articleId
        ) AND status = 'ACTIVE'
        """
    )
    protected abstract suspend fun markLinkedRunsStarted(articleId: String, startedAt: Date): Int

    @Transaction
    open suspend fun markRequestStarted(
        articleId: String,
        leaseId: String,
        clientRequestId: String,
        startedAt: Date,
    ): Int {
        val updated = markRequestStartedItems(articleId, leaseId, clientRequestId, startedAt)
        if (updated > 0) markLinkedRunsStarted(articleId, startedAt)
        return updated
    }

    @Query(
        """
        UPDATE ai_summary_run_item
        SET providerRequestId = :providerRequestId, responseReceivedAt = :receivedAt
        WHERE articleId = :articleId AND state = 'RUNNING'
          AND EXISTS (
              SELECT 1 FROM ai_summary_task task
              WHERE task.articleId = :articleId AND task.state = 'RUNNING'
                AND task.leaseId = :leaseId
                AND task.leaseExpiresAt > :receivedAt
          )
        """
    )
    abstract suspend fun markResponseReceived(
        articleId: String,
        leaseId: String,
        providerRequestId: String?,
        receivedAt: Date,
    ): Int

    @Query(
        """
        UPDATE ai_summary_run_item
        SET persistedAt = :persistedAt
        WHERE articleId = :articleId AND state = 'RUNNING'
          AND EXISTS (
              SELECT 1 FROM ai_summary_task task
              WHERE task.articleId = :articleId AND task.state = 'RUNNING'
                AND task.leaseId = :leaseId
                AND task.leaseExpiresAt > :persistedAt
          )
        """
    )
    abstract suspend fun markPersisted(articleId: String, leaseId: String, persistedAt: Date): Int

    @Query(
        """
        UPDATE article
        SET aiSummary = :summary,
            aiValueScore = :valueScore,
            aiValueReason = :valueReason
        WHERE id = :articleId
          AND (aiSummary IS NULL OR TRIM(aiSummary) = '')
          AND EXISTS (
              SELECT 1 FROM ai_summary_task task
              WHERE task.articleId = :articleId AND task.state = 'RUNNING'
                AND task.leaseId = :leaseId
                AND task.leaseExpiresAt > :persistedAt
          )
        """
    )
    protected abstract suspend fun persistArticleSummaryIfOwned(
        articleId: String,
        leaseId: String,
        summary: String,
        valueScore: Int?,
        valueReason: String?,
        persistedAt: Date,
    ): Int

    @Query(
        """
        UPDATE ai_summary_run_item
        SET state = :state, completedAt = :completedAt, durationMs = :durationMs,
            errorType = :errorType, errorMessage = :errorMessage
        WHERE articleId = :articleId AND state IN ('WAITING', 'RUNNING')
        """
    )
    protected abstract suspend fun settleLinkedItems(
        articleId: String,
        state: String,
        completedAt: Date,
        durationMs: Long?,
        errorType: String?,
        errorMessage: String?,
    ): Int

    @Query(
        """
        SELECT accountId FROM ai_summary_task
        WHERE articleId = :articleId AND state = 'RUNNING' AND leaseId = :leaseId
          AND leaseExpiresAt > :settledAt
        """
    )
    protected abstract suspend fun queryOwnedAccountId(
        articleId: String,
        leaseId: String,
        settledAt: Date,
    ): Int?

    @Query(
        """
        SELECT accountId FROM ai_summary_task
        WHERE articleId = :articleId AND state = 'RUNNING' AND leaseId = :leaseId
        """
    )
    protected abstract suspend fun queryOwnedAccountIdWithoutExpiry(
        articleId: String,
        leaseId: String,
    ): Int?

    @Query(
        """
        UPDATE ai_summary_run
        SET status = CASE WHEN supersededAt IS NULL THEN 'COMPLETED' ELSE 'SUPERSEDED' END,
            completedAt = :completedAt
        WHERE status = 'ACTIVE'
          AND id IN (
              SELECT runId FROM ai_summary_run_item WHERE articleId = :articleId
          )
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = ai_summary_run.id AND item.state IN ('WAITING', 'RUNNING')
          )
        """
    )
    protected abstract suspend fun finishSettledLinkedRuns(articleId: String, completedAt: Date): Int

    @Query(
        """
        DELETE FROM ai_summary_task
        WHERE articleId = :articleId AND state = 'RUNNING' AND leaseId = :leaseId
          AND leaseExpiresAt > :settledAt
        """
    )
    protected abstract suspend fun deletePhysicalTask(
        articleId: String,
        leaseId: String,
        settledAt: Date,
    ): Int

    @Query(
        """
        DELETE FROM ai_summary_task
        WHERE articleId = :articleId AND state = 'RUNNING' AND leaseId = :leaseId
        """
    )
    protected abstract suspend fun deleteExpiredPhysicalTask(
        articleId: String,
        leaseId: String,
    ): Int

    @Transaction
    open suspend fun settleArticle(
        articleId: String,
        leaseId: String,
        state: String,
        completedAt: Date,
        durationMs: Long? = null,
        errorType: String? = null,
        errorMessage: String? = null,
    ): Int {
        val accountId = queryOwnedAccountId(articleId, leaseId, completedAt) ?: return 0
        val updated =
            settleLinkedItems(
                articleId = articleId,
                state = state,
                completedAt = completedAt,
                durationMs = durationMs,
                errorType = errorType,
                errorMessage = errorMessage,
            )
        finishSettledLinkedRuns(articleId, completedAt)
        deletePhysicalTask(articleId, leaseId, completedAt)
        pruneHistoryAfterSettlement(accountId)
        return updated
    }

    @Transaction
    open suspend fun settleArticleFailure(
        articleId: String,
        leaseId: String,
        state: String,
        completedAt: Date,
        durationMs: Long? = null,
        errorType: String? = null,
        errorMessage: String? = null,
    ): Int {
        val accountId = queryOwnedAccountId(articleId, leaseId, completedAt) ?: return 0
        val updated =
            settleLinkedItems(
                articleId = articleId,
                state = state,
                completedAt = completedAt,
                durationMs = durationMs,
                errorType = errorType,
                errorMessage = errorMessage,
            )
        finishSettledLinkedRuns(articleId, completedAt)
        deletePhysicalTask(articleId, leaseId, completedAt)
        pruneHistoryAfterSettlement(accountId)
        return updated
    }

    @Transaction
    open suspend fun persistAndSettleArticle(
        articleId: String,
        leaseId: String,
        summary: String,
        completedAt: Date,
        durationMs: Long?,
        valueScore: Int? = null,
        valueReason: String? = null,
    ): Int {
        val accountId = queryOwnedAccountId(articleId, leaseId, completedAt) ?: return 0
        if (
            persistArticleSummaryIfOwned(
                articleId = articleId,
                leaseId = leaseId,
                summary = summary,
                valueScore = valueScore,
                valueReason = valueReason,
                persistedAt = completedAt,
            ) == 0
        ) {
            val updated =
                settleLinkedItems(
                    articleId = articleId,
                    state = AiSummaryRunItemState.SKIPPED,
                    completedAt = completedAt,
                    durationMs = durationMs,
                    errorType = AiSummaryErrorType.ARTICLE_STATE_CHANGED,
                    errorMessage = "Article changed before AI summary was persisted",
                )
            finishSettledLinkedRuns(articleId, completedAt)
            deletePhysicalTask(articleId, leaseId, completedAt)
            pruneHistoryAfterSettlement(accountId)
            return updated
        }
        markPersisted(articleId, leaseId, completedAt)
        val updated =
            settleLinkedItems(
                articleId = articleId,
                state = AiSummaryRunItemState.SUCCEEDED,
                completedAt = completedAt,
                durationMs = durationMs,
                errorType = null,
                errorMessage = null,
            )
        finishSettledLinkedRuns(articleId, completedAt)
        deletePhysicalTask(articleId, leaseId, completedAt)
        pruneHistoryAfterSettlement(accountId)
        return updated
    }

    @Transaction
    open suspend fun settleExpiredArticle(
        articleId: String,
        leaseId: String,
        completedAt: Date,
        errorType: String,
        errorMessage: String,
    ): Int {
        val accountId = queryOwnedAccountIdWithoutExpiry(articleId, leaseId) ?: return 0
        val updated =
            settleLinkedItems(
                articleId = articleId,
                state = AiSummaryRunItemState.FAILED,
                completedAt = completedAt,
                durationMs = null,
                errorType = errorType,
                errorMessage = errorMessage,
            )
        finishSettledLinkedRuns(articleId, completedAt)
        deleteExpiredPhysicalTask(articleId, leaseId)
        pruneHistoryAfterSettlement(accountId)
        return updated
    }

    private suspend fun pruneHistoryAfterSettlement(accountId: Int) {
        while (countRuns(accountId) > MAX_RETAINED_RUNS || countItems(accountId) > MAX_RETAINED_ITEMS) {
            val run = queryOldestDeletableTerminalRun(accountId) ?: break
            if (deleteRun(run.id) == 0) break
        }
    }

    @Query("DELETE FROM ai_summary_run WHERE id = :runId")
    abstract suspend fun deleteRun(runId: String): Int

    @Query("SELECT COUNT(*) FROM ai_summary_run WHERE accountId = :accountId")
    abstract suspend fun countRuns(accountId: Int): Int

    @Query(
        """
        SELECT COUNT(*) FROM ai_summary_run run
        WHERE run.accountId = :accountId
          AND run.status IN ('COMPLETED', 'SUPERSEDED')
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = run.id AND item.state IN ('WAITING', 'RUNNING')
          )
        """
    )
    abstract suspend fun countDeletableTerminalRuns(accountId: Int): Int

    @Query(
        """
        DELETE FROM ai_summary_run
        WHERE accountId = :accountId
          AND status IN ('COMPLETED', 'SUPERSEDED')
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = ai_summary_run.id AND item.state IN ('WAITING', 'RUNNING')
          )
        """
    )
    abstract suspend fun deleteDeletableTerminalRuns(accountId: Int): Int

    @Query("SELECT COUNT(*) FROM ai_summary_run_item WHERE runId = :runId")
    abstract suspend fun countItemsByRunId(runId: String): Int

    @Query(
        """
        SELECT COUNT(*) FROM ai_summary_run_item item
        INNER JOIN ai_summary_run run ON run.id = item.runId
        WHERE run.accountId = :accountId
        """
    )
    abstract suspend fun countItems(accountId: Int): Int

    @Query(
        """
        SELECT run.* FROM ai_summary_run run
        WHERE run.accountId = :accountId
          AND run.status IN ('COMPLETED', 'SUPERSEDED')
          AND NOT EXISTS (
              SELECT 1 FROM ai_summary_run_item item
              WHERE item.runId = run.id AND item.state IN ('WAITING', 'RUNNING')
          )
        ORDER BY run.createdAt ASC, run.id ASC
        LIMIT 1
        """
    )
    abstract suspend fun queryOldestDeletableTerminalRun(accountId: Int): AiSummaryRun?

    private companion object {
        const val MAX_RETAINED_RUNS = 20
        const val MAX_RETAINED_ITEMS = 1_000
    }
}
