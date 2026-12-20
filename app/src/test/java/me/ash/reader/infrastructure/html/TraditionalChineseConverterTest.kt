package me.ash.reader.infrastructure.html

import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TraditionalChineseConverterTest {

    @Test
    fun mainlandPhrasesModeConvertsTaiwanTraditionalSentenceAndTerms() {
        val input = "這款軟體透過網際網路與伺服器連線，資訊會顯示在螢幕上，演算法也能優化記憶體、滑鼠預設值與影片播放。"
        assertTrue(TraditionalChineseConverter.shouldConvert(input))

        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = input,
                mode = TraditionalChineseConversionPreference.MainlandPhrases,
            )

        assertTrue("Expected 软件 in: $converted", converted.contains("软件"))
        assertTrue("Expected 互联网 in: $converted", converted.contains("互联网"))
        assertTrue("Expected 服务器 in: $converted", converted.contains("服务器"))
        assertTrue("Expected 信息 in: $converted", converted.contains("信息"))
        assertTrue("Expected 屏幕 in: $converted", converted.contains("屏幕"))
        assertTrue("Expected 算法 in: $converted", converted.contains("算法"))
        assertTrue("Expected 内存 in: $converted", converted.contains("内存"))
        assertTrue("Expected 鼠标 in: $converted", converted.contains("鼠标"))
        assertTrue("Expected 默认 in: $converted", converted.contains("默认"))
        assertTrue("Expected 视频 in: $converted", converted.contains("视频"))
    }

    @Test
    fun simplifiedCharactersModeConvertsCharactersOnly() {
        val input = "繁體中文訂閱與閱讀"
        assertTrue(TraditionalChineseConverter.shouldConvert(input))

        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = input,
                mode = TraditionalChineseConversionPreference.SimplifiedCharacters,
            )

        assertEquals("繁体中文订阅与阅读", converted)
    }

    @Test
    fun offModeReturnsOriginalTextUntouched() {
        val input = "這款軟體支援繁體中文訂閱"
        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = input,
                mode = TraditionalChineseConversionPreference.Off,
            )
        assertEquals(input, converted)
    }

    @Test
    fun mainlandSimplifiedChineseIsSkipped() {
        val input = "这部影片很精彩，这款软件采用最新算法，并优化了阅读体验和网络同步性能。"
        assertFalse(TraditionalChineseConverter.shouldConvert(input))

        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = input,
                mode = TraditionalChineseConversionPreference.MainlandPhrases,
            )
        assertEquals(input, converted)
    }

    @Test
    fun japaneseWithKanaIsSkipped() {
        val input = "最新の技術情報と開発ニュースを毎日お届けします。"
        assertFalse(TraditionalChineseConverter.shouldConvert(input))

        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = input,
                mode = TraditionalChineseConversionPreference.MainlandPhrases,
            )
        assertEquals(input, converted)
    }

    @Test
    fun englishOnlyTextIsSkipped() {
        val input = "Open source RSS reader built with Kotlin and Jetpack Compose."
        assertFalse(TraditionalChineseConverter.shouldConvert(input))

        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = input,
                mode = TraditionalChineseConversionPreference.MainlandPhrases,
            )
        assertEquals(input, converted)
    }

    @Test
    fun sharedCharacterTitleConvertsWhenContextIsTraditional() {
        val title = "AI 晶片解析"
        val feedName = "科技新報"
        val body = "這款晶片採用最新製程與封裝技術，效能大幅提升。"

        assertTrue(TraditionalChineseConverter.shouldConvert(title, feedName, body))
        val converted =
            TraditionalChineseConverter.convertPlainText(
                text = title,
                mode = TraditionalChineseConversionPreference.MainlandPhrases,
                contextSamples = arrayOf(title, feedName, body),
            )
        assertEquals("AI 芯片解析", converted)
    }

    @Test
    fun convertHtmlConvertsTextNodesAndPreservesUrlsAndCodeBlocks() {
        val html =
            """<p>這是<a href="https://example.com/繁體?k=軟體">繁體連結</a>，請看<code>軟體原始碼</code>與<pre>網路伺服器</pre>。</p><img src="https://example.com/螢幕.png" alt="螢幕">"""

        val converted =
            TraditionalChineseConverter.convertHtml(
                html = html,
                mode = TraditionalChineseConversionPreference.MainlandPhrases,
            )

        assertTrue(converted.contains("""href="https://example.com/繁體?k=軟體""""))
        assertTrue(converted.contains("""src="https://example.com/螢幕.png""""))
        assertTrue(converted.contains("<code>軟體原始碼</code>"))
        assertTrue(converted.contains("<pre>網路伺服器</pre>"))
        assertTrue(converted.contains("这是"))
    }

    @Test
    fun plainTextLessThanSignDoesNotSuppressDetection() {
        val input = "成本 < 1000 元的繁體軟體評測與網路效能分析"
        assertTrue(TraditionalChineseConverter.shouldConvert(input))
    }

    @Test
    fun kanjiHeavyJapaneseStillSkipsConversionAfterInitialPrefix() {
        val kanjiPrefix = "技術開発情報".repeat(55) // 330 kanji
        val kanaBody = "これは日本語のニュース記事です。毎日最新の情報をお届けします。".repeat(8)
        assertFalse(TraditionalChineseConverter.shouldConvert(kanjiPrefix + kanaBody))
    }

    @Test
    fun concurrentWarmUpAndShouldConvertAreThreadSafe() {
        val threads =
            (1..4).map { idx ->
                Thread {
                    if (idx == 1) {
                        TraditionalChineseConverter.warmUp()
                    }
                    repeat(5) {
                        assertTrue(
                            TraditionalChineseConverter.shouldConvert(
                                "這款軟體透過網際網路與伺服器連線，資訊顯示在螢幕上。"
                            )
                        )
                    }
                }
            }
        threads.forEach(Thread::start)
        threads.forEach(Thread::join)
    }
}
