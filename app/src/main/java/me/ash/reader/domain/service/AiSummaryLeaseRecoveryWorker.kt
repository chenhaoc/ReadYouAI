package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.Date
import java.util.concurrent.TimeUnit
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.infrastructure.android.AiSummaryNotificationHelper

@HiltWorker
class AiSummaryLeaseRecoveryWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val taskDao: AiSummaryTaskDao,
    private val runDao: AiSummaryRunDao,
    private val notificationHelper: AiSummaryNotificationHelper,
    private val workManager: WorkManager,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val accountId = inputData.getInt(SyncWorker.INPUT_ACCOUNT_ID, -1)
        require(accountId != -1)

        val now = Date()
        taskDao.queryExpiredLeases(accountId, now).forEach { task ->
            task.leaseId?.let { leaseId ->
                runDao.settleExpiredArticle(
                    articleId = task.articleId,
                    leaseId = leaseId,
                    completedAt = now,
                    errorType = AiSummaryErrorType.INTERRUPTED,
                    errorMessage = "AI summary work was interrupted after its lease expired",
                )
            }
        }
        notifySettledAutomaticRuns(accountId)

        if (taskDao.hasPending(accountId)) {
            AiSummaryPrecomputeWorker.enqueueOneTimeWork(workManager, accountId)
        }
        taskDao.queryEarliestRunningLeaseExpiry(accountId)?.let { leaseExpiresAt ->
            enqueue(workManager, accountId, leaseExpiresAt, now)
        }
        return Result.success()
    }

    private suspend fun notifySettledAutomaticRuns(accountId: Int) {
        if (!notificationHelper.canNotify()) return
        runDao
            .claimUnnotifiedSettledAutomaticRuns(accountId = accountId, sentAt = Date())
            .forEach { run -> notificationHelper.notify(run, runDao.queryItems(run.id)) }
    }

    companion object {
        private const val WORK_NAME = "AI_SUMMARY_LEASE_RECOVERY"

        fun enqueue(
            workManager: WorkManager,
            accountId: Int,
            leaseExpiresAt: Date,
            now: Date = Date(),
        ) {
            val request =
                OneTimeWorkRequestBuilder<AiSummaryLeaseRecoveryWorker>()
                    .addTag(SyncWorker.ONETIME_WORK_TAG)
                    .addTag(AiSummaryPrecomputeWorker.WORKER_TAG)
                    .addTag(AiSummaryPrecomputeWorker.accountWorkerTag(accountId))
                    .setInputData(workDataOf(SyncWorker.INPUT_ACCOUNT_ID to accountId))
                    .setInitialDelay(
                        aiSummaryLeaseRecoveryDelayMs(leaseExpiresAt, now),
                        TimeUnit.MILLISECONDS,
                    )
                    .build()
            workManager.enqueueUniqueWork(
                "$WORK_NAME:$accountId:${leaseExpiresAt.time}",
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}

internal fun aiSummaryLeaseRecoveryDelayMs(leaseExpiresAt: Date, now: Date): Long =
    (leaseExpiresAt.time - now.time).coerceAtLeast(0L)
