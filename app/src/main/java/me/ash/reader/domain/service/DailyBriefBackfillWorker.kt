package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import me.ash.reader.R
import me.ash.reader.ui.ext.formatAsString
import timber.log.Timber

@HiltWorker
class DailyBriefBackfillWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val dailyBriefService: DailyBriefService,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val accountId = inputData.getInt(SyncWorker.INPUT_ACCOUNT_ID, -1)
        if (accountId == -1) return Result.success()
        val scopeLabel =
            applicationContext.getString(
                R.string.daily_brief_global_scope,
                applicationContext.getString(R.string.all),
            )
        return try {
            val generated =
                dailyBriefService.backfillRecentPastGlobalBriefs(
                    accountId = accountId,
                    scopeLabel = scopeLabel,
                    dateLabelFormatter = { it.formatAsString(applicationContext) },
                )
            Timber.i("DailyBriefBackfillWorker generated %d brief(s) for account=%d", generated, accountId)
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            Timber.w(error, "DailyBriefBackfillWorker failed for account=%d", accountId)
            Result.success()
        }
    }

    companion object {
        private const val WORK_NAME_PREFIX = "DAILY_BRIEF_AUTO_BACKFILL"
        const val WORKER_TAG = "DAILY_BRIEF_AUTO_BACKFILL_WORKER"

        internal fun workName(accountId: Int): String = "$WORK_NAME_PREFIX:$accountId"

        fun enqueueOneTimeWork(workManager: WorkManager, accountId: Int) {
            val request =
                OneTimeWorkRequestBuilder<DailyBriefBackfillWorker>()
                    .addTag(SyncWorker.ONETIME_WORK_TAG)
                    .addTag(WORKER_TAG)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .setInputData(workDataOf(SyncWorker.INPUT_ACCOUNT_ID to accountId))
                    .build()
            workManager.enqueueUniqueWork(
                workName(accountId),
                ExistingWorkPolicy.KEEP,
                request,
            )
        }
    }
}
