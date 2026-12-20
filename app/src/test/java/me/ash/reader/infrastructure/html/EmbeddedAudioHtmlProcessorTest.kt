package me.ash.reader.infrastructure.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedAudioHtmlProcessorTest {

    @Test
    fun parseTimestampToMs_handles_mmss_and_hmmss_and_brackets() {
        assertEquals(36_000L, EmbeddedAudioHtmlProcessor.parseTimestampToMs("0:36"))
        assertEquals((53 * 60L + 45) * 1000L, EmbeddedAudioHtmlProcessor.parseTimestampToMs("53:45"))
        assertEquals((1 * 3600L + 2 * 60L + 57) * 1000L, EmbeddedAudioHtmlProcessor.parseTimestampToMs("[1:02:57]"))
        assertEquals((95 * 60L + 10) * 1000L, EmbeddedAudioHtmlProcessor.parseTimestampToMs("（95:10）"))
        assertNull(EmbeddedAudioHtmlProcessor.parseTimestampToMs("53:61"))
        assertNull(EmbeddedAudioHtmlProcessor.parseTimestampToMs("2026-12-19"))
    }

    @Test
    fun parseAudioSeekUrlMs_parses_only_valid_seek_urls() {
        val url = EmbeddedAudioHtmlProcessor.buildAudioSeekUrl(3225_000L)
        assertEquals(3225_000L, EmbeddedAudioHtmlProcessor.parseAudioSeekUrlMs(url))
        assertNull(EmbeddedAudioHtmlProcessor.parseAudioSeekUrlMs("https://example.com/audio.mp3"))
        assertNull(EmbeddedAudioHtmlProcessor.parseAudioSeekUrlMs("readyou-audio-seek://abc"))
        assertNull(EmbeddedAudioHtmlProcessor.parseAudioSeekUrlMs("readyou-audio-seek://-5"))
    }

    @Test
    fun processHtml_extracts_audio_src_and_source_deduplicates_and_removes_download_link() {
        val html = """
            <div>
              <p><audio controls src="https://cdn.example.com/ep1.mp3" title="Episode 1"></audio>
                 <a href="https://cdn.example.com/ep1.mp3" download><img src="save.png" /></a></p>
              <p><audio controls><source src="/audio/ep2.mp3" type="audio/mpeg"></audio></p>
              <p><audio controls src="https://cdn.example.com/ep1.mp3"></audio></p>
              <p>Shownotes body</p>
            </div>
        """.trimIndent()

        val result = EmbeddedAudioHtmlProcessor.processHtml(html, baseUrl = "https://pod.example.com/post/1")

        assertEquals(2, result.tracks.size)
        assertEquals("https://cdn.example.com/ep1.mp3", result.tracks[0].url)
        assertEquals("Episode 1", result.tracks[0].title)
        assertEquals("https://pod.example.com/audio/ep2.mp3", result.tracks[1].url)
        assertFalse(result.html.contains("<audio"))
        assertFalse(result.html.contains("save.png"))
        assertTrue(result.html.contains("Shownotes body"))
    }

    @Test
    fun processHtml_linkifies_plain_timestamps_and_rewrites_existing_timestamp_links() {
        val html = """
            <audio controls src="https://cdn.example.com/ep1.mp3"></audio>
            <ul>
              <li>53:45 为什么头部公司不自己训模型？</li>
              <li><a href="https://example.com?t=3298">54:58</a> 做 LoRA 的心路历程</li>
              <li>1:02:57 片尾曲 &amp; 致谢</li>
              <li>发布于 2026-12-19 10:30</li>
              <li><code>12:34</code></li>
            </ul>
        """.trimIndent()

        val result = EmbeddedAudioHtmlProcessor.processHtml(html)

        assertTrue(result.html.contains("""href="readyou-audio-seek://3225000""""))
        assertTrue(result.html.contains("""href="readyou-audio-seek://3298000""""))
        assertTrue(result.html.contains("""href="readyou-audio-seek://3777000""""))
        assertFalse(result.html.contains("""href="readyou-audio-seek://630000""""))
        assertTrue(result.html.contains("<code>12:34</code>"))
    }

    @Test
    fun processHtml_does_not_linkify_timestamps_when_no_audio_present() {
        val html = "<p>Meeting at 12:34 today.</p>"

        val result = EmbeddedAudioHtmlProcessor.processHtml(html)

        assertTrue(result.tracks.isEmpty())
        assertFalse(result.html.contains(EmbeddedAudioHtmlProcessor.AUDIO_SEEK_URL_PREFIX))
    }
}
