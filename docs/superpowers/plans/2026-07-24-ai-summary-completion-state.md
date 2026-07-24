# AI Summary Completion State Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ensure interrupted summary leases always reach a terminal state and make run, Worker, and per-article status explicit and live in task details.

**Architecture:** Keep the existing account-scoped execution chain and Room ledgers. A claimed physical task remains visually waiting until `markRequestStarted`; when an interrupted lease remains, a lightweight delayed recovery Worker settles it without entering or blocking the model execution queue, while app startup restores persisted unfinished tasks. Compose observes selected runs by ID and renders run/Worker progress in the fixed dialog title area.

**Tech Stack:** Kotlin, Room, WorkManager, coroutines/Flow, Jetpack Compose Material 3, JUnit 4, AndroidX instrumentation tests.

## Global Constraints

- Keep one account-scoped summary queue.
- Keep the model request timeout at 120 seconds.
- Do not retry failed articles inside the same run.
- Preserve the configured manual selection count.
- Retain at most 20 runs and 1000 item details.

---

### Task 1: Make article state reflect actual request execution

**Files:**
- Modify: `app/src/main/java/me/ash/reader/domain/repository/AiSummaryTaskDao.kt`
- Modify: `app/src/main/java/me/ash/reader/domain/repository/AiSummaryRunDao.kt`
- Modify: `app/src/main/java/me/ash/reader/domain/service/AiSummaryScheduler.kt`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummarySchedulerTest.kt`
- Test: `app/src/androidTest/java/me/ash/reader/domain/repository/AiSummaryDaoTest.kt`

- [ ] Change `claimPending` so it leases physical tasks without changing linked run items from `WAITING` to `RUNNING`.
- [ ] Keep `markRequestStarted` as the only transition that marks linked items `RUNNING`.
- [ ] Add `queryRequestStartedArticleIds(articleIds)` so a new manual run only inherits `RUNNING` for requests that already reached the provider boundary.
- [ ] Update scheduler and DAO tests to cover claimed-but-not-started and already-started shared work.

### Task 2: Guarantee expired-lease settlement

**Files:**
- Modify: `app/src/main/java/me/ash/reader/domain/repository/AiSummaryTaskDao.kt`
- Modify: `app/src/main/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorker.kt`
- Modify: `app/src/main/java/me/ash/reader/infrastructure/android/AndroidApp.kt`
- Test: `app/src/test/java/me/ash/reader/domain/service/AiSummaryPrecomputeWorkerTest.kt`

- [ ] Query the earliest lease expiry for account-scoped `RUNNING` tasks.
- [ ] At Worker completion, append the execution queue immediately for `PENDING` tasks and independently schedule lease-only recovery for the earliest remaining lease.
- [ ] On app startup, enqueue the existing account-scoped Worker chain for accounts with persisted unfinished tasks.
- [ ] Test continuation-delay selection for pending, future lease, expired lease, and empty queue cases.

### Task 3: Show live run and Worker completion state

**Files:**
- Modify: `app/src/main/java/me/ash/reader/domain/model/ai/AiSummaryTaskModels.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/component/ai/AiSummaryRunDetails.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSettingsViewModel.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/ai/AiSettingsPage.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/TroubleshootingViewModel.kt`
- Modify: `app/src/main/java/me/ash/reader/ui/page/settings/troubleshooting/TroubleshootingPage.kt`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/res/values-zh-rCN/strings.xml`

- [ ] Derive `RUNNING`, `WAITING`, or `FINISHED` from account-scoped AI Worker `WorkInfo` records.
- [ ] Store selected run IDs and resolve details from live DAO flows instead of retaining clicked snapshots.
- [ ] Move run status, Worker status, and progress into the dialog title/subtitle so they remain fixed while article rows scroll.
- [ ] Show explicit run completion state and preserve the compact numbered article list.

### Task 4: Verify and deliver

**Files:**
- Verify all files above.

- [ ] Run focused JVM tests for scheduler, Worker policy, and Worker-state mapping.
- [ ] Run focused DAO instrumentation tests once on the connected device.
- [ ] Review the resulting diff and run `git diff --check`.
- [ ] Commit with the repository's Chinese Conventional Commit format.
- [ ] Build `assembleGithubAiDebug` once and install the resulting APK on the connected phone.
