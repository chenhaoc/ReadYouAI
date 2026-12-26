package me.ash.reader.domain.service

import androidx.room.withTransaction
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.domain.model.ai.AiSummaryRunStatus
import me.ash.reader.domain.model.ai.AiSummaryRunTrigger
import me.ash.reader.domain.model.ai.AiSummarySelectionSource
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.model.ai.AiSummaryTaskPriority
import me.ash.reader.domain.model.ai.AiSummaryTaskSource
import me.ash.reader.domain.model.ai.AiSummaryTaskState
import me.ash.reader.domain.model.ai.MissingSummaryArticle
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.isAiConfiguredFor
import me.ash.reader.infrastructure.preference.Settings
import me.ash.reader.infrastructure.preference.SettingsProvider

class AiSummaryScheduler private constructor(
    private val database: AndroidDatabase,
    private val articleDao: ArticleDao,
    private val feedDao: FeedDao?,
    private val taskDao: AiSummaryTaskDao,
    private val runDao: AiSummaryRunDao,
    private val settingsProvider: SettingsProvider?,
    @Suppress("UNUSED_PARAMETER") constructorMarker: Unit,
) {
    @Inject
    constructor(
        database: AndroidDatabase,
        articleDao: ArticleDao,
        feedDao: FeedDao,
        taskDao: AiSummaryTaskDao,
        runDao: AiSummaryRunDao,
        settingsProvider: SettingsProvider,
    ) : this(database, articleDao, feedDao, taskDao, runDao, settingsProvider, Unit)

    internal constructor(
        database: AndroidDatabase,
        articleDao: ArticleDao,
        taskDao: AiSummaryTaskDao,
        runDao: AiSummaryRunDao,
    ) : this(database, articleDao, null, taskDao, runDao, null, Unit)

    suspend fun createManualRun(accountId: Int, limit: Int): ManualRunResult =
        database.withTransaction {
            createManualRunInTransaction(
                accountId = accountId,
                limit = limit,
                now = Date(),
                runId = UUID.randomUUID().toString(),
            )
        }

    internal suspend fun createManualRunInTransaction(
        accountId: Int,
        limit: Int,
        now: Date,
        runId: String,
    ): ManualRunResult {
        if (limit <= 0) return ManualRunResult.Empty
        recoverExpiredLeasesInTransaction(accountId, now)
        val candidates = articleDao.queryEligibleMissingSummaryArticles(accountId, limit)
        if (candidates.isEmpty()) return ManualRunResult.Empty

        val requestStartedArticleIds =
            runDao
                .queryRequestStartedArticleIds(candidates.map(MissingSummaryArticle::id))
                .toSet()
        runDao.supersedeOpenManualRuns(accountId, now)

        runDao.insertRun(
            AiSummaryRun(
                id = runId,
                accountId = accountId,
                trigger = AiSummaryRunTrigger.MANUAL,
                syncRunId = null,
                status = AiSummaryRunStatus.ACTIVE,
                supersededAt = null,
                notificationSentAt = null,
                createdAt = now,
                startedAt = null,
                completedAt = null,
            )
        )
        runDao.insertItems(
            candidates.map { candidate ->
                candidate.toRunItem(
                    runId = runId,
                    selectionSource = AiSummarySelectionSource.MANUAL,
                    state =
                        if (candidate.id in requestStartedArticleIds) {
                            AiSummaryRunItemState.RUNNING
                        } else {
                            AiSummaryRunItemState.WAITING
                        },
                    now = now,
                )
            }
        )
        taskDao.attachManualCandidates(
            tasks =
                candidates.mapIndexed { index, candidate ->
                    val createdAt = Date(now.time + index)
                    AiSummaryTask(
                        articleId = candidate.id,
                        accountId = accountId,
                        source = AiSummaryTaskSource.MANUAL,
                        priority = AiSummaryTaskPriority.MANUAL,
                        state = AiSummaryTaskState.PENDING,
                        syncRunId = null,
                        leaseId = null,
                        leaseExpiresAt = null,
                        createdAt = createdAt,
                        updatedAt = createdAt,
                    )
                },
            now = now,
        )
        taskDao.deleteUnreferencedPending(accountId)
        pruneHistoryInTransaction(accountId)
        return ManualRunResult.Created(runId = runId, selectedCount = candidates.size)
    }

    suspend fun stageNewArticles(
        accountId: Int,
        syncRunId: String,
        articles: List<Article>,
    ): StageResult {
        if (articles.isEmpty()) return StageResult.Staged(0)
        val settings = settingsProvider?.settings ?: return StageResult.Unavailable
        val feedDao = feedDao ?: return StageResult.Unavailable
        if (!settings.canPrecomputeAiSummary()) return StageResult.Unavailable
        val autoSummaryFeedIds =
            feedDao
                .queryByIds(articles.map(Article::feedId).distinct())
                .filter { it.isAutoSummary }
                .map { it.id }
                .toSet()
        val eligible =
            articles.filter {
                it.accountId == accountId &&
                    it.isUnread &&
                    it.feedId in autoSummaryFeedIds &&
                    it.aiSummary.isNullOrBlank()
            }
        if (eligible.isEmpty()) return StageResult.Staged(0)
        val now = Date()
        database.withTransaction {
            taskDao.stageSyncCandidates(
                tasks =
                    eligible.mapIndexed { index, article ->
                        val createdAt = Date(now.time + index)
                        AiSummaryTask(
                            articleId = article.id,
                            accountId = accountId,
                            source = AiSummaryTaskSource.AUTO_NEW,
                            priority = AiSummaryTaskPriority.AUTO_NEW,
                            state = AiSummaryTaskState.STAGED,
                            syncRunId = syncRunId,
                            leaseId = null,
                            leaseExpiresAt = null,
                            createdAt = createdAt,
                            updatedAt = createdAt,
                        )
                    },
                syncRunId = syncRunId,
                now = now,
            )
        }
        return StageResult.Staged(eligible.size)
    }

    suspend fun finalizeAutomaticRun(
        accountId: Int,
        syncRunId: String,
        limit: Int,
        includeHistorical: Boolean,
    ): AutomaticRunResult {
        val settings = settingsProvider?.settings
        if (settings != null && !settings.canPrecomputeAiSummary()) {
            discardStaged(syncRunId)
            return AutomaticRunResult.Unavailable
        }
        return database.withTransaction {
            finalizeAutomaticRunInTransaction(
                accountId = accountId,
                syncRunId = syncRunId,
                limit = limit,
                includeHistorical = includeHistorical,
                now = Date(),
                runId = UUID.randomUUID().toString(),
            )
        }
    }

    internal suspend fun finalizeAutomaticRunInTransaction(
        accountId: Int,
        syncRunId: String,
        limit: Int,
        includeHistorical: Boolean,
        now: Date,
        runId: String,
    ): AutomaticRunResult {
        if (limit <= 0) {
            taskDao.discardStaged(syncRunId, now)
            return AutomaticRunResult.Empty
        }
        recoverExpiredLeasesInTransaction(accountId, now)
        val syncTasks = taskDao.queryStaged(syncRunId)
        val syncTasksById = syncTasks.associateBy(AiSummaryTask::articleId)
        val newCandidates =
            if (syncTasks.isEmpty()) {
                emptyList()
            } else {
                articleDao
                    .queryEligibleMissingSummaryArticlesByIds(accountId, syncTasks.map(AiSummaryTask::articleId))
                    .filter { syncTasksById[it.id]?.state != AiSummaryTaskState.RUNNING }
                    .take(limit)
            }
        val selectedIds = newCandidates.map(MissingSummaryArticle::id).toMutableSet()
        val backfillCandidates =
            if (includeHistorical && newCandidates.size < limit) {
                articleDao
                    .queryEligibleMissingSummaryArticlesNotRunning(
                        accountId = accountId,
                        limit = limit + newCandidates.size,
                    )
                    .filterNot { selectedIds.contains(it.id) }
                    .take(limit - newCandidates.size)
            } else {
                emptyList()
            }
        val candidates = newCandidates + backfillCandidates
        if (candidates.isEmpty()) {
            taskDao.discardStaged(syncRunId, now)
            return AutomaticRunResult.Empty
        }

        runDao.supersedeOpenAutomaticRuns(accountId, now)
        runDao.insertRun(
            AiSummaryRun(
                id = runId,
                accountId = accountId,
                trigger = AiSummaryRunTrigger.AUTO_SYNC,
                syncRunId = syncRunId,
                status = AiSummaryRunStatus.ACTIVE,
                supersededAt = null,
                notificationSentAt = null,
                createdAt = now,
                startedAt = null,
                completedAt = null,
            )
        )
        runDao.insertItems(
            newCandidates.map {
                it.toRunItem(runId, AiSummarySelectionSource.AUTO_NEW, AiSummaryRunItemState.WAITING, now)
            } +
                backfillCandidates.map {
                    it.toRunItem(
                        runId,
                        AiSummarySelectionSource.AUTO_BACKFILL,
                        AiSummaryRunItemState.WAITING,
                        now,
                    )
                }
        )
        taskDao.activateAutomaticCandidates(
            newTasks = newCandidates.toTasks(accountId, AiSummaryTaskSource.AUTO_NEW, now),
            backfillTasks =
                backfillCandidates.toTasks(accountId, AiSummaryTaskSource.AUTO_BACKFILL, now),
            syncRunId = syncRunId,
            now = now,
        )
        taskDao.deleteUnreferencedPending(accountId)
        pruneHistoryInTransaction(accountId)
        return AutomaticRunResult.Created(
            runId = runId,
            selectedCount = candidates.size,
            newCount = newCandidates.size,
            backfillCount = backfillCandidates.size,
        )
    }

    private suspend fun recoverExpiredLeasesInTransaction(accountId: Int, now: Date) {
        taskDao.queryExpiredLeases(accountId, now).orEmpty().forEach { task ->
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
    }

    suspend fun discardStaged(syncRunId: String) {
        database.withTransaction { taskDao.discardStaged(syncRunId, Date()) }
    }

    suspend fun pruneHistory(accountId: Int) {
        database.withTransaction { pruneHistoryInTransaction(accountId) }
    }

    internal suspend fun pruneHistoryInTransaction(accountId: Int) {
        while (runDao.countRuns(accountId) > MAX_RETAINED_RUNS || runDao.countItems(accountId) > MAX_RETAINED_ITEMS) {
            val run = runDao.queryOldestDeletableTerminalRun(accountId) ?: break
            if (runDao.deleteRun(run.id) == 0) break
        }
    }

    private fun MissingSummaryArticle.toRunItem(
        runId: String,
        selectionSource: String,
        state: String,
        now: Date,
    ) =
        AiSummaryRunItem(
            runId = runId,
            articleId = id,
            selectionSource = selectionSource,
            state = state,
            articleTitleSnapshot = title,
            feedNameSnapshot = feedName,
            articlePublishedAt = publishedAt,
            clientRequestId = null,
            providerRequestId = null,
            requestStartedAt = null,
            responseReceivedAt = null,
            persistedAt = null,
            completedAt = null,
            durationMs = null,
            errorType = null,
            errorMessage = null,
            createdAt = now,
        )

    private fun List<MissingSummaryArticle>.toTasks(
        accountId: Int,
        source: String,
        now: Date,
    ): List<AiSummaryTask> {
        val priority =
            if (source == AiSummaryTaskSource.AUTO_NEW) {
                AiSummaryTaskPriority.AUTO_NEW
            } else {
                AiSummaryTaskPriority.AUTO_BACKFILL
            }
        return mapIndexed { index, article ->
            val createdAt = Date(now.time + index)
            AiSummaryTask(
                articleId = article.id,
                accountId = accountId,
                source = source,
                priority = priority,
                state = AiSummaryTaskState.PENDING,
                syncRunId = null,
                leaseId = null,
                leaseExpiresAt = null,
                createdAt = createdAt,
                updatedAt = createdAt,
            )
        }
    }

    private fun Settings.canPrecomputeAiSummary(): Boolean =
        aiBackgroundSummary.value && isAiConfiguredFor(AiFeatureScene.SUMMARY)

    sealed interface ManualRunResult {
        val selectedCount: Int

        data class Created(
            val runId: String,
            override val selectedCount: Int,
        ) : ManualRunResult

        data object Empty : ManualRunResult {
            override val selectedCount: Int = 0
        }
    }

    sealed interface StageResult {
        data class Staged(val count: Int) : StageResult

        data object Unavailable : StageResult
    }

    sealed interface AutomaticRunResult {
        val selectedCount: Int

        data class Created(
            val runId: String,
            override val selectedCount: Int,
            val newCount: Int,
            val backfillCount: Int,
        ) : AutomaticRunResult

        data object Empty : AutomaticRunResult {
            override val selectedCount: Int = 0
        }

        data object Unavailable : AutomaticRunResult {
            override val selectedCount: Int = 0
        }
    }

    private companion object {
        const val MAX_RETAINED_RUNS = 20
        const val MAX_RETAINED_ITEMS = 1_000
    }
}
