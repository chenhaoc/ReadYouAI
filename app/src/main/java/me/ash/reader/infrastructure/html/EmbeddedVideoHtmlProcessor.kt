package me.ash.reader.infrastructure.html

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import java.io.StringReader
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
    const val VIDEO_SRC_ATTR = "data-ry-video-src"
    const val VIDEO_POSTER_ATTR = "data-ry-video-poster"
    const val VIDEO_MIME_ATTR = "data-ry-video-mime"
    private const val VIDEO_CARD_VALUE = "1"
    private const val VIDEO_ELEMENT_SELECTOR = "video, [data-attrs]"

    private val preferredMimeOrder =
        listOf(
            "video/mp4",
            "application/vnd.apple.mpegurl",
            "application/x-mpegurl",
            "video/webm",
        )
    private val embedUrlKeys = listOf("url", "src", "videoUrl", "video_url", "m3u8", "mp4")
    private val embedPosterKeys = listOf("poster", "cover", "thumb", "thumbnail", "posterUrl")
    private val embedTitleKeys = listOf("title", "name")
    private val videoFileExtensionRegex =
        Regex("""\.(mp4|m3u8|webm|mov)$""", RegexOption.IGNORE_CASE)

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

    data class VideoPlayRequest(
        val index: Int,
        val positionMs: Long = 0L,
        val isLandscapeHint: Boolean? = null,
    )

    fun buildVideoPlayUrl(
        index: Int,
        positionMs: Long = 0L,
        isLandscapeHint: Boolean? = null,
    ): String {
        val safeIndex = index.coerceAtLeast(0)
        val safePos = positionMs.coerceAtLeast(0L)
        val params = mutableListOf<String>()
        if (safePos > 0L) params += "pos=$safePos"
        if (isLandscapeHint != null) params += "land=${if (isLandscapeHint) 1 else 0}"
        return if (params.isNotEmpty()) {
            "$VIDEO_PLAY_URL_PREFIX$safeIndex?${params.joinToString("&")}"
        } else {
            "$VIDEO_PLAY_URL_PREFIX$safeIndex"
        }
    }

    fun parseVideoPlayRequest(url: String?): VideoPlayRequest? {
        if (url.isNullOrBlank() || !url.startsWith(VIDEO_PLAY_URL_PREFIX)) return null
        val suffix = url.removePrefix(VIDEO_PLAY_URL_PREFIX)
        val rawIndex = suffix.substringBefore('?').substringBefore('#').trim()
        if (rawIndex.isEmpty() || !rawIndex.all(Char::isDigit)) return null
        val index = rawIndex.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val query = suffix.substringAfter('?', "").substringBefore('#')
        val params = query.split('&')
        val posMs =
            params.firstNotNullOfOrNull { param ->
                if (!param.startsWith("pos=")) return@firstNotNullOfOrNull null
                val rawPos = param.removePrefix("pos=").trim()
                if (rawPos.isEmpty() || !rawPos.all(Char::isDigit)) return@firstNotNullOfOrNull null
                rawPos.toLongOrNull()?.takeIf { it >= 0L }
            } ?: 0L
        val isLandscapeHint =
            params.firstNotNullOfOrNull { param ->
                if (!param.startsWith("land=")) return@firstNotNullOfOrNull null
                when (param.removePrefix("land=").trim()) {
                    "1" -> true
                    "0" -> false
                    else -> null
                }
            }
        return VideoPlayRequest(index = index, positionMs = posMs, isLandscapeHint = isLandscapeHint)
    }

    fun parseVideoPlayIndex(url: String?): Int? = parseVideoPlayRequest(url)?.index

    fun isVideoCardLink(element: Element): Boolean =
        element.tagName() == "a" && element.attr(VIDEO_CARD_ATTR) == VIDEO_CARD_VALUE

    fun isSupportedVideoElement(element: Element): Boolean =
        extractVideoFromElement(element) != null

    fun extractVideoFromElement(element: Element): EmbeddedVideoItem? =
        when {
            element.tagName() == "video" -> extractSingleVideo(element)
            element.tagName() != "a" && element.hasAttr("data-attrs") -> extractEmbedCompVideo(element)
            else -> null
        }

    fun extractSingleVideo(video: Element): EmbeddedVideoItem? {
        val (url, explicitMime) = resolveVideoSource(video) ?: return null
        val posterUrl = resolvePosterUrl(video)
        val title = resolveVideoTitle(video)
        val mimeType = normalizeMimeType(explicitMime, url)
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
        doc.select(VIDEO_ELEMENT_SELECTOR).forEach { element ->
            if (isInsideVideoAnchor(element) || hasSupportedVideoAncestor(element)) return@forEach
            val item = extractVideoFromElement(element) ?: return@forEach
            if (seenUrls.add(item.url)) {
                videos += item
            }
        }
        return videos
    }

    fun processHtml(
        html: String,
        baseUrl: String = "",
        presetIndexByUrl: Map<String, Int>? = null,
    ): ProcessedEmbeddedVideoHtml {
        if (html.isBlank()) return ProcessedEmbeddedVideoHtml(html = html, videos = emptyList())
        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val body = doc.body()
        val videos = mutableListOf<EmbeddedVideoItem>()
        val indexByUrl = linkedMapOf<String, Int>()
        presetIndexByUrl?.let(indexByUrl::putAll)
        var nextIndex = (indexByUrl.values.maxOrNull() ?: -1) + 1

        doc.select(VIDEO_ELEMENT_SELECTOR).toList().forEach { element ->
            if (!isAttachedToBody(element, body) ||
                isInsideVideoAnchor(element) ||
                hasSupportedVideoAncestor(element)
            ) {
                return@forEach
            }
            val item = extractVideoFromElement(element) ?: return@forEach
            val videoIndex =
                indexByUrl.getOrPut(item.url) {
                    videos += item
                    nextIndex++
                }
            val card = buildVideoCardElement(item = item, index = videoIndex)
            element.replaceWith(card)
        }

        return ProcessedEmbeddedVideoHtml(
            html = body.html(),
            videos = videos,
        )
    }

    private fun extractEmbedCompVideo(element: Element): EmbeddedVideoItem? {
        val rawAttrs = element.attr("data-attrs").trim()
        if (rawAttrs.isEmpty()) return null
        val root = parseLenientJsonObject(rawAttrs) ?: return null
        val type = root.stringOrNull("type") ?: return null
        if (!type.equals("video", ignoreCase = true)) return null

        val dataObj =
            root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: root
        val baseUri = element.baseUri()
        val rawUrl = embedUrlKeys.firstNotNullOfOrNull { dataObj.stringOrNull(it) } ?: return null
        val resolvedUrl = resolveAbsoluteHttpUrl(rawUrl, baseUri) ?: return null
        val posterUrl =
            embedPosterKeys
                .firstNotNullOfOrNull { dataObj.stringOrNull(it) }
                ?.let { resolveAbsoluteHttpUrl(it, baseUri) }
        val rawTitle = embedTitleKeys.firstNotNullOfOrNull { dataObj.stringOrNull(it) }
        val title = rawTitle?.replace(videoFileExtensionRegex, "")?.trim()?.takeIf(String::isNotBlank)
        return EmbeddedVideoItem(
            url = resolvedUrl,
            posterUrl = posterUrl,
            title = title,
            mimeType = inferMimeType(resolvedUrl),
        )
    }

    private fun parseLenientJsonObject(raw: String): JsonObject? =
        runCatching {
            val reader = JsonReader(StringReader(raw)).apply { isLenient = true }
            val parsed = JsonParser.parseReader(reader)
            parsed.takeIf { it.isJsonObject }?.asJsonObject
        }.getOrNull()

    private fun JsonObject.stringOrNull(key: String): String? {
        val value = get(key) ?: return null
        if (!value.isJsonPrimitive) return null
        return value.asString.trim().takeIf(String::isNotBlank)
    }

    private fun resolveAbsoluteHttpUrl(rawUrl: String, baseUri: String): String? {
        val trimmed = rawUrl.trim()
        if (isPlayableHttpUrl(trimmed)) return trimmed
        if (trimmed.isEmpty() || baseUri.isBlank()) return null
        return runCatching {
            URI(baseUri).resolve(trimmed).toString()
        }.getOrNull()?.takeIf(::isPlayableHttpUrl)
    }

    private fun isInsideVideoAnchor(element: Element): Boolean {
        var current = element.parent()
        while (current != null) {
            if (current.tagName() == "a" &&
                (current.attr(VIDEO_CARD_ATTR) == VIDEO_CARD_VALUE ||
                    current.attr("data-ry-video-cover") == "1")
            ) {
                return true
            }
            current = current.parent()
        }
        return false
    }

    private fun hasSupportedVideoAncestor(element: Element): Boolean {
        var current = element.parent()
        while (current != null) {
            if (isSupportedVideoElement(current)) return true
            current = current.parent()
        }
        return false
    }

    private fun isAttachedToBody(element: Element, body: Element): Boolean {
        var current = element.parent()
        while (current != null) {
            if (current === body) return true
            current = current.parent()
        }
        return false
    }

    private fun resolveVideoSource(video: Element): Pair<String, String?>? {
        val direct = resolveFirstAttributeUrl(video, listOf("abs:src", "src", "abs:data-src", "data-src"))
        if (direct != null) {
            return direct to normalizeMimeType(video.attr("type"), direct)
        }

        val candidates =
            video.select("source").mapNotNull { source ->
                val url =
                    resolveFirstAttributeUrl(
                        source,
                        listOf("abs:src", "src", "abs:data-src", "data-src"),
                    ) ?: return@mapNotNull null
                val mime = normalizeMimeType(source.attr("type"), url)?.lowercase()
                url to mime
            }
        if (candidates.isEmpty()) return null

        for (preferred in preferredMimeOrder) {
            candidates.firstOrNull { (_, mime) -> mime == preferred }?.let { return it }
        }
        return candidates.first()
    }

    private fun resolvePosterUrl(video: Element): String? =
        resolveFirstAttributeUrl(video, listOf("abs:poster", "poster", "abs:data-poster", "data-poster"))

    private fun resolveFirstAttributeUrl(element: Element, attrs: List<String>): String? {
        for (attr in attrs) {
            val candidate = element.attr(attr).trim()
            if (isPlayableHttpUrl(candidate)) return candidate
        }
        return null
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
            attr(VIDEO_SRC_ATTR, item.url)
            if (!item.posterUrl.isNullOrBlank()) {
                attr(VIDEO_POSTER_ATTR, item.posterUrl)
            }
            if (!item.mimeType.isNullOrBlank()) {
                attr(VIDEO_MIME_ATTR, item.mimeType)
            }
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

    private fun normalizeMimeType(rawMime: String?, url: String): String? {
        val base = rawMime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when (base) {
            "application/vnd.apple.mpegurl",
            "application/x-mpegurl" -> "application/x-mpegURL"
            "video/mp4" -> "video/mp4"
            "video/webm" -> "video/webm"
            "" -> inferMimeType(url)
            else -> base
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
