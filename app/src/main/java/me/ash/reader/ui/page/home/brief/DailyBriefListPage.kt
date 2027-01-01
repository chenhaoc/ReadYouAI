package me.ash.reader.ui.page.home.brief

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.preference.LocalReadingTraditionalChineseConversion
import me.ash.reader.infrastructure.preference.LocalSettings
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import me.ash.reader.infrastructure.preference.dailyBriefSourceFilterForAccount
import me.ash.reader.infrastructure.preference.saveDailyBriefSourceFilter
import me.ash.reader.ui.component.ai.DailyBriefSourceFilterDialog
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.formatAsString
import me.ash.reader.ui.ext.showToast

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyBriefListPage(
    scope: DailyBriefScope,
    onBack: () -> Unit,
    onOpenDate: (Long, DailyBriefScope) -> Unit,
    onOpenQueue: () -> Unit,
    viewModel: DailyBriefPageViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState = viewModel.listUiState.collectAsStateValue()
    val accountSources = viewModel.accountSources.collectAsStateValue()
    val rawSourceFilter =
        LocalSettings.current.dailyBriefSourceFilterForAccount(accountSources.accountId)
    val isGlobalScope =
        scope.groupId == null && scope.feedId == null && scope.searchContent.isNullOrBlank()
    val scopedSourceFilter =
        remember(rawSourceFilter, accountSources) {
            if (!accountSources.isLoaded) {
                rawSourceFilter
            } else {
                val accountGroupIds =
                    accountSources.groupsWithFeeds.mapTo(hashSetOf()) { it.group.id }
                val accountFeedIds =
                    accountSources.groupsWithFeeds.flatMapTo(hashSetOf()) { gwf ->
                        gwf.feeds.map { it.id }
                    }
                rawSourceFilter.scopedToAccount(accountGroupIds, accountFeedIds)
            }
        }
    var sourceFilterDialogVisible by remember { mutableStateOf(false) }
    var pendingMarkRemainingItem by remember { mutableStateOf<DailyBriefListItem?>(null) }
    var selectedFilterIndex by rememberSaveable(scope.filterIndex) {
        mutableIntStateOf(scope.filterIndex)
    }
    val unreadLabel = stringResource(R.string.daily_brief_global_scope, stringResource(R.string.unread))
    val allLabel = stringResource(R.string.daily_brief_global_scope, stringResource(R.string.all))
    val starredLabel = stringResource(R.string.daily_brief_global_scope, stringResource(R.string.starred))
    val activeScope =
        remember(scope, isGlobalScope, selectedFilterIndex, unreadLabel, allLabel, starredLabel) {
            if (!isGlobalScope) {
                scope
            } else {
                val label =
                    when (selectedFilterIndex) {
                        Filter.Unread.index -> unreadLabel
                        Filter.Starred.index -> starredLabel
                        else -> allLabel
                    }
                scope.copy(
                    filterIndex = selectedFilterIndex,
                    scopeLabel = label,
                )
            }
        }

    LaunchedEffect(activeScope) {
        viewModel.loadList(activeScope)
    }

    LaunchedEffect(isGlobalScope) {
        if (isGlobalScope) {
            viewModel.loadAccountSources()
        }
    }

    DisposableEffect(lifecycleOwner, activeScope) {
        var hasPaused = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> hasPaused = true
                Lifecycle.Event.ON_RESUME -> {
                    if (hasPaused) {
                        hasPaused = false
                        viewModel.loadList(activeScope)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
                    Column {
                        Text(
                            text = stringResource(R.string.daily_brief_entry_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (activeScope.scopeLabel.isNotBlank()) {
                            Text(
                                text = activeScope.scopeLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    if (isGlobalScope) {
                        val isActive = scopedSourceFilter.isActive
                        val tint =
                            if (isActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        TextButton(
                            onClick = {
                                viewModel.loadAccountSources()
                                sourceFilterDialogVisible = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.daily_brief_sources_action),
                                style = MaterialTheme.typography.labelLarge,
                                color = tint,
                                maxLines = 1,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isGlobalScope) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedFilterIndex == Filter.Unread.index,
                        onClick = { selectedFilterIndex = Filter.Unread.index },
                        label = { Text(text = stringResource(R.string.unread)) },
                    )
                    FilterChip(
                        selected = selectedFilterIndex == Filter.All.index,
                        onClick = { selectedFilterIndex = Filter.All.index },
                        label = { Text(text = stringResource(R.string.all)) },
                    )
                    FilterChip(
                        selected = selectedFilterIndex == Filter.Starred.index,
                        onClick = { selectedFilterIndex = Filter.Starred.index },
                        label = { Text(text = stringResource(R.string.starred)) },
                    )
                }
            }
            when {
                uiState.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                uiState.items.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.daily_brief_list_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(
                            items = uiState.items,
                            key = { _, item -> item.dayKey },
                        ) { index, item ->
                            val dateTitle =
                                remember(item.dateItem.date) {
                                    item.dateItem.date.formatBriefDisplayDate(context)
                                }
                            val cached = item.cachedRecord
                            if (cached != null) {
                                val isUnreadScope = activeScope.filterIndex == Filter.Unread.index
                                val canMarkRemaining =
                                    activeScope.filterIndex != Filter.Starred.index &&
                                        (item.remainingUnreadCount ?: 0) > 0
                                CachedDailyBriefListCard(
                                    dateTitle = dateTitle,
                                    item = item,
                                    isUnreadScope = isUnreadScope,
                                    canMarkRemaining = canMarkRemaining,
                                    onClick = { onOpenDate(item.dateItem.date.time, activeScope) },
                                    onToggleRead = {
                                        viewModel.setBriefReadState(cached.cacheKey, !cached.isRead)
                                    },
                                    onPlayTts = {
                                        viewModel.playWithTts(
                                            record = cached,
                                            dateLabel = item.dateItem.date.formatAsString(context),
                                        )
                                        onOpenQueue()
                                    },
                                    onRegenerate = {
                                        viewModel.generateDate(
                                            date = item.dateItem.date,
                                            dateLabel = item.dateItem.date.formatAsString(context),
                                            scope = activeScope,
                                            forceRegenerate = true,
                                        )
                                    },
                                    onMarkRemainingRead = {
                                        pendingMarkRemainingItem = item
                                    },
                                )
                            } else {
                                UncachedDailyBriefListRow(
                                    dateTitle = dateTitle,
                                    articleCount = item.dateItem.articleCount,
                                    isFirst = index == 0,
                                    isGenerating = item.isGenerating,
                                    generatingArticleCount = item.generatingArticleCount,
                                    errorMessage = item.errorMessage,
                                    onClick = {
                                        viewModel.generateDate(
                                            date = item.dateItem.date,
                                            dateLabel = item.dateItem.date.formatAsString(context),
                                            scope = activeScope,
                                        )
                                    },
                                )
                            }
                        }
                        item {
                            Spacer(modifier = Modifier.height(16.dp))
                            Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                        }
                    }
                }
            }
        }
    }

    DailyBriefSourceFilterDialog(
        visible = sourceFilterDialogVisible,
        currentFilter = rawSourceFilter,
        groupsWithFeeds = accountSources.groupsWithFeeds,
        isSourcesLoaded = accountSources.isLoaded,
        onConfirm = { mode, selectedGroupIds, selectedFeedIds ->
            sourceFilterDialogVisible = false
            coroutineScope.launch {
                saveDailyBriefSourceFilter(
                    context = context,
                    accountId = accountSources.accountId,
                    mode = mode,
                    groupIds = selectedGroupIds,
                    feedIds = selectedFeedIds,
                )
            }
        },
        onDismissRequest = { sourceFilterDialogVisible = false },
    )

    val markTarget = pendingMarkRemainingItem
    RYDialog(
        visible = markTarget != null,
        onDismissRequest = { pendingMarkRemainingItem = null },
        title = {
            Text(text = stringResource(R.string.daily_brief_mark_all_remaining_confirm_title))
        },
        text = {
            Text(
                text =
                    stringResource(
                        R.string.daily_brief_mark_all_remaining_confirm_message,
                        markTarget?.remainingUnreadCount ?: 0,
                    )
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val target = markTarget ?: return@TextButton
                    pendingMarkRemainingItem = null
                    viewModel.markDayRemainingUnreadAsRead(
                        date = target.dateItem.date,
                        scope = activeScope,
                        cachedRecord = target.cachedRecord,
                    ) { count ->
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
            TextButton(onClick = { pendingMarkRemainingItem = null }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CachedDailyBriefListCard(
    dateTitle: String,
    item: DailyBriefListItem,
    isUnreadScope: Boolean,
    canMarkRemaining: Boolean,
    onClick: () -> Unit,
    onToggleRead: () -> Unit,
    onPlayTts: () -> Unit,
    onRegenerate: () -> Unit,
    onMarkRemainingRead: () -> Unit,
) {
    val record = item.cachedRecord ?: return
    val isDimmed =
        shouldDimCachedBriefCard(
            isBriefRead = record.isRead,
            remainingUnreadCount = item.remainingUnreadCount,
        )
    val remainingUnread = item.remainingUnreadCount ?: 0
    val showDirectRegenerate = !item.isGenerating && (!isUnreadScope || remainingUnread > 0)
    var menuExpanded by remember { mutableStateOf(false) }
    val generatedTime =
        remember(record.generatedAtMillis) {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(record.generatedAtMillis))
        }
    Column(
        modifier = Modifier.alpha(if (isDimmed) 0.5f else 1f),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = dateTitle,
                style =
                    MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (record.isRead) FontWeight.Medium else FontWeight.SemiBold
                    ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (item.sourceFilterChanged) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.daily_brief_source_changed_badge),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                } else if (isUnreadScope) {
                    if (remainingUnread > 0) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        R.string.daily_brief_list_remaining_unread_badge,
                                        remainingUnread,
                                    ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                text = stringResource(R.string.daily_brief_list_unread_cleared_badge),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    if (item.newArticleDelta > 0) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.daily_brief_new_badge, item.newArticleDelta),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    if (item.remainingUnreadCount != null && remainingUnread > 0) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text =
                                    stringResource(
                                        R.string.daily_brief_list_remaining_unread_badge,
                                        remainingUnread,
                                    ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
                if (item.isGenerating) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                        )
                        Text(
                            text = stringResource(R.string.daily_brief_updating_short),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    Text(
                        text = generatedTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Box {
            Surface(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = { menuExpanded = true },
                        ),
                shape = RoundedCornerShape(18.dp),
                color =
                    if (isDimmed) {
                        MaterialTheme.colorScheme.surfaceContainerLowest
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                tonalElevation = if (isDimmed) 0.dp else 1.dp,
            ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.daily_brief_card_stats,
                                record.analyzedArticleCount,
                                record.totalArticleCount,
                                record.topics.size,
                            ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                val rawPreviewText =
                    record.headline.ifBlank {
                        record.topics.firstOrNull()?.title
                            ?: record.rawFallbackMarkdown?.take(120).orEmpty()
                    }
                val conversionMode = LocalReadingTraditionalChineseConversion.current
                val previewText by
                    produceState(
                        initialValue = rawPreviewText,
                        rawPreviewText,
                        conversionMode,
                    ) {
                        value =
                            if (
                                rawPreviewText.isBlank() ||
                                    conversionMode == TraditionalChineseConversionPreference.Off
                            ) {
                                rawPreviewText
                            } else {
                                withContext(Dispatchers.Default) {
                                    TraditionalChineseConverter.convertPlainText(
                                        rawPreviewText,
                                        conversionMode,
                                    )
                                }
                            }
                    }
                if (previewText.isNotBlank()) {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onPlayTts,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Headphones,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.daily_brief_listen),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        val isUnread = !record.isRead
                        IconButton(
                            onClick = onToggleRead,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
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
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (showDirectRegenerate) {
                            IconButton(
                                onClick = onRegenerate,
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription =
                                        stringResource(R.string.daily_brief_regenerate),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.daily_brief_read_action),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (record.isRead) {
                                    R.string.daily_brief_mark_unread
                                } else {
                                    R.string.daily_brief_mark_read
                                }
                            )
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector =
                                if (!record.isRead) {
                                    Icons.Filled.FiberManualRecord
                                } else {
                                    Icons.Outlined.FiberManualRecord
                                },
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onToggleRead()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.daily_brief_listen)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onPlayTts()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.daily_brief_regenerate)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onRegenerate()
                    },
                )
                if (canMarkRemaining) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    R.string.daily_brief_mark_all_remaining_read,
                                    remainingUnread,
                                )
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.DoneAll,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onMarkRemainingRead()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun UncachedDailyBriefListRow(
    dateTitle: String,
    articleCount: Int,
    isFirst: Boolean,
    isGenerating: Boolean,
    generatingArticleCount: Int,
    errorMessage: String?,
    onClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = dateTitle,
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
            color =
                if (isFirst || isGenerating) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )
        Surface(
            modifier =
                Modifier.fillMaxWidth().clickable(enabled = !isGenerating, onClick = onClick),
            shape = RoundedCornerShape(16.dp),
            color =
                if (isFirst || isGenerating) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLowest
                },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isFirst || isGenerating) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.daily_brief_not_generated, articleCount),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (isGenerating) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text =
                                    if (generatingArticleCount > 0) {
                                        stringResource(
                                            R.string.daily_brief_generating_short_count,
                                            generatingArticleCount,
                                        )
                                    } else {
                                        stringResource(R.string.daily_brief_generating_short)
                                    },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text =
                                    stringResource(
                                        if (errorMessage != null) {
                                            R.string.daily_brief_retry
                                        } else {
                                            R.string.daily_brief_generate_action
                                        }
                                    ),
                                style = MaterialTheme.typography.labelLarge,
                                color =
                                    when {
                                        errorMessage != null -> MaterialTheme.colorScheme.error
                                        isFirst -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint =
                                    when {
                                        errorMessage != null -> MaterialTheme.colorScheme.error
                                        isFirst -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (!isGenerating && errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
