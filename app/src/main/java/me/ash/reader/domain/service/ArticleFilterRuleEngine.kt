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

fun evaluateFilterRules(
    title: String,
    shortDescription: String,
    rawDescription: String,
    author: String?,
    feedId: String,
    groupId: String?,
    rules: List<FilterRule>,
): FilterMatchDecision {
    var highlightMatch: FilterRule? = null
    var hideMatch: FilterRule? = null
    var markReadMatch: FilterRule? = null

    var cachedTitleAndContent: String? = null

    for (rule in rules) {
        if (!rule.isEnabled || rule.pattern.isBlank()) continue
        if (!matchesScope(rule, feedId, groupId)) continue

        val targetText =
            when (rule.targetField) {
                FilterRule.TARGET_AUTHOR -> author.orEmpty()
                FilterRule.TARGET_TITLE_AND_CONTENT -> {
                    cachedTitleAndContent
                        ?: buildString {
                            append(title)
                            append('\n')
                            append(shortDescription)
                            append('\n')
                            append(rawDescription.replace(htmlTagRegex, " "))
                        }.also { cachedTitleAndContent = it }
                }
                else -> title
            }

        if (!matchesPattern(rule, targetText)) continue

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

private fun matchesScope(rule: FilterRule, feedId: String, groupId: String?): Boolean =
    when (rule.scopeType) {
        FilterRule.SCOPE_GLOBAL -> true
        FilterRule.SCOPE_GROUP -> !rule.scopeId.isNullOrBlank() && rule.scopeId == groupId
        FilterRule.SCOPE_FEED -> !rule.scopeId.isNullOrBlank() && rule.scopeId == feedId
        else -> true
    }

private fun matchesPattern(rule: FilterRule, targetText: String): Boolean {
    if (targetText.isEmpty()) return false
    return if (rule.isRegex) {
        val options =
            if (rule.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        runCatching { Regex(rule.pattern, options).containsMatchIn(targetText) }
            .getOrDefault(false)
    } else {
        splitFilterKeywords(rule.pattern).any { keyword ->
            targetText.contains(keyword, ignoreCase = rule.ignoreCase)
        }
    }
}
