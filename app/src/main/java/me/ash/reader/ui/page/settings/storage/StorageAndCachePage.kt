package me.ash.reader.ui.page.settings.storage

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FolderDelete
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import me.ash.reader.R
import me.ash.reader.domain.service.OldReadArticleRetentionWindow
import me.ash.reader.domain.service.formatStorageSize
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.component.base.Tips
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.page.settings.SettingItem
import me.ash.reader.ui.theme.palette.onLight

@Composable
fun StorageAndCachePage(
    onBack: () -> Unit,
    viewModel: StorageAndCacheViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uiState = viewModel.uiState.collectAsStateValue()
    val usage = uiState.usage

    var oldReadWindowDialogVisible by remember { mutableStateOf(false) }
    var pendingOldReadWindow by remember { mutableStateOf<OldReadArticleRetentionWindow?>(null) }

    val headerDesc =
        if (uiState.isLoading) {
            stringResource(R.string.storage_calculating)
        } else {
            stringResource(
                R.string.storage_summary_desc,
                formatStorageSize(usage.totalMeasuredBytes),
                formatStorageSize(usage.totalCacheBytes),
                formatStorageSize(usage.databaseBytes),
            )
        }

    fun showFreedToast(freedBytes: Long) {
        context.showToast(
            context.getString(R.string.storage_freed_toast, formatStorageSize(freedBytes))
        )
    }

    fun showFailureToast(error: Throwable) {
        context.showToast(error.message ?: context.getString(R.string.storage_cleanup_failed))
    }

    RYScaffold(
        containerColor =
            MaterialTheme.colorScheme.surface onLight MaterialTheme.colorScheme.inverseOnSurface,
        navigationIcon = {
            FeedbackIconButton(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onSurface,
                onClick = onBack,
            )
        },
        content = {
            LazyColumn {
                item {
                    DisplayText(
                        text = stringResource(R.string.storage_and_cache),
                        desc = headerDesc,
                    )
                    if (uiState.isBusy) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
                        )
                    } else {
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.storage_cache_section),
                    )
                    SettingItem(
                        title = stringResource(R.string.storage_clear_all_caches),
                        desc =
                            stringResource(
                                R.string.storage_clear_all_caches_desc,
                                formatStorageSize(usage.totalCacheBytes),
                            ),
                        icon = Icons.Outlined.CleaningServices,
                        enabled = !uiState.isBusy && usage.totalCacheBytes > 0L,
                        onClick = {
                            viewModel.clearAllCaches { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_image_cache),
                        desc = formatStorageSize(usage.imageCacheBytes),
                        icon = Icons.Outlined.Image,
                        enabled = !uiState.isBusy && usage.imageCacheBytes > 0L,
                        onClick = {
                            viewModel.clearImageCache { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_full_content_cache),
                        desc = formatStorageSize(usage.fullContentCacheBytes),
                        icon = Icons.Outlined.Article,
                        enabled = !uiState.isBusy && usage.fullContentCacheBytes > 0L,
                        onClick = {
                            viewModel.clearFullContentCache { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_http_cache),
                        desc = formatStorageSize(usage.httpCacheBytes),
                        icon = Icons.Outlined.Public,
                        enabled = !uiState.isBusy && usage.httpCacheBytes > 0L,
                        onClick = {
                            viewModel.clearHttpCache { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_online_tts_cache),
                        desc =
                            stringResource(
                                R.string.storage_online_tts_cache_desc,
                                formatStorageSize(usage.onlineTtsCacheBytes),
                            ),
                        icon = Icons.Outlined.RecordVoiceOver,
                        enabled = !uiState.isBusy && usage.onlineTtsCacheBytes > 0L,
                        onClick = {
                            viewModel.clearOnlineTtsCache { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_temp_and_logs),
                        desc =
                            stringResource(
                                R.string.storage_temp_and_logs_desc,
                                formatStorageSize(usage.tempAndLogsBytes),
                            ),
                        icon = Icons.Outlined.FolderDelete,
                        enabled = !uiState.isBusy && usage.tempAndLogsBytes > 0L,
                        onClick = {
                            viewModel.clearTempAndLogs { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    Spacer(modifier = Modifier.height(24.dp))
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.storage_database_section),
                    )
                    SettingItem(
                        title = stringResource(R.string.storage_clear_old_read_articles),
                        desc =
                            stringResource(
                                R.string.storage_clear_old_read_articles_desc,
                                usage.readArticlesCount,
                            ),
                        icon = Icons.Outlined.DeleteSweep,
                        enabled = !uiState.isBusy && usage.readArticlesCount > 0,
                        onClick = { oldReadWindowDialogVisible = true },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_clear_ai_summary_runs),
                        desc =
                            stringResource(
                                R.string.storage_clear_ai_summary_runs_desc,
                                usage.aiSummaryRunsCount,
                            ),
                        icon = Icons.Outlined.History,
                        enabled = !uiState.isBusy && usage.aiSummaryRunsCount > 0,
                        onClick = {
                            viewModel.clearAiSummaryRunHistory { result ->
                                result
                                    .onSuccess {
                                        context.showToast(
                                            context.getString(
                                                R.string.storage_cleared_ai_runs_toast,
                                                it.deletedRunsCount,
                                                formatStorageSize(it.freedBytes),
                                            )
                                        )
                                    }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.storage_compact_database),
                        desc =
                            stringResource(
                                R.string.storage_compact_database_desc,
                                formatStorageSize(usage.databaseBytes),
                            ),
                        icon = Icons.Outlined.Storage,
                        enabled = !uiState.isBusy && usage.databaseBytes > 0L,
                        onClick = {
                            viewModel.compactDatabase { result ->
                                result
                                    .onSuccess { showFreedToast(it.freedBytes) }
                                    .onFailure { showFailureToast(it) }
                            }
                        },
                    ) {}
                    Tips(text = stringResource(R.string.storage_safety_tips))
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(
                        modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
                    )
                }
            }
        },
    )

    RadioDialog(
        visible = oldReadWindowDialogVisible,
        title = stringResource(R.string.storage_clear_old_read_articles),
        description = stringResource(R.string.storage_clear_old_read_articles_picker_desc),
        options =
            OldReadArticleRetentionWindow.entries.map { window ->
                RadioDialogOption(
                    text = windowLabel(window),
                    selected = false,
                ) {
                    pendingOldReadWindow = window
                }
            },
        onDismissRequest = { oldReadWindowDialogVisible = false },
    )

    val confirmWindow = pendingOldReadWindow
    RYDialog(
        visible = confirmWindow != null,
        onDismissRequest = { pendingOldReadWindow = null },
        icon = {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.storage_clear_old_read_articles),
            )
        },
        title = { Text(text = stringResource(R.string.storage_clear_old_read_articles)) },
        text = {
            if (confirmWindow != null) {
                Text(
                    text =
                        stringResource(
                            R.string.storage_clear_old_read_articles_confirm,
                            windowLabel(confirmWindow),
                        )
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val window = pendingOldReadWindow ?: return@TextButton
                    pendingOldReadWindow = null
                    viewModel.clearOldReadArticles(window) { result ->
                        result
                            .onSuccess { cleanup ->
                                if (cleanup.deletedArticlesCount == 0) {
                                    context.showToast(
                                        context.getString(R.string.storage_no_old_read_articles)
                                    )
                                } else {
                                    context.showToast(
                                        context.getString(
                                            R.string.storage_cleared_old_read_articles_toast,
                                            cleanup.deletedArticlesCount,
                                            formatStorageSize(cleanup.freedBytes),
                                        )
                                    )
                                }
                            }
                            .onFailure { showFailureToast(it) }
                    }
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { pendingOldReadWindow = null }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun windowLabel(window: OldReadArticleRetentionWindow): String =
    when (window) {
        OldReadArticleRetentionWindow.OLDER_THAN_7_DAYS ->
            stringResource(R.string.storage_read_window_7_days)
        OldReadArticleRetentionWindow.OLDER_THAN_30_DAYS ->
            stringResource(R.string.storage_read_window_30_days)
        OldReadArticleRetentionWindow.OLDER_THAN_90_DAYS ->
            stringResource(R.string.storage_read_window_90_days)
        OldReadArticleRetentionWindow.ALL_READ ->
            stringResource(R.string.storage_read_window_all)
    }
