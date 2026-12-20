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

    @Test
    fun processHtml_parsesInfoqProseMirrorEmbedCompSingleQuotedAttrs() {
        val html =
            """
            <div data-sanitized-class="ProseMirror">
              <p>Intro</p>
              <div data-type="embedcomp" data-attrs="{'type':'video','data':{'id':'1045783','name':'9分钟长视频-McLABqaJh9kHfjo9.mp4','poster':'https://media001.geekbang.org/e0eea0ddfa2d71f1afafe7f6f7680102/snapshots/40bbadb84e3c4df486494d6181048267-00005.jpg','url':'https://media001.geekbang.org/e0eea0ddfa2d71f1afafe7f6f7680102/a48ad025ae6b443abc011d695f729994-55e8adb365468cf153e5201661870928-sd.m3u8'}}"></div>
            </div>
            """.trimIndent()

        val videos = EmbeddedVideoHtmlProcessor.extractVideos(html)
        assertEquals(1, videos.size)
        val item = videos.first()
        assertEquals(
            "https://media001.geekbang.org/e0eea0ddfa2d71f1afafe7f6f7680102/a48ad025ae6b443abc011d695f729994-55e8adb365468cf153e5201661870928-sd.m3u8",
            item.url,
        )
        assertEquals(
            "https://media001.geekbang.org/e0eea0ddfa2d71f1afafe7f6f7680102/snapshots/40bbadb84e3c4df486494d6181048267-00005.jpg",
            item.posterUrl,
        )
        assertEquals("9分钟长视频-McLABqaJh9kHfjo9", item.title)
        assertEquals("application/x-mpegURL", item.mimeType)

        val result = EmbeddedVideoHtmlProcessor.processHtml(html)
        val doc = Jsoup.parseBodyFragment(result.html)
        assertEquals(0, doc.select("div[data-type=embedcomp]").size)
        val card = doc.selectFirst("a.ry-video-card[data-ry-video-card=1]")
        assertEquals("readyou-video-play://0", card?.attr("href"))
        assertEquals(
            "https://media001.geekbang.org/e0eea0ddfa2d71f1afafe7f6f7680102/snapshots/40bbadb84e3c4df486494d6181048267-00005.jpg",
            card?.selectFirst("img")?.attr("src"),
        )
        assertEquals("9分钟长视频-McLABqaJh9kHfjo9", card?.selectFirst(".ry-video-card-title")?.text())
    }

    @Test
    fun processHtml_handlesDoubleQuotedEmbedCompIgnoresNonVideoAndSupportsLazyVideoAttrs() {
        val html =
            """
            <div data-type="embedcomp" data-attrs='{"type":"card","data":{"url":"https://example.com/card"}}'></div>
            <div data-type="embedcomp" data-attrs='{"type":"video","data":{"title":"Double Quoted.webm","src":"https://cdn.example.com/dq.webm","cover":"https://cdn.example.com/dq.jpg"}}'></div>
            <video data-src="https://cdn.example.com/lazy.mp4" data-poster="https://cdn.example.com/lazy.jpg" title="Lazy"></video>
            """.trimIndent()

        val result = EmbeddedVideoHtmlProcessor.processHtml(html)
        assertEquals(2, result.videos.size)
        assertEquals("https://cdn.example.com/dq.webm", result.videos[0].url)
        assertEquals("https://cdn.example.com/dq.jpg", result.videos[0].posterUrl)
        assertEquals("Double Quoted", result.videos[0].title)
        assertEquals("video/webm", result.videos[0].mimeType)

        assertEquals("https://cdn.example.com/lazy.mp4", result.videos[1].url)
        assertEquals("https://cdn.example.com/lazy.jpg", result.videos[1].posterUrl)
        assertEquals("Lazy", result.videos[1].title)
        assertEquals("video/mp4", result.videos[1].mimeType)

        val doc = Jsoup.parseBodyFragment(result.html)
        assertEquals(1, doc.select("div[data-type=embedcomp]").size)
        assertEquals(2, doc.select("a.ry-video-card[data-ry-video-card=1]").size)
    }

    @Test
    fun processHtml_reusesPresetIndexByUrl() {
        val html =
            """<div data-type="embedcomp" data-attrs='{"type":"video","data":{"url":"https://cdn.example.com/second.mp4"}}'></div>"""
        val result =
            EmbeddedVideoHtmlProcessor.processHtml(
                html = html,
                presetIndexByUrl = mapOf("https://cdn.example.com/second.mp4" to 3),
            )
        val doc = Jsoup.parseBodyFragment(result.html)
        assertEquals("readyou-video-play://3", doc.selectFirst("a.ry-video-card")?.attr("href"))
    }

    @Test
    fun buildAndParseVideoPlayRequest_supportsOptionalPositionMs() {
        assertEquals("readyou-video-play://2", EmbeddedVideoHtmlProcessor.buildVideoPlayUrl(2))
        assertEquals("readyou-video-play://2?pos=15400", EmbeddedVideoHtmlProcessor.buildVideoPlayUrl(2, 15_400L))

        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 0L),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2"),
        )
        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 15_400L),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2?pos=15400"),
        )
        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 0L),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2?pos=invalid"),
        )
        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 0L),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2?pos=-100"),
        )
        assertEquals("readyou-video-play://2?pos=15400&land=1", EmbeddedVideoHtmlProcessor.buildVideoPlayUrl(2, 15_400L, true))
        assertEquals("readyou-video-play://2?land=0", EmbeddedVideoHtmlProcessor.buildVideoPlayUrl(2, 0L, false))
        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 15_400L, isLandscapeHint = true),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2?pos=15400&land=1"),
        )
        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 0L, isLandscapeHint = false),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2?land=0"),
        )
        assertEquals(
            EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = 2, positionMs = 0L, isLandscapeHint = null),
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://2?land=invalid"),
        )
        assertNull(EmbeddedVideoHtmlProcessor.parseVideoPlayRequest("readyou-video-play://abc?pos=100"))
    }

    @Test
    fun processHtml_emitsInlineVideoDataAttributes() {
        val html =
            """<video src="https://cdn.example.com/clip.m3u8" poster="https://cdn.example.com/clip.jpg" title="Clip"></video>"""
        val result = EmbeddedVideoHtmlProcessor.processHtml(html)
        val card = Jsoup.parseBodyFragment(result.html).selectFirst("a.ry-video-card")
        assertEquals("https://cdn.example.com/clip.m3u8", card?.attr(EmbeddedVideoHtmlProcessor.VIDEO_SRC_ATTR))
        assertEquals("https://cdn.example.com/clip.jpg", card?.attr(EmbeddedVideoHtmlProcessor.VIDEO_POSTER_ATTR))
        assertEquals("application/x-mpegURL", card?.attr(EmbeddedVideoHtmlProcessor.VIDEO_MIME_ATTR))
    }

    @Test
    fun processHtml_normalizesHlsMimeTypesAndStripsParameters() {
        val html =
            """
            <video>
              <source src="https://cdn.example.com/a.m3u8" type="application/vnd.apple.mpegurl">
            </video>
            <video>
              <source src="https://cdn.example.com/b.m3u8" type="application/x-mpegurl; codecs=&quot;avc1&quot;">
            </video>
            """.trimIndent()
        val result = EmbeddedVideoHtmlProcessor.processHtml(html)
        assertEquals(2, result.videos.size)
        assertEquals("application/x-mpegURL", result.videos[0].mimeType)
        assertEquals("application/x-mpegURL", result.videos[1].mimeType)
    }

    @Test
    fun processHtml_presetIndexByUrlAvoidsCollisionForUnmappedExtraVideo() {
        val html =
            """
            <video src="https://cdn.example.com/extra.mp4"></video>
            <video src="https://cdn.example.com/preset.mp4"></video>
            """.trimIndent()
        val result =
            EmbeddedVideoHtmlProcessor.processHtml(
                html = html,
                presetIndexByUrl = mapOf("https://cdn.example.com/preset.mp4" to 0),
            )
        val cards = Jsoup.parseBodyFragment(result.html).select("a.ry-video-card")
        assertEquals("readyou-video-play://1", cards[0].attr("href"))
        assertEquals("readyou-video-play://0", cards[1].attr("href"))
    }

    @Test
    fun extractAndProcess_ignoresNestedVideoInsideSupportedEmbedComp() {
        val html =
            """
            <div data-type="embedcomp" data-attrs='{"type":"video","data":{"url":"https://cdn.example.com/outer.m3u8"}}'>
              <video src="https://cdn.example.com/inner.mp4"></video>
            </div>
            """.trimIndent()
        assertEquals(listOf("https://cdn.example.com/outer.m3u8"), EmbeddedVideoHtmlProcessor.extractVideos(html).map { it.url })
        val processed = EmbeddedVideoHtmlProcessor.processHtml(html)
        assertEquals(1, processed.videos.size)
        assertEquals(1, Jsoup.parseBodyFragment(processed.html).select("a.ry-video-card").size)
    }

    @Test
    fun readability_preservesEmbedCompVideoAsVideoTag() {
        val pageHtml =
            """
            <html><body><article>
              <p>这是一段足够长的正文内容，用来确保 Readability4J 正确选中文章主体节点并保留其中的视频嵌入。</p>
              <div data-type="embedcomp" data-attrs="{'type':'video','data':{'name':'demo.mp4','poster':'https://media001.geekbang.org/p.jpg','url':'https://media001.geekbang.org/v.m3u8'}}"></div>
              <p>正文后续说明文字继续展开，确保文章评分和段落密度处于正常范围。</p>
            </article></body></html>
            """.trimIndent()
        val article = Readability.parseToElement(pageHtml, "https://www.infoq.cn/article/test")
        val extracted = EmbeddedVideoHtmlProcessor.extractVideos(article?.html().orEmpty())
        assertEquals(1, extracted.size)
        assertEquals("https://media001.geekbang.org/v.m3u8", extracted.first().url)
        assertEquals("application/x-mpegURL", extracted.first().mimeType)
    }
}
