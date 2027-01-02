package me.ash.reader.ui.page.settings.ai

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.util.Locale
import me.ash.reader.R
import me.ash.reader.domain.service.AiBalanceProviderType
import me.ash.reader.domain.service.AiBalanceQueryResult
import me.ash.reader.domain.service.detectAiBalanceProvider
import me.ash.reader.infrastructure.android.AZURE_F0_MONTHLY_FREE_CHARS
import me.ash.reader.infrastructure.android.AiUsageFeature
import me.ash.reader.infrastructure.android.AiUsageSummary
import me.ash.reader.infrastructure.android.AiUsageTimeRange
import me.ash.reader.infrastructure.android.formatCompactCount
import me.ash.reader.infrastructure.preference.LocalAiApiKey
import me.ash.reader.infrastructure.preference.LocalAiBaseUrl
import me.ash.reader.infrastructure.preference.LocalSettings
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.Tips
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun AiUsageAndBalancePage(
    onBack: () -> Unit,
    viewModel: AiUsageAndBalanceViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val aiBaseUrl = LocalAiBaseUrl.current
    val aiApiKey = LocalAiApiKey.current
    val selectedRange = viewModel.selectedRange.collectAsStateValue()
    val summary = viewModel.summary.collectAsStateValue()
    val balanceStates = viewModel.balanceStates.collectAsStateValue()

    var clearConfirmDialogVisible by remember { mutableStateOf(false) }

    val defaultAccountLabel = stringResource(R.string.ai_usage_default_account)
    val balanceTargets =
        remember(settings.aiConfigPresets, aiBaseUrl.value, aiApiKey.value, defaultAccountLabel) {
            buildBalanceQueryTargets(
                presets = settings.aiConfigPresets,
                fallbackBaseUrl = aiBaseUrl.value,
                fallbackApiKey = aiApiKey.value,
                fallbackName = defaultAccountLabel,
            )
        }

    // Automatically query supported providers once on entry so balances are immediately visible
    LaunchedEffect(balanceTargets) {
        val autoTargets =
            balanceTargets.filter {
                detectAiBalanceProvider(it.baseUrl) != AiBalanceProviderType.UNSUPPORTED
            }
        if (autoTargets.isNotEmpty()) {
            viewModel.queryAllBalances(autoTargets)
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
        actions = {
            FeedbackIconButton(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.ai_usage_clear_action),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = { clearConfirmDialogVisible = true },
            )
        },
        content = {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item {
                    DisplayText(
                        text = stringResource(R.string.ai_usage_and_balance_title),
                        desc = stringResource(R.string.ai_usage_and_balance_desc),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                item {
                    TimeRangeSelector(
                        selectedRange = selectedRange,
                        onSelectRange = viewModel::selectRange,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                item {
                    LlmUsageCard(summary = summary)
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    AzureTtsUsageCard(summary = summary)
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    ProviderBalanceCard(
                        targets = balanceTargets,
                        balanceStates = balanceStates,
                        onQueryAll = { viewModel.queryAllBalances(balanceTargets) },
                        onQueryOne = { viewModel.queryBalance(it) },
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                item {
                    Tips(text = stringResource(R.string.ai_usage_balance_tips))
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        },
    )

    RYDialog(
        visible = clearConfirmDialogVisible,
        onDismissRequest = { clearConfirmDialogVisible = false },
        title = { Text(text = stringResource(R.string.ai_usage_clear_title)) },
        text = { Text(text = stringResource(R.string.ai_usage_clear_confirm)) },
        confirmButton = {
            TextButton(
                onClick = {
                    clearConfirmDialogVisible = false
                    viewModel.clearAllUsage {
                        context.showToast(context.getString(R.string.ai_usage_cleared_toast))
                    }
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { clearConfirmDialogVisible = false }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun TimeRangeSelector(
    selectedRange: AiUsageTimeRange,
    onSelectRange: (AiUsageTimeRange) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AiUsageTimeRange.entries.forEach { range ->
            val label =
                when (range) {
                    AiUsageTimeRange.TODAY -> stringResource(R.string.ai_usage_range_today)
                    AiUsageTimeRange.THIS_MONTH -> stringResource(R.string.ai_usage_range_this_month)
                    AiUsageTimeRange.ALL_TIME -> stringResource(R.string.ai_usage_range_all_time)
                }
            FilterChip(
                selected = selectedRange == range,
                onClick = { onSelectRange(range) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
private fun LlmUsageCard(summary: AiUsageSummary) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.ai_usage_llm_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        text = formatCompactCount(summary.llmTotalTokens),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.ai_usage_total_tokens_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.ai_usage_request_count, summary.llmRequestCount),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text =
                            stringResource(
                                R.string.ai_usage_input_output_line,
                                formatCompactCount(summary.llmPromptTokens),
                                formatCompactCount(summary.llmCompletionTokens),
                            ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (summary.llmEstimatedRequestCount > 0L) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text =
                        stringResource(
                            R.string.ai_usage_estimated_note,
                            summary.llmEstimatedRequestCount,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (summary.byFeature.isEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.ai_usage_llm_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.ai_usage_by_feature),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                summary.byFeature.forEach { item ->
                    UsageBreakdownRow(
                        label = featureDisplayName(item.feature),
                        valueText =
                            stringResource(
                                R.string.ai_usage_breakdown_value,
                                formatCompactCount(item.totalTokens),
                                item.requestCount,
                            ),
                    )
                }

                if (summary.byModel.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_by_model),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    summary.byModel.take(8).forEach { item ->
                        UsageBreakdownRow(
                            label = item.model,
                            valueText =
                                stringResource(
                                    R.string.ai_usage_breakdown_value,
                                    formatCompactCount(item.totalTokens),
                                    item.requestCount,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AzureTtsUsageCard(summary: AiUsageSummary) {
    val monthlyPercent =
        (summary.azureMonthlyCharsUsed.toDouble() / AZURE_F0_MONTHLY_FREE_CHARS.toDouble() * 100.0)
            .coerceIn(0.0, 999.9)
    val progressColor =
        when {
            summary.azureMonthlyQuotaProgress >= 0.9f -> MaterialTheme.colorScheme.error
            summary.azureMonthlyQuotaProgress >= 0.7f -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.primary
        }

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.ai_usage_tts_section),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ai_usage_azure_monthly_quota),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text =
                        stringResource(
                            R.string.ai_usage_azure_monthly_progress_text,
                            formatCompactCount(summary.azureMonthlyCharsUsed),
                            formatCompactCount(AZURE_F0_MONTHLY_FREE_CHARS),
                            String.format(Locale.US, "%.1f", monthlyPercent),
                        ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = progressColor,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            LinearProgressIndicator(
                progress = { summary.azureMonthlyQuotaProgress },
                modifier =
                    Modifier.fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                color = progressColor,
            )

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(10.dp))

            UsageBreakdownRow(
                label = stringResource(R.string.ai_usage_tts_synthesized_label),
                valueText =
                    stringResource(
                        R.string.ai_usage_tts_chars_value,
                        formatCompactCount(summary.ttsSynthesizedChars),
                        summary.ttsRequestCount,
                    ),
            )
            UsageBreakdownRow(
                label = stringResource(R.string.ai_usage_tts_cache_saved_label),
                valueText =
                    stringResource(
                        R.string.ai_usage_tts_cache_value,
                        formatCompactCount(summary.ttsCacheSavedChars),
                        summary.ttsCacheHitCount,
                    ),
            )

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.ai_usage_tts_quota_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ProviderBalanceCard(
    targets: List<BalanceQueryTarget>,
    balanceStates: Map<String, PresetBalanceUiState>,
    onQueryAll: () -> Unit,
    onQueryOne: (BalanceQueryTarget) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(20.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.AccountBalanceWallet,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_balance_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (targets.isNotEmpty()) {
                    TextButton(onClick = onQueryAll) {
                        Text(text = stringResource(R.string.ai_usage_query_all_balances))
                    }
                }
            }

            if (targets.isEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ai_usage_balance_no_config),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
                targets.forEachIndexed { index, target ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                    BalanceTargetRow(
                        target = target,
                        state = balanceStates[target.key] ?: PresetBalanceUiState.Idle,
                        onRefresh = { onQueryOne(target) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BalanceTargetRow(
    target: BalanceQueryTarget,
    state: PresetBalanceUiState,
    onRefresh: () -> Unit,
) {
    val providerType = remember(target.baseUrl) { detectAiBalanceProvider(target.baseUrl) }
    val isKnownUnsupported = providerType == AiBalanceProviderType.UNSUPPORTED

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = target.displayName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when (state) {
                PresetBalanceUiState.Idle -> {
                    Text(
                        text =
                            if (isKnownUnsupported) {
                                stringResource(R.string.ai_usage_balance_unsupported)
                            } else {
                                stringResource(R.string.ai_usage_balance_tap_to_query)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                PresetBalanceUiState.Loading -> {
                    Text(
                        text = stringResource(R.string.ai_usage_balance_querying),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is PresetBalanceUiState.Result -> {
                    when (val res = state.result) {
                        is AiBalanceQueryResult.Available -> {
                            Text(
                                text =
                                    listOfNotNull(res.providerLabel, res.detailText)
                                        .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        is AiBalanceQueryResult.Unsupported -> {
                            Text(
                                text =
                                    stringResource(
                                        R.string.ai_usage_balance_unsupported_with_host,
                                        res.providerLabel,
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        is AiBalanceQueryResult.Failed -> {
                            Text(
                                text =
                                    stringResource(
                                        R.string.ai_usage_balance_failed,
                                        res.reason,
                                    ),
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

        Spacer(modifier = Modifier.width(8.dp))

        when (state) {
            PresetBalanceUiState.Loading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            }

            is PresetBalanceUiState.Result -> {
                val res = state.result
                if (res is AiBalanceQueryResult.Available) {
                    Text(
                        text = res.primaryBalanceText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (!isKnownUnsupported) {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.ai_usage_query_balance),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            PresetBalanceUiState.Idle -> {
                if (!isKnownUnsupported) {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.ai_usage_query_balance),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageBreakdownRow(
    label: String,
    valueText: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = valueText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun featureDisplayName(feature: AiUsageFeature): String =
    when (feature) {
        AiUsageFeature.SUMMARY -> stringResource(R.string.ai_scene_summary)
        AiUsageFeature.TRANSLATION -> stringResource(R.string.ai_scene_translation)
        AiUsageFeature.CHAT -> stringResource(R.string.ai_scene_chat)
        AiUsageFeature.DAILY_BRIEF -> stringResource(R.string.ai_scene_daily_brief)
        AiUsageFeature.COMMUTE_BRIEF -> stringResource(R.string.ai_scene_commute_brief)
    }
