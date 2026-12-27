package me.ash.reader.ui.page.home.flow

import java.util.Date
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.ui.page.home.reading.ArticleContentBlock
import me.ash.reader.ui.page.home.reading.ArticleContentBlockType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleListTranslationSupportTest {

    @Test
    fun buildListTranslationTargetIdsKeepsVisibleArticlesAheadOfPrefetchWindow() {
        val targetIds =
            buildListTranslationTargetIds(
                visibleArticleIds = listOf("a2", "a3"),
                subsequentArticleIds = listOf("a4", "a5", "a6", "a7", "a8"),
                prefetchCount = 4,
            )

        assertEquals(listOf("a2", "a3", "a4", "a5", "a6", "a7"), targetIds)
    }

    @Test
    fun buildListTranslationTargetIdsWaitsUntilVisibleArticlesAreKnown() {
        val targetIds =
            buildListTranslationTargetIds(
                visibleArticleIds = emptyList(),
                subsequentArticleIds = listOf("a1", "a2", "a3"),
            )

        assertEquals(emptyList<String>(), targetIds)
    }

    @Test
    fun translatedListPreviewUsesDedicatedTitleAndFirstParagraphAsSummary() {
        val preview =
            resolveTranslatedListPreview(
                translationBlocks =
                    """
                    [
                      {"id":"heading_1","translatedText":"导语标题"},
                      {"id":"paragraph_1","translatedText":"第一段摘要"},
                      {"id":"list_title","translatedText":"中文标题"},
                      {"id":"p2","translatedText":"第二段摘要"}
                    ]
                    """.trimIndent(),
                fallbackTitle = "Original Title",
                fallbackDescription = "Original Description",
            )

        assertEquals("中文标题", preview.title)
        assertEquals("第一段摘要", preview.shortDescription)
        assertEquals(true, preview.isTitleTranslated)
        assertEquals(true, preview.isShortDescriptionTranslated)
    }

    @Test
    fun translatedListPreviewKeepsFallbackFlagsFalseWhenTranslationMissing() {
        val preview =
            resolveTranslatedListPreview(
                translationBlocks = null,
                fallbackTitle = "Original Title",
                fallbackDescription = "Original Description",
            )

        assertEquals("Original Title", preview.title)
        assertEquals("Original Description", preview.shortDescription)
        assertEquals(false, preview.isTitleTranslated)
        assertEquals(false, preview.isShortDescriptionTranslated)
    }

    @Test
    fun listTranslationSourceBlocksUseArticleTitleAndFirstParagraph() {
        val sourceBlocks =
            buildListTranslationSourceBlocks(
                articleTitle = "Original Title",
                blocks =
                    listOf(
                        ArticleContentBlock("heading_1", ArticleContentBlockType.Heading, "<h1>Heading</h1>", "Heading"),
                        ArticleContentBlock("paragraph_1", ArticleContentBlockType.Paragraph, "<p>Lead</p>", "Lead"),
                        ArticleContentBlock("paragraph_2", ArticleContentBlockType.Paragraph, "<p>Body</p>", "Body"),
                    ),
            )

        assertEquals(listOf("list_title", "paragraph_1"), sourceBlocks.map { it.id })
    }

    @Test
    fun isFeedEligibleForListTranslationRequiresEnabledAndNonBrowser() {
        assertTrue(isFeedEligibleForListTranslation(feed("f1", isTranslationEnabled = true, isBrowser = false)))
        assertFalse(isFeedEligibleForListTranslation(feed("f2", isTranslationEnabled = true, isBrowser = true)))
        assertFalse(isFeedEligibleForListTranslation(feed("f3", isTranslationEnabled = false, isBrowser = false)))
        assertFalse(isFeedEligibleForListTranslation(feed("f4", isTranslationEnabled = false, isBrowser = true)))
    }

    @Test
    fun collectListTranslationTargetIdsFiltersMixedGroupAndPrefetchesEligibleOnly() {
        val enabledFeed = feed("enabled", isTranslationEnabled = true, isBrowser = false)
        val disabledFeed = feed("disabled", isTranslationEnabled = false, isBrowser = false)
        val browserFeed = feed("browser", isTranslationEnabled = true, isBrowser = true)

        val items =
            listOf(
                ArticleFlowItem.Date("Dec 27", showSpacer = false),
                articleItem("v1-disabled", disabledFeed),
                articleItem("v2-enabled", enabledFeed),
                articleItem("v3-browser", browserFeed),
                ArticleFlowItem.Date("Dec 26", showSpacer = true),
                articleItem("n1-disabled", disabledFeed),
                articleItem("n2-enabled", enabledFeed),
                articleItem("n3-browser", browserFeed),
                articleItem("n4-enabled", enabledFeed),
                articleItem("n5-enabled", enabledFeed),
            )

        val targets =
            collectListTranslationTargetIds(
                items = items,
                visiblePagingIndices = listOf(1, 2, 3),
                prefetchCount = 2,
                maxLookaheadArticles = 12,
            )

        assertEquals(listOf("v2-enabled", "n2-enabled", "n4-enabled"), targets)
    }

    @Test
    fun collectListTranslationTargetIdsPrefetchesUpcomingEligibleWhenVisibleAreDisabled() {
        val enabledFeed = feed("enabled", isTranslationEnabled = true, isBrowser = false)
        val disabledFeed = feed("disabled", isTranslationEnabled = false, isBrowser = false)

        val items =
            listOf(
                articleItem("v1-disabled", disabledFeed),
                articleItem("n1-disabled", disabledFeed),
                articleItem("n2-enabled", enabledFeed),
            )

        val targets =
            collectListTranslationTargetIds(
                items = items,
                visiblePagingIndices = listOf(0),
                prefetchCount = 4,
                maxLookaheadArticles = 12,
            )

        assertEquals(listOf("n2-enabled"), targets)
    }

    @Test
    fun collectListTranslationTargetIdsReturnsEmptyWhenNoVisibleIndices() {
        val enabledFeed = feed("enabled", isTranslationEnabled = true, isBrowser = false)
        val items = listOf(articleItem("a1", enabledFeed))

        assertEquals(
            emptyList<String>(),
            collectListTranslationTargetIds(items = items, visiblePagingIndices = emptyList()),
        )
    }

    @Test
    fun collectListTranslationTargetIdsRespectsMaxLookaheadArticles() {
        val enabledFeed = feed("enabled", isTranslationEnabled = true, isBrowser = false)
        val disabledFeed = feed("disabled", isTranslationEnabled = false, isBrowser = false)

        val items =
            listOf(articleItem("v1-disabled", disabledFeed)) +
                List(12) { articleItem("skip-$it", disabledFeed) } +
                listOf(articleItem("too-far-enabled", enabledFeed))

        val targets =
            collectListTranslationTargetIds(
                items = items,
                visiblePagingIndices = listOf(0),
                prefetchCount = 4,
                maxLookaheadArticles = 12,
            )

        assertEquals(emptyList<String>(), targets)
    }

    private fun articleItem(articleId: String, feed: Feed): ArticleFlowItem.Article =
        ArticleFlowItem.Article(
            ArticleWithFeed(
                article =
                    Article(
                        id = articleId,
                        date = Date(0L),
                        title = articleId,
                        rawDescription = "",
                        shortDescription = "",
                        link = "https://example.com/$articleId",
                        feedId = feed.id,
                        accountId = 1,
                    ),
                feed = feed,
            )
        )

    private fun feed(id: String, isTranslationEnabled: Boolean, isBrowser: Boolean): Feed =
        Feed(
            id = id,
            name = id,
            url = "https://example.com/$id.xml",
            groupId = "group-1",
            accountId = 1,
            isBrowser = isBrowser,
            isTranslationEnabled = isTranslationEnabled,
        )
}
