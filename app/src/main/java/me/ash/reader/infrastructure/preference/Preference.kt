package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.PreferencesKey

sealed class Preference {

    abstract fun put(context: Context, scope: CoroutineScope)
}

fun Preferences.toSettings(): Settings {
    val defaultSettings = Settings()
    val presetState = readAiConfigPresetState() ?: readLegacyAiConfigPresetState()
    val currentPreset = presetState?.presets?.firstOrNull { it.id == presetState.currentPresetId }
    val validPresetIds = presetState?.presets.orEmpty().mapTo(hashSetOf()) { it.id }
    return Settings(
        // Version
        newVersionNumber = NewVersionNumberPreference.fromPreferences(this),
        skipVersionNumber = SkipVersionNumberPreference.fromPreferences(this),
        newVersionPublishDate = NewVersionPublishDatePreference.fromPreferences(this),
        newVersionLog = NewVersionLogPreference.fromPreferences(this),
        newVersionSize = NewVersionSizePreference.fromPreferences(this),
        newVersionDownloadUrl = NewVersionDownloadUrlPreference.fromPreferences(this),

        // Theme
        themeIndex = ThemeIndexPreference.fromPreferences(this),
        customPrimaryColor = CustomPrimaryColorPreference.fromPreferences(this),
        darkTheme = DarkThemePreference.fromPreferences(this),
        amoledDarkTheme = AmoledDarkThemePreference.fromPreferences(this),
        basicFonts = BasicFontsPreference.fromPreferences(this),

        // Feeds page
        feedsFilterBarStyle = FeedsFilterBarStylePreference.fromPreferences(this),
        feedsFilterBarPadding = FeedsFilterBarPaddingPreference.fromPreferences(this),
        feedsFilterBarTonalElevation = FeedsFilterBarTonalElevationPreference.fromPreferences(this),
        feedsTopBarTonalElevation = FeedsTopBarTonalElevationPreference.fromPreferences(this),
        feedsGroupListExpand = FeedsGroupListExpandPreference.fromPreferences(this),
        feedsGroupListTonalElevation = FeedsGroupListTonalElevationPreference.fromPreferences(this),
        feedsDailyBriefBanner = FeedsDailyBriefBannerPreference.fromPreferences(this),
        dailyBriefMaxArticles = DailyBriefMaxArticlesPreference.fromPreferences(this),
        dailyBriefGlobalRetention = DailyBriefGlobalRetentionPreference.fromPreferences(this),
        dailyBriefUnreadRetention = DailyBriefUnreadRetentionPreference.fromPreferences(this),
        dailyBriefSourceFilterMode = DailyBriefSourceFilterMode.fromPreferences(this),
        dailyBriefSourceGroupIds =
            (DataStoreKey.keys[DataStoreKey.dailyBriefSourceGroupIds]?.key
                    as? Preferences.Key<String>)
                ?.let { this[it] }
                .orEmpty(),
        dailyBriefSourceFeedIds =
            (DataStoreKey.keys[DataStoreKey.dailyBriefSourceFeedIds]?.key
                    as? Preferences.Key<String>)
                ?.let { this[it] }
                .orEmpty(),
        dailyBriefSourceFiltersByAccount =
            (DataStoreKey.keys[DataStoreKey.dailyBriefSourceFiltersByAccount]?.key
                    as? Preferences.Key<String>)
                ?.let { this[it] }
                .orEmpty(),
        aiDailyBriefPrompt = AiDailyBriefPromptPreference.fromPreferences(this),
        aiValueScoreEnabled = AiValueScoreEnabledPreference.fromPreferences(this),
        aiValueScoreCriteria = AiValueScoreCriteriaPreference.fromPreferences(this),
        azureTtsConfig = AzureTtsConfig.fromPreferences(this),
        dailyBriefAutoBackfill = DailyBriefAutoBackfillPreference.fromPreferences(this),
        dailyBriefAutoBackfillDays = DailyBriefAutoBackfillDaysPreference.fromPreferences(this),

        // Flow page
        flowFilterBarStyle = FlowFilterBarStylePreference.fromPreferences(this),
        flowFilterBarPadding = FlowFilterBarPaddingPreference.fromPreferences(this),
        flowFilterBarTonalElevation = FlowFilterBarTonalElevationPreference.fromPreferences(this),
        flowTopBarTonalElevation = FlowTopBarTonalElevationPreference.fromPreferences(this),
        flowArticleListFeedIcon = FlowArticleListFeedIconPreference.fromPreferences(this),
        flowArticleListFeedName = FlowArticleListFeedNamePreference.fromPreferences(this),
        flowArticleListImage = FlowArticleListImagePreference.fromPreferences(this),
        flowArticleListDesc = FlowArticleListDescPreference.fromPreferences(this),
        flowArticleListAiSummary = FlowArticleListAiSummaryPreference.fromPreferences(this),
        flowArticleListTime = FlowArticleListTimePreference.fromPreferences(this),
        flowArticleListDateStickyHeader = FlowArticleListDateStickyHeaderPreference.fromPreferences(
            this
        ),
        flowArticleListReadIndicator = FlowArticleReadIndicatorPreference.fromPreferences(this),
        flowArticleListTonalElevation = FlowArticleListTonalElevationPreference.fromPreferences(this),
        flowSortUnreadArticles = SortUnreadArticlesPreference.fromPreferences(this),

        // Reading page
        readingRenderer = ReadingRendererPreference.fromPreferences(this),
        readingTraditionalChineseConversion = TraditionalChineseConversionPreference.fromPreferences(this),
        readingBoldCharacters = ReadingBoldCharactersPreference.fromPreferences(this),
        readingTheme = ReadingThemePreference.fromPreferences(this),
        readingPageTonalElevation = ReadingPageTonalElevationPreference.fromPreferences(this),
        readingAutoHideToolbar = ReadingAutoHideToolbarPreference.fromPreferences(this),
        readingTtsMiniPlayer = ReadingTtsMiniPlayerPreference.fromPreferences(this),
        readingTtsMiniPlayerDockSide =
            (PreferencesKey.keys[PreferencesKey.readingTtsMiniPlayerDockSide] as? PreferencesKey.StringKey)
                ?.let { this[it.key] } ?: defaultSettings.readingTtsMiniPlayerDockSide,
        readingTtsMiniPlayerVerticalRatio =
            (PreferencesKey.keys[PreferencesKey.readingTtsMiniPlayerVerticalRatio] as? PreferencesKey.FloatKey)
                ?.let { this[it.key] } ?: defaultSettings.readingTtsMiniPlayerVerticalRatio,
        readingTextFontSize = ReadingTextFontSizePreference.fromPreferences(this),
        readingTextLineHeight = ReadingTextLineHeightPreference.fromPreferences(this),
        readingLetterSpacing = ReadingTextLetterSpacingPreference.fromPreferences(this),
        readingTextHorizontalPadding = ReadingTextHorizontalPaddingPreference.fromPreferences(this),
        readingTextAlign = ReadingTextAlignPreference.fromPreferences(this),
        readingTextBold = ReadingTextBoldPreference.fromPreferences(this),
        readingTitleAlign = ReadingTitleAlignPreference.fromPreferences(this),
        readingSubheadAlign = ReadingSubheadAlignPreference.fromPreferences(this),
        readingFonts = ReadingFontsPreference.fromPreferences(this),
        readingTitleBold = ReadingTitleBoldPreference.fromPreferences(this),
        readingSubheadBold = ReadingSubheadBoldPreference.fromPreferences(this),
        readingTitleUpperCase = ReadingTitleUpperCasePreference.fromPreferences(this),
        readingSubheadUpperCase = ReadingSubheadUpperCasePreference.fromPreferences(this),
        readingImageHorizontalPadding = ReadingImageHorizontalPaddingPreference.fromPreferences(this),
        readingImageRoundedCorners = ReadingImageRoundedCornersPreference.fromPreferences(this),
        readingImageMaximize = ReadingImageMaximizePreference.fromPreferences(this),

        // Interaction
        initialPage = InitialPagePreference.fromPreferences(this),
        initialFilter = InitialFilterPreference.fromPreferences(this),
        swipeStartAction = SwipeStartActionPreference.fromPreferences(this),
        swipeEndAction = SwipeEndActionPreference.fromPreferences(this),
        markAsReadOnScroll = MarkAsReadOnScrollPreference.fromPreferences(this),
        hideEmptyGroups = HideEmptyGroupsPreference.fromPreferences(this),
        pullToSwitchFeed = PullToLoadNextFeedPreference.fromPreference(this),
        pullToSwitchArticle = PullToSwitchArticlePreference.fromPreference(this),
        openLink = OpenLinkPreference.fromPreferences(this),
        openLinkSpecificBrowser = OpenLinkSpecificBrowserPreference.fromPreferences(this),
        sharedContent = SharedContentPreference.fromPreferences(this),
        commuteBriefGroupIds =
            this[DataStoreKey.keys[DataStoreKey.commuteBriefGroupIds]?.key as Preferences.Key<String>].orEmpty(),
        commuteBriefFeedIds =
            this[DataStoreKey.keys[DataStoreKey.commuteBriefFeedIds]?.key as Preferences.Key<String>].orEmpty(),
        commuteBriefDuration = CommuteBriefDurationPreference.fromPreferences(this),
        commuteBriefMarkReadOnComplete = CommuteBriefMarkReadOnCompletePreference.fromPreferences(this),

        // Languages
        languages = LanguagesPreference.fromPreferences(this),

        // AI
        aiConfigPresets = presetState?.presets.orEmpty(),
        aiCurrentPresetId = presetState?.currentPresetId.orEmpty(),
        aiScenePresetBindings = readAiScenePresetBindings(validPresetIds),
        aiBaseUrl = currentPreset?.let { AiBaseUrlPreference(it.baseUrl) } ?: AiBaseUrlPreference.fromPreferences(this),
        aiApiKey = currentPreset?.let { AiApiKeyPreference(it.apiKey) } ?: AiApiKeyPreference.fromPreferences(this),
        aiModel = currentPreset?.let { AiModelPreference(it.model) } ?: AiModelPreference.fromPreferences(this),
        aiSummarizationPrompt = AiSummarizationPromptPreference.fromPreferences(this),
        aiSummaryMinLength = AiSummaryMinLengthPreference.fromPreferences(this),
        aiCommuteBriefRecommendationPrompt = AiCommuteBriefRecommendationPromptPreference.fromPreferences(this),
        aiTranslationPrompt = AiTranslationPromptPreference.fromPreferences(this),
        aiChatPrompt = AiChatPromptPreference.fromPreferences(this),
        aiBackgroundSummary = AiBackgroundSummaryPreference.fromPreferences(this),
        aiBackgroundSummaryLimit = AiBackgroundSummaryLimitPreference.fromPreferences(this),
        aiBackgroundSummaryBackfillOnSync = AiBackgroundSummaryBackfillOnSyncPreference.fromPreferences(this),
    )
}
