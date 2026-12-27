package me.ash.reader.ui.component.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.domain.model.group.GroupWithFeed
import me.ash.reader.infrastructure.preference.DailyBriefSourceFilter
import me.ash.reader.infrastructure.preference.DailyBriefSourceFilterMode
import me.ash.reader.infrastructure.preference.countDailyBriefSelectedFeedsInGroup
import me.ash.reader.infrastructure.preference.isDailyBriefFeedSelected
import me.ash.reader.infrastructure.preference.toggleDailyBriefSourceFeed
import me.ash.reader.infrastructure.preference.toggleDailyBriefSourceGroup
import me.ash.reader.ui.component.base.RYDialog

@Composable
fun DailyBriefSourceFilterDialog(
    visible: Boolean,
    currentFilter: DailyBriefSourceFilter,
    groupsWithFeeds: List<GroupWithFeed>,
    isSourcesLoaded: Boolean = true,
    onConfirm: (
        mode: DailyBriefSourceFilterMode,
        selectedGroupIds: Set<String>,
        selectedFeedIds: Set<String>,
    ) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val accountGroupIds =
        remember(groupsWithFeeds) { groupsWithFeeds.mapTo(hashSetOf()) { it.group.id } }
    val accountFeedIds =
        remember(groupsWithFeeds) {
            groupsWithFeeds.flatMapTo(hashSetOf()) { gwf -> gwf.feeds.map { it.id } }
        }

    var draftMode by remember { mutableStateOf(DailyBriefSourceFilterMode.All) }
    var draftGroupIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var draftFeedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var searchQuery by remember { mutableStateOf("") }
    var expandedGroupIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var hasUserEditedDraft by remember { mutableStateOf(false) }
    var initializedForOpenSession by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (!visible) {
            initializedForOpenSession = false
            hasUserEditedDraft = false
        } else {
            val scoped = currentFilter.scopedToAccount(accountGroupIds, accountFeedIds)
            draftMode = scoped.mode
            draftGroupIds = scoped.groupIds
            draftFeedIds = scoped.feedIds
            searchQuery = ""
            expandedGroupIds = emptySet()
            hasUserEditedDraft = false
            initializedForOpenSession = isSourcesLoaded
        }
    }

    LaunchedEffect(visible, isSourcesLoaded, groupsWithFeeds) {
        if (visible && isSourcesLoaded && !initializedForOpenSession && !hasUserEditedDraft) {
            val scoped = currentFilter.scopedToAccount(accountGroupIds, accountFeedIds)
            draftMode = scoped.mode
            draftGroupIds = scoped.groupIds
            draftFeedIds = scoped.feedIds
            initializedForOpenSession = true
        }
    }

    val defaultGroupLabel = stringResource(R.string.defaults)
    val trimmedQuery = searchQuery.trim()
    val displayEntries =
        remember(groupsWithFeeds, trimmedQuery, defaultGroupLabel) {
            if (trimmedQuery.isEmpty()) {
                groupsWithFeeds.map { it to it.feeds.toList() }
            } else {
                groupsWithFeeds.mapNotNull { gwf ->
                    val groupDisplayName = gwf.group.name.ifBlank { defaultGroupLabel }
                    val groupMatches = groupDisplayName.contains(trimmedQuery, ignoreCase = true)
                    val matchingFeeds =
                        if (groupMatches) {
                            gwf.feeds.toList()
                        } else {
                            gwf.feeds.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
                        }
                    if (groupMatches || matchingFeeds.isNotEmpty()) {
                        gwf to matchingFeeds
                    } else {
                        null
                    }
                }
            }
        }

    RYDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        title = { Text(text = stringResource(R.string.daily_brief_sources_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = draftMode == DailyBriefSourceFilterMode.All,
                        enabled = isSourcesLoaded,
                        onClick = {
                            if (!isSourcesLoaded) return@FilterChip
                            hasUserEditedDraft = true
                            draftMode = DailyBriefSourceFilterMode.All
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.daily_brief_sources_mode_all),
                                maxLines = 1,
                            )
                        },
                    )
                    FilterChip(
                        selected = draftMode == DailyBriefSourceFilterMode.Include,
                        enabled = isSourcesLoaded,
                        onClick = {
                            if (!isSourcesLoaded) return@FilterChip
                            hasUserEditedDraft = true
                            draftMode = DailyBriefSourceFilterMode.Include
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.daily_brief_sources_mode_include),
                                maxLines = 1,
                            )
                        },
                    )
                    FilterChip(
                        selected = draftMode == DailyBriefSourceFilterMode.Exclude,
                        enabled = isSourcesLoaded,
                        onClick = {
                            if (!isSourcesLoaded) return@FilterChip
                            hasUserEditedDraft = true
                            draftMode = DailyBriefSourceFilterMode.Exclude
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.daily_brief_sources_mode_exclude),
                                maxLines = 1,
                            )
                        },
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (draftMode == DailyBriefSourceFilterMode.All) {
                    Text(
                        text = stringResource(R.string.daily_brief_sources_all_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text =
                            stringResource(
                                if (draftMode == DailyBriefSourceFilterMode.Include) {
                                    R.string.daily_brief_sources_include_desc
                                } else {
                                    R.string.daily_brief_sources_exclude_desc
                                }
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = {
                            Text(
                                text =
                                    stringResource(
                                        R.string.daily_brief_sources_search_placeholder
                                    )
                            )
                        },
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text =
                                stringResource(
                                    R.string.daily_brief_sources_selected_count,
                                    draftGroupIds.size,
                                    draftFeedIds.size,
                                ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = {
                                if (!isSourcesLoaded) return@TextButton
                                hasUserEditedDraft = true
                                draftGroupIds = emptySet()
                                draftFeedIds = emptySet()
                            },
                            enabled = isSourcesLoaded && (draftGroupIds.isNotEmpty() || draftFeedIds.isNotEmpty()),
                        ) {
                            Text(text = stringResource(R.string.daily_brief_sources_clear))
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                    ) {
                        displayEntries.forEach { (gwf, feedsToShow) ->
                            val group = gwf.group
                            val allGroupFeedIds = gwf.feeds.map { it.id }
                            val selectedFeedCount =
                                countDailyBriefSelectedFeedsInGroup(
                                    selectedGroupIds = draftGroupIds,
                                    selectedFeedIds = draftFeedIds,
                                    groupId = group.id,
                                    groupFeedIds = allGroupFeedIds,
                                )
                            val toggleState =
                                when {
                                    group.id in draftGroupIds ||
                                        (allGroupFeedIds.isNotEmpty() &&
                                            selectedFeedCount == allGroupFeedIds.size) ->
                                        ToggleableState.On
                                    selectedFeedCount > 0 -> ToggleableState.Indeterminate
                                    else -> ToggleableState.Off
                                }
                            val isExpanded =
                                (trimmedQuery.isNotEmpty() && feedsToShow.isNotEmpty()) ||
                                    group.id in expandedGroupIds
                            val groupTitle = group.name.ifBlank { defaultGroupLabel }

                            item(key = "g-${group.id}") {
                                Row(
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .clickable(enabled = isSourcesLoaded) {
                                                val (nextGroups, nextFeeds) =
                                                    toggleDailyBriefSourceGroup(
                                                        selectedGroupIds = draftGroupIds,
                                                        selectedFeedIds = draftFeedIds,
                                                        groupId = group.id,
                                                        groupFeedIds = allGroupFeedIds,
                                                    )
                                                hasUserEditedDraft = true
                                                draftGroupIds = nextGroups
                                                draftFeedIds = nextFeeds
                                            }
                                            .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TriStateCheckbox(
                                        state = toggleState,
                                        enabled = isSourcesLoaded,
                                        onClick = {
                                            if (!isSourcesLoaded) return@TriStateCheckbox
                                            val (nextGroups, nextFeeds) =
                                                toggleDailyBriefSourceGroup(
                                                    selectedGroupIds = draftGroupIds,
                                                    selectedFeedIds = draftFeedIds,
                                                    groupId = group.id,
                                                    groupFeedIds = allGroupFeedIds,
                                                )
                                            hasUserEditedDraft = true
                                            draftGroupIds = nextGroups
                                            draftFeedIds = nextFeeds
                                        },
                                    )
                                    Text(
                                        text = groupTitle,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "$selectedFeedCount/${allGroupFeedIds.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 4.dp),
                                    )
                                    IconButton(
                                        onClick = {
                                            expandedGroupIds =
                                                if (group.id in expandedGroupIds) {
                                                    expandedGroupIds - group.id
                                                } else {
                                                    expandedGroupIds + group.id
                                                }
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector =
                                                if (isExpanded) {
                                                    Icons.Rounded.KeyboardArrowDown
                                                } else {
                                                    Icons.Rounded.KeyboardArrowRight
                                                },
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }

                            if (isExpanded) {
                                items(
                                    items = feedsToShow,
                                    key = { feed -> "f-${group.id}-${feed.id}" },
                                ) { feed ->
                                    val checked =
                                        isDailyBriefFeedSelected(
                                            selectedGroupIds = draftGroupIds,
                                            selectedFeedIds = draftFeedIds,
                                            groupId = group.id,
                                            feedId = feed.id,
                                        )
                                    Row(
                                        modifier =
                                            Modifier.fillMaxWidth()
                                                .clickable(enabled = isSourcesLoaded) {
                                                    val (nextGroups, nextFeeds) =
                                                        toggleDailyBriefSourceFeed(
                                                            selectedGroupIds = draftGroupIds,
                                                            selectedFeedIds = draftFeedIds,
                                                            groupId = group.id,
                                                            feedId = feed.id,
                                                            groupFeedIds = allGroupFeedIds,
                                                        )
                                                    hasUserEditedDraft = true
                                                    draftGroupIds = nextGroups
                                                    draftFeedIds = nextFeeds
                                                }
                                                .padding(start = 28.dp, top = 2.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            enabled = isSourcesLoaded,
                                            onCheckedChange = {
                                                if (!isSourcesLoaded) return@Checkbox
                                                val (nextGroups, nextFeeds) =
                                                    toggleDailyBriefSourceFeed(
                                                        selectedGroupIds = draftGroupIds,
                                                        selectedFeedIds = draftFeedIds,
                                                        groupId = group.id,
                                                        feedId = feed.id,
                                                        groupFeedIds = allGroupFeedIds,
                                                    )
                                                hasUserEditedDraft = true
                                                draftGroupIds = nextGroups
                                                draftFeedIds = nextFeeds
                                            },
                                        )
                                        Text(
                                            text = feed.name,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = isSourcesLoaded,
                onClick = {
                    if (!isSourcesLoaded) return@TextButton
                    onConfirm(draftMode, draftGroupIds, draftFeedIds)
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
    )
}
