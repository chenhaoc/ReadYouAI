package me.ash.reader.domain.service

import me.ash.reader.domain.model.filter.FilterRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleFilterRuleEngineTest {

    @Test
    fun matchesMultipleKeywordsSeparatedByCommasAndNewlines() {
        val rule =
            FilterRule(
                accountId = 1,
                name = "促销屏蔽",
                pattern = "抽奖，优惠券,限时秒杀\n推广",
                action = FilterRule.ACTION_MARK_READ,
            )

        val matched =
            evaluateFilterRules(
                title = "【限时秒杀】会员年卡特惠",
                shortDescription = "",
                rawDescription = "",
                author = null,
                feedId = "f1",
                groupId = "g1",
                rules = listOf(rule),
            )
        assertTrue(matched.shouldMarkRead)
        assertFalse(matched.shouldHide)
        assertEquals(rule.id, matched.matchedRule?.id)

        val unmatched =
            evaluateFilterRules(
                title = "普通技术周刊第 42 期",
                shortDescription = "",
                rawDescription = "",
                author = null,
                feedId = "f1",
                groupId = "g1",
                rules = listOf(rule),
            )
        assertFalse(unmatched.shouldMarkRead)
        assertNull(unmatched.matchedRule)
    }

    @Test
    fun supportsCaseSensitivityAndInvalidRegexSafety() {
        val sensitive =
            FilterRule(
                accountId = 1,
                name = "Sensitive",
                pattern = "AD",
                ignoreCase = false,
                action = FilterRule.ACTION_HIDE,
            )
        assertFalse(
            evaluateFilterRules("Read You update", "", "", null, "f1", "g1", listOf(sensitive)).shouldHide
        )
        assertTrue(
            evaluateFilterRules("[AD] Sponsored", "", "", null, "f1", "g1", listOf(sensitive)).shouldHide
        )

        assertNotNull(validateFilterRulePattern("[unclosed", isRegex = true))
        assertNull(validateFilterRulePattern("AI\\s+Agent", isRegex = true))
        assertNotNull(validateFilterRulePattern("   ", isRegex = false))

        val brokenRegex =
            FilterRule(
                accountId = 1,
                name = "Broken",
                pattern = "[unclosed",
                isRegex = true,
                action = FilterRule.ACTION_HIDE,
            )
        assertFalse(
            evaluateFilterRules("Anything", "", "", null, "f1", "g1", listOf(brokenRegex)).shouldHide
        )
    }

    @Test
    fun respectsScopeTargetFieldsAndDisabledFlag() {
        val groupRule =
            FilterRule(
                accountId = 1,
                name = "分组屏蔽",
                pattern = "招聘",
                scopeType = FilterRule.SCOPE_GROUP,
                scopeId = "g-tech",
                targetField = FilterRule.TARGET_TITLE_AND_CONTENT,
                action = FilterRule.ACTION_HIDE,
            )
        val feedRule =
            FilterRule(
                accountId = 1,
                name = "作者高亮",
                pattern = "alice",
                scopeType = FilterRule.SCOPE_FEED,
                scopeId = "f-blog",
                targetField = FilterRule.TARGET_AUTHOR,
                action = FilterRule.ACTION_HIGHLIGHT,
            )
        val disabledRule =
            FilterRule(
                accountId = 1,
                name = "禁用",
                pattern = "测试",
                isEnabled = false,
                action = FilterRule.ACTION_HIDE,
            )

        assertFalse(
            evaluateFilterRules(
                title = "周报",
                shortDescription = "",
                rawDescription = "<p>公司正在招聘</p>",
                author = null,
                feedId = "f-other",
                groupId = "g-news",
                rules = listOf(groupRule),
            ).shouldHide
        )
        assertTrue(
            evaluateFilterRules(
                title = "周报",
                shortDescription = "",
                rawDescription = "<p>公司正在<strong>招聘</strong></p>",
                author = null,
                feedId = "f-1",
                groupId = "g-tech",
                rules = listOf(groupRule),
            ).shouldHide
        )
        // HTML tag attribute must not match after stripping tags
        assertFalse(
            evaluateFilterRules(
                title = "周报",
                shortDescription = "",
                rawDescription = "<a href=\"https://example.com/招聘\">点击查看</a>",
                author = null,
                feedId = "f-1",
                groupId = "g-tech",
                rules = listOf(groupRule),
            ).shouldHide
        )
        assertEquals(
            "作者高亮",
            evaluateFilterRules(
                title = "文章",
                shortDescription = "",
                rawDescription = "",
                author = "Alice Wang",
                feedId = "f-blog",
                groupId = "g-1",
                rules = listOf(feedRule),
            ).highlightLabel,
        )
        assertFalse(
            evaluateFilterRules(
                title = "测试文章",
                shortDescription = "",
                rawDescription = "",
                author = null,
                feedId = "f-1",
                groupId = "g-1",
                rules = listOf(disabledRule),
            ).shouldHide
        )
    }

    @Test
    fun resolvesConflictsWithHighlightOverHideOverMarkRead() {
        val markRead =
            FilterRule(
                accountId = 1,
                name = "广谱已读",
                pattern = "AI",
                action = FilterRule.ACTION_MARK_READ,
            )
        val hide =
            FilterRule(
                accountId = 1,
                name = "隐藏广告",
                pattern = "发布会",
                action = FilterRule.ACTION_HIDE,
            )
        val highlight =
            FilterRule(
                accountId = 1,
                name = "重点关注",
                pattern = "DeepMind",
                action = FilterRule.ACTION_HIGHLIGHT,
            )

        val hideBeatsRead =
            evaluateFilterRules("AI 新品发布会", "", "", null, "f1", "g1", listOf(markRead, hide))
        assertTrue(hideBeatsRead.shouldHide)
        assertTrue(hideBeatsRead.shouldMarkRead)

        val highlightBeatsAll =
            evaluateFilterRules(
                "DeepMind AI 新品发布会",
                "",
                "",
                null,
                "f1",
                "g1",
                listOf(markRead, hide, highlight),
            )
        assertFalse(highlightBeatsAll.shouldHide)
        assertFalse(highlightBeatsAll.shouldMarkRead)
        assertEquals("重点关注", highlightBeatsAll.highlightLabel)
    }

    @Test
    fun ignoreScope_matchesGroupAndFeedRulesForPreview() {
        val feedRule =
            FilterRule(
                accountId = 1,
                name = "指定源高亮",
                pattern = "release",
                scopeType = FilterRule.SCOPE_FEED,
                scopeId = "f-special",
                action = FilterRule.ACTION_HIGHLIGHT,
            )
        assertNull(
            evaluateFilterRules("New release", "", "", null, "", null, listOf(feedRule)).matchedRule
        )
        assertEquals(
            feedRule.id,
            evaluateFilterRules(
                title = "New release",
                shortDescription = "",
                rawDescription = "",
                author = null,
                feedId = "",
                groupId = null,
                rules = listOf(feedRule),
                ignoreScope = true,
            ).matchedRule?.id,
        )
    }
}
