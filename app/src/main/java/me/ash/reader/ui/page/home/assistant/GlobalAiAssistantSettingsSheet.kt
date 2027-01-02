package me.ash.reader.ui.page.home.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.page.home.reading.AI_VALUE_SCORE_TEMPLATES
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_VALUE_SCORE_CRITERIA

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun GlobalAiAssistantSettingsSheet(
    maxContextArticles: Int,
    autoExpandScope: Boolean,
    autoDeepReadFollowUp: Boolean,
    customQuickPrompts: List<GlobalAiQuickPrompt>,
    initialCriteria: String,
    onSelectMaxArticles: (Int) -> Unit,
    onToggleAutoExpandScope: () -> Unit,
    onToggleAutoDeepReadFollowUp: () -> Unit,
    onAddQuickPrompt: (String, GlobalAiScope?) -> Unit,
    onRemoveQuickPrompt: (String) -> Unit,
    onResetQuickPrompts: () -> Unit,
    onSaveCriteria: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var criteriaDraft by remember(initialCriteria) { mutableStateOf(initialCriteria) }
    var newPromptDraft by remember { mutableStateOf("") }
    var newPromptScope by remember { mutableStateOf<GlobalAiScope?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.global_ai_settings_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            // Section 1: Retrieval & Context
            SettingsSectionCard(title = stringResource(R.string.global_ai_settings_retrieval_section)) {
                Text(
                    text = stringResource(R.string.global_ai_max_articles_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GLOBAL_AI_MAX_ARTICLES_OPTIONS.forEach { option ->
                        FilterChip(
                            selected = maxContextArticles == option,
                            onClick = { onSelectMaxArticles(option) },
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

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(10.dp))

                SettingsSwitchRow(
                    title = stringResource(R.string.global_ai_auto_expand_title),
                    desc = stringResource(R.string.global_ai_auto_expand_desc),
                    checked = autoExpandScope,
                    onToggle = onToggleAutoExpandScope,
                )
                Spacer(modifier = Modifier.height(12.dp))
                SettingsSwitchRow(
                    title = stringResource(R.string.global_ai_auto_deep_read_title),
                    desc = stringResource(R.string.global_ai_auto_deep_read_desc),
                    checked = autoDeepReadFollowUp,
                    onToggle = onToggleAutoDeepReadFollowUp,
                )
            }

            // Section 2: Custom Quick Prompts
            SettingsSectionCard(
                title = stringResource(R.string.global_ai_custom_prompts_section),
                trailing = {
                    if (customQuickPrompts.isNotEmpty()) {
                        TextButton(onClick = onResetQuickPrompts) {
                            Text(text = stringResource(R.string.ai_daily_brief_prompt_reset))
                        }
                    }
                },
            ) {
                Text(
                    text = stringResource(R.string.global_ai_custom_prompts_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))

                if (customQuickPrompts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        customQuickPrompts.forEach { item ->
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                            ) {
                                Row(
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.prompt,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        item.scope?.let { boundScope ->
                                            Text(
                                                text = assistantScopeLabel(boundScope),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onRemoveQuickPrompt(item.id) }) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = stringResource(R.string.delete),
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                val atPromptLimit = customQuickPrompts.size >= 12
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newPromptDraft,
                        onValueChange = { newPromptDraft = it },
                        modifier = Modifier.weight(1f),
                        enabled = !atPromptLimit,
                        placeholder = {
                            Text(stringResource(R.string.global_ai_custom_prompt_placeholder))
                        },
                        supportingText = {
                            Text("${customQuickPrompts.size}/12")
                        },
                        singleLine = true,
                    )
                    FilledTonalIconButton(
                        enabled = !atPromptLimit && newPromptDraft.isNotBlank(),
                        onClick = {
                            onAddQuickPrompt(newPromptDraft, newPromptScope)
                            newPromptDraft = ""
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.add),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilterChip(
                        selected = newPromptScope == null,
                        onClick = { newPromptScope = null },
                        label = { Text(stringResource(R.string.global_ai_prompt_scope_current)) },
                    )
                    GlobalAiScope.entries.forEach { scopeOption ->
                        FilterChip(
                            selected = newPromptScope == scopeOption,
                            onClick = { newPromptScope = scopeOption },
                            label = { Text(assistantScopeLabel(scopeOption)) },
                        )
                    }
                }
            }

            // Section 3: Focus Topics & Value Scoring Criteria
            SettingsSectionCard(
                title = stringResource(R.string.ai_value_score_criteria),
                trailing = {
                    TextButton(onClick = { criteriaDraft = DEFAULT_AI_VALUE_SCORE_CRITERIA }) {
                        Text(text = stringResource(R.string.ai_daily_brief_prompt_reset))
                    }
                },
            ) {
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
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = criteriaDraft,
                    onValueChange = { criteriaDraft = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                    placeholder = { Text(text = stringResource(R.string.ai_value_score_criteria_hint)) },
                    minLines = 4,
                    maxLines = 8,
                )
                Spacer(modifier = Modifier.height(6.dp))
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
                    Button(
                        onClick = {
                            onSaveCriteria(criteriaDraft)
                            onDismiss()
                        }
                    ) {
                        Text(text = stringResource(R.string.save))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                trailing?.invoke()
            }
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    desc: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RYSwitch(activated = checked) { onToggle() }
    }
}
