package me.ash.reader.ui.page.home.feeds.drawer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.domain.service.toAutoMarkReadOverride
import me.ash.reader.domain.service.toKeepArchivedOverride
import me.ash.reader.domain.service.toMaxArticlesPerFeedOverride
import me.ash.reader.infrastructure.preference.AutoMarkReadPreference
import me.ash.reader.infrastructure.preference.KeepArchivedPreference
import me.ash.reader.infrastructure.preference.MaxArticlesPerFeedPreference
import me.ash.reader.ui.component.base.RYSelectionChip
import me.ash.reader.ui.component.base.RadioDialog
import me.ash.reader.ui.component.base.RadioDialogOption
import me.ash.reader.ui.component.base.Subtitle

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RetentionOverridesSection(
    followLabelRes: Int,
    keepArchivedOverrideMillis: Long?,
    autoMarkReadOverrideMillis: Long?,
    maxArticlesPerFeedOverride: Int?,
    inheritedKeepArchived: KeepArchivedPreference,
    inheritedAutoMarkRead: AutoMarkReadPreference,
    inheritedMaxArticlesPerFeed: MaxArticlesPerFeedPreference,
    onKeepArchivedOverrideChange: (Long?) -> Unit,
    onAutoMarkReadOverrideChange: (Long?) -> Unit,
    onMaxArticlesPerFeedOverrideChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var keepArchivedDialogVisible by remember { mutableStateOf(false) }
    var autoMarkReadDialogVisible by remember { mutableStateOf(false) }
    var maxArticlesDialogVisible by remember { mutableStateOf(false) }

    val keepArchivedOverride = keepArchivedOverrideMillis.toKeepArchivedOverride()
    val autoMarkReadOverride = autoMarkReadOverrideMillis.toAutoMarkReadOverride()
    val maxArticlesOverride = maxArticlesPerFeedOverride.toMaxArticlesPerFeedOverride()

    val keepArchivedValueText =
        if (keepArchivedOverride != null) {
            keepArchivedOverride.toDesc(context)
        } else {
            stringResource(R.string.retention_inherited_short, inheritedKeepArchived.toDesc(context))
        }
    val autoMarkReadValueText =
        if (autoMarkReadOverride != null) {
            autoMarkReadOverride.toDesc(context)
        } else {
            stringResource(R.string.retention_inherited_short, inheritedAutoMarkRead.toDesc(context))
        }
    val maxArticlesValueText =
        if (maxArticlesOverride != null) {
            maxArticlesOverride.toDesc(context)
        } else {
            stringResource(
                R.string.retention_inherited_short,
                inheritedMaxArticlesPerFeed.toDesc(context),
            )
        }

    Subtitle(modifier = modifier, text = stringResource(R.string.article_retention))
    Spacer(modifier = Modifier.height(10.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        RYSelectionChip(
            modifier = Modifier,
            content =
                stringResource(
                    R.string.retention_chip_format,
                    stringResource(R.string.retention_chip_keep_archived),
                    keepArchivedValueText,
                ),
            selected = keepArchivedOverride != null,
        ) {
            keepArchivedDialogVisible = true
        }
        RYSelectionChip(
            modifier = Modifier,
            content =
                stringResource(
                    R.string.retention_chip_format,
                    stringResource(R.string.retention_chip_auto_mark_read),
                    autoMarkReadValueText,
                ),
            selected = autoMarkReadOverride != null,
        ) {
            autoMarkReadDialogVisible = true
        }
        RYSelectionChip(
            modifier = Modifier,
            content =
                stringResource(
                    R.string.retention_chip_format,
                    stringResource(R.string.retention_chip_max_articles),
                    maxArticlesValueText,
                ),
            selected = maxArticlesOverride != null,
        ) {
            maxArticlesDialogVisible = true
        }
    }

    RadioDialog(
        visible = keepArchivedDialogVisible,
        title = stringResource(R.string.keep_archived_articles),
        options =
            listOf(
                RadioDialogOption(
                    text = stringResource(followLabelRes, inheritedKeepArchived.toDesc(context)),
                    selected = keepArchivedOverride == null,
                ) {
                    onKeepArchivedOverrideChange(null)
                }
            ) +
                KeepArchivedPreference.values.map { option ->
                    RadioDialogOption(
                        text = option.toDesc(context),
                        selected = keepArchivedOverride == option,
                    ) {
                        onKeepArchivedOverrideChange(option.value)
                    }
                },
    ) {
        keepArchivedDialogVisible = false
    }

    RadioDialog(
        visible = autoMarkReadDialogVisible,
        title = stringResource(R.string.auto_mark_read_articles),
        options =
            listOf(
                RadioDialogOption(
                    text = stringResource(followLabelRes, inheritedAutoMarkRead.toDesc(context)),
                    selected = autoMarkReadOverride == null,
                ) {
                    onAutoMarkReadOverrideChange(null)
                }
            ) +
                AutoMarkReadPreference.values.map { option ->
                    RadioDialogOption(
                        text = option.toDesc(context),
                        selected = autoMarkReadOverride == option,
                    ) {
                        onAutoMarkReadOverrideChange(option.value)
                    }
                },
    ) {
        autoMarkReadDialogVisible = false
    }

    RadioDialog(
        visible = maxArticlesDialogVisible,
        title = stringResource(R.string.max_articles_per_feed),
        options =
            listOf(
                RadioDialogOption(
                    text =
                        stringResource(
                            followLabelRes,
                            inheritedMaxArticlesPerFeed.toDesc(context),
                        ),
                    selected = maxArticlesOverride == null,
                ) {
                    onMaxArticlesPerFeedOverrideChange(null)
                }
            ) +
                MaxArticlesPerFeedPreference.values.map { option ->
                    RadioDialogOption(
                        text = option.toDesc(context),
                        selected = maxArticlesOverride == option,
                    ) {
                        onMaxArticlesPerFeedOverrideChange(option.value)
                    }
                },
    ) {
        maxArticlesDialogVisible = false
    }
}
