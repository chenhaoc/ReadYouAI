package me.ash.reader.ui.page.home.flow

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.domain.data.Diff
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.preference.LocalReadingTraditionalChineseConversion
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import me.ash.reader.ui.component.FeedIcon

@Composable
fun FlowTopicClusterFooter(
    primaryArticle: ArticleWithFeed,
    foldedMembers: List<FlowClusterMember>,
    diffMap: Map<String, Diff>,
    isShowFeedIcon: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onMarkClusterRead: () -> Unit,
    onClickMember: (ArticleWithFeed, Int) -> Unit,
    onToggleMemberRead: (ArticleWithFeed) -> Unit,
) {
    if (foldedMembers.isEmpty()) return

    val hasUnreadInCluster =
        (diffMap[primaryArticle.article.id]?.isUnread ?: primaryArticle.article.isUnread) ||
            foldedMembers.any { member ->
                diffMap[member.articleWithFeed.article.id]?.isUnread
                    ?: member.articleWithFeed.article.isUnread
            }
    val isChinese = Locale.getDefault().language.startsWith("zh", ignoreCase = true)
    val separator = if (isChinese) "、" else ", "
    val distinctFeedNames = foldedMembers.map { it.articleWithFeed.feed.name.trim() }.filter { it.isNotEmpty() }.distinct()
    val feedSummary =
        distinctFeedNames.take(3).joinToString(separator) +
            if (distinctFeedNames.size > 3) "…" else ""

    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).clickable(onClick = onToggleExpand).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Layers,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text =
                            stringResource(
                                R.string.flow_cluster_more_sources,
                                foldedMembers.size,
                                feedSummary,
                            ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector =
                            if (isExpanded) {
                                Icons.Rounded.KeyboardArrowUp
                            } else {
                                Icons.Rounded.KeyboardArrowDown
                            },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (hasUnreadInCluster) {
                    IconButton(
                        onClick = onMarkClusterRead,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DoneAll,
                            contentDescription = stringResource(R.string.flow_cluster_mark_all_read),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        AnimatedVisibility(visible = isExpanded) {
            Surface(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(start = 24.dp, end = 16.dp, bottom = 8.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                Column {
                    foldedMembers.forEachIndexed { idx, member ->
                        val awf = member.articleWithFeed
                        val isUnread = diffMap[awf.article.id]?.isUnread ?: awf.article.isUnread
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable { onClickMember(awf, member.pagingIndex) }
                                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f).alpha(if (isUnread) 1f else 0.5f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (isShowFeedIcon) {
                                        FeedIcon(
                                            feedName = awf.feed.name,
                                            iconUrl = awf.feed.icon,
                                            size = 16.dp,
                                        )
                                    }
                                    Text(
                                        text = awf.feed.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (!awf.article.dateString.isNullOrBlank()) {
                                        Text(
                                            text = awf.article.dateString!!,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Text(
                                    text = rememberClusterMemberDisplayTitle(awf),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onToggleMemberRead(awf) },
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
                                            if (isUnread) R.string.mark_as_read
                                            else R.string.mark_as_unread
                                        ),
                                    tint =
                                        if (isUnread) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        if (idx != foldedMembers.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberClusterMemberDisplayTitle(awf: ArticleWithFeed): String {
    val feed = awf.feed
    val article = awf.article
    val conversionMode = LocalReadingTraditionalChineseConversion.current
    val translationPreview =
        remember(feed.isTranslationEnabled, article.translationBlocksZh, article.title, article.shortDescription) {
            if (feed.isTranslationEnabled) {
                resolveTranslatedListPreview(
                    translationBlocks = article.translationBlocksZh,
                    fallbackTitle = article.title,
                    fallbackDescription = article.shortDescription,
                )
            } else {
                ArticleListTranslationPreview(
                    title = article.title,
                    shortDescription = article.shortDescription,
                )
            }
        }
    val needsConversion =
        conversionMode != TraditionalChineseConversionPreference.Off &&
            !translationPreview.isTitleTranslated
    val cachedShouldConvert =
        remember(conversionMode, feed.name, article.title, article.shortDescription, needsConversion) {
            if (needsConversion) {
                TraditionalChineseConverter.peekShouldConvert(
                    article.title,
                    article.shortDescription,
                    feed.name,
                )
            } else {
                false
            }
        }
    val initialTitle =
        remember(cachedShouldConvert, conversionMode, translationPreview) {
            if (cachedShouldConvert == true) {
                TraditionalChineseConverter.convertPlainTextForced(
                    translationPreview.title,
                    conversionMode,
                )
            } else {
                translationPreview.title
            }
        }
    if (!needsConversion || cachedShouldConvert != null) {
        return initialTitle
    }
    val convertedTitle by
        produceState(
            initialValue = initialTitle,
            keys =
                arrayOf(
                    conversionMode,
                    feed.name,
                    article.title,
                    article.shortDescription,
                    translationPreview,
                ),
        ) {
            value =
                withContext(Dispatchers.Default) {
                    if (
                        TraditionalChineseConverter.shouldConvert(
                            article.title,
                            article.shortDescription,
                            feed.name,
                        )
                    ) {
                        TraditionalChineseConverter.convertPlainTextForced(
                            translationPreview.title,
                            conversionMode,
                        )
                    } else {
                        translationPreview.title
                    }
                }
        }
    return convertedTitle
}
