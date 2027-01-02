package me.ash.reader.domain.service

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.filter.FilterRule
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.ArticleFilterStateUpdate
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FilterRuleDao
import me.ash.reader.infrastructure.di.DefaultDispatcher

private const val FILTER_RULE_SCAN_BATCH_SIZE = 500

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
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) {
    suspend fun applyRules(
        accountId: Int,
        rssRepository: AbstractRssRepository,
        rescanAll: Boolean = false,
    ): FilterRuleApplyResult =
        withContext(defaultDispatcher) {
            val enabledRules = filterRuleDao.queryEnabledByAccountId(accountId)
            if (!rescanAll && enabledRules.isEmpty()) {
                return@withContext FilterRuleApplyResult()
            }

            val compiledRules = compileFilterRules(enabledRules)
            val needsContent =
                compiledRules.any { it.rule.targetField == FilterRule.TARGET_TITLE_AND_CONTENT }
            val feedGroupMap = feedDao.queryAll(accountId).associate { it.id to it.groupId }

            var markedReadCount = 0
            var hiddenCount = 0
            var highlightedCount = 0
            var restoredCount = 0
            val newlyMarkedReadIds = mutableSetOf<String>()
            val pendingUpdates = mutableListOf<ArticleFilterStateUpdate>()

            fun processCandidate(
                id: String,
                feedId: String,
                title: String,
                shortDescription: String,
                rawDescription: String,
                author: String?,
                isUnread: Boolean,
                isStarred: Boolean,
                isHidden: Boolean,
                highlightLabel: String?,
            ) {
                val decision =
                    evaluateCompiledFilterRules(
                        title = title,
                        shortDescription = shortDescription,
                        rawDescription = rawDescription,
                        author = author,
                        feedId = feedId,
                        groupId = feedGroupMap[feedId],
                        compiledRules = compiledRules,
                    )

                val canMute = !isStarred
                val nextIsHidden = canMute && decision.shouldHide
                val nextHighlightLabel = decision.highlightLabel
                val nextIsUnread =
                    if (canMute && isUnread && decision.shouldMarkRead) {
                        false
                    } else {
                        isUnread
                    }

                if (
                    nextIsUnread != isUnread ||
                        nextIsHidden != isHidden ||
                        nextHighlightLabel != highlightLabel
                ) {
                    pendingUpdates +=
                        ArticleFilterStateUpdate(
                            articleId = id,
                            forceMarkRead = canMute && isUnread && decision.shouldMarkRead,
                            isHidden = nextIsHidden,
                            highlightLabel = nextHighlightLabel,
                        )
                    if (isUnread && !nextIsUnread) {
                        markedReadCount += 1
                        newlyMarkedReadIds += id
                    }
                    if (!isHidden && nextIsHidden) {
                        hiddenCount += 1
                    }
                    if (isHidden && !nextIsHidden) {
                        restoredCount += 1
                    }
                    if (highlightLabel != nextHighlightLabel && nextHighlightLabel != null) {
                        highlightedCount += 1
                    }
                }
            }

            var afterId = ""
            if (needsContent) {
                while (true) {
                    val batch =
                        if (rescanAll) {
                            articleDao.queryAllFullArticlesForFilterRulesBatch(
                                accountId = accountId,
                                afterId = afterId,
                                limit = FILTER_RULE_SCAN_BATCH_SIZE,
                            )
                        } else {
                            articleDao.queryFullArticlesForFilterRulesBatch(
                                accountId = accountId,
                                afterId = afterId,
                                limit = FILTER_RULE_SCAN_BATCH_SIZE,
                            )
                        }
                    if (batch.isEmpty()) break
                    for (article in batch) {
                        processCandidate(
                            id = article.id,
                            feedId = article.feedId,
                            title = article.title,
                            shortDescription = article.shortDescription,
                            rawDescription = article.rawDescription,
                            author = article.author,
                            isUnread = article.isUnread,
                            isStarred = article.isStarred,
                            isHidden = article.isHidden,
                            highlightLabel = article.highlightLabel,
                        )
                    }
                    afterId = batch.last().id
                    if (batch.size < FILTER_RULE_SCAN_BATCH_SIZE) break
                }
            } else {
                while (true) {
                    val batch =
                        if (rescanAll) {
                            articleDao.queryAllLightArticlesForFilterRulesBatch(
                                accountId = accountId,
                                afterId = afterId,
                                limit = FILTER_RULE_SCAN_BATCH_SIZE,
                            )
                        } else {
                            articleDao.queryLightArticlesForFilterRulesBatch(
                                accountId = accountId,
                                afterId = afterId,
                                limit = FILTER_RULE_SCAN_BATCH_SIZE,
                            )
                        }
                    if (batch.isEmpty()) break
                    for (article in batch) {
                        processCandidate(
                            id = article.id,
                            feedId = article.feedId,
                            title = article.title,
                            shortDescription = "",
                            rawDescription = "",
                            author = article.author,
                            isUnread = article.isUnread,
                            isStarred = article.isStarred,
                            isHidden = article.isHidden,
                            highlightLabel = article.highlightLabel,
                        )
                    }
                    afterId = batch.last().id
                    if (batch.size < FILTER_RULE_SCAN_BATCH_SIZE) break
                }
            }

            if (pendingUpdates.isNotEmpty()) {
                articleDao.updateArticleFilterStates(pendingUpdates)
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

            FilterRuleApplyResult(
                markedReadCount = markedReadCount,
                hiddenCount = hiddenCount,
                highlightedCount = highlightedCount,
                restoredCount = restoredCount,
            )
        }
}
