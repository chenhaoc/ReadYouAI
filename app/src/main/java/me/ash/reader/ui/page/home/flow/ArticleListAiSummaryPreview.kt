package me.ash.reader.ui.page.home.flow

import me.ash.reader.infrastructure.preference.FlowArticleListAiSummaryPreference
import me.ash.reader.infrastructure.preference.FlowArticleListDescPreference

data class FlowCardSummaryDisplay(
    val descriptionText: String,
    val isDescriptionAiSummary: Boolean,
    val separateAiSummaryText: String?,
)

private val markdownLinkRegex = Regex("""\[([^\]]+)]\([^)]+\)""")
private val markdownHeadingOrBulletRegex = Regex("""(?m)^\s*(?:#{1,6}\s+|[-*•]\s+|\d+\.\s+)""")
private val markdownInlineSyntaxRegex = Regex("""(\*\*|__|~~|`)""")
private val whitespaceRegex = Regex("""\s+""")

fun formatFlowAiSummaryPreview(aiSummary: String?): String? {
    if (aiSummary.isNullOrBlank()) return null
    val cleaned =
        aiSummary
            .replace(markdownLinkRegex, "$1")
            .replace(markdownHeadingOrBulletRegex, "")
            .replace(markdownInlineSyntaxRegex, "")
            .replace(whitespaceRegex, " ")
            .trim()
    return cleaned.takeIf { it.isNotEmpty() }
}

fun resolveFlowCardSummaryDisplay(
    mode: FlowArticleListAiSummaryPreference,
    descPreference: FlowArticleListDescPreference,
    shortDescription: String,
    aiSummary: String?,
): FlowCardSummaryDisplay {
    val cleanedSummary = formatFlowAiSummaryPreview(aiSummary)
    if (mode == FlowArticleListAiSummaryPreference.Off || cleanedSummary == null) {
        return FlowCardSummaryDisplay(
            descriptionText = shortDescription,
            isDescriptionAiSummary = false,
            separateAiSummaryText = null,
        )
    }
    return when (mode) {
        FlowArticleListAiSummaryPreference.ReplaceDesc ->
            if (descPreference != FlowArticleListDescPreference.NONE) {
                FlowCardSummaryDisplay(
                    descriptionText = cleanedSummary,
                    isDescriptionAiSummary = true,
                    separateAiSummaryText = null,
                )
            } else {
                FlowCardSummaryDisplay(
                    descriptionText = shortDescription,
                    isDescriptionAiSummary = false,
                    separateAiSummaryText = null,
                )
            }
        FlowArticleListAiSummaryPreference.SeparateLine ->
            FlowCardSummaryDisplay(
                descriptionText = shortDescription,
                isDescriptionAiSummary = false,
                separateAiSummaryText = cleanedSummary,
            )
        FlowArticleListAiSummaryPreference.Off ->
            FlowCardSummaryDisplay(
                descriptionText = shortDescription,
                isDescriptionAiSummary = false,
                separateAiSummaryText = null,
            )
    }
}
