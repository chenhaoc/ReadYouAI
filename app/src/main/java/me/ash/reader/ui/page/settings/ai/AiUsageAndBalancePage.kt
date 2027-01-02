package me.ash.reader.ui.page.settings.ai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import me.ash.reader.infrastructure.android.LlmPeriodUsage
import me.ash.reader.infrastructure.android.TtsPeriodUsage
import me.ash.reader.infrastructure.android.formatCompactCount
import me.ash.reader.infrastructure.preference.LocalAiApiKey
import me.ash.reader.infrastructure.preference.LocalAiBaseUrl
import me.ash.reader.infrastructure.preference.LocalAzureTtsConfig
import me.ash.reader.infrastructure.preference.LocalSettings
import me.ash.reader.infrastructure.preference.OnlineTtsProvider
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.Tips
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.theme.palette.onLight

private enum class LlmBreakdownTab {
    BY_PROVIDER,
    BY_FEATURE,
    BY_MODEL,
}

private enum class TtsBreakdownTab {
    BY_PROVIDER,
    BY_MODEL,
}

private data class ChartBarItem(
    val key: String,
    val shortLabel: String,
    val value: Long,
    val isFuture: Boolean,
)

@Composable
fun AiUsageAndBalancePage(
    onBack: () -> Unit,
    viewModel: AiUsageAndBalanceViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val aiBaseUrl = LocalAiBaseUrl.current
    val aiApiKey = LocalAiApiKey.current
    val llmRange = viewModel.llmRange.collectAsStateValue()
    val ttsRange = viewModel.ttsRange.collectAsStateValue()
    val llmSummary = viewModel.llmSummary.collectAsStateValue()
    val ttsSummary = viewModel.ttsSummary.collectAsStateValue()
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

    LaunchedEffect(Unit) {
        viewModel.refreshUsage()
    }

    LaunchedEffect(balanceTargets) {
        viewModel.queryMissingKnownBalances(balanceTargets)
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
                    Spacer(modifier = Modifier.height(14.dp))
                }

                item {
                    LlmUsageCard(
                        selectedRange = llmRange,
                        summary = llmSummary,
                        onSelectRange = viewModel::selectLlmRange,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }

                item {
                    AzureTtsUsageCard(
                        selectedRange = ttsRange,
                        summary = ttsSummary,
                        onSelectRange = viewModel::selectTtsRange,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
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
private fun CardTimeRangeSelector(
    selectedRange: AiUsageTimeRange,
    onSelectRange: (AiUsageTimeRange) -> Unit,
) {
    val entries = AiUsageTimeRange.entries
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            entries.forEach { range ->
                val selected = range == selectedRange
                val label =
                    when (range) {
                        AiUsageTimeRange.TODAY -> stringResource(R.string.ai_usage_range_today)
                        AiUsageTimeRange.THIS_WEEK -> stringResource(R.string.ai_usage_range_this_week)
                        AiUsageTimeRange.THIS_MONTH -> stringResource(R.string.ai_usage_range_this_month)
                        AiUsageTimeRange.ALL_TIME -> stringResource(R.string.ai_usage_range_all_time)
                    }
                Box(
                    modifier =
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.surface
                                } else {
                                    Color.Transparent
                                }
                            )
                            .clickable { onSelectRange(range) }
                            .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color =
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LlmUsageCard(
    selectedRange: AiUsageTimeRange,
    summary: AiUsageSummary,
    onSelectRange: (AiUsageTimeRange) -> Unit,
) {
    var selectedPeriodKey by remember(selectedRange) { mutableStateOf<String?>(null) }
    var breakdownTab by remember { mutableStateOf(LlmBreakdownTab.BY_PROVIDER) }

    val selectedPeriod =
        remember(summary.llmSeries, selectedPeriodKey) {
            selectedPeriodKey?.let { key -> summary.llmSeries.firstOrNull { it.key == key } }
        }

    val total = summary.llmTotalTokens
    val inputRatio =
        if (total > 0L) (summary.llmPromptTokens.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val inputPercent = (inputRatio * 100f).toInt()
    val outputPercent = if (total > 0L) (100 - inputPercent).coerceAtLeast(0) else 0

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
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
                if (summary.llmRequestCount > 0L) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.ai_usage_request_count, summary.llmRequestCount),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            CardTimeRangeSelector(
                selectedRange = selectedRange,
                onSelectRange = onSelectRange,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = formatCompactCount(total),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.ai_usage_tokens_unit),
                    modifier = Modifier.padding(bottom = 5.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Input / Output stacked ratio bar
            StackedRatioBar(
                firstRatio = inputRatio,
                hasData = total > 0L,
                firstColor = MaterialTheme.colorScheme.primary,
                secondColor = MaterialTheme.colorScheme.tertiary,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RatioLegendDot(
                    color = MaterialTheme.colorScheme.primary,
                    text =
                        if (total > 0L) {
                            stringResource(
                                R.string.ai_usage_input_with_pct,
                                formatCompactCount(summary.llmPromptTokens),
                                inputPercent,
                            )
                        } else {
                            stringResource(R.string.ai_usage_input_only, "0")
                        },
                )
                RatioLegendDot(
                    color = MaterialTheme.colorScheme.tertiary,
                    text =
                        if (total > 0L) {
                            stringResource(
                                R.string.ai_usage_output_with_pct,
                                formatCompactCount(summary.llmCompletionTokens),
                                outputPercent,
                            )
                        } else {
                            stringResource(R.string.ai_usage_output_only, "0")
                        },
                )
            }

            if (summary.llmEstimatedRequestCount > 0L) {
                Spacer(modifier = Modifier.height(6.dp))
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
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))

                // Compact 3-tab breakdown switch: By Provider | By Feature | By Model
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        LlmBreakdownTab.entries.forEach { tab ->
                            val selected = breakdownTab == tab
                            val label =
                                when (tab) {
                                    LlmBreakdownTab.BY_PROVIDER ->
                                        stringResource(R.string.ai_usage_by_provider)
                                    LlmBreakdownTab.BY_FEATURE ->
                                        stringResource(R.string.ai_usage_by_feature)
                                    LlmBreakdownTab.BY_MODEL ->
                                        stringResource(R.string.ai_usage_by_model)
                                }
                            Box(
                                modifier =
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (selected) {
                                                MaterialTheme.colorScheme.surface
                                            } else {
                                                Color.Transparent
                                            }
                                        )
                                        .clickable { breakdownTab = tab }
                                        .padding(vertical = 6.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color =
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                when (breakdownTab) {
                    LlmBreakdownTab.BY_PROVIDER -> {
                        val denom = summary.llmTotalTokens.coerceAtLeast(1L)
                        summary.byProvider.take(8).forEach { item ->
                            val ratio = (item.totalTokens.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                            ProportionalBreakdownRow(
                                label = llmProviderDisplayName(item.provider),
                                valueText =
                                    stringResource(
                                        R.string.ai_usage_breakdown_value,
                                        formatCompactCount(item.totalTokens),
                                        item.requestCount,
                                    ),
                                ratio = ratio,
                                barColor = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }

                    LlmBreakdownTab.BY_FEATURE -> {
                        val denom = summary.llmTotalTokens.coerceAtLeast(1L)
                        summary.byFeature.forEach { item ->
                            val ratio = (item.totalTokens.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                            ProportionalBreakdownRow(
                                label = featureDisplayName(item.feature),
                                valueText =
                                    stringResource(
                                        R.string.ai_usage_breakdown_value,
                                        formatCompactCount(item.totalTokens),
                                        item.requestCount,
                                    ),
                                ratio = ratio,
                                barColor = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    LlmBreakdownTab.BY_MODEL -> {
                        val denom = summary.llmTotalTokens.coerceAtLeast(1L)
                        summary.byModel.take(8).forEach { item ->
                            val ratio = (item.totalTokens.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                            ProportionalBreakdownRow(
                                label = item.model,
                                valueText =
                                    stringResource(
                                        R.string.ai_usage_breakdown_value,
                                        formatCompactCount(item.totalTokens),
                                        item.requestCount,
                                    ),
                                ratio = ratio,
                                barColor = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }

            if (selectedRange != AiUsageTimeRange.TODAY && summary.llmSeries.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))

                val chartTitle =
                    if (selectedRange == AiUsageTimeRange.ALL_TIME) {
                        stringResource(R.string.ai_usage_monthly_trend)
                    } else {
                        stringResource(R.string.ai_usage_daily_trend)
                    }
                val maxVal = summary.llmSeries.maxOfOrNull { it.totalTokens } ?: 0L

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = chartTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text =
                            if (maxVal > 0L) {
                                stringResource(
                                    R.string.ai_usage_peak_hint,
                                    formatCompactCount(maxVal),
                                )
                            } else {
                                stringResource(R.string.ai_usage_tap_bar_hint)
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                UsageBarChart(
                    bars =
                        summary.llmSeries.map {
                            ChartBarItem(
                                key = it.key,
                                shortLabel = it.shortLabel,
                                value = it.totalTokens,
                                isFuture = it.isFuture,
                            )
                        },
                    selectedKey = selectedPeriodKey,
                    barColor = MaterialTheme.colorScheme.primary,
                    onSelectBar = { key ->
                        selectedPeriodKey = if (selectedPeriodKey == key) null else key
                    },
                )

                AnimatedVisibility(
                    visible = selectedPeriod != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    selectedPeriod?.let { period ->
                        Column {
                            Spacer(modifier = Modifier.height(10.dp))
                            LlmPeriodDetailPanel(
                                period = period,
                                isMonthly = selectedRange == AiUsageTimeRange.ALL_TIME,
                                onClose = { selectedPeriodKey = null },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LlmPeriodDetailPanel(
    period: LlmPeriodUsage,
    isMonthly: Boolean,
    onClose: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text =
                            if (isMonthly) {
                                stringResource(R.string.ai_usage_month_detail_title, period.fullLabel)
                            } else {
                                stringResource(R.string.ai_usage_day_detail_title, period.fullLabel)
                            },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (period.totalTokens > 0L) {
                        Text(
                            text =
                                stringResource(
                                    R.string.ai_usage_detail_summary_line,
                                    formatCompactCount(period.totalTokens),
                                    period.requestCount,
                                    formatCompactCount(period.promptTokens),
                                    formatCompactCount(period.completionTokens),
                                ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.close),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (period.totalTokens == 0L) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.ai_usage_period_no_records),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val denom = period.totalTokens.coerceAtLeast(1L)
                if (period.byProvider.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_by_provider),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    period.byProvider.take(5).forEach { item ->
                        CompactKeyValueRow(
                            label = llmProviderDisplayName(item.provider),
                            valueText =
                                stringResource(
                                    R.string.ai_usage_breakdown_value,
                                    formatCompactCount(item.totalTokens),
                                    item.requestCount,
                                ),
                        )
                    }
                }
                if (period.byFeature.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_by_feature),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    period.byFeature.forEach { item ->
                        ProportionalBreakdownRow(
                            label = featureDisplayName(item.feature),
                            valueText =
                                stringResource(
                                    R.string.ai_usage_breakdown_value,
                                    formatCompactCount(item.totalTokens),
                                    item.requestCount,
                                ),
                            ratio = (item.totalTokens.toFloat() / denom.toFloat()).coerceIn(0f, 1f),
                            barColor = MaterialTheme.colorScheme.primary,
                            compact = true,
                        )
                    }
                }

                if (period.byModel.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_by_model),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    period.byModel.take(5).forEach { item ->
                        CompactKeyValueRow(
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

                if (isMonthly && period.subDays.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_month_daily_breakdown),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val maxDay = period.subDays.maxOfOrNull { it.totalTokens }?.coerceAtLeast(1L) ?: 1L
                    period.subDays.forEach { day ->
                        ProportionalBreakdownRow(
                            label = day.dateKey.takeLast(5),
                            valueText =
                                stringResource(
                                    R.string.ai_usage_breakdown_value,
                                    formatCompactCount(day.totalTokens),
                                    day.requestCount,
                                ),
                            ratio = (day.totalTokens.toFloat() / maxDay.toFloat()).coerceIn(0f, 1f),
                            barColor = MaterialTheme.colorScheme.tertiary,
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AzureTtsUsageCard(
    selectedRange: AiUsageTimeRange,
    summary: AiUsageSummary,
    onSelectRange: (AiUsageTimeRange) -> Unit,
) {
    val ttsConfig = LocalAzureTtsConfig.current
    val showAzureQuotaBanner = ttsConfig.provider == OnlineTtsProvider.AZURE
    var selectedPeriodKey by remember(selectedRange) { mutableStateOf<String?>(null) }
    var ttsBreakdownTab by remember { mutableStateOf(TtsBreakdownTab.BY_PROVIDER) }
    val selectedPeriod =
        remember(summary.ttsSeries, selectedPeriodKey) {
            selectedPeriodKey?.let { key -> summary.ttsSeries.firstOrNull { it.key == key } }
        }

    val monthlyPercent =
        (summary.azureMonthlyCharsUsed.toDouble() / AZURE_F0_MONTHLY_FREE_CHARS.toDouble() * 100.0)
            .coerceIn(0.0, 999.9)
    val remainingChars = (AZURE_F0_MONTHLY_FREE_CHARS - summary.azureMonthlyCharsUsed).coerceAtLeast(0L)
    val progressColor =
        when {
            summary.azureMonthlyQuotaProgress >= 0.9f -> MaterialTheme.colorScheme.error
            summary.azureMonthlyQuotaProgress >= 0.7f -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.primary
        }

    val totalEffectiveChars = summary.ttsSynthesizedChars + summary.ttsCacheSavedChars
    val cloudRatio =
        if (totalEffectiveChars > 0L) {
            (summary.ttsSynthesizedChars.toFloat() / totalEffectiveChars.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    val cloudPercent = (cloudRatio * 100f).toInt()
    val cacheHitRatioPercent = if (totalEffectiveChars > 0L) (100 - cloudPercent).coerceAtLeast(0) else 0
    val totalTtsRequests = summary.ttsRequestCount + summary.ttsCacheHitCount

    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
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
                if (totalTtsRequests > 0L) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.ai_usage_request_count, totalTtsRequests),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            CardTimeRangeSelector(
                selectedRange = selectedRange,
                onSelectRange = onSelectRange,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = formatCompactCount(totalEffectiveChars),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.ai_usage_chars_unit),
                    modifier = Modifier.padding(bottom = 5.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Cloud synthesized / Local cache saved stacked ratio bar
            StackedRatioBar(
                firstRatio = cloudRatio,
                hasData = totalEffectiveChars > 0L,
                firstColor = MaterialTheme.colorScheme.primary,
                secondColor = MaterialTheme.colorScheme.tertiary,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RatioLegendDot(
                    color = MaterialTheme.colorScheme.primary,
                    text =
                        if (totalEffectiveChars > 0L) {
                            stringResource(
                                R.string.ai_usage_tts_synthesized_with_pct,
                                formatCompactCount(summary.ttsSynthesizedChars),
                                cloudPercent,
                            )
                        } else {
                            stringResource(R.string.ai_usage_tts_synthesized_only, "0")
                        },
                )
                RatioLegendDot(
                    color = MaterialTheme.colorScheme.tertiary,
                    text =
                        if (totalEffectiveChars > 0L) {
                            stringResource(
                                R.string.ai_usage_tts_cache_with_pct,
                                formatCompactCount(summary.ttsCacheSavedChars),
                                cacheHitRatioPercent,
                            )
                        } else {
                            stringResource(R.string.ai_usage_tts_cache_only, "0")
                        },
                )
            }

            if (showAzureQuotaBanner) {
                Spacer(modifier = Modifier.height(12.dp))

                // Fixed natural-month F0 quota banner
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.ai_usage_azure_monthly_quota),
                                style = MaterialTheme.typography.labelMedium,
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
                                style = MaterialTheme.typography.labelMedium,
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
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text =
                                stringResource(
                                    R.string.ai_usage_azure_monthly_remaining,
                                    formatCompactCount(remainingChars),
                                ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (summary.ttsByProvider.isEmpty() && summary.ttsByModel.isEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.ai_usage_tts_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        TtsBreakdownTab.entries.forEach { tab ->
                            val selected = ttsBreakdownTab == tab
                            val label =
                                when (tab) {
                                    TtsBreakdownTab.BY_PROVIDER ->
                                        stringResource(R.string.ai_usage_by_provider)
                                    TtsBreakdownTab.BY_MODEL ->
                                        stringResource(R.string.ai_usage_by_model)
                                }
                            Box(
                                modifier =
                                    Modifier.weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (selected) {
                                                MaterialTheme.colorScheme.surface
                                            } else {
                                                Color.Transparent
                                            }
                                        )
                                        .clickable { ttsBreakdownTab = tab }
                                        .padding(vertical = 6.dp, horizontal = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color =
                                        if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                val useEffectiveForRatio = summary.ttsSynthesizedChars <= 0L
                val denom =
                    if (useEffectiveForRatio) {
                        totalEffectiveChars.coerceAtLeast(1L)
                    } else {
                        summary.ttsSynthesizedChars.coerceAtLeast(1L)
                    }
                when (ttsBreakdownTab) {
                    TtsBreakdownTab.BY_PROVIDER -> {
                        summary.ttsByProvider.forEach { item ->
                            val numerator =
                                if (useEffectiveForRatio) item.totalEffectiveChars else item.synthesizedChars
                            val ratio = (numerator.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                            val valueText =
                                if (item.synthesizedChars > 0L || item.cacheSavedChars <= 0L) {
                                    stringResource(
                                        R.string.ai_usage_tts_chars_value,
                                        formatCompactCount(item.synthesizedChars),
                                        item.requestCount,
                                    )
                                } else {
                                    stringResource(
                                        R.string.ai_usage_tts_cache_value,
                                        formatCompactCount(item.cacheSavedChars),
                                        item.cacheHitCount,
                                    )
                                }
                            ProportionalBreakdownRow(
                                label = ttsProviderDisplayName(item.providerId),
                                valueText = valueText,
                                ratio = ratio,
                                barColor = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }

                    TtsBreakdownTab.BY_MODEL -> {
                        summary.ttsByModel.take(8).forEach { item ->
                            val numerator =
                                if (useEffectiveForRatio) item.totalEffectiveChars else item.synthesizedChars
                            val ratio = (numerator.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
                            val valueText =
                                if (item.synthesizedChars > 0L || item.cacheSavedChars <= 0L) {
                                    stringResource(
                                        R.string.ai_usage_tts_chars_value,
                                        formatCompactCount(item.synthesizedChars),
                                        item.requestCount,
                                    )
                                } else {
                                    stringResource(
                                        R.string.ai_usage_tts_cache_value,
                                        formatCompactCount(item.cacheSavedChars),
                                        item.cacheHitCount,
                                    )
                                }
                            ProportionalBreakdownRow(
                                label = item.model,
                                valueText = valueText,
                                ratio = ratio,
                                barColor = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }

            if (selectedRange != AiUsageTimeRange.TODAY && summary.ttsSeries.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(12.dp))

                val chartTitle =
                    if (selectedRange == AiUsageTimeRange.ALL_TIME) {
                        stringResource(R.string.ai_usage_monthly_trend)
                    } else {
                        stringResource(R.string.ai_usage_daily_trend)
                    }
                val maxChars = summary.ttsSeries.maxOfOrNull { it.synthesizedChars } ?: 0L
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = chartTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text =
                            if (maxChars > 0L) {
                                stringResource(
                                    R.string.ai_usage_peak_chars_hint,
                                    formatCompactCount(maxChars),
                                )
                            } else {
                                stringResource(R.string.ai_usage_tap_bar_hint)
                            },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                UsageBarChart(
                    bars =
                        summary.ttsSeries.map {
                            ChartBarItem(
                                key = it.key,
                                shortLabel = it.shortLabel,
                                value = it.synthesizedChars,
                                isFuture = it.isFuture,
                            )
                        },
                    selectedKey = selectedPeriodKey,
                    barColor = MaterialTheme.colorScheme.primary,
                    onSelectBar = { key ->
                        selectedPeriodKey = if (selectedPeriodKey == key) null else key
                    },
                )

                AnimatedVisibility(
                    visible = selectedPeriod != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    selectedPeriod?.let { period ->
                        Column {
                            Spacer(modifier = Modifier.height(10.dp))
                            TtsPeriodDetailPanel(
                                period = period,
                                isMonthly = selectedRange == AiUsageTimeRange.ALL_TIME,
                                onClose = { selectedPeriodKey = null },
                            )
                        }
                    }
                }
            }

            if (showAzureQuotaBanner) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.ai_usage_tts_quota_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun llmProviderDisplayName(provider: String): String =
    when (provider.trim().lowercase()) {
        "" -> stringResource(R.string.ai_usage_provider_legacy)
        "deepseek" -> "DeepSeek"
        "openai" -> "OpenAI"
        "xiaomi_mimo" -> stringResource(R.string.ai_usage_provider_xiaomi_mimo)
        "siliconflow" -> stringResource(R.string.ai_usage_provider_siliconflow)
        "dashscope" -> stringResource(R.string.ai_usage_provider_dashscope)
        "volcengine" -> stringResource(R.string.ai_usage_provider_volcengine)
        "openrouter" -> "OpenRouter"
        "gemini" -> "Gemini"
        "minimax" -> "MiniMax"
        "zhipu" -> stringResource(R.string.ai_usage_provider_zhipu)
        "moonshot" -> "Moonshot"
        "anthropic" -> "Anthropic"
        else -> provider
    }

@Composable
private fun ttsProviderDisplayName(providerId: String): String =
    when (providerId) {
        OnlineTtsProvider.AZURE.id -> stringResource(R.string.online_tts_provider_azure)
        OnlineTtsProvider.OPENAI_COMPATIBLE.id -> stringResource(R.string.online_tts_provider_openai)
        OnlineTtsProvider.MINIMAX.id -> stringResource(R.string.online_tts_provider_minimax)
        OnlineTtsProvider.GEMINI.id -> stringResource(R.string.online_tts_provider_gemini)
        OnlineTtsProvider.ELEVENLABS.id -> stringResource(R.string.online_tts_provider_elevenlabs)
        OnlineTtsProvider.XIAOMI_MIMO.id -> stringResource(R.string.online_tts_provider_xiaomi_mimo)
        else -> providerId
    }

@Composable
private fun TtsPeriodDetailPanel(
    period: TtsPeriodUsage,
    isMonthly: Boolean,
    onClose: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                        if (isMonthly) {
                            stringResource(R.string.ai_usage_month_detail_title, period.fullLabel)
                        } else {
                            stringResource(R.string.ai_usage_day_detail_title, period.fullLabel)
                        },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.close),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (period.synthesizedChars == 0L && period.cacheSavedChars == 0L) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.ai_usage_period_no_records),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
                CompactKeyValueRow(
                    label = stringResource(R.string.ai_usage_tts_synthesized_label),
                    valueText =
                        stringResource(
                            R.string.ai_usage_tts_chars_value,
                            formatCompactCount(period.synthesizedChars),
                            period.requestCount,
                        ),
                )
                CompactKeyValueRow(
                    label = stringResource(R.string.ai_usage_tts_cache_saved_label),
                    valueText =
                        stringResource(
                            R.string.ai_usage_tts_cache_value,
                            formatCompactCount(period.cacheSavedChars),
                            period.cacheHitCount,
                        ),
                )

                if (period.byProvider.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_tts_by_provider),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    period.byProvider.forEach { item ->
                        val valueText =
                            if (item.synthesizedChars > 0L || item.cacheSavedChars <= 0L) {
                                stringResource(
                                    R.string.ai_usage_tts_chars_value,
                                    formatCompactCount(item.synthesizedChars),
                                    item.requestCount,
                                )
                            } else {
                                stringResource(
                                    R.string.ai_usage_tts_cache_value,
                                    formatCompactCount(item.cacheSavedChars),
                                    item.cacheHitCount,
                                )
                            }
                        CompactKeyValueRow(
                            label = ttsProviderDisplayName(item.providerId),
                            valueText = valueText,
                        )
                    }
                }

                if (isMonthly && period.subDays.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ai_usage_month_daily_breakdown),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val maxDay = period.subDays.maxOfOrNull { it.synthesizedChars }?.coerceAtLeast(1L) ?: 1L
                    period.subDays.forEach { day ->
                        ProportionalBreakdownRow(
                            label = day.dateKey.takeLast(5),
                            valueText =
                                stringResource(
                                    R.string.ai_usage_tts_chars_value,
                                    formatCompactCount(day.synthesizedChars),
                                    day.requestCount,
                                ),
                            ratio = (day.synthesizedChars.toFloat() / maxDay.toFloat()).coerceIn(0f, 1f),
                            barColor = MaterialTheme.colorScheme.tertiary,
                            compact = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageBarChart(
    bars: List<ChartBarItem>,
    selectedKey: String?,
    barColor: Color,
    onSelectBar: (String) -> Unit,
) {
    val maxVal = bars.maxOfOrNull { it.value } ?: 0L

    if (bars.size <= 8) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEach { bar ->
                BarColumnItem(
                    modifier = Modifier.weight(1f),
                    bar = bar,
                    maxVal = maxVal,
                    selected = bar.key == selectedKey,
                    barColor = barColor,
                    onClick = { onSelectBar(bar.key) },
                )
            }
        }
    } else {
        val listState = rememberLazyListState()
        val scrollKey = bars.firstOrNull()?.key to bars.lastOrNull()?.key
        LaunchedEffect(scrollKey) {
            if (bars.isNotEmpty()) {
                listState.scrollToItem(bars.lastIndex)
            }
        }
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(bars, key = { it.key }) { bar ->
                BarColumnItem(
                    modifier = Modifier.width(48.dp),
                    bar = bar,
                    maxVal = maxVal,
                    selected = bar.key == selectedKey,
                    barColor = barColor,
                    onClick = { onSelectBar(bar.key) },
                )
            }
        }
    }
}

@Composable
private fun BarColumnItem(
    modifier: Modifier,
    bar: ChartBarItem,
    maxVal: Long,
    selected: Boolean,
    barColor: Color,
    onClick: () -> Unit,
) {
    val fraction =
        if (maxVal > 0L && bar.value > 0L) {
            (bar.value.toFloat() / maxVal.toFloat()).coerceIn(0.08f, 1f)
        } else {
            0f
        }
    val fillColor =
        when {
            bar.value == 0L -> Color.Transparent
            selected -> barColor
            else -> barColor.copy(alpha = 0.42f)
        }
    val trackColor =
        if (bar.isFuture) {
            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
        }

    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (selected) barColor.copy(alpha = 0.10f) else Color.Transparent
                )
                .clickable(enabled = !bar.isFuture, onClick = onClick)
                .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = if (selected && bar.value > 0L) formatCompactCount(bar.value) else "",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = barColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.height(16.dp),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Box(
            modifier =
                Modifier.width(16.dp)
                    .height(84.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(trackColor),
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (fraction > 0f) {
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .fillMaxHeight(fraction)
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(fillColor)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = bar.shortLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color =
                when {
                    selected -> barColor
                    bar.isFuture -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StackedRatioBar(
    firstRatio: Float,
    hasData: Boolean,
    firstColor: Color,
    secondColor: Color,
) {
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        if (hasData) {
            Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                val clampedFirst = firstRatio.coerceIn(0.02f, 0.98f)
                val clampedSecond = (1f - clampedFirst).coerceAtLeast(0.02f)
                if (firstRatio > 0f) {
                    Box(
                        modifier =
                            Modifier.weight(clampedFirst)
                                .fillMaxHeight()
                                .background(firstColor)
                    )
                }
                if (firstRatio < 1f) {
                    Box(
                        modifier =
                            Modifier.weight(clampedSecond)
                                .fillMaxHeight()
                                .background(secondColor)
                    )
                }
            }
        }
    }
}

@Composable
private fun RatioLegendDot(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier.size(8.dp).clip(CircleShape).background(color)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProportionalBreakdownRow(
    label: String,
    valueText: String,
    ratio: Float,
    barColor: Color,
    compact: Boolean = false,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = if (compact) 4.dp else 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style =
                    if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = valueText,
                style =
                    if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .height(if (compact) 4.dp else 5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            Box(
                modifier =
                    Modifier.fillMaxWidth(ratio.coerceIn(0.03f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(3.dp))
                        .background(barColor.copy(alpha = 0.75f)),
            )
        }
    }
}

@Composable
private fun CompactKeyValueRow(
    label: String,
    valueText: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
        shape = RoundedCornerShape(22.dp),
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
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = res.primaryBalanceText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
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
private fun featureDisplayName(feature: AiUsageFeature): String =
    when (feature) {
        AiUsageFeature.SUMMARY -> stringResource(R.string.ai_scene_summary)
        AiUsageFeature.TRANSLATION -> stringResource(R.string.ai_scene_translation)
        AiUsageFeature.CHAT -> stringResource(R.string.ai_scene_chat)
        AiUsageFeature.DAILY_BRIEF -> stringResource(R.string.ai_scene_daily_brief)
        AiUsageFeature.COMMUTE_BRIEF -> stringResource(R.string.ai_scene_commute_brief)
    }
