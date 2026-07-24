package me.ash.reader.ui.page.settings.troubleshooting

import android.content.ClipData
import android.content.Context
import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportGmailerrorred
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.work.WorkInfo
import java.util.Date
import kotlinx.coroutines.launch
import me.ash.reader.R
import me.ash.reader.domain.data.Log
import me.ash.reader.domain.model.ai.AiSummaryRunTrigger
import me.ash.reader.domain.model.ai.AiSummaryRunWithProgress
import me.ash.reader.domain.service.SyncWorker.Companion.ONETIME_WORK_TAG
import me.ash.reader.domain.service.SyncWorker.Companion.PERIODIC_WORK_TAG
import me.ash.reader.infrastructure.preference.OpenLinkPreference
import me.ash.reader.ui.component.base.Banner
import me.ash.reader.ui.component.base.DisplayText
import me.ash.reader.ui.component.base.FeedbackIconButton
import me.ash.reader.ui.component.base.RYDialog
import me.ash.reader.ui.component.base.RYScaffold
import me.ash.reader.ui.component.base.Subtitle
import me.ash.reader.ui.component.ai.AiSummaryRunDetailsDialog
import me.ash.reader.ui.component.ai.aiSummaryStateLabel
import me.ash.reader.ui.component.ai.formatAiSummaryRunProgress
import me.ash.reader.ui.ext.DateFormat
import me.ash.reader.ui.ext.MimeType
import me.ash.reader.ui.ext.collectAsStateValue
import me.ash.reader.ui.ext.getCurrentVersion
import me.ash.reader.ui.ext.openURL
import me.ash.reader.ui.ext.toString
import me.ash.reader.ui.page.settings.SettingItem
import me.ash.reader.ui.theme.palette.onLight

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TroubleshootingPage(
    onBack: () -> Unit,
    initialRunId: String? = null,
    viewModel: TroubleshootingViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val hapticFeedback = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val uiState = viewModel.troubleshootingUiState.collectAsStateValue()
    val aiSummaryRuns = viewModel.aiSummaryRuns.collectAsStateValue(emptyList())
    var byteArray by remember { mutableStateOf(ByteArray(0)) }
    var selectedAiSummaryRunId by remember { mutableStateOf(initialRunId) }
    var aiSummaryFilter by remember { mutableStateOf(AiSummaryRunFilter.ALL) }
    val filteredAiSummaryRuns = remember(aiSummaryRuns, aiSummaryFilter) {
        filterAiSummaryRuns(aiSummaryRuns, aiSummaryFilter)
    }

    val selectedAiSummaryRun =
        aiSummaryRuns.firstOrNull { it.run.id == selectedAiSummaryRunId }

    LaunchedEffect(initialRunId) {
        if (initialRunId != null) selectedAiSummaryRunId = initialRunId
    }

    val syncLogList = remember { mutableStateListOf<Log>() }

    LaunchedEffect(viewModel) { viewModel.getSyncLogs().let { syncLogList.addAll(it) } }

    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MimeType.JSON)) {
            result ->
            viewModel.exportPreferencesAsJSON(context) { byteArray ->
                result?.let { uri ->
                    context.contentResolver.openOutputStream(uri)?.use { outputStream ->
                        outputStream.write(byteArray)
                    }
                }
            }
        }

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let { uri ->
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    byteArray = inputStream.readBytes()
                    viewModel.tryImport(context, byteArray)
                }
            }
        }

    val onetimeWorkerInfos =
        viewModel.workManager
            .getWorkInfosByTagFlow(ONETIME_WORK_TAG)
            .collectAsStateValue(emptyList())

    val periodicWorkerInfos =
        viewModel.workManager
            .getWorkInfosByTagFlow(PERIODIC_WORK_TAG)
            .collectAsStateValue(emptyList())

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
                    DisplayText(text = stringResource(R.string.troubleshooting), desc = "")
                    Spacer(modifier = Modifier.height(16.dp))
                    Banner(
                        title = stringResource(R.string.bug_report),
                        icon = Icons.Outlined.Info,
                        action = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = stringResource(R.string.go_to),
                            )
                        },
                    ) {
                        context.openURL(
                            context.getString(R.string.issue_tracer_url),
                            OpenLinkPreference.AutoPreferCustomTabs,
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp),
                        text = stringResource(R.string.app_preferences),
                    )
                    SettingItem(
                        title = stringResource(R.string.import_from_json),
                        onClick = { importLauncher.launch(arrayOf(MimeType.ANY)) },
                    ) {}
                    SettingItem(
                        title = stringResource(R.string.export_as_json),
                        onClick = { preferenceFileLauncher(context, exportLauncher) },
                    ) {}
                    Spacer(modifier = Modifier.height(24.dp))
                }
                if (aiSummaryRuns.isNotEmpty()) {
                    item {
                        Subtitle(
                            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 24.dp),
                            text = stringResource(R.string.ai_summary_runs),
                        )
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
                        ) {
                            AiSummaryRunFilter.entries.forEachIndexed { index, filter ->
                                SegmentedButton(
                                    selected = aiSummaryFilter == filter,
                                    onClick = { aiSummaryFilter = filter },
                                    shape = SegmentedButtonDefaults.itemShape(index, AiSummaryRunFilter.entries.size),
                                    label = {
                                        Text(
                                            stringResource(
                                                when (filter) {
                                                    AiSummaryRunFilter.ALL -> R.string.ai_summary_filter_all
                                                    AiSummaryRunFilter.AUTOMATIC -> R.string.ai_summary_filter_automatic
                                                    AiSummaryRunFilter.MANUAL -> R.string.ai_summary_filter_manual
                                                }
                                            )
                                        )
                                    },
                                )
                            }
                        }
                    }
                    items(filteredAiSummaryRuns, key = { it.run.id }) { run ->
                        AiSummaryRunItem(
                            run = run,
                            onClick = { selectedAiSummaryRunId = run.run.id },
                        )
                    }
                }
                if (syncLogList.isNotEmpty()) {
                    item {
                        Subtitle(
                            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 24.dp),
                            text = stringResource(R.string.sync_errors),
                        )
                    }
                    items(syncLogList) { SyncLogItem(log = it) }
                    item {
                        Button(
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 24.dp),
                            onClick = {
                                viewModel.clearSyncLogs()
                                syncLogList.clear()
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(R.string.clear))
                        }
                    }
                }
                item {
                    Subtitle(
                        modifier = Modifier.padding(horizontal = 24.dp).padding(top = 24.dp),
                        text = stringResource(R.string.worker_infos),
                    )
                }
                items(onetimeWorkerInfos) {
                    WorkInfo(
                        tags = it.tags,
                        state = it.state,
                        nextScheduledMillis = it.nextScheduleTimeMillis,
                    )
                }
                items(periodicWorkerInfos) {
                    WorkInfo(
                        tags = it.tags,
                        state = it.state,
                        nextScheduledMillis = it.nextScheduleTimeMillis,
                    )
                }
                item {
                    Button(
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 24.dp),
                        onClick = {
                            viewModel.clearWorkerHistory()
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(R.string.clear))
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(24.dp))
                    Spacer(
                        modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)
                    )
                }
            }
        },
    )

    RYDialog(
        visible = uiState.warningDialogVisible,
        onDismissRequest = { viewModel.hideWarningDialog() },
        icon = {
            Icon(
                imageVector = Icons.Outlined.ReportGmailerrorred,
                contentDescription = stringResource(R.string.import_from_json),
            )
        },
        title = { Text(text = stringResource(R.string.import_from_json)) },
        text = { Text(text = stringResource(R.string.invalid_json_file_warning)) },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.hideWarningDialog()
                    viewModel.importPreferencesFromJSON(context, byteArray)
                }
            ) {
                Text(text = stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.hideWarningDialog() }) {
                Text(text = stringResource(R.string.cancel))
            }
        },
    )

    AiSummaryRunDetailsDialog(
        run = selectedAiSummaryRun,
        showWorkerState = true,
        onDismiss = { selectedAiSummaryRunId = null },
    )
}

@Composable
private fun AiSummaryRunItem(run: AiSummaryRunWithProgress, onClick: () -> Unit) {
    val context = LocalContext.current
    val trigger =
        if (run.run.trigger == AiSummaryRunTrigger.MANUAL) {
            stringResource(R.string.ai_summary_run_manual)
        } else {
            stringResource(R.string.ai_summary_run_auto)
        }
    Column(
        modifier =
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp)
    ) {
        Text(
            text = "$trigger · ${run.run.createdAt.toString(DateFormat.YYYY_MM_DD_HH_MM_SS)}",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = formatAiSummaryRunProgress(context, run),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun preferenceFileLauncher(
    context: Context,
    launcher: ManagedActivityResultLauncher<String, Uri?>,
) {
    launcher.launch(
        "Read-You-" +
            "${context.getCurrentVersion()}-settings-" +
            "${Date().toString(DateFormat.YYYY_MM_DD_DASH_HH_MM_SS_DASH)}.json"
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WorkInfo(
    tags: Set<String>,
    state: WorkInfo.State,
    nextScheduledMillis: Long,
    modifier: Modifier = Modifier,
) {
    val date = remember(nextScheduledMillis) { Date(nextScheduledMillis) }
    Column(modifier = modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
        Text(tags.toString(), style = MaterialTheme.typography.bodyLarge)
        Text(state.toString(), style = MaterialTheme.typography.bodySmall)
        if (tags.contains(PERIODIC_WORK_TAG) && state != WorkInfo.State.FAILED) {
            Text("Next scheduled time: $date", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun SyncLogItem(log: Log, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable {
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipEntry(ClipData.newPlainText(log.fileName, log.content))
                        )
                    }
                }
                .padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        Text(log.fileName, style = MaterialTheme.typography.titleMedium)
        Text(
            log.content,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
