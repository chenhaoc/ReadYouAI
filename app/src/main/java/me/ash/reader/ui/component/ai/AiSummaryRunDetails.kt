package me.ash.reader.ui.component.ai

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Date
import me.ash.reader.R
import me.ash.reader.domain.model.ai.AiSummaryRunItem
import me.ash.reader.domain.model.ai.AiSummaryRunItemState
import me.ash.reader.domain.model.ai.AiSummaryRunWithProgress
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.ext.DateFormat
import me.ash.reader.ui.ext.toString

@Composable
fun AiSummaryRunDetailsDialog(
    run: AiSummaryRunWithProgress?,
    onDismiss: () -> Unit,
) {
    RYDialog(
        visible = run != null,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_summary_run_details)) },
        text = {
            run?.let {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
                    item {
                        Text(
                            text = formatAiSummaryRunProgress(LocalContext.current, it),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    items(it.items, key = { item -> "${item.runId}:${item.articleId}" }) { item ->
                        AiSummaryRunDetailItem(item)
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
fun AiSummaryRunDetailItem(item: AiSummaryRunItem) {
    val context = LocalContext.current

    fun Date?.display(): String =
        this?.toString(DateFormat.YYYY_MM_DD_HH_MM_SS)
            ?: context.getString(R.string.ai_summary_not_recorded)

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(item.articleTitleSnapshot, style = MaterialTheme.typography.titleSmall, maxLines = 2)
        Text(
            text = "${item.feedNameSnapshot} · ${aiSummaryStateLabel(item.state)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(
                R.string.ai_summary_run_item_timing,
                item.requestStartedAt.display(),
                item.responseReceivedAt.display(),
                item.persistedAt.display(),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!item.clientRequestId.isNullOrBlank() || !item.providerRequestId.isNullOrBlank()) {
            Text(
                text = stringResource(
                    R.string.ai_summary_run_item_request_ids,
                    item.clientRequestId.orEmpty(),
                    item.providerRequestId.orEmpty(),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item.durationMs?.let { durationMs ->
            Text(
                text = stringResource(R.string.ai_summary_run_item_duration, durationMs),
                style = MaterialTheme.typography.bodySmall,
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
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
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
