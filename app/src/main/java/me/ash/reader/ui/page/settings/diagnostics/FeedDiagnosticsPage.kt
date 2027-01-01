package me.ash.reader.ui.page.settings.diagnostics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import java.util.Locale
import me.ash.reader.R
import me.ash.reader.domain.service.FeedDiagnosticCategory
import me.ash.reader.domain.service.FeedDiagnosticItem
import me.ash.reader.ui.component.FeedIcon
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.Tips
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun FeedDiagnosticsPage(
    onBack: () -> Unit,
    onOpenFeedFlow: () -> Unit,
    viewModel: FeedDiagnosticsViewModel = hiltViewModel(),
) {
    val uiState = viewModel.uiState.collectAsStateValue()
    val report = uiState.report
    val visibleItems = uiState.visibleItems

    LaunchedEffect(viewModel) {
        viewModel.refresh()
    }

    val headerDesc =
        if (uiState.isLoading && report.totalFeeds == 0) {
            stringResource(R.string.feed_diag_loading)
        } else {
            stringResource(
                R.string.feed_diag_summary_desc,
                report.totalFeeds,
                report.highVolumeCount,
                report.staleCount,
                report.syncErrorCount,
            )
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
                imageVector = Icons.Outlined.Refresh,
                contentDescription = stringResource(R.string.feed_diag_refresh),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = viewModel::refresh,
            )
        },
        content = {
            Column(modifier = Modifier.fillMaxSize()) {
                DisplayText(
                    text = stringResource(R.string.feed_diagnostics),
                    desc = headerDesc,
                )
                if (uiState.isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)
                    )
                }

                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FeedDiagnosticCategory.entries.forEach { category ->
                        val count =
                            when (category) {
                                FeedDiagnosticCategory.ALL -> report.totalFeeds
                                FeedDiagnosticCategory.HIGH_VOLUME -> report.highVolumeCount
                                FeedDiagnosticCategory.LOW_ENGAGEMENT -> report.lowEngagementCount
                                FeedDiagnosticCategory.HIGH_VALUE -> report.highValueCount
                                FeedDiagnosticCategory.STALE -> report.staleCount
                                FeedDiagnosticCategory.SYNC_ERROR -> report.syncErrorCount
                            }
                        FilterChip(
                            selected = uiState.selectedCategory == category,
                            onClick = { viewModel.selectCategory(category) },
                            label = { Text("${categoryLabel(category)} ($count)") },
                        )
                    }
                }

                if (
                    uiState.selectedCategory == FeedDiagnosticCategory.SYNC_ERROR &&
                        report.syncErrorCount > 0
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = viewModel::clearSyncErrors) {
                            Text(text = stringResource(R.string.feed_diag_clear_sync_errors))
                        }
                    }
                }

                if (!uiState.isLoading && visibleItems.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.feed_diag_empty_category),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(visibleItems, key = { it.feed.id }) { item ->
                            FeedDiagnosticCard(
                                item = item,
                                onClick = {
                                    viewModel.focusFeedInFlow(item.feed)
                                    onOpenFeedFlow()
                                },
                            )
                        }
                        item {
                            Tips(text = stringResource(R.string.feed_diag_safety_tips))
                            Spacer(modifier = Modifier.height(16.dp))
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedDiagnosticCard(
    item: FeedDiagnosticItem,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FeedIcon(
                    feedName = item.feed.name,
                    iconUrl = item.feed.icon,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.feed.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.groupName.isNotBlank()) {
                        Text(
                            text = item.groupName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Diagnostic status badges
            val hasBadges =
                item.hasSyncError ||
                    item.isHighVolume ||
                    item.isHighValueGem ||
                    item.isLowEngagementOrLowValue ||
                    item.isStale
            if (hasBadges) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (item.hasSyncError) {
                        DiagnosticBadge(
                            text =
                                stringResource(
                                    R.string.feed_diag_badge_sync_error,
                                    item.syncError?.consecutiveFailures ?: 1,
                                ),
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    if (item.isHighVolume) {
                        DiagnosticBadge(
                            text = stringResource(R.string.feed_diag_badge_high_volume),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                    if (item.isHighValueGem && item.avgValueScore != null) {
                        DiagnosticBadge(
                            text =
                                stringResource(
                                    R.string.feed_diag_badge_high_value,
                                    String.format(Locale.US, "%.1f", item.avgValueScore),
                                ),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (item.isLowEngagementOrLowValue) {
                        DiagnosticBadge(
                            text = stringResource(R.string.feed_diag_badge_low_engagement),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (item.isStale) {
                        val staleText =
                            if (item.daysSinceLastArticle != null) {
                                stringResource(
                                    R.string.feed_diag_badge_stale_days,
                                    item.daysSinceLastArticle,
                                )
                            } else {
                                stringResource(R.string.feed_diag_badge_no_articles)
                            }
                        DiagnosticBadge(
                            text = staleText,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Metrics line
            val readRateText =
                item.readRate30d?.let { "${(it * 100).toInt()}%" } ?: "-"
            val avgPerDayText = String.format(Locale.US, "%.1f", item.avgPerDay7d)
            val baseMetrics =
                stringResource(
                    R.string.feed_diag_metrics_line,
                    item.recent30dCount,
                    avgPerDayText,
                    item.unreadArticles,
                    readRateText,
                )
            val scoreMetrics =
                if (item.scoredCount > 0 && item.avgValueScore != null) {
                    " · " +
                        stringResource(
                            R.string.feed_diag_score_line,
                            String.format(Locale.US, "%.1f", item.avgValueScore),
                            item.scoredCount,
                        )
                } else {
                    ""
                }
            Text(
                text = baseMetrics + scoreMetrics,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Sync error detail banner
            val errorMsg = item.syncError?.lastErrorMessage
            if (!errorMsg.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                ) {
                    Text(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        text = errorMsg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = containerColor,
    ) {
        Text(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
        )
    }
}

@Composable
private fun categoryLabel(category: FeedDiagnosticCategory): String =
    when (category) {
        FeedDiagnosticCategory.ALL -> stringResource(R.string.feed_diag_cat_all)
        FeedDiagnosticCategory.HIGH_VOLUME -> stringResource(R.string.feed_diag_cat_high_volume)
        FeedDiagnosticCategory.LOW_ENGAGEMENT -> stringResource(R.string.feed_diag_cat_low_engagement)
        FeedDiagnosticCategory.HIGH_VALUE -> stringResource(R.string.feed_diag_cat_high_value)
        FeedDiagnosticCategory.STALE -> stringResource(R.string.feed_diag_cat_stale)
        FeedDiagnosticCategory.SYNC_ERROR -> stringResource(R.string.feed_diag_cat_sync_error)
    }
