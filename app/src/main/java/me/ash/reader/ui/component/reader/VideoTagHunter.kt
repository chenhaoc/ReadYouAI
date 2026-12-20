/*
 * Feeder: Android RSS reader app
 * https://gitlab.com/spacecowboy/Feeder
 *
 * Copyright (C) 2022  Jonas Kalderstam
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.ash.reader.ui.component.reader

// Example strings
// www.youtube.com/embed/cjxnVO9RpaQ
// www.youtube-nocookie.com/embed/cjxnVO9RpaQ?feature=oembed
// youtu.be/cjxnVO9RpaQ
// player.bilibili.com/player.html?bvid=BV1xx411c7mD
// player.vimeo.com/video/123456789
// www.dailymotion.com/embed/video/x8abcde
internal val YoutubeIdPattern =
    Regex(
        """^(?:https?:)?//(?:(?:www\.|m\.)?youtube(?:-nocookie)?\.com/embed/|youtu\.be/)([A-Za-z0-9_-]{6,})(?:[/?#]|$)""",
        RegexOption.IGNORE_CASE,
    )
private val YoutubeReservedEmbedIds = setOf("videoseries", "live_stream")
internal val BilibiliPlayerPattern =
    Regex("""^(?:https?:)?//player\.bilibili\.com/player\.html(?:[?#]|$)""", RegexOption.IGNORE_CASE)
internal val BilibiliBvidPattern =
    Regex("""(?:^|[?&#])bvid=(BV[0-9A-Za-z]+)""", RegexOption.IGNORE_CASE)
internal val BilibiliAidPattern =
    Regex("""(?:^|[?&#])aid=(\d+)""", RegexOption.IGNORE_CASE)
internal val VimeoIdPattern =
    Regex("""^(?:https?:)?//player\.vimeo\.com/video/(\d+)(?:[/?#]|$)""", RegexOption.IGNORE_CASE)
internal val DailymotionIdPattern =
    Regex(
        """^(?:https?:)?//(?:www\.)?dailymotion\.com/embed/video/([A-Za-z0-9]+)(?:[/?#]|$)""",
        RegexOption.IGNORE_CASE,
    )

fun getVideo(src: String?): Video? {
    val raw = src?.trim()?.takeIf(String::isNotBlank) ?: return null

    YoutubeIdPattern.find(raw)?.let { match ->
        val videoId = match.groupValues[1]
        if (videoId.lowercase() in YoutubeReservedEmbedIds) return null
        return Video(
            src = raw,
            imageUrl = "https://img.youtube.com/vi/$videoId/hqdefault.jpg",
            link = "https://www.youtube.com/watch?v=$videoId",
            platform = "YouTube",
        )
    }

    if (BilibiliPlayerPattern.containsMatchIn(raw)) {
        BilibiliBvidPattern.find(raw)?.let { match ->
            val bvid = match.groupValues[1]
            return Video(
                src = raw,
                imageUrl = "",
                link = "https://www.bilibili.com/video/$bvid",
                platform = "Bilibili",
            )
        }
        BilibiliAidPattern.find(raw)?.let { match ->
            val aid = match.groupValues[1]
            return Video(
                src = raw,
                imageUrl = "",
                link = "https://www.bilibili.com/video/av$aid",
                platform = "Bilibili",
            )
        }
    }

    VimeoIdPattern.find(raw)?.let { match ->
        val videoId = match.groupValues[1]
        return Video(
            src = raw,
            imageUrl = "",
            link = "https://vimeo.com/$videoId",
            platform = "Vimeo",
        )
    }

    DailymotionIdPattern.find(raw)?.let { match ->
        val videoId = match.groupValues[1]
        return Video(
            src = raw,
            imageUrl = "",
            link = "https://www.dailymotion.com/video/$videoId",
            platform = "Dailymotion",
        )
    }

    return null
}

data class Video(
    val src: String,
    val imageUrl: String,
    // External watch URL may differ from embed URL
    val link: String,
    val platform: String? = null,
) {

    val width: Int
        get() = 480

    val height: Int
        get() = 360
}
