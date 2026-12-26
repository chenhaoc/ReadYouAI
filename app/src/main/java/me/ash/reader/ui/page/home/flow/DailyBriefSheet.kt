package me.ash.reader.ui.page.home.flow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import me.ash.reader.R
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefSourceArticle
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.service.DailyBriefUiState
import me.ash.reader.ui.component.base.consumeBottomSheetUpwardOverscroll

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyBriefSheet(
    uiState: DailyBriefUiState,
    onRegenerate: () -> Unit,
    onPlayTts: (DailyBriefRecord) -> Unit,
    onCopyMarkdown: (DailyBriefRecord) -> Unit,
    onShareMarkdown: (DailyBriefRecord) -> Unit,
    onExportObsidian: (DailyBriefRecord) -> Unit,
    onOpenArticle: (DailyBriefSourceArticle) -> Unit,
    onSelectDate: ((ArticleDateJumpItem) -> Unit)? = null,
) {
    val context = LocalContext.current
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.daily_brief_title, uiState.dateLabel),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val record = uiState.record
                val metaText =
                    if (record != null) {
                        val timeStr =
                            remember(record.generatedAtMillis) {
                                SimpleDateFormat("HH:mm", Locale.getDefault())
                                    .format(Date(record.generatedAtMillis))
                            }
                        stringResource(
                            R.string.daily_brief_meta,
                            record.scopeLabel,
                            record.analyzedArticleCount,
                            record.totalArticleCount,
                            timeStr,
                        )
                    } else {
                        uiState.scopeLabel
                    }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (uiState.availableDates.size > 1 && onSelectDate != null) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = uiState.availableDates,
                    key = { "${it.date.time}-${it.articleOffset}" },
                ) { dateItem ->
                    val itemDayKey = remember(dateItem.date) { formatDailyBriefDayKey(dateItem.date) }
                    val isSelected = itemDayKey == uiState.dayKey
                    val isCached = itemDayKey in uiState.cachedDayKeys
                    val chipLabel = remember(dateItem.date) { dateItem.date.toShortBriefDateLabel(context) }
                    FilterChip(
                        selected = isSelected,
                        onClick = { if (!isSelected) onSelectDate(dateItem) },
                        leadingIcon =
                            if (isCached) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            } else {
                                null
                            },
                        label = { Text(text = chipLabel, maxLines = 1) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        val record = uiState.record
        if (record != null && !uiState.isLoading && uiState.newArticleDelta > 0) {
            Surface(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clickable(onClick = onRegenerate),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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
        if (record != null && !uiState.isLoading) {
            var isExportMenuExpanded by remember { mutableStateOf(false) }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { onPlayTts(record) }) {
                    Icon(
                        imageVector = Icons.Outlined.Headphones,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.daily_brief_listen))
                }
                Box {
                    OutlinedButton(onClick = { isExportMenuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.daily_brief_export))
                    }
                    DropdownMenu(
                        expanded = isExportMenuExpanded,
                        onDismissRequest = { isExportMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.export_to_obsidian)) },
                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) },
                            onClick = {
                                isExportMenuExpanded = false
                                onExportObsidian(record)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.export_markdown_share)) },
                            leadingIcon = { Icon(Icons.Outlined.Share, null) },
                            onClick = {
                                isExportMenuExpanded = false
                                onShareMarkdown(record)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.copy)) },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                            onClick = {
                                isExportMenuExpanded = false
                                onCopyMarkdown(record)
                            },
                        )
                    }
                }
                OutlinedButton(onClick = onRegenerate) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.daily_brief_regenerate))
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Spacer(modifier = Modifier.height(12.dp))

        when {
            uiState.isLoading -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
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
            uiState.error != null -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = uiState.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = onRegenerate) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.daily_brief_retry))
                    }
                }
            }
            record != null -> {
                val sourceById =
                    remember(record.sourceArticles) {
                        record.sourceArticles.associateBy { it.articleId }
                    }
                LazyColumn(
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(max = 520.dp)
                            .consumeBottomSheetUpwardOverscroll(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (record.headline.isNotBlank()) {
                        item(key = "headline") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = record.headline,
                                    modifier = Modifier.padding(14.dp),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }

                    if (record.topics.isNotEmpty()) {
                        itemsIndexed(
                            items = record.topics,
                            key = { index, topic -> "topic-$index-${topic.title}" },
                        ) { index, topic ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                        ) {
                                            Text(
                                                text = "${index + 1}",
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        if (!topic.category.isNullOrBlank()) {
                                            Text(
                                                text = topic.category,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    Text(
                                        text = topic.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (topic.summary.isNotBlank()) {
                                        Text(
                                            text = topic.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    val refs = topic.articleIds.mapNotNull(sourceById::get)
                                    if (refs.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            refs.forEach { src ->
                                                AssistChip(
                                                    onClick = { onOpenArticle(src) },
                                                    label = {
                                                        Text(
                                                            text = "${src.feedName} · ${src.title}",
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            style = MaterialTheme.typography.labelSmall,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (!record.rawFallbackMarkdown.isNullOrBlank()) {
                        item(key = "fallback") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = record.rawFallbackMarkdown,
                                    modifier = Modifier.padding(14.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Date.toShortBriefDateLabel(context: android.content.Context): String {
    val todayKey = formatDailyBriefDayKey(Date())
    val yesterdayKey =
        formatDailyBriefDayKey(
            Calendar.getInstance().apply {
                time = Date()
                add(Calendar.DAY_OF_MONTH, -1)
            }.time
        )
    return when (formatDailyBriefDayKey(this)) {
        todayKey -> context.getString(R.string.today)
        yesterdayKey -> context.getString(R.string.yesterday)
        else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(this)
    }
}
