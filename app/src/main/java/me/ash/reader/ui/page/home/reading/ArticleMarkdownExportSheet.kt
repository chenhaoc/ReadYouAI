package me.ash.reader.ui.page.home.reading

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import me.ash.reader.ui.component.base.consumeBottomSheetUpwardOverscroll

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArticleMarkdownExportSheet(
    input: ArticleMarkdownExportInput,
    onExportObsidian: (fileName: String, markdown: String) -> Unit,
    onSaveToFile: (fileName: String, markdown: String) -> Unit,
    onShareMarkdown: (fileName: String, markdown: String) -> Unit,
    onCopyMarkdown: (fileName: String, markdown: String) -> Unit,
) {
    var options by remember(input) {
        mutableStateOf(
            ArticleMarkdownExportOptions(
                includeFrontmatter = true,
                includeSummary = input.hasSummary,
                includeChatHistory = input.hasChatHistory,
                includeTranslation = input.hasMatchedTranslation,
                includeOriginalContent = true,
            )
        )
    }
    val fileName = remember(input.title, input.publishedAt) {
        buildArticleMarkdownFileName(title = input.title, publishedAt = input.publishedAt)
    }
    val markdown = remember(input, options) {
        buildArticleMarkdownNote(input = input, options = options)
    }

    val outerScrollState = rememberScrollState()
    val previewScrollState = rememberScrollState()

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .consumeBottomSheetUpwardOverscroll()
                .verticalScroll(state = outerScrollState, overscrollEffect = null)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
    ) {
        Text(
            text = stringResource(R.string.export_markdown_note),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "$fileName · ${stringResource(R.string.export_markdown_char_count, markdown.length)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Spacer(modifier = Modifier.height(12.dp))

        ExportOptionSwitchRow(
            label = stringResource(R.string.export_markdown_frontmatter),
            checked = options.includeFrontmatter,
            enabled = true,
            onCheckedChange = { options = options.copy(includeFrontmatter = it) },
        )
        ExportOptionSwitchRow(
            label = stringResource(R.string.ai_summary),
            subtitle = if (!input.hasSummary) stringResource(R.string.export_markdown_unavailable) else null,
            checked = options.includeSummary && input.hasSummary,
            enabled = input.hasSummary,
            onCheckedChange = { options = options.copy(includeSummary = it) },
        )
        ExportOptionSwitchRow(
            label =
                if (input.hasChatHistory) {
                    stringResource(R.string.export_markdown_chat_with_count, input.chatMessages.size)
                } else {
                    stringResource(R.string.export_markdown_chat)
                },
            subtitle = if (!input.hasChatHistory) stringResource(R.string.export_markdown_unavailable) else null,
            checked = options.includeChatHistory && input.hasChatHistory,
            enabled = input.hasChatHistory,
            onCheckedChange = { options = options.copy(includeChatHistory = it) },
        )
        ExportOptionSwitchRow(
            label = stringResource(R.string.export_markdown_translation),
            subtitle =
                if (!input.hasMatchedTranslation) {
                    stringResource(R.string.export_markdown_unavailable)
                } else {
                    null
                },
            checked = options.includeTranslation && input.hasMatchedTranslation,
            enabled = input.hasMatchedTranslation,
            onCheckedChange = { options = options.copy(includeTranslation = it) },
        )
        ExportOptionSwitchRow(
            label = stringResource(R.string.export_markdown_original),
            checked = options.includeOriginalContent,
            enabled = true,
            onCheckedChange = { options = options.copy(includeOriginalContent = it) },
        )

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.export_markdown_preview),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(max = 150.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .verticalScroll(state = previewScrollState, overscrollEffect = null)
                    .padding(12.dp)
        ) {
            Text(
                text = markdown.take(1500),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = { onExportObsidian(fileName, markdown) },
        ) {
            Icon(imageVector = Icons.Rounded.AutoAwesome, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.export_to_obsidian))
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { onSaveToFile(fileName, markdown) }) {
                Icon(imageVector = Icons.Outlined.Save, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.export_markdown_save_file))
            }
            OutlinedButton(onClick = { onShareMarkdown(fileName, markdown) }) {
                Icon(imageVector = Icons.Outlined.Share, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.export_markdown_share))
            }
            FilterChip(
                selected = false,
                onClick = { onCopyMarkdown(fileName, markdown) },
                leadingIcon = { Icon(imageVector = Icons.Outlined.ContentCopy, contentDescription = null) },
                label = { Text(text = stringResource(R.string.copy)) },
            )
        }
    }
}

@Composable
private fun ExportOptionSwitchRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clickable(enabled = enabled) { onCheckedChange(!checked) }
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    },
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}
