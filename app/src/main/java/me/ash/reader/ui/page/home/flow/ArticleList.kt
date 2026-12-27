package me.ash.reader.ui.page.home.flow

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import java.util.Date
import me.ash.reader.domain.data.Diff
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.repository.formatDailyBriefDayKey

@Suppress("FunctionName")
@OptIn(ExperimentalFoundationApi::class)
fun LazyListScope.ArticleList(
    pagingItems: LazyPagingItems<ArticleFlowItem>,
    diffMap: Map<String, Diff>,
    isShowFeedIcon: Boolean,
    isShowStickyHeader: Boolean,
    articleListTonalElevation: Int,
    isSwipeEnabled: () -> Boolean = { false },
    isMenuEnabled: Boolean = true,
    onClick: (ArticleWithFeed, Int) -> Unit = { _, _ -> },
    onToggleStarred: (ArticleWithFeed) -> Unit = {},
    onToggleRead: (ArticleWithFeed) -> Unit = {},
    onMarkAboveAsRead: ((ArticleWithFeed) -> Unit)? = null,
    onMarkBelowAsRead: ((ArticleWithFeed) -> Unit)? = null,
    onShare: ((ArticleWithFeed) -> Unit)? = null,
    onAddToPlaylist: ((ArticleWithFeed) -> Unit)? = null,
    onPlayNow: ((ArticleWithFeed) -> Unit)? = null,
    cachedDailyBriefDayKeys: Set<String> = emptySet(),
    generatingDailyBriefByDayKey: Map<String, Int> = emptyMap(),
    onOpenDateDailyBrief: ((Date) -> Unit)? = null,
) {
    // https://issuetracker.google.com/issues/193785330
    // FIXME: Using sticky header with paging-compose need to iterate through the entire list
    //  to figure out where to add sticky headers, which significantly impacts the performance
    if (!isShowStickyHeader) {
        items(
            count = pagingItems.itemCount,
            key = pagingItems.itemKey(::key),
            contentType = pagingItems.itemContentType(::contentType),
        ) { index ->
            when (val item = pagingItems[index]) {
                is ArticleFlowItem.Article -> {
                    val article = item.articleWithFeed.article
                    SwipeableArticleItem(
                        articleWithFeed = item.articleWithFeed,
                        isUnread = diffMap[article.id]?.isUnread ?: article.isUnread,
                        articleListTonalElevation = articleListTonalElevation,
                        onClick = { onClick(it, index) },
                        isSwipeEnabled = isSwipeEnabled,
                        isMenuEnabled = isMenuEnabled,
                        onToggleStarred = onToggleStarred,
                        onToggleRead = onToggleRead,
                        onMarkAboveAsRead =
                            if (index == 1) null
                            else onMarkAboveAsRead, // index == 0 -> ArticleFlowItem.Date
                        onMarkBelowAsRead =
                            if (index == pagingItems.itemCount - 1) null else onMarkBelowAsRead,
                        onShare = onShare,
                        onAddToPlaylist = onAddToPlaylist,
                        onPlayNow = onPlayNow,
                    )
                }

                is ArticleFlowItem.Date -> {
                    if (item.showSpacer) {
                        Spacer(modifier = Modifier.height(32.dp))
                    }
                    val dateObj = item.rawDate
                    val dayKey = dateObj?.let(::formatDailyBriefDayKey)
                    val hasCachedBrief = dayKey != null && dayKey in cachedDailyBriefDayKeys
                    val generatingArticleCount = dayKey?.let(generatingDailyBriefByDayKey::get)
                    StickyHeader(
                        dateString = item.date,
                        isShowFeedIcon = isShowFeedIcon,
                        articleListTonalElevation = articleListTonalElevation,
                        hasCachedDailyBrief = hasCachedBrief,
                        isGeneratingDailyBrief = generatingArticleCount != null,
                        generatingDailyBriefArticleCount = generatingArticleCount ?: 0,
                        onDailyBriefClick =
                            if (dateObj != null && onOpenDateDailyBrief != null) {
                                { onOpenDateDailyBrief(dateObj) }
                            } else {
                                null
                            },
                    )
                }

                else -> {}
            }
        }
    } else {
        for (index in 0 until pagingItems.itemCount) {
            when (val item = pagingItems.peek(index)) {
                is ArticleFlowItem.Article -> {
                    item(key = key(item), contentType = contentType(item)) {
                        val article = item.articleWithFeed.article
                        SwipeableArticleItem(
                            articleWithFeed = item.articleWithFeed,
                            isUnread = diffMap[article.id]?.isUnread ?: article.isUnread,
                            articleListTonalElevation = articleListTonalElevation,
                            onClick = { onClick(it, index) },
                            isSwipeEnabled = isSwipeEnabled,
                            isMenuEnabled = isMenuEnabled,
                            onToggleStarred = onToggleStarred,
                            onToggleRead = onToggleRead,
                            onMarkAboveAsRead =
                                if (index == 1) null
                                else onMarkAboveAsRead, // index == 0 -> ArticleFlowItem.Date
                            onMarkBelowAsRead =
                                if (index == pagingItems.itemCount - 1) null else onMarkBelowAsRead,
                            onShare = onShare,
                            onAddToPlaylist = onAddToPlaylist,
                            onPlayNow = onPlayNow,
                        )
                    }
                }

                is ArticleFlowItem.Date -> {
                    if (item.showSpacer) {
                        item(
                            key = "date_spacer_${item.date}",
                            contentType = CONTENT_TYPE_DATE_SPACER,
                        ) {
                            Spacer(modifier = Modifier.height(32.dp))
                        }
                    }
                    stickyHeader(key = key(item), contentType = contentType(item)) {
                        val dateObj = item.rawDate
                        val dayKey = dateObj?.let(::formatDailyBriefDayKey)
                        val hasCachedBrief = dayKey != null && dayKey in cachedDailyBriefDayKeys
                        val generatingArticleCount = dayKey?.let(generatingDailyBriefByDayKey::get)
                        StickyHeader(
                            dateString = item.date,
                            isShowFeedIcon = isShowFeedIcon,
                            articleListTonalElevation = articleListTonalElevation,
                            hasCachedDailyBrief = hasCachedBrief,
                            isGeneratingDailyBrief = generatingArticleCount != null,
                            generatingDailyBriefArticleCount = generatingArticleCount ?: 0,
                            onDailyBriefClick =
                                if (dateObj != null && onOpenDateDailyBrief != null) {
                                    { onOpenDateDailyBrief(dateObj) }
                                } else {
                                    null
                                },
                        )
                    }
                }

                else -> {}
            }
        }
    }
}

private fun key(item: ArticleFlowItem): String {
    return when (item) {
        is ArticleFlowItem.Article -> item.articleWithFeed.article.id
        is ArticleFlowItem.Date -> item.date
    }
}

private fun contentType(item: ArticleFlowItem): Int {
    return when (item) {
        is ArticleFlowItem.Article -> CONTENT_TYPE_ARTICLE
        is ArticleFlowItem.Date -> CONTENT_TYPE_DATE_HEADER
    }
}

const val CONTENT_TYPE_ARTICLE = 1
const val CONTENT_TYPE_DATE_HEADER = 2
const val CONTENT_TYPE_DATE_SPACER = 3
