package me.ash.reader.ui.page.home.reading

import com.google.gson.Gson
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.repository.TranslatedArticleBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleMarkdownExportSupportTest {

    private fun dateOf(year: Int, month: Int, day: Int, hour: Int = 9, minute: Int = 30): Date {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.time
    }

    private fun sampleInput(): ArticleMarkdownExportInput {
        val html =
            """
            <h2>Section One</h2>
            <p>Read <a href="https://example.com/ref">this doc</a> with <code>code()</code> and <strong>bold</strong>.</p>
            <pre><code class="language-kotlin">val x = 1</code></pre>
            <img src="https://example.com/pic.png" alt="Demo" />
            """.trimIndent()
        val blocks = ArticleContentBlockParser.parse(html, "https://example.com/post")
        val sourceHash = ArticleContentBlockParser.translationSourceHash(blocks)
        val translated =
            blocks.filter { it.isTranslationEligible }.map {
                TranslatedArticleBlock(id = it.id, translatedText = "译文：${it.translationText}")
            }
        return ArticleMarkdownExportInput(
            title = "AI \"Weekly\" \\ Deep Dive",
            feedName = "Tech Digest",
            author = "Alice",
            link = "https://example.com/post",
            publishedAt = dateOf(2026, 12, 20),
            exportedAt = dateOf(2026, 12, 26, 22, 15),
            isStarred = true,
            aiSummary = "First paragraph.\n\nSecond paragraph.",
            htmlContent = html,
            translatedBlocksJson = Gson().toJson(translated),
            translationSourceHash = sourceHash,
            chatMessages =
                listOf(
                    AiChatMessage(
                        id = 1,
                        articleId = "a1",
                        role = AI_CHAT_ROLE_USER,
                        content = "Why does this matter?",
                        contextType = AI_CHAT_CONTEXT_MANUAL,
                    ),
                    AiChatMessage(
                        id = 2,
                        articleId = "a1",
                        role = AI_CHAT_ROLE_ASSISTANT,
                        content = "Because it simplifies workflows.",
                        contextType = AI_CHAT_CONTEXT_MANUAL,
                    ),
                ),
        )
    }

    @Test
    fun buildArticleMarkdownNote_fullBilingualExport_containsFrontmatterSummaryChatAndBody() {
        val note = buildArticleMarkdownNote(sampleInput(), ArticleMarkdownExportOptions())

        assertTrue(note.startsWith("---\n"))
        assertTrue(note.contains("""title: "AI \"Weekly\" \\ Deep Dive""""))
        assertTrue(note.contains("""source: "Tech Digest""""))
        assertTrue(note.contains("""author: "Alice""""))
        assertTrue(note.contains("published: 2026-12-20"))
        assertTrue(note.contains("starred: true"))
        assertTrue(note.contains("- ReadYouAI"))
        assertTrue(note.contains("## AI 摘要"))
        assertTrue(note.contains("## AI 问答记录"))
        assertTrue(note.contains("### Q1\n\nWhy does this matter?"))
        assertTrue(note.contains("Because it simplifies workflows."))
        assertTrue(note.contains("## 双语正文"))
        assertTrue(note.contains("### Section One"))
        assertTrue(note.contains("[this doc](https://example.com/ref)"))
        assertTrue(note.contains("`code()`"))
        assertTrue(note.contains("**bold**"))
        assertTrue(note.contains("```kotlin\nval x = 1\n```"))
        assertTrue(note.contains("![Demo](https://example.com/pic.png)"))
        assertTrue(note.contains("> 译文："))
    }

    @Test
    fun buildArticleMarkdownNote_compactAndTranslationOnlyModes_respectOptions() {
        val input = sampleInput()
        val compact =
            buildArticleMarkdownNote(
                input,
                ArticleMarkdownExportOptions(
                    includeFrontmatter = false,
                    includeSummary = true,
                    includeChatHistory = true,
                    includeTranslation = false,
                    includeOriginalContent = false,
                ),
            )
        assertFalse(compact.startsWith("---\n"))
        assertTrue(compact.contains("## AI 摘要"))
        assertTrue(compact.contains("## AI 问答记录"))
        assertFalse(compact.contains("## 正文内容"))
        assertFalse(compact.contains("## 中文译文"))

        val translationOnly =
            buildArticleMarkdownNote(
                input,
                ArticleMarkdownExportOptions(
                    includeFrontmatter = false,
                    includeSummary = false,
                    includeChatHistory = false,
                    includeTranslation = true,
                    includeOriginalContent = false,
                ),
            )
        assertTrue(translationOnly.contains("## 中文译文"))
        assertTrue(translationOnly.contains("![Demo](https://example.com/pic.png)"))
        assertFalse(translationOnly.contains("## 双语正文"))

        val staleHashNote =
            buildArticleMarkdownNote(
                input.copy(translationSourceHash = "outdated-hash"),
                ArticleMarkdownExportOptions(
                    includeFrontmatter = false,
                    includeSummary = false,
                    includeChatHistory = false,
                    includeTranslation = true,
                    includeOriginalContent = true,
                ),
            )
        assertTrue(staleHashNote.contains("## 正文内容"))
        assertFalse(staleHashNote.contains("## 双语正文"))
    }

    @Test
    fun buildArticleMarkdownFileName_sanitizesIllegalCharactersAndHandlesBlankTitle() {
        val name =
            buildArticleMarkdownFileName(
                title = "Hello/World: A*B?\"C\"<D>|E   Test",
                publishedAt = dateOf(2026, 12, 20),
            )
        assertEquals("2026-12-20-Hello World A B C D E Test.md", name)

        val blank = buildArticleMarkdownFileName(title = " / : * ", publishedAt = null)
        assertEquals("readyou-note.md", blank)

        val longTitle = "a".repeat(120)
        val longName = buildArticleMarkdownFileName(title = longTitle, publishedAt = null)
        assertTrue(longName.endsWith(".md"))
        assertEquals(64 + 3, longName.length)
    }

    @Test
    fun buildObsidianNewNoteUriString_usesDirectContentWhenShortAndClipboardWhenLong() {
        val shortSpec =
            buildObsidianNewNoteUriString(
                noteName = "2026-12-20-Note.md",
                markdownContent = "# Hello\nWorld",
            )
        assertFalse(shortSpec.requiresClipboard)
        assertTrue(shortSpec.uriString.startsWith("obsidian://new?name=2026-12-20-Note&content="))
        assertTrue(shortSpec.uriString.contains("%23%20Hello%0AWorld"))

        val longSpec =
            buildObsidianNewNoteUriString(
                noteName = "2026-12-20-Long.md",
                markdownContent = "x".repeat(OBSIDIAN_URI_MAX_LENGTH + 100),
            )
        assertTrue(longSpec.requiresClipboard)
        assertEquals(
            "obsidian://new?name=2026-12-20-Long&clipboard=true",
            longSpec.uriString,
        )
    }

    @Test
    fun buildArticleMarkdownNote_traditionalConversionPreservesUrlsAndInlineCode() {
        val html =
            """<p>請參考 <a href="https://example.com/繁體路徑">這篇文章</a> 與 <code>繁體識別碼()</code></p>"""
        val input =
            ArticleMarkdownExportInput(
                title = "測試標題",
                feedName = "科技報",
                author = null,
                link = "https://example.com/繁體原文",
                publishedAt = dateOf(2026, 12, 27),
                exportedAt = dateOf(2026, 12, 27),
                isStarred = false,
                aiSummary = null,
                htmlContent = html,
                translatedBlocksJson = null,
                translationSourceHash = null,
                chatMessages = emptyList(),
                conversionMode = me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference.SimplifiedCharacters,
            )
        val note =
            buildArticleMarkdownNote(
                input = input,
                options =
                    ArticleMarkdownExportOptions(
                        includeFrontmatter = false,
                        includeSummary = false,
                        includeChatHistory = false,
                        includeTranslation = false,
                        includeOriginalContent = true,
                    ),
            )
        assertTrue(note.contains("https://example.com/繁體路徑"))
        assertTrue(note.contains("`繁體識別碼()`"))
        assertTrue(note.contains("[这篇文章](https://example.com/繁體路徑)"))
    }
}
