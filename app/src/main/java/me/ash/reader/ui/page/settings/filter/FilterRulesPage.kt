package me.ash.reader.ui.page.settings.filter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.filter.FilterRule
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.service.evaluateFilterRules
import me.ash.reader.domain.service.validateFilterRulePattern
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun FilterRulesPage(
    viewModel: FilterRulesViewModel = hiltViewModel(),
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val uiState = viewModel.uiState.collectAsStateValue()
    var editingRule by remember { mutableStateOf<FilterRule?>(null) }
    var editorVisible by remember { mutableStateOf(false) }
    var testInput by remember { mutableStateOf("") }

    val groupsById = remember(uiState.groups) { uiState.groups.associateBy { it.id } }
    val feedsById = remember(uiState.feeds) { uiState.feeds.associateBy { it.id } }
    val testDecision by
        produceState<me.ash.reader.domain.service.FilterMatchDecision?>(
            initialValue = null,
            key1 = testInput,
            key2 = uiState.rules,
        ) {
            if (testInput.isBlank()) {
                value = null
            } else {
                delay(150)
                value =
                    withContext(Dispatchers.Default) {
                        evaluateFilterRules(
                            title = testInput,
                            shortDescription = testInput,
                            rawDescription = testInput,
                            author = testInput,
                            feedId = "",
                            groupId = null,
                            rules = uiState.rules,
                            ignoreScope = true,
                        )
                    }
            }
        }

    RYScaffold(
        containerColor = MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack,
            )
        },
        actions = {
            if (uiState.isApplying) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 12.dp).size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                FeedbackIconButton(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.filter_rules_apply_now),
                    tint = MaterialTheme.colorScheme.onSurface,
                    onClick = {
                        viewModel.applyRulesNow { result ->
                            context.showToast(
                                context.getString(
                                    R.string.filter_rules_apply_result,
                                    result.markedReadCount,
                                    result.hiddenCount,
                                    result.highlightedCount,
                                    result.restoredCount,
                                )
                            )
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingRule = null
                    editorVisible = true
                }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.filter_rules_add),
                )
            }
        },
        content = {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                item {
                    DisplayText(
                        text = stringResource(R.string.filter_rules),
                        desc = stringResource(R.string.filter_rules_desc),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                item {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = testInput,
                                onValueChange = { testInput = it },
                                label = { Text(stringResource(R.string.filter_rules_test_title)) },
                                placeholder = { Text(stringResource(R.string.filter_rules_test_hint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val decision = testDecision
                            if (decision != null) {
                                val matched = decision.matchedRule
                                val previewText =
                                    if (matched == null) {
                                        stringResource(R.string.filter_rules_test_no_match)
                                    } else {
                                        val base =
                                            stringResource(
                                                R.string.filter_rules_test_matched,
                                                matched.name.ifBlank { matched.pattern },
                                                actionLabel(matched.action),
                                            )
                                        val scopeSuffix =
                                            when (matched.scopeType) {
                                                FilterRule.SCOPE_GROUP ->
                                                    " (${groupsById[matched.scopeId]?.name ?: stringResource(R.string.filter_rules_scope_group)})"
                                                FilterRule.SCOPE_FEED ->
                                                    " (${feedsById[matched.scopeId]?.name ?: stringResource(R.string.filter_rules_scope_feed)})"
                                                else -> ""
                                            }
                                        base + scopeSuffix
                                    }
                                Text(
                                    text = previewText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color =
                                        if (matched != null) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                )
                            }
                        }
                    }
                }

                if (uiState.rules.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.filter_rules_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                        )
                    }
                } else {
                    items(uiState.rules, key = { it.id }) { rule ->
                        FilterRuleCard(
                            rule = rule,
                            scopeLabel =
                                when (rule.scopeType) {
                                    FilterRule.SCOPE_GROUP ->
                                        groupsById[rule.scopeId]?.name
                                            ?: stringResource(R.string.filter_rules_scope_group)
                                    FilterRule.SCOPE_FEED ->
                                        feedsById[rule.scopeId]?.name
                                            ?: stringResource(R.string.filter_rules_scope_feed)
                                    else -> stringResource(R.string.filter_rules_scope_global)
                                },
                            onEdit = {
                                editingRule = rule
                                editorVisible = true
                            },
                            onToggle = { enabled -> viewModel.toggleRule(rule.id, enabled) },
                            onDelete = { viewModel.deleteRule(rule.id) },
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        },
    )

    if (editorVisible) {
        FilterRuleEditorDialog(
            initialRule = editingRule,
            accountId = uiState.accountId,
            groups = uiState.groups,
            feeds = uiState.feeds,
            onDismiss = { editorVisible = false },
            onSave = { rule ->
                viewModel.saveRule(rule)
                editorVisible = false
            },
        )
    }
}

@Composable
private fun FilterRuleCard(
    rule: FilterRule,
    scopeLabel: String,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clickable(onClick = onEdit),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rule.name.ifBlank { rule.pattern },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = rule.pattern,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                RYSwitch(activated = rule.isEnabled) {
                    onToggle(!rule.isEnabled)
                }
            }
            Text(
                text =
                    listOf(
                        actionLabel(rule.action),
                        targetLabel(rule.targetField),
                        scopeLabel,
                        if (rule.isRegex) stringResource(R.string.filter_rules_regex) else stringResource(R.string.filter_rules_keyword),
                    ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun FilterRuleEditorDialog(
    initialRule: FilterRule?,
    accountId: Int,
    groups: List<Group>,
    feeds: List<Feed>,
    onDismiss: () -> Unit,
    onSave: (FilterRule) -> Unit,
) {
    var name by remember(initialRule) { mutableStateOf(initialRule?.name.orEmpty()) }
    var pattern by remember(initialRule) { mutableStateOf(initialRule?.pattern.orEmpty()) }
    var isRegex by remember(initialRule) { mutableStateOf(initialRule?.isRegex ?: false) }
    var ignoreCase by remember(initialRule) { mutableStateOf(initialRule?.ignoreCase ?: true) }
    var targetField by remember(initialRule) { mutableIntStateOf(initialRule?.targetField ?: FilterRule.TARGET_TITLE) }
    var scopeType by remember(initialRule) { mutableIntStateOf(initialRule?.scopeType ?: FilterRule.SCOPE_GLOBAL) }
    var scopeId by remember(initialRule) { mutableStateOf(initialRule?.scopeId) }
    var action by remember(initialRule) { mutableIntStateOf(initialRule?.action ?: FilterRule.ACTION_MARK_READ) }
    var scopeDropdownExpanded by remember { mutableStateOf(false) }

    val patternError = remember(pattern, isRegex) { validateFilterRulePattern(pattern, isRegex) }
    val selectedScopeName =
        when (scopeType) {
            FilterRule.SCOPE_GROUP ->
                groups.firstOrNull { it.id == scopeId }?.name ?: stringResource(R.string.filter_rules_select_scope)
            FilterRule.SCOPE_FEED ->
                feeds.firstOrNull { it.id == scopeId }?.name ?: stringResource(R.string.filter_rules_select_scope)
            else -> stringResource(R.string.filter_rules_scope_global)
        }
    val scopeValid = scopeType == FilterRule.SCOPE_GLOBAL || !scopeId.isNullOrBlank()

    RYDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text =
                    stringResource(
                        if (initialRule == null) R.string.filter_rules_add else R.string.filter_rules_edit
                    )
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.filter_rules_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it },
                    label = { Text(stringResource(R.string.filter_rules_pattern)) },
                    placeholder = { Text(stringResource(R.string.filter_rules_pattern_hint)) },
                    isError = pattern.isNotEmpty() && patternError != null,
                    supportingText =
                        if (pattern.isNotEmpty() && patternError != null) {
                            { Text(patternError) }
                        } else {
                            null
                        },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = isRegex,
                        onClick = { isRegex = !isRegex },
                        label = { Text(stringResource(R.string.filter_rules_regex)) },
                    )
                    FilterChip(
                        selected = ignoreCase,
                        onClick = { ignoreCase = !ignoreCase },
                        label = { Text(stringResource(R.string.filter_rules_ignore_case)) },
                    )
                }

                Text(
                    text = stringResource(R.string.filter_rules_action),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        FilterRule.ACTION_MARK_READ,
                        FilterRule.ACTION_HIDE,
                        FilterRule.ACTION_HIGHLIGHT,
                    ).forEach { candidate ->
                        FilterChip(
                            selected = action == candidate,
                            onClick = { action = candidate },
                            label = { Text(actionLabel(candidate)) },
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.filter_rules_target),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        FilterRule.TARGET_TITLE,
                        FilterRule.TARGET_TITLE_AND_CONTENT,
                        FilterRule.TARGET_AUTHOR,
                    ).forEach { candidate ->
                        FilterChip(
                            selected = targetField == candidate,
                            onClick = { targetField = candidate },
                            label = { Text(targetLabel(candidate)) },
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.filter_rules_scope),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = scopeType == FilterRule.SCOPE_GLOBAL,
                        onClick = {
                            scopeType = FilterRule.SCOPE_GLOBAL
                            scopeId = null
                        },
                        label = { Text(stringResource(R.string.filter_rules_scope_global)) },
                    )
                    FilterChip(
                        selected = scopeType == FilterRule.SCOPE_GROUP,
                        onClick = {
                            scopeType = FilterRule.SCOPE_GROUP
                            if (groups.none { it.id == scopeId }) scopeId = groups.firstOrNull()?.id
                        },
                        label = { Text(stringResource(R.string.filter_rules_scope_group)) },
                    )
                    FilterChip(
                        selected = scopeType == FilterRule.SCOPE_FEED,
                        onClick = {
                            scopeType = FilterRule.SCOPE_FEED
                            if (feeds.none { it.id == scopeId }) scopeId = feeds.firstOrNull()?.id
                        },
                        label = { Text(stringResource(R.string.filter_rules_scope_feed)) },
                    )
                }

                if (scopeType != FilterRule.SCOPE_GLOBAL) {
                    Box {
                        OutlinedButton(
                            onClick = { scopeDropdownExpanded = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = selectedScopeName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        DropdownMenu(
                            expanded = scopeDropdownExpanded,
                            onDismissRequest = { scopeDropdownExpanded = false },
                        ) {
                            if (scopeType == FilterRule.SCOPE_GROUP) {
                                groups.forEach { group ->
                                    DropdownMenuItem(
                                        text = { Text(group.name) },
                                        onClick = {
                                            scopeId = group.id
                                            scopeDropdownExpanded = false
                                        },
                                    )
                                }
                            } else {
                                feeds.forEach { feed ->
                                    DropdownMenuItem(
                                        text = { Text(feed.name) },
                                        onClick = {
                                            scopeId = feed.id
                                            scopeDropdownExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = patternError == null && scopeValid,
                onClick = {
                    val base =
                        initialRule ?: FilterRule(
                            accountId = accountId,
                            name = name.trim(),
                            pattern = pattern.trim(),
                        )
                    onSave(
                        base.copy(
                            accountId = accountId,
                            name = name.trim(),
                            pattern = pattern.trim(),
                            isRegex = isRegex,
                            ignoreCase = ignoreCase,
                            targetField = targetField,
                            scopeType = scopeType,
                            scopeId = if (scopeType == FilterRule.SCOPE_GLOBAL) null else scopeId,
                            action = action,
                        )
                    )
                },
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun actionLabel(action: Int): String =
    when (action) {
        FilterRule.ACTION_HIDE -> stringResource(R.string.filter_rules_action_hide)
        FilterRule.ACTION_HIGHLIGHT -> stringResource(R.string.filter_rules_action_highlight)
        else -> stringResource(R.string.filter_rules_action_mark_read)
    }

@Composable
private fun targetLabel(targetField: Int): String =
    when (targetField) {
        FilterRule.TARGET_TITLE_AND_CONTENT -> stringResource(R.string.filter_rules_target_title_content)
        FilterRule.TARGET_AUTHOR -> stringResource(R.string.filter_rules_target_author)
        else -> stringResource(R.string.filter_rules_target_title)
    }
