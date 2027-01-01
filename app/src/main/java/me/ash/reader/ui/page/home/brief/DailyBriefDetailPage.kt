package me.ash.reader.ui.page.home.brief

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.QuestionAnswer
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.domain.model.ai.DailyBriefTopic
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.repository.buildDailyBriefMarkdown
import me.ash.reader.domain.repository.convertDailyBriefRecordForDisplay
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.infrastructure.preference.LocalOpenLink
import me.ash.reader.infrastructure.preference.LocalOpenLinkSpecificBrowser
import me.ash.reader.infrastructure.preference.LocalReadingTextFontSize
import me.ash.reader.infrastructure.preference.LocalReadingTextLineHeight
import me.ash.reader.infrastructure.preference.LocalReadingTraditionalChineseConversion
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.formatAsString
import me.ash.reader.ui.ext.openURL
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.home.reading.ObsidianLaunchResult
import me.ash.reader.ui.page.home.reading.copyMarkdownToClipboard
import me.ash.reader.ui.page.home.reading.launchObsidianExport
import me.ash.reader.ui.page.home.reading.shareMarkdownFile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyBriefDetailPage(
    initialDateMillis: Long,
    scope: DailyBriefScope,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenArticle: (String) -> Unit,
    onDateSelected: ((Long) -> Unit)? = null,
    onScopeSelected: ((DailyBriefScope) -> Unit)? = null,
    viewModel: DailyBriefPageViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val uiState = viewModel.detailUiState.collectAsStateValue()
    val chatUiState = viewModel.chatUiState.collectAsStateValue()
    val openLink = LocalOpenLink.current
    val openLinkSpecificBrowser = LocalOpenLinkSpecificBrowser.current

    val readingFontSize = LocalReadingTextFontSize.current
    val readingLineHeight = LocalReadingTextLineHeight.current.coerceAtLeast(1.5f)
    val conversionMode = LocalReadingTraditionalChineseConversion.current
    val bodyFontSize = readingFontSize.sp
    val bodyLineHeight = (readingFontSize * readingLineHeight).sp
    val topicTitleFontSize = (readingFontSize + 3).sp
    val topicTitleLineHeight = ((readingFontSize + 3) * 1.35f).sp

    var pendingSaveFileName by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveMarkdown by rememberSaveable { mutableStateOf<String?>(null) }
    val saveMarkdownLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) {
            uri ->
            val markdownPayload = pendingSaveMarkdown
            pendingSaveFileName = null
            pendingSaveMarkdown = null
            if (uri == null || markdownPayload == null) return@rememberLauncherForActivityResult
            coroutineScope.launch(Dispatchers.IO) {
                val result =
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(markdownPayload.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }
                withContext(Dispatchers.Main) {
                    result
                        .onSuccess {
                            context.showToast(
                                context.getString(R.string.export_markdown_save_success)
                            )
                        }
                        .onFailure {
                            context.showToast(
                                it.message
                                    ?: context.getString(R.string.export_markdown_save_failed)
                            )
                        }
                }
            }
        }

    LaunchedEffect(initialDateMillis, scope) {
        viewModel.initDetail(
            dateMillis = initialDateMillis,
            scope = scope,
            dateLabelFormatter = { it.formatAsString(context) },
        )
    }

    val rawRecord = uiState.record
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(rawRecord?.cacheKey) {
        val current = rawRecord ?: return@LaunchedEffect
        if (!current.isRead) {
            viewModel.setBriefReadState(current.cacheKey, isRead = true)
        }
    }
    DisposableEffect(lifecycleOwner, rawRecord?.cacheKey) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshUnreadSourceIds()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val displayRecord by
        produceState(initialValue = rawRecord, rawRecord, conversionMode) {
            value =
                if (
                    rawRecord == null ||
                        conversionMode == TraditionalChineseConversionPreference.Off
                ) {
                    rawRecord
                } else {
                    withContext(Dispatchers.Default) {
                        convertDailyBriefRecordForDisplay(rawRecord, conversionMode)
                    }
                }
        }
    val record = displayRecord
    val topBarTitle =
        uiState.date?.formatBriefDisplayDate(context)
            ?: uiState.dateLabel.ifBlank { stringResource(R.string.daily_brief_entry_title) }
    var isExportMenuExpanded by remember { mutableStateOf(false) }
    var markAllRemainingDialogVisible by remember { mutableStateOf(false) }
    val briefChatSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val supportsNextUnreadBatch = scope.filterIndex != Filter.Starred.index
    val globalUnreadLabel =
        stringResource(R.string.daily_brief_global_scope, stringResource(R.string.unread))
    val unreadWord = stringResource(R.string.unread)
    val allWord = stringResource(R.string.all)
    val nextUnreadScope =
        remember(scope, globalUnreadLabel, unreadWord, allWord) {
            scope.toUnreadFollowUpScope(
                globalUnreadLabel = globalUnreadLabel,
                unreadLabel = unreadWord,
                allLabel = allWord,
            )
        }
    val allReferencedSourceIdsForDialog =
        remember(record?.topics, record?.sourceArticles) {
            record?.topics
                ?.flatMap { it.articleIds }
                ?.ifEmpty { record.sourceArticles.map { it.articleId } }
                ?.distinct()
                .orEmpty()
        }
    val dialogUnreadProgress =
        remember(allReferencedSourceIdsForDialog, uiState.unreadSourceIds, uiState.scopeUnreadIds) {
            computeDailyBriefUnreadProgress(
                referencedSourceIds = allReferencedSourceIdsForDialog,
                unreadSourceIds = uiState.unreadSourceIds,
                scopeUnreadIds = uiState.scopeUnreadIds,
            )
        }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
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
                        text = topBarTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (record != null && !uiState.isLoading) {
                        val isUnread = !record.isRead
                        FeedbackIconButton(
                            imageVector =
                                if (isUnread) {
                                    Icons.Filled.FiberManualRecord
                                } else {
                                    Icons.Outlined.FiberManualRecord
                                },
                            contentDescription =
                                stringResource(
                                    if (isUnread) {
                                        R.string.daily_brief_mark_read
                                    } else {
                                        R.string.daily_brief_mark_unread
                                    }
                                ),
                            tint =
                                if (isUnread) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                        ) {
                            viewModel.setBriefReadState(
                                cacheKey = record.cacheKey,
                                isRead = isUnread,
                            )
                        }
                        FeedbackIconButton(
                            imageVector = Icons.Outlined.QuestionAnswer,
                            contentDescription = stringResource(R.string.daily_brief_chat_action),
                            tint = MaterialTheme.colorScheme.onSurface,
                        ) {
                            viewModel.openBriefChat(record = record, focus = null)
                        }
                        FeedbackIconButton(
                            imageVector = Icons.Outlined.Headphones,
                            contentDescription = stringResource(R.string.daily_brief_listen),
                            tint = MaterialTheme.colorScheme.onSurface,
                        ) {
                            viewModel.playWithTts(record = record, dateLabel = uiState.dateLabel)
                            onOpenQueue()
                        }
                    }
                    if (record == null && !uiState.isLoading) {
                        FeedbackIconButton(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.daily_brief_regenerate),
                            tint = MaterialTheme.colorScheme.onSurface,
                        ) {
                            viewModel.regenerate(scope)
                        }
                    }
                    if (record != null && !uiState.isLoading) {
                        Box {
                            FeedbackIconButton(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.daily_brief_more_actions),
                                tint = MaterialTheme.colorScheme.onSurface,
                            ) {
                                isExportMenuExpanded = true
                            }
                            DropdownMenu(
                                expanded = isExportMenuExpanded,
                                onDismissRequest = { isExportMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export_to_obsidian)) },
                                    leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) },
                                    onClick = {
                                        isExportMenuExpanded = false
                                        val md = buildDailyBriefMarkdown(record, uiState.dateLabel)
                                        when (
                                            launchObsidianExport(
                                                context = context,
                                                noteName = "${record.dayKey}-daily-brief",
                                                markdown = md,
                                            )
                                        ) {
                                            ObsidianLaunchResult.OpenedDirectly -> Unit
                                            ObsidianLaunchResult.OpenedWithClipboard ->
                                                context.showToast(
                                                    context.getString(
                                                        R.string.export_obsidian_clipboard_opened
                                                    )
                                                )
                                            ObsidianLaunchResult.NotInstalledCopied ->
                                                context.showToast(
                                                    context.getString(
                                                        R.string.export_obsidian_not_installed
                                                    )
                                                )
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export_markdown_save_file)) },
                                    leadingIcon = { Icon(Icons.Outlined.Save, null) },
                                    onClick = {
                                        isExportMenuExpanded = false
                                        val fileName = "${record.dayKey}-daily-brief.md"
                                        val md = buildDailyBriefMarkdown(record, uiState.dateLabel)
                                        pendingSaveFileName = fileName
                                        pendingSaveMarkdown = md
                                        saveMarkdownLauncher.launch(fileName)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export_markdown_share)) },
                                    leadingIcon = { Icon(Icons.Outlined.Share, null) },
                                    onClick = {
                                        isExportMenuExpanded = false
                                        val md = buildDailyBriefMarkdown(record, uiState.dateLabel)
                                        val fileName = "${record.dayKey}-daily-brief.md"
                                        val subject =
                                            context.getString(
                                                R.string.daily_brief_title,
                                                uiState.dateLabel,
                                            )
                                        coroutineScope.launch {
                                            shareMarkdownFile(
                                                context = context,
                                                fileName = fileName,
                                                subject = subject,
                                                markdown = md,
                                            )
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.copy)) },
                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                                    onClick = {
                                        isExportMenuExpanded = false
                                        val md = buildDailyBriefMarkdown(record, uiState.dateLabel)
                                        copyMarkdownToClipboard(
                                            context = context,
                                            label = "daily-brief-${record.dayKey}",
                                            markdown = md,
                                        )
                                        context.showToast(
                                            context.getString(R.string.export_markdown_copied)
                                        )
                                    },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.daily_brief_regenerate)) },
                                    leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                                    onClick = {
                                        isExportMenuExpanded = false
                                        viewModel.regenerate(scope)
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        when {
            uiState.isLoading -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text =
                            if (uiState.loadingArticleCount > 0) {
                                stringResource(
                                    R.string.daily_brief_generating_count,
                                    uiState.loadingArticleCount,
                                )
                            } else {
                                stringResource(R.string.daily_brief_generating)
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            uiState.error != null && record == null -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = uiState.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedButton(onClick = { viewModel.regenerate(scope) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.daily_brief_retry))
                    }
                }
            }
            record != null -> {
                val listState =
                    rememberSaveable(
                        uiState.dayKey,
                        record.generatedAtMillis,
                        saver = LazyListState.Saver,
                    ) {
                        LazyListState()
                    }
                val sourceById =
                    remember(record.sourceArticles) {
                        record.sourceArticles.associateBy { it.articleId }
                    }
                val allReferencedSourceIds = allReferencedSourceIdsForDialog
                val unreadProgress = dialogUnreadProgress
                val triggerNextUnreadBatch: (List<String>) -> Unit = { idsToMark ->
                    viewModel.markAndGenerateNextUnreadBatch(
                        referencedArticleIds = idsToMark,
                        targetScope = nextUnreadScope,
                        onFinishedWithoutRegenerate = { marked ->
                            context.showToast(
                                context.getString(
                                    R.string.daily_brief_marked_and_cleared_toast,
                                    marked,
                                )
                            )
                        },
                        onScopeChanged = { newScope ->
                            onScopeSelected?.invoke(newScope)
                        },
                    )
                }
                val generatedTimeStr =
                    remember(record.generatedAtMillis) {
                        SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(Date(record.generatedAtMillis))
                    }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    item(key = "meta") {
                        Text(
                            text =
                                stringResource(
                                    R.string.daily_brief_meta,
                                    record.displayScopeLabel(),
                                    record.analyzedArticleCount,
                                    record.totalArticleCount,
                                    generatedTimeStr,
                                ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (uiState.error != null) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                modifier =
                                    Modifier.fillMaxWidth().clickable { viewModel.regenerate(scope) },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.daily_brief_regenerate_failed_banner,
                                                uiState.error,
                                            ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        }
                        if (uiState.sourceFilterChanged) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                modifier =
                                    Modifier.fillMaxWidth().clickable { viewModel.regenerate(scope) },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.daily_brief_source_changed_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                }
                            }
                        } else if (
                            supportsNextUnreadBatch &&
                                !uiState.isLoading &&
                                unreadProgress.remainingScopeUnreadCount > 0 &&
                                (unreadProgress.referencedUnreadCount == 0 ||
                                    unreadProgress.unreadAfterMarkingReferencedCount > 0)
                        ) {
                            val hasReferencedUnread = unreadProgress.referencedUnreadCount > 0
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                modifier =
                                    Modifier.fillMaxWidth().clickable(
                                        enabled = !uiState.isMarkingRead,
                                    ) {
                                        triggerNextUnreadBatch(
                                            if (hasReferencedUnread) {
                                                unreadProgress.referencedUnreadIds
                                            } else {
                                                emptyList()
                                            }
                                        )
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text =
                                            if (hasReferencedUnread) {
                                                stringResource(
                                                    R.string.daily_brief_top_remaining_unread_hint,
                                                    unreadProgress.remainingScopeUnreadCount,
                                                )
                                            } else {
                                                stringResource(
                                                    R.string.daily_brief_top_remaining_unread_only_hint,
                                                    unreadProgress.remainingScopeUnreadCount,
                                                )
                                            },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        } else if (uiState.newArticleDelta > 0) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Surface(
                                modifier =
                                    Modifier.fillMaxWidth().clickable { viewModel.regenerate(scope) },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.daily_brief_new_articles_hint,
                                                uiState.newArticleDelta,
                                            ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    if (record.headline.isNotBlank()) {
                        item(key = "overview") {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = stringResource(R.string.daily_brief_overview),
                                            style =
                                                MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Text(
                                        text = record.headline,
                                        style =
                                            MaterialTheme.typography.bodyLarge.copy(
                                                fontSize = bodyFontSize,
                                                lineHeight = bodyLineHeight,
                                                fontWeight = FontWeight.Medium,
                                            ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                        }
                    }

                    if (record.topics.isNotEmpty()) {
                        itemsIndexed(
                            items = record.topics,
                            key = { index, topic -> "topic-$index-${topic.title}" },
                        ) { index, topic ->
                            EditorialTopicSection(
                                index = index,
                                topic = topic,
                                bodyFontSize = bodyFontSize,
                                bodyLineHeight = bodyLineHeight,
                                titleFontSize = topicTitleFontSize,
                                titleLineHeight = topicTitleLineHeight,
                                sourceById = sourceById,
                                unreadSourceIds = uiState.unreadSourceIds,
                                onAskAi = {
                                    viewModel.openBriefChat(
                                        record = record,
                                        focus =
                                            DailyBriefChatFocus(
                                                topicIndex = index,
                                                topic = topic,
                                            ),
                                    )
                                },
                                onOpenSource = { source ->
                                    coroutineScope.launch {
                                        if (viewModel.articleExists(source.articleId)) {
                                            onOpenArticle(source.articleId)
                                        } else if (source.link.isNotBlank()) {
                                            context.showToast(
                                                context.getString(
                                                    R.string.daily_brief_article_missing_open_web
                                                )
                                            )
                                            context.openURL(
                                                source.link,
                                                openLink,
                                                openLinkSpecificBrowser,
                                            )
                                        } else {
                                            context.showToast(
                                                context.getString(R.string.no_articles_to_process)
                                            )
                                        }
                                    }
                                },
                            )
                            if (index != record.topics.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 22.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                )
                            }
                        }
                    } else if (!record.rawFallbackMarkdown.isNullOrBlank()) {
                        item(key = "fallback") {
                            Text(
                                text = record.rawFallbackMarkdown,
                                style =
                                    MaterialTheme.typography.bodyLarge.copy(
                                        fontSize = bodyFontSize,
                                        lineHeight = bodyLineHeight,
                                    ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }

                    if (
                        allReferencedSourceIds.isNotEmpty() ||
                            (supportsNextUnreadBatch && unreadProgress.remainingScopeUnreadCount > 0)
                    ) {
                        item(key = "mark_sources_read") {
                            Spacer(modifier = Modifier.height(20.dp))
                            if (supportsNextUnreadBatch) {
                                val refUnreadCount = unreadProgress.referencedUnreadCount
                                val scopeUnreadCount = unreadProgress.remainingScopeUnreadCount
                                val afterMarkCount = unreadProgress.unreadAfterMarkingReferencedCount
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text =
                                                when {
                                                    refUnreadCount > 0 && afterMarkCount > 0 ->
                                                        stringResource(
                                                            R.string.daily_brief_unread_progress_both,
                                                            refUnreadCount,
                                                            scopeUnreadCount,
                                                        )
                                                    refUnreadCount > 0 && afterMarkCount == 0 ->
                                                        stringResource(
                                                            R.string.daily_brief_unread_progress_last_batch,
                                                            refUnreadCount,
                                                        )
                                                    refUnreadCount == 0 && scopeUnreadCount > 0 ->
                                                        stringResource(
                                                            R.string.daily_brief_unread_progress_remaining_only,
                                                            scopeUnreadCount,
                                                        )
                                                    else ->
                                                        stringResource(
                                                            R.string.daily_brief_unread_progress_all_done
                                                        )
                                                },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        when {
                                            refUnreadCount > 0 && afterMarkCount > 0 -> {
                                                OutlinedButton(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = !uiState.isMarkingRead,
                                                    onClick = {
                                                        viewModel.markBriefSourceArticlesAsRead(
                                                            articleIds =
                                                                unreadProgress.referencedUnreadIds
                                                        ) { count, remaining ->
                                                            val msg =
                                                                if (remaining == 0) {
                                                                    context.getString(
                                                                        R.string.daily_brief_marked_and_cleared_toast,
                                                                        count,
                                                                    )
                                                                } else {
                                                                    context.getString(
                                                                        R.string.daily_brief_marked_sources_read_toast,
                                                                        count,
                                                                    )
                                                                }
                                                            context.showToast(msg)
                                                        }
                                                    },
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DoneAll,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_mark_sources_read_only,
                                                                refUnreadCount,
                                                            ),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                Button(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = !uiState.isMarkingRead,
                                                    onClick = {
                                                        triggerNextUnreadBatch(
                                                            unreadProgress.referencedUnreadIds
                                                        )
                                                    },
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Refresh,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_mark_and_next_batch,
                                                                afterMarkCount,
                                                            )
                                                    )
                                                }
                                                TextButton(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = !uiState.isMarkingRead,
                                                    onClick = {
                                                        markAllRemainingDialogVisible = true
                                                    },
                                                ) {
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_mark_all_remaining_read,
                                                                scopeUnreadCount,
                                                            ),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            refUnreadCount == 0 && scopeUnreadCount > 0 -> {
                                                Button(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = !uiState.isMarkingRead,
                                                    onClick = {
                                                        triggerNextUnreadBatch(emptyList())
                                                    },
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Refresh,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_generate_next_unread_batch,
                                                                scopeUnreadCount,
                                                            )
                                                    )
                                                }
                                                OutlinedButton(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = !uiState.isMarkingRead,
                                                    onClick = {
                                                        markAllRemainingDialogVisible = true
                                                    },
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DoneAll,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_mark_all_remaining_read,
                                                                scopeUnreadCount,
                                                            )
                                                    )
                                                }
                                            }
                                            refUnreadCount > 0 && afterMarkCount == 0 -> {
                                                FilledTonalButton(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = !uiState.isMarkingRead,
                                                    onClick = {
                                                        viewModel.markBriefSourceArticlesAsRead(
                                                            articleIds =
                                                                unreadProgress.referencedUnreadIds
                                                        ) { count, remaining ->
                                                            val msg =
                                                                if (remaining == 0) {
                                                                    context.getString(
                                                                        R.string.daily_brief_marked_and_cleared_toast,
                                                                        count,
                                                                    )
                                                                } else {
                                                                    context.getString(
                                                                        R.string.daily_brief_marked_sources_read_toast,
                                                                        count,
                                                                    )
                                                                }
                                                            context.showToast(msg)
                                                        }
                                                    },
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DoneAll,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_mark_sources_read_and_finish,
                                                                refUnreadCount,
                                                            )
                                                    )
                                                }
                                            }
                                            else -> {
                                                FilledTonalButton(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    enabled = false,
                                                    onClick = {},
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DoneAll,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                R.string.daily_brief_unread_progress_all_done
                                                            )
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                val unreadRefCount = unreadProgress.referencedUnreadCount
                                FilledTonalButton(
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = unreadRefCount > 0 && !uiState.isMarkingRead,
                                    onClick = {
                                        viewModel.markBriefSourceArticlesAsRead(
                                            articleIds = unreadProgress.referencedUnreadIds
                                        ) { count, _ ->
                                            context.showToast(
                                                context.getString(
                                                    R.string.daily_brief_marked_sources_read_toast,
                                                    count,
                                                )
                                            )
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DoneAll,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text =
                                            if (unreadRefCount > 0) {
                                                stringResource(
                                                    R.string.daily_brief_mark_sources_read,
                                                    unreadRefCount,
                                                )
                                            } else {
                                                stringResource(R.string.daily_brief_sources_all_read)
                                            }
                                    )
                                }
                            }
                        }
                    }

                    val olderDate = uiState.adjacentDates.older
                    val newerDate = uiState.adjacentDates.newer
                    if (olderDate != null || newerDate != null) {
                        item(key = "adjacent_nav") {
                            Spacer(modifier = Modifier.height(28.dp))
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (olderDate != null) {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            if (onDateSelected != null) {
                                                onDateSelected(olderDate.date.time)
                                            } else {
                                                viewModel.selectDate(
                                                    date = olderDate.date,
                                                    dateLabel = olderDate.date.formatAsString(context),
                                                    scope = scope,
                                                )
                                            }
                                        },
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = olderDate.date.formatBriefShortChipDate(),
                                            maxLines = 1,
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                                if (newerDate != null) {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            if (onDateSelected != null) {
                                                onDateSelected(newerDate.date.time)
                                            } else {
                                                viewModel.selectDate(
                                                    date = newerDate.date,
                                                    dateLabel = newerDate.date.formatAsString(context),
                                                    scope = scope,
                                                )
                                            }
                                        },
                                    ) {
                                        Text(
                                            text = newerDate.date.formatBriefShortChipDate(),
                                            maxLines = 1,
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(
                                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(32.dp))
                        Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                    }
                }
            }
            else -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.daily_brief_tts_detail_missing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedButton(onClick = { viewModel.regenerate(scope) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.daily_brief_generate_action))
                    }
                }
            }
        }
    }

    RYDialog(
        visible = markAllRemainingDialogVisible,
        onDismissRequest = { markAllRemainingDialogVisible = false },
        title = {
            Text(text = stringResource(R.string.daily_brief_mark_all_remaining_confirm_title))
        },
        text = {
            Text(
                text =
                    stringResource(
                        R.string.daily_brief_mark_all_remaining_confirm_message,
                        dialogUnreadProgress.remainingScopeUnreadCount,
                    )
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    markAllRemainingDialogVisible = false
                    viewModel.markAllRemainingUnreadAsRead(scope = nextUnreadScope) { count ->
                        context.showToast(
                            context.getString(
                                R.string.daily_brief_marked_all_remaining_toast,
                                count,
                            )
                        )
                    }
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { markAllRemainingDialogVisible = false }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )

    if (chatUiState.isOpen && record != null) {
        ModalBottomSheet(
            onDismissRequest = { viewModel.closeBriefChat() },
            sheetState = briefChatSheetState,
        ) {
            DailyBriefChatSheet(
                messages = chatUiState.messages,
                focus = chatUiState.focus,
                webSearchEnabled = chatUiState.webSearchEnabled,
                thinkingEnabled = chatUiState.thinkingEnabled,
                supportsThinkingToggle = chatUiState.supportsThinkingToggle,
                modelName = chatUiState.modelName,
                isSending = chatUiState.isSending,
                streamingPhase = chatUiState.streamingPhase,
                streamingText = chatUiState.streamingText,
                error = chatUiState.error,
                notice = chatUiState.notice,
                onWebSearchEnabledChange = { viewModel.updateBriefChatWebSearchEnabled(it) },
                onThinkingEnabledChange = { viewModel.updateBriefChatThinkingEnabled(it) },
                onQuickAction = { action ->
                    viewModel.sendBriefChatQuickAction(
                        action = action,
                        record = record,
                        dateLabel = uiState.dateLabel,
                    )
                },
                onSendMessage = { question ->
                    viewModel.sendBriefChatMessage(
                        question = question,
                        record = record,
                        dateLabel = uiState.dateLabel,
                    )
                },
                onStopGeneration = { viewModel.stopBriefChatGeneration() },
                onRetryLastMessage = {
                    viewModel.retryLastBriefChatMessage(
                        record = record,
                        dateLabel = uiState.dateLabel,
                    )
                },
                onDismissNotice = { viewModel.dismissBriefChatNotice() },
                onClearHistory = { viewModel.clearBriefChatHistory() },
                onClearFocus = { viewModel.clearBriefChatFocus() },
                onClose = { viewModel.closeBriefChat() },
            )
        }
    }
}

@Composable
private fun EditorialTopicSection(
    index: Int,
    topic: DailyBriefTopic,
    bodyFontSize: androidx.compose.ui.unit.TextUnit,
    bodyLineHeight: androidx.compose.ui.unit.TextUnit,
    titleFontSize: androidx.compose.ui.unit.TextUnit,
    titleLineHeight: androidx.compose.ui.unit.TextUnit,
    sourceById: Map<String, me.ash.reader.domain.model.ai.DailyBriefSourceArticle>,
    unreadSourceIds: Set<String>,
    onAskAi: () -> Unit,
    onOpenSource: (me.ash.reader.domain.model.ai.DailyBriefSourceArticle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val numberText = "%02d".format(index + 1)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = numberText,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
                if (!topic.category.isNullOrBlank()) {
                    Text(
                        text = "· ${topic.category}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                modifier =
                    Modifier.clickable(onClick = onAskAi)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.QuestionAnswer,
                    contentDescription = stringResource(R.string.daily_brief_topic_ask_ai),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.daily_brief_topic_ask_ai),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            text = topic.title,
            style =
                MaterialTheme.typography.titleLarge.copy(
                    fontSize = titleFontSize,
                    lineHeight = titleLineHeight,
                    fontWeight = FontWeight.SemiBold,
                ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (topic.summary.isNotBlank()) {
            Text(
                text = topic.summary,
                style =
                    MaterialTheme.typography.bodyLarge.copy(
                        fontSize = bodyFontSize,
                        lineHeight = bodyLineHeight,
                    ),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
            )
        }
        val refs = topic.articleIds.mapNotNull(sourceById::get)
        if (refs.isNotEmpty()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.daily_brief_sources_count, refs.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    refs.forEachIndexed { refIndex, src ->
                        val isUnread = src.articleId in unreadSourceIds
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable { onOpenSource(src) }
                                    .padding(horizontal = 14.dp, vertical = 11.dp)
                                    .alpha(if (isUnread) 1f else 0.5f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = src.feedName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = src.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (refIndex != refs.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                    }
                }
            }
        }
    }
}
