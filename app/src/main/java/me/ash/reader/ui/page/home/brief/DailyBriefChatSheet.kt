package me.ash.reader.ui.page.home.brief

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
import me.ash.reader.ui.page.home.reading.AI_CHAT_ROLE_USER
import me.ash.reader.ui.page.home.reading.AiChatClearConfirmDialog
import me.ash.reader.ui.page.home.reading.AiChatConversationContent
import me.ash.reader.ui.page.home.reading.AiChatNoticeBanner
import me.ash.reader.ui.page.home.reading.AiChatNoticeType
import me.ash.reader.ui.page.home.reading.formatAiChatStreamStatus

@Composable
fun DailyBriefChatSheet(
    messages: List<AiChatMessage>,
    focus: DailyBriefChatFocus?,
    webSearchEnabled: Boolean,
    thinkingEnabled: Boolean,
    supportsThinkingToggle: Boolean,
    modelName: String,
    isSending: Boolean,
    streamingPhase: AiChatStreamPhase?,
    streamingText: String,
    error: String?,
    notice: AiChatNoticeType?,
    onWebSearchEnabledChange: (Boolean) -> Unit,
    onThinkingEnabledChange: (Boolean) -> Unit,
    onQuickAction: (DailyBriefChatQuickAction) -> Unit,
    onSendMessage: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onRetryLastMessage: () -> Unit,
    onDismissNotice: () -> Unit,
    onClearHistory: () -> Unit,
    onClearFocus: () -> Unit,
    onClose: () -> Unit,
) {
    val draftState = rememberTextFieldState()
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
        modifier =
            Modifier.fillMaxWidth()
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
                    text = stringResource(R.string.daily_brief_chat_title),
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

        if (focus != null) {
            val numberText = "%02d".format(focus.topicIndex + 1)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors =
                    CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(start = 12.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text =
                            stringResource(
                                R.string.daily_brief_chat_focus_label,
                                numberText,
                                focus.topic.title,
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        modifier = Modifier.size(22.dp),
                        onClick = onClearFocus,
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
            Spacer(modifier = Modifier.height(6.dp))
        }

        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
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
                    BriefChatQuickChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.daily_brief_chat_quick_deep_dive),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.DeepDive) },
                    )
                    BriefChatQuickChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.daily_brief_chat_quick_background),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.Background) },
                    )
                }
                Spacer(modifier = Modifier.height(7.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    BriefChatQuickChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.daily_brief_chat_quick_impact),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.Impact) },
                    )
                    BriefChatQuickChip(
                        modifier = Modifier.weight(1f),
                        label = stringResource(R.string.daily_brief_chat_quick_crosscheck),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.CrossCheck) },
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BriefChatQuickChip(
                        label = stringResource(R.string.daily_brief_chat_quick_deep_dive),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.DeepDive) },
                    )
                    BriefChatQuickChip(
                        label = stringResource(R.string.daily_brief_chat_quick_background),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.Background) },
                    )
                    BriefChatQuickChip(
                        label = stringResource(R.string.daily_brief_chat_quick_impact),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.Impact) },
                    )
                    BriefChatQuickChip(
                        label = stringResource(R.string.daily_brief_chat_quick_crosscheck),
                        enabled = !isSending,
                        onClick = { onQuickAction(DailyBriefChatQuickAction.CrossCheck) },
                    )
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

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (messages.isEmpty() && !isSending) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.daily_brief_chat_empty),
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
                contentPadding =
                    TextFieldDefaults.contentPaddingWithoutLabel(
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
private fun BriefChatQuickChip(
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
