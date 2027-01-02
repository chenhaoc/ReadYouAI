package me.ash.reader.ui.page.home.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import me.ash.reader.R
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.page.home.flow.ArticleItem
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun GlobalSearchPage(
    onBack: () -> Unit,
    onOpenArticle: (String) -> Unit,
    viewModel: GlobalSearchViewModel = hiltViewModel(),
) {
    val uiState = viewModel.uiState.collectAsStateValue()
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var timeDialogVisible by remember { mutableStateOf(false) }
    var scopeDialogVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshIfActive()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val selectedScopeLabel =
        remember(uiState.selectedGroupId, uiState.selectedFeedId, uiState.groups, uiState.feeds) {
            when {
                uiState.selectedFeedId != null ->
                    uiState.feeds.firstOrNull { it.id == uiState.selectedFeedId }?.name
                uiState.selectedGroupId != null ->
                    uiState.groups.firstOrNull { it.id == uiState.selectedGroupId }?.name
                else -> null
            }
        }

    RYScaffold(
        containerColor =
            MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack,
            )
        },
        content = {
            Column(modifier = Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = uiState.query,
                    onValueChange = viewModel::updateQuery,
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .focusRequester(focusRequester),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.global_search_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                        )
                    },
                    trailingIcon = {
                        if (uiState.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateQuery("") }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.clear),
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    colors =
                        OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions =
                        KeyboardActions(
                            onSearch = {
                                viewModel.submitQuery()
                                keyboardController?.hide()
                            }
                        ),
                )

                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = uiState.timeRange != SearchTimeRange.ALL,
                        onClick = { timeDialogVisible = true },
                        label = { Text(timeRangeLabel(uiState.timeRange)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = uiState.onlyHighValue,
                        onClick = viewModel::toggleHighValue,
                        label = { Text(stringResource(R.string.global_search_filter_high_value)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.WorkspacePremium,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = uiState.onlyUnread,
                        onClick = viewModel::toggleUnread,
                        label = { Text(stringResource(R.string.unread)) },
                    )
                    FilterChip(
                        selected = uiState.onlyStarred,
                        onClick = viewModel::toggleStarred,
                        label = { Text(stringResource(R.string.starred)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.StarOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    FilterChip(
                        selected = selectedScopeLabel != null,
                        onClick = { scopeDialogVisible = true },
                        label = {
                            Text(
                                text = selectedScopeLabel ?: stringResource(R.string.global_search_scope_all),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                    if (uiState.hasActiveFilters) {
                        TextButton(onClick = viewModel::resetFilters) {
                            Text(stringResource(R.string.global_search_reset_filters))
                        }
                    }
                }

                if (uiState.isSearching) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (!uiState.shouldShowResults) {
                    SearchHistorySection(
                        history = uiState.history,
                        onSelect = {
                            viewModel.selectHistoryItem(it)
                            keyboardController?.hide()
                        },
                        onRemove = viewModel::removeHistoryItem,
                        onClear = viewModel::clearHistory,
                    )
                } else if (!uiState.isSearching && uiState.hasSearched && uiState.results.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.global_search_no_results),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    ) {
                        item {
                            Text(
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                                text =
                                    if (uiState.isResultsCapped) {
                                        stringResource(
                                            R.string.global_search_result_count_capped,
                                            uiState.results.size,
                                        )
                                    } else {
                                        stringResource(
                                            R.string.global_search_result_count,
                                            uiState.results.size,
                                        )
                                    },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(uiState.results, key = { it.article.id }) { item ->
                            ArticleItem(
                                articleWithFeed = item,
                                onClick = {
                                    if (uiState.query.isNotBlank()) {
                                        viewModel.recordCurrentQueryToHistory()
                                    }
                                    keyboardController?.hide()
                                    onOpenArticle(item.article.id)
                                },
                            )
                        }
                        item {
                            Spacer(
                                modifier =
                                    Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
                            )
                        }
                    }
                }
            }
        },
    )

    RadioDialog(
        visible = timeDialogVisible,
        title = stringResource(R.string.global_search_time_range),
        options =
            SearchTimeRange.entries.map { range ->
                RadioDialogOption(
                    text = timeRangeLabel(range),
                    selected = uiState.timeRange == range,
                ) {
                    viewModel.setTimeRange(range)
                }
            },
        onDismissRequest = { timeDialogVisible = false },
    )

    val scopeOptions =
        buildList {
            add(
                RadioDialogOption(
                    text = stringResource(R.string.global_search_scope_all),
                    selected = uiState.selectedGroupId == null && uiState.selectedFeedId == null,
                ) {
                    viewModel.selectScope(groupId = null, feedId = null)
                }
            )
            uiState.groups.forEach { group ->
                add(
                    RadioDialogOption(
                        text = stringResource(R.string.global_search_scope_group, group.name),
                        selected = uiState.selectedGroupId == group.id && uiState.selectedFeedId == null,
                    ) {
                        viewModel.selectScope(groupId = group.id, feedId = null)
                    }
                )
            }
            uiState.feeds.forEach { feed ->
                add(
                    RadioDialogOption(
                        text = feed.name,
                        selected = uiState.selectedFeedId == feed.id,
                    ) {
                        viewModel.selectScope(groupId = null, feedId = feed.id)
                    }
                )
            }
        }

    RadioDialog(
        visible = scopeDialogVisible,
        title = stringResource(R.string.global_search_scope_title),
        options = scopeOptions,
        onDismissRequest = { scopeDialogVisible = false },
    )
}

@Composable
private fun SearchHistorySection(
    history: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (history.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.global_search_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.global_search_history),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.clear))
                }
            }
        }
        items(history, key = { it }) { query ->
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .clickable { onSelect(query) }
                        .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    modifier = Modifier.weight(1f),
                    text = query,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { onRemove(query) }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        item {
            Spacer(modifier = Modifier.height(24.dp))
            Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun timeRangeLabel(range: SearchTimeRange): String =
    when (range) {
        SearchTimeRange.ALL -> stringResource(R.string.global_search_time_all)
        SearchTimeRange.TODAY -> stringResource(R.string.global_search_time_today)
        SearchTimeRange.LAST_7_DAYS -> stringResource(R.string.global_search_time_7d)
        SearchTimeRange.LAST_30_DAYS -> stringResource(R.string.global_search_time_30d)
    }
