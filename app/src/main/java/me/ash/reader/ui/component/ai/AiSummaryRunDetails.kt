package me.ash.reader.ui.component.ai

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.util.Date
import me.ash.reader.R
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryRunStatus
import me.ash.reader.domain.model.ai.AiSummaryRunWithProgress
import me.ash.reader.domain.model.ai.AiSummaryWorkerState
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.ext.DateFormat
import me.ash.reader.ui.ext.toString

@Composable
fun AiSummaryRunDetailsDialog(
    run: AiSummaryRunWithProgress?,
    showWorkerState: Boolean = false,
    onDismiss: () -> Unit,
) {
    RYDialog(
        modifier = Modifier.fillMaxWidth(0.92f),
        visible = run != null,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.ai_summary_run_details),
                    style = MaterialTheme.typography.headlineSmall,
                )
                run?.let { AiSummaryRunStatusSubtitle(it, showWorkerState) }
            }
        },
        text = {
            run?.let {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    itemsIndexed(
                        items = it.items,
                        key = { _, item -> "${item.runId}:${item.articleId}" },
                    ) { index, item ->
                        AiSummaryRunDetailItem(index + 1, item)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.ai_summary_close))
            }
        },
    )
}

@Composable
private fun AiSummaryRunStatusSubtitle(
    run: AiSummaryRunWithProgress,
    showWorkerState: Boolean,
) {
    Row(
        modifier = Modifier.padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.ai_summary_run_combined_status_prefix),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = aiSummaryCombinedStatusLabel(run),
            style = MaterialTheme.typography.bodyMedium,
            color = aiSummaryCombinedStatusColor(run),
            fontWeight = FontWeight.SemiBold,
        )
        if (showWorkerState) {
            Text(
                text = " · ${stringResource(R.string.ai_summary_worker_status_prefix)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = aiSummaryWorkerStateLabel(run.workerState),
                style = MaterialTheme.typography.bodyMedium,
                color = aiSummaryWorkerStateColor(run.workerState),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
    Text(
        text =
            stringResource(
                R.string.ai_summary_run_progress,
                run.progress.total,
                run.progress.waiting,
                run.progress.running,
                run.progress.succeeded,
                run.progress.failed,
                run.progress.skipped,
            ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
fun AiSummaryRunDetailItem(index: Int, item: AiSummaryRunItem) {
    val statusColor = aiSummaryStateColor(item.state)
    val milestone =
        when (item.state) {
            AiSummaryRunItemState.RUNNING ->
                item.requestStartedAt?.let {
                    stringResource(
                        R.string.ai_summary_run_item_started,
                        it.toString(DateFormat.YYYY_MM_DD_HH_MM_SS),
                    )
                }
            AiSummaryRunItemState.SUCCEEDED ->
                item.persistedAt?.let {
                    stringResource(
                        R.string.ai_summary_run_item_saved,
                        it.toString(DateFormat.YYYY_MM_DD_HH_MM_SS),
                    )
                }
            AiSummaryRunItemState.FAILED,
            AiSummaryRunItemState.SKIPPED,
            AiSummaryRunItemState.SUPERSEDED ->
                item.completedAt?.let {
                    stringResource(
                        R.string.ai_summary_run_item_completed,
                        it.toString(DateFormat.YYYY_MM_DD_HH_MM_SS),
                    )
                }
            else -> null
        }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            text = "$index. ${item.articleTitleSnapshot}",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = aiSummaryStateLabel(item.state),
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = " · ${item.feedNameSnapshot}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (milestone != null || item.durationMs != null) {
            Text(
                text =
                    listOfNotNull(
                            milestone,
                            item.durationMs?.let {
                                stringResource(R.string.ai_summary_run_item_duration, it / 1000.0)
                            },
                        )
                        .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!item.errorType.isNullOrBlank() || !item.errorMessage.isNullOrBlank()) {
            Text(
                text = stringResource(
                    R.string.ai_summary_run_item_error,
                    item.errorType.orEmpty(),
                    item.errorMessage.orEmpty(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (item.state == AiSummaryRunItemState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
private fun aiSummaryStateColor(state: String): Color =
    when (state) {
        AiSummaryRunItemState.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
        AiSummaryRunItemState.RUNNING ->
            if (isSystemInDarkTheme()) Color(0xFF42A5F5) else Color(0xFF1565C0)
        AiSummaryRunItemState.SUCCEEDED ->
            if (isSystemInDarkTheme()) Color(0xFF43A047) else Color(0xFF1B5E20)
        AiSummaryRunItemState.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.secondary
    }

@Composable
private fun aiSummaryCombinedStatusLabel(run: AiSummaryRunWithProgress): String =
    stringResource(
        when (run.run.status) {
            AiSummaryRunStatus.COMPLETED -> R.string.ai_summary_run_status_completed
            AiSummaryRunStatus.SUPERSEDED -> R.string.ai_summary_run_status_superseded
            else ->
                when (run.workerState) {
                    AiSummaryWorkerState.RUNNING -> R.string.ai_summary_run_status_processing
                    AiSummaryWorkerState.WAITING -> R.string.ai_summary_run_status_queued
                    else -> R.string.ai_summary_run_status_interrupted
                }
        }
    )

@Composable
private fun aiSummaryCombinedStatusColor(run: AiSummaryRunWithProgress): Color =
    when (run.run.status) {
        AiSummaryRunStatus.COMPLETED ->
            if (isSystemInDarkTheme()) Color(0xFF43A047) else Color(0xFF1B5E20)
        AiSummaryRunStatus.SUPERSEDED -> MaterialTheme.colorScheme.onSurfaceVariant
        else ->
            when (run.workerState) {
                AiSummaryWorkerState.RUNNING ->
                    if (isSystemInDarkTheme()) Color(0xFF42A5F5) else Color(0xFF1565C0)
                AiSummaryWorkerState.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.error
            }
    }

@Composable
private fun aiSummaryWorkerStateLabel(state: String): String =
    stringResource(
        when (state) {
            AiSummaryWorkerState.RUNNING -> R.string.ai_summary_worker_state_running
            AiSummaryWorkerState.WAITING -> R.string.ai_summary_worker_state_waiting
            else -> R.string.ai_summary_worker_state_finished
        }
    )

@Composable
private fun aiSummaryWorkerStateColor(state: String): Color =
    when (state) {
        AiSummaryWorkerState.RUNNING ->
            if (isSystemInDarkTheme()) Color(0xFF42A5F5) else Color(0xFF1565C0)
        AiSummaryWorkerState.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
        else ->
            if (isSystemInDarkTheme()) Color(0xFF43A047) else Color(0xFF1B5E20)
    }

@Composable
fun aiSummaryStateLabel(state: String): String =
    stringResource(
        when (state) {
            AiSummaryRunItemState.WAITING -> R.string.ai_summary_state_waiting
            AiSummaryRunItemState.RUNNING -> R.string.ai_summary_state_running
            AiSummaryRunItemState.SUCCEEDED -> R.string.ai_summary_state_succeeded
            AiSummaryRunItemState.FAILED -> R.string.ai_summary_state_failed
            AiSummaryRunItemState.SKIPPED -> R.string.ai_summary_state_skipped
            else -> R.string.ai_summary_state_superseded
        }
    )

fun formatAiSummaryRunProgress(
    context: Context,
    run: AiSummaryRunWithProgress,
): String =
    context.getString(
        R.string.ai_summary_run_progress,
        run.progress.total,
        run.progress.waiting,
        run.progress.running,
        run.progress.succeeded,
        run.progress.failed,
        run.progress.skipped,
    )
