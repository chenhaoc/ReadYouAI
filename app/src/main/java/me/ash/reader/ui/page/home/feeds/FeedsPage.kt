package me.ash.reader.ui.page.home.feeds

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.ModalBottomSheetValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.rememberModalBottomSheetState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState as rememberM3ModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.eventFlow
import androidx.work.WorkInfo
import kotlin.collections.set
import kotlinx.coroutines.launch
import me.ash.reader.R
import me.ash.reader.infrastructure.preference.LocalFeedsFilterBarPadding
import me.ash.reader.infrastructure.preference.LocalFeedsFilterBarStyle
import me.ash.reader.infrastructure.preference.LocalFeedsFilterBarTonalElevation
import me.ash.reader.infrastructure.preference.LocalFeedsGroupListExpand
import me.ash.reader.infrastructure.preference.LocalFeedsGroupListTonalElevation
import java.util.Date
import me.ash.reader.domain.repository.buildDailyBriefMarkdown
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.infrastructure.preference.LocalFeedsDailyBriefBanner
import me.ash.reader.infrastructure.preference.LocalFeedsTopBarTonalElevation
import me.ash.reader.infrastructure.preference.LocalNewVersionNumber
import me.ash.reader.infrastructure.preference.LocalOpenLink
import me.ash.reader.infrastructure.preference.LocalOpenLinkSpecificBrowser
import me.ash.reader.infrastructure.preference.LocalSkipVersionNumber
import me.ash.reader.ui.component.FilterBar
import me.ash.reader.ui.component.base.Banner
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.scrollbar.drawVerticalScrollIndicator
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.currentAccountId
import me.ash.reader.ui.ext.findActivity
import me.ash.reader.ui.ext.formatAsString
import me.ash.reader.ui.ext.getCurrentVersion
import me.ash.reader.ui.ext.openURL
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.ext.surfaceColorAtElevation
import me.ash.reader.ui.page.home.flow.DailyBriefSheet
import me.ash.reader.ui.page.home.reading.ObsidianLaunchResult
import me.ash.reader.ui.page.home.reading.copyMarkdownToClipboard
import me.ash.reader.ui.page.home.reading.launchObsidianExport
import me.ash.reader.ui.page.home.reading.shareMarkdownFile
import me.ash.reader.ui.page.common.RouteName
import me.ash.reader.ui.page.home.feeds.accounts.AccountsTab
import me.ash.reader.ui.page.home.feeds.drawer.feed.FeedOptionDrawer
import me.ash.reader.ui.page.home.feeds.drawer.group.GroupOptionDrawer
import me.ash.reader.ui.page.home.feeds.subscribe.SubscribeDialog
import me.ash.reader.ui.page.home.feeds.subscribe.SubscribeViewModel
import me.ash.reader.ui.page.settings.accounts.AccountViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
fun FeedsPage(
    //    navController: NavHostController,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    accountViewModel: AccountViewModel = hiltViewModel(),
    feedsViewModel: FeedsViewModel = hiltViewModel(),
    subscribeViewModel: SubscribeViewModel = hiltViewModel(),
    navigateToSettings: () -> Unit,
    navigationToFlow: (String?) -> Unit,
    onOpenQueue: () -> Unit,
    isQueueOpen: Boolean,
    navigateToAccountList: () -> Unit,
    navigateToAccountDetail: (Int) -> Unit,
) {
    var accountTabVisible by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val topBarTonalElevation = LocalFeedsTopBarTonalElevation.current
    val groupListTonalElevation = LocalFeedsGroupListTonalElevation.current
    val groupListExpand = LocalFeedsGroupListExpand.current
    val filterBarStyle = LocalFeedsFilterBarStyle.current
    val filterBarPadding = LocalFeedsFilterBarPadding.current
    val filterBarTonalElevation = LocalFeedsFilterBarTonalElevation.current
    val showDailyBriefBanner = LocalFeedsDailyBriefBanner.current.value
    val openLink = LocalOpenLink.current
    val openLinkSpecificBrowser = LocalOpenLinkSpecificBrowser.current
    val dailyBriefUiState = feedsViewModel.dailyBriefUiState.collectAsStateValue()
    val dailyBriefSheetState = rememberM3ModalBottomSheetState(skipPartiallyExpanded = true)
    var cachedGlobalBriefDayKeys by remember { mutableStateOf<Set<String>>(emptySet()) }

    val accounts = accountViewModel.accounts.collectAsStateValue(initial = emptyList())

    val feedsUiState = feedsViewModel.feedsUiState.collectAsStateValue()
    val filterState = feedsViewModel.filterStateFlow.collectAsStateValue()
    val globalScopeLabel =
        stringResource(R.string.daily_brief_global_scope, filterState.filter.toName())
    val todayDayKey = remember { formatDailyBriefDayKey(Date()) }
    LaunchedEffect(
        feedsUiState.account?.id,
        filterState.filter,
        dailyBriefUiState.record?.generatedAtMillis,
    ) {
        cachedGlobalBriefDayKeys = feedsViewModel.queryCachedGlobalDailyBriefDayKeys()
    }
    val importantSum = feedsUiState.importantSum
    val groupWithFeedList = feedsViewModel.groupWithFeedsListFlow.collectAsStateValue()
    val groupsVisible: SnapshotStateMap<String, Boolean> = feedsUiState.groupsVisible
    val hasGroupVisible by
        remember(groupWithFeedList) {
            derivedStateOf { groupWithFeedList.fastAny { groupsVisible[it.group.id] == true } }
        }

    val newVersion = LocalNewVersionNumber.current
    val skipVersion = LocalSkipVersionNumber.current
    val currentVersion = remember { context.getCurrentVersion() }
    val listState =
        if (groupWithFeedList.isNotEmpty()) feedsUiState.listState else rememberLazyListState()

    val owner = LocalLifecycleOwner.current

    var isSyncing by remember { mutableStateOf(false) }
    val syncingState = rememberPullToRefreshState()
    val syncingScope = rememberCoroutineScope()
    val doSync: () -> Unit = {
        isSyncing = true
        syncingScope.launch { feedsViewModel.sync() }
    }

    DisposableEffect(owner) {
        scope.launch {
            owner.lifecycle.eventFlow.collect {
                when (it) {
                    Lifecycle.Event.ON_RESUME,
                    Lifecycle.Event.ON_PAUSE -> {
                        feedsViewModel.commitDiffs()
                    }

                    else -> {
                        /* no-op */
                    }
                }
            }
        }
        feedsViewModel.syncWorkLiveData.observe(owner) { workInfoList ->
            workInfoList.let {
                isSyncing = it.any { workInfo -> workInfo.state == WorkInfo.State.RUNNING }
            }
        }
        onDispose { feedsViewModel.syncWorkLiveData.removeObservers(owner) }
    }

    fun expandAllGroups() {
        groupWithFeedList.forEach { groupWithFeed -> groupsVisible[groupWithFeed.group.id] = true }
    }

    fun collapseAllGroups() {
        groupWithFeedList.forEach { groupWithFeed -> groupsVisible[groupWithFeed.group.id] = false }
    }

    val groupDrawerState =
        rememberModalBottomSheetState(initialValue = ModalBottomSheetValue.Hidden, skipHalfExpanded = true)
    val feedDrawerState = rememberModalBottomSheetState(initialValue = ModalBottomSheetValue.Hidden, skipHalfExpanded = true)
    BackHandler { context.findActivity()?.moveTaskToBack(false) }

    RYScaffold(
            topBarTonalElevation = topBarTonalElevation.value.dp,
            //        containerTonalElevation = groupListTonalElevation.value.dp,
            topBar = {
                TopAppBar(
                    modifier =
                        Modifier.clickable(
                            onClick = {
                                scope.launch {
                                    if (listState.firstVisibleItemIndex != 0) {
                                        listState.animateScrollToItem(0)
                                    }
                                }
                            },
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                        ),
                    title = {},
                    navigationIcon = {
                        FeedbackIconButton(
                            modifier = Modifier.size(20.dp),
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.settings),
                            tint = MaterialTheme.colorScheme.onSurface,
                            showBadge = newVersion.whetherNeedUpdate(currentVersion, skipVersion),
                        ) {
                            navigateToSettings()
                        }
                    },
                    actions = {
                        FeedbackIconButton(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = stringResource(R.string.daily_brief_entry_title),
                            tint =
                                if (dailyBriefUiState.isOpen || todayDayKey in cachedGlobalBriefDayKeys) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                        ) {
                            feedsViewModel.openLatestGlobalDailyBrief(
                                scopeLabel = globalScopeLabel,
                                dateLabelFormatter = { it.formatAsString(context) },
                            )
                        }
                        if (subscribeViewModel.rssService.get().addSubscription) {
                            FeedbackIconButton(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.subscribe),
                                tint = MaterialTheme.colorScheme.onSurface,
                            ) {
                                subscribeViewModel.showDrawer()
                            }
                        }
                    },
                    colors =
                        TopAppBarDefaults.topAppBarColors(
                            containerColor =
                                MaterialTheme.colorScheme.surfaceColorAtElevation(
                                    topBarTonalElevation.value.dp
                                )
                        ),
                )
            },
            content = {
                PullToRefreshBox(state = syncingState, isRefreshing = isSyncing, onRefresh = doSync) {
                    LazyColumn(modifier = Modifier.fillMaxSize().drawVerticalScrollIndicator(listState), state = listState) {
                    item {
                        DisplayText(text = feedsUiState.account?.name ?: "", desc = "") {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                            accountTabVisible = true
                        }
                    }
                    item {
                        FeedsBanner(
                            filter = filterState.filter,
                            desc = importantSum.ifEmpty { stringResource(R.string.loading) },
                        ) {
                            feedsViewModel.changeFilter(filterState.copy(group = null, feed = null))
                            navigationToFlow(null)
                        }
                    }

                    if (showDailyBriefBanner) {
                        item(key = "feeds_daily_brief_banner") {
                            Spacer(modifier = Modifier.height(12.dp))
                            val isTodayCached = todayDayKey in cachedGlobalBriefDayKeys
                            Banner(
                                title = stringResource(R.string.daily_brief_entry_title),
                                desc =
                                    stringResource(
                                        if (isTodayCached) {
                                            R.string.daily_brief_banner_desc_cached
                                        } else {
                                            R.string.daily_brief_banner_desc
                                        },
                                        filterState.filter.toName(),
                                    ),
                                icon = Icons.Rounded.AutoAwesome,
                                action = {
                                    Icon(
                                        imageVector =
                                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    feedsViewModel.openLatestGlobalDailyBrief(
                                        scopeLabel = globalScopeLabel,
                                        dateLabelFormatter = { it.formatAsString(context) },
                                    )
                                },
                            )
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(24.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 26.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.feeds),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            IconButton(
                                onClick = {
                                    if (hasGroupVisible) collapseAllGroups() else expandAllGroups()
                                },
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(28.dp),
                            ) {
                                Icon(
                                    imageVector =
                                        if (hasGroupVisible) Icons.Rounded.UnfoldLess
                                        else Icons.Rounded.UnfoldMore,
                                    contentDescription = stringResource(R.string.unfold_less),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    itemsIndexed(groupWithFeedList) { _, (group, feeds) ->
                        GroupWithFeedsContainer {
                            GroupItem(
                                articleCount = feeds.sumOf { it.important },
                                isExpanded = {
                                    groupsVisible.getOrPut(group.id, groupListExpand::value)
                                },
                                group = group,
                                onExpanded = {
                                    groupsVisible[group.id] =
                                        groupsVisible
                                            .getOrPut(group.id, groupListExpand::value)
                                            .not()
                                },
                                onLongClick = { scope.launch { groupDrawerState.show() } },
                            ) {
                                feedsViewModel.changeFilter(
                                    filterState.copy(group = group, feed = null)
                                )
                                navigationToFlow(null)
                            }

                            feeds.forEachIndexed { index, feed ->
                                FeedItem(
                                    feed = feed,
                                    isLastItem = { index == feeds.lastIndex },
                                    isExpanded = {
                                        groupsVisible.getOrPut(feed.groupId, groupListExpand::value)
                                    },
                                    onClick = {
                                        feedsViewModel.changeFilter(
                                            filterState.copy(feed = feed, group = null)
                                        )
                                        navigationToFlow(null)
                                    },
                                    onLongClick = { scope.launch { feedDrawerState.show() } },
                                )
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(128.dp))
                        Spacer(
                            modifier =
                                Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
                        )
                    }
                }
                }
            },
            bottomBar = {
                FilterBar(
                    modifier =
                        with(sharedTransitionScope) {
                            Modifier.sharedElement(
                                sharedContentState = rememberSharedContentState("filterBar"),
                                animatedVisibilityScope = animatedVisibilityScope,
                            )
                        },
                    filter = filterState.filter,
                    filterBarStyle = filterBarStyle.value,
                    filterBarFilled = true,
                    filterBarPadding = filterBarPadding.dp,
                    filterBarTonalElevation = filterBarTonalElevation.value.dp,
                    extraActionIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                    extraActionContentDescription = stringResource(R.string.playlist),
                    extraActionSelected = isQueueOpen,
                    onExtraActionClick = onOpenQueue,
                ) {
                    feedsViewModel.changeFilter(filterState.copy(filter = it))
                }
            },
        )

    SubscribeDialog(subscribeViewModel = subscribeViewModel)

    GroupOptionDrawer(drawerState = groupDrawerState)
    FeedOptionDrawer(drawerState = feedDrawerState)

    if (dailyBriefUiState.isOpen) {
        ModalBottomSheet(
            onDismissRequest = { feedsViewModel.closeDailyBriefSheet() },
            sheetState = dailyBriefSheetState,
        ) {
            DailyBriefSheet(
                uiState = dailyBriefUiState,
                onRegenerate = {
                    val date = dailyBriefUiState.date ?: return@DailyBriefSheet
                    feedsViewModel.openGlobalDailyBriefForDate(
                        date = date,
                        dateLabel = dailyBriefUiState.dateLabel,
                        scopeLabel = dailyBriefUiState.scopeLabel.ifBlank { globalScopeLabel },
                        forceRegenerate = true,
                    )
                },
                onPlayTts = { record ->
                    feedsViewModel.playDailyBriefWithTts(
                        record = record,
                        dateLabel = dailyBriefUiState.dateLabel,
                    )
                    feedsViewModel.closeDailyBriefSheet()
                    onOpenQueue()
                },
                onCopyMarkdown = { record ->
                    val md = buildDailyBriefMarkdown(record, dailyBriefUiState.dateLabel)
                    copyMarkdownToClipboard(
                        context = context,
                        label = "daily-brief-${record.dayKey}",
                        markdown = md,
                    )
                    context.showToast(context.getString(R.string.export_markdown_copied))
                },
                onShareMarkdown = { record ->
                    val md = buildDailyBriefMarkdown(record, dailyBriefUiState.dateLabel)
                    shareMarkdownFile(
                        context = context,
                        fileName = "${record.dayKey}-daily-brief.md",
                        subject =
                            context.getString(R.string.daily_brief_title, dailyBriefUiState.dateLabel),
                        markdown = md,
                    )
                },
                onExportObsidian = { record ->
                    val md = buildDailyBriefMarkdown(record, dailyBriefUiState.dateLabel)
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
                                context.getString(R.string.export_obsidian_clipboard_opened)
                            )
                        ObsidianLaunchResult.NotInstalledCopied ->
                            context.showToast(
                                context.getString(R.string.export_obsidian_not_installed)
                            )
                    }
                },
                onOpenArticle = { source ->
                    feedsViewModel.closeDailyBriefSheet()
                    scope.launch {
                        if (feedsViewModel.articleExists(source.articleId)) {
                            feedsViewModel.changeFilter(
                                filterState.copy(group = null, feed = null)
                            )
                            navigationToFlow(source.articleId)
                        } else if (source.link.isNotBlank()) {
                            context.showToast(
                                context.getString(R.string.daily_brief_article_missing_open_web)
                            )
                            context.openURL(source.link, openLink, openLinkSpecificBrowser)
                        } else {
                            context.showToast(context.getString(R.string.no_articles_to_process))
                        }
                    }
                },
                onSelectDate = { item ->
                    feedsViewModel.openGlobalDailyBriefForDate(
                        date = item.date,
                        dateLabel = item.date.formatAsString(context),
                        scopeLabel = dailyBriefUiState.scopeLabel.ifBlank { globalScopeLabel },
                    )
                },
            )
        }
    }

    val currentAccountId = feedsUiState.account?.id

    AccountsTab(
        visible = accountTabVisible,
        accounts = accounts,
        currentAccountId = currentAccountId,
        onAccountSwitch = { accountViewModel.switchAccount(it) { accountTabVisible = false } },
        onClickSettings = {
            accountTabVisible = false
            navigateToAccountDetail(currentAccountId!!)
        },
        onClickManage = {
            accountTabVisible = false
            navigateToAccountList()
        },
        onDismissRequest = { accountTabVisible = false },
    )
}
