package me.ash.reader.domain.service

import java.util.Date
import kotlinx.coroutines.runBlocking
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.model.ai.AiSummaryTaskPriority
import me.ash.reader.domain.model.ai.AiSummaryTaskSource
import me.ash.reader.domain.model.ai.AiSummaryTaskState
import me.ash.reader.domain.model.ai.MissingSummaryArticle
import me.ash.reader.domain.repository.AiSummaryRunDao
import me.ash.reader.domain.repository.AiSummaryTaskDao
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.infrastructure.db.AndroidDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class AiSummarySchedulerTest {
    private val database = mock<AndroidDatabase>()
    private val articleDao = mock<ArticleDao>()
    private val taskDao = mock<AiSummaryTaskDao>()
    private val runDao = mock<AiSummaryRunDao>()
    private val scheduler = AiSummaryScheduler(database, articleDao, taskDao, runDao)

    @Test
    fun manualRunKeepsTheSelectedFiftyAsItsFixedCandidateSet() = runBlocking {
        val candidates = (1..50).map(::candidate)
        whenever(articleDao.queryEligibleMissingSummaryArticles(ACCOUNT_ID, 50)).thenReturn(candidates)
        whenever(runDao.queryRequestStartedArticleIds(any())).thenReturn(emptyList())
        whenever(runDao.supersedeOpenManualRuns(eq(ACCOUNT_ID), any())).thenReturn(emptyList())
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(1)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(50)

        val result =
            scheduler.createManualRunInTransaction(
                accountId = ACCOUNT_ID,
                limit = 50,
                now = NOW,
                runId = RUN_ID,
            )

        assertTrue(result is AiSummaryScheduler.ManualRunResult.Created)
        assertEquals(50, result.selectedCount)
        val items = argumentCaptor<List<AiSummaryRunItem>>()
        verify(runDao).insertItems(items.capture())
        assertEquals(candidates.map { it.id }, items.firstValue.map { it.articleId })
        val tasks = argumentCaptor<List<AiSummaryTask>>()
        verify(taskDao).attachManualCandidates(tasks.capture(), eq(NOW))
        assertEquals(50, tasks.firstValue.map { it.articleId }.distinct().size)
    }

    @Test
    fun manualRunInheritsRunningOnlyForARequestThatAlreadyStarted() = runBlocking {
        val candidates = listOf(candidate(1), candidate(2))
        whenever(articleDao.queryEligibleMissingSummaryArticles(ACCOUNT_ID, 2)).thenReturn(candidates)
        whenever(runDao.queryRequestStartedArticleIds(candidates.map { it.id })).thenReturn(
            listOf(candidates[0].id)
        )
        whenever(runDao.supersedeOpenManualRuns(eq(ACCOUNT_ID), any())).thenReturn(listOf("old-run"))
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(2)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(4)

        scheduler.createManualRunInTransaction(ACCOUNT_ID, 2, NOW, RUN_ID)

        val items = argumentCaptor<List<AiSummaryRunItem>>()
        verify(runDao).insertItems(items.capture())
        assertEquals(
            listOf(AiSummaryRunItemState.RUNNING, AiSummaryRunItemState.WAITING),
            items.firstValue.map { it.state },
        )
        verify(taskDao).deleteUnreferencedPending(ACCOUNT_ID)
        Unit
    }

    @Test
    fun manualRunKeepsClaimedButNotStartedTaskWaiting() = runBlocking {
        val candidate = candidate(1)
        whenever(articleDao.queryEligibleMissingSummaryArticles(ACCOUNT_ID, 1)).thenReturn(listOf(candidate))
        whenever(runDao.queryRequestStartedArticleIds(listOf(candidate.id))).thenReturn(emptyList())
        whenever(runDao.supersedeOpenManualRuns(eq(ACCOUNT_ID), any())).thenReturn(emptyList())
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(1)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(1)

        scheduler.createManualRunInTransaction(ACCOUNT_ID, 1, NOW, RUN_ID)

        val items = argumentCaptor<List<AiSummaryRunItem>>()
        verify(runDao).insertItems(items.capture())
        assertEquals(AiSummaryRunItemState.WAITING, items.firstValue.single().state)
    }

    @Test
    fun emptySelectionDoesNotSupersedeOrCreateARun() = runBlocking {
        whenever(articleDao.queryEligibleMissingSummaryArticles(ACCOUNT_ID, 50)).thenReturn(emptyList())

        val result = scheduler.createManualRunInTransaction(ACCOUNT_ID, 50, NOW, RUN_ID)

        assertEquals(AiSummaryScheduler.ManualRunResult.Empty, result)
        verify(articleDao).queryEligibleMissingSummaryArticles(ACCOUNT_ID, 50)
        verify(taskDao).queryExpiredLeases(ACCOUNT_ID, NOW)
        org.mockito.kotlin.verifyNoInteractions(runDao)
    }

    @Test
    fun manualRunRecoversExpiredLeaseBeforeSelectingCandidates() = runBlocking {
        val candidate = candidate(1)
        val expiredTask = task(candidate.id, AiSummaryTaskState.RUNNING)
        whenever(taskDao.queryExpiredLeases(ACCOUNT_ID, NOW)).thenReturn(listOf(expiredTask))
        whenever(articleDao.queryEligibleMissingSummaryArticles(ACCOUNT_ID, 1)).thenReturn(listOf(candidate))
        whenever(runDao.queryRequestStartedArticleIds(listOf(candidate.id))).thenReturn(emptyList())
        whenever(runDao.supersedeOpenManualRuns(eq(ACCOUNT_ID), eq(NOW))).thenReturn(emptyList())
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(1)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(1)

        val result = scheduler.createManualRunInTransaction(ACCOUNT_ID, 1, NOW, RUN_ID)

        assertTrue(result is AiSummaryScheduler.ManualRunResult.Created)
        verify(runDao).settleExpiredArticle(
            articleId = candidate.id,
            leaseId = "lease",
            completedAt = NOW,
            errorType = AiSummaryErrorType.INTERRUPTED,
            errorMessage = "AI summary work was interrupted after its lease expired",
        )
        val items = argumentCaptor<List<AiSummaryRunItem>>()
        verify(runDao).insertItems(items.capture())
        assertEquals(AiSummaryRunItemState.WAITING, items.firstValue.single().state)
        Unit
    }

    @Test
    fun retentionDeletesWholeOldestRunsUntilBothLimitsAreMet() = runBlocking {
        val oldest =
            AiSummaryRun(
                id = "oldest",
                accountId = ACCOUNT_ID,
                trigger = "MANUAL",
                syncRunId = null,
                status = "COMPLETED",
                supersededAt = null,
                notificationSentAt = null,
                createdAt = Date(1),
                startedAt = Date(1),
                completedAt = Date(2),
            )
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(21, 20)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(950)
        whenever(runDao.queryOldestDeletableTerminalRun(ACCOUNT_ID)).thenReturn(oldest)
        whenever(runDao.deleteRun("oldest")).thenReturn(1)

        scheduler.pruneHistoryInTransaction(ACCOUNT_ID)

        verify(runDao).deleteRun("oldest")
        Unit
    }

    @Test
    fun retentionAlsoPrunesWhenOnlyItemLimitIsExceeded() = runBlocking {
        val oldest = terminalRun("item-heavy")
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(20)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(1_001, 950)
        whenever(runDao.queryOldestDeletableTerminalRun(ACCOUNT_ID)).thenReturn(oldest)
        whenever(runDao.deleteRun(oldest.id)).thenReturn(1)

        scheduler.pruneHistoryInTransaction(ACCOUNT_ID)

        verify(runDao).deleteRun(oldest.id)
        Unit
    }

    @Test
    fun retentionContinuesUntilRunLimitIsMet() = runBlocking {
        val first = terminalRun("first")
        val second = terminalRun("second")
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(22, 21, 20)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(900)
        whenever(runDao.queryOldestDeletableTerminalRun(ACCOUNT_ID)).thenReturn(first, second)
        whenever(runDao.deleteRun(first.id)).thenReturn(1)
        whenever(runDao.deleteRun(second.id)).thenReturn(1)

        scheduler.pruneHistoryInTransaction(ACCOUNT_ID)

        verify(runDao).deleteRun(first.id)
        verify(runDao).deleteRun(second.id)
        Unit
    }

    @Test
    fun retentionStopsWhenNoTerminalRunCanBeDeleted() = runBlocking {
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(21)
        whenever(runDao.queryOldestDeletableTerminalRun(ACCOUNT_ID)).thenReturn(null)

        scheduler.pruneHistoryInTransaction(ACCOUNT_ID)

        verify(runDao, never()).deleteRun(any())
        Unit
    }

    @Test
    fun automaticRunUsesOneGlobalLimitAndFillsNewArticlesFirst() = runBlocking {
        val newCandidates = (1..40).map(::candidate)
        val historical = (41..60).map(::candidate)
        whenever(taskDao.queryStaged(SYNC_RUN_ID)).thenReturn(
            newCandidates.map { task(it.id, AiSummaryTaskState.STAGED) }
        )
        whenever(
            articleDao.queryEligibleMissingSummaryArticlesByIds(
                ACCOUNT_ID,
                newCandidates.map { it.id },
            )
        ).thenReturn(newCandidates)
        whenever(articleDao.queryEligibleMissingSummaryArticlesNotRunning(ACCOUNT_ID, 90)).thenReturn(
            newCandidates + historical
        )
        whenever(runDao.supersedeOpenAutomaticRuns(eq(ACCOUNT_ID), any())).thenReturn(emptyList())
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(1)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(50)

        val result =
            scheduler.finalizeAutomaticRunInTransaction(
                accountId = ACCOUNT_ID,
                syncRunId = SYNC_RUN_ID,
                limit = 50,
                includeHistorical = true,
                now = NOW,
                runId = AUTO_RUN_ID,
            )

        assertEquals(
            AiSummaryScheduler.AutomaticRunResult.Created(
                AUTO_RUN_ID,
                selectedCount = 50,
                newCount = 40,
                backfillCount = 10,
            ),
            result,
        )
        val items = argumentCaptor<List<AiSummaryRunItem>>()
        verify(runDao).insertItems(items.capture())
        assertEquals(50, items.firstValue.size)
        assertEquals(40, items.firstValue.count { it.selectionSource == AiSummaryTaskSource.AUTO_NEW })
        assertEquals(10, items.firstValue.count { it.selectionSource == AiSummaryTaskSource.AUTO_BACKFILL })
    }

    @Test
    fun automaticRunDoesNotScanHistoryWhenBackfillIsDisabled() = runBlocking {
        val newCandidates = (1..12).map(::candidate)
        whenever(taskDao.queryStaged(SYNC_RUN_ID)).thenReturn(
            newCandidates.map { task(it.id, AiSummaryTaskState.STAGED) }
        )
        whenever(
            articleDao.queryEligibleMissingSummaryArticlesByIds(
                ACCOUNT_ID,
                newCandidates.map { it.id },
            )
        ).thenReturn(newCandidates)
        whenever(runDao.supersedeOpenAutomaticRuns(eq(ACCOUNT_ID), any())).thenReturn(emptyList())
        whenever(runDao.countRuns(ACCOUNT_ID)).thenReturn(1)
        whenever(runDao.countItems(ACCOUNT_ID)).thenReturn(12)

        val result =
            scheduler.finalizeAutomaticRunInTransaction(
                ACCOUNT_ID,
                SYNC_RUN_ID,
                50,
                includeHistorical = false,
                NOW,
                AUTO_RUN_ID,
            )

        assertEquals(12, result.selectedCount)
        verify(articleDao, never()).queryEligibleMissingSummaryArticlesNotRunning(any(), any())
        Unit
    }

    @Test
    fun automaticRunDiscardsStagingWhenNoEligibleCandidateRemains() = runBlocking {
        whenever(taskDao.queryStaged(SYNC_RUN_ID)).thenReturn(
            listOf(task("ineligible", AiSummaryTaskState.STAGED))
        )
        whenever(
            articleDao.queryEligibleMissingSummaryArticlesByIds(ACCOUNT_ID, listOf("ineligible"))
        ).thenReturn(emptyList())

        val result =
            scheduler.finalizeAutomaticRunInTransaction(
                ACCOUNT_ID,
                SYNC_RUN_ID,
                50,
                includeHistorical = false,
                NOW,
                AUTO_RUN_ID,
            )

        assertEquals(AiSummaryScheduler.AutomaticRunResult.Empty, result)
        verify(taskDao).discardStaged(SYNC_RUN_ID, NOW)
        verify(runDao, never()).insertRun(any())
        Unit
    }

    private fun candidate(index: Int) =
        MissingSummaryArticle(
            id = "article-${index.toString().padStart(2, '0')}",
            title = "Article $index",
            feedId = "feed-1",
            feedName = "Feed",
            publishedAt = Date(10_000L - index),
        )

    private fun task(articleId: String, state: String) =
        AiSummaryTask(
            articleId = articleId,
            accountId = ACCOUNT_ID,
            source = AiSummaryTaskSource.AUTO_NEW,
            priority = AiSummaryTaskPriority.AUTO_NEW,
            state = state,
            syncRunId = null,
            leaseId = if (state == AiSummaryTaskState.RUNNING) "lease" else null,
            leaseExpiresAt = if (state == AiSummaryTaskState.RUNNING) Date(20_000) else null,
            createdAt = Date(1),
            updatedAt = Date(1),
        )

    private fun terminalRun(id: String) =
        AiSummaryRun(
            id = id,
            accountId = ACCOUNT_ID,
            trigger = "MANUAL",
            syncRunId = null,
            status = "COMPLETED",
            supersededAt = null,
            notificationSentAt = null,
            createdAt = Date(1),
            startedAt = Date(1),
            completedAt = Date(2),
        )

    private companion object {
        const val ACCOUNT_ID = 1
        const val RUN_ID = "manual-run"
        const val AUTO_RUN_ID = "automatic-run"
        const val SYNC_RUN_ID = "sync-run"
        val NOW = Date(1_000)
    }
}
