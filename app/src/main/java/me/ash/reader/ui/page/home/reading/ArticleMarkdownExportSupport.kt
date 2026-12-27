package me.ash.reader.ui.page.home.reading

import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.repository.ArticleTranslationPayloadCodec
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

const val OBSIDIAN_URI_MAX_LENGTH = 12_000
private const val MAX_NOTE_SLUG_LENGTH = 64
private const val DEFAULT_NOTE_SLUG = "readyou-note"

data class ArticleMarkdownExportOptions(
    val includeFrontmatter: Boolean = true,
    val includeSummary: Boolean = true,
    val includeChatHistory: Boolean = true,
    val includeTranslation: Boolean = true,
    val includeOriginalContent: Boolean = true,
)

data class ArticleMarkdownExportInput(
    val title: String,
    val feedName: String,
    val author: String? = null,
    val link: String = "",
    val publishedAt: Date? = null,
    val exportedAt: Date = Date(),
    val isStarred: Boolean = false,
    val aiSummary: String? = null,
    val htmlContent: String? = null,
    val translatedBlocksJson: String? = null,
    val translationSourceHash: String? = null,
    val chatMessages: List<AiChatMessage> = emptyList(),
    val conversionMode: TraditionalChineseConversionPreference =
        TraditionalChineseConversionPreference.Off,
) {
    val hasSummary: Boolean
        get() = !aiSummary.isNullOrBlank()

    val hasChatHistory: Boolean
        get() = chatMessages.isNotEmpty()

    val hasMatchedTranslation: Boolean by lazy {
        resolveMatchedTranslations(this).isNotEmpty()
    }
}

data class ObsidianLaunchSpec(
    val uriString: String,
    val requiresClipboard: Boolean,
)

fun buildArticleMarkdownNote(
    input: ArticleMarkdownExportInput,
    options: ArticleMarkdownExportOptions = ArticleMarkdownExportOptions(),
): String {
    val shouldConvert =
        input.conversionMode != TraditionalChineseConversionPreference.Off &&
            TraditionalChineseConverter.shouldConvert(
                input.title,
                input.feedName,
                input.author.orEmpty(),
                input.aiSummary.orEmpty(),
                input.htmlContent.orEmpty(),
            )
    fun maybeConvert(text: String): String =
        if (shouldConvert && text.isNotEmpty()) {
            TraditionalChineseConverter.convertPlainTextForced(text, input.conversionMode)
        } else {
            text
        }

    val cleanTitle = maybeConvert(input.title.trim()).ifBlank { "Untitled" }
    val cleanFeed = maybeConvert(input.feedName.trim())
    val cleanAuthor = maybeConvert(input.author?.trim().orEmpty())
    val cleanLink = input.link.trim()
    val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    val sections = mutableListOf<String>()

    if (options.includeFrontmatter) {
        val frontmatter =
            buildString {
                appendLine("---")
                appendLine("title: ${yamlDoubleQuoted(cleanTitle)}")
                if (cleanFeed.isNotEmpty()) {
                    appendLine("source: ${yamlDoubleQuoted(cleanFeed)}")
                }
                if (cleanAuthor.isNotEmpty()) {
                    appendLine("author: ${yamlDoubleQuoted(cleanAuthor)}")
                }
                if (cleanLink.isNotEmpty()) {
                    appendLine("url: ${yamlDoubleQuoted(cleanLink)}")
                }
                input.publishedAt?.let {
                    appendLine("published: ${dateFormat.format(it)}")
                }
                appendLine("exported: ${dateTimeFormat.format(input.exportedAt)}")
                if (input.isStarred) {
                    appendLine("starred: true")
                }
                appendLine("tags:")
                appendLine("  - ReadYouAI")
                appendLine("  - RSS")
                append("---")
            }
        sections += frontmatter
    }

    val header =
        buildString {
            append("# ")
            append(cleanTitle)
            val metaParts =
                buildList {
                    if (cleanFeed.isNotEmpty()) add("来源：$cleanFeed")
                    if (cleanAuthor.isNotEmpty()) add("作者：$cleanAuthor")
                    input.publishedAt?.let { add("发布：${dateFormat.format(it)}") }
                    if (cleanLink.isNotEmpty()) add("[原文链接]($cleanLink)")
                }
            if (metaParts.isNotEmpty()) {
                appendLine()
                appendLine()
                append("> ")
                append(metaParts.joinToString(" · "))
            }
        }
    sections += header

    if (options.includeSummary && !input.aiSummary.isNullOrBlank()) {
        sections += "## AI 摘要\n\n${maybeConvert(input.aiSummary.trim())}"
    }

    if (options.includeChatHistory && input.chatMessages.isNotEmpty()) {
        val chatSection =
            buildString {
                appendLine("## AI 问答记录")
                var questionIndex = 0
                input.chatMessages.forEach { message ->
                    val content = maybeConvert(message.content.trim())
                    if (content.isEmpty()) return@forEach
                    appendLine()
                    if (message.role == AI_CHAT_ROLE_USER) {
                        questionIndex += 1
                        appendLine("### Q$questionIndex")
                        appendLine()
                        appendLine(content)
                    } else {
                        appendLine(content)
                    }
                }
            }.trimEnd()
        sections += chatSection
    }

    val bodySection =
        buildBodyMarkdownSection(
            input = input,
            options = options,
            convertText = ::maybeConvert,
        )
    if (bodySection.isNotBlank()) {
        sections += bodySection
    }

    return sections.joinToString(separator = "\n\n").trimEnd() + "\n"
}

fun buildArticleMarkdownFileName(
    title: String,
    publishedAt: Date? = null,
): String {
    val sanitizedSlug =
        title
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ' ')
            .take(MAX_NOTE_SLUG_LENGTH)
            .trim()
            .ifBlank { DEFAULT_NOTE_SLUG }
    val prefix =
        publishedAt?.let {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it) + "-"
        }.orEmpty()
    return "$prefix$sanitizedSlug.md"
}

fun buildObsidianNewNoteUriString(
    noteName: String,
    markdownContent: String,
    maxUriLength: Int = OBSIDIAN_URI_MAX_LENGTH,
): ObsidianLaunchSpec {
    val trimmedName = noteName.trim().removeSuffix(".md").ifBlank { DEFAULT_NOTE_SLUG }
    val encodedName = encodeUriQueryComponent(trimmedName)
    val encodedContent = encodeUriQueryComponent(markdownContent)
    val directUri = "obsidian://new?name=$encodedName&content=$encodedContent"
    return if (directUri.length <= maxUriLength) {
        ObsidianLaunchSpec(uriString = directUri, requiresClipboard = false)
    } else {
        ObsidianLaunchSpec(
            uriString = "obsidian://new?name=$encodedName&clipboard=true",
            requiresClipboard = true,
        )
    }
}

internal fun resolveMatchedTranslations(
    input: ArticleMarkdownExportInput,
): Map<String, String> {
    val rawHtml = input.htmlContent?.takeIf { it.isNotBlank() } ?: return emptyMap()
    val rawJson = input.translatedBlocksJson?.takeIf { it.isNotBlank() } ?: return emptyMap()
    val blocks = ArticleContentBlockParser.parse(content = rawHtml, baseUrl = input.link)
    if (blocks.isEmpty()) return emptyMap()
    if (!input.translationSourceHash.isNullOrBlank()) {
        val currentHash = ArticleContentBlockParser.translationSourceHash(blocks)
        if (currentHash != input.translationSourceHash) {
            return emptyMap()
        }
    }
    val blockIds = blocks.mapTo(hashSetOf()) { it.id }
    val decoded = ArticleTranslationPayloadCodec.decodeStoredBlocks(rawJson)
    return decoded
        .filter { it.id in blockIds && it.translatedText.isNotBlank() }
        .associate { it.id to it.translatedText.trim() }
}

private fun buildBodyMarkdownSection(
    input: ArticleMarkdownExportInput,
    options: ArticleMarkdownExportOptions,
    convertText: (String) -> String = { it },
): String {
    if (!options.includeOriginalContent && !options.includeTranslation) return ""
    val rawHtml = input.htmlContent?.takeIf { it.isNotBlank() } ?: return ""
    val blocks = ArticleContentBlockParser.parse(content = rawHtml, baseUrl = input.link)
    if (blocks.isEmpty()) return ""

    val translations =
        if (options.includeTranslation) resolveMatchedTranslations(input) else emptyMap()
    val hasTranslations = translations.isNotEmpty()

    return when {
        options.includeOriginalContent && hasTranslations -> {
            val parts = mutableListOf("## 双语正文")
            blocks.forEach { block ->
                val originalMd = convertBlockMarkdown(block, input.link, convertText)
                val translated = translations[block.id]?.let(convertText)
                if (originalMd.isNotEmpty()) parts += originalMd
                if (!translated.isNullOrBlank()) {
                    parts +=
                        if (block.type == ArticleContentBlockType.Heading) {
                            "> **$translated**"
                        } else {
                            translated.lines().joinToString("\n") { line -> "> $line" }
                        }
                }
            }
            if (parts.size <= 1) "" else parts.joinToString("\n\n")
        }
        options.includeTranslation && hasTranslations -> {
            val parts = mutableListOf("## 中文译文")
            blocks.forEach { block ->
                val translated = translations[block.id]?.let(convertText)
                if (!translated.isNullOrBlank()) {
                    parts +=
                        when (block.type) {
                            ArticleContentBlockType.Heading -> "### $translated"
                            ArticleContentBlockType.Quote ->
                                translated.lines().joinToString("\n") { "> $it" }
                            ArticleContentBlockType.ListItem -> "- $translated"
                            else -> translated
                        }
                } else if (
                    block.type in
                        setOf(
                            ArticleContentBlockType.Image,
                            ArticleContentBlockType.CodeBlock,
                            ArticleContentBlockType.Divider,
                            ArticleContentBlockType.Table,
                        )
                ) {
                    val mediaMd = convertBlockMarkdown(block, input.link, convertText)
                    if (mediaMd.isNotEmpty()) parts += mediaMd
                }
            }
            if (parts.size <= 1) "" else parts.joinToString("\n\n")
        }
        options.includeOriginalContent -> {
            val parts = mutableListOf("## 正文内容")
            blocks.forEach { block ->
                val md = convertBlockMarkdown(block, input.link, convertText)
                if (md.isNotEmpty()) parts += md
            }
            if (parts.size <= 1) "" else parts.joinToString("\n\n")
        }
        else -> ""
    }
}

private fun convertBlockMarkdown(
    block: ArticleContentBlock,
    baseUrl: String,
    convertText: (String) -> String,
): String {
    return when (block.type) {
        ArticleContentBlockType.CodeBlock,
        ArticleContentBlockType.Video,
        ArticleContentBlockType.Divider -> block.toMarkdown(baseUrl).trim()
        else -> block.toMarkdown(baseUrl, convertText).trim()
    }
}

private fun ArticleContentBlock.toMarkdown(
    baseUrl: String,
    convertText: (String) -> String = { it },
): String {
    val doc = Jsoup.parseBodyFragment(originalHtml, baseUrl)
    val root = doc.body().children().firstOrNull() ?: doc.body()
    return when (type) {
        ArticleContentBlockType.Heading -> {
            val rawLevel =
                Regex("h([1-6])", RegexOption.IGNORE_CASE)
                    .matchEntire(root.tagName())
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
                    ?: 2
            val level = (rawLevel + 1).coerceIn(2, 6)
            val text = renderInlineMarkdown(root, convertText).replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) "" else "${"#".repeat(level)} $text"
        }
        ArticleContentBlockType.Paragraph -> renderInlineMarkdown(root, convertText).trim()
        ArticleContentBlockType.Quote -> {
            val text = renderInlineMarkdown(root, convertText).trim()
            if (text.isEmpty()) "" else text.lines().joinToString("\n") { "> $it" }
        }
        ArticleContentBlockType.ListItem -> {
            val text = renderInlineMarkdown(root, convertText).trim()
            if (text.isEmpty()) "" else "- $text"
        }
        ArticleContentBlockType.CodeBlock -> {
            val codeEl = root.selectFirst("code") ?: root
            val lang =
                codeEl.classNames()
                    .firstOrNull { it.startsWith("language-") || it.startsWith("lang-") }
                    ?.substringAfter('-')
                    .orEmpty()
            val code = codeEl.wholeText().trimEnd('\n')
            if (code.isBlank()) "" else "```$lang\n$code\n```"
        }
        ArticleContentBlockType.Image -> {
            val img = if (root.tagName().equals("img", true)) root else root.selectFirst("img")
            val src = img?.absUrl("src").takeUnless { it.isNullOrBlank() } ?: img?.attr("src").orEmpty()
            val alt = img?.attr("alt")?.trim()?.let(convertText).orEmpty()
            if (src.isBlank()) "" else "![$alt]($src)"
        }
        ArticleContentBlockType.Video -> {
            val video = if (root.tagName().equals("video", true)) root else root.selectFirst("video, iframe")
            val src = video?.absUrl("src").takeUnless { it.isNullOrBlank() } ?: video?.attr("src").orEmpty()
            val title = video?.attr("title")?.trim().takeUnless { it.isNullOrBlank() } ?: "视频"
            if (src.isBlank()) "" else "[$title]($src)"
        }
        ArticleContentBlockType.Divider -> "---"
        ArticleContentBlockType.Table -> renderTableMarkdown(root, convertText)
    }
}

private fun renderTableMarkdown(
    root: Element,
    convertText: (String) -> String = { it },
): String {
    val rows = root.select("tr")
    if (rows.isEmpty()) return convertText(root.text().trim())
    val matrix =
        rows.map { row ->
            row.select("th, td").map { cell ->
                renderInlineMarkdown(cell, convertText)
                    .replace("|", "\\|")
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }
        }.filter { it.isNotEmpty() }
    if (matrix.isEmpty()) return ""
    val colCount = matrix.maxOf { it.size }
    val normalized = matrix.map { row -> row + List(colCount - row.size) { "" } }
    return buildString {
        appendLine("| ${normalized.first().joinToString(" | ")} |")
        appendLine("| ${List(colCount) { "---" }.joinToString(" | ")} |")
        normalized.drop(1).forEach { row ->
            appendLine("| ${row.joinToString(" | ")} |")
        }
    }.trimEnd()
}

private fun renderInlineMarkdown(
    node: Node,
    convertText: (String) -> String = { it },
): String {
    val sb = StringBuilder()
    node.childNodes().forEach { child ->
        when (child) {
            is TextNode -> sb.append(convertText(child.text()))
            is Element -> {
                when (child.tagName().lowercase(Locale.US)) {
                    "br" -> sb.append("\n")
                    "a" -> {
                        val label = renderInlineMarkdown(child, convertText).trim()
                        val href =
                            child.absUrl("href").takeIf { it.isNotBlank() }
                                ?: child.attr("href").trim()
                        when {
                            href.isBlank() -> sb.append(label)
                            label.isBlank() -> sb.append(href)
                            else -> sb.append("[$label]($href)")
                        }
                    }
                    "code" -> {
                        val code = child.text()
                        if (code.isNotEmpty()) sb.append("`$code`")
                    }
                    "strong", "b" -> {
                        val inner = renderInlineMarkdown(child, convertText).trim()
                        if (inner.isNotEmpty()) sb.append("**$inner**")
                    }
                    "em", "i" -> {
                        val inner = renderInlineMarkdown(child, convertText).trim()
                        if (inner.isNotEmpty()) sb.append("*$inner*")
                    }
                    "img" -> {
                        val src =
                            child.absUrl("src").takeIf { it.isNotBlank() }
                                ?: child.attr("src").trim()
                        val alt = child.attr("alt").trim().let(convertText)
                        if (src.isNotBlank()) sb.append("![$alt]($src)")
                    }
                    else -> sb.append(renderInlineMarkdown(child, convertText))
                }
            }
        }
    }
    return sb.toString()
}

private fun yamlDoubleQuoted(raw: String): String {
    val escaped =
        raw
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
    return "\"$escaped\""
}

private fun encodeUriQueryComponent(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20")
