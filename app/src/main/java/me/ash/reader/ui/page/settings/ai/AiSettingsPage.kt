package me.ash.reader.ui.page.settings.ai

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import me.ash.reader.R
import me.ash.reader.infrastructure.android.formatCompactCount
import me.ash.reader.infrastructure.preference.LocalAiApiKey
import me.ash.reader.infrastructure.preference.LocalAiBaseUrl
import me.ash.reader.domain.service.PendingAiSummaryEnqueuer
import me.ash.reader.domain.model.ai.AiSummaryRunTrigger
import me.ash.reader.domain.model.ai.MissingArticleCursor
import me.ash.reader.domain.model.ai.MissingSummaryArticle
import me.ash.reader.infrastructure.preference.LocalSettings
import me.ash.reader.infrastructure.preference.AiBackgroundSummaryLimitPreference
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.resolveAiConfig
import me.ash.reader.infrastructure.preference.LocalAiBackgroundSummary
import me.ash.reader.infrastructure.preference.LocalAiBackgroundSummaryBackfillOnSync
import me.ash.reader.infrastructure.preference.LocalAiBackgroundSummaryLimit
import me.ash.reader.infrastructure.preference.LocalAiModel
import me.ash.reader.infrastructure.preference.LocalAiChatPrompt
import me.ash.reader.infrastructure.preference.LocalAiCommuteBriefRecommendationPrompt
import me.ash.reader.infrastructure.preference.LocalAiSummarizationPrompt
import me.ash.reader.infrastructure.preference.AiSummaryMinLengthPreference
import me.ash.reader.infrastructure.preference.LocalAiSummaryMinLength
import me.ash.reader.infrastructure.preference.LocalAiTranslationPrompt
import me.ash.reader.domain.repository.DEFAULT_AI_DAILY_BRIEF_PROMPT
import me.ash.reader.domain.repository.resolveAiDailyBriefPrompt
import me.ash.reader.infrastructure.preference.DailyBriefAutoBackfillDaysPreference
import me.ash.reader.infrastructure.preference.DailyBriefGlobalRetentionPreference
import me.ash.reader.infrastructure.preference.DailyBriefMaxArticlesPreference
import me.ash.reader.infrastructure.preference.DailyBriefUnreadRetentionPreference
import me.ash.reader.infrastructure.preference.LocalAiDailyBriefPrompt
import me.ash.reader.infrastructure.preference.LocalAiValueScoreCriteria
import me.ash.reader.infrastructure.preference.LocalAiValueScoreEnabled
import me.ash.reader.infrastructure.preference.LocalDailyBriefAutoBackfill
import me.ash.reader.infrastructure.preference.LocalDailyBriefAutoBackfillDays
import me.ash.reader.infrastructure.preference.LocalDailyBriefGlobalRetention
import me.ash.reader.infrastructure.preference.LocalDailyBriefMaxArticles
import me.ash.reader.infrastructure.preference.LocalDailyBriefUnreadRetention
import me.ash.reader.infrastructure.preference.LocalFeedsDailyBriefBanner
import me.ash.reader.infrastructure.preference.dailyBriefSourceFilterForAccount
import me.ash.reader.infrastructure.preference.formatDailyBriefSourceFilterBadgeText
import me.ash.reader.infrastructure.preference.not
import me.ash.reader.infrastructure.preference.saveDailyBriefSourceFilter
import me.ash.reader.infrastructure.preference.summary
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.component.ai.AiSummaryRunDetailsDialog
import me.ash.reader.ui.component.ai.DailyBriefSourceFilterDialog
import me.ash.reader.ui.component.ai.formatAiSummaryRunProgress
import me.ash.reader.ui.page.home.reading.AI_VALUE_SCORE_TEMPLATES
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_CHAT_PROMPT
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_COMMUTE_BRIEF_RECOMMENDATION_PROMPT
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_SUMMARIZATION_PROMPT
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_TRANSLATION_PROMPT
import me.ash.reader.ui.page.home.reading.DEFAULT_AI_VALUE_SCORE_CRITERIA
import me.ash.reader.ui.page.home.reading.resolveAiChatPrompt
import me.ash.reader.ui.page.home.reading.resolveAiCommuteBriefRecommendationPrompt
import me.ash.reader.ui.page.home.reading.resolveAiSummarizationPrompt
import me.ash.reader.ui.page.home.reading.resolveAiTranslationPrompt
import me.ash.reader.ui.page.home.reading.resolveAiValueScoreCriteria
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.DateFormat
import me.ash.reader.ui.ext.toString
import me.ash.reader.ui.page.settings.SettingItem
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun AiSettingsPage(
    aiSettingsViewModel: AiSettingsViewModel = hiltViewModel(),
    onBack: () -> Unit,
    navigateToPresetManager: () -> Unit,
    navigateToUsageAndBalance: () -> Unit = {},
) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val aiBaseUrl = LocalAiBaseUrl.current
    val aiApiKey = LocalAiApiKey.current
    val aiModel = LocalAiModel.current
    val aiSummarizationPrompt = LocalAiSummarizationPrompt.current
    val aiSummaryMinLength = LocalAiSummaryMinLength.current
    val aiCommuteBriefRecommendationPrompt = LocalAiCommuteBriefRecommendationPrompt.current
    val aiTranslationPrompt = LocalAiTranslationPrompt.current
    val aiChatPrompt = LocalAiChatPrompt.current
    val aiDailyBriefPrompt = LocalAiDailyBriefPrompt.current
    val aiValueScoreEnabled = LocalAiValueScoreEnabled.current
    val aiValueScoreCriteria = LocalAiValueScoreCriteria.current
    val dailyBriefAutoBackfill = LocalDailyBriefAutoBackfill.current
    val dailyBriefAutoBackfillDays = LocalDailyBriefAutoBackfillDays.current
    val feedsDailyBriefBanner = LocalFeedsDailyBriefBanner.current
    val dailyBriefMaxArticles = LocalDailyBriefMaxArticles.current
    val dailyBriefGlobalRetention = LocalDailyBriefGlobalRetention.current
    val dailyBriefUnreadRetention = LocalDailyBriefUnreadRetention.current
    val dailyBriefCacheCount = aiSettingsViewModel.dailyBriefCacheCount.collectAsStateValue()
    val dailyBriefAccountSources = aiSettingsViewModel.dailyBriefAccountSources.collectAsStateValue()
    val rawDailyBriefSourceFilter =
        settings.dailyBriefSourceFilterForAccount(dailyBriefAccountSources.accountId)
    val effectiveDailyBriefSourceFilter =
        remember(rawDailyBriefSourceFilter, dailyBriefAccountSources) {
            if (!dailyBriefAccountSources.isLoaded) {
                rawDailyBriefSourceFilter
            } else {
                val accountGroupIds =
                    dailyBriefAccountSources.groupsWithFeeds.mapTo(hashSetOf()) { it.group.id }
                val accountFeedIds =
                    dailyBriefAccountSources.groupsWithFeeds.flatMapTo(hashSetOf()) { gwf ->
                        gwf.feeds.map { it.id }
                    }
                rawDailyBriefSourceFilter.scopedToAccount(accountGroupIds, accountFeedIds)
            }
        }
    val aiBackgroundSummary = LocalAiBackgroundSummary.current
    val aiBackgroundSummaryLimit = LocalAiBackgroundSummaryLimit.current
    val aiBackgroundSummaryBackfillOnSync = LocalAiBackgroundSummaryBackfillOnSync.current
    
    val scope = rememberCoroutineScope()
    
    var presetDialogVisible by remember { mutableStateOf(false) }
    var activeSceneRoutingDialog by remember { mutableStateOf<AiFeatureScene?>(null) }
    var promptDialogVisible by remember { mutableStateOf(false) }
    var azureEndpointDialogVisible by remember { mutableStateOf(false) }
    var azureApiKeyDialogVisible by remember { mutableStateOf(false) }
    var azureVoicePickerVisible by remember { mutableStateOf(false) }
    var ttsProviderDialogVisible by remember { mutableStateOf(false) }
    var ttsPresetSourceDialogVisible by remember { mutableStateOf(false) }
    var ttsModelDialogVisible by remember { mutableStateOf(false) }
    var ttsInstructionsDialogVisible by remember { mutableStateOf(false) }
    var valueScoreCriteriaDialogVisible by remember { mutableStateOf(false) }
    var valueScoreCriteriaDraft by remember {
        mutableStateOf(resolveAiValueScoreCriteria(aiValueScoreCriteria.value))
    }
    var summaryMinLengthDialogVisible by remember { mutableStateOf(false) }
    var commuteBriefRecommendationPromptDialogVisible by remember { mutableStateOf(false) }
    var translationPromptDialogVisible by remember { mutableStateOf(false) }
    var chatPromptDialogVisible by remember { mutableStateOf(false) }
    var backgroundSummaryLimitDialogVisible by remember { mutableStateOf(false) }
    var backfillConfirmDialogVisible by remember { mutableStateOf(false) }
    var dailyBriefMaxArticlesDialogVisible by remember { mutableStateOf(false) }
    var dailyBriefSourcesDialogVisible by remember { mutableStateOf(false) }
    var dailyBriefPromptDialogVisible by remember { mutableStateOf(false) }
    var dailyBriefPromptDraft by remember { mutableStateOf("") }
    var dailyBriefAutoBackfillDaysDialogVisible by remember { mutableStateOf(false) }
    var dailyBriefGlobalRetentionDialogVisible by remember { mutableStateOf(false) }
    var dailyBriefUnreadRetentionDialogVisible by remember { mutableStateOf(false) }
    var clearDailyBriefCacheDialogVisible by remember { mutableStateOf(false) }
    var missingSummaryDialogVisible by remember { mutableStateOf(false) }
    var missingSummaryArticles by remember { mutableStateOf<List<MissingSummaryArticle>>(emptyList()) }
    var missingSummaryLoading by remember { mutableStateOf(false) }
    var missingSummaryHasMore by remember { mutableStateOf(true) }
    val missingSummaryCount = aiSettingsViewModel.missingSummaryCount.collectAsStateValue()
    val latestSummaryRun = aiSettingsViewModel.latestSummaryRun.collectAsStateValue()
    val selectedSummaryRun = aiSettingsViewModel.selectedSummaryRun.collectAsStateValue()
    val monthlyUsageSummary = aiSettingsViewModel.monthlyUsageSummary.collectAsStateValue()

    val loadMissingSummaryPage: (Boolean) -> Unit = { reset ->
        if (!missingSummaryLoading && (reset || missingSummaryHasMore)) {
            missingSummaryLoading = true
            val cursor =
                if (reset) null
                else
                    missingSummaryArticles.lastOrNull()?.let {
                        MissingArticleCursor(it.publishedAt, it.id)
                    }
            aiSettingsViewModel.loadMissingSummaryArticles(cursor = cursor) { page ->
                missingSummaryArticles = if (reset) page else missingSummaryArticles + page
                missingSummaryHasMore = page.size == 50
                missingSummaryLoading = false
            }
        }
    }

    var summarizationPromptDraft by remember { mutableStateOf("") }
    var commuteBriefRecommendationPromptDraft by remember { mutableStateOf("") }
    var translationPromptDraft by remember { mutableStateOf("") }
    var chatPromptDraft by remember { mutableStateOf("") }
    
    val availableModels = remember { mutableStateListOf<String>() }
    var isLoadingModels by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var testConnectionState by remember { mutableStateOf(AiConnectionTestState.Idle) }
    var testWebSearchState by remember { mutableStateOf(AiConnectionTestState.Idle) }
    val chatConfig = remember(settings) { settings.resolveAiConfig(AiFeatureScene.CHAT) }
    
    LaunchedEffect(chatConfig.baseUrl, chatConfig.apiKey, chatConfig.model) {
        testWebSearchState = AiConnectionTestState.Idle
    }

    LaunchedEffect(aiBaseUrl.value, aiApiKey.value, aiModel.value) {
        testConnectionState = AiConnectionTestState.Idle
        if (aiBaseUrl.value.isNotEmpty() && aiApiKey.value.isNotEmpty()) {
            isLoadingModels = true
            fetchError = null
            availableModels.clear()
            
            aiSettingsViewModel.fetchModels(
                baseUrl = aiBaseUrl.value,
                apiKey = aiApiKey.value,
                onSuccess = { models ->
                    availableModels.addAll(models)
                    isLoadingModels = false
                },
                onError = { error ->
                    fetchError = error
                    isLoadingModels = false
                }
            )
        }
    }

    RYScaffold(
        containerColor = MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(
                        text = stringResource(R.string.ai_settings),
                        desc = stringResource(R.string.ai_settings_desc)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
                
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.api_configuration)
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_manage_configurations),
                        desc = stringResource(R.string.ai_manage_configurations_desc),
                        onClick = navigateToPresetManager,
                    ) {}
                    val usageEntryDesc =
                        if (monthlyUsageSummary.llmTotalTokens > 0L || monthlyUsageSummary.azureMonthlyCharsUsed > 0L) {
                            stringResource(
                                R.string.ai_usage_settings_entry_summary,
                                formatCompactCount(monthlyUsageSummary.llmTotalTokens),
                                formatCompactCount(monthlyUsageSummary.azureMonthlyCharsUsed),
                            )
                        } else {
                            stringResource(R.string.ai_usage_and_balance_desc)
                        }
                    SettingItem(
                        title = stringResource(R.string.ai_usage_and_balance_title),
                        desc = usageEntryDesc,
                        onClick = navigateToUsageAndBalance,
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_default_configuration),
                        desc = settings.aiConfigPresets.firstOrNull { it.id == settings.aiCurrentPresetId }?.name
                            ?: stringResource(R.string.ai_configuration_empty),
                        onClick = { presetDialogVisible = true },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_default_configuration_info),
                        desc = buildString {
                            append(aiModel.toDesc(context))
                            append(" · ")
                            append(aiBaseUrl.toDesc(context))
                        },
                        onClick = {},
                    ) {}
                }

                if (isLoadingModels) {
                    item {
                        androidx.compose.foundation.layout.Row(
                            modifier = Modifier.padding(horizontal = 24.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.ai_fetch_models),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                if (fetchError != null) {
                    item {
                        Text(
                            text = fetchError!!,
                            modifier = Modifier.padding(horizontal = 24.dp),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                item {
                    SettingItem(
                        enabled = testConnectionState != AiConnectionTestState.Testing,
                        title = stringResource(R.string.ai_test_connection),
                        desc =
                            stringResource(
                                when (testConnectionState) {
                                    AiConnectionTestState.Idle -> R.string.ai_test_connection_desc
                                    AiConnectionTestState.Testing -> R.string.ai_test_connection_testing
                                    AiConnectionTestState.Success -> R.string.ai_test_connection_success
                                    AiConnectionTestState.Failed -> R.string.ai_test_connection_retry
                                }
                            ),
                        onClick = {
                            val baseUrl = aiBaseUrl.value.trim()
                            val apiKey = aiApiKey.value.trim()
                            val model = aiModel.value.trim()
                            if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank()) {
                                context.showToast(context.getString(R.string.ai_test_connection_missing_config))
                                return@SettingItem
                            }
                            testConnectionState = AiConnectionTestState.Testing
                            aiSettingsViewModel.testConnection(
                                baseUrl = baseUrl,
                                apiKey = apiKey,
                                model = model,
                                onSuccess = {
                                    testConnectionState = AiConnectionTestState.Success
                                    context.showToast(context.getString(R.string.ai_test_connection_success))
                                },
                                onError = { error ->
                                    testConnectionState = AiConnectionTestState.Failed
                                    context.showToast(
                                        context.getString(R.string.ai_test_connection_failed, error)
                                    )
                                },
                            )
                        },
                    ) {
                        AiConnectionTestStateIcon(state = testConnectionState)
                    }
                    SettingItem(
                        enabled = testWebSearchState != AiConnectionTestState.Testing,
                        title = stringResource(R.string.ai_test_web_search),
                        desc =
                            stringResource(
                                when (testWebSearchState) {
                                    AiConnectionTestState.Idle -> R.string.ai_test_web_search_desc
                                    AiConnectionTestState.Testing -> R.string.ai_test_web_search_testing
                                    AiConnectionTestState.Success -> R.string.ai_test_web_search_success
                                    AiConnectionTestState.Failed -> R.string.ai_test_web_search_retry
                                }
                            ),
                        onClick = {
                            val baseUrl = chatConfig.baseUrl.trim()
                            val apiKey = chatConfig.apiKey.trim()
                            val model = chatConfig.model.trim()
                            if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank()) {
                                context.showToast(context.getString(R.string.ai_test_connection_missing_config))
                                return@SettingItem
                            }
                            testWebSearchState = AiConnectionTestState.Testing
                            aiSettingsViewModel.testWebSearch(
                                baseUrl = baseUrl,
                                apiKey = apiKey,
                                model = model,
                                onSuccess = {
                                    testWebSearchState = AiConnectionTestState.Success
                                    context.showToast(context.getString(R.string.ai_test_web_search_success))
                                },
                                onError = { error ->
                                    testWebSearchState = AiConnectionTestState.Failed
                                    context.showToast(
                                        context.getString(R.string.ai_test_web_search_failed, error)
                                    )
                                },
                            )
                        },
                    ) {
                        AiConnectionTestStateIcon(state = testWebSearchState)
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }

                item {
                    val defaultPresetName =
                        settings.aiConfigPresets
                            .firstOrNull { it.id == settings.aiCurrentPresetId }
                            ?.name
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.ai_scene_routing),
                    )
                    AiFeatureScene.entries.forEach { scene ->
                        val resolved = settings.resolveAiConfig(scene)
                        val desc =
                            if (resolved.isSceneOverride && !resolved.presetName.isNullOrBlank()) {
                                "${resolved.presetName} · ${resolved.effectiveModel}"
                            } else if (!defaultPresetName.isNullOrBlank()) {
                                stringResource(
                                    R.string.ai_scene_follow_default_with_name,
                                    defaultPresetName,
                                )
                            } else {
                                stringResource(R.string.ai_scene_follow_default)
                            }
                        SettingItem(
                            title = stringResource(scene.titleResId()),
                            desc = desc,
                            onClick = {
                                if (settings.aiConfigPresets.isEmpty()) {
                                    context.showToast(
                                        context.getString(R.string.ai_configuration_empty)
                                    )
                                } else {
                                    activeSceneRoutingDialog = scene
                                }
                            },
                        ) {}
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }

                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.summarization_settings)
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_summarization_prompt),
                        desc = aiSummarizationPrompt.toDesc(context),
                        onClick = {
                            summarizationPromptDraft =
                                resolveAiSummarizationPrompt(aiSummarizationPrompt.value)
                            promptDialogVisible = true
                        }
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_summary_min_length),
                        desc = aiSummaryMinLength.toDesc(context),
                        onClick = {
                            summaryMinLengthDialogVisible = true
                        }
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_value_score_enabled),
                        desc = stringResource(R.string.ai_value_score_enabled_desc),
                        onClick = {
                            (!aiValueScoreEnabled).put(context, scope)
                        }
                    ) {
                        RYSwitch(activated = aiValueScoreEnabled.value) {
                            (!aiValueScoreEnabled).put(context, scope)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_value_score_criteria),
                        desc = aiValueScoreCriteria.toDesc(context),
                        enabled = aiValueScoreEnabled.value,
                        onClick = {
                            valueScoreCriteriaDraft =
                                resolveAiValueScoreCriteria(aiValueScoreCriteria.value)
                            valueScoreCriteriaDialogVisible = true
                        }
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_commute_brief_recommendation_prompt),
                        desc = aiCommuteBriefRecommendationPrompt.toDesc(context),
                        onClick = {
                            commuteBriefRecommendationPromptDraft =
                                resolveAiCommuteBriefRecommendationPrompt(
                                    aiCommuteBriefRecommendationPrompt.value
                                )
                            commuteBriefRecommendationPromptDialogVisible = true
                        }
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_background_summary),
                        desc = stringResource(R.string.ai_background_summary_desc),
                        onClick = {
                            aiBackgroundSummary.toggle(context, scope)
                        }
                    ) {
                        RYSwitch(activated = aiBackgroundSummary.value) {
                            aiBackgroundSummary.toggle(context, scope)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_background_summary_limit),
                        desc = aiBackgroundSummaryLimit.toDesc(context),
                        onClick = {
                            backgroundSummaryLimitDialogVisible = true
                        }
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_background_summary_backfill_on_sync),
                        desc = stringResource(R.string.ai_background_summary_backfill_on_sync_desc),
                        onClick = {
                            aiBackgroundSummaryBackfillOnSync.toggle(context, scope)
                        }
                    ) {
                        RYSwitch(activated = aiBackgroundSummaryBackfillOnSync.value) {
                            aiBackgroundSummaryBackfillOnSync.toggle(context, scope)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.ai_background_summary_backfill_unread),
                        desc = stringResource(R.string.ai_background_summary_backfill_unread_desc),
                        onClick = {
                            backfillConfirmDialogVisible = true
                        }
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_summary_missing_unread),
                        desc =
                            if (missingSummaryCount == 0) {
                                stringResource(R.string.ai_summary_missing_unread_empty)
                            } else {
                                stringResource(R.string.ai_summary_missing_unread_count, missingSummaryCount)
                            },
                        onClick = {
                            missingSummaryArticles = emptyList()
                            missingSummaryHasMore = true
                            missingSummaryDialogVisible = true
                            loadMissingSummaryPage(true)
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_summary_latest_result),
                        desc =
                            latestSummaryRun?.let { run ->
                                val trigger =
                                    if (run.run.trigger == AiSummaryRunTrigger.MANUAL) {
                                        context.getString(R.string.ai_summary_run_manual)
                                    } else {
                                        context.getString(R.string.ai_summary_run_auto)
                                    }
                                "$trigger · ${formatAiSummaryRunProgress(context, run)}"
                            } ?: stringResource(R.string.ai_summary_no_runs),
                        onClick = {
                            latestSummaryRun?.let { aiSettingsViewModel.selectSummaryRun(it.run.id) }
                        },
                    ) {}

                    Spacer(modifier = Modifier.height(24.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.translation_settings)
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_translation_prompt),
                        desc = aiTranslationPrompt.toDesc(context),
                        onClick = {
                            translationPromptDraft =
                                resolveAiTranslationPrompt(aiTranslationPrompt.value)
                            translationPromptDialogVisible = true
                        }
                    ) {}

                    Spacer(modifier = Modifier.height(24.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.chat_settings)
                    )
                    SettingItem(
                        title = stringResource(R.string.ai_chat_prompt),
                        desc = aiChatPrompt.toDesc(context),
                        onClick = {
                            chatPromptDraft = resolveAiChatPrompt(aiChatPrompt.value)
                            chatPromptDialogVisible = true
                        }
                    ) {}
                    Spacer(modifier = Modifier.height(24.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.daily_brief_settings),
                    )
                    SettingItem(
                        title = stringResource(R.string.feeds_daily_brief_banner_title),
                        desc = stringResource(R.string.feeds_daily_brief_banner_desc),
                        onClick = {
                            (!feedsDailyBriefBanner).put(context, scope)
                        },
                    ) {
                        RYSwitch(activated = feedsDailyBriefBanner.value) {
                            (!feedsDailyBriefBanner).put(context, scope)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.daily_brief_max_articles_title),
                        desc =
                            stringResource(
                                R.string.daily_brief_max_articles_desc,
                                dailyBriefMaxArticles.count,
                            ),
                        onClick = {
                            dailyBriefMaxArticlesDialogVisible = true
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.daily_brief_sources_title),
                        desc =
                            formatDailyBriefSourceFilterBadgeText(effectiveDailyBriefSourceFilter)
                                ?: stringResource(R.string.daily_brief_sources_summary_all),
                        onClick = {
                            aiSettingsViewModel.loadDailyBriefAccountSources()
                            dailyBriefSourcesDialogVisible = true
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.ai_daily_brief_prompt),
                        desc = aiDailyBriefPrompt.toDesc(context),
                        onClick = {
                            dailyBriefPromptDraft = resolveAiDailyBriefPrompt(aiDailyBriefPrompt.value)
                            dailyBriefPromptDialogVisible = true
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.daily_brief_auto_backfill_title),
                        desc = stringResource(R.string.daily_brief_auto_backfill_desc),
                        onClick = {
                            (!dailyBriefAutoBackfill).put(context, scope)
                        },
                    ) {
                        RYSwitch(activated = dailyBriefAutoBackfill.value) {
                            (!dailyBriefAutoBackfill).put(context, scope)
                        }
                    }
                    SettingItem(
                        title = stringResource(R.string.daily_brief_auto_backfill_days_title),
                        desc =
                            stringResource(
                                R.string.daily_brief_auto_backfill_days_desc,
                                dailyBriefAutoBackfillDays.days,
                            ),
                        onClick = {
                            dailyBriefAutoBackfillDaysDialogVisible = true
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.daily_brief_global_retention_title),
                        desc =
                            if (dailyBriefGlobalRetention.days <= 0) {
                                stringResource(R.string.daily_brief_retention_forever)
                            } else {
                                stringResource(
                                    R.string.daily_brief_retention_days,
                                    dailyBriefGlobalRetention.days,
                                )
                            },
                        onClick = {
                            dailyBriefGlobalRetentionDialogVisible = true
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.daily_brief_unread_retention_title),
                        desc =
                            if (dailyBriefUnreadRetention.days < 0) {
                                stringResource(R.string.daily_brief_retention_follow_global)
                            } else {
                                stringResource(
                                    R.string.daily_brief_retention_days,
                                    dailyBriefUnreadRetention.days,
                                )
                            },
                        onClick = {
                            dailyBriefUnreadRetentionDialogVisible = true
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.daily_brief_clear_cache_title),
                        desc =
                            stringResource(
                                R.string.daily_brief_clear_cache_desc,
                                dailyBriefCacheCount,
                            ),
                        onClick = {
                            clearDailyBriefCacheDialogVisible = true
                        },
                    ) {}
                    Spacer(modifier = Modifier.height(24.dp))
                }

                item {
                    AzureTtsSettingsContent(
                        aiSettingsViewModel = aiSettingsViewModel,
                        aiPresets = settings.aiConfigPresets,
                        onOpenProviderDialog = { ttsProviderDialogVisible = true },
                        onOpenPresetSourceDialog = { ttsPresetSourceDialogVisible = true },
                        onOpenEndpointDialog = { azureEndpointDialogVisible = true },
                        onOpenApiKeyDialog = { azureApiKeyDialogVisible = true },
                        onOpenModelDialog = { ttsModelDialogVisible = true },
                        onOpenVoicePicker = { azureVoicePickerVisible = true },
                        onOpenInstructionsDialog = { ttsInstructionsDialogVisible = true },
                        onOpenUsageStats = navigateToUsageAndBalance,
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                }
                
                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        }
    )

    AzureTtsSettingsDialogs(
        aiSettingsViewModel = aiSettingsViewModel,
        aiPresets = settings.aiConfigPresets,
        providerDialogVisible = ttsProviderDialogVisible,
        onDismissProviderDialog = { ttsProviderDialogVisible = false },
        presetSourceDialogVisible = ttsPresetSourceDialogVisible,
        onDismissPresetSourceDialog = { ttsPresetSourceDialogVisible = false },
        endpointDialogVisible = azureEndpointDialogVisible,
        onDismissEndpointDialog = { azureEndpointDialogVisible = false },
        apiKeyDialogVisible = azureApiKeyDialogVisible,
        onDismissApiKeyDialog = { azureApiKeyDialogVisible = false },
        modelDialogVisible = ttsModelDialogVisible,
        onDismissModelDialog = { ttsModelDialogVisible = false },
        voicePickerVisible = azureVoicePickerVisible,
        onDismissVoicePicker = { azureVoicePickerVisible = false },
        instructionsDialogVisible = ttsInstructionsDialogVisible,
        onDismissInstructionsDialog = { ttsInstructionsDialogVisible = false },
    )

    RadioDialog(
        visible = presetDialogVisible,
        title = stringResource(R.string.ai_default_configuration),
        options = settings.aiConfigPresets.map { preset ->
            RadioDialogOption(
                text = preset.name,
                selected = preset.id == settings.aiCurrentPresetId,
            ) {
                aiSettingsViewModel.setCurrentPreset(context, preset.id)
            }
        },
        onDismissRequest = {
            presetDialogVisible = false
        },
    )

    RadioDialog(
        visible = dailyBriefMaxArticlesDialogVisible,
        title = stringResource(R.string.daily_brief_max_articles_title),
        options =
            DailyBriefMaxArticlesPreference.values.map { option ->
                RadioDialogOption(
                    text =
                        stringResource(
                            R.string.daily_brief_max_articles_option,
                            option.count,
                        ),
                    selected = option == dailyBriefMaxArticles,
                ) {
                    option.put(context, scope)
                }
            },
        onDismissRequest = {
            dailyBriefMaxArticlesDialogVisible = false
        },
    )

    DailyBriefSourceFilterDialog(
        visible = dailyBriefSourcesDialogVisible,
        currentFilter = rawDailyBriefSourceFilter,
        groupsWithFeeds = dailyBriefAccountSources.groupsWithFeeds,
        isSourcesLoaded = dailyBriefAccountSources.isLoaded,
        onConfirm = { mode, selectedGroupIds, selectedFeedIds ->
            dailyBriefSourcesDialogVisible = false
            scope.launch {
                saveDailyBriefSourceFilter(
                    context = context,
                    accountId = dailyBriefAccountSources.accountId,
                    mode = mode,
                    groupIds = selectedGroupIds,
                    feedIds = selectedFeedIds,
                )
            }
        },
        onDismissRequest = {
            dailyBriefSourcesDialogVisible = false
        },
    )

    AiPromptEditDialog(
        visible = dailyBriefPromptDialogVisible,
        title = stringResource(R.string.ai_daily_brief_prompt),
        value = dailyBriefPromptDraft,
        onValueChange = { dailyBriefPromptDraft = it },
        placeholder = stringResource(R.string.ai_daily_brief_prompt_hint),
        defaultPrompt = DEFAULT_AI_DAILY_BRIEF_PROMPT,
        note = stringResource(R.string.ai_daily_brief_prompt_json_note),
        onDismissRequest = { dailyBriefPromptDialogVisible = false },
        onConfirm = { normalized ->
            aiDailyBriefPrompt.copy(value = normalized).put(context, scope)
            dailyBriefPromptDialogVisible = false
        },
    )

    RadioDialog(
        visible = dailyBriefAutoBackfillDaysDialogVisible,
        title = stringResource(R.string.daily_brief_auto_backfill_days_title),
        options =
            DailyBriefAutoBackfillDaysPreference.values.map { option ->
                RadioDialogOption(
                    text =
                        stringResource(
                            R.string.daily_brief_auto_backfill_days_option,
                            option.days,
                        ),
                    selected = option == dailyBriefAutoBackfillDays,
                ) {
                    option.put(context, scope)
                }
            },
        onDismissRequest = {
            dailyBriefAutoBackfillDaysDialogVisible = false
        },
    )

    RadioDialog(
        visible = dailyBriefGlobalRetentionDialogVisible,
        title = stringResource(R.string.daily_brief_global_retention_title),
        options =
            DailyBriefGlobalRetentionPreference.values.map { option ->
                RadioDialogOption(
                    text =
                        if (option.days <= 0) {
                            stringResource(R.string.daily_brief_retention_forever)
                        } else {
                            stringResource(R.string.daily_brief_retention_days, option.days)
                        },
                    selected = option == dailyBriefGlobalRetention,
                ) {
                    option.put(context, scope)
                }
            },
        onDismissRequest = {
            dailyBriefGlobalRetentionDialogVisible = false
        },
    )

    RadioDialog(
        visible = dailyBriefUnreadRetentionDialogVisible,
        title = stringResource(R.string.daily_brief_unread_retention_title),
        options =
            DailyBriefUnreadRetentionPreference.values.map { option ->
                RadioDialogOption(
                    text =
                        if (option.days < 0) {
                            stringResource(R.string.daily_brief_retention_follow_global)
                        } else {
                            stringResource(R.string.daily_brief_retention_days, option.days)
                        },
                    selected = option == dailyBriefUnreadRetention,
                ) {
                    option.put(context, scope)
                }
            },
        onDismissRequest = {
            dailyBriefUnreadRetentionDialogVisible = false
        },
    )

    RYDialog(
        visible = clearDailyBriefCacheDialogVisible,
        onDismissRequest = { clearDailyBriefCacheDialogVisible = false },
        title = { Text(text = stringResource(R.string.daily_brief_clear_cache_title)) },
        text = { Text(text = stringResource(R.string.daily_brief_clear_cache_confirm)) },
        confirmButton = {
            TextButton(
                onClick = {
                    clearDailyBriefCacheDialogVisible = false
                    aiSettingsViewModel.clearDailyBriefCache { count ->
                        context.showToast(
                            context.getString(R.string.daily_brief_clear_cache_done, count)
                        )
                    }
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { clearDailyBriefCacheDialogVisible = false }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )

    activeSceneRoutingDialog?.let { scene ->
        val currentBoundPresetId = settings.aiScenePresetBindings[scene]
        val defaultPresetName =
            settings.aiConfigPresets
                .firstOrNull { it.id == settings.aiCurrentPresetId }
                ?.name
        val followDefaultText =
            if (!defaultPresetName.isNullOrBlank()) {
                stringResource(R.string.ai_scene_follow_default_with_name, defaultPresetName)
            } else {
                stringResource(R.string.ai_scene_follow_default)
            }
        RadioDialog(
            visible = true,
            title = stringResource(scene.titleResId()),
            options =
                buildList {
                    add(
                        RadioDialogOption(
                            text = followDefaultText,
                            selected = currentBoundPresetId == null,
                        ) {
                            aiSettingsViewModel.setScenePresetBinding(context, scene, null)
                            activeSceneRoutingDialog = null
                        }
                    )
                    settings.aiConfigPresets.forEach { preset ->
                        add(
                            RadioDialogOption(
                                text = "${preset.name} (${preset.model.ifBlank { preset.provider }})",
                                selected = currentBoundPresetId == preset.id,
                            ) {
                                aiSettingsViewModel.setScenePresetBinding(context, scene, preset.id)
                                activeSceneRoutingDialog = null
                            }
                        )
                    }
                },
            onDismissRequest = {
                activeSceneRoutingDialog = null
            },
        )
    }

    RadioDialog(
        visible = summaryMinLengthDialogVisible,
        title = stringResource(R.string.ai_summary_min_length),
        options = AiSummaryMinLengthPreference.values.map { option ->
            RadioDialogOption(
                text = option.toDesc(context),
                selected = option == aiSummaryMinLength,
            ) {
                option.put(context, scope)
                summaryMinLengthDialogVisible = false
            }
        },
        onDismissRequest = {
            summaryMinLengthDialogVisible = false
        }
    )

    RadioDialog(
        visible = backgroundSummaryLimitDialogVisible,
        title = stringResource(R.string.ai_background_summary_limit),
        options = AiBackgroundSummaryLimitPreference.values.map { option ->
            RadioDialogOption(
                text = option.toDesc(context),
                selected = option == aiBackgroundSummaryLimit,
            ) {
                option.put(context, scope)
                backgroundSummaryLimitDialogVisible = false
            }
        },
        onDismissRequest = {
            backgroundSummaryLimitDialogVisible = false
        }
    )

    RYDialog(
        visible = backfillConfirmDialogVisible,
        onDismissRequest = { backfillConfirmDialogVisible = false },
        title = { Text(text = stringResource(R.string.ai_background_summary_backfill_confirm_title)) },
        text = {
            Text(
                text = stringResource(
                    R.string.ai_background_summary_backfill_confirm_desc,
                    aiBackgroundSummaryLimit.toDesc(context),
                )
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    backfillConfirmDialogVisible = false
                    aiSettingsViewModel.enqueueUnreadSummaryBackfill { result ->
                        when (result) {
                            is PendingAiSummaryEnqueuer.BackfillResult.Enqueued -> {
                                if (result.count > 0) {
                                    context.showToast(
                                        context.getString(
                                            R.string.ai_background_summary_backfill_enqueued,
                                            result.count,
                                        )
                                    )
                                } else {
                                    context.showToast(
                                        context.getString(R.string.ai_background_summary_backfill_empty)
                                    )
                                }
                            }
                            PendingAiSummaryEnqueuer.BackfillResult.Disabled,
                            PendingAiSummaryEnqueuer.BackfillResult.Unavailable -> {
                                context.showToast(
                                    context.getString(R.string.ai_background_summary_unavailable)
                                )
                            }
                        }
                    }
                }
            ) {
                Text(text = stringResource(R.string.ai_background_summary_backfill_start))
            }
        },
        dismissButton = {
            TextButton(onClick = { backfillConfirmDialogVisible = false }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )

    AiSummaryRunDetailsDialog(
        run = selectedSummaryRun,
        onDismiss = { aiSettingsViewModel.selectSummaryRun(null) },
    )

    RYDialog(
        modifier = Modifier.fillMaxWidth(0.92f),
        visible = missingSummaryDialogVisible,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        onDismissRequest = { missingSummaryDialogVisible = false },
        title = { Text(stringResource(R.string.ai_summary_missing_unread_list)) },
        text = {
            if (missingSummaryArticles.isEmpty() && !missingSummaryLoading) {
                Text(stringResource(R.string.ai_summary_missing_unread_empty))
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                    itemsIndexed(
                        items = missingSummaryArticles,
                        key = { _, article -> article.id },
                    ) { index, article ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                            Text(
                                text = "${index + 1}. ${article.title}",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                            )
                            Text(
                                text = "${article.feedName} · ${article.publishedAt.toString(DateFormat.YYYY_MM_DD_HH_MM_SS)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(top = 8.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                    if (missingSummaryLoading) {
                        item {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(16.dp).size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    } else if (missingSummaryHasMore) {
                        item(key = "missing-summary-load-more") {
                            LaunchedEffect(missingSummaryArticles.size) {
                                loadMissingSummaryPage(false)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { missingSummaryDialogVisible = false }) {
                Text(stringResource(R.string.ai_summary_close))
            }
        },
    )

    AiPromptEditDialog(
        visible = promptDialogVisible,
        title = stringResource(R.string.ai_summarization_prompt),
        value = summarizationPromptDraft,
        onValueChange = { summarizationPromptDraft = it },
        placeholder = stringResource(R.string.ai_summarization_prompt_hint),
        defaultPrompt = DEFAULT_AI_SUMMARIZATION_PROMPT,
        onDismissRequest = { promptDialogVisible = false },
        onConfirm = { normalized ->
            aiSummarizationPrompt.copy(value = normalized).put(context, scope)
            promptDialogVisible = false
        },
    )

    AiPromptEditDialog(
        visible = valueScoreCriteriaDialogVisible,
        title = stringResource(R.string.ai_value_score_criteria),
        value = valueScoreCriteriaDraft,
        onValueChange = { valueScoreCriteriaDraft = it },
        placeholder = stringResource(R.string.ai_value_score_criteria_hint),
        defaultPrompt = DEFAULT_AI_VALUE_SCORE_CRITERIA,
        note = stringResource(R.string.ai_value_score_criteria_note),
        presets =
            AI_VALUE_SCORE_TEMPLATES.map { template ->
                val label =
                    when (template.id) {
                        "ai_engineering" -> stringResource(R.string.ai_value_score_template_ai_eng)
                        "tech_business" -> stringResource(R.string.ai_value_score_template_tech_biz)
                        else -> stringResource(R.string.ai_value_score_template_general)
                    }
                label to template.criteria
            },
        onDismissRequest = { valueScoreCriteriaDialogVisible = false },
        onConfirm = { normalized ->
            aiValueScoreCriteria.copy(value = normalized).put(context, scope)
            valueScoreCriteriaDialogVisible = false
        },
    )

    AiPromptEditDialog(
        visible = translationPromptDialogVisible,
        title = stringResource(R.string.ai_translation_prompt),
        value = translationPromptDraft,
        onValueChange = { translationPromptDraft = it },
        placeholder = stringResource(R.string.ai_translation_prompt_hint),
        defaultPrompt = DEFAULT_AI_TRANSLATION_PROMPT,
        onDismissRequest = { translationPromptDialogVisible = false },
        onConfirm = { normalized ->
            aiTranslationPrompt.copy(value = normalized).put(context, scope)
            translationPromptDialogVisible = false
        },
    )

    AiPromptEditDialog(
        visible = commuteBriefRecommendationPromptDialogVisible,
        title = stringResource(R.string.ai_commute_brief_recommendation_prompt),
        value = commuteBriefRecommendationPromptDraft,
        onValueChange = { commuteBriefRecommendationPromptDraft = it },
        placeholder = stringResource(R.string.ai_commute_brief_recommendation_prompt_hint),
        defaultPrompt = DEFAULT_AI_COMMUTE_BRIEF_RECOMMENDATION_PROMPT,
        onDismissRequest = { commuteBriefRecommendationPromptDialogVisible = false },
        onConfirm = { normalized ->
            aiCommuteBriefRecommendationPrompt.copy(value = normalized).put(context, scope)
            commuteBriefRecommendationPromptDialogVisible = false
        },
    )

    AiPromptEditDialog(
        visible = chatPromptDialogVisible,
        title = stringResource(R.string.ai_chat_prompt),
        value = chatPromptDraft,
        onValueChange = { chatPromptDraft = it },
        placeholder = stringResource(R.string.ai_chat_prompt_hint),
        defaultPrompt = DEFAULT_AI_CHAT_PROMPT,
        onDismissRequest = { chatPromptDialogVisible = false },
        onConfirm = { normalized ->
            aiChatPrompt.copy(value = normalized).put(context, scope)
            chatPromptDialogVisible = false
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiPromptEditDialog(
    visible: Boolean,
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    defaultPrompt: String,
    note: String? = null,
    presets: List<Pair<String, String>> = emptyList(),
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    RYDialog(
        visible = visible,
        onDismissRequest = onDismissRequest,
        title = { Text(text = title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (presets.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        presets.forEach { (label, templateText) ->
                            AssistChip(
                                onClick = { onValueChange(templateText) },
                                label = { Text(text = label) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 260.dp),
                    placeholder = { Text(text = placeholder) },
                    minLines = 5,
                    maxLines = 10,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        if (note.isNullOrBlank()) Arrangement.End else Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!note.isNullOrBlank()) {
                        Text(
                            text = note,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { onValueChange(defaultPrompt) }) {
                        Text(text = stringResource(R.string.ai_daily_brief_prompt_reset))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = value.trim()
                    val normalized =
                        if (trimmed.isEmpty() || trimmed == defaultPrompt.trim()) {
                            ""
                        } else {
                            trimmed
                        }
                    onConfirm(normalized)
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun AiConnectionTestStateIcon(state: AiConnectionTestState) {
    when (state) {
        AiConnectionTestState.Idle -> Unit
        AiConnectionTestState.Testing -> {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        }
        AiConnectionTestState.Success -> {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        AiConnectionTestState.Failed -> {
            Icon(
                imageVector = Icons.Rounded.Cancel,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private enum class AiConnectionTestState {
    Idle,
    Testing,
    Success,
    Failed,
}

private fun AiBackgroundSummaryLimitPreference.toDesc(context: android.content.Context): String =
    context.getString(R.string.ai_background_summary_limit_value, limit)

internal fun AiFeatureScene.titleResId(): Int =
    when (this) {
        AiFeatureScene.SUMMARY -> R.string.ai_scene_summary
        AiFeatureScene.TRANSLATION -> R.string.ai_scene_translation
        AiFeatureScene.CHAT -> R.string.ai_scene_chat
        AiFeatureScene.COMMUTE_BRIEF -> R.string.ai_scene_commute_brief
        AiFeatureScene.DAILY_BRIEF -> R.string.ai_scene_daily_brief
    }

private fun AiSummaryMinLengthPreference.toDesc(context: android.content.Context): String =
    if (value <= 0) {
        context.getString(R.string.ai_summary_min_length_unlimited)
    } else {
        context.getString(R.string.ai_summary_min_length_value, value / 2, value)
    }
