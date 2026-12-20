package me.ash.reader.domain.service

import javax.inject.Inject
import javax.inject.Singleton
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FilterRuleDao

data class FilterRuleApplyResult(
    val markedReadCount: Int = 0,
    val hiddenCount: Int = 0,
    val highlightedCount: Int = 0,
    val restoredCount: Int = 0,
)

@Singleton
class ArticleFilterRuleService
@Inject
constructor(
    private val filterRuleDao: FilterRuleDao,
    private val articleDao: ArticleDao,
    private val feedDao: FeedDao,
) {
    suspend fun applyRules(
        accountId: Int,
        rssRepository: AbstractRssRepository,
        rescanAll: Boolean = false,
    ): FilterRuleApplyResult {
        val enabledRules = filterRuleDao.queryEnabledByAccountId(accountId)
        if (!rescanAll && enabledRules.isEmpty()) {
            return FilterRuleApplyResult()
        }

        val feedGroupMap = feedDao.queryAll(accountId).associate { it.id to it.groupId }
        val candidates = articleDao.queryArticlesForFilterRules(accountId)
        if (candidates.isEmpty()) {
            return FilterRuleApplyResult()
        }

        var markedReadCount = 0
        var hiddenCount = 0
        var highlightedCount = 0
        var restoredCount = 0
        val newlyMarkedReadIds = mutableSetOf<String>()

        for (article in candidates) {
            val decision =
                evaluateFilterRules(
                    title = article.title,
                    shortDescription = article.shortDescription,
                    rawDescription = article.rawDescription,
                    author = article.author,
                    feedId = article.feedId,
                    groupId = feedGroupMap[article.feedId],
                    rules = enabledRules,
                )

            val canMute = !article.isStarred
            val nextIsHidden = canMute && decision.shouldHide
            val nextHighlightLabel = decision.highlightLabel
            val nextIsUnread =
                if (canMute && article.isUnread && decision.shouldMarkRead) {
                    false
                } else {
                    article.isUnread
                }

            if (
                nextIsUnread != article.isUnread ||
                    nextIsHidden != article.isHidden ||
                    nextHighlightLabel != article.highlightLabel
            ) {
                articleDao.updateArticleFilterState(
                    articleId = article.id,
                    isUnread = nextIsUnread,
                    isHidden = nextIsHidden,
                    highlightLabel = nextHighlightLabel,
                )
                if (article.isUnread && !nextIsUnread) {
                    markedReadCount += 1
                    newlyMarkedReadIds += article.id
                }
                if (!article.isHidden && nextIsHidden) {
                    hiddenCount += 1
                }
                if (article.isHidden && !nextIsHidden) {
                    restoredCount += 1
                }
                if (article.highlightLabel != nextHighlightLabel && nextHighlightLabel != null) {
                    highlightedCount += 1
                }
            }
        }

        if (newlyMarkedReadIds.isNotEmpty()) {
            runCatching {
                rssRepository.syncReadStatus(
                    articleIds = newlyMarkedReadIds,
                    isUnread = false,
                    accountId = accountId,
                )
            }
        }

        return FilterRuleApplyResult(
            markedReadCount = markedReadCount,
            hiddenCount = hiddenCount,
            highlightedCount = highlightedCount,
            restoredCount = restoredCount,
        )
    }
}
