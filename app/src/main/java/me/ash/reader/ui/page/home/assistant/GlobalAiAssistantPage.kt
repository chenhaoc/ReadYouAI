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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.home.reading.AiChatConversationContent
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_VALUE_SCORE_CRITERIA
import me.ash.reader.ui.page.home.reading.ObsidianLaunchResult
import me.ash.reader.ui.page.home.reading.launchObsidianExport
import me.ash.reader.ui.page.home.reading.resolveAiValueScoreCriteria
import me.ash.reader.ui.theme.palette.onLight

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GlobalAiAssistantPage(
    onBack: () -> Unit,
    onOpenArticle: (String) -> Unit,
    onOpenAiSettings: () -> Unit = {},
    viewModel: GlobalAiAssistantViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState = viewModel.uiState.collectAsStateValue()
    val keyboardController = LocalSoftwareKeyboardController.current
    val aiValueScoreCriteria = LocalAiValueScoreCriteria.current

    var historySheetVisible by remember { mutableStateOf(false) }
    var settingsSheetVisible by remember { mutableStateOf(false) }
    var groupDialogVisible by remember { mutableStateOf(false) }
    var sourcesSheetVisible by remember { mutableStateOf(false) }
    var ttsModeDialogVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshModelInfo()
    }

    val currentScopeLabel = assistantScopeLabel(uiState.scope)
    val latestAssistant = uiState.latestAssistantMessage
    val latestRetrievalMeta = latestAssistant?.retrievalMeta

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
            AiChatStreamPhase.Generating ->
                when {
                    uiState.deepReadNoticeCount > 0 ->
                        stringResource(
                            R.string.global_ai_phase_generating_deep_read,
                            uiState.deepReadNoticeCount,
                        )
                    uiState.autoExpandedNotice ->
                        stringResource(
                            R.string.global_ai_phase_generating_expanded,
                            uiState.retrievedArticleCount,
                        )
                    else -> stringResource(R.string.global_ai_phase_generating)
                }
            else ->
                if (uiState.retrievedArticleCount > 0) {
                    stringResource(R.string.global_ai_phase_retrieved, uiState.retrievedArticleCount)
                } else {
                    stringResource(R.string.global_ai_phase_retrieving)
                }
        }

    val subtitleText =
        remember(uiState.activeModelName, uiState.maxContextArticles) {
            val countPart =
                context.getString(R.string.global_ai_max_articles_option, uiState.maxContextArticles)
            if (uiState.activeModelName.isNotBlank()) {
                "${uiState.activeModelName} · $countPart"
            } else {
                countPart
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
                    Column(
                        modifier = Modifier.clickable { settingsSheetVisible = true }
                    ) {
                        Text(
                            text = stringResource(R.string.global_ai_assistant_title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    FeedbackIconButton(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = stringResource(R.string.global_ai_preferences),
                        tint = MaterialTheme.colorScheme.onSurface,
                    ) {
                        settingsSheetVisible = true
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
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
        ) {
            // Scope + Group filter chips
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlobalAiScope.entries.forEach { scopeOption ->
                    FilterChip(
                        selected = uiState.scope == scopeOption,
                        onClick = { viewModel.setScope(scopeOption) },
                        label = { Text(assistantScopeLabel(scopeOption)) },
                    )
                }
                if (uiState.groups.isNotEmpty()) {
                    FilterChip(
                        selected = uiState.selectedGroupId != null,
                        onClick = { groupDialogVisible = true },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = {
                            Text(
                                text =
                                    uiState.selectedGroupName
                                        ?: stringResource(R.string.global_ai_group_all),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }

            // Retrieval provenance summary bar
            if (latestRetrievalMeta != null && uiState.messages.isNotEmpty()) {
                RetrievalSummaryBar(
                    meta = latestRetrievalMeta,
                    onClick = { sourcesSheetVisible = true },
                )
            }

            if (uiState.messages.isEmpty() && !uiState.isSending) {
                EmptyAssistantWelcome(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    customPrompts = uiState.customQuickPrompts,
                    onQuickQuestion = { prompt, suggestedScope ->
                        if (suggestedScope != null) {
                            viewModel.setScope(suggestedScope)
                        }
                        val effectiveLabel =
                            suggestedScope?.let { s -> scopeLabelWithContext(context, s) }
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
                    sessionKey = uiState.activeSession?.id,
                    copyTextTransform = ::stripGlobalAiInternalLinksForCopy,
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

            if (uiState.fellBackToOfflineNotice) {
                Text(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    text = stringResource(R.string.ai_chat_offline_fallback_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (uiState.isNotConfiguredError) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        modifier = Modifier.weight(1f),
                        text = stringResource(R.string.global_ai_not_configured),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = onOpenAiSettings) {
                        Text(stringResource(R.string.global_ai_open_settings))
                    }
                }
            } else if (!uiState.error.isNullOrBlank()) {
                Text(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    text = uiState.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // Compact post-answer action bar (hidden when keyboard is open to preserve chat viewport)
            val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val hasUserMessage = uiState.messages.any { it.isUser }
            if (!uiState.isSending && !isImeVisible && hasUserMessage && uiState.activeSession != null) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (latestAssistant != null && latestAssistant.citedArticles.isNotEmpty()) {
                        AssistChip(
                            onClick = { ttsModeDialogVisible = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.global_ai_action_add_tts,
                                        latestAssistant.citedArticles.size,
                                    )
                                )
                            },
                        )
                    }
                    AssistChip(
                        onClick = {
                            keyboardController?.hide()
                            viewModel.regenerateLastReply(scopeLabel = currentScopeLabel)
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(R.string.global_ai_action_retry)) },
                    )
                    if (!uiState.webSearchEnabled) {
                        AssistChip(
                            onClick = {
                                keyboardController?.hide()
                                viewModel.regenerateLastReply(
                                    scopeLabel = currentScopeLabel,
                                    forceWebSearch = true,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.global_ai_action_retry_web)) },
                        )
                    }
                    if (latestAssistant != null) {
                        AssistChip(
                            onClick = {
                                val session = uiState.activeSession
                                val scopeDesc =
                                    uiState.selectedGroupName?.let { "$currentScopeLabel · $it" }
                                        ?: currentScopeLabel
                                val md = buildGlobalAiConversationExportMarkdown(session, scopeDesc)
                                val launchResult =
                                    launchObsidianExport(
                                    context = context,
                                    noteName = session.title.ifBlank { "ReadYouAI-Chat" },
                                    markdown = md,
                                )
                            when (launchResult) {
                                ObsidianLaunchResult.OpenedDirectly -> Unit
                                ObsidianLaunchResult.OpenedWithClipboard ->
                                    context.showToast(
                                        context.getString(R.string.export_obsidian_clipboard_opened)
                                    )
                                ObsidianLaunchResult.NotInstalledCopied ->
                                    context.showToast(
                                        context.getString(R.string.export_obsidian_not_installed)
                                    )
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.FileUpload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(stringResource(R.string.global_ai_action_export_obsidian)) },
                        )
                    }
                }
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

    // Reorganized Settings ModalBottomSheet
    if (settingsSheetVisible) {
        GlobalAiAssistantSettingsSheet(
            maxContextArticles = uiState.maxContextArticles,
            autoExpandScope = uiState.autoExpandScope,
            autoDeepReadFollowUp = uiState.autoDeepReadFollowUp,
            customQuickPrompts = uiState.customQuickPrompts,
            initialCriteria = resolveAiValueScoreCriteria(aiValueScoreCriteria.value),
            onSelectMaxArticles = viewModel::setMaxContextArticles,
            onToggleAutoExpandScope = viewModel::toggleAutoExpandScope,
            onToggleAutoDeepReadFollowUp = viewModel::toggleAutoDeepReadFollowUp,
            onAddQuickPrompt = viewModel::addCustomQuickPrompt,
            onRemoveQuickPrompt = viewModel::removeCustomQuickPrompt,
            onResetQuickPrompts = viewModel::resetCustomQuickPrompts,
            onSaveCriteria = { raw ->
                val trimmed = raw.trim()
                val normalized =
                    if (trimmed.isEmpty() || trimmed == DEFAULT_AI_VALUE_SCORE_CRITERIA.trim()) {
                        ""
                    } else {
                        trimmed
                    }
                aiValueScoreCriteria.copy(value = normalized).put(context, scope)
            },
            onDismiss = { settingsSheetVisible = false },
        )
    }

    // Group selector dialog
    RadioDialog(
        visible = groupDialogVisible,
        title = stringResource(R.string.global_ai_group_dialog_title),
        options =
            buildList {
                add(
                    RadioDialogOption(
                        text = stringResource(R.string.global_ai_group_all),
                        selected = uiState.selectedGroupId == null,
                    ) {
                        viewModel.selectGroup(null)
                    }
                )
                uiState.groups.forEach { group ->
                    add(
                        RadioDialogOption(
                            text = group.name,
                            selected = uiState.selectedGroupId == group.id,
                        ) {
                            viewModel.selectGroup(group.id)
                        }
                    )
                }
            },
        onDismissRequest = { groupDialogVisible = false },
    )

    // TTS Enqueue Mode chooser (Summary vs Full text)
    val citedForTts = latestAssistant?.citedArticles.orEmpty()
    RadioDialog(
        visible = ttsModeDialogVisible && citedForTts.isNotEmpty(),
        title = stringResource(R.string.global_ai_tts_mode_title),
        description = stringResource(R.string.global_ai_tts_mode_desc, citedForTts.size),
        options =
            listOf(
                RadioDialogOption(
                    text = stringResource(R.string.global_ai_tts_mode_summary),
                    selected = false,
                ) {
                    viewModel.enqueueCitedArticlesToTts(citedForTts, GlobalAiTtsEnqueueMode.SUMMARY) {
                        count ->
                        context.showToast(
                            context.getString(R.string.global_ai_tts_added_summary_toast, count)
                        )
                    }
                },
                RadioDialogOption(
                    text = stringResource(R.string.global_ai_tts_mode_full),
                    selected = false,
                ) {
                    viewModel.enqueueCitedArticlesToTts(citedForTts, GlobalAiTtsEnqueueMode.FULL_TEXT) {
                        count ->
                        context.showToast(
                            context.getString(R.string.global_ai_tts_added_full_toast, count)
                        )
                    }
                },
            ),
        onDismissRequest = { ttsModeDialogVisible = false },
    )

    // Retrieved candidate sources inspection sheet
    if (sourcesSheetVisible && latestRetrievalMeta != null) {
        ModalBottomSheet(
            onDismissRequest = { sourcesSheetVisible = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                    text =
                        stringResource(
                            R.string.global_ai_sources_sheet_title,
                            latestRetrievalMeta.retrievedCount,
                        ),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (latestRetrievalMeta.candidates.isEmpty()) {
                    Text(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        text = stringResource(R.string.global_search_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        items(latestRetrievalMeta.candidates, key = { it.articleId }) { item ->
                            Row(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            sourcesSheetVisible = false
                                            onOpenArticle(item.articleId)
                                        }
                                        .padding(horizontal = 24.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${item.index}. ${item.title}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val scoreSuffix = item.valueScore?.let { " · ${it}分" }.orEmpty()
                                    Text(
                                        text = "${item.feedName}$scoreSuffix",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Chat history sheet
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
                                                assistantScopeLabel(session.scope),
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

@Composable
private fun RetrievalSummaryBar(
    meta: GlobalAiRetrievalMeta,
    onClick: () -> Unit,
) {
    val summaryText =
        buildString {
            if (meta.autoExpanded) {
                append(stringResource(R.string.global_ai_retrieval_expanded_prefix))
                append(" · ")
            }
            append(stringResource(R.string.global_ai_retrieval_count_label, meta.retrievedCount))
            if (meta.dateRangeLabel.isNotBlank()) {
                append("（${meta.dateRangeLabel}）")
            }
            if (meta.deepReadCount > 0) {
                append(" · ")
                append(stringResource(R.string.global_ai_retrieval_deep_read_label, meta.deepReadCount))
            }
        }
    Surface(
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp)
                .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color =
            if (meta.autoExpanded) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                modifier = Modifier.weight(1f),
                text = summaryText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyAssistantWelcome(
    modifier: Modifier = Modifier,
    customPrompts: List<GlobalAiQuickPrompt>,
    onQuickQuestion: (String, GlobalAiScope?) -> Unit,
) {
    val defaultPrompts =
        listOf(
            GlobalAiQuickPrompt(
                id = "default-1",
                prompt = stringResource(R.string.global_ai_quick_today_best),
                scope = GlobalAiScope.TODAY,
            ),
            GlobalAiQuickPrompt(
                id = "default-2",
                prompt = stringResource(R.string.global_ai_quick_unread_deep),
                scope = GlobalAiScope.UNREAD,
            ),
            GlobalAiQuickPrompt(
                id = "default-3",
                prompt = stringResource(R.string.global_ai_quick_week_trends),
                scope = GlobalAiScope.LAST_7_DAYS,
            ),
            GlobalAiQuickPrompt(
                id = "default-4",
                prompt = stringResource(R.string.global_ai_quick_starred_summary),
                scope = GlobalAiScope.STARRED,
            ),
        )
    val effectivePrompts = if (customPrompts.isNotEmpty()) customPrompts else defaultPrompts

    Column(
        modifier =
            modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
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
            effectivePrompts.forEach { item ->
                AssistChip(
                    onClick = { onQuickQuestion(item.prompt, item.scope) },
                    label = { Text(item.prompt) },
                )
            }
        }
    }
}

@Composable
internal fun assistantScopeLabel(scope: GlobalAiScope): String =
    when (scope) {
        GlobalAiScope.TODAY -> stringResource(R.string.global_ai_scope_today)
        GlobalAiScope.LAST_7_DAYS -> stringResource(R.string.global_ai_scope_7d)
        GlobalAiScope.UNREAD -> stringResource(R.string.unread)
        GlobalAiScope.STARRED -> stringResource(R.string.starred)
        GlobalAiScope.HIGH_VALUE -> stringResource(R.string.global_ai_scope_high_value)
    }

private fun scopeLabelWithContext(context: android.content.Context, scope: GlobalAiScope): String =
    when (scope) {
        GlobalAiScope.TODAY -> context.getString(R.string.global_ai_scope_today)
        GlobalAiScope.LAST_7_DAYS -> context.getString(R.string.global_ai_scope_7d)
        GlobalAiScope.UNREAD -> context.getString(R.string.unread)
        GlobalAiScope.STARRED -> context.getString(R.string.starred)
        GlobalAiScope.HIGH_VALUE -> context.getString(R.string.global_ai_scope_high_value)
    }
