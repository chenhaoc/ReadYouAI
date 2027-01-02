package me.ash.reader.domain.service

import me.ash.reader.domain.model.filter.FilterRule

data class FilterMatchDecision(
    val shouldMarkRead: Boolean = false,
    val shouldHide: Boolean = false,
    val highlightLabel: String? = null,
    val matchedRule: FilterRule? = null,
)

private val htmlTagRegex = Regex("<[^>]+>")
private val keywordSplitRegex = Regex("[,，;；\\n]+")

fun validateFilterRulePattern(pattern: String, isRegex: Boolean): String? {
    val trimmed = pattern.trim()
    if (trimmed.isEmpty()) return "Pattern cannot be empty"
    if (isRegex) {
        return runCatching {
            Regex(trimmed)
            null
        }.getOrElse { error ->
            error.message ?: "Invalid regular expression"
        }
    }
    return if (splitFilterKeywords(trimmed).isEmpty()) "Pattern cannot be empty" else null
}

fun splitFilterKeywords(pattern: String): List<String> =
    pattern.split(keywordSplitRegex).map(String::trim).filter(String::isNotEmpty)

class CompiledFilterRule(
    val rule: FilterRule,
    val keywords: List<String>,
    val regex: Regex?,
)

fun compileFilterRules(rules: List<FilterRule>): List<CompiledFilterRule> =
    rules.mapNotNull { rule ->
        if (!rule.isEnabled || rule.pattern.isBlank()) return@mapNotNull null
        if (rule.isRegex) {
            val options = if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            val regex = runCatching { Regex(rule.pattern, options) }.getOrNull() ?: return@mapNotNull null
            CompiledFilterRule(rule = rule, keywords = emptyList(), regex = regex)
        } else {
            val keywords = splitFilterKeywords(rule.pattern)
            if (keywords.isEmpty()) return@mapNotNull null
            CompiledFilterRule(rule = rule, keywords = keywords, regex = null)
        }
    }

fun evaluateCompiledFilterRules(
    title: String,
    shortDescription: String,
    rawDescription: String,
    author: String?,
    feedId: String,
    groupId: String?,
    compiledRules: List<CompiledFilterRule>,
    ignoreScope: Boolean = false,
): FilterMatchDecision {
    var highlightMatch: FilterRule? = null
    var hideMatch: FilterRule? = null
    var markReadMatch: FilterRule? = null

    var cachedStrippedRawDescription: String? = null

    for (compiled in compiledRules) {
        val rule = compiled.rule
        if (!ignoreScope && !matchesScope(rule, feedId, groupId)) continue

        val matched =
            when (rule.targetField) {
                FilterRule.TARGET_AUTHOR -> matchesCompiledPattern(compiled, author.orEmpty())
                FilterRule.TARGET_TITLE_AND_CONTENT -> {
                    matchesCompiledPattern(compiled, title) ||
                        matchesCompiledPattern(compiled, shortDescription) ||
                        run {
                            if (rawDescription.isEmpty()) {
                                false
                            } else if (
                                compiled.regex == null &&
                                    compiled.keywords.none { kw -> kw.any(Char::isWhitespace) } &&
                                    !matchesCompiledPattern(compiled, rawDescription)
                            ) {
                                // Fast path: for whitespace-free keywords, if raw HTML doesn't contain
                                // any keyword substring, stripped text cannot contain it either.
                                false
                            } else {
                                val stripped =
                                    cachedStrippedRawDescription
                                        ?: rawDescription
                                            .replace(htmlTagRegex, " ")
                                            .also { cachedStrippedRawDescription = it }
                                matchesCompiledPattern(compiled, stripped)
                            }
                        }
                }
                else -> matchesCompiledPattern(compiled, title)
            }

        if (!matched) continue

        when (rule.action) {
            FilterRule.ACTION_HIGHLIGHT -> {
                if (highlightMatch == null) highlightMatch = rule
            }
            FilterRule.ACTION_HIDE -> {
                if (hideMatch == null) hideMatch = rule
            }
            else -> {
                if (markReadMatch == null) markReadMatch = rule
            }
        }
    }

    // Conflict priority: HIGHLIGHT > HIDE > MARK_READ
    highlightMatch?.let { rule ->
        return FilterMatchDecision(
            shouldMarkRead = false,
            shouldHide = false,
            highlightLabel = rule.name.trim().ifEmpty { rule.pattern.trim().take(24) },
            matchedRule = rule,
        )
    }
    hideMatch?.let { rule ->
        return FilterMatchDecision(
            shouldMarkRead = true,
            shouldHide = true,
            highlightLabel = null,
            matchedRule = rule,
        )
    }
    markReadMatch?.let { rule ->
        return FilterMatchDecision(
            shouldMarkRead = true,
            shouldHide = false,
            highlightLabel = null,
            matchedRule = rule,
        )
    }
    return FilterMatchDecision()
}

fun evaluateFilterRules(
    title: String,
    shortDescription: String,
    rawDescription: String,
    author: String?,
    feedId: String,
    groupId: String?,
    rules: List<FilterRule>,
    ignoreScope: Boolean = false,
): FilterMatchDecision =
    evaluateCompiledFilterRules(
        title = title,
        shortDescription = shortDescription,
        rawDescription = rawDescription,
        author = author,
        feedId = feedId,
        groupId = groupId,
        compiledRules = compileFilterRules(rules),
        ignoreScope = ignoreScope,
    )

private fun matchesScope(rule: FilterRule, feedId: String, groupId: String?): Boolean =
    when (rule.scopeType) {
        FilterRule.SCOPE_GLOBAL -> true
        FilterRule.SCOPE_GROUP -> !rule.scopeId.isNullOrBlank() && rule.scopeId == groupId
        FilterRule.SCOPE_FEED -> !rule.scopeId.isNullOrBlank() && rule.scopeId == feedId
        else -> true
    }

private fun matchesCompiledPattern(compiled: CompiledFilterRule, targetText: String): Boolean {
    if (targetText.isEmpty()) return false
    return if (compiled.regex != null) {
        compiled.regex.containsMatchIn(targetText)
    } else {
        compiled.keywords.any { keyword ->
            targetText.contains(keyword, ignoreCase = compiled.rule.ignoreCase)
        }
    }
}
