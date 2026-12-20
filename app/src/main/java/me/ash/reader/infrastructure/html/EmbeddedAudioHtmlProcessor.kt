package me.ash.reader.infrastructure.html

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.TextNode

object EmbeddedAudioHtmlProcessor {

    const val AUDIO_SEEK_URL_PREFIX = "readyou-audio-seek://"
    const val AUDIO_TIMESTAMP_CLASS = "ry-audio-timestamp"

    private val hoursMinutesSecondsRegex = Regex("""^(\d{1,2}):([0-5]\d):([0-5]\d)$""")
    private val minutesSecondsRegex = Regex("""^(\d{1,3}):([0-5]\d)$""")
    private val inlineTimestampRegex = Regex("""(?<![\d:/-])((?:\d{1,2}:)?\d{1,3}:[0-5]\d)(?![\d:/-])""")
    private val precedingDateRegex = Regex("""\d{4}-\d{1,2}-\d{1,2}\s+$""")
    private val wrapperTags = setOf("p", "div", "figure", "span")
    private val skipTimestampParentTags = setOf("a", "code", "pre", "script", "style", "textarea")
    private val skipLinkRewriteParentTags = setOf("code", "pre", "script", "style")

    data class EmbeddedAudioTrack(
        val url: String,
        val title: String? = null,
    )

    data class ProcessedEmbeddedAudioHtml(
        val html: String,
        val tracks: List<EmbeddedAudioTrack>,
    )

    fun buildAudioSeekUrl(positionMs: Long): String =
        "$AUDIO_SEEK_URL_PREFIX${positionMs.coerceAtLeast(0L)}"

    fun parseAudioSeekUrlMs(url: String?): Long? {
        if (url.isNullOrBlank() || !url.startsWith(AUDIO_SEEK_URL_PREFIX)) return null
        val rawMs = url.removePrefix(AUDIO_SEEK_URL_PREFIX).trim()
        if (rawMs.isEmpty() || !rawMs.all(Char::isDigit)) return null
        return rawMs.toLongOrNull()?.takeIf { it >= 0L }
    }

    fun parseTimestampToMs(raw: String): Long? {
        val cleaned = raw.trim().trim('[', ']', '(', ')', '（', '）').trim()
        hoursMinutesSecondsRegex.matchEntire(cleaned)?.let { match ->
            val hours = match.groupValues[1].toLongOrNull() ?: return null
            val minutes = match.groupValues[2].toLongOrNull() ?: return null
            val seconds = match.groupValues[3].toLongOrNull() ?: return null
            return (hours * 3600L + minutes * 60L + seconds) * 1000L
        }
        minutesSecondsRegex.matchEntire(cleaned)?.let { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: return null
            val seconds = match.groupValues[2].toLongOrNull() ?: return null
            return (minutes * 60L + seconds) * 1000L
        }
        return null
    }

    fun extractTracks(html: String, baseUrl: String = ""): List<EmbeddedAudioTrack> {
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val seenUrls = linkedSetOf<String>()
        val tracks = mutableListOf<EmbeddedAudioTrack>()
        doc.select("audio").forEach { audio ->
            val url = resolveAudioUrl(audio) ?: return@forEach
            if (seenUrls.add(url)) {
                tracks += EmbeddedAudioTrack(
                    url = url,
                    title = resolveAudioTitle(audio),
                )
            }
        }
        return tracks
    }

    fun processHtml(
        html: String,
        baseUrl: String = "",
        forceLinkifyTimestamps: Boolean = false,
    ): ProcessedEmbeddedAudioHtml {
        if (html.isBlank()) return ProcessedEmbeddedAudioHtml(html = html, tracks = emptyList())

        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val seenUrls = linkedSetOf<String>()
        val tracks = mutableListOf<EmbeddedAudioTrack>()
        val extractedUrls = mutableSetOf<String>()

        doc.select("audio").toList().forEach { audio ->
            val url = resolveAudioUrl(audio)
            if (url != null) {
                extractedUrls += url
                if (seenUrls.add(url)) {
                    tracks += EmbeddedAudioTrack(
                        url = url,
                        title = resolveAudioTitle(audio),
                    )
                }
                removeAdjacentDownloadLinks(audio, url)
            }
            val parent = audio.parent()
            audio.remove()
            removeEmptyWrapper(parent)
        }

        if (tracks.isNotEmpty() || forceLinkifyTimestamps) {
            rewriteExistingTimestampLinks(doc.body())
            linkifyTextNodeTimestamps(doc.body())
        }

        return ProcessedEmbeddedAudioHtml(
            html = doc.body().html(),
            tracks = tracks,
        )
    }

    private fun resolveAudioUrl(audio: Element): String? {
        val direct = audio.attr("abs:src").ifBlank { audio.attr("src") }.trim()
        if (direct.isNotBlank()) return direct
        audio.select("source").forEach { source ->
            val candidate = source.attr("abs:src").ifBlank { source.attr("src") }.trim()
            if (candidate.isNotBlank()) return candidate
        }
        return null
    }

    private fun resolveAudioTitle(audio: Element): String? =
        audio.attr("title").trim().ifBlank { audio.attr("aria-label").trim() }.ifBlank { null }

    private fun removeAdjacentDownloadLinks(audio: Element, audioUrl: String) {
        val candidates = mutableListOf<Element>()
        audio.previousElementSibling()?.let(candidates::add)
        audio.nextElementSibling()?.let(candidates::add)
        val parent = audio.parent()
        if (parent != null && parent.tagName() in wrapperTags) {
            parent.previousElementSibling()?.takeIf { it.tagName() == "a" }?.let(candidates::add)
            parent.nextElementSibling()?.takeIf { it.tagName() == "a" }?.let(candidates::add)
            parent.select("> a").forEach(candidates::add)
        }

        candidates.distinct().forEach { candidate ->
            if (candidate.tagName() != "a") return@forEach
            val href = candidate.attr("abs:href").ifBlank { candidate.attr("href") }.trim()
            if (href != audioUrl) return@forEach
            val isDownloadLink =
                candidate.hasAttr("download") ||
                    candidate.selectFirst("img, svg") != null ||
                    candidate.text().trim().length <= 16
            if (isDownloadLink) {
                val linkParent = candidate.parent()
                candidate.remove()
                removeEmptyWrapper(linkParent)
            }
        }
    }

    private fun removeEmptyWrapper(element: Element?) {
        var current = element
        while (current != null && current.tagName() in wrapperTags) {
            if (current.children().isNotEmpty() || current.text().isNotBlank()) break
            val nextParent = current.parent()
            current.remove()
            current = nextParent
        }
    }

    private fun rewriteExistingTimestampLinks(root: Element) {
        root.select("a[href]").forEach { link ->
            if (hasAncestorTag(link, skipLinkRewriteParentTags)) return@forEach
            val ms = parseTimestampToMs(link.text()) ?: return@forEach
            link.attr("href", buildAudioSeekUrl(ms))
            link.addClass(AUDIO_TIMESTAMP_CLASS)
        }
    }

    private fun linkifyTextNodeTimestamps(root: Element) {
        val textNodes = collectTextNodes(root)
        textNodes.forEach { textNode ->
            val parent = textNode.parent() as? Element ?: return@forEach
            if (hasAncestorTag(parent, skipTimestampParentTags)) return@forEach

            val rawText = textNode.getWholeText()
            val matches = inlineTimestampRegex.findAll(rawText).toList()
            if (matches.isEmpty()) return@forEach

            val builder = StringBuilder()
            var cursor = 0
            var replaced = false

            matches.forEach { match ->
                val prefix = rawText.substring(0, match.range.first)
                if (precedingDateRegex.containsMatchIn(prefix)) return@forEach
                val ms = parseTimestampToMs(match.value) ?: return@forEach

                if (match.range.first > cursor) {
                    builder.append(Entities.escape(rawText.substring(cursor, match.range.first)))
                }
                val escapedLabel = Entities.escape(match.value)
                builder.append("<a href=\"")
                builder.append(buildAudioSeekUrl(ms))
                builder.append("\" class=\"")
                builder.append(AUDIO_TIMESTAMP_CLASS)
                builder.append("\">")
                builder.append(escapedLabel)
                builder.append("</a>")
                cursor = match.range.last + 1
                replaced = true
            }

            if (!replaced) return@forEach
            if (cursor < rawText.length) {
                builder.append(Entities.escape(rawText.substring(cursor)))
            }
            textNode.after(builder.toString())
            textNode.remove()
        }
    }

    private fun collectTextNodes(element: Element): List<TextNode> {
        val result = mutableListOf<TextNode>()
        fun walk(node: Element) {
            node.childNodes().forEach { child ->
                when (child) {
                    is TextNode -> if (!child.isBlank) result += child
                    is Element -> walk(child)
                }
            }
        }
        walk(element)
        return result
    }

    private fun hasAncestorTag(element: Element, tags: Set<String>): Boolean {
        var current: Element? = element
        while (current != null) {
            if (current.tagName() in tags) return true
            current = current.parent()
        }
        return false
    }
}
