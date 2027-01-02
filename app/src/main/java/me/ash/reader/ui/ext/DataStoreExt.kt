package me.ash.reader.ui.ext

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.preference.Settings

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

val Context.skipVersionNumber: String
    get() = this.dataStore.get(DataStoreKey.skipVersionNumber) ?: ""
val Context.isFirstLaunch: Boolean
    get() = this.dataStore.get(DataStoreKey.isFirstLaunch) ?: true

@Deprecated("Use AccountService to retrieve the current account")
val Context.currentAccountId: Int
    get() = this.dataStore.get(DataStoreKey.currentAccountId) ?: 1
@Deprecated("Use AccountService to retrieve the current account")
val Context.currentAccountType: Int
    get() = this.dataStore.get(DataStoreKey.currentAccountType) ?: 1

val Context.initialPage: Int
    get() = this.dataStore.get(DataStoreKey.initialPage) ?: 0
val Context.initialFilter: Int
    get() = this.dataStore.get(DataStoreKey.initialFilter) ?: 2

val Context.languages: Int
    get() = this.dataStore.get(DataStoreKey.languages) ?: 0

suspend fun DataStore<Preferences>.put(dataStoreKeys: String, value: Any) {
    val key = DataStoreKey.keys[dataStoreKeys]?.key ?: return
    this.edit {
        withContext(Dispatchers.IO) {
            when (value) {
                is Int -> {
                    it[key as Preferences.Key<Int>] = value
                }
                is Long -> {
                    it[key as Preferences.Key<Long>] = value
                }
                is String -> {
                    it[key as Preferences.Key<String>] = value
                }
                is Boolean -> {
                    it[key as Preferences.Key<Boolean>] = value
                }
                is Float -> {
                    it[key as Preferences.Key<Float>] = value
                }
                is Double -> {
                    it[key as Preferences.Key<Double>] = value
                }
                else -> {
                    throw IllegalArgumentException("Unsupported type")
                }
            }
        }
    }
}

@Suppress("UNCHECKED_CAST")
fun <T> DataStore<Preferences>.get(key: String): T? {
    return runBlocking {
        this@get.data
            .catch { exception ->
                if (exception is IOException) {
                    Log.e("RLog", "Get data store error $exception")
                    exception.printStackTrace()
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .map { it[DataStoreKey.keys[key]?.key as Preferences.Key<T>] }
            .first() as T
    }
}

sealed interface PreferencesKey {
    val name: String
    val key: Preferences.Key<*>

    data class IntKey(
        override val name: String,
        override val key: Preferences.Key<Int> = intPreferencesKey(name),
    ) : PreferencesKey

    data class LongKey(
        override val name: String,
        override val key: Preferences.Key<Long> = longPreferencesKey(name),
    ) : PreferencesKey

    data class StringKey(
        override val name: String,
        override val key: Preferences.Key<String> = stringPreferencesKey(name),
    ) : PreferencesKey

    data class BooleanKey(
        override val name: String,
        override val key: Preferences.Key<Boolean> = booleanPreferencesKey(name),
    ) : PreferencesKey

    data class FloatKey(
        override val name: String,
        override val key: Preferences.Key<Float> = floatPreferencesKey(name),
    ) : PreferencesKey

    companion object {
        // Version
        const val isFirstLaunch = "isFirstLaunch"
        const val newVersionPublishDate = "newVersionPublishDate"
        const val newVersionLog = "newVersionLog"
        const val newVersionSizeString = "newVersionSizeString"
        const val newVersionDownloadUrl = "newVersionDownloadUrl"
        const val newVersionNumber = "newVersionNumber"
        const val skipVersionNumber = "skipVersionNumber"
        const val currentAccountId = "currentAccountId"
        const val currentAccountType = "currentAccountType"
        const val themeIndex = "themeIndex"
        const val customPrimaryColor = "customPrimaryColor"
        const val darkTheme = "darkTheme"
        const val amoledDarkTheme = "amoledDarkTheme"
        const val basicFonts = "basicFonts"

        // Feeds page
        const val feedsFilterBarStyle = "feedsFilterBarStyle"
        const val feedsFilterBarPadding = "feedsFilterBarPadding"
        const val feedsFilterBarTonalElevation = "feedsFilterBarTonalElevation"
        const val feedsTopBarTonalElevation = "feedsTopBarTonalElevation"
        const val feedsGroupListExpand = "feedsGroupListExpand"
        const val feedsGroupListTonalElevation = "feedsGroupListTonalElevation"
        const val feedsDailyBriefBanner = "feedsDailyBriefBanner"
        const val dailyBriefMaxArticles = "dailyBriefMaxArticles"
        const val dailyBriefGlobalRetentionDays = "dailyBriefGlobalRetentionDays"
        const val dailyBriefUnreadRetentionDays = "dailyBriefUnreadRetentionDays"
        const val dailyBriefSourceFilterMode = "dailyBriefSourceFilterMode"
        const val dailyBriefSourceGroupIds = "dailyBriefSourceGroupIds"
        const val dailyBriefSourceFeedIds = "dailyBriefSourceFeedIds"
        const val dailyBriefSourceFiltersByAccount = "dailyBriefSourceFiltersByAccount"
        const val aiDailyBriefPrompt = "aiDailyBriefPrompt"
        const val aiValueScoreEnabled = "aiValueScoreEnabled"
        const val aiValueScoreCriteria = "aiValueScoreCriteria"
        const val azureTtsEnabled = "azureTtsEnabled"
        const val azureTtsEndpoint = "azureTtsEndpoint"
        const val azureTtsApiKey = "azureTtsApiKey"
        const val azureTtsVoice = "azureTtsVoice"
        const val azureTtsScopeFullArticle = "azureTtsScopeFullArticle"
        const val azureTtsScopeSummary = "azureTtsScopeSummary"
        const val azureTtsScopeDailyBrief = "azureTtsScopeDailyBrief"
        const val onlineTtsProvider = "onlineTtsProvider"
        const val onlineTtsProviderConfigsJson = "onlineTtsProviderConfigsJson"
        const val dailyBriefAutoBackfill = "dailyBriefAutoBackfill"
        const val dailyBriefAutoBackfillDays = "dailyBriefAutoBackfillDays"

        // Flow page
        const val flowFilterBarStyle = "flowFilterBarStyle"
        const val flowFilterBarPadding = "flowFilterBarPadding"
        const val flowFilterBarTonalElevation = "flowFilterBarTonalElevation"
        const val flowTopBarTonalElevation = "flowTopBarTonalElevation"
        const val flowArticleListFeedIcon = "flowArticleListFeedIcon"
        const val flowArticleListFeedName = "flowArticleListFeedName"
        const val flowArticleListImage = "flowArticleListImage"
        const val flowArticleListDesc = "flowArticleListDescription"
        const val flowArticleListAiSummary = "flowArticleListAiSummary"
        const val flowArticleListTime = "flowArticleListTime"
        const val flowArticleListDateStickyHeader = "flowArticleListDateStickyHeader"
        const val flowArticleListTonalElevation = "flowArticleListTonalElevation"
        const val flowArticleListReadIndicator = "flowArticleListReadStatusIndicator"
        const val flowSortUnreadArticles = "flowArticleListSortUnreadArticles"

        // Reading page
        const val readingRenderer = "readingRender"
        const val readingTraditionalChineseConversion = "readingTraditionalChineseConversion"
        const val readingBoldCharacters = "readingBoldCharacters"
        const val readingPageTonalElevation = "readingPageTonalElevation"
        const val readingTtsMiniPlayer = "readingTtsMiniPlayer"
        const val readingTtsMiniPlayerDockSide = "readingTtsMiniPlayerDockSide"
        const val readingTtsMiniPlayerVerticalRatio = "readingTtsMiniPlayerVerticalRatio"
        const val readingTextFontSize = "readingTextFontSize"
        const val readingTextLineHeight = "readingTextLineHeight"
        const val readingTextLetterSpacing = "readingTextLetterSpacing"
        const val readingTextHorizontalPadding = "readingTextHorizontalPadding"
        const val readingTextBold = "readingTextBold"
        const val readingTextAlign = "readingTextAlign"
        const val readingTitleAlign = "readingTitleAlign"
        const val readingSubheadAlign = "readingSubheadAlign"
        const val readingTheme = "readingTheme"
        const val readingFonts = "readingFonts"
        const val readingAutoHideToolbar = "readingAutoHideToolbar"
        const val readingTitleBold = "readingTitleBold"
        const val readingSubheadBold = "readingSubheadBold"
        const val readingTitleUpperCase = "readingTitleUpperCase"
        const val readingSubheadUpperCase = "readingSubheadUpperCase"
        const val readingImageMaximize = "readingImageMaximize"
        const val readingImageHorizontalPadding = "readingImageHorizontalPadding"
        const val readingImageRoundedCorners = "readingImageRoundedCorners"

        // Interaction
        const val initialPage = "initialPage"
        const val initialFilter = "initialFilter"
        const val swipeStartAction = "swipeStartAction"
        const val swipeEndAction = "swipeEndAction"
        const val markAsReadOnScroll = "markAsReadOnScroll"
        const val hideEmptyGroups = "hideEmptyGroups"
        const val pullToLoadNextFeed = "pullToLoadNextFeed"
        const val pullToSwitchArticle = "pullToSwitchArticle"
        const val openLink = "openLink"
        const val openLinkAppSpecificBrowser = "openLinkAppSpecificBrowser"
        const val sharedContent = "sharedContent"
        const val ttsQueueSnapshot = "ttsQueueSnapshot"
        const val commuteBriefGroupIds = "commuteBriefGroupIds"
        const val commuteBriefFeedIds = "commuteBriefFeedIds"
        const val commuteBriefDurationMinutes = "commuteBriefDurationMinutes"
        const val commuteBriefMarkReadOnComplete = "commuteBriefMarkReadOnComplete"

        // Languages
        const val languages = "languages"

        // AI
        const val aiBaseUrl = "aiBaseUrl"
        const val aiApiKey = "aiApiKey"
        const val aiModel = "aiModel"
        const val aiConfigPresets = "aiConfigPresets"
        const val aiCurrentPresetId = "aiCurrentPresetId"
        const val aiScenePresetBindings = "aiScenePresetBindings"
        const val aiSummarizationPrompt = "aiSummarizationPrompt"
        const val aiSummaryMinLength = "aiSummaryMinLength"
        const val aiCommuteBriefRecommendationPrompt = "aiCommuteBriefRecommendationPrompt"
        const val aiTranslationPrompt = "aiTranslationPrompt"
        const val aiChatPrompt = "aiChatPrompt"
        const val aiBackgroundSummary = "aiBackgroundSummary"
        const val aiBackgroundSummaryLimit = "aiBackgroundSummaryLimit"
        const val aiBackgroundSummaryBackfillOnSync = "aiBackgroundSummaryBackfillOnSync"

        private val keyList =
            listOf(
                // Version
                BooleanKey(isFirstLaunch),
                StringKey(newVersionPublishDate),
                StringKey(newVersionLog),
                StringKey(newVersionSizeString),
                StringKey(newVersionDownloadUrl),
                StringKey(newVersionNumber),
                StringKey(skipVersionNumber),
                IntKey(currentAccountId),
                IntKey(currentAccountType),
                IntKey(themeIndex),
                StringKey(customPrimaryColor),
                IntKey(darkTheme),
                BooleanKey(amoledDarkTheme),
                IntKey(basicFonts),
                // Feeds page
                IntKey(feedsFilterBarStyle),
                IntKey(feedsFilterBarPadding),
                IntKey(feedsFilterBarTonalElevation),
                IntKey(feedsTopBarTonalElevation),
                BooleanKey(feedsGroupListExpand),
                IntKey(feedsGroupListTonalElevation),
                BooleanKey(feedsDailyBriefBanner),
                IntKey(dailyBriefMaxArticles),
                IntKey(dailyBriefGlobalRetentionDays),
                IntKey(dailyBriefUnreadRetentionDays),
                IntKey(dailyBriefSourceFilterMode),
                StringKey(dailyBriefSourceGroupIds),
                StringKey(dailyBriefSourceFeedIds),
                StringKey(dailyBriefSourceFiltersByAccount),
                StringKey(aiDailyBriefPrompt),
                BooleanKey(aiValueScoreEnabled),
                StringKey(aiValueScoreCriteria),
                BooleanKey(azureTtsEnabled),
                StringKey(azureTtsEndpoint),
                StringKey(azureTtsApiKey),
                StringKey(azureTtsVoice),
                BooleanKey(azureTtsScopeFullArticle),
                BooleanKey(azureTtsScopeSummary),
                BooleanKey(azureTtsScopeDailyBrief),
                StringKey(onlineTtsProvider),
                StringKey(onlineTtsProviderConfigsJson),
                BooleanKey(dailyBriefAutoBackfill),
                IntKey(dailyBriefAutoBackfillDays),
                // Flow page
                IntKey(flowFilterBarStyle),
                IntKey(flowFilterBarPadding),
                IntKey(flowFilterBarTonalElevation),
                IntKey(flowTopBarTonalElevation),
                BooleanKey(flowArticleListFeedIcon),
                BooleanKey(flowArticleListFeedName),
                BooleanKey(flowArticleListImage),
                BooleanKey(flowArticleListDesc),
                IntKey(flowArticleListAiSummary),
                BooleanKey(flowArticleListTime),
                BooleanKey(flowArticleListDateStickyHeader),
                IntKey(flowArticleListTonalElevation),
                IntKey(flowArticleListReadIndicator),
                BooleanKey(flowSortUnreadArticles),
                // Reading page
                IntKey(readingRenderer),
                IntKey(readingTraditionalChineseConversion),
                BooleanKey(readingBoldCharacters),
                IntKey(readingPageTonalElevation),
                BooleanKey(readingTtsMiniPlayer),
                StringKey(readingTtsMiniPlayerDockSide),
                FloatKey(readingTtsMiniPlayerVerticalRatio),
                IntKey(readingTextFontSize),
                FloatKey(readingTextLineHeight),
                FloatKey(readingTextLetterSpacing),
                IntKey(readingTextHorizontalPadding),
                BooleanKey(readingTextBold),
                IntKey(readingTextAlign),
                IntKey(readingTitleAlign),
                IntKey(readingSubheadAlign),
                IntKey(readingTheme),
                IntKey(readingFonts),
                BooleanKey(readingAutoHideToolbar),
                BooleanKey(readingTitleBold),
                BooleanKey(readingSubheadBold),
                BooleanKey(readingTitleUpperCase),
                BooleanKey(readingSubheadUpperCase),
                BooleanKey(readingImageMaximize),
                IntKey(readingImageHorizontalPadding),
                IntKey(readingImageRoundedCorners),
                // Interaction
                IntKey(initialPage),
                IntKey(initialFilter),
                IntKey(swipeStartAction),
                IntKey(swipeEndAction),
                BooleanKey(markAsReadOnScroll),
                BooleanKey(hideEmptyGroups),
                BooleanKey(pullToLoadNextFeed),
                BooleanKey(pullToSwitchArticle),
                IntKey(openLink),
                StringKey(openLinkAppSpecificBrowser),
                IntKey(sharedContent),
                StringKey(ttsQueueSnapshot),
                StringKey(commuteBriefGroupIds),
                StringKey(commuteBriefFeedIds),
                IntKey(commuteBriefDurationMinutes),
                BooleanKey(commuteBriefMarkReadOnComplete),
                // Languages
                IntKey(languages),
                // AI
                StringKey(aiBaseUrl),
                StringKey(aiApiKey),
                StringKey(aiModel),
                StringKey(aiConfigPresets),
                StringKey(aiCurrentPresetId),
                StringKey(aiScenePresetBindings),
                StringKey(aiSummarizationPrompt),
                IntKey(aiSummaryMinLength),
                StringKey(aiCommuteBriefRecommendationPrompt),
                StringKey(aiTranslationPrompt),
                StringKey(aiChatPrompt),
                BooleanKey(aiBackgroundSummary),
                IntKey(aiBackgroundSummaryLimit),
                BooleanKey(aiBackgroundSummaryBackfillOnSync),
            )

        val keys = keyList.associateBy { it.name }
    }
}

// todo: remove
@Deprecated("Use the type-safe PreferencesKey instead")
@Suppress("ConstPropertyName")
data class DataStoreKey<T>(val key: Preferences.Key<T>, val type: Class<T>) {
    companion object {
        const val isFirstLaunch = "isFirstLaunch"
        const val newVersionPublishDate = "newVersionPublishDate"
        const val newVersionLog = "newVersionLog"
        const val newVersionSizeString = "newVersionSizeString"
        const val newVersionDownloadUrl = "newVersionDownloadUrl"
        const val newVersionNumber = "newVersionNumber"
        const val skipVersionNumber = "skipVersionNumber"
        const val currentAccountId = "currentAccountId"
        const val currentAccountType = "currentAccountType"
        const val themeIndex = "themeIndex"
        const val customPrimaryColor = "customPrimaryColor"
        const val darkTheme = "darkTheme"
        const val amoledDarkTheme = "amoledDarkTheme"
        const val basicFonts = "basicFonts"

        // Feeds page
        const val feedsFilterBarStyle = "feedsFilterBarStyle"
        const val feedsFilterBarPadding = "feedsFilterBarPadding"
        const val feedsFilterBarTonalElevation = "feedsFilterBarTonalElevation"
        const val feedsTopBarTonalElevation = "feedsTopBarTonalElevation"
        const val feedsGroupListExpand = "feedsGroupListExpand"
        const val feedsGroupListTonalElevation = "feedsGroupListTonalElevation"
        const val feedsDailyBriefBanner = "feedsDailyBriefBanner"
        const val dailyBriefMaxArticles = "dailyBriefMaxArticles"
        const val dailyBriefGlobalRetentionDays = "dailyBriefGlobalRetentionDays"
        const val dailyBriefUnreadRetentionDays = "dailyBriefUnreadRetentionDays"
        const val dailyBriefSourceFilterMode = "dailyBriefSourceFilterMode"
        const val dailyBriefSourceGroupIds = "dailyBriefSourceGroupIds"
        const val dailyBriefSourceFeedIds = "dailyBriefSourceFeedIds"
        const val dailyBriefSourceFiltersByAccount = "dailyBriefSourceFiltersByAccount"
        const val aiDailyBriefPrompt = "aiDailyBriefPrompt"
        const val aiValueScoreEnabled = "aiValueScoreEnabled"
        const val aiValueScoreCriteria = "aiValueScoreCriteria"
        const val azureTtsEnabled = "azureTtsEnabled"
        const val azureTtsEndpoint = "azureTtsEndpoint"
        const val azureTtsApiKey = "azureTtsApiKey"
        const val azureTtsVoice = "azureTtsVoice"
        const val azureTtsScopeFullArticle = "azureTtsScopeFullArticle"
        const val azureTtsScopeSummary = "azureTtsScopeSummary"
        const val azureTtsScopeDailyBrief = "azureTtsScopeDailyBrief"
        const val onlineTtsProvider = "onlineTtsProvider"
        const val onlineTtsProviderConfigsJson = "onlineTtsProviderConfigsJson"
        const val dailyBriefAutoBackfill = "dailyBriefAutoBackfill"
        const val dailyBriefAutoBackfillDays = "dailyBriefAutoBackfillDays"

        // Flow page
        const val flowFilterBarStyle = "flowFilterBarStyle"
        const val flowFilterBarPadding = "flowFilterBarPadding"
        const val flowFilterBarTonalElevation = "flowFilterBarTonalElevation"
        const val flowTopBarTonalElevation = "flowTopBarTonalElevation"
        const val flowArticleListFeedIcon = "flowArticleListFeedIcon"
        const val flowArticleListFeedName = "flowArticleListFeedName"
        const val flowArticleListImage = "flowArticleListImage"
        const val flowArticleListDesc = "flowArticleListDescription"
        const val flowArticleListAiSummary = "flowArticleListAiSummary"
        const val flowArticleListTime = "flowArticleListTime"
        const val flowArticleListDateStickyHeader = "flowArticleListDateStickyHeader"
        const val flowArticleListTonalElevation = "flowArticleListTonalElevation"
        const val flowArticleListReadIndicator = "flowArticleListReadStatusIndicator"
        const val flowSortUnreadArticles = "flowArticleListSortUnreadArticles"

        // Reading page
        const val readingRenderer = "readingRender"
        const val readingTraditionalChineseConversion = "readingTraditionalChineseConversion"
        const val readingBoldCharacters = "readingBoldCharacters"
        const val readingPageTonalElevation = "readingPageTonalElevation"
        const val readingTtsMiniPlayer = "readingTtsMiniPlayer"
        const val readingTtsMiniPlayerDockSide = "readingTtsMiniPlayerDockSide"
        const val readingTtsMiniPlayerVerticalRatio = "readingTtsMiniPlayerVerticalRatio"
        const val readingTextFontSize = "readingTextFontSize"
        const val readingTextLineHeight = "readingTextLineHeight"
        const val readingTextLetterSpacing = "readingTextLetterSpacing"
        const val readingTextHorizontalPadding = "readingTextHorizontalPadding"
        const val readingTextBold = "readingTextBold"
        const val readingTextAlign = "readingTextAlign"
        const val readingTitleAlign = "readingTitleAlign"
        const val readingSubheadAlign = "readingSubheadAlign"
        const val readingTheme = "readingTheme"
        const val readingFonts = "readingFonts"
        const val readingAutoHideToolbar = "readingAutoHideToolbar"
        const val readingTitleBold = "readingTitleBold"
        const val readingSubheadBold = "readingSubheadBold"
        const val readingTitleUpperCase = "readingTitleUpperCase"
        const val readingSubheadUpperCase = "readingSubheadUpperCase"
        const val readingImageMaximize = "readingImageMaximize"
        const val readingImageHorizontalPadding = "readingImageHorizontalPadding"
        const val readingImageRoundedCorners = "readingImageRoundedCorners"

        // Interaction
        const val initialPage = "initialPage"
        const val initialFilter = "initialFilter"
        const val swipeStartAction = "swipeStartAction"
        const val swipeEndAction = "swipeEndAction"
        const val markAsReadOnScroll = "markAsReadOnScroll"
        const val hideEmptyGroups = "hideEmptyGroups"
        const val pullToLoadNextFeed = "pullToLoadNextFeed"
        const val pullToSwitchArticle = "pullToSwitchArticle"
        const val openLink = "openLink"
        const val openLinkAppSpecificBrowser = "openLinkAppSpecificBrowser"
        const val sharedContent = "sharedContent"
        const val ttsQueueSnapshot = "ttsQueueSnapshot"
        const val commuteBriefGroupIds = "commuteBriefGroupIds"
        const val commuteBriefFeedIds = "commuteBriefFeedIds"
        const val commuteBriefDurationMinutes = "commuteBriefDurationMinutes"
        const val commuteBriefMarkReadOnComplete = "commuteBriefMarkReadOnComplete"

        // Languages
        const val languages = "languages"

        // AI
        const val aiBaseUrl = "aiBaseUrl"
        const val aiApiKey = "aiApiKey"
        const val aiModel = "aiModel"
        const val aiConfigPresets = "aiConfigPresets"
        const val aiCurrentPresetId = "aiCurrentPresetId"
        const val aiScenePresetBindings = "aiScenePresetBindings"
        const val aiSummarizationPrompt = "aiSummarizationPrompt"
        const val aiSummaryMinLength = "aiSummaryMinLength"
        const val aiCommuteBriefRecommendationPrompt = "aiCommuteBriefRecommendationPrompt"
        const val aiTranslationPrompt = "aiTranslationPrompt"
        const val aiChatPrompt = "aiChatPrompt"
        const val aiBackgroundSummary = "aiBackgroundSummary"
        const val aiBackgroundSummaryLimit = "aiBackgroundSummaryLimit"
        const val aiBackgroundSummaryBackfillOnSync = "aiBackgroundSummaryBackfillOnSync"

        val keys: MutableMap<String, DataStoreKey<*>> =
            mutableMapOf(
                // Version
                isFirstLaunch to
                    DataStoreKey(booleanPreferencesKey(isFirstLaunch), Boolean::class.java),
                newVersionPublishDate to
                    DataStoreKey(stringPreferencesKey(newVersionPublishDate), String::class.java),
                newVersionLog to
                    DataStoreKey(stringPreferencesKey(newVersionLog), String::class.java),
                newVersionSizeString to
                    DataStoreKey(stringPreferencesKey(newVersionSizeString), String::class.java),
                newVersionDownloadUrl to
                    DataStoreKey(stringPreferencesKey(newVersionDownloadUrl), String::class.java),
                newVersionNumber to
                    DataStoreKey(stringPreferencesKey(newVersionNumber), String::class.java),
                skipVersionNumber to
                    DataStoreKey(stringPreferencesKey(skipVersionNumber), String::class.java),
                currentAccountId to
                    DataStoreKey(intPreferencesKey(currentAccountId), Int::class.java),
                currentAccountType to
                    DataStoreKey(intPreferencesKey(currentAccountType), Int::class.java),
                themeIndex to DataStoreKey(intPreferencesKey(themeIndex), Int::class.java),
                customPrimaryColor to
                    DataStoreKey(stringPreferencesKey(customPrimaryColor), String::class.java),
                darkTheme to DataStoreKey(intPreferencesKey(darkTheme), Int::class.java),
                amoledDarkTheme to
                    DataStoreKey(booleanPreferencesKey(amoledDarkTheme), Boolean::class.java),
                basicFonts to DataStoreKey(intPreferencesKey(basicFonts), Int::class.java),
                // Feeds page
                feedsFilterBarStyle to
                    DataStoreKey(intPreferencesKey(feedsFilterBarStyle), Int::class.java),
                feedsFilterBarPadding to
                    DataStoreKey(intPreferencesKey(feedsFilterBarPadding), Int::class.java),
                feedsFilterBarTonalElevation to
                    DataStoreKey(intPreferencesKey(feedsFilterBarTonalElevation), Int::class.java),
                feedsTopBarTonalElevation to
                    DataStoreKey(intPreferencesKey(feedsTopBarTonalElevation), Int::class.java),
                feedsGroupListExpand to
                    DataStoreKey(booleanPreferencesKey(feedsGroupListExpand), Boolean::class.java),
                feedsGroupListTonalElevation to
                    DataStoreKey(intPreferencesKey(feedsGroupListTonalElevation), Int::class.java),
                feedsDailyBriefBanner to
                    DataStoreKey(booleanPreferencesKey(feedsDailyBriefBanner), Boolean::class.java),
                dailyBriefMaxArticles to
                    DataStoreKey(intPreferencesKey(dailyBriefMaxArticles), Int::class.java),
                dailyBriefGlobalRetentionDays to
                    DataStoreKey(
                        intPreferencesKey(dailyBriefGlobalRetentionDays),
                        Int::class.java,
                    ),
                dailyBriefUnreadRetentionDays to
                    DataStoreKey(
                        intPreferencesKey(dailyBriefUnreadRetentionDays),
                        Int::class.java,
                    ),
                dailyBriefSourceFilterMode to
                    DataStoreKey(
                        intPreferencesKey(dailyBriefSourceFilterMode),
                        Int::class.java,
                    ),
                dailyBriefSourceGroupIds to
                    DataStoreKey(
                        stringPreferencesKey(dailyBriefSourceGroupIds),
                        String::class.java,
                    ),
                dailyBriefSourceFeedIds to
                    DataStoreKey(
                        stringPreferencesKey(dailyBriefSourceFeedIds),
                        String::class.java,
                    ),
                dailyBriefSourceFiltersByAccount to
                    DataStoreKey(
                        stringPreferencesKey(dailyBriefSourceFiltersByAccount),
                        String::class.java,
                    ),
                aiDailyBriefPrompt to
                    DataStoreKey(
                        stringPreferencesKey(aiDailyBriefPrompt),
                        String::class.java,
                    ),
                aiValueScoreEnabled to
                    DataStoreKey(
                        booleanPreferencesKey(aiValueScoreEnabled),
                        Boolean::class.java,
                    ),
                aiValueScoreCriteria to
                    DataStoreKey(
                        stringPreferencesKey(aiValueScoreCriteria),
                        String::class.java,
                    ),
                azureTtsEnabled to
                    DataStoreKey(
                        booleanPreferencesKey(azureTtsEnabled),
                        Boolean::class.java,
                    ),
                azureTtsEndpoint to
                    DataStoreKey(
                        stringPreferencesKey(azureTtsEndpoint),
                        String::class.java,
                    ),
                azureTtsApiKey to
                    DataStoreKey(
                        stringPreferencesKey(azureTtsApiKey),
                        String::class.java,
                    ),
                azureTtsVoice to
                    DataStoreKey(
                        stringPreferencesKey(azureTtsVoice),
                        String::class.java,
                    ),
                azureTtsScopeFullArticle to
                    DataStoreKey(
                        booleanPreferencesKey(azureTtsScopeFullArticle),
                        Boolean::class.java,
                    ),
                azureTtsScopeSummary to
                    DataStoreKey(
                        booleanPreferencesKey(azureTtsScopeSummary),
                        Boolean::class.java,
                    ),
                azureTtsScopeDailyBrief to
                    DataStoreKey(
                        booleanPreferencesKey(azureTtsScopeDailyBrief),
                        Boolean::class.java,
                    ),
                onlineTtsProvider to
                    DataStoreKey(
                        stringPreferencesKey(onlineTtsProvider),
                        String::class.java,
                    ),
                onlineTtsProviderConfigsJson to
                    DataStoreKey(
                        stringPreferencesKey(onlineTtsProviderConfigsJson),
                        String::class.java,
                    ),
                dailyBriefAutoBackfill to
                    DataStoreKey(
                        booleanPreferencesKey(dailyBriefAutoBackfill),
                        Boolean::class.java,
                    ),
                dailyBriefAutoBackfillDays to
                    DataStoreKey(
                        intPreferencesKey(dailyBriefAutoBackfillDays),
                        Int::class.java,
                    ),
                // Flow page
                flowFilterBarStyle to
                    DataStoreKey(intPreferencesKey(flowFilterBarStyle), Int::class.java),
                flowFilterBarPadding to
                    DataStoreKey(intPreferencesKey(flowFilterBarPadding), Int::class.java),
                flowFilterBarTonalElevation to
                    DataStoreKey(intPreferencesKey(flowFilterBarTonalElevation), Int::class.java),
                flowTopBarTonalElevation to
                    DataStoreKey(intPreferencesKey(flowTopBarTonalElevation), Int::class.java),
                flowArticleListFeedIcon to
                    DataStoreKey(
                        booleanPreferencesKey(flowArticleListFeedIcon),
                        Boolean::class.java,
                    ),
                flowArticleListFeedName to
                    DataStoreKey(
                        booleanPreferencesKey(flowArticleListFeedName),
                        Boolean::class.java,
                    ),
                flowArticleListImage to
                    DataStoreKey(booleanPreferencesKey(flowArticleListImage), Boolean::class.java),
                flowArticleListDesc to
                    DataStoreKey(booleanPreferencesKey(flowArticleListDesc), Boolean::class.java),
                flowArticleListAiSummary to
                    DataStoreKey(intPreferencesKey(flowArticleListAiSummary), Int::class.java),
                flowArticleListTime to
                    DataStoreKey(booleanPreferencesKey(flowArticleListTime), Boolean::class.java),
                flowArticleListDateStickyHeader to
                    DataStoreKey(
                        booleanPreferencesKey(flowArticleListDateStickyHeader),
                        Boolean::class.java,
                    ),
                flowArticleListTonalElevation to
                    DataStoreKey(intPreferencesKey(flowArticleListTonalElevation), Int::class.java),
                flowArticleListReadIndicator to
                    DataStoreKey(intPreferencesKey(flowArticleListReadIndicator), Int::class.java),
                flowSortUnreadArticles to
                    DataStoreKey(
                        booleanPreferencesKey(flowSortUnreadArticles),
                        Boolean::class.java,
                    ),
                // Reading page
                readingRenderer to
                    DataStoreKey(intPreferencesKey(readingRenderer), Int::class.java),
                readingTraditionalChineseConversion to
                    DataStoreKey(
                        intPreferencesKey(readingTraditionalChineseConversion),
                        Int::class.java,
                    ),
                readingBoldCharacters to
                    DataStoreKey(booleanPreferencesKey(readingBoldCharacters), Boolean::class.java),
                readingPageTonalElevation to
                    DataStoreKey(intPreferencesKey(readingPageTonalElevation), Int::class.java),
                readingTtsMiniPlayer to
                    DataStoreKey(booleanPreferencesKey(readingTtsMiniPlayer), Boolean::class.java),
                readingTtsMiniPlayerDockSide to
                    DataStoreKey(
                        stringPreferencesKey(readingTtsMiniPlayerDockSide),
                        String::class.java,
                    ),
                readingTtsMiniPlayerVerticalRatio to
                    DataStoreKey(
                        floatPreferencesKey(readingTtsMiniPlayerVerticalRatio),
                        Float::class.java,
                    ),
                readingTextFontSize to
                    DataStoreKey(intPreferencesKey(readingTextFontSize), Int::class.java),
                readingTextLineHeight to
                    DataStoreKey(floatPreferencesKey(readingTextLineHeight), Float::class.java),
                readingTextLetterSpacing to
                    DataStoreKey(floatPreferencesKey(readingTextLetterSpacing), Float::class.java),
                readingTextHorizontalPadding to
                    DataStoreKey(intPreferencesKey(readingTextHorizontalPadding), Int::class.java),
                readingTextBold to
                    DataStoreKey(booleanPreferencesKey(readingTextBold), Boolean::class.java),
                readingTextAlign to
                    DataStoreKey(intPreferencesKey(readingTextAlign), Int::class.java),
                readingTitleAlign to
                    DataStoreKey(intPreferencesKey(readingTitleAlign), Int::class.java),
                readingSubheadAlign to
                    DataStoreKey(intPreferencesKey(readingSubheadAlign), Int::class.java),
                readingTheme to DataStoreKey(intPreferencesKey(readingTheme), Int::class.java),
                readingFonts to DataStoreKey(intPreferencesKey(readingFonts), Int::class.java),
                readingAutoHideToolbar to
                    DataStoreKey(
                        booleanPreferencesKey(readingAutoHideToolbar),
                        Boolean::class.java,
                    ),
                readingTitleBold to
                    DataStoreKey(booleanPreferencesKey(readingTitleBold), Boolean::class.java),
                readingSubheadBold to
                    DataStoreKey(booleanPreferencesKey(readingSubheadBold), Boolean::class.java),
                readingTitleUpperCase to
                    DataStoreKey(booleanPreferencesKey(readingTitleUpperCase), Boolean::class.java),
                readingSubheadUpperCase to
                    DataStoreKey(
                        booleanPreferencesKey(readingSubheadUpperCase),
                        Boolean::class.java,
                    ),
                readingImageMaximize to
                    DataStoreKey(booleanPreferencesKey(readingImageMaximize), Boolean::class.java),
                readingImageHorizontalPadding to
                    DataStoreKey(intPreferencesKey(readingImageHorizontalPadding), Int::class.java),
                readingImageRoundedCorners to
                    DataStoreKey(intPreferencesKey(readingImageRoundedCorners), Int::class.java),
                // Interaction
                initialPage to DataStoreKey(intPreferencesKey(initialPage), Int::class.java),
                initialFilter to DataStoreKey(intPreferencesKey(initialFilter), Int::class.java),
                swipeStartAction to
                    DataStoreKey(intPreferencesKey(swipeStartAction), Int::class.java),
                swipeEndAction to DataStoreKey(intPreferencesKey(swipeEndAction), Int::class.java),
                markAsReadOnScroll to
                    DataStoreKey(booleanPreferencesKey(markAsReadOnScroll), Boolean::class.java),
                hideEmptyGroups to
                    DataStoreKey(booleanPreferencesKey(hideEmptyGroups), Boolean::class.java),
                pullToLoadNextFeed to
                    DataStoreKey(booleanPreferencesKey(pullToLoadNextFeed), Boolean::class.java),
                pullToSwitchArticle to
                    DataStoreKey(booleanPreferencesKey(pullToSwitchArticle), Boolean::class.java),
                openLink to DataStoreKey(intPreferencesKey(openLink), Int::class.java),
                openLinkAppSpecificBrowser to
                    DataStoreKey(
                        stringPreferencesKey(openLinkAppSpecificBrowser),
                        String::class.java,
                    ),
                sharedContent to DataStoreKey(intPreferencesKey(sharedContent), Int::class.java),
                ttsQueueSnapshot to
                    DataStoreKey(stringPreferencesKey(ttsQueueSnapshot), String::class.java),
                commuteBriefGroupIds to
                    DataStoreKey(stringPreferencesKey(commuteBriefGroupIds), String::class.java),
                commuteBriefFeedIds to
                    DataStoreKey(stringPreferencesKey(commuteBriefFeedIds), String::class.java),
                commuteBriefDurationMinutes to
                    DataStoreKey(intPreferencesKey(commuteBriefDurationMinutes), Int::class.java),
                commuteBriefMarkReadOnComplete to
                    DataStoreKey(booleanPreferencesKey(commuteBriefMarkReadOnComplete), Boolean::class.java),
                // Languages
                languages to DataStoreKey(intPreferencesKey(languages), Int::class.java),
                // AI
                aiBaseUrl to DataStoreKey(stringPreferencesKey(aiBaseUrl), String::class.java),
                aiApiKey to DataStoreKey(stringPreferencesKey(aiApiKey), String::class.java),
                aiModel to DataStoreKey(stringPreferencesKey(aiModel), String::class.java),
                aiConfigPresets to DataStoreKey(stringPreferencesKey(aiConfigPresets), String::class.java),
                aiCurrentPresetId to DataStoreKey(stringPreferencesKey(aiCurrentPresetId), String::class.java),
                aiScenePresetBindings to DataStoreKey(stringPreferencesKey(aiScenePresetBindings), String::class.java),
                aiSummarizationPrompt to DataStoreKey(stringPreferencesKey(aiSummarizationPrompt), String::class.java),
                aiSummaryMinLength to DataStoreKey(intPreferencesKey(aiSummaryMinLength), Int::class.java),
                aiCommuteBriefRecommendationPrompt to
                    DataStoreKey(stringPreferencesKey(aiCommuteBriefRecommendationPrompt), String::class.java),
                aiTranslationPrompt to DataStoreKey(stringPreferencesKey(aiTranslationPrompt), String::class.java),
                aiChatPrompt to DataStoreKey(stringPreferencesKey(aiChatPrompt), String::class.java),
                aiBackgroundSummary to
                    DataStoreKey(
                        booleanPreferencesKey(aiBackgroundSummary),
                        Boolean::class.java,
                    ),
                aiBackgroundSummaryLimit to
                    DataStoreKey(intPreferencesKey(aiBackgroundSummaryLimit), Int::class.java),
                aiBackgroundSummaryBackfillOnSync to
                    DataStoreKey(
                        booleanPreferencesKey(aiBackgroundSummaryBackfillOnSync),
                        Boolean::class.java,
                    ),
            )
    }
}

val ignorePreferencesOnExportAndImport =
    listOf(
        DataStoreKey.currentAccountId,
        DataStoreKey.currentAccountType,
        DataStoreKey.isFirstLaunch,
    )

val sensitivePreferenceKeys =
    setOf(
        DataStoreKey.aiApiKey,
        DataStoreKey.azureTtsApiKey,
    )

internal fun redactAiConfigPresetsJson(rawJson: String): String {
    if (rawJson.isBlank()) return rawJson
    return runCatching {
        val root = com.google.gson.JsonParser.parseString(rawJson)
        if (!root.isJsonArray) return@runCatching "[REDACTED]"
        root.asJsonArray.forEach { element ->
            if (element.isJsonObject) {
                val obj = element.asJsonObject
                val key = obj.get("apiKey")?.takeIf { it.isJsonPrimitive }?.asString
                if (!key.isNullOrBlank()) {
                    obj.addProperty("apiKey", "[REDACTED]")
                }
            }
        }
        Gson().toJson(root)
    }.getOrDefault("[REDACTED]")
}

internal fun redactOnlineTtsProviderConfigsJson(rawJson: String): String {
    if (rawJson.isBlank()) return rawJson
    return runCatching {
        val root = com.google.gson.JsonParser.parseString(rawJson)
        if (!root.isJsonObject) return@runCatching "[REDACTED]"
        root.asJsonObject.entrySet().forEach { (_, value) ->
            if (value.isJsonObject) {
                val obj = value.asJsonObject
                val key = obj.get("apiKey")?.takeIf { it.isJsonPrimitive }?.asString
                if (!key.isNullOrBlank()) {
                    obj.addProperty("apiKey", "[REDACTED]")
                }
            }
        }
        Gson().toJson(root)
    }.getOrDefault("[REDACTED]")
}

suspend fun Context.fromDataStoreToJSONString(redactSecrets: Boolean = false): String {
    val preferences = dataStore.data.first()
    val currentValues =
        preferences
            .asMap()
            .mapKeys { it.key.name }
            .filterKeys { it !in ignorePreferencesOnExportAndImport }
    val defaultValues = buildDefaultBackupPreferenceValues()
    val map: Map<String, Any> =
        PreferencesKey.keys.keys
            .filterNot { it in ignorePreferencesOnExportAndImport }
            .associateWith { key ->
                val rawValue = currentValues[key] ?: defaultValues.getValue(key)
                if (!redactSecrets) {
                    rawValue
                } else {
                    when {
                        key in sensitivePreferenceKeys ->
                            if ((rawValue as? String).isNullOrBlank()) "" else "[REDACTED]"
                        key == DataStoreKey.aiConfigPresets ->
                            redactAiConfigPresetsJson(rawValue as? String ?: "")
                        key == DataStoreKey.onlineTtsProviderConfigsJson ->
                            redactOnlineTtsProviderConfigsJson(rawValue as? String ?: "")
                        else -> rawValue
                    }
                }
            }
    return Gson().toJson(map)
}

suspend fun String.fromJSONStringToDataStore(
    context: Context,
    clearExisting: Boolean = false,
) {
    val gson = Gson()
    val type = object : TypeToken<Map<String, *>>() {}.type
    val deserializedMap: Map<String, Any> = gson.fromJson(this, type)
    context.dataStore.edit { preferences ->
        val preservedIgnoredEntries =
            preferences
                .asMap()
                .filterKeys { key -> key.name in ignorePreferencesOnExportAndImport }
                .toMap()

        if (clearExisting) {
            preferences.clear()
            preservedIgnoredEntries.forEach { (key, value) ->
                @Suppress("UNCHECKED_CAST")
                when (value) {
                    is Boolean -> preferences[key as Preferences.Key<Boolean>] = value
                    is Float -> preferences[key as Preferences.Key<Float>] = value
                    is Int -> preferences[key as Preferences.Key<Int>] = value
                    is Long -> preferences[key as Preferences.Key<Long>] = value
                    is String -> preferences[key as Preferences.Key<String>] = value
                }
            }
        }
        deserializedMap
            .filterKeys { it !in ignorePreferencesOnExportAndImport }
            .forEach { (keyString, value) ->
                val preferencesKey = PreferencesKey.keys[keyString]
                when (preferencesKey) {
                    is PreferencesKey.BooleanKey -> {
                        if (value is Boolean) preferences[preferencesKey.key] = value
                    }
                    is PreferencesKey.FloatKey -> {
                        if (value is Number) preferences[preferencesKey.key] = value.toFloat()
                    }
                    is PreferencesKey.IntKey -> {
                        if (value is Number) preferences[preferencesKey.key] = value.toInt()
                    }
                    is PreferencesKey.LongKey -> {
                        if (value is Number) preferences[preferencesKey.key] = value.toLong()
                    }
                    is PreferencesKey.StringKey -> {
                        if (value is String) preferences[preferencesKey.key] = value
                    }
                    null -> return@forEach
                }
            }
    }
}

private fun buildDefaultBackupPreferenceValues(): Map<String, Any> {
    val settings = Settings()
    return mapOf(
        PreferencesKey.newVersionPublishDate to settings.newVersionPublishDate,
        PreferencesKey.newVersionLog to settings.newVersionLog,
        PreferencesKey.newVersionSizeString to settings.newVersionSize,
        PreferencesKey.newVersionDownloadUrl to settings.newVersionDownloadUrl,
        PreferencesKey.newVersionNumber to settings.newVersionNumber.toString(),
        PreferencesKey.skipVersionNumber to settings.skipVersionNumber.toString(),
        PreferencesKey.themeIndex to settings.themeIndex,
        PreferencesKey.customPrimaryColor to settings.customPrimaryColor,
        PreferencesKey.darkTheme to settings.darkTheme.value,
        PreferencesKey.amoledDarkTheme to settings.amoledDarkTheme.value,
        PreferencesKey.basicFonts to settings.basicFonts.value,
        PreferencesKey.feedsFilterBarStyle to settings.feedsFilterBarStyle.value,
        PreferencesKey.feedsFilterBarPadding to settings.feedsFilterBarPadding,
        PreferencesKey.feedsFilterBarTonalElevation to settings.feedsFilterBarTonalElevation.value,
        PreferencesKey.feedsTopBarTonalElevation to settings.feedsTopBarTonalElevation.value,
        PreferencesKey.feedsGroupListExpand to settings.feedsGroupListExpand.value,
        PreferencesKey.feedsGroupListTonalElevation to settings.feedsGroupListTonalElevation.value,
        PreferencesKey.feedsDailyBriefBanner to settings.feedsDailyBriefBanner.value,
        PreferencesKey.dailyBriefMaxArticles to settings.dailyBriefMaxArticles.count,
        PreferencesKey.dailyBriefGlobalRetentionDays to settings.dailyBriefGlobalRetention.days,
        PreferencesKey.dailyBriefUnreadRetentionDays to settings.dailyBriefUnreadRetention.days,
        PreferencesKey.dailyBriefSourceFilterMode to settings.dailyBriefSourceFilterMode.value,
        PreferencesKey.dailyBriefSourceGroupIds to settings.dailyBriefSourceGroupIds,
        PreferencesKey.dailyBriefSourceFeedIds to settings.dailyBriefSourceFeedIds,
        PreferencesKey.dailyBriefSourceFiltersByAccount to
            settings.dailyBriefSourceFiltersByAccount,
        PreferencesKey.aiDailyBriefPrompt to settings.aiDailyBriefPrompt.value,
        PreferencesKey.aiValueScoreEnabled to settings.aiValueScoreEnabled.value,
        PreferencesKey.aiValueScoreCriteria to settings.aiValueScoreCriteria.value,
        PreferencesKey.azureTtsEnabled to settings.azureTtsConfig.enabled,
        PreferencesKey.azureTtsEndpoint to settings.azureTtsConfig.endpointOrRegion,
        PreferencesKey.azureTtsApiKey to settings.azureTtsConfig.apiKey,
        PreferencesKey.azureTtsVoice to settings.azureTtsConfig.voiceName,
        PreferencesKey.azureTtsScopeFullArticle to settings.azureTtsConfig.enableForFullArticle,
        PreferencesKey.azureTtsScopeSummary to settings.azureTtsConfig.enableForSummary,
        PreferencesKey.azureTtsScopeDailyBrief to settings.azureTtsConfig.enableForDailyBrief,
        PreferencesKey.onlineTtsProvider to settings.azureTtsConfig.provider.id,
        PreferencesKey.onlineTtsProviderConfigsJson to settings.azureTtsConfig.providerConfigsJson,
        PreferencesKey.dailyBriefAutoBackfill to settings.dailyBriefAutoBackfill.value,
        PreferencesKey.dailyBriefAutoBackfillDays to settings.dailyBriefAutoBackfillDays.days,
        PreferencesKey.flowFilterBarStyle to settings.flowFilterBarStyle.value,
        PreferencesKey.flowFilterBarPadding to settings.flowFilterBarPadding,
        PreferencesKey.flowFilterBarTonalElevation to settings.flowFilterBarTonalElevation.value,
        PreferencesKey.flowTopBarTonalElevation to settings.flowTopBarTonalElevation.value,
        PreferencesKey.flowArticleListFeedIcon to settings.flowArticleListFeedIcon.value,
        PreferencesKey.flowArticleListFeedName to settings.flowArticleListFeedName.value,
        PreferencesKey.flowArticleListImage to settings.flowArticleListImage.value,
        PreferencesKey.flowArticleListDesc to settings.flowArticleListDesc.value,
        PreferencesKey.flowArticleListAiSummary to settings.flowArticleListAiSummary.value,
        PreferencesKey.flowArticleListTime to settings.flowArticleListTime.value,
        PreferencesKey.flowArticleListDateStickyHeader to
            settings.flowArticleListDateStickyHeader.value,
        PreferencesKey.flowArticleListTonalElevation to settings.flowArticleListTonalElevation.value,
        PreferencesKey.flowArticleListReadIndicator to settings.flowArticleListReadIndicator.value,
        PreferencesKey.flowSortUnreadArticles to settings.flowSortUnreadArticles.value,
        PreferencesKey.readingRenderer to settings.readingRenderer.value,
        PreferencesKey.readingTraditionalChineseConversion to
            settings.readingTraditionalChineseConversion.value,
        PreferencesKey.readingBoldCharacters to settings.readingBoldCharacters.value,
        PreferencesKey.readingPageTonalElevation to settings.readingPageTonalElevation.value,
        PreferencesKey.readingTtsMiniPlayer to settings.readingTtsMiniPlayer.value,
        PreferencesKey.readingTtsMiniPlayerDockSide to settings.readingTtsMiniPlayerDockSide,
        PreferencesKey.readingTtsMiniPlayerVerticalRatio to
            settings.readingTtsMiniPlayerVerticalRatio,
        PreferencesKey.readingTextFontSize to settings.readingTextFontSize,
        PreferencesKey.readingTextLineHeight to settings.readingTextLineHeight,
        PreferencesKey.readingTextLetterSpacing to settings.readingLetterSpacing,
        PreferencesKey.readingTextHorizontalPadding to settings.readingTextHorizontalPadding,
        PreferencesKey.readingTextBold to settings.readingTextBold.value,
        PreferencesKey.readingTextAlign to settings.readingTextAlign.value,
        PreferencesKey.readingTitleAlign to settings.readingTitleAlign.value,
        PreferencesKey.readingSubheadAlign to settings.readingSubheadAlign.value,
        PreferencesKey.readingTheme to settings.readingTheme.value,
        PreferencesKey.readingFonts to settings.readingFonts.value,
        PreferencesKey.readingAutoHideToolbar to settings.readingAutoHideToolbar.value,
        PreferencesKey.readingTitleBold to settings.readingTitleBold.value,
        PreferencesKey.readingSubheadBold to settings.readingSubheadBold.value,
        PreferencesKey.readingTitleUpperCase to settings.readingTitleUpperCase.value,
        PreferencesKey.readingSubheadUpperCase to settings.readingSubheadUpperCase.value,
        PreferencesKey.readingImageMaximize to settings.readingImageMaximize.value,
        PreferencesKey.readingImageHorizontalPadding to settings.readingImageHorizontalPadding,
        PreferencesKey.readingImageRoundedCorners to settings.readingImageRoundedCorners,
        PreferencesKey.initialPage to settings.initialPage.value,
        PreferencesKey.initialFilter to settings.initialFilter.value,
        PreferencesKey.swipeStartAction to settings.swipeStartAction.action,
        PreferencesKey.swipeEndAction to settings.swipeEndAction.action,
        PreferencesKey.markAsReadOnScroll to settings.markAsReadOnScroll.value,
        PreferencesKey.hideEmptyGroups to settings.hideEmptyGroups.value,
        PreferencesKey.pullToLoadNextFeed to settings.pullToSwitchFeed.value,
        PreferencesKey.pullToSwitchArticle to settings.pullToSwitchArticle.value,
        PreferencesKey.openLink to settings.openLink.value,
        PreferencesKey.openLinkAppSpecificBrowser to
            settings.openLinkSpecificBrowser.packageName.orEmpty(),
        PreferencesKey.sharedContent to settings.sharedContent.value,
        PreferencesKey.ttsQueueSnapshot to "",
        PreferencesKey.commuteBriefGroupIds to settings.commuteBriefGroupIds,
        PreferencesKey.commuteBriefFeedIds to settings.commuteBriefFeedIds,
        PreferencesKey.commuteBriefDurationMinutes to settings.commuteBriefDuration.minutes,
        PreferencesKey.commuteBriefMarkReadOnComplete to settings.commuteBriefMarkReadOnComplete.value,
        PreferencesKey.languages to settings.languages.value,
        PreferencesKey.aiBaseUrl to settings.aiBaseUrl.value,
        PreferencesKey.aiApiKey to settings.aiApiKey.value,
        PreferencesKey.aiModel to settings.aiModel.value,
        PreferencesKey.aiConfigPresets to "",
        PreferencesKey.aiCurrentPresetId to "",
        PreferencesKey.aiScenePresetBindings to "",
        PreferencesKey.aiSummarizationPrompt to settings.aiSummarizationPrompt.value,
        PreferencesKey.aiSummaryMinLength to settings.aiSummaryMinLength.value,
        PreferencesKey.aiCommuteBriefRecommendationPrompt to settings.aiCommuteBriefRecommendationPrompt.value,
        PreferencesKey.aiTranslationPrompt to settings.aiTranslationPrompt.value,
        PreferencesKey.aiChatPrompt to settings.aiChatPrompt.value,
        PreferencesKey.aiBackgroundSummary to settings.aiBackgroundSummary.value,
        PreferencesKey.aiBackgroundSummaryLimit to settings.aiBackgroundSummaryLimit.value,
        PreferencesKey.aiBackgroundSummaryBackfillOnSync to settings.aiBackgroundSummaryBackfillOnSync.value,
    )
}
