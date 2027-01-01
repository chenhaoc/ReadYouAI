package me.ash.reader.ui.page.home.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.util.Date
import me.ash.reader.R
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.repository.AiChatStreamPhase
import me.ash.reader.infrastructure.preference.LocalAiValueScoreCriteria
import me.ash.reader.ui.component.base.AiBadgeIcon
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.page.home.reading.AI_VALUE_SCORE_TEMPLATES
import me.ash.reader.ui.page.home.reading.AiChatConversationContent
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_VALUE_SCORE_CRITERIA
import me.ash.reader.ui.page.home.reading.resolveAiValueScoreCriteria
import me.ash.reader.ui.theme.palette.onLight

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GlobalAiAssistantPage(
    onBack: () -> Unit,
    onOpenArticle: (String) -> Unit,
    viewModel: GlobalAiAssistantViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState = viewModel.uiState.collectAsStateValue()
    val keyboardController = LocalSoftwareKeyboardController.current
    val aiValueScoreCriteria = LocalAiValueScoreCriteria.current
    var historySheetVisible by remember { mutableStateOf(false) }
    var preferencesDialogVisible by remember { mutableStateOf(false) }
    var criteriaDraft by remember {
        mutableStateOf(resolveAiValueScoreCriteria(aiValueScoreCriteria.value))
    }

    val currentScopeLabel = scopeLabel(uiState.scope)

    val renderedMessages =
        remember(uiState.messages) {
            uiState.messages.mapIndexed { idx, msg ->
                val content =
                    if (msg.isUser) {
                        msg.content
                    } else {
                        formatGlobalAiMessageMarkdown(
                            content = msg.content,
                            citedArticles = msg.citedArticles,
                        )
                    }
                AiChatMessage(
                    id = idx.toLong() + 1L,
                    articleId = uiState.activeSession?.id ?: "global",
                    role = if (msg.isUser) "user" else "assistant",
                    content = content,
                    contextType = "full",
                    createdAt = Date(msg.createdAtMillis),
                )
            }
        }

    val streamingStatusText =
        when (uiState.streamPhase) {
            AiChatStreamPhase.Thinking -> stringResource(R.string.global_ai_phase_thinking)
            is AiChatStreamPhase.Searching -> stringResource(R.string.global_ai_phase_searching)
            is AiChatStreamPhase.ReadingPage -> stringResource(R.string.global_ai_phase_reading)
            AiChatStreamPhase.Generating -> stringResource(R.string.global_ai_phase_generating)
            else ->
                if (uiState.retrievedArticleCount > 0) {
                    stringResource(R.string.global_ai_phase_retrieved, uiState.retrievedArticleCount)
                } else {
                    stringResource(R.string.global_ai_phase_retrieving)
                }
        }

    val containerColor =
        MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface

    Scaffold(
        containerColor = containerColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = containerColor),
                navigationIcon = {
                    FeedbackIconButton(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        tint = MaterialTheme.colorScheme.onSurface,
                        onClick = onBack,
                    )
                },
                title = {
                    Text(
                        text = stringResource(R.string.global_ai_assistant_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    FeedbackIconButton(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = stringResource(R.string.global_ai_preferences),
                        tint = MaterialTheme.colorScheme.onSurface,
                    ) {
                        criteriaDraft = resolveAiValueScoreCriteria(aiValueScoreCriteria.value)
                        preferencesDialogVisible = true
                    }
                    FeedbackIconButton(
                        imageVector = Icons.Outlined.AddComment,
                        contentDescription = stringResource(R.string.global_ai_new_session),
                        tint = MaterialTheme.colorScheme.onSurface,
                    ) {
                        viewModel.startNewSession()
                    }
                    FeedbackIconButton(
                        imageVector = Icons.Outlined.History,
                        contentDescription = stringResource(R.string.global_ai_history),
                        tint = MaterialTheme.colorScheme.onSurface,
                    ) {
                        historySheetVisible = true
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier.fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
                    .navigationBarsPadding()
        ) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlobalAiScope.entries.forEach { scope ->
                    FilterChip(
                        selected = uiState.scope == scope,
                        onClick = { viewModel.setScope(scope) },
                        label = { Text(scopeLabel(scope)) },
                    )
                }
            }

            if (uiState.messages.isEmpty() && !uiState.isSending) {
                EmptyAssistantWelcome(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    onQuickQuestion = { prompt, suggestedScope ->
                        if (suggestedScope != null) {
                            viewModel.setScope(suggestedScope)
                        }
                        val effectiveLabel =
                            suggestedScope?.let { scope -> scopeLabelNonComposable(scope) }
                                ?: currentScopeLabel
                        keyboardController?.hide()
                        viewModel.sendQuestion(
                            questionOverride = prompt,
                            scopeLabel = effectiveLabel,
                        )
                    },
                )
            } else {
                AiChatConversationContent(
                    messages = renderedMessages,
                    isSending = uiState.isSending,
                    streamingStatusText = streamingStatusText,
                    streamingPartialText = uiState.streamingPartialText,
                    useReadingFontSize = true,
                    onCustomLinkClick = { url ->
                        val articleId = decodeGlobalAiArticleLink(url)
                        if (articleId != null) {
                            keyboardController?.hide()
                            onOpenArticle(articleId)
                            true
                        } else {
                            false
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }

            if (!uiState.error.isNullOrBlank()) {
                Text(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    text = uiState.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = uiState.webSearchEnabled,
                        onClick = viewModel::toggleWebSearch,
                        label = { Text(stringResource(R.string.global_ai_web_search)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Public,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = uiState.thinkingEnabled,
                        onClick = viewModel::toggleThinking,
                        label = { Text(stringResource(R.string.global_ai_thinking)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Psychology,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = uiState.input,
                        onValueChange = viewModel::updateInput,
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(stringResource(R.string.global_ai_input_placeholder))
                        },
                        maxLines = 4,
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    if (uiState.isSending) {
                        FilledIconButton(onClick = viewModel::stopGenerating) {
                            Icon(
                                imageVector = Icons.Rounded.StopCircle,
                                contentDescription = stringResource(R.string.cancel),
                            )
                        }
                    } else {
                        FilledIconButton(
                            enabled = uiState.input.isNotBlank(),
                            onClick = {
                                keyboardController?.hide()
                                viewModel.sendQuestion(scopeLabel = currentScopeLabel)
                            },
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.global_ai_send),
                            )
                        }
                    }
                }
            }
        }
    }

    RYDialog(
        visible = preferencesDialogVisible,
        onDismissRequest = { preferencesDialogVisible = false },
        title = { Text(text = stringResource(R.string.global_ai_preferences)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.global_ai_max_articles_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    GLOBAL_AI_MAX_ARTICLES_OPTIONS.forEach { option ->
                        FilterChip(
                            selected = uiState.maxContextArticles == option,
                            onClick = { viewModel.setMaxContextArticles(option) },
                            label = {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.global_ai_max_articles_option,
                                            option,
                                        )
                                )
                            },
                        )
                    }
                }
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 2.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                Text(
                    text = stringResource(R.string.ai_value_score_criteria),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AI_VALUE_SCORE_TEMPLATES.forEach { template ->
                        val label =
                            when (template.id) {
                                "ai_engineering" ->
                                    stringResource(R.string.ai_value_score_template_ai_eng)
                                "tech_business" ->
                                    stringResource(R.string.ai_value_score_template_tech_biz)
                                else -> stringResource(R.string.ai_value_score_template_general)
                            }
                        AssistChip(
                            onClick = { criteriaDraft = template.criteria },
                            label = { Text(text = label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = criteriaDraft,
                    onValueChange = { criteriaDraft = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 260.dp),
                    placeholder = { Text(text = stringResource(R.string.ai_value_score_criteria_hint)) },
                    minLines = 5,
                    maxLines = 10,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.global_ai_preferences_note),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { criteriaDraft = DEFAULT_AI_VALUE_SCORE_CRITERIA }) {
                        Text(text = stringResource(R.string.ai_daily_brief_prompt_reset))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = criteriaDraft.trim()
                    val normalized =
                        if (trimmed.isEmpty() || trimmed == DEFAULT_AI_VALUE_SCORE_CRITERIA.trim()) {
                            ""
                        } else {
                            trimmed
                        }
                    aiValueScoreCriteria.copy(value = normalized).put(context, scope)
                    preferencesDialogVisible = false
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { preferencesDialogVisible = false }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )

    if (historySheetVisible) {
        ModalBottomSheet(
            onDismissRequest = { historySheetVisible = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    text = stringResource(R.string.global_ai_history),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (uiState.sessions.isEmpty()) {
                    Text(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        text = stringResource(R.string.global_ai_history_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        items(uiState.sessions, key = { it.id }) { session ->
                            val isSelected = session.id == uiState.activeSession?.id
                            Row(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            viewModel.selectSession(session.id)
                                            historySheetVisible = false
                                        }
                                        .padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = session.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight =
                                            if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color =
                                            if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.global_ai_session_meta,
                                                scopeLabel(session.scope),
                                                session.messages.size,
                                            ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { viewModel.deleteSession(session.id) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = stringResource(R.string.delete),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyAssistantWelcome(
    modifier: Modifier = Modifier,
    onQuickQuestion: (String, GlobalAiScope?) -> Unit,
) {
    val q1 = stringResource(R.string.global_ai_quick_today_best)
    val q2 = stringResource(R.string.global_ai_quick_unread_deep)
    val q3 = stringResource(R.string.global_ai_quick_week_trends)
    val q4 = stringResource(R.string.global_ai_quick_starred_summary)

    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Icon(
            imageVector = AiBadgeIcon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.global_ai_welcome_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.global_ai_welcome_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(20.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AssistChip(onClick = { onQuickQuestion(q1, GlobalAiScope.TODAY) }, label = { Text(q1) })
            AssistChip(onClick = { onQuickQuestion(q2, GlobalAiScope.UNREAD) }, label = { Text(q2) })
            AssistChip(onClick = { onQuickQuestion(q3, GlobalAiScope.LAST_7_DAYS) }, label = { Text(q3) })
            AssistChip(onClick = { onQuickQuestion(q4, GlobalAiScope.STARRED) }, label = { Text(q4) })
        }
    }
}

@Composable
private fun scopeLabel(scope: GlobalAiScope): String =
    when (scope) {
        GlobalAiScope.TODAY -> stringResource(R.string.global_ai_scope_today)
        GlobalAiScope.LAST_7_DAYS -> stringResource(R.string.global_ai_scope_7d)
        GlobalAiScope.UNREAD -> stringResource(R.string.unread)
        GlobalAiScope.STARRED -> stringResource(R.string.starred)
        GlobalAiScope.HIGH_VALUE -> stringResource(R.string.global_ai_scope_high_value)
    }

private fun scopeLabelNonComposable(scope: GlobalAiScope): String =
    when (scope) {
        GlobalAiScope.TODAY -> "今天"
        GlobalAiScope.LAST_7_DAYS -> "近 7 天"
        GlobalAiScope.UNREAD -> "未读"
        GlobalAiScope.STARRED -> "星标"
        GlobalAiScope.HIGH_VALUE -> "高价值"
    }
