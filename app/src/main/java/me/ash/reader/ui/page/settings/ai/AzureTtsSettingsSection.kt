package me.ash.reader.ui.page.settings.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import me.ash.reader.R
import me.ash.reader.infrastructure.android.AZURE_F0_MONTHLY_FREE_CHARS
import me.ash.reader.infrastructure.android.AzureVoiceInfo
import me.ash.reader.infrastructure.android.builtinModelsFor
import me.ash.reader.infrastructure.android.formatCompactCount
import me.ash.reader.infrastructure.preference.AiConfigPreset
import me.ash.reader.infrastructure.preference.AzureTtsConfig
import me.ash.reader.infrastructure.preference.LocalAzureTtsConfig
import me.ash.reader.infrastructure.preference.OnlineTtsProvider
import me.ash.reader.infrastructure.preference.extractAzureSpeechRegion
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYSwitch
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.settings.SettingItem

private enum class AzureVoiceLocaleFilter {
    ALL,
    ZH_CN,
    MULTILINGUAL,
    EN,
}

@Composable
internal fun AzureTtsSettingsContent(
    aiSettingsViewModel: AiSettingsViewModel,
    aiPresets: List<AiConfigPreset>,
    onOpenProviderDialog: () -> Unit,
    onOpenPresetSourceDialog: () -> Unit,
    onOpenEndpointDialog: () -> Unit,
    onOpenApiKeyDialog: () -> Unit,
    onOpenModelDialog: () -> Unit,
    onOpenVoicePicker: () -> Unit,
    onOpenInstructionsDialog: () -> Unit,
    onOpenUsageStats: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val azureConfig = LocalAzureTtsConfig.current
    val provider = azureConfig.provider
    val activeProfile = azureConfig.profileFor(provider)
    val reusedPreset = azureConfig.resolveReusedPreset(aiPresets)
    val isConfigured = azureConfig.isConfiguredFor(aiPresets)
    val previewingVoice = aiSettingsViewModel.previewingAzureVoice.collectAsStateValue()
    val monthlyUsage = aiSettingsViewModel.monthlyUsageSummary.collectAsStateValue()
    val previewSampleText = stringResource(R.string.azure_tts_preview_sample)

    DisposableEffect(Unit) {
        onDispose { aiSettingsViewModel.stopAzureVoicePreview() }
    }

    val effectiveEndpoint = azureConfig.resolveEffectiveEndpoint(aiPresets)
    val effectiveApiKey = azureConfig.resolveEffectiveApiKey(aiPresets)

    val endpointDesc =
        when (provider) {
            OnlineTtsProvider.AZURE ->
                if (azureConfig.endpointOrRegion.isBlank()) {
                    stringResource(R.string.azure_tts_endpoint_unset)
                } else {
                    val resolved = azureConfig.resolvedRegion
                    if (resolved != null) {
                        stringResource(R.string.azure_tts_endpoint_resolved, resolved)
                    } else {
                        stringResource(R.string.azure_tts_endpoint_invalid, azureConfig.endpointOrRegion)
                    }
                }
            else -> effectiveEndpoint.ifBlank { provider.defaultEndpoint }
        }

    val keyDesc =
        if (effectiveApiKey.isBlank()) {
            if (provider == OnlineTtsProvider.OPENAI_COMPATIBLE) {
                stringResource(R.string.online_tts_api_key_optional_unset)
            } else {
                stringResource(R.string.azure_tts_api_key_unset)
            }
        } else {
            val tail = effectiveApiKey.takeLast(4)
            "••••••••$tail"
        }

    val selectedVoices = azureConfig.activeSelectedVoices()
    val voiceSummaryDesc =
        if (selectedVoices.size <= 1) {
            azureConfig.activeEffectiveVoiceName()
        } else {
            stringResource(
                R.string.azure_tts_multi_voice_summary,
                selectedVoices.size,
                selectedVoices.first(),
            )
        }

    Subtitle(
        modifier = Modifier.padding(horizontal = 24.dp),
        text = stringResource(R.string.online_tts_section_title),
    )
    SettingItem(
        title = stringResource(R.string.online_tts_enabled),
        desc = stringResource(R.string.online_tts_enabled_desc),
        onClick = {
            azureConfig.copy(enabled = !azureConfig.enabled).save(context, scope)
        },
    ) {
        RYSwitch(activated = azureConfig.enabled) {
            azureConfig.copy(enabled = !azureConfig.enabled).save(context, scope)
        }
    }
    SettingItem(
        title = stringResource(R.string.online_tts_provider_title),
        desc = providerLabel(provider),
        onClick = onOpenProviderDialog,
    ) {}

    val supportsPresetReuse =
        provider == OnlineTtsProvider.OPENAI_COMPATIBLE || provider == OnlineTtsProvider.XIAOMI_MIMO
    if (supportsPresetReuse) {
        SettingItem(
            title = stringResource(R.string.online_tts_credential_source_title),
            desc =
                if (reusedPreset != null) {
                    stringResource(R.string.online_tts_reuse_preset_desc, reusedPreset.name)
                } else {
                    stringResource(R.string.online_tts_custom_credential)
                },
            onClick = onOpenPresetSourceDialog,
        ) {}
    }

    if (!supportsPresetReuse || reusedPreset == null) {
        SettingItem(
            title =
                if (provider == OnlineTtsProvider.AZURE) {
                    stringResource(R.string.azure_tts_endpoint_title)
                } else {
                    stringResource(R.string.online_tts_endpoint_title)
                },
            desc = endpointDesc,
            onClick = onOpenEndpointDialog,
        ) {}
        SettingItem(
            title = stringResource(R.string.azure_tts_api_key_title),
            desc = keyDesc,
            onClick = onOpenApiKeyDialog,
        ) {}
    }

    if (provider != OnlineTtsProvider.AZURE) {
        SettingItem(
            title = stringResource(R.string.online_tts_model_title),
            desc = activeProfile.model.ifBlank { provider.defaultModel },
            onClick = onOpenModelDialog,
        ) {}
    }

    SettingItem(
        title = stringResource(R.string.azure_tts_voice_title),
        desc = voiceSummaryDesc,
        onClick = onOpenVoicePicker,
    ) {}

    if (provider.supportsInstructions) {
        SettingItem(
            title = stringResource(R.string.online_tts_instructions_title),
            desc =
                activeProfile.instructions.trim().ifEmpty {
                    stringResource(R.string.online_tts_instructions_unset)
                },
            onClick = onOpenInstructionsDialog,
        ) {}
    }

    SettingItem(
        title = stringResource(R.string.azure_tts_preview_current),
        desc =
            if (previewingVoice != null) {
                stringResource(R.string.azure_tts_preview_playing)
            } else {
                stringResource(R.string.azure_tts_preview_current_desc)
            },
        enabled = isConfigured,
        onClick = {
            if (previewingVoice != null) {
                aiSettingsViewModel.stopAzureVoicePreview()
            } else {
                val sampleVoice = selectedVoices.random()
                aiSettingsViewModel.previewVoice(
                    config = azureConfig,
                    aiPresets = aiPresets,
                    voiceName = sampleVoice,
                    sampleText = previewSampleText,
                    onError = { msg -> context.showToast(msg) },
                )
            }
        },
    ) {
        if (previewingVoice != null) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
        }
    }
    SettingItem(
        title = stringResource(R.string.azure_tts_scope_full_article),
        desc = stringResource(R.string.online_tts_scope_full_article_desc),
        enabled = azureConfig.enabled,
        onClick = {
            azureConfig
                .copy(enableForFullArticle = !azureConfig.enableForFullArticle)
                .save(context, scope)
        },
    ) {
        RYSwitch(activated = azureConfig.enableForFullArticle) {
            azureConfig
                .copy(enableForFullArticle = !azureConfig.enableForFullArticle)
                .save(context, scope)
        }
    }
    SettingItem(
        title = stringResource(R.string.azure_tts_scope_summary),
        desc = stringResource(R.string.online_tts_scope_summary_desc),
        enabled = azureConfig.enabled,
        onClick = {
            azureConfig
                .copy(enableForSummary = !azureConfig.enableForSummary)
                .save(context, scope)
        },
    ) {
        RYSwitch(activated = azureConfig.enableForSummary) {
            azureConfig
                .copy(enableForSummary = !azureConfig.enableForSummary)
                .save(context, scope)
        }
    }
    SettingItem(
        title = stringResource(R.string.azure_tts_scope_daily_brief),
        desc = stringResource(R.string.online_tts_scope_daily_brief_desc),
        enabled = azureConfig.enabled,
        onClick = {
            azureConfig
                .copy(enableForDailyBrief = !azureConfig.enableForDailyBrief)
                .save(context, scope)
        },
    ) {
        RYSwitch(activated = azureConfig.enableForDailyBrief) {
            azureConfig
                .copy(enableForDailyBrief = !azureConfig.enableForDailyBrief)
                .save(context, scope)
        }
    }
    val usageDesc =
        if (provider == OnlineTtsProvider.AZURE) {
            val monthlyPercent =
                (monthlyUsage.azureMonthlyCharsUsed.toDouble() / AZURE_F0_MONTHLY_FREE_CHARS.toDouble() * 100.0)
                    .coerceIn(0.0, 999.9)
            stringResource(
                R.string.azure_tts_monthly_usage_desc,
                formatCompactCount(monthlyUsage.azureMonthlyCharsUsed),
                formatCompactCount(AZURE_F0_MONTHLY_FREE_CHARS),
                String.format(Locale.US, "%.1f", monthlyPercent),
            )
        } else {
            val activeProviderMonthlyChars =
                monthlyUsage.ttsByProvider
                    .firstOrNull { it.providerId == provider.id }
                    ?.synthesizedChars ?: 0L
            stringResource(
                R.string.online_tts_provider_monthly_usage_desc,
                providerLabel(provider),
                formatCompactCount(activeProviderMonthlyChars),
            )
        }
    SettingItem(
        title = stringResource(R.string.azure_tts_monthly_usage_title),
        desc = usageDesc,
        onClick = onOpenUsageStats,
    ) {}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AzureTtsSettingsDialogs(
    aiSettingsViewModel: AiSettingsViewModel,
    aiPresets: List<AiConfigPreset>,
    providerDialogVisible: Boolean,
    onDismissProviderDialog: () -> Unit,
    presetSourceDialogVisible: Boolean,
    onDismissPresetSourceDialog: () -> Unit,
    endpointDialogVisible: Boolean,
    onDismissEndpointDialog: () -> Unit,
    apiKeyDialogVisible: Boolean,
    onDismissApiKeyDialog: () -> Unit,
    modelDialogVisible: Boolean,
    onDismissModelDialog: () -> Unit,
    voicePickerVisible: Boolean,
    onDismissVoicePicker: () -> Unit,
    instructionsDialogVisible: Boolean,
    onDismissInstructionsDialog: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val azureConfig = LocalAzureTtsConfig.current
    val provider = azureConfig.provider
    val activeProfile = azureConfig.profileFor(provider)

    var endpointDraft by remember(endpointDialogVisible, provider) {
        mutableStateOf(
            if (provider == OnlineTtsProvider.AZURE) azureConfig.endpointOrRegion else activeProfile.endpoint
        )
    }
    var apiKeyDraft by remember(apiKeyDialogVisible, provider) {
        mutableStateOf(
            if (provider == OnlineTtsProvider.AZURE) azureConfig.apiKey else activeProfile.apiKey
        )
    }
    var modelDraft by remember(modelDialogVisible, provider) {
        mutableStateOf(activeProfile.model.ifBlank { provider.defaultModel })
    }
    var instructionsDraft by remember(instructionsDialogVisible, provider) {
        mutableStateOf(activeProfile.instructions)
    }
    var fetchedModels by remember(modelDialogVisible, provider) {
        mutableStateOf<List<String>>(emptyList())
    }
    var isFetchingModels by remember(modelDialogVisible, provider) { mutableStateOf(false) }
    var fetchModelsError by remember(modelDialogVisible, provider) { mutableStateOf<String?>(null) }

    RadioDialog(
        visible = providerDialogVisible,
        title = stringResource(R.string.online_tts_provider_title),
        options =
            OnlineTtsProvider.entries.map { option ->
                RadioDialogOption(
                    text = providerLabel(option),
                    selected = option == provider,
                ) {
                    val updated = azureConfig.copy(provider = option)
                    updated.save(context, scope)
                    aiSettingsViewModel.resetVoicesForProvider(updated)
                }
            },
        onDismissRequest = onDismissProviderDialog,
    )

    RadioDialog(
        visible = presetSourceDialogVisible,
        title = stringResource(R.string.online_tts_credential_source_title),
        options =
            buildList {
                add(
                    RadioDialogOption(
                        text = stringResource(R.string.online_tts_custom_credential),
                        selected = activeProfile.reuseAiPresetId.isBlank(),
                    ) {
                        azureConfig
                            .updateProfile(provider) {
                                it.copy(reuseAiPresetId = "")
                            }
                            .save(context, scope)
                    }
                )
                aiPresets.forEach { preset ->
                    add(
                        RadioDialogOption(
                            text = preset.name,
                            selected = activeProfile.reuseAiPresetId == preset.id,
                        ) {
                            azureConfig
                                .updateProfile(provider) {
                                    it.copy(reuseAiPresetId = preset.id)
                                }
                                .save(context, scope)
                        }
                    )
                }
            },
        onDismissRequest = onDismissPresetSourceDialog,
    )

    RYDialog(
        visible = endpointDialogVisible,
        onDismissRequest = onDismissEndpointDialog,
        title = {
            Text(
                if (provider == OnlineTtsProvider.AZURE) {
                    stringResource(R.string.azure_tts_endpoint_title)
                } else {
                    stringResource(R.string.online_tts_endpoint_title)
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = endpointDraft,
                    onValueChange = { endpointDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            if (provider == OnlineTtsProvider.AZURE) {
                                "eastasia 或 https://eastasia.api.cognitive.microsoft.com/"
                            } else {
                                provider.defaultEndpoint
                            }
                        )
                    },
                    singleLine = true,
                )
                if (provider == OnlineTtsProvider.AZURE) {
                    val parsed = extractAzureSpeechRegion(endpointDraft)
                    Text(
                        text =
                            if (parsed != null) {
                                stringResource(R.string.azure_tts_endpoint_resolved, parsed)
                            } else {
                                stringResource(R.string.azure_tts_endpoint_hint)
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (provider == OnlineTtsProvider.OPENAI_COMPATIBLE) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = endpointDraft.contains("api.openai.com", ignoreCase = true),
                            onClick = { endpointDraft = "https://api.openai.com/v1" },
                            label = { Text("OpenAI") },
                        )
                        FilterChip(
                            selected = endpointDraft.contains("siliconflow.cn", ignoreCase = true),
                            onClick = { endpointDraft = "https://api.siliconflow.cn/v1" },
                            label = { Text("SiliconFlow") },
                        )
                    }
                    Text(
                        text = stringResource(R.string.online_tts_openai_endpoint_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (provider == OnlineTtsProvider.MINIMAX) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = endpointDraft.contains("minimaxi.com", ignoreCase = true),
                            onClick = { endpointDraft = "https://api.minimaxi.com" },
                            label = { Text(stringResource(R.string.online_tts_minimax_cn)) },
                        )
                        FilterChip(
                            selected = endpointDraft.contains("minimax.io", ignoreCase = true),
                            onClick = { endpointDraft = "https://api.minimax.io" },
                            label = { Text(stringResource(R.string.online_tts_minimax_global)) },
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.online_tts_custom_proxy_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    azureConfig
                        .updateProfile(provider) { it.copy(endpoint = endpointDraft.trim()) }
                        .save(context, scope)
                    onDismissEndpointDialog()
                }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissEndpointDialog) {
                Text(stringResource(R.string.cancel))
            }
        },
    )

    RYDialog(
        visible = apiKeyDialogVisible,
        onDismissRequest = onDismissApiKeyDialog,
        title = { Text(stringResource(R.string.azure_tts_api_key_title)) },
        text = {
            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        when (provider) {
                            OnlineTtsProvider.AZURE -> stringResource(R.string.azure_tts_api_key_hint)
                            OnlineTtsProvider.OPENAI_COMPATIBLE ->
                                stringResource(R.string.online_tts_api_key_optional_hint)
                            else -> stringResource(R.string.online_tts_api_key_hint)
                        }
                    )
                },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    azureConfig
                        .updateProfile(provider) { it.copy(apiKey = apiKeyDraft.trim()) }
                        .save(context, scope)
                    onDismissApiKeyDialog()
                }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissApiKeyDialog) {
                Text(stringResource(R.string.cancel))
            }
        },
    )

    RYDialog(
        visible = modelDialogVisible,
        onDismissRequest = onDismissModelDialog,
        title = { Text(stringResource(R.string.online_tts_model_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text(provider.defaultModel) },
                        singleLine = true,
                    )
                    if (provider == OnlineTtsProvider.OPENAI_COMPATIBLE) {
                        IconButton(
                            enabled = !isFetchingModels && azureConfig.resolveEffectiveEndpoint(aiPresets).isNotBlank(),
                            onClick = {
                                isFetchingModels = true
                                fetchModelsError = null
                                aiSettingsViewModel.fetchTtsModels(
                                    baseUrl = azureConfig.resolveEffectiveEndpoint(aiPresets),
                                    apiKey = azureConfig.resolveEffectiveApiKey(aiPresets),
                                    onSuccess = { models ->
                                        fetchedModels = models
                                        isFetchingModels = false
                                    },
                                    onError = { err ->
                                        fetchModelsError = err
                                        isFetchingModels = false
                                    },
                                )
                            },
                        ) {
                            if (isFetchingModels) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = stringResource(R.string.ai_fetch_models),
                                )
                            }
                        }
                    }
                }
                if (!fetchModelsError.isNullOrBlank()) {
                    Text(
                        text = fetchModelsError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                val presets = remember(provider) { builtinModelsFor(provider) }
                if (presets.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.forEach { presetModel ->
                            FilterChip(
                                selected = modelDraft.trim() == presetModel,
                                onClick = { modelDraft = presetModel },
                                label = { Text(presetModel, maxLines = 1) },
                            )
                        }
                    }
                }
                if (fetchedModels.isNotEmpty()) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp)) {
                        items(fetchedModels, key = { it }) { modelId ->
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.bodyMedium,
                                color =
                                    if (modelDraft.trim() == modelId) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable { modelDraft = modelId }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    azureConfig
                        .updateProfile(provider) {
                            it.copy(model = modelDraft.trim().ifEmpty { provider.defaultModel })
                        }
                        .save(context, scope)
                    onDismissModelDialog()
                }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissModelDialog) {
                Text(stringResource(R.string.cancel))
            }
        },
    )

    RYDialog(
        visible = instructionsDialogVisible,
        onDismissRequest = onDismissInstructionsDialog,
        title = { Text(stringResource(R.string.online_tts_instructions_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = instructionsDraft,
                    onValueChange = { instructionsDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.online_tts_instructions_hint)) },
                    minLines = 2,
                    maxLines = 4,
                )
                Text(
                    text = stringResource(R.string.online_tts_instructions_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    azureConfig
                        .updateProfile(provider) { it.copy(instructions = instructionsDraft.trim()) }
                        .save(context, scope)
                    onDismissInstructionsDialog()
                }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissInstructionsDialog) {
                Text(stringResource(R.string.cancel))
            }
        },
    )

    if (voicePickerVisible) {
        AzureVoicePickerSheet(
            azureConfig = azureConfig,
            aiPresets = aiPresets,
            aiSettingsViewModel = aiSettingsViewModel,
            onToggleVoice = { toggled ->
                val updated = azureConfig.toggleVoiceForActiveProvider(toggled)
                if (
                    updated.activeSelectedVoices() == azureConfig.activeSelectedVoices() &&
                        toggled in azureConfig.activeSelectedVoices()
                ) {
                    context.showToast(context.getString(R.string.azure_tts_keep_at_least_one_voice))
                } else {
                    updated.save(context, scope)
                }
            },
            onAddVoice = { customVoice ->
                azureConfig.addVoiceForActiveProvider(customVoice).save(context, scope)
            },
            onDismiss = onDismissVoicePicker,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AzureVoicePickerSheet(
    azureConfig: AzureTtsConfig,
    aiPresets: List<AiConfigPreset>,
    aiSettingsViewModel: AiSettingsViewModel,
    onToggleVoice: (String) -> Unit,
    onAddVoice: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val provider = azureConfig.provider
    val isConfigured = azureConfig.isConfiguredFor(aiPresets)
    val voices = aiSettingsViewModel.azureVoices.collectAsStateValue()
    val isLoading = aiSettingsViewModel.isLoadingAzureVoices.collectAsStateValue()
    val error = aiSettingsViewModel.azureVoicesError.collectAsStateValue()
    val previewingVoice = aiSettingsViewModel.previewingAzureVoice.collectAsStateValue()
    val sampleText = stringResource(R.string.azure_tts_preview_sample)

    val selectedVoices = azureConfig.activeSelectedVoices()
    val selectedSet = remember(selectedVoices) { selectedVoices.toSet() }

    var searchQuery by remember { mutableStateOf("") }
    var localeFilter by remember(provider) {
        mutableStateOf(
            if (provider == OnlineTtsProvider.AZURE) {
                AzureVoiceLocaleFilter.ZH_CN
            } else {
                AzureVoiceLocaleFilter.ALL
            }
        )
    }
    var manualVoiceDraft by remember { mutableStateOf("") }

    LaunchedEffect(
        provider,
        azureConfig.resolveEffectiveEndpoint(aiPresets),
        azureConfig.resolveEffectiveApiKey(aiPresets),
    ) {
        aiSettingsViewModel.loadCachedOrFetchVoices(
            config = azureConfig,
            aiPresets = aiPresets,
        )
    }

    DisposableEffect(Unit) {
        onDispose { aiSettingsViewModel.stopAzureVoicePreview() }
    }

    val filteredVoices =
        remember(voices, searchQuery, localeFilter) {
            val q = searchQuery.trim().lowercase()
            voices.filter { v ->
                val localeOk =
                    when (localeFilter) {
                        AzureVoiceLocaleFilter.ALL -> true
                        AzureVoiceLocaleFilter.ZH_CN -> v.locale.startsWith("zh-", ignoreCase = true)
                        AzureVoiceLocaleFilter.MULTILINGUAL ->
                            v.shortName.contains("Multilingual", ignoreCase = true) ||
                                v.locale.equals("multilingual", ignoreCase = true)
                        AzureVoiceLocaleFilter.EN -> v.locale.startsWith("en-", ignoreCase = true)
                    }
                val queryOk =
                    q.isEmpty() ||
                        v.shortName.lowercase().contains(q) ||
                        v.localName.lowercase().contains(q) ||
                        v.displayName.lowercase().contains(q) ||
                        v.locale.lowercase().contains(q) ||
                        v.gender.lowercase().contains(q)
                localeOk && queryOk
            }
        }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.online_tts_voice_picker_title, providerLabel(provider)),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (provider.supportsRemoteVoiceFetch) {
                        IconButton(
                            enabled = isConfigured && !isLoading,
                            onClick = {
                                aiSettingsViewModel.fetchVoices(
                                    config = azureConfig,
                                    aiPresets = aiPresets,
                                )
                            },
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Refresh,
                                    contentDescription = stringResource(R.string.azure_tts_refresh_voices),
                                )
                            }
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.confirm))
                    }
                }
            }

            Text(
                text = stringResource(R.string.azure_tts_multi_voice_hint, selectedVoices.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                selectedVoices.forEach { voiceId ->
                    val display =
                        voices.firstOrNull { it.shortName == voiceId }?.localName ?: voiceId
                    InputChip(
                        selected = true,
                        onClick = { onToggleVoice(voiceId) },
                        label = {
                            Text(
                                text = display,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon =
                            if (selectedVoices.size > 1) {
                                {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.delete),
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            } else {
                                null
                            },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (!isConfigured) {
                Text(
                    text = stringResource(R.string.online_tts_need_config_first),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(modifier = Modifier.height(8.dp))
            } else if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.azure_tts_voice_search_hint)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AzureVoiceLocaleFilter.entries.forEach { filter ->
                    val label =
                        when (filter) {
                            AzureVoiceLocaleFilter.ALL -> stringResource(R.string.azure_tts_filter_all)
                            AzureVoiceLocaleFilter.ZH_CN -> stringResource(R.string.azure_tts_filter_zh)
                            AzureVoiceLocaleFilter.MULTILINGUAL ->
                                stringResource(R.string.azure_tts_filter_multilingual)
                            AzureVoiceLocaleFilter.EN -> stringResource(R.string.azure_tts_filter_en)
                        }
                    FilterChip(
                        selected = localeFilter == filter,
                        onClick = { localeFilter = filter },
                        label = { Text(label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (filteredVoices.isNotEmpty()) {
                val distinctVoices = remember(filteredVoices) { filteredVoices.distinctBy { it.shortName } }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(distinctVoices, key = { it.shortName }) { voice ->
                        AzureVoiceRow(
                            voice = voice,
                            isSelected = voice.shortName in selectedSet,
                            isPreviewing = previewingVoice == voice.shortName,
                            onToggleSelect = { onToggleVoice(voice.shortName) },
                            onTogglePreview = {
                                if (previewingVoice == voice.shortName) {
                                    aiSettingsViewModel.stopAzureVoicePreview()
                                } else {
                                    aiSettingsViewModel.previewVoice(
                                        config = azureConfig,
                                        aiPresets = aiPresets,
                                        voiceName = voice.shortName,
                                        sampleText = sampleText,
                                        onError = { msg -> context.showToast(msg) },
                                    )
                                }
                            },
                        )
                    }
                }
            } else if (!isLoading) {
                Text(
                    modifier = Modifier.padding(vertical = 12.dp),
                    text = stringResource(R.string.azure_tts_no_voices_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = manualVoiceDraft,
                    onValueChange = { manualVoiceDraft = it },
                    modifier = Modifier.weight(1f),
                    label = { Text(stringResource(R.string.azure_tts_manual_voice_label)) },
                    singleLine = true,
                )
                TextButton(
                    enabled = manualVoiceDraft.isNotBlank(),
                    onClick = {
                        onAddVoice(manualVoiceDraft.trim())
                        manualVoiceDraft = ""
                    },
                ) {
                    Text(stringResource(R.string.add))
                }
            }
        }
    }
}

@Composable
private fun AzureVoiceRow(
    voice: AzureVoiceInfo,
    isSelected: Boolean,
    isPreviewing: Boolean,
    onToggleSelect: () -> Unit,
    onTogglePreview: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(onClick = onToggleSelect)
                .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = isSelected,
            onCheckedChange = { onToggleSelect() },
        )
        Spacer(modifier = Modifier.width(4.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = voice.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color =
                    if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${voice.locale} · ${voice.gender}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onTogglePreview) {
            Icon(
                imageVector = if (isPreviewing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                contentDescription = stringResource(R.string.azure_tts_preview_current),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun providerLabel(provider: OnlineTtsProvider): String =
    when (provider) {
        OnlineTtsProvider.AZURE -> stringResource(R.string.online_tts_provider_azure)
        OnlineTtsProvider.OPENAI_COMPATIBLE -> stringResource(R.string.online_tts_provider_openai)
        OnlineTtsProvider.MINIMAX -> stringResource(R.string.online_tts_provider_minimax)
        OnlineTtsProvider.GEMINI -> stringResource(R.string.online_tts_provider_gemini)
        OnlineTtsProvider.ELEVENLABS -> stringResource(R.string.online_tts_provider_elevenlabs)
        OnlineTtsProvider.XIAOMI_MIMO -> stringResource(R.string.online_tts_provider_xiaomi_mimo)
    }
