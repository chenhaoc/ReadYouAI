package me.ash.reader.domain.repository

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Date
import kotlinx.coroutines.runBlocking
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryRunStatus
import me.ash.reader.domain.model.ai.AiSummaryRunTrigger
import me.ash.reader.domain.model.ai.AiSummarySelectionSource
import me.ash.reader.domain.model.ai.AiSummaryTask
import me.ash.reader.domain.model.ai.AiSummaryTaskPriority
import me.ash.reader.domain.model.ai.AiSummaryTaskSource
import me.ash.reader.domain.model.ai.AiSummaryTaskState
import me.ash.reader.infrastructure.db.AndroidDatabase
import me.ash.reader.domain.service.AiSummaryScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiSummaryDaoTest {

    private lateinit var database: AndroidDatabase
    private lateinit var taskDao: AiSummaryTaskDao
    private lateinit var runDao: AiSummaryRunDao

    @Before
    fun createDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                ApplicationProvider.getApplicationContext(),
                AndroidDatabase::class.java,
            ).allowMainThreadQueries().build()
        taskDao = database.aiSummaryTaskDao()
        runDao = database.aiSummaryRunDao()
        database.openHelper.writableDatabase.apply {
            execSQL("INSERT INTO account(id, name, type) VALUES (1, 'Account', 0)")
            execSQL("INSERT INTO `group`(id, name, accountId) VALUES ('group-1', 'Group', 1)")
            execSQL(
                """
                INSERT INTO feed(
                    id, name, url, groupId, accountId, isNotification, isFullContent
                ) VALUES ('feed-1', 'Feed', 'https://example.com/feed', 'group-1', 1, 0, 0)
                """.trimIndent()
            )
        }
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun sequentialClaimsAreLimitedAndDisjoint() = runBlocking {
        val tasks =
            (1..14).map { index ->
                val articleId = "article-${index.toString().padStart(2, '0')}"
                insertArticle(articleId)
                pendingTask(articleId, createdAt = Date(index.toLong()))
            }
        taskDao.insert(tasks)

        val now = Date(1_000)
        val leaseExpiresAt = Date(11_000)
        val first = taskDao.claimPending(ACCOUNT_ID, "lease-a", now, leaseExpiresAt, 12)
        val second = taskDao.claimPending(ACCOUNT_ID, "lease-b", now, leaseExpiresAt, 12)

        assertEquals(12, first.size)
        assertEquals(2, second.size)
        assertTrue(first.map { it.articleId }.toSet().intersect(second.map { it.articleId }.toSet()).isEmpty())
        assertTrue(first.all { it.state == AiSummaryTaskState.RUNNING && it.leaseId == "lease-a" })
        assertTrue(second.all { it.state == AiSummaryTaskState.RUNNING && it.leaseId == "lease-b" })
    }

    @Test
    fun claimKeepsRunItemsWaitingUntilTheRequestActuallyStarts() = runBlocking {
        val tasks =
            (1..14).map { index ->
                val articleId = "claimed-${index.toString().padStart(2, '0')}"
                insertArticle(articleId)
                pendingTask(articleId, createdAt = Date(index.toLong()))
            }
        taskDao.insert(tasks)
        runDao.insertRun(run("claim-run", Date(1)))
        runDao.insertItems(tasks.map { runItem("claim-run", it.articleId) })

        val claimed = taskDao.claimPending(ACCOUNT_ID, "claim-lease", Date(1_000), Date(11_000), 12)

        assertEquals(12, claimed.size)
        assertTrue(runDao.queryItems("claim-run").all { it.state == AiSummaryRunItemState.WAITING })
        assertEquals(Date(11_000), taskDao.queryEarliestRunningLeaseExpiry(ACCOUNT_ID))

        val started = claimed.first()
        assertEquals(
            1,
            runDao.markRequestStarted(
                articleId = started.articleId,
                leaseId = "claim-lease",
                clientRequestId = "request-1",
                startedAt = Date(2_000),
            ),
        )
        val items = runDao.queryItems("claim-run").associateBy { it.articleId }
        assertEquals(AiSummaryRunItemState.RUNNING, items.getValue(started.articleId).state)
        assertEquals(13, items.values.count { it.state == AiSummaryRunItemState.WAITING })
    }

    @Test
    fun pendingTasksSortByPriorityThenCreationTimeThenArticleId() = runBlocking {
        val tasks =
            listOf(
                pendingTask(
                    "backfill",
                    AiSummaryTaskSource.AUTO_BACKFILL,
                    AiSummaryTaskPriority.AUTO_BACKFILL,
                    Date(1),
                ),
                pendingTask(
                    "auto-z",
                    AiSummaryTaskSource.AUTO_NEW,
                    AiSummaryTaskPriority.AUTO_NEW,
                    Date(30),
                ),
                pendingTask(
                    "auto-b",
                    AiSummaryTaskSource.AUTO_NEW,
                    AiSummaryTaskPriority.AUTO_NEW,
                    Date(20),
                ),
                pendingTask(
                    "auto-a",
                    AiSummaryTaskSource.AUTO_NEW,
                    AiSummaryTaskPriority.AUTO_NEW,
                    Date(20),
                ),
                pendingTask(
                    "manual",
                    AiSummaryTaskSource.MANUAL,
                    AiSummaryTaskPriority.MANUAL,
                    Date(40),
                ),
            )
        tasks.forEach { insertArticle(it.articleId) }
        taskDao.insert(tasks)

        assertEquals(
            listOf("manual", "auto-a", "auto-b", "auto-z", "backfill"),
            taskDao.queryPending(ACCOUNT_ID, 20).map { it.articleId },
        )
    }

    @Test
    fun manualAttachmentPromotesPendingButPreservesRunningLease() = runBlocking {
        insertArticle("pending-auto")
        insertArticle("running-auto")
        insertArticle("new-manual")
        taskDao.insert(
            listOf(
                pendingTask("pending-auto", createdAt = Date(2)),
                pendingTask("running-auto", createdAt = Date(1)),
            )
        )
        taskDao.claimPending(ACCOUNT_ID, "active-lease", Date(3), Date(10_000), 1)

        val manualTasks =
            listOf("pending-auto", "running-auto", "new-manual").mapIndexed { index, articleId ->
                AiSummaryTask(
                    articleId = articleId,
                    accountId = ACCOUNT_ID,
                    source = AiSummaryTaskSource.MANUAL,
                    priority = AiSummaryTaskPriority.MANUAL,
                    state = AiSummaryTaskState.PENDING,
                    syncRunId = null,
                    leaseId = null,
                    leaseExpiresAt = null,
                    createdAt = Date(100L + index),
                    updatedAt = Date(100L + index),
                )
            }
        taskDao.attachManualCandidates(manualTasks, Date(200))

        assertEquals(AiSummaryTaskSource.MANUAL, taskDao.queryByArticleId("pending-auto")?.source)
        assertEquals(AiSummaryTaskPriority.MANUAL, taskDao.queryByArticleId("pending-auto")?.priority)
        assertEquals(AiSummaryTaskSource.MANUAL, taskDao.queryByArticleId("new-manual")?.source)
        taskDao.queryByArticleId("running-auto")!!.also { running ->
            assertEquals(AiSummaryTaskState.RUNNING, running.state)
            assertEquals("active-lease", running.leaseId)
            assertEquals(AiSummaryTaskSource.AUTO_NEW, running.source)
        }
    }

    @Test
    fun eligibleMissingArticlesUseStableNewestFirstOrdering() = runBlocking {
        database.openHelper.writableDatabase.execSQL("UPDATE feed SET isAutoSummary = 1 WHERE id = 'feed-1'")
        listOf("same-a", "same-b", "older").forEach(::insertArticle)
        database.openHelper.writableDatabase.apply {
            execSQL("UPDATE article SET date = 2000 WHERE id IN ('same-a', 'same-b')")
            execSQL("UPDATE article SET date = 1000 WHERE id = 'older'")
        }

        assertEquals(
            listOf("same-b", "same-a", "older"),
            database.articleDao().queryEligibleMissingSummaryArticles(ACCOUNT_ID, 10).map { it.id },
        )
    }

    @Test
    fun historicalCandidatesExcludeArticlesStagedByAnotherSync() = runBlocking {
        database.openHelper.writableDatabase.execSQL("UPDATE feed SET isAutoSummary = 1 WHERE id = 'feed-1'")
        insertArticle("available-history")
        insertArticle("other-sync-staged")
        taskDao.stageSyncCandidates(
            tasks = listOf(stagedTask("other-sync-staged", Date(1), syncRunId = "other-sync")),
            syncRunId = "other-sync",
            now = Date(2),
        )

        assertEquals(
            listOf("available-history"),
            database.articleDao().queryEligibleMissingSummaryArticlesNotRunning(ACCOUNT_ID, 10).map { it.id },
        )
    }

    @Test
    fun publicManualSchedulerOperationCommitsRunItemsAndTasksTogether() = runBlocking {
        database.openHelper.writableDatabase.execSQL("UPDATE feed SET isAutoSummary = 1 WHERE id = 'feed-1'")
        insertArticle("transactional-manual")
        val scheduler = AiSummaryScheduler(database, database.articleDao(), taskDao, runDao)

        val result = scheduler.createManualRun(ACCOUNT_ID, 1)

        assertTrue(result is AiSummaryScheduler.ManualRunResult.Created)
        val runId = (result as AiSummaryScheduler.ManualRunResult.Created).runId
        assertEquals(1, runDao.queryItems(runId).size)
        assertEquals(AiSummaryTaskSource.MANUAL, taskDao.queryByArticleId("transactional-manual")?.source)
    }

    @Test
    fun automaticFinalizationAppliesOneLimitAcrossMultipleStagingCalls() = runBlocking {
        database.openHelper.writableDatabase.execSQL("UPDATE feed SET isAutoSummary = 1 WHERE id = 'feed-1'")
        val articles =
            (1..80).map { index ->
                "staged-${index.toString().padStart(2, '0')}".also(::insertArticle)
            }
        val first = articles.take(40).mapIndexed { index, id -> stagedTask(id, Date(index.toLong())) }
        val second = articles.drop(40).mapIndexed { index, id -> stagedTask(id, Date(40L + index)) }
        taskDao.stageSyncCandidates(first, "sync-global", Date(100))
        taskDao.stageSyncCandidates(second, "sync-global", Date(200))
        val scheduler = AiSummaryScheduler(database, database.articleDao(), taskDao, runDao)

        val result = scheduler.finalizeAutomaticRun(ACCOUNT_ID, "sync-global", 50, false)

        assertEquals(50, result.selectedCount)
        assertEquals(0, taskDao.queryStaged("sync-global").size)
        val created = result as AiSummaryScheduler.AutomaticRunResult.Created
        assertEquals(50, runDao.queryItems(created.runId).size)
        assertEquals(50, taskDao.countPending(ACCOUNT_ID))
    }

    @Test
    fun supersedingManualRunKeepsRunningItemsAndFinishesWaitingOnlyRun() = runBlocking {
        insertArticle("running-mixed")
        taskDao.insert(listOf(pendingTask("running-mixed", createdAt = Date(1))))
        taskDao.claimPending(ACCOUNT_ID, "mixed-lease", Date(2), Date(10_000), 1)
        runDao.insertRuns(
            listOf(
                run("waiting-run", Date(1)),
                run("mixed-run", Date(2)),
            )
        )
        runDao.insertItems(
            listOf(
                runItem("waiting-run", "waiting-only"),
                runItem("mixed-run", "waiting-mixed"),
                runItem("mixed-run", "running-mixed", AiSummaryRunItemState.RUNNING),
            )
        )

        runDao.supersedeOpenManualRuns(ACCOUNT_ID, Date(100))

        assertEquals(AiSummaryRunStatus.SUPERSEDED, runDao.queryRun("waiting-run")?.status)
        assertEquals(AiSummaryRunStatus.ACTIVE, runDao.queryRun("mixed-run")?.status)
        val mixedItems = runDao.queryItems("mixed-run").associateBy { it.articleId }
        assertEquals(AiSummaryRunItemState.SUPERSEDED, mixedItems.getValue("waiting-mixed").state)
        assertEquals(AiSummaryRunItemState.RUNNING, mixedItems.getValue("running-mixed").state)

        runDao.settleArticle(
            articleId = "running-mixed",
            leaseId = "mixed-lease",
            state = AiSummaryRunItemState.SUCCEEDED,
            completedAt = Date(200),
        )

        assertEquals(AiSummaryRunStatus.SUPERSEDED, runDao.queryRun("mixed-run")?.status)
    }

    @Test
    fun sharedArticleItemsCanRunInTwoRuns() = runBlocking {
        runDao.insertRuns(listOf(run("run-a", Date(1)), run("run-b", Date(2))))
        runDao.insertItems(
            listOf(
                runItem("run-a", "shared-article"),
                runItem("run-b", "shared-article"),
            )
        )

        assertEquals(2, runDao.markLinkedItemsRunning("shared-article"))

        val items = runDao.queryItemsByArticleId("shared-article")
        assertEquals(2, items.size)
        assertTrue(items.all { it.state == AiSummaryRunItemState.RUNNING })
    }

    @Test
    fun oldestDeletableRunIgnoresRunsWithLiveItems() = runBlocking {
        runDao.insertRuns(
            listOf(
                run("blocked-oldest", Date(1), AiSummaryRunStatus.COMPLETED),
                run("deletable-middle", Date(2), AiSummaryRunStatus.COMPLETED),
                run("deletable-newest", Date(3), AiSummaryRunStatus.SUPERSEDED),
            )
        )
        runDao.insertItems(
            listOf(
                runItem("blocked-oldest", "waiting", AiSummaryRunItemState.WAITING),
                runItem("deletable-middle", "succeeded", AiSummaryRunItemState.SUCCEEDED),
                runItem("deletable-newest", "failed", AiSummaryRunItemState.FAILED),
            )
        )

        assertEquals(
            "deletable-middle",
            runDao.queryOldestDeletableTerminalRun(ACCOUNT_ID)?.id,
        )
    }

    @Test
    fun deletingRunCascadesOnlyItsOwnItems() = runBlocking {
        runDao.insertRuns(listOf(run("run-a", Date(1)), run("run-b", Date(2))))
        runDao.insertItems(
            listOf(
                runItem("run-a", "shared-article"),
                runItem("run-b", "shared-article"),
            )
        )

        runDao.deleteRun("run-a")

        assertEquals(0, runDao.countItemsByRunId("run-a"))
        assertEquals(1, runDao.countItemsByRunId("run-b"))
        assertEquals("run-b", runDao.queryItemsByArticleId("shared-article").single().runId)
    }

    @Test
    fun staleLeaseCannotSettleTaskOwnedByNewLease() = runBlocking {
        insertArticle("leased-article")
        taskDao.insert(listOf(pendingTask("leased-article", createdAt = Date(1))))
        taskDao.claimPending(ACCOUNT_ID, "new-lease", Date(2), Date(10_000), 1)
        runDao.insertRun(run("lease-run", Date(1)))
        runDao.insertItems(
            listOf(runItem("lease-run", "leased-article", AiSummaryRunItemState.RUNNING))
        )

        assertEquals(
            0,
            runDao.markRequestStarted(
                articleId = "leased-article",
                leaseId = "stale-lease",
                clientRequestId = "stale-request",
                startedAt = Date(3),
            ),
        )
        assertEquals(
            0,
            runDao.markResponseReceived(
                articleId = "leased-article",
                leaseId = "stale-lease",
                providerRequestId = "stale-provider-request",
                receivedAt = Date(3),
            ),
        )
        assertEquals(
            0,
            runDao.markPersisted(
                articleId = "leased-article",
                leaseId = "stale-lease",
                persistedAt = Date(3),
            ),
        )
        runDao.queryItemsByArticleId("leased-article").single().also { item ->
            assertEquals(null, item.clientRequestId)
            assertEquals(null, item.providerRequestId)
            assertEquals(null, item.requestStartedAt)
            assertEquals(null, item.responseReceivedAt)
            assertEquals(null, item.persistedAt)
        }

        assertEquals(
            0,
            runDao.settleArticle(
                articleId = "leased-article",
                leaseId = "stale-lease",
                state = AiSummaryRunItemState.FAILED,
                completedAt = Date(3),
            ),
        )
        assertEquals(AiSummaryTaskState.RUNNING, taskDao.queryByArticleId("leased-article")?.state)
        assertEquals(
            AiSummaryRunItemState.RUNNING,
            runDao.queryItemsByArticleId("leased-article").single().state,
        )

        assertEquals(
            1,
            runDao.settleArticle(
                articleId = "leased-article",
                leaseId = "new-lease",
                state = AiSummaryRunItemState.FAILED,
                completedAt = Date(4),
            ),
        )
        assertEquals(null, taskDao.queryByArticleId("leased-article"))
    }

    @Test
    fun expiredLeaseCannotWriteAnyTerminalResult() = runBlocking {
        insertArticle("expired-article")
        taskDao.insert(listOf(pendingTask("expired-article", createdAt = Date(1))))
        taskDao.claimPending(ACCOUNT_ID, "expired-lease", Date(2), Date(4), 1)
        runDao.insertRun(run("expired-run", Date(1)))
        runDao.insertItems(
            listOf(runItem("expired-run", "expired-article", AiSummaryRunItemState.RUNNING))
        )

        assertEquals(
            0,
            runDao.markRequestStarted(
                articleId = "expired-article",
                leaseId = "expired-lease",
                clientRequestId = "late-request",
                startedAt = Date(5),
            ),
        )
        assertEquals(
            0,
            runDao.settleArticle(
                articleId = "expired-article",
                leaseId = "expired-lease",
                state = AiSummaryRunItemState.FAILED,
                completedAt = Date(5),
            ),
        )
        assertEquals(AiSummaryTaskState.RUNNING, taskDao.queryByArticleId("expired-article")?.state)
        assertEquals(
            AiSummaryRunItemState.RUNNING,
            runDao.queryItemsByArticleId("expired-article").single().state,
        )
    }

    @Test
    fun failedRequestDeletesPhysicalTaskWithoutRetryingTheSameRun() = runBlocking {
        insertArticle("failed-article")
        taskDao.insert(listOf(pendingTask("failed-article", createdAt = Date(1))))
        taskDao.claimPending(ACCOUNT_ID, "failed-lease", Date(2), Date(10_000), 1)
        runDao.insertRun(run("failed-run", Date(1)))
        runDao.insertItems(
            listOf(runItem("failed-run", "failed-article", AiSummaryRunItemState.RUNNING))
        )

        assertEquals(
            1,
            runDao.settleArticleFailure(
                articleId = "failed-article",
                leaseId = "failed-lease",
                state = AiSummaryRunItemState.FAILED,
                completedAt = Date(3),
                errorType = AiSummaryErrorType.HTTP,
                errorMessage = "HTTP 500",
            ),
        )

        assertEquals(null, taskDao.queryByArticleId("failed-article"))
        runDao.queryItems("failed-run").single().also { item ->
            assertEquals(AiSummaryRunItemState.FAILED, item.state)
            assertEquals(AiSummaryErrorType.HTTP, item.errorType)
        }
    }

    @Test
    fun expiredLeaseIsInterruptedAndDeletedInsteadOfReleasedForReplay() = runBlocking {
        insertArticle("interrupted-article")
        taskDao.insert(listOf(pendingTask("interrupted-article", createdAt = Date(1))))
        taskDao.claimPending(ACCOUNT_ID, "interrupted-lease", Date(2), Date(4), 1)
        runDao.insertRun(run("interrupted-run", Date(1)))
        runDao.insertItems(
            listOf(runItem("interrupted-run", "interrupted-article", AiSummaryRunItemState.RUNNING))
        )

        assertEquals(
            1,
            runDao.settleExpiredArticle(
                articleId = "interrupted-article",
                leaseId = "interrupted-lease",
                completedAt = Date(5),
                errorType = AiSummaryErrorType.INTERRUPTED,
                errorMessage = "AI summary work was interrupted after its lease expired",
            ),
        )

        assertEquals(null, taskDao.queryByArticleId("interrupted-article"))
        runDao.queryItems("interrupted-run").single().also { item ->
            assertEquals(AiSummaryRunItemState.FAILED, item.state)
            assertEquals(AiSummaryErrorType.INTERRUPTED, item.errorType)
        }
    }

    @Test
    fun persistenceRaceIsRecordedAsArticleStateChanged() = runBlocking {
        insertArticle("changed-article")
        taskDao.insert(listOf(pendingTask("changed-article", createdAt = Date(1))))
        taskDao.claimPending(ACCOUNT_ID, "changed-lease", Date(2), Date(10_000), 1)
        runDao.insertRun(run("changed-run", Date(1)))
        runDao.insertItems(
            listOf(runItem("changed-run", "changed-article", AiSummaryRunItemState.RUNNING))
        )
        database.openHelper.writableDatabase.execSQL(
            "UPDATE article SET aiSummary = 'another summary' WHERE id = 'changed-article'"
        )

        assertEquals(
            1,
            runDao.persistAndSettleArticle(
                articleId = "changed-article",
                leaseId = "changed-lease",
                summary = "late summary",
                completedAt = Date(3),
                durationMs = 1,
            ),
        )

        assertEquals(null, taskDao.queryByArticleId("changed-article"))
        runDao.queryItems("changed-run").single().also { item ->
            assertEquals(AiSummaryRunItemState.SKIPPED, item.state)
            assertEquals(AiSummaryErrorType.ARTICLE_STATE_CHANGED, item.errorType)
        }
    }

    private fun insertArticle(articleId: String) {
        database.openHelper.writableDatabase.execSQL(
            """
            INSERT INTO article(
                id, date, title, rawDescription, shortDescription, link, feedId,
                accountId, isUnread, isStarred, isReadLater
            ) VALUES (?, 1000, ?, 'Raw', 'Short', ?, 'feed-1', 1, 1, 0, 0)
            """.trimIndent(),
            arrayOf(articleId, "Title $articleId", "https://example.com/$articleId"),
        )
    }

    private fun pendingTask(
        articleId: String,
        source: String = AiSummaryTaskSource.AUTO_NEW,
        priority: Int = AiSummaryTaskPriority.AUTO_NEW,
        createdAt: Date,
    ) =
        AiSummaryTask(
            articleId = articleId,
            accountId = ACCOUNT_ID,
            source = source,
            priority = priority,
            state = AiSummaryTaskState.PENDING,
            syncRunId = null,
            leaseId = null,
            leaseExpiresAt = null,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

    private fun stagedTask(
        articleId: String,
        createdAt: Date,
        syncRunId: String = "sync-global",
    ) =
        AiSummaryTask(
            articleId = articleId,
            accountId = ACCOUNT_ID,
            source = AiSummaryTaskSource.AUTO_NEW,
            priority = AiSummaryTaskPriority.AUTO_NEW,
            state = AiSummaryTaskState.STAGED,
            syncRunId = syncRunId,
            leaseId = null,
            leaseExpiresAt = null,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

    private fun run(
        id: String,
        createdAt: Date,
        status: String = AiSummaryRunStatus.ACTIVE,
    ) =
        AiSummaryRun(
            id = id,
            accountId = ACCOUNT_ID,
            trigger = AiSummaryRunTrigger.MANUAL,
            syncRunId = null,
            status = status,
            supersededAt = null,
            notificationSentAt = null,
            createdAt = createdAt,
            startedAt = null,
            completedAt = if (status == AiSummaryRunStatus.ACTIVE) null else createdAt,
        )

    private fun runItem(
        runId: String,
        articleId: String,
        state: String = AiSummaryRunItemState.WAITING,
    ) =
        AiSummaryRunItem(
            runId = runId,
            articleId = articleId,
            selectionSource = AiSummarySelectionSource.MANUAL,
            state = state,
            articleTitleSnapshot = "Title $articleId",
            feedNameSnapshot = "Feed",
            articlePublishedAt = Date(100),
            clientRequestId = null,
            providerRequestId = null,
            requestStartedAt = null,
            responseReceivedAt = null,
            persistedAt = null,
            completedAt = if (state == AiSummaryRunItemState.WAITING) null else Date(200),
            durationMs = null,
            errorType = null,
            errorMessage = null,
            createdAt = Date(100),
        )

    private companion object {
        const val ACCOUNT_ID = 1
    }
}
