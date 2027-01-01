package me.ash.reader.ui.page.home.reading

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.repository.AiChatStreamPhase
import me.ash.reader.ui.component.base.consumeBottomSheetUpwardOverscroll

@Composable
internal fun formatAiChatStreamStatus(
    phase: AiChatStreamPhase?,
    partialText: String,
): String =
    when (phase) {
        null -> ""
        AiChatStreamPhase.Connecting -> stringResource(R.string.ai_chat_status_connecting)
        AiChatStreamPhase.Thinking -> stringResource(R.string.ai_chat_status_thinking)
        is AiChatStreamPhase.Searching -> {
            val querySummary =
                phase.queries
                    .filter { it.isNotBlank() }
                    .take(2)
                    .joinToString("、")
                    .take(36)
            if (querySummary.isNotBlank()) {
                stringResource(R.string.ai_chat_status_searching_query, querySummary)
            } else {
                stringResource(R.string.ai_chat_status_searching)
            }
        }
        is AiChatStreamPhase.ReadingPage -> stringResource(R.string.ai_chat_status_reading_page)
        AiChatStreamPhase.Generating ->
            if (partialText.isNotBlank()) {
                ""
            } else {
                stringResource(R.string.ai_chat_status_generating)
            }
    }

@Composable
internal fun AiChatNoticeBanner(
    notice: AiChatNoticeType,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val text =
        stringResource(
            when (notice) {
                AiChatNoticeType.OfflineFallback -> R.string.ai_chat_offline_fallback_notice
                AiChatNoticeType.Stopped -> R.string.ai_chat_stopped_notice
            }
        )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                modifier = Modifier.weight(1f),
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (canRetry) {
                TextButton(
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    onClick = onRetry,
                ) {
                    Text(text = stringResource(R.string.ai_chat_retry))
                }
            }
            IconButton(
                modifier = Modifier.size(24.dp),
                onClick = onDismiss,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Clear,
                    contentDescription = stringResource(R.string.close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
internal fun AiChatClearConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.ai_chat_clear_confirm_title)) },
        text = { Text(text = stringResource(R.string.ai_chat_clear_confirm_message)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = stringResource(R.string.ai_chat_clear_confirm_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
fun AiChatSheet(
    messages: List<AiChatMessage>,
    includeFullContent: Boolean,
    webSearchEnabled: Boolean,
    thinkingEnabled: Boolean,
    supportsThinkingToggle: Boolean,
    modelName: String,
    selectedSnippet: String?,
    isSending: Boolean,
    streamingPhase: AiChatStreamPhase?,
    streamingText: String,
    error: String?,
    notice: AiChatNoticeType?,
    onIncludeFullContentChange: (Boolean) -> Unit,
    onWebSearchEnabledChange: (Boolean) -> Unit,
    onThinkingEnabledChange: (Boolean) -> Unit,
    onQuickAction: (AiChatQuickAction) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onRetryLastMessage: () -> Unit,
    onDismissNotice: () -> Unit,
    onClearHistory: () -> Unit,
    onClearSelectedSnippet: () -> Unit,
    onClose: () -> Unit,
) {
    val draftState = rememberTextFieldState()
    val hasSelection = !selectedSnippet.isNullOrBlank()
    val canRetry = !isSending && messages.lastOrNull()?.role == AI_CHAT_ROLE_USER
    val streamingStatusText = formatAiChatStreamStatus(streamingPhase, streamingText)
    var isExpandedHeight by rememberSaveable { mutableStateOf(false) }
    var confirmClearVisible by rememberSaveable { mutableStateOf(false) }

    if (confirmClearVisible) {
        AiChatClearConfirmDialog(
            onConfirm = {
                confirmClearVisible = false
                onClearHistory()
            },
            onDismiss = { confirmClearVisible = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(if (isExpandedHeight) 0.95f else 0.84f)
            .consumeBottomSheetUpwardOverscroll()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ai_chat),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (modelName.isNotBlank()) {
                    Text(
                        text = modelName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { isExpandedHeight = !isExpandedHeight }) {
                    Icon(
                        imageVector =
                            if (isExpandedHeight) {
                                Icons.Rounded.FullscreenExit
                            } else {
                                Icons.Rounded.Fullscreen
                            },
                        contentDescription =
                            stringResource(
                                if (isExpandedHeight) R.string.ai_chat_collapse else R.string.ai_chat_expand
                            ),
                    )
                }
                IconButton(
                    enabled = messages.isNotEmpty() && !isSending,
                    onClick = { confirmClearVisible = true },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.ai_chat_new_conversation),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }
        }

        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    modifier = Modifier.height(28.dp),
                    selected = includeFullContent,
                    onClick = { onIncludeFullContentChange(!includeFullContent) },
                    label = {
                        Text(
                            text = stringResource(
                                if (includeFullContent) {
                                    R.string.ai_chat_full_context_on
                                } else {
                                    R.string.ai_chat_full_context_off
                                }
                            )
                        )
                    },
                )
                FilterChip(
                    modifier = Modifier.height(28.dp),
                    selected = webSearchEnabled,
                    onClick = { onWebSearchEnabledChange(!webSearchEnabled) },
                    label = {
                        Text(
                            text = stringResource(
                                if (webSearchEnabled) {
                                    R.string.ai_chat_web_search_on
                                } else {
                                    R.string.ai_chat_web_search_off
                                }
                            )
                        )
                    },
                )
                if (supportsThinkingToggle) {
                    FilterChip(
                        modifier = Modifier.height(28.dp),
                        selected = thinkingEnabled,
                        onClick = { onThinkingEnabledChange(!thinkingEnabled) },
                        label = {
                            Text(
                                text = stringResource(
                                    if (thinkingEnabled) {
                                        R.string.ai_chat_thinking_on
                                    } else {
                                        R.string.ai_chat_thinking_off
                                    }
                                )
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (messages.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    QuickActionChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.ai_chat_quick_explain_article),
                        enabled = !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.ExplainArticle) },
                    )
                    QuickActionChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.ai_chat_quick_explain_selection),
                        enabled = hasSelection && !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.ExplainSelection) },
                    )
                }
                Spacer(modifier = Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    QuickActionChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.ai_chat_quick_background),
                        enabled = !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.GiveBackground) },
                    )
                    QuickActionChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.ai_chat_quick_introduce),
                        enabled = !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.Introduce) },
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    QuickActionChip(
                        label = stringResource(R.string.ai_chat_quick_explain_article),
                        enabled = !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.ExplainArticle) },
                    )
                    QuickActionChip(
                        label = stringResource(R.string.ai_chat_quick_explain_selection),
                        enabled = hasSelection && !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.ExplainSelection) },
                    )
                    QuickActionChip(
                        label = stringResource(R.string.ai_chat_quick_background),
                        enabled = !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.GiveBackground) },
                    )
                    QuickActionChip(
                        label = stringResource(R.string.ai_chat_quick_introduce),
                        enabled = !isSending,
                        onClick = { onQuickAction(AiChatQuickAction.Introduce) },
                    )
                }
            }
        }

        if (hasSelection) {
            Spacer(modifier = Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, end = 6.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.ai_chat_selected_chars, selectedSnippet!!.length),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = selectedSnippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        modifier = Modifier.size(22.dp),
                        onClick = onClearSelectedSnippet,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Clear,
                            contentDescription = stringResource(R.string.clear),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        if (!error.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    modifier = Modifier.weight(1f),
                    text = stringResource(R.string.ai_chat_error, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (canRetry) {
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        onClick = onRetryLastMessage,
                    ) {
                        Text(text = stringResource(R.string.ai_chat_retry))
                    }
                }
            }
        } else if (notice != null) {
            Spacer(modifier = Modifier.height(6.dp))
            AiChatNoticeBanner(
                notice = notice,
                canRetry = canRetry,
                onRetry = onRetryLastMessage,
                onDismiss = onDismissNotice,
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            if (messages.isEmpty() && !isSending) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.ai_chat_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                AiChatConversationContent(
                    modifier = Modifier.fillMaxSize(),
                    messages = messages,
                    isSending = isSending,
                    streamingStatusText = streamingStatusText,
                    streamingPartialText = streamingText,
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                state = draftState,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                placeholder = {
                    Text(text = stringResource(R.string.ai_chat_input_hint))
                },
                contentPadding = TextFieldDefaults.contentPaddingWithoutLabel(
                    top = 8.dp,
                    bottom = 8.dp,
                ),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
            )
            Spacer(modifier = Modifier.width(6.dp))
            if (isSending) {
                IconButton(onClick = onStopGeneration) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = stringResource(R.string.ai_chat_stop),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                IconButton(
                    enabled = draftState.text.isNotBlank(),
                    onClick = {
                        val question = draftState.text.toString().trim()
                        draftState.clearText()
                        onSendMessage(question)
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Send,
                        contentDescription = stringResource(R.string.send),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
private fun QuickActionChip(
    modifier: Modifier = Modifier,
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    AssistChip(
        modifier = modifier.height(28.dp),
        enabled = enabled,
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors = AssistChipDefaults.assistChipColors(),
    )
}
