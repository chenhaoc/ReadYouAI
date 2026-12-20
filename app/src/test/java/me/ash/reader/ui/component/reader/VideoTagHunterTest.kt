package me.ash.reader.ui.component.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VideoTagHunterTest {

    @Test
    fun getVideo_recognizesYoutubeEmbedFormats() {
        val standard = getVideo("https://www.youtube.com/embed/cjxnVO9RpaQ?feature=oembed")
        assertNotNull(standard)
        assertEquals("YouTube", standard?.platform)
        assertEquals("https://www.youtube.com/watch?v=cjxnVO9RpaQ", standard?.link)
        assertEquals("https://img.youtube.com/vi/cjxnVO9RpaQ/hqdefault.jpg", standard?.imageUrl)

        val nocookie = getVideo("https://www.youtube-nocookie.com/embed/abc123_XYZ")
        assertEquals("https://www.youtube.com/watch?v=abc123_XYZ", nocookie?.link)
        assertEquals("YouTube", nocookie?.platform)

        val shortUrl = getVideo("https://youtu.be/cjxnVO9RpaQ")
        assertEquals("https://www.youtube.com/watch?v=cjxnVO9RpaQ", shortUrl?.link)
        assertEquals("YouTube", shortUrl?.platform)
    }

    @Test
    fun getVideo_recognizesBilibiliBvidAndAid() {
        val bvid = getVideo("https://player.bilibili.com/player.html?aid=12345&bvid=BV1xx411c7mD&page=1")
        assertNotNull(bvid)
        assertEquals("Bilibili", bvid?.platform)
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD", bvid?.link)
        assertEquals("", bvid?.imageUrl)

        val aid = getVideo("//player.bilibili.com/player.html?aid=170001&cid=279786")
        assertNotNull(aid)
        assertEquals("Bilibili", aid?.platform)
        assertEquals("https://www.bilibili.com/video/av170001", aid?.link)
    }

    @Test
    fun getVideo_recognizesVimeoAndDailymotion() {
        val vimeo = getVideo("https://player.vimeo.com/video/123456789?h=abcdef")
        assertNotNull(vimeo)
        assertEquals("Vimeo", vimeo?.platform)
        assertEquals("https://vimeo.com/123456789", vimeo?.link)

        val dailymotion = getVideo("https://www.dailymotion.com/embed/video/x8abcde")
        assertNotNull(dailymotion)
        assertEquals("Dailymotion", dailymotion?.platform)
        assertEquals("https://www.dailymotion.com/video/x8abcde", dailymotion?.link)
    }

    @Test
    fun getVideo_ignoresNonVideoIframes() {
        assertNull(getVideo("https://example.com/widget/tracker.html"))
        assertNull(getVideo("https://platform.twitter.com/embed/Tweet.html"))
        assertNull(getVideo("https://www.youtube.com/embed/videoseries?list=PL12345"))
        assertNull(getVideo("https://www.youtube.com/embed/live_stream?channel=UC12345"))
        assertNull(getVideo("https://evil.example.com/proxy?next=https://youtu.be/cjxnVO9RpaQ"))
        assertNull(getVideo(""))
        assertNull(getVideo(null))
    }
}
