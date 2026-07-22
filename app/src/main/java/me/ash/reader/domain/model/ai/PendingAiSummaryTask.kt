package me.ash.reader.domain.model.ai

import java.util.Date

@Deprecated("Use AiSummaryTask")
data class PendingAiSummaryTask(
    val articleId: String,
    val accountId: Int,
    val createdAt: Date,
    val attemptCount: Int = 0,
    val lastAttemptAt: Date? = null,
    val nextRunAt: Date = Date(0L),
)
