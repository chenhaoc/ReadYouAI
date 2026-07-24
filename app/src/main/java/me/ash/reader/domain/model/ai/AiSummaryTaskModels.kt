package me.ash.reader.domain.model.ai

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Date
import me.ash.reader.domain.model.article.Article

object AiSummaryTaskSource {
    const val MANUAL = "MANUAL"
    const val AUTO_NEW = "AUTO_NEW"
    const val AUTO_BACKFILL = "AUTO_BACKFILL"
}

object AiSummaryTaskPriority {
    const val MANUAL = 300
    const val AUTO_NEW = 200
    const val AUTO_BACKFILL = 100
}

object AiSummaryTaskState {
    const val STAGED = "STAGED"
    const val PENDING = "PENDING"
    const val RUNNING = "RUNNING"
}

object AiSummaryRunTrigger {
    const val MANUAL = "MANUAL"
    const val AUTO_SYNC = "AUTO_SYNC"
}

object AiSummaryRunStatus {
    const val ACTIVE = "ACTIVE"
    const val COMPLETED = "COMPLETED"
    const val SUPERSEDED = "SUPERSEDED"
}

object AiSummaryWorkerState {
    const val RUNNING = "RUNNING"
    const val WAITING = "WAITING"
    const val FINISHED = "FINISHED"
}

object AiSummarySelectionSource {
    const val MANUAL = "MANUAL"
    const val AUTO_NEW = "AUTO_NEW"
    const val AUTO_BACKFILL = "AUTO_BACKFILL"
}

object AiSummaryRunItemState {
    const val WAITING = "WAITING"
    const val RUNNING = "RUNNING"
    const val SUCCEEDED = "SUCCEEDED"
    const val FAILED = "FAILED"
    const val SKIPPED = "SKIPPED"
    const val SUPERSEDED = "SUPERSEDED"
}

object AiSummaryErrorType {
    const val DNS = "DNS"
    const val CONNECT = "CONNECT"
    const val TIMEOUT = "TIMEOUT"
    const val HTTP = "HTTP"
    const val EMPTY_RESPONSE = "EMPTY_RESPONSE"
    const val PARSE = "PARSE"
    const val DB_WRITE = "DB_WRITE"
    const val CONFIG_UNAVAILABLE = "CONFIG_UNAVAILABLE"
    const val ARTICLE_STATE_CHANGED = "ARTICLE_STATE_CHANGED"
    const val INTERRUPTED = "INTERRUPTED"
    const val UNKNOWN = "UNKNOWN"
}

@Entity(
    tableName = "ai_summary_task",
    foreignKeys = [
        ForeignKey(
            entity = Article::class,
            parentColumns = ["id"],
            childColumns = ["articleId"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("accountId"),
        Index("syncRunId"),
        Index(value = ["accountId", "state", "priority", "createdAt"]),
    ],
)
data class AiSummaryTask(
    @PrimaryKey
    val articleId: String,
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

@Entity(
    tableName = "ai_summary_run",
    indices = [
        Index("accountId"),
        Index("trigger"),
        Index("syncRunId"),
        Index("createdAt"),
    ],
)
data class AiSummaryRun(
    @PrimaryKey
    val id: String,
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
    foreignKeys = [
        ForeignKey(
            entity = AiSummaryRun::class,
            parentColumns = ["id"],
            childColumns = ["runId"],
            onDelete = ForeignKey.CASCADE,
        ),
        // Cascade article deletion so a summary run cannot strand items in WAITING/RUNNING
        // when the article is removed mid-flight; deleting the item then lets
        // finishSettledLinkedRuns close the run instead of leaving it ACTIVE forever.
        ForeignKey(
            entity = Article::class,
            parentColumns = ["id"],
            childColumns = ["articleId"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("runId"),
        Index("articleId"),
        Index("state"),
        Index(value = ["runId", "state"]),
    ],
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

data class AiSummaryRunProgress(
    val total: Int,
    val waiting: Int,
    val running: Int,
    val succeeded: Int,
    val failed: Int,
    val skipped: Int,
    val superseded: Int,
)

data class AiSummaryRunWithProgress(
    val run: AiSummaryRun,
    val progress: AiSummaryRunProgress,
    val items: List<AiSummaryRunItem> = emptyList(),
    val workerState: String = AiSummaryWorkerState.FINISHED,
)

fun AiSummaryRun.toRunWithProgress(
    items: List<AiSummaryRunItem>,
    currentWorkerState: String,
): AiSummaryRunWithProgress =
    AiSummaryRunWithProgress(
        run = this,
        progress =
            AiSummaryRunProgress(
                total = items.size,
                waiting = items.count { it.state == AiSummaryRunItemState.WAITING },
                running = items.count { it.state == AiSummaryRunItemState.RUNNING },
                succeeded = items.count { it.state == AiSummaryRunItemState.SUCCEEDED },
                failed = items.count { it.state == AiSummaryRunItemState.FAILED },
                skipped = items.count { it.state == AiSummaryRunItemState.SKIPPED },
                superseded = items.count { it.state == AiSummaryRunItemState.SUPERSEDED },
            ),
        items = items,
        workerState =
            if (status == AiSummaryRunStatus.ACTIVE) {
                currentWorkerState
            } else {
                AiSummaryWorkerState.FINISHED
            },
    )

data class MissingSummaryArticle(
    val id: String,
    val title: String,
    val feedId: String,
    val feedName: String,
    val publishedAt: Date,
)

data class MissingArticleCursor(
    val publishedAt: Date,
    val articleId: String,
)
