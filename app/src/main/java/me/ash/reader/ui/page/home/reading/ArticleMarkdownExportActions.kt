package me.ash.reader.ui.page.home.reading

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.ash.reader.R
import me.ash.reader.ui.ext.showToast

sealed interface ObsidianLaunchResult {
    data object OpenedDirectly : ObsidianLaunchResult
    data object OpenedWithClipboard : ObsidianLaunchResult
    data object NotInstalledCopied : ObsidianLaunchResult
}

fun copyMarkdownToClipboard(
    context: Context,
    label: String,
    markdown: String,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText(label, markdown))
}

suspend fun shareMarkdownFile(
    context: Context,
    fileName: String,
    subject: String,
    markdown: String,
) {
    val uriResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
                val safeName = fileName.ifBlank { "readyou-note.md" }
                val file = File(exportDir, safeName)
                file.writeText(markdown, Charsets.UTF_8)
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
            }
        }
    withContext(Dispatchers.Main) {
        val uri =
            uriResult.getOrElse { error ->
                context.showToast(
                    error.message ?: context.getString(R.string.export_markdown_save_failed)
                )
                return@withContext
            }
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_STREAM, uri)
                if (markdown.length <= OBSIDIAN_URI_MAX_LENGTH) {
                    putExtra(Intent.EXTRA_TEXT, markdown)
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        runCatching {
            context.startActivity(
                Intent.createChooser(intent, context.getString(R.string.export_markdown_note))
            )
        }.onFailure { error ->
            context.showToast(
                error.message ?: context.getString(R.string.export_markdown_save_failed)
            )
        }
    }
}

fun launchObsidianExport(
    context: Context,
    noteName: String,
    markdown: String,
): ObsidianLaunchResult {
    val spec =
        buildObsidianNewNoteUriString(
            noteName = noteName,
            markdownContent = markdown,
        )
    if (spec.requiresClipboard) {
        copyMarkdownToClipboard(context = context, label = noteName, markdown = markdown)
    }
    return try {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(spec.uriString)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        context.startActivity(intent)
        if (spec.requiresClipboard) {
            ObsidianLaunchResult.OpenedWithClipboard
        } else {
            ObsidianLaunchResult.OpenedDirectly
        }
    } catch (_: ActivityNotFoundException) {
        if (!spec.requiresClipboard) {
            copyMarkdownToClipboard(context = context, label = noteName, markdown = markdown)
        }
        ObsidianLaunchResult.NotInstalledCopied
    }
}
