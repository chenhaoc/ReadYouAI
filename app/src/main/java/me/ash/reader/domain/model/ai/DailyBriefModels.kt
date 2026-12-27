package me.ash.reader.domain.model.ai

import kotlinx.serialization.Serializable

@Serializable
data class DailyBriefTopic(
    val title: String,
    val summary: String,
    val category: String? = null,
    val articleIds: List<String> = emptyList(),
)

@Serializable
data class DailyBriefSourceArticle(
    val articleId: String,
    val title: String,
    val feedName: String,
    val link: String,
    val publishedAtMillis: Long,
    val isTraditionalChinese: Boolean = false,
)

@Serializable
data class DailyBriefRecord(
    val cacheKey: String,
    val dayKey: String,
    val dateMillis: Long,
    val scopeLabel: String,
    val generatedAtMillis: Long,
    val totalArticleCount: Int,
    val analyzedArticleCount: Int,
    val headline: String,
    val topics: List<DailyBriefTopic>,
    val sourceArticles: List<DailyBriefSourceArticle>,
    val rawFallbackMarkdown: String? = null,
    val isRead: Boolean = false,
    val sourceFilterSignature: String = "",
    val sourceFilterLabel: String = "",
) {
    fun displayScopeLabel(): String =
        if (sourceFilterLabel.isBlank()) {
            scopeLabel
        } else if (scopeLabel.isBlank()) {
            sourceFilterLabel
        } else {
            "$scopeLabel · $sourceFilterLabel"
        }

    fun baseScopeLabel(): String =
        if (sourceFilterLabel.isNotBlank()) {
            scopeLabel
        } else if (sourceFilterSignature.isNotBlank() && scopeLabel.contains(" · ")) {
            scopeLabel.substringBefore(" · ")
        } else {
            scopeLabel
        }
}
