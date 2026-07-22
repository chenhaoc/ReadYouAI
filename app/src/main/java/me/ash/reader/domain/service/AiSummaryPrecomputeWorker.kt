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
import java.util.UUID
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.TimeUnit
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryRepository
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.infrastructure.preference.Settings
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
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
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val accountId = inputData.getInt(SyncWorker.INPUT_ACCOUNT_ID, -1)
        require(accountId != -1)

        val settings = settingsProvider.settings
        if (
            !settings.aiBackgroundSummary.value ||
                settings.aiBaseUrl.value.isBlank() ||
                settings.aiApiKey.value.isBlank()
        ) {
            aiSummaryTaskDao.deleteByAccountId(accountId)
            return Result.success()
        }

        var remainingTasks = settings.aiBackgroundSummaryLimit.limit
        while (remainingTasks > 0) {
            val now = Date()
            aiSummaryTaskDao.queryExpiredLeases(accountId, now).forEach { task ->
                aiSummaryRunDao.settleExpiredArticle(
                    articleId = task.articleId,
                    leaseId = task.leaseId!!,
                    completedAt = now,
                    errorType = AiSummaryErrorType.TIMEOUT,
                    errorMessage = "AI summary lease expired",
                )
            }
            aiSummaryTaskDao.releaseExpiredLeases(accountId, now)
            val leaseId = UUID.randomUUID().toString()
            val tasks =
                aiSummaryTaskDao.claimPending(
                    accountId = accountId,
                    leaseId = leaseId,
                    now = now,
                    leaseExpiresAt = Date(now.time + SUMMARY_TIMEOUT_SECONDS * 1000L),
                    limit = minOf(MAX_PARALLELISM, remainingTasks),
                )
            if (tasks.isEmpty()) break
            remainingTasks -= tasks.size

            val semaphore = Semaphore(MAX_PARALLELISM)
            coroutineScope {
                tasks.map { task ->
                    async {
                        semaphore.withPermit {
                            try {
                                processTask(task = task, leaseId = leaseId, settings = settings)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Throwable) {
                                settleFailed(
                                    task = task,
                                    leaseId = leaseId,
                                    startedAt = Date(),
                                    errorType = AiSummaryErrorType.UNKNOWN,
                                    error = error,
                                )
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        return Result.success()
    }

    private suspend fun processTask(
        task: AiSummaryTask,
        leaseId: String,
        settings: Settings,
    ) {
        val startedAt = Date()
        val clientRequestId = UUID.randomUUID().toString()
        if (aiSummaryRunDao.markRequestStarted(task.articleId, leaseId, clientRequestId, startedAt) == 0) {
            return
        }
        val articleWithFeed = articleDao.queryById(task.articleId)
        if (articleWithFeed == null) {
            settleSkipped(task, leaseId, startedAt, "Article no longer exists")
            return
        }

        if (!articleWithFeed.feed.isAutoSummary) {
            settleSkipped(task, leaseId, startedAt, "Feed auto summary is disabled")
            return
        }

        if (!articleWithFeed.article.aiSummary.isNullOrBlank()) {
            settleSkipped(task, leaseId, startedAt, "Article already has an AI summary")
            return
        }

        val articleContent =
            readerCacheHelper
                .readFullContent(articleId = task.articleId, accountId = task.accountId)
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: articleWithFeed.article.rawDescription.takeIf { it.isNotBlank() }
                ?: articleWithFeed.article.shortDescription.takeIf { it.isNotBlank() }
                ?: run {
                    settleSkipped(task, leaseId, startedAt, "Article has no summarizable content")
                    return
                }

        when (
            val result =
                aiSummaryRepository.summarizeArticle(
                    baseUrl = settings.aiBaseUrl.value,
                    apiKey = settings.aiApiKey.value,
                    model = settings.aiModel.value.ifEmpty { "gpt-3.5-turbo" },
                    prompt = resolveAiSummarizationPrompt(settings.aiSummarizationPrompt.value),
                    articleContent = articleContent,
                )
        ) {
            is me.ash.reader.infrastructure.net.ApiResult.Success -> {
                try {
                    val responseReceivedAt = Date()
                    if (aiSummaryRunDao.markResponseReceived(task.articleId, leaseId, null, responseReceivedAt) == 0) {
                        return
                    }
                    val persistedAt = Date()
                    aiSummaryRunDao.persistAndSettleArticle(
                        articleId = task.articleId,
                        leaseId = leaseId,
                        summary = result.data,
                        completedAt = persistedAt,
                        durationMs = persistedAt.time - startedAt.time,
                    )
                } catch (error: Exception) {
                    settleFailed(task, leaseId, startedAt, AiSummaryErrorType.PERSISTENCE, error)
                }
            }

            is me.ash.reader.infrastructure.net.ApiResult.BizError -> {
                settleFailed(task, leaseId, startedAt, AiSummaryErrorType.HTTP, result.exception)
            }

            is me.ash.reader.infrastructure.net.ApiResult.NetworkError -> {
                settleFailed(task, leaseId, startedAt, classifyNetworkError(result.exception), result.exception)
            }

            is me.ash.reader.infrastructure.net.ApiResult.UnknownError -> {
                settleFailed(task, leaseId, startedAt, AiSummaryErrorType.UNKNOWN, result.throwable)
            }
        }
    }

    private suspend fun settleSkipped(task: AiSummaryTask, leaseId: String, startedAt: Date, message: String) {
        aiSummaryRunDao.settleArticle(
            articleId = task.articleId,
            leaseId = leaseId,
            state = AiSummaryRunItemState.SKIPPED,
            completedAt = Date(),
            durationMs = Date().time - startedAt.time,
            errorMessage = message,
        )
    }

    private suspend fun settleFailed(
        task: AiSummaryTask,
        leaseId: String,
        startedAt: Date,
        errorType: String,
        error: Throwable,
    ) {
        val completedAt = Date()
        Timber.w(error, "Background AI summary failed for article %s", task.articleId)
        aiSummaryRunDao.settleArticleForRetry(
            articleId = task.articleId,
            leaseId = leaseId,
            state = AiSummaryRunItemState.FAILED,
            completedAt = completedAt,
            durationMs = completedAt.time - startedAt.time,
            errorType = errorType,
            errorMessage = error.message,
        )
    }

    private fun classifyNetworkError(error: Throwable): String {
        val message = error.message.orEmpty().lowercase()
        return when {
            error is java.net.SocketTimeoutException || "timeout" in message -> AiSummaryErrorType.TIMEOUT
            error is java.net.UnknownHostException || "unknownhost" in message || "unable to resolve" in message -> AiSummaryErrorType.DNS
            "connect" in message -> AiSummaryErrorType.CONNECT
            else -> AiSummaryErrorType.UNKNOWN
        }
    }

    companion object {
        private const val MAX_PARALLELISM = 3
        private const val MANUAL_WORK_NAME = "AI_SUMMARY_PRECOMPUTE"
        private const val SUMMARY_TIMEOUT_SECONDS = 120L
        internal const val summaryTimeoutSecondsForTest = SUMMARY_TIMEOUT_SECONDS

        fun enqueueOneTimeWork(workManager: WorkManager, accountId: Int) {
            val inputData = workDataOf(SyncWorker.INPUT_ACCOUNT_ID to accountId)
            val request =
                OneTimeWorkRequestBuilder<AiSummaryPrecomputeWorker>()
                    .addTag(SyncWorker.ONETIME_WORK_TAG)
                    .setInputData(inputData)
                    .setBackoffCriteria(
                        backoffPolicy = androidx.work.BackoffPolicy.EXPONENTIAL,
                        backoffDelay = 30,
                        timeUnit = TimeUnit.SECONDS,
                    )
                    .build()
            workManager.enqueueUniqueWork(
                "$MANUAL_WORK_NAME:$accountId",
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

    }
}
