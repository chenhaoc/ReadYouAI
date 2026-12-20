package me.ash.reader.infrastructure.html

import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Tag

object EmbeddedVideoHtmlProcessor {

    const val VIDEO_PLAY_URL_PREFIX = "readyou-video-play://"
    const val VIDEO_CARD_ATTR = "data-ry-video-card"
    const val VIDEO_CARD_CLASS = "ry-video-card"
    const val VIDEO_INDEX_ATTR = "data-ry-video-index"
    const val VIDEO_TITLE_ATTR = "data-ry-video-title"
    private const val VIDEO_CARD_VALUE = "1"

    private val preferredMimeOrder =
        listOf(
            "video/mp4",
            "application/vnd.apple.mpegurl",
            "application/x-mpegurl",
            "video/webm",
        )

    data class EmbeddedVideoItem(
        val url: String,
        val posterUrl: String? = null,
        val title: String? = null,
        val mimeType: String? = null,
    )

    data class ProcessedEmbeddedVideoHtml(
        val html: String,
        val videos: List<EmbeddedVideoItem>,
    )

    fun buildVideoPlayUrl(index: Int): String =
        "$VIDEO_PLAY_URL_PREFIX${index.coerceAtLeast(0)}"

    fun parseVideoPlayIndex(url: String?): Int? {
        if (url.isNullOrBlank() || !url.startsWith(VIDEO_PLAY_URL_PREFIX)) return null
        val rawIndex = url.removePrefix(VIDEO_PLAY_URL_PREFIX).trim()
        if (rawIndex.isEmpty() || !rawIndex.all(Char::isDigit)) return null
        return rawIndex.toIntOrNull()?.takeIf { it >= 0 }
    }

    fun isVideoCardLink(element: Element): Boolean =
        element.tagName() == "a" && element.attr(VIDEO_CARD_ATTR) == VIDEO_CARD_VALUE

    fun extractSingleVideo(video: Element): EmbeddedVideoItem? {
        val (url, explicitMime) = resolveVideoSource(video) ?: return null
        val posterUrl = resolvePosterUrl(video)
        val title = resolveVideoTitle(video)
        val mimeType = explicitMime?.takeIf(String::isNotBlank) ?: inferMimeType(url)
        return EmbeddedVideoItem(
            url = url,
            posterUrl = posterUrl,
            title = title,
            mimeType = mimeType,
        )
    }

    fun extractVideos(html: String, baseUrl: String = ""): List<EmbeddedVideoItem> {
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val videos = mutableListOf<EmbeddedVideoItem>()
        val seenUrls = linkedSetOf<String>()
        doc.select("video").forEach { video ->
            val item = extractSingleVideo(video) ?: return@forEach
            if (seenUrls.add(item.url)) {
                videos += item
            }
        }
        return videos
    }

    fun processHtml(html: String, baseUrl: String = ""): ProcessedEmbeddedVideoHtml {
        if (html.isBlank()) return ProcessedEmbeddedVideoHtml(html = html, videos = emptyList())
        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val videos = mutableListOf<EmbeddedVideoItem>()
        val indexByUrl = linkedMapOf<String, Int>()

        doc.select("video").toList().forEach { video ->
            val item = extractSingleVideo(video) ?: return@forEach
            val videoIndex =
                indexByUrl.getOrPut(item.url) {
                    videos += item
                    videos.lastIndex
                }
            val card = buildVideoCardElement(item = item, index = videoIndex)
            video.replaceWith(card)
        }

        return ProcessedEmbeddedVideoHtml(
            html = doc.body().html(),
            videos = videos,
        )
    }

    private fun resolveVideoSource(video: Element): Pair<String, String?>? {
        val direct = video.attr("abs:src").ifBlank { video.attr("src") }.trim()
        if (isPlayableHttpUrl(direct)) {
            return direct to video.attr("type").trim().ifBlank { null }
        }

        val candidates =
            video.select("source").mapNotNull { source ->
                val url = source.attr("abs:src").ifBlank { source.attr("src") }.trim()
                if (!isPlayableHttpUrl(url)) return@mapNotNull null
                val mime = source.attr("type").trim().lowercase().ifBlank { null }
                url to mime
            }
        if (candidates.isEmpty()) return null

        for (preferred in preferredMimeOrder) {
            candidates.firstOrNull { (_, mime) -> mime == preferred }?.let { return it }
        }
        return candidates.first()
    }

    private fun resolvePosterUrl(video: Element): String? {
        val poster = video.attr("abs:poster").ifBlank { video.attr("poster") }.trim()
        return poster.takeIf(::isPlayableHttpUrl)
    }

    private fun resolveVideoTitle(video: Element): String? {
        video.attr("title").trim().takeIf(String::isNotBlank)?.let { return it }
        video.attr("aria-label").trim().takeIf(String::isNotBlank)?.let { return it }
        val parent = video.parent()
        if (parent != null && parent.tagName() == "figure") {
            parent.selectFirst("figcaption")?.text()?.trim()?.takeIf(String::isNotBlank)?.let {
                return it
            }
        }
        return null
    }

    private fun buildVideoCardElement(item: EmbeddedVideoItem, index: Int): Element =
        Element(Tag.valueOf("a"), "").apply {
            addClass(VIDEO_CARD_CLASS)
            attr(VIDEO_CARD_ATTR, VIDEO_CARD_VALUE)
            attr(VIDEO_INDEX_ATTR, index.toString())
            if (!item.title.isNullOrBlank()) {
                attr(VIDEO_TITLE_ATTR, item.title)
            }
            attr("href", buildVideoPlayUrl(index))

            if (!item.posterUrl.isNullOrBlank()) {
                appendChild(
                    Element(Tag.valueOf("img"), "").apply {
                        attr("src", item.posterUrl)
                        attr("alt", item.title ?: "video")
                    }
                )
            } else {
                appendChild(
                    Element(Tag.valueOf("div"), "").apply {
                        addClass("ry-video-card-placeholder")
                    }
                )
            }

            if (!item.title.isNullOrBlank()) {
                appendChild(
                    Element(Tag.valueOf("div"), "").apply {
                        addClass("ry-video-card-title")
                        text(item.title)
                    }
                )
            }
        }

    private fun inferMimeType(url: String): String? {
        val path = runCatching { URI(url).path?.lowercase().orEmpty() }.getOrDefault(url.lowercase())
        val cleanPath = path.substringBefore('?').substringBefore('#')
        return when {
            cleanPath.endsWith(".m3u8") -> "application/x-mpegURL"
            cleanPath.endsWith(".mp4") -> "video/mp4"
            cleanPath.endsWith(".webm") -> "video/webm"
            else -> null
        }
    }

    private fun isPlayableHttpUrl(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
}
