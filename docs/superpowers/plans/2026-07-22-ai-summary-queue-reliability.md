# AI Summary Queue Reliability Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the unbounded pending-summary backlog with one leased execution queue, durable manual/automatic run history, truthful progress UI, completion notifications, and a paged missing-summary viewer.

**Architecture:** Room owns the source of truth through `ai_summary_task`, `ai_summary_run`, and `ai_summary_run_item`. `AiSummaryScheduler` creates fixed run windows and shares one task per article; `AiSummaryPrecomputeWorker` atomically leases 12 tasks, executes 3 concurrently, and settles every linked run item without retrying failures inside the same run. Compose screens consume DAO flows, while automatic completion notification and troubleshooting both read the same run ledger.

**Tech Stack:** Kotlin, Room 2.7.2, WorkManager 2.10.1, Hilt, coroutines/Flow, Retrofit/OkHttp, Jetpack Compose Material 3, JUnit 4, Mockito-Kotlin, AndroidX Room migration testing.

**Design reference:** `docs/superpowers/specs/2026-07-22-ai-summary-queue-reliability-design.md`

---

## File Map

### New production files

- `app/src/main/java/me/ash/reader/domain/model/ai/AiSummaryTaskModels.kt`: Room entities, persisted enum values, run projections, and error/status constants.
- `app/src/main/java/me/ash/reader/domain/repository/AiSummaryTaskDao.kt`: staging, atomic lease claims, task lifecycle, and missing-article paging queries.
- `app/src/main/java/me/ash/reader/domain/repository/AiSummaryRunDao.kt`: run/item creation, progress flows, settlement, history filters, and whole-run retention.
- `app/src/main/java/me/ash/reader/domain/service/AiSummaryScheduler.kt`: manual fixed-window and automatic sync-window orchestration.
- `app/src/main/java/me/ash/reader/domain/service/AiSummaryTaskExecutor.kt`: preflight checks, request milestones, response validation, classification, and transactional settlement.
- `app/src/main/java/me/ash/reader/domain/service/AiSummaryErrorClassifier.kt`: deterministic throwable/API error categorization and message sanitization.
- `app/src/main/java/me/ash/reader/infrastructure/android/AiSummaryNotificationHelper.kt`: automatic run result channel, count-only notification, and troubleshooting deep link.
- `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSummaryRunDialogs.kt`: shared run-detail, manual-progress, and missing-article list dialogs.
- `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/AiSummaryTroubleshootingSection.kt`: source filter and run history/detail UI.

### Replaced files

- Delete `app/src/main/java/me/ash/reader/domain/model/ai/PendingAiSummaryTask.kt`.
- Delete `app/src/main/java/me/ash/reader/domain/repository/PendingAiSummaryTaskDao.kt`.
- Delete `app/src/main/java/me/ash/reader/domain/service/PendingAiSummaryEnqueuer.kt` after callers move to `AiSummaryScheduler`.

### Main modified files

- `app/src/main/java/me/ash/reader/infrastructure/db/AndroidDatabase.kt`
- `app/src/main/java/me/ash/reader/infrastructure/di/DatabaseModule.kt`
- `app/src/main/java/me/ash/reader/domain/repository/ArticleDao.kt`
- `app/src/main/java/me/ash/reader/domain/repository/AiSummaryRepository.kt`
- `app/src/main/java/me/ash/reader/domain/service/AbstractRssRepository.kt`
- `app/src/main/java/me/ash/reader/domain/service/LocalRssService.kt`
- `app/src/main/java/me/ash/reader/domain/service/FeverRssService.kt`
- `app/src/main/java/me/ash/reader/domain/service/GoogleReaderRssService.kt`
- `app/src/main/java/me/ash/reader/domain/service/SyncWorker.kt`
- `app/src/main/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorker.kt`
- `app/src/main/java/me/ash/reader/infrastructure/net/openai/OpenAiApiService.kt`
- `app/src/main/java/me/ash/reader/infrastructure/preference/AiBackgroundSummaryLimitPreference.kt`
- `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSettingsViewModel.kt`
- `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSettingsPage.kt`
- `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/TroubleshootingViewModel.kt`
- `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/TroubleshootingPage.kt`
- `app/src/main/java/me/ash/reader/infrastructure/android/MainActivity.kt`
- `app/src/main/java/me/ash/reader/ui/page/common/ExtraName.kt`
- `app/src/main/java/me/ash/reader/ui/page/common/NotificationGroupName.kt`
- `app/src/main/java/me/ash/reader/ui/page/nav3/AppEntry.kt`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values-zh-rCN/strings.xml`

---

### Task 1: Bound the setting and harden summary HTTP calls

**Files:**
- Modify: `app/src/main/java/me/ash/reader/infrastructure/preference/AiBackgroundSummaryLimitPreference.kt:18-49`
- Modify: `app/src/main/java/me/ash/reader/infrastructure/net/openai/OpenAiApiService.kt:29-61`
- Modify: `app/src/main/java/me/ash/reader/domain/repository/AiSummaryRepository.kt:121-156`
- Test: `app/src/test/java/me/ash/reader/infrastructure/preference/AiBackgroundSummaryLimitPreferenceTest.kt`
- Test: `app/src/test/java/me/ash/reader/infrastructure/net/openai/OpenAiApiServiceTest.kt`
- Test: `app/src/test/java/me/ash/reader/domain/repository/AiSummaryRepositoryTest.kt`

- [ ] **Step 1: Replace the unlimited preference test with a 500-item option test**

```kotlin
@Test
fun valuesAreBoundedAndIncludeFiveHundred() {
    assertEquals(listOf(10, 25, 50, 100, 500), AiBackgroundSummaryLimitPreference.values.map { it.limit })
    assertSame(AiBackgroundSummaryLimitPreference.FiveHundred, AiBackgroundSummaryLimitPreference.fromValue(-1))
}
```

- [ ] **Step 2: Add an HTTP client configuration test seam and failing assertions**

Expose an internal builder used by `getInstance`, then assert:

```kotlin
@Test
fun summaryClientUsesBoundedTimeoutsAndDisablesReplay() {
    val client = OpenAiApiService.buildClient("secret", connectTimeoutSeconds = 15, readTimeoutSeconds = 120, callTimeoutSeconds = 120)
    assertEquals(15_000, client.connectTimeoutMillis)
    assertEquals(120_000, client.readTimeoutMillis)
    assertEquals(120_000, client.callTimeoutMillis)
    assertFalse(client.retryOnConnectionFailure)
}
```

- [ ] **Step 3: Run the focused tests and verify they fail**

Run:

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiBackgroundSummaryLimitPreferenceTest' --tests '*OpenAiApiServiceTest' --tests '*AiSummaryRepositoryTest'
```

Expected: failures because `FiveHundred`, `buildClient`, and blank-summary validation do not exist.

- [ ] **Step 4: Implement the bounded preference and client configuration**

```kotlin
sealed class AiBackgroundSummaryLimitPreference(val value: Int, val limit: Int) : Preference() {
    data object Ten : AiBackgroundSummaryLimitPreference(10, 10)
    data object TwentyFive : AiBackgroundSummaryLimitPreference(25, 25)
    data object Fifty : AiBackgroundSummaryLimitPreference(50, 50)
    data object OneHundred : AiBackgroundSummaryLimitPreference(100, 100)
    data object FiveHundred : AiBackgroundSummaryLimitPreference(500, 500)

    companion object {
        val default get() = TwentyFive
        val values get() = listOf(Ten, TwentyFive, Fifty, OneHundred, FiveHundred)
        fun fromValue(value: Int) = values.firstOrNull { it.value == value } ?: if (value == -1) FiveHundred else default
    }
}
```

`OpenAiApiService.getInstance` must call `buildClient` with a 15-second connect timeout, supplied read/call timeouts, and `.retryOnConnectionFailure(false)`. `summarizeArticle` must request read/call timeouts of 120 seconds and return `BizError(Exception("Empty summary returned from API"))` for blank content.

- [ ] **Step 5: Run focused tests and commit**

Run the command from Step 3. Expected: PASS.

```bash
git add app/src/main/java/me/ash/reader/infrastructure/preference/AiBackgroundSummaryLimitPreference.kt app/src/main/java/me/ash/reader/infrastructure/net/openai/OpenAiApiService.kt app/src/main/java/me/ash/reader/domain/repository/AiSummaryRepository.kt app/src/test/java/me/ash/reader/infrastructure/preference/AiBackgroundSummaryLimitPreferenceTest.kt app/src/test/java/me/ash/reader/infrastructure/net/openai/OpenAiApiServiceTest.kt app/src/test/java/me/ash/reader/domain/repository/AiSummaryRepositoryTest.kt
git commit -m "fix(ai-summary): 收紧批次上限与请求超时"
```

---

### Task 2: Replace the pending table with task and run ledgers

**Files:**
- Create: `app/src/main/java/me/ash/reader/domain/model/ai/AiSummaryTaskModels.kt`
- Create: `app/src/main/java/me/ash/reader/domain/repository/AiSummaryTaskDao.kt`
- Create: `app/src/main/java/me/ash/reader/domain/repository/AiSummaryRunDao.kt`
- Modify: `app/src/main/java/me/ash/reader/infrastructure/db/AndroidDatabase.kt:26-105,327`
- Modify: `app/src/main/java/me/ash/reader/infrastructure/di/DatabaseModule.kt:9-64`
- Modify: `gradle/libs.versions.toml`
- Modify: `app/build.gradle.kts:221-227`
- Delete: `app/src/main/java/me/ash/reader/domain/model/ai/PendingAiSummaryTask.kt`
- Delete: `app/src/main/java/me/ash/reader/domain/repository/PendingAiSummaryTaskDao.kt`
- Test: `app/src/androidTest/java/me/ash/reader/infrastructure/db/AiSummaryMigrationTest.kt`
- Test: `app/src/androidTest/java/me/ash/reader/domain/repository/AiSummaryDaoTest.kt`

- [ ] **Step 1: Add Room test dependencies and migration tests**

Add `room-testing` to the version catalog and `androidTestImplementation(libs.room.testing)`. Create a migration test that opens schema 13, inserts one old pending row plus an article with an existing summary, runs migration 13 to 14, and asserts:

```kotlin
assertEquals(0, db.query("SELECT COUNT(*) FROM ai_summary_task").singleInt())
assertEquals("existing summary", db.query("SELECT aiSummary FROM article WHERE id = 'article-1'").singleString())
assertEquals(0, db.query("SELECT COUNT(*) FROM ai_summary_run").singleInt())
```

- [ ] **Step 2: Add DAO tests for lease exclusivity, shared items, ordering, and whole-run pruning**

The tests must cover:

```kotlin
val firstLease = taskDao.claimPending(accountId = 1, leaseId = "lease-a", now = now, leaseExpiresAt = expires, limit = 12)
val secondLease = taskDao.claimPending(accountId = 1, leaseId = "lease-b", now = now, leaseExpiresAt = expires, limit = 12)
assertEquals(12, firstLease.size)
assertTrue(firstLease.map { it.articleId }.intersect(secondLease.map { it.articleId }.toSet()).isEmpty())
```

Also assert manual priority sorts before `AUTO_NEW`, `AUTO_NEW` before `AUTO_BACKFILL`, missing articles sort by `date DESC, id DESC`, and pruning deletes complete runs without leaving orphan items.

- [ ] **Step 3: Run instrumentation compilation and verify failures**

```bash
./gradlew :app:compileGithubAiDebugAndroidTestKotlin
```

Expected: FAIL because version 14 entities, DAOs, and migration are absent.

- [ ] **Step 4: Implement Room entities and projections**

Use string-backed constants at the database boundary to keep SQL explicit. The core entities must have these shapes:

```kotlin
@Entity(tableName = "ai_summary_task", indices = [Index("accountId"), Index(value = ["accountId", "state", "priority"])])
data class AiSummaryTask(
    @PrimaryKey val articleId: String,
    val accountId: Int,
    val source: String,
    val priority: Int,
    val state: String,
    val syncRunId: String?,
    val leaseId: String?,
    val leaseExpiresAt: Date?,
    val createdAt: Date,
    val updatedAt: Date,
)

@Entity(tableName = "ai_summary_run", indices = [Index("accountId"), Index("trigger"), Index("createdAt")])
data class AiSummaryRun(
    @PrimaryKey val id: String,
    val accountId: Int,
    val trigger: String,
    val syncRunId: String?,
    val status: String,
    val supersededAt: Date?,
    val notificationSentAt: Date?,
    val createdAt: Date,
    val startedAt: Date?,
    val completedAt: Date?,
)

@Entity(
    tableName = "ai_summary_run_item",
    primaryKeys = ["runId", "articleId"],
    foreignKeys = [ForeignKey(entity = AiSummaryRun::class, parentColumns = ["id"], childColumns = ["runId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("runId"), Index("articleId"), Index("state")],
)
data class AiSummaryRunItem(
    val runId: String,
    val articleId: String,
    val selectionSource: String,
    val state: String,
    val articleTitleSnapshot: String,
    val feedNameSnapshot: String,
    val articlePublishedAt: Date,
    val clientRequestId: String?,
    val providerRequestId: String?,
    val requestStartedAt: Date?,
    val responseReceivedAt: Date?,
    val persistedAt: Date?,
    val completedAt: Date?,
    val durationMs: Long?,
    val errorType: String?,
    val errorMessage: String?,
    val createdAt: Date,
)
```

- [ ] **Step 5: Implement atomic DAO operations**

Make `AiSummaryTaskDao` an abstract `@Dao` so `claimPending` can run query-update-query inside one `@Transaction`. The conditional update must include `state = 'PENDING'`; the final query returns only rows with the new `leaseId`. Add transactional settlement methods to `AiSummaryRunDao` that update all `WAITING`/`RUNNING` items for an article and delete the physical task.

- [ ] **Step 6: Add migration 13 to 14 and update schema exports**

`MIGRATION_13_14` must drop `pending_ai_summary_task`, create the three new tables and indexes, and leave them empty. Bump `AndroidDatabase` to 14, expose both DAOs, add providers, and run KSP so `app/schemas/me.ash.reader.infrastructure.db.AndroidDatabase/14.json` is generated.

- [ ] **Step 7: Run DAO and migration tests on the connected device**

```bash
./gradlew :app:connectedGithubAiDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.ash.reader.infrastructure.db.AiSummaryMigrationTest,me.ash.reader.domain.repository.AiSummaryDaoTest
```

Expected: PASS.

- [ ] **Step 8: Commit the schema layer**

```bash
git add app/build.gradle.kts gradle/libs.versions.toml app/schemas app/src/main/java/me/ash/reader/domain/model/ai app/src/main/java/me/ash/reader/domain/repository app/src/main/java/me/ash/reader/infrastructure/db/AndroidDatabase.kt app/src/main/java/me/ash/reader/infrastructure/di/DatabaseModule.kt app/src/androidTest
git commit -m "feat(ai-summary): 建立任务与运行台账"
```

---

### Task 3: Implement fixed manual runs and ledger retention

**Files:**
- Create: `app/src/main/java/me/ash/reader/domain/service/AiSummaryScheduler.kt`
- Modify: `app/src/main/java/me/ash/reader/domain/repository/ArticleDao.kt:806-821`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummarySchedulerTest.kt`
- Test: `app/src/androidTest/java/me/ash/reader/domain/repository/AiSummaryDaoTest.kt`

- [ ] **Step 1: Write scheduler tests with mocked DAO boundaries**

Cover fixed 50 candidates, superseding old waiting items, sharing an already-running task, promoting auto pending priority, and no refill after failures. The primary assertion is:

```kotlin
val result = scheduler.createManualRun(accountId = 1, limit = 50)
assertEquals(50, result.selectedCount)
verify(runDao).createRunWithItems(argThat { items.size == 50 })
verify(taskDao).upsertManualTasks(argThat { tasks.map { it.articleId }.distinct().size == 50 })
```

- [ ] **Step 2: Run the scheduler test and verify failure**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummarySchedulerTest'
```

Expected: FAIL because `AiSummaryScheduler` is absent.

- [ ] **Step 3: Implement eligible candidate queries and fixed-run creation**

Add stable ordering and keyset paging DTOs to `ArticleDao`. `createManualRun` must:

```kotlin
suspend fun createManualRun(accountId: Int, limit: Int): ManualRunResult = database.withTransaction {
    val candidates = articleDao.queryUnreadAutoSummaryMissing(accountId, limit)
    if (candidates.isEmpty()) return@withTransaction ManualRunResult.Empty
    runDao.supersedeOpenManualRuns(accountId, now)
    val run = AiSummaryRun.manual(accountId, now)
    runDao.insertRun(run)
    runDao.insertItems(candidates.map { it.toRunItem(run.id, MANUAL) })
    taskDao.attachManualCandidates(accountId, candidates.map { it.id }, now)
    pruneHistory(accountId)
    ManualRunResult.Created(run.id, candidates.size)
}
```

Use an injected clock/UUID factory in tests, and execute the public operation through `AndroidDatabase.withTransaction`.

- [ ] **Step 4: Implement whole-run retention**

After a run settles, repeatedly delete the oldest deletable run while either `runCount > 20` or `itemCount > 1000`. Never delete a run containing `WAITING` or `RUNNING` items.

- [ ] **Step 5: Run unit and DAO tests, then commit**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummarySchedulerTest'
./gradlew :app:connectedGithubAiDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.ash.reader.domain.repository.AiSummaryDaoTest
git add app/src/main/java/me/ash/reader/domain/service/AiSummaryScheduler.kt app/src/main/java/me/ash/reader/domain/repository/ArticleDao.kt app/src/test/java/me/ash/reader/domain/service/AiSummarySchedulerTest.kt app/src/androidTest/java/me/ash/reader/domain/repository/AiSummaryDaoTest.kt
git commit -m "feat(ai-summary): 实现固定手动运行调度"
```

---

### Task 4: Build one global automatic window per sync

**Files:**
- Modify: `app/src/main/java/me/ash/reader/domain/service/AbstractRssRepository.kt:96-100`
- Modify: `app/src/main/java/me/ash/reader/domain/service/LocalRssService.kt:59-100`
- Modify: `app/src/main/java/me/ash/reader/domain/service/FeverRssService.kt:150-268`
- Modify: `app/src/main/java/me/ash/reader/domain/service/GoogleReaderRssService.kt:233-497`
- Modify: `app/src/main/java/me/ash/reader/domain/service/SyncWorker.kt:13-83`
- Delete: `app/src/main/java/me/ash/reader/domain/service/PendingAiSummaryEnqueuer.kt`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummarySchedulerTest.kt`
- Test: `app/src/test/java/me/ash/reader/domain/service/SyncWorkerTest.kt`

- [ ] **Step 1: Add failing tests for global cap and switch behavior**

Test `finalizeAutomaticRun` with 80 staged articles from several insertion calls:

```kotlin
val run = scheduler.finalizeAutomaticRun(accountId = 1, syncRunId = "sync-1", limit = 50, includeHistorical = true)
assertEquals(50, run.selectedCount)
assertEquals(40, run.newCount)
assertEquals(10, run.backfillCount)
```

Also assert `includeHistorical = false` never queries old missing articles and a failed sync calls `discardStaged(syncRunId)` without creating a run.

- [ ] **Step 2: Run focused tests and verify failure**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummarySchedulerTest' --tests '*SyncWorkerTest'
```

- [ ] **Step 3: Thread `syncRunId` through RSS sync implementations**

Change the abstract signature to:

```kotlin
abstract suspend fun sync(accountId: Int, feedId: String?, groupId: String?, syncRunId: String): ListenableWorker.Result
```

Replace each `pendingAiSummaryEnqueuer.enqueue(accountId, newArticles)` call with `aiSummaryScheduler.stageNewArticles(accountId, syncRunId, newArticles)`. Staging filters configuration, unread state, blank summary, and feed `isAutoSummary`, but applies no per-call limit.

- [ ] **Step 4: Finalize once in `SyncWorker`**

Generate one UUID before `rssRepository.sync`. On success call `finalizeAutomaticRun` once using the current `N` and backfill switch; on failure call `discardStaged`. Keep `ReaderWorker` before the summary coordinator and remove the old per-sync backfill enqueue call.

- [ ] **Step 5: Run focused tests and commit**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummarySchedulerTest' --tests '*SyncWorkerTest'
git add app/src/main/java/me/ash/reader/domain/service app/src/test/java/me/ash/reader/domain/service
git commit -m "feat(ai-summary): 按同步建立全局自动窗口"
```

---

### Task 5: Execute one article with truthful milestones and typed failures

**Files:**
- Create: `app/src/main/java/me/ash/reader/domain/service/AiSummaryErrorClassifier.kt`
- Create: `app/src/main/java/me/ash/reader/domain/service/AiSummaryTaskExecutor.kt`
- Modify: `app/src/main/java/me/ash/reader/domain/repository/ArticleDao.kt:421-425`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummaryErrorClassifierTest.kt`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummaryTaskExecutorTest.kt`

- [ ] **Step 1: Write failure-classifier tests**

Assert `UnknownHostException -> DNS`, `ConnectException -> CONNECT`, `SocketTimeoutException -> TIMEOUT`, HTTP/business error -> `HTTP`, blank response -> `EMPTY_RESPONSE`, and sanitizer removes authorization values and truncates to 500 characters.

- [ ] **Step 2: Write executor tests for every request phase**

Use mocked repository/DAOs to assert:

```kotlin
inOrder(runDao, repository, articleDao, runDao) {
    verify(runDao).markRequestStarted(articleId, clientRequestId, startedAt)
    verify(repository).summarizeArticle(any(), any(), any(), any(), any())
    verify(runDao).markResponseReceived(articleId, any(), any())
    verify(articleDao).updateAiSummaryIfMissing(articleId, "summary")
}
```

The affected-row count must be exactly 1. Blank content and update count 0 settle `FAILED`; missing article, disabled feed, existing summary, or no content before request settle `SKIPPED`.

- [ ] **Step 3: Run tests and verify failure**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryErrorClassifierTest' --tests '*AiSummaryTaskExecutorTest'
```

- [ ] **Step 4: Implement classifier and executor**

`AiSummaryTaskExecutor.execute(task)` must update milestones around the call, use full-content cache with description fallbacks, validate nonblank data, and settle through transaction-owned DAO methods. It must never enqueue a retry.

- [ ] **Step 5: Run tests and commit**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryErrorClassifierTest' --tests '*AiSummaryTaskExecutorTest'
git add app/src/main/java/me/ash/reader/domain/service/AiSummaryErrorClassifier.kt app/src/main/java/me/ash/reader/domain/service/AiSummaryTaskExecutor.kt app/src/main/java/me/ash/reader/domain/repository/ArticleDao.kt app/src/test/java/me/ash/reader/domain/service
git commit -m "feat(ai-summary): 记录请求阶段与结构化失败"
```

---

### Task 6: Replace retrying Worker behavior with leased 12-by-3 segments

**Files:**
- Modify: `app/src/main/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorker.kt:1-224`
- Modify: `app/src/main/java/me/ash/reader/domain/service/SyncWorker.kt:50-80`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorkerTest.kt`

- [ ] **Step 1: Replace exponential-backoff tests with segment tests**

Extract a pure internal `AiSummarySegmentProcessor` used by the Worker and test it directly. Required cases:

```kotlin
assertEquals(12, claimed.size)
assertTrue(maxObservedConcurrency <= 3)
assertTrue(result.hasMorePending)
```

Add a case where all 12 executors return failure and assert a continuation is still requested for two remaining pending tasks. Add an expired lease case that settles `INTERRUPTED` and never invokes the repository.

- [ ] **Step 2: Run Worker tests and verify failure**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryPrecomputeWorkerTest'
```

- [ ] **Step 3: Implement unique account coordinator and segmentation**

Keep the class name for Hilt/WorkManager compatibility, but replace its loop with one segment:

```kotlin
override suspend fun doWork(): Result {
    val accountId = inputData.getInt(SyncWorker.INPUT_ACCOUNT_ID, -1).also { require(it != -1) }
    taskDao.settleExpiredLeases(accountId, Date())
    val leaseId = UUID.randomUUID().toString()
    val tasks = taskDao.claimPending(accountId, leaseId, Date(), Date(System.currentTimeMillis() + LEASE_MS), 12)
    coroutineScope {
        val semaphore = Semaphore(3)
        tasks.map { async { semaphore.withPermit { executor.execute(it) } } }.awaitAll()
    }
    if (taskDao.hasPending(accountId)) enqueueContinuation(workManager, accountId)
    runRepository.finalizeSettledRuns(accountId)
    return Result.success()
}
```

All triggers use `AI_SUMMARY_COORDINATOR:<accountId>` and one WorkManager chain. Remove task retry counters, `nextRunAt`, and Worker backoff criteria.

- [ ] **Step 4: Run Worker and sync tests, then commit**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryPrecomputeWorkerTest' --tests '*SyncWorkerTest'
git add app/src/main/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorker.kt app/src/main/java/me/ash/reader/domain/service/SyncWorker.kt app/src/test/java/me/ash/reader/domain/service
git commit -m "fix(ai-summary): 使用租约串行协调摘要任务"
```

---

### Task 7: Send automatic completion notifications and deep-link to a run

**Files:**
- Create: `app/src/main/java/me/ash/reader/infrastructure/android/AiSummaryNotificationHelper.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/common/ExtraName.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/common/NotificationGroupName.kt`
- Modify: `app/src/main/java/me/ash/reader/infrastructure/android/MainActivity.kt:107-205,220-265`
- Modify: `app/src/main/java/me/ash/reader/ui/page/nav3/AppEntry.kt:377-392`
- Modify: `app/src/main/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorker.kt`
- Test: `app/src/test/java/me/ash/reader/infrastructure/android/AiSummaryNotificationPolicyTest.kt`

- [ ] **Step 1: Write notification policy tests**

```kotlin
assertFalse(shouldNotifyAutomaticRun(attempted = 0, completed = true))
assertTrue(shouldNotifyAutomaticRun(attempted = 1, completed = true))
assertFalse(shouldNotifyAutomaticRun(attempted = 10, completed = false))
```

- [ ] **Step 2: Implement notification helper**

Create a dedicated `AI_SUMMARY_RESULT` channel. Notification content is count-only: success, failure, skipped. Its immutable/update-current `PendingIntent` opens `MainActivity` with `AI_SUMMARY_RUN_ID` and no article title/content.

- [ ] **Step 3: Add launch action and navigation target**

Add `LaunchAction.OpenAiSummaryRun(runId)`. `MainActivity` should route to `Route.Troubleshooting(runId)`; change the route from a data object to `@Serializable data class Troubleshooting(val runId: String? = null)`. `TroubleshootingPage` receives the run ID and opens that detail after its ledger Flow loads.

- [ ] **Step 4: Notify newly settled automatic runs exactly once**

Use the `notificationSentAt` field created in Task 2. `claimUnnotifiedSettledAutomaticRuns` must atomically mark rows before emitting notifications, and only select runs with at least one non-null `requestStartedAt`.

- [ ] **Step 5: Run tests and commit**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryNotificationPolicyTest'
git add app/src/main/java/me/ash/reader/infrastructure/android app/src/main/java/me/ash/reader/ui/page/common app/src/main/java/me/ash/reader/ui/page/nav3 app/src/main/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorker.kt app/src/test/java/me/ash/reader/infrastructure/android
git commit -m "feat(ai-summary): 通知自动摘要运行结果"
```

---

### Task 8: Add settings progress, latest automatic result, and missing list

**Files:**
- Create: `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSummaryRunDialogs.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSettingsViewModel.kt:24-178`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSettingsPage.kt:330-505`
- Modify: `app/src/main/res/values/strings.xml:537-551`
- Modify: `app/src/main/res/values-zh-rCN/strings.xml:456-470`
- Test: `app/src/test/java/me/ash/reader/ui/page/settings/ai/AiSummaryRunPresentationTest.kt`

- [ ] **Step 1: Write presentation mapper tests**

Test running and completed text from one `AiSummaryRunProgress`:

```kotlin
val progress = AiSummaryRunProgress(total = 50, waiting = 2, running = 3, succeeded = 33, failed = 10, skipped = 2)
assertEquals("33 / 50", progress.primaryCount)
assertFalse(progress.isSettled)
```

- [ ] **Step 2: Expose settings screen flows**

`AiSettingsViewModel` must expose:

```kotlin
val latestAutomaticRun: StateFlow<AiSummaryRunWithProgress?>
val eligibleMissingCount: StateFlow<Int>
val activeManualRun: StateFlow<AiSummaryRunWithProgress?>
fun startManualBackfill(): Flow<ManualRunResult>
fun loadMissingPage(cursor: MissingArticleCursor?, limit: Int = 50): List<MissingSummaryArticle>
```

Use the current account ID and restart these flows when account changes.

- [ ] **Step 3: Replace enqueue toast semantics with a real progress dialog**

After confirmation, call `createManualRun`, start the coordinator, and open `AiSummaryRunProgressDialog(runId)`. The dialog displays total/waiting/running/succeeded/failed/skipped and remains dismissible without cancelling work.

- [ ] **Step 4: Add latest automatic run and missing-summary settings rows**

Place both under summarization settings. Latest automatic run opens shared run details. Missing count opens a bounded-height `RYDialog` with a `LazyColumn`; load 50 rows at a time by `(date,id)` cursor and append when the final visible item is reached. Rows show title, feed name, and published time only.

- [ ] **Step 5: Update limit copy and resources**

Remove unlimited strings and add English/Simplified Chinese strings for all statuses, run source, result counts, recent automatic result, missing count/list, no records, load failure, and close action.

- [ ] **Step 6: Run tests and compile UI**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryRunPresentationTest' :app:compileGithubAiDebugKotlin
```

Expected: PASS.

- [ ] **Step 7: Commit settings UI**

```bash
git add app/src/main/java/me/ash/reader/ui/page/settings/ai app/src/main/res/values/strings.xml app/src/main/res/values-zh-rCN/strings.xml
git commit -m "feat(ai-summary): 展示补齐进度与缺失文章"
```

---

### Task 9: Add automatic/manual run history to troubleshooting

**Files:**
- Create: `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/AiSummaryTroubleshootingSection.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/TroubleshootingViewModel.kt:28-80`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/TroubleshootingPage.kt:75-218`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/values-zh-rCN/strings.xml`
- Test: `app/src/test/java/me/ash/reader/ui/page/settings/troubleshooting/AiSummaryTroubleshootingFilterTest.kt`

- [ ] **Step 1: Write source filter tests**

```kotlin
assertEquals(3, filterRuns(runs, AiSummaryRunFilter.ALL).size)
assertEquals(listOf("auto-1", "auto-2"), filterRuns(runs, AiSummaryRunFilter.AUTOMATIC).map { it.id })
assertEquals(listOf("manual-1"), filterRuns(runs, AiSummaryRunFilter.MANUAL).map { it.id })
```

- [ ] **Step 2: Expose run history and selected details in the ViewModel**

Use DAO flows limited by the retained 20 runs. The UI state carries selected filter, selected run ID, selected run items, and handles the optional notification-provided run ID.

- [ ] **Step 3: Build the troubleshooting section**

Use a Material 3 single-choice segmented control for `All / Automatic / Manual`. Each list row shows source, timestamp, run state, total, succeeded, failed, and skipped. Reuse the detail dialog from `AiSummaryRunDialogs.kt`; show article snapshot, milestone phase, client/provider request IDs, duration, error type, and sanitized error text.

- [ ] **Step 4: Run tests and compile**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummaryTroubleshootingFilterTest' :app:compileGithubAiDebugKotlin
```

- [ ] **Step 5: Commit troubleshooting UI**

```bash
git add app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting app/src/main/res/values/strings.xml app/src/main/res/values-zh-rCN/strings.xml app/src/test/java/me/ash/reader/ui/page/settings/troubleshooting
git commit -m "feat(ai-summary): 在故障排除页展示运行历史"
```

---

### Task 10: Full regression, migration, APK, and device verification

**Files:**
- Modify only files required by failures found in this task.
- Verify: `app/schemas/me.ash.reader.infrastructure.db.AndroidDatabase/14.json`

- [ ] **Step 1: Run all AI-summary-focused unit tests**

```bash
./gradlew :app:testGithubAiDebugUnitTest --tests '*AiSummary*' --tests '*SyncWorkerTest' --tests '*OpenAiApiServiceTest'
```

Expected: PASS.

- [ ] **Step 2: Run database instrumentation tests**

```bash
./gradlew :app:connectedGithubAiDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.ash.reader.infrastructure.db.AiSummaryMigrationTest,me.ash.reader.domain.repository.AiSummaryDaoTest
```

Expected: PASS on the connected phone.

- [ ] **Step 3: Run static/build verification**

```bash
./gradlew :app:lintGithubAiDebug :app:assembleGithubAiDebug
```

Expected: BUILD SUCCESSFUL and a debug APK under `app/build/outputs/apk/githubAi/debug/`.

- [ ] **Step 4: Install over the current debug-signed app without clearing data**

```bash
adb install -r app/build/outputs/apk/githubAi/debug/ReadYouAI-*.apk
adb shell dumpsys package me.ash.reader.ai | rg 'DEBUGGABLE|versionName'
```

Expected: install success, package remains debuggable, existing articles and summaries remain.

- [ ] **Step 5: Verify migration and UI on device**

Using `run-as me.ash.reader.ai` and a copied database snapshot, assert old `pending_ai_summary_task` is gone, new tables exist, and existing nonblank summary count is unchanged. Open:

1. `设置 > AI > 摘要` and verify limit values include 500 and no unlimited option.
2. Missing-summary list and verify newest-first eligible articles.
3. Manual backfill with limit 50 and verify live counts settle to exactly 50 terminal items.
4. `故障排除 > AI 摘要任务` and verify the manual run plus article detail phases.
5. Trigger one sync and verify one automatic run, global cap, completion notification, and notification deep link.

- [ ] **Step 6: Inspect logs and database invariants**

Confirm:

```sql
SELECT articleId, COUNT(*) FROM ai_summary_task GROUP BY articleId HAVING COUNT(*) > 1;
SELECT runId, COUNT(*) FROM ai_summary_run_item GROUP BY runId;
SELECT COUNT(*) FROM ai_summary_run;
SELECT COUNT(*) FROM ai_summary_run_item;
```

Expected: no duplicate task article IDs, at most 20 retained runs, at most 1,000 retained items after runs settle, and no API keys/full article content in errors.

- [ ] **Step 7: Review the complete diff and commit any verification fixes**

```bash
git diff --check
git status --short
git log --oneline --decorate -12
```

If verification required a fix, commit only that focused change as `fix(ai-summary): 修复端到端验证问题`. Do not amend earlier commits.

---

## Completion Gate

Implementation is complete only when:

- All focused unit and connected Room tests pass.
- `lintGithubAiDebug` and `assembleGithubAiDebug` pass.
- Schema 14 is committed and migration clears only the old pending backlog.
- Manual 50 produces a fixed 50-item run with truthful terminal counts.
- Automatic sync creates one global bounded run and notifies only after at least one request started.
- Troubleshooting can distinguish request-started, response-received, and persisted phases.
- No unrelated worktree files or user-owned files are staged.
