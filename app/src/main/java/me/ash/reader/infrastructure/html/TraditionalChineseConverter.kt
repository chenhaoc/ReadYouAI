package me.ash.reader.infrastructure.html

import com.github.houbb.opencc4j.util.ZhConverterUtil
import com.github.houbb.opencc4j.util.ZhTwConverterUtil
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

object TraditionalChineseConverter {

    private const val MAX_DETECTION_CJK_CHARS = 300
    private const val MAX_CACHE_ENTRIES = 512
    private const val MAX_CACHED_TEXT_LENGTH = 512

    private val skipTags = setOf("script", "style", "code", "pre", "kbd", "samp", "svg", "math")

    private data class CacheKey(val modeValue: Int, val text: String)

    private val cacheLock = Any()
    private val plainTextCache =
        object : LinkedHashMap<CacheKey, String>(MAX_CACHE_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, String>?): Boolean =
                size > MAX_CACHE_ENTRIES
        }

    fun warmUp() {
        runCatching {
            ZhConverterUtil.toSimple("繁")
            ZhTwConverterUtil.toSimple("軟體")
        }
    }

    fun shouldConvert(vararg samples: String?): Boolean {
        val cjkBuilder = StringBuilder(MAX_DETECTION_CJK_CHARS)
        var kanaCount = 0

        for (raw in samples) {
            if (raw.isNullOrBlank()) continue
            var inTag = false
            for (c in raw) {
                when {
                    c == '<' -> inTag = true
                    c == '>' -> inTag = false
                    inTag -> Unit
                    isJapaneseKana(c) -> kanaCount++
                    isCjkIdeograph(c) -> {
                        if (cjkBuilder.length < MAX_DETECTION_CJK_CHARS) {
                            cjkBuilder.append(c)
                        }
                    }
                }
                if (cjkBuilder.length >= MAX_DETECTION_CJK_CHARS && kanaCount >= 3) {
                    // Keep scanning only until kana threshold is decided; here we can stop once capped.
                    break
                }
            }
            if (cjkBuilder.length >= MAX_DETECTION_CJK_CHARS) {
                break
            }
        }

        if (cjkBuilder.isEmpty()) return false
        if (kanaCount >= 3 && kanaCount * 3 >= cjkBuilder.length) return false

        val sample = cjkBuilder.toString()
        val toSimple = ZhConverterUtil.toSimple(sample)
        val toTraditional = ZhConverterUtil.toTraditional(sample)

        val tradDiffs = countDiffChars(sample, toSimple)
        val simpDiffs = countDiffChars(sample, toTraditional)

        return if (sample.length >= 20) {
            tradDiffs >= 2 && tradDiffs >= simpDiffs * 2
        } else {
            tradDiffs >= 1 && tradDiffs > simpDiffs
        }
    }

    fun convertPlainText(
        text: String,
        mode: TraditionalChineseConversionPreference,
        vararg contextSamples: String? = arrayOf(text),
    ): String {
        if (mode == TraditionalChineseConversionPreference.Off || text.isBlank()) return text
        if (!shouldConvert(*contextSamples)) return text
        return convertPlainTextForced(text, mode)
    }

    fun convertPlainTextForced(
        text: String,
        mode: TraditionalChineseConversionPreference,
    ): String {
        if (mode == TraditionalChineseConversionPreference.Off || text.isBlank() || !containsCjk(text)) {
            return text
        }
        val useCache = text.length <= MAX_CACHED_TEXT_LENGTH
        val key = if (useCache) CacheKey(mode.value, text) else null
        if (key != null) {
            synchronized(cacheLock) {
                plainTextCache[key]?.let { return it }
            }
        }

        val converted = convertRaw(text, mode)
        if (key != null) {
            synchronized(cacheLock) {
                plainTextCache[key] = converted
            }
        }
        return converted
    }

    fun convertHtml(
        html: String,
        mode: TraditionalChineseConversionPreference,
        vararg contextSamples: String? = arrayOf(html),
    ): String {
        if (mode == TraditionalChineseConversionPreference.Off || html.isBlank()) return html
        if (!shouldConvert(*contextSamples)) return html
        return convertHtmlForced(html, mode)
    }

    fun convertHtmlForced(
        html: String,
        mode: TraditionalChineseConversionPreference,
    ): String {
        if (mode == TraditionalChineseConversionPreference.Off || html.isBlank() || !containsCjk(html)) {
            return html
        }

        val doc = Jsoup.parseBodyFragment(html)
        doc.outputSettings().prettyPrint(false)

        var skipDepth = 0
        NodeTraversor.traverse(
            object : NodeVisitor {
                override fun head(node: Node, depth: Int) {
                    if (node is Element && node.tagName().lowercase() in skipTags) {
                        skipDepth++
                        return
                    }
                    if (skipDepth == 0 && node is TextNode) {
                        val wholeText = node.wholeText
                        if (containsCjk(wholeText)) {
                            val converted = convertRaw(wholeText, mode)
                            if (converted != wholeText) {
                                node.text(converted)
                            }
                        }
                    }
                }

                override fun tail(node: Node, depth: Int) {
                    if (node is Element && node.tagName().lowercase() in skipTags) {
                        skipDepth = (skipDepth - 1).coerceAtLeast(0)
                    }
                }
            },
            doc.body(),
        )

        return doc.body().html()
    }

    private fun convertRaw(
        text: String,
        mode: TraditionalChineseConversionPreference,
    ): String =
        when (mode) {
            TraditionalChineseConversionPreference.Off -> text
            TraditionalChineseConversionPreference.SimplifiedCharacters ->
                ZhConverterUtil.toSimple(text)
            TraditionalChineseConversionPreference.MainlandPhrases ->
                ZhTwConverterUtil.toSimple(text)
        }

    private fun countDiffChars(a: String, b: String): Int {
        val len = minOf(a.length, b.length)
        var diffs = 0
        for (i in 0 until len) {
            if (a[i] != b[i]) {
                diffs++
            }
        }
        return diffs
    }

    private fun containsCjk(text: String): Boolean {
        for (c in text) {
            if (isCjkIdeograph(c)) return true
        }
        return false
    }

    private fun isCjkIdeograph(c: Char): Boolean = c in '\u4E00'..'\u9FFF'

    private fun isJapaneseKana(c: Char): Boolean = c in '\u3040'..'\u30FF'
}
