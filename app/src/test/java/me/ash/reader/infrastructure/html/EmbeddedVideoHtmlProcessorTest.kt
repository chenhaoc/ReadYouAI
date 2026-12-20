package me.ash.reader.infrastructure.html

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedVideoHtmlProcessorTest {

    @Test
    fun parseVideoPlayIndex_validAndInvalidUrls() {
        assertEquals(0, EmbeddedVideoHtmlProcessor.parseVideoPlayIndex("readyou-video-play://0"))
        assertEquals(12, EmbeddedVideoHtmlProcessor.parseVideoPlayIndex("readyou-video-play://12"))
        assertNull(EmbeddedVideoHtmlProcessor.parseVideoPlayIndex("readyou-video-play://"))
        assertNull(EmbeddedVideoHtmlProcessor.parseVideoPlayIndex("readyou-video-play://abc"))
        assertNull(EmbeddedVideoHtmlProcessor.parseVideoPlayIndex("readyou-video-play://-1"))
        assertNull(EmbeddedVideoHtmlProcessor.parseVideoPlayIndex("https://example.com/v.mp4"))
        assertNull(EmbeddedVideoHtmlProcessor.parseVideoPlayIndex(null))
    }

    @Test
    fun extractVideos_resolvesRelativeUrlAndMetadata() {
        val html =
            """
            <figure>
              <video src="/media/clip.mp4" poster="/media/poster.jpg"></video>
              <figcaption>Demo clip</figcaption>
            </figure>
            """.trimIndent()

        val videos = EmbeddedVideoHtmlProcessor.extractVideos(html, baseUrl = "https://example.com/post/1")
        assertEquals(1, videos.size)
        val item = videos.first()
        assertEquals("https://example.com/media/clip.mp4", item.url)
        assertEquals("https://example.com/media/poster.jpg", item.posterUrl)
        assertEquals("Demo clip", item.title)
        assertEquals("video/mp4", item.mimeType)
    }

    @Test
    fun extractVideos_prioritizesMp4AndHlsSourceTags() {
        val html =
            """
            <video title="Talk">
              <source src="https://cdn.example.com/talk.webm" type="video/webm" />
              <source src="https://cdn.example.com/talk.m3u8" type="application/vnd.apple.mpegurl" />
              <source src="https://cdn.example.com/talk.mp4" type="video/mp4" />
            </video>
            """.trimIndent()

        val videos = EmbeddedVideoHtmlProcessor.extractVideos(html)
        assertEquals(1, videos.size)
        assertEquals("https://cdn.example.com/talk.mp4", videos.first().url)
        assertEquals("video/mp4", videos.first().mimeType)
        assertEquals("Talk", videos.first().title)
    }

    @Test
    fun extractVideos_infersHlsMimeTypeFromExtension() {
        val html = """<video><source src="https://cdn.example.com/live/index.m3u8?token=1" /></video>"""
        val videos = EmbeddedVideoHtmlProcessor.extractVideos(html)
        assertEquals(1, videos.size)
        assertEquals("application/x-mpegURL", videos.first().mimeType)
    }

    @Test
    fun processHtml_ignoresNonHttpSourcesAndPreservesWechatCover() {
        val html =
            """
            <video src="blob:https://example.com/1234"></video>
            <video src="data:video/mp4;base64,AAAA"></video>
            <a class="ry-video-cover" data-ry-video-cover="1" href="https://mp.weixin.qq.com/s/abc">
              <img src="https://mmbiz.qpic.cn/poster.jpg" />
            </a>
            """.trimIndent()

        val result = EmbeddedVideoHtmlProcessor.processHtml(html)
        assertTrue(result.videos.isEmpty())
        val doc = Jsoup.parseBodyFragment(result.html)
        assertEquals(2, doc.select("video").size)
        assertEquals(1, doc.select("a.ry-video-cover[data-ry-video-cover=1]").size)
    }

    @Test
    fun processHtml_deduplicatesAndReplacesWithVideoCards() {
        val html =
            """
            <video src="https://cdn.example.com/a.mp4" poster="https://cdn.example.com/a.jpg" title="First"></video>
            <video src="https://cdn.example.com/b.webm"></video>
            <video src="https://cdn.example.com/a.mp4" title="First dup"></video>
            """.trimIndent()

        val result = EmbeddedVideoHtmlProcessor.processHtml(html)
        assertEquals(2, result.videos.size)
        val doc = Jsoup.parseBodyFragment(result.html)
        assertEquals(0, doc.select("video").size)
        val cards = doc.select("a.ry-video-card[data-ry-video-card=1]")
        assertEquals(3, cards.size)
        assertEquals("readyou-video-play://0", cards[0].attr("href"))
        assertEquals("readyou-video-play://1", cards[1].attr("href"))
        assertEquals("readyou-video-play://0", cards[2].attr("href"))
        assertEquals("https://cdn.example.com/a.jpg", cards[0].selectFirst("img")?.attr("src"))
        assertEquals("First", cards[0].selectFirst(".ry-video-card-title")?.text())
        assertEquals(1, cards[1].select(".ry-video-card-placeholder").size)
    }
}
