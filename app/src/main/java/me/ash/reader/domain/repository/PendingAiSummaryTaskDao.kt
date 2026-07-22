package me.ash.reader.domain.repository

import java.util.Date
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.model.ai.AiSummaryTaskPriority
import me.ash.reader.domain.model.ai.AiSummaryTaskSource
import me.ash.reader.domain.model.ai.AiSummaryTaskState
import me.ash.reader.domain.model.ai.PendingAiSummaryTask

/** Temporary bridge for the old enqueuer and Worker while their callers move to the new scheduler. */
@Deprecated("Use AiSummaryTaskDao")
class PendingAiSummaryTaskDao(
    private val taskDao: AiSummaryTaskDao,
) {
    suspend fun insert(tasks: List<PendingAiSummaryTask>) {
        taskDao.insert(
            tasks.map { task ->
                AiSummaryTask(
                    articleId = task.articleId,
                    accountId = task.accountId,
                    source = AiSummaryTaskSource.AUTO_NEW,
                    priority = AiSummaryTaskPriority.AUTO_NEW,
                    state = AiSummaryTaskState.PENDING,
                    syncRunId = null,
                    leaseId = null,
                    leaseExpiresAt = null,
                    createdAt = task.createdAt,
                    updatedAt = task.createdAt,
                )
            }
        )
    }

    suspend fun queryRunnableByAccountId(
        accountId: Int,
        now: Date,
        limit: Int,
    ): List<PendingAiSummaryTask> =
        taskDao.queryPending(accountId, limit).map { task ->
            PendingAiSummaryTask(
                articleId = task.articleId,
                accountId = task.accountId,
                createdAt = task.createdAt,
                nextRunAt = Date(0L),
            )
        }

    suspend fun scheduleRetry(articleId: String, lastAttemptAt: Date, nextRunAt: Date) {
        taskDao.releaseTask(articleId, lastAttemptAt)
    }

    suspend fun deleteByArticleIds(articleIds: List<String>) {
        if (articleIds.isNotEmpty()) taskDao.deleteByArticleIds(articleIds)
    }

    suspend fun deleteByAccountId(accountId: Int) {
        taskDao.deleteByAccountId(accountId)
    }
}
