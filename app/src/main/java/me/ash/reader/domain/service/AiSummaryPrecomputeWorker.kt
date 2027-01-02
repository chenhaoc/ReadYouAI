package me.ash.reader.domain.service

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.model.ai.AiSummaryWorkerState
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryRepository
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.infrastructure.android.AiSummaryNotificationHelper
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.collectConfiguredAiSecrets
import me.ash.reader.infrastructure.preference.isAiConfiguredFor
import me.ash.reader.infrastructure.preference.resolveAiConfig
import me.ash.reader.infrastructure.preference.Settings
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
import me.ash.reader.ui.page.home.reading.isArticleTooShortForAiSummary
import me.ash.reader.ui.page.home.reading.resolveAiSummarizationPrompt
import timber.log.Timber

@HiltWorker
class AiSummaryPrecomputeWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val articleDao: ArticleDao,
    private val aiSummaryTaskDao: AiSummaryTaskDao,
    private val aiSummaryRunDao: AiSummaryRunDao,
    private val aiSummaryRepository: AiSummaryRepository,
    private val settingsProvider: SettingsProvider,
    private val readerCacheHelper: ReaderCacheHelper,
    private val aiSummaryNotificationHelper: AiSummaryNotificationHelper,
    private val workManager: WorkManager,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val accountId = inputData.getInt(SyncWorker.INPUT_ACCOUNT_ID, -1)
        require(accountId != -1)

        val now = Date()
        val settings = settingsProvider.settings
        if (!settings.canPrecomputeAiSummary()) {
            aiSummaryRunDao.settleUnavailableAccount(accountId, now)
            notifySettledAutomaticRuns(accountId)
            return Result.success()
        }

        recoverExpiredLeases(accountId, now)
        val leaseId = UUID.randomUUID().toString()
        val tasks =
            aiSummaryTaskDao.claimPending(
                accountId = accountId,
                leaseId = leaseId,
                now = now,
                leaseExpiresAt = Date(now.time + SEGMENT_LEASE_MS),
                limit = SEGMENT_SIZE,
            )

        try {
            if (tasks.isNotEmpty()) {
                val semaphore = Semaphore(MAX_PARALLELISM)
                coroutineScope {
                    tasks
                        .map { task ->
                            async {
                                // try wraps withPermit so cancellation while waiting on the
                                // semaphore still settles the claimed task: the acquire()
                                // suspension throws CancellationException outside an inner try.
                                try {
                                    semaphore.withPermit {
                                        processTask(task = task, leaseId = leaseId, settings = settings)
                                    }
                                } catch (error: CancellationException) {
                                    withContext(NonCancellable) {
                                        settleFailure(
                                            task = task,
                                            leaseId = leaseId,
                                            startedAt = null,
                                            errorType = AiSummaryErrorType.INTERRUPTED,
                                            error = error,
                                            secrets = settings.collectConfiguredAiSecrets(AiFeatureScene.SUMMARY),
                                        )
                                    }
                                    throw error
                                } catch (error: Throwable) {
                                    settleFailure(
                                        task = task,
                                        leaseId = leaseId,
                                        startedAt = null,
                                        errorType = AiSummaryErrorClassifier.classify(error),
                                        error = error,
                                        secrets = settings.collectConfiguredAiSecrets(AiFeatureScene.SUMMARY),
                                    )
                                }
                            }
                        }
                        .awaitAll()
                }
            }
        } finally {
            // The recovery tail must run even if the worker is cancelled: otherwise claimed
            // tasks stay RUNNING and no LeaseRecovery is armed for the next-earliest lease.
            withContext(NonCancellable) {
                val completedAt = Date()
                recoverExpiredLeases(accountId, completedAt)
                notifySettledAutomaticRuns(accountId)
                if (aiSummaryTaskDao.hasPending(accountId)) {
                    enqueueContinuation(workManager = workManager, accountId = accountId)
                }
                aiSummaryTaskDao.queryEarliestRunningLeaseExpiry(accountId)?.let { leaseExpiresAt ->
                    AiSummaryLeaseRecoveryWorker.enqueue(
                        workManager = workManager,
                        accountId = accountId,
                        leaseExpiresAt = leaseExpiresAt,
                        now = completedAt,
                    )
                }
            }
        }
        return Result.success()
    }

    private suspend fun notifySettledAutomaticRuns(accountId: Int) {
        if (!aiSummaryNotificationHelper.canNotify()) return
        aiSummaryRunDao
            .claimUnnotifiedSettledAutomaticRuns(accountId = accountId, sentAt = Date())
            .forEach { run ->
                aiSummaryNotificationHelper.notify(run, aiSummaryRunDao.queryItems(run.id))
            }
    }

    private suspend fun recoverExpiredLeases(accountId: Int, now: Date) {
        aiSummaryTaskDao.queryExpiredLeases(accountId, now).forEach { task ->
            val leaseId = task.leaseId ?: return@forEach
            aiSummaryRunDao.settleExpiredArticle(
                articleId = task.articleId,
                leaseId = leaseId,
                completedAt = now,
                errorType = AiSummaryErrorType.INTERRUPTED,
                errorMessage = "AI summary work was interrupted after its lease expired",
            )
        }
    }

    private suspend fun processTask(task: AiSummaryTask, leaseId: String, settings: Settings) {
        val articleWithFeed = articleDao.queryById(task.articleId)
        if (articleWithFeed == null) {
            settleSkipped(task, leaseId, "Article no longer exists")
            return
        }
        if (!articleWithFeed.feed.isAutoSummary) {
            settleSkipped(task, leaseId, "Feed auto summary is disabled")
            return
        }
        if (!articleWithFeed.article.aiSummary.isNullOrBlank()) {
            settleSkipped(task, leaseId, "Article already has an AI summary")
            return
        }

        val articleContent =
            readerCacheHelper
                .readFullContent(articleId = task.articleId, accountId = task.accountId)
                .getOrNull()
                ?.takeIf(String::isNotBlank)
                ?: articleWithFeed.article.rawDescription.takeIf(String::isNotBlank)
                ?: articleWithFeed.article.shortDescription.takeIf(String::isNotBlank)
                ?: run {
                    settleSkipped(task, leaseId, "Article has no summarizable content")
                    return
                }
        if (isArticleTooShortForAiSummary(articleContent, settings.aiSummaryMinLength.value)) {
            settleSkipped(task, leaseId, "Article is too short for AI summary")
            return
        }

        // This milestone is deliberately recorded immediately before the model call. Preflight skips
        // must remain distinguishable from requests that actually reached the provider.
        val startedAt = Date()
        if (
            aiSummaryTaskDao.renewLease(
                articleId = task.articleId,
                leaseId = leaseId,
                now = startedAt,
                leaseExpiresAt = Date(startedAt.time + ACTIVE_REQUEST_LEASE_MS),
            ) == 0
        ) {
            return
        }
        val clientRequestId = UUID.randomUUID().toString()
        if (aiSummaryRunDao.markRequestStarted(task.articleId, leaseId, clientRequestId, startedAt) == 0) {
            return
        }

        val latestSettings = settingsProvider.settings
        val aiConfig = latestSettings.resolveAiConfig(AiFeatureScene.SUMMARY)
        when (
            val result =
                aiSummaryRepository.summarizeArticleWithMetadata(
                    baseUrl = aiConfig.baseUrl,
                    apiKey = aiConfig.apiKey,
                    model = aiConfig.effectiveModel,
                    prompt = resolveAiSummarizationPrompt(latestSettings.aiSummarizationPrompt.value),
                    articleContent = articleContent,
                    enableValueScore = latestSettings.aiValueScoreEnabled.value,
                    valueScoreCriteria = latestSettings.aiValueScoreCriteria.value,
                )
        ) {
            is ApiResult.Success -> {
                try {
                    val responseReceivedAt = Date()
                    if (
                        aiSummaryRunDao.markResponseReceived(
                            task.articleId,
                            leaseId,
                            result.data.providerRequestId,
                            responseReceivedAt,
                        ) == 0
                    ) {
                        return
                    }
                    val completedAt = Date()
                    aiSummaryRunDao.persistAndSettleArticle(
                        articleId = task.articleId,
                        leaseId = leaseId,
                        summary = result.data.summary,
                        completedAt = completedAt,
                        durationMs = completedAt.time - startedAt.time,
                        valueScore = result.data.valueScore,
                        valueReason = result.data.valueReason,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    settleFailure(
                        task = task,
                        leaseId = leaseId,
                        startedAt = startedAt,
                        errorType = AiSummaryErrorType.DB_WRITE,
                        error = error,
                        secrets = latestSettings.collectConfiguredAiSecrets(AiFeatureScene.SUMMARY),
                    )
                }
            }
            is ApiResult.BizError,
            is ApiResult.NetworkError,
            is ApiResult.UnknownError -> {
                settleFailure(
                    task = task,
                    leaseId = leaseId,
                    startedAt = startedAt,
                    errorType = AiSummaryErrorClassifier.classify(result),
                    error = result.errorOrThrowable(),
                    secrets = latestSettings.collectConfiguredAiSecrets(AiFeatureScene.SUMMARY),
                )
            }
        }
    }

    private suspend fun settleSkipped(task: AiSummaryTask, leaseId: String, message: String) {
        aiSummaryRunDao.settleArticle(
            articleId = task.articleId,
            leaseId = leaseId,
            state = AiSummaryRunItemState.SKIPPED,
            completedAt = Date(),
            errorMessage = message,
        )
    }

    private suspend fun settleFailure(
        task: AiSummaryTask,
        leaseId: String,
        startedAt: Date?,
        errorType: String,
        error: Throwable,
        secrets: Collection<String> = emptyList(),
    ) {
        val completedAt = Date()
        Timber.w(error, "Background AI summary failed for article %s", task.articleId)
        aiSummaryRunDao.settleArticleFailure(
            articleId = task.articleId,
            leaseId = leaseId,
            state = AiSummaryRunItemState.FAILED,
            completedAt = completedAt,
            durationMs = startedAt?.let { completedAt.time - it.time },
            errorType = errorType,
            errorMessage = AiSummaryErrorClassifier.sanitize(error.message, secrets),
        )
    }

    private fun Settings.canPrecomputeAiSummary(): Boolean =
        aiBackgroundSummary.value && isAiConfiguredFor(AiFeatureScene.SUMMARY)

    private fun enqueueContinuation(workManager: WorkManager, accountId: Int) {
        workManager.enqueueUniqueWork(
            SyncWorker.postSyncWorkName(accountId),
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request(accountId),
        )
    }

    private fun ApiResult<*>.errorOrThrowable(): Throwable =
        when (this) {
            is ApiResult.BizError -> exception
            is ApiResult.NetworkError -> exception
            is ApiResult.UnknownError -> throwable
            is ApiResult.Success -> IllegalStateException("Successful result has no error")
        }

    companion object {
        private const val SEGMENT_SIZE = 12
        private const val MAX_PARALLELISM = 3
        private const val REQUEST_TIMEOUT_MS = 120_000L
        private const val ACTIVE_REQUEST_LEASE_MS = REQUEST_TIMEOUT_MS + 30_000L
        private const val SEGMENT_LEASE_MS =
            (SEGMENT_SIZE / MAX_PARALLELISM) * REQUEST_TIMEOUT_MS + REQUEST_TIMEOUT_MS
        private const val MANUAL_BACKFILL_WORK_NAME = "AI_SUMMARY_MANUAL_BACKFILL"
        internal const val requestTimeoutSecondsForTest = REQUEST_TIMEOUT_MS / 1_000L
        internal const val activeLeaseSecondsForTest = ACTIVE_REQUEST_LEASE_MS / 1_000L
        internal const val segmentLeaseSecondsForTest = SEGMENT_LEASE_MS / 1_000L
        internal const val segmentSizeForTest = SEGMENT_SIZE
        internal const val maxParallelismForTest = MAX_PARALLELISM
        const val WORKER_TAG = "AI_SUMMARY_PRECOMPUTE_WORKER"

        fun accountWorkerTag(accountId: Int) = "$WORKER_TAG:$accountId"

        /**
         * Unique work name for manually-triggered summary backfill. Deliberately separate from
         * SyncWorker.postSyncWorkName so that a manual "补齐" run is not appended behind a stuck
         * sync->reader->precompute chain: the manual precompute runs on its own chain that can
         * start immediately. APPEND_OR_REPLACE lets repeated taps queue up without dropping work.
         */
        internal fun manualBackfillWorkName(accountId: Int): String = "$MANUAL_BACKFILL_WORK_NAME:$accountId"

        fun request(accountId: Int) =
            OneTimeWorkRequestBuilder<AiSummaryPrecomputeWorker>()
                .addTag(SyncWorker.ONETIME_WORK_TAG)
                .addTag(WORKER_TAG)
                .addTag(accountWorkerTag(accountId))
                .setInputData(workDataOf(SyncWorker.INPUT_ACCOUNT_ID to accountId))
                .build()

        fun enqueueOneTimeWork(workManager: WorkManager, accountId: Int) {
            workManager.enqueueUniqueWork(
                manualBackfillWorkName(accountId),
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request(accountId),
            )
        }
    }
}

internal fun resolveAiSummaryWorkerState(states: Iterable<WorkInfo.State>): String {
    val workerStates = states.toList()
    return when {
        workerStates.any { it == WorkInfo.State.RUNNING } -> AiSummaryWorkerState.RUNNING
        workerStates.any { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED } ->
            AiSummaryWorkerState.WAITING
        else -> AiSummaryWorkerState.FINISHED
    }
}
