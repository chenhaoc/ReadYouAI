package me.ash.reader.ui.page.nav3.key

import androidx.compose.runtime.saveable.Saver
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface Route : NavKey {
    // Startup
    @Serializable data object Startup : Route

    // Home
    @Serializable data object Feeds : Route

    //    @Serializable data object Flow : Route

    @Serializable
    data class Reading(val articleId: String?) : Route {
        companion object {
            val Saver = Saver<Reading, String>(save = { it.articleId }, restore = { Reading(it) })
        }
    }

    // Settings
    @Serializable data object Settings : Route

    // Accounts
    @Serializable data object Accounts : Route

    @Serializable data class AccountDetails(val accountId: Int) : Route

    @Serializable data object AddAccounts : Route

    // Color & Style
    @Serializable data object ColorAndStyle : Route

    @Serializable data object DarkTheme : Route

    @Serializable data object FeedsPageStyle : Route

    @Serializable data object FlowPageStyle : Route

    @Serializable data object ReadingPageStyle : Route

    @Serializable data object ReadingBoldCharacters : Route

    @Serializable data object ReadingPageTitle : Route

    @Serializable data object ReadingPageText : Route

    @Serializable data object ReadingPageImage : Route

    @Serializable data object ReadingPageVideo : Route

    // Interaction
    @Serializable data object Interaction : Route

    // Filter rules
    @Serializable data object FilterRules : Route

    // AI
    @Serializable data object AiSettings : Route
    @Serializable data object AiPresetManager : Route
    @Serializable data object AiUsageAndBalance : Route
    @Serializable data object BackupRestore : Route
    @Serializable data object StorageAndCache : Route
    @Serializable data object FeedDiagnostics : Route

    // Daily AI Brief
    @Serializable
    data class DailyBriefList(
        val groupId: String? = null,
        val feedId: String? = null,
        val filterIndex: Int = 1,
        val searchContent: String? = null,
        val sortAscending: Boolean = false,
        val scopeLabel: String = "",
    ) : Route

    @Serializable
    data class DailyBriefDetail(
        val dateMillis: Long,
        val groupId: String? = null,
        val feedId: String? = null,
        val filterIndex: Int = 1,
        val searchContent: String? = null,
        val sortAscending: Boolean = false,
        val scopeLabel: String = "",
    ) : Route

    @Serializable
    data class DailyBriefArticle(val articleId: String) : Route

    // Global Search & AI Assistant
    @Serializable data object GlobalSearch : Route
    @Serializable data object GlobalAiAssistant : Route

    // Languages
    @Serializable data object Languages : Route

    // Troubleshooting
    @Serializable data class Troubleshooting(val runId: String? = null) : Route

    // Tips & Support
    @Serializable data object TipsAndSupport : Route

    @Serializable data object LicenseList : Route
}
