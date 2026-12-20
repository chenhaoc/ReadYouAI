package me.ash.reader.ui.page.home.reading

import android.webkit.WebView
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import java.util.Date
import me.ash.reader.infrastructure.html.EmbeddedAudioHtmlProcessor
import me.ash.reader.infrastructure.html.EmbeddedVideoHtmlProcessor
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.preference.LocalReadingRenderer
import me.ash.reader.infrastructure.preference.LocalReadingSubheadUpperCase
import me.ash.reader.infrastructure.preference.LocalReadingTraditionalChineseConversion
import me.ash.reader.infrastructure.preference.ReadingRendererPreference
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import me.ash.reader.ui.component.reader.LocalTextContentWidth
import me.ash.reader.ui.component.reader.Reader
import me.ash.reader.ui.component.scrollbar.drawVerticalScrollIndicator
import me.ash.reader.ui.component.webview.RYWebView
import me.ash.reader.ui.ext.extractDomain
import me.ash.reader.ui.ext.roundClick

private val ReadingContentBottomSpacerHeight = 180.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Content(
    modifier: Modifier = Modifier,
    content: String,
    rawDescription: String,
    shortDescription: String,
    aiSummary: String?,
    isAiSummaryLoading: Boolean,
    aiSummaryError: String?,
    isAiSummaryExpanded: Boolean,
    translatedContentBlocks: String?,
    contentBlocks: List<ArticleContentBlock>,
    translatedBlockMap: Map<String, String>,
    feedName: String,
    title: String,
    author: String? = null,
    link: String? = null,
    publishedDate: Date,
    scrollState: ScrollState,
    listState: LazyListState,
    isLoading: Boolean,
    contentPadding: PaddingValues = PaddingValues(),
    embeddedAudioTracks: List<EmbeddedAudioHtmlProcessor.EmbeddedAudioTrack> = emptyList(),
    embeddedAudioSection: @Composable (() -> Unit)? = null,
    onAudioTimestampClick: ((Long) -> Unit)? = null,
    embeddedVideos: List<EmbeddedVideoHtmlProcessor.EmbeddedVideoItem> = emptyList(),
    onVideoPlayClick: ((Int, Long, Boolean?) -> Unit)? = null,
    onImageClick: ((imgUrl: String, altText: String) -> Unit)? = null,
    onAiSummaryToggleExpand: () -> Unit = {},
    onAiSummaryVisibilityChanged: (Boolean) -> Unit = {},
    onWebViewReady: (WebView) -> Unit = {},
) {
    val context = LocalContext.current
    val subheadUpperCase = LocalReadingSubheadUpperCase.current
    val renderer = LocalReadingRenderer.current
    val conversionMode = LocalReadingTraditionalChineseConversion.current

    val textContentWidth = LocalTextContentWidth.current
    val maxWidthModifier = Modifier.widthIn(max = textContentWidth)
    val uriHandler = LocalUriHandler.current
    val hasEmbeddedAudio = embeddedAudioTracks.isNotEmpty()
    val hasEmbeddedVideos = embeddedVideos.isNotEmpty()
    val translatedTitle = resolveTranslatedTitle(translatedContentBlocks)
    val shouldConvertTraditional =
        remember(
            conversionMode,
            title,
            content,
            rawDescription,
            shortDescription,
            feedName,
        ) {
            conversionMode != TraditionalChineseConversionPreference.Off &&
                TraditionalChineseConverter.shouldConvert(
                    title,
                    content,
                    rawDescription,
                    shortDescription,
                    feedName,
                )
        }
    val displayTitle =
        remember(title, conversionMode, shouldConvertTraditional) {
            if (shouldConvertTraditional) {
                TraditionalChineseConverter.convertPlainTextForced(title, conversionMode)
            } else {
                title
            }
        }
    val displayAuthor =
        remember(author, conversionMode, shouldConvertTraditional) {
            if (shouldConvertTraditional && !author.isNullOrEmpty()) {
                TraditionalChineseConverter.convertPlainTextForced(author, conversionMode)
            } else {
                author
            }
        }
    val displayContent =
        remember(content, conversionMode, shouldConvertTraditional) {
            if (shouldConvertTraditional) {
                TraditionalChineseConverter.convertHtmlForced(content, conversionMode)
            } else {
                content
            }
        }
    val hasInlineTranslations =
        remember(contentBlocks, translatedBlockMap) {
            hasInlineTranslatedBlocks(
                blocks = contentBlocks,
                translatedBlockMap = translatedBlockMap,
            )
        }
    val processedWebViewContent =
        remember(displayContent, contentBlocks, translatedBlockMap, hasInlineTranslations, hasEmbeddedAudio, hasEmbeddedVideos, link) {
            val rawHtml =
                if (hasInlineTranslations) {
                    buildWebViewBilingualContent(
                        content = displayContent,
                        blocks = contentBlocks,
                        translatedBlockMap = translatedBlockMap,
                    )
                } else {
                    displayContent
                }
            val audioProcessed =
                if (hasEmbeddedAudio) {
                    EmbeddedAudioHtmlProcessor.processHtml(
                        html = rawHtml,
                        baseUrl = link ?: "",
                        forceLinkifyTimestamps = true,
                    ).html
                } else {
                    rawHtml
                }
            if (hasEmbeddedVideos) {
                EmbeddedVideoHtmlProcessor.processHtml(
                    html = audioProcessed,
                    baseUrl = link ?: "",
                ).html
            } else {
                audioProcessed
            }
        }
    val processedNativeContent =
        remember(displayContent, hasEmbeddedAudio, hasEmbeddedVideos, link) {
            val audioProcessed =
                if (hasEmbeddedAudio) {
                    EmbeddedAudioHtmlProcessor.processHtml(
                        html = displayContent,
                        baseUrl = link ?: "",
                        forceLinkifyTimestamps = true,
                    ).html
                } else {
                    displayContent
                }
            if (hasEmbeddedVideos) {
                EmbeddedVideoHtmlProcessor.processHtml(
                    html = audioProcessed,
                    baseUrl = link ?: "",
                ).html
            } else {
                audioProcessed
            }
        }
    val processedNativeBlocks =
        remember(contentBlocks, hasEmbeddedAudio, hasEmbeddedVideos, embeddedVideos, link, conversionMode, shouldConvertTraditional) {
            val videoIndexByUrl =
                if (hasEmbeddedVideos) {
                    embeddedVideos.mapIndexed { index, item -> item.url to index }.toMap()
                } else {
                    emptyMap()
                }
            contentBlocks.map { block ->
                val convertedHtml =
                    if (shouldConvertTraditional) {
                        TraditionalChineseConverter.convertHtmlForced(
                            block.originalHtml,
                            conversionMode,
                        )
                    } else {
                        block.originalHtml
                    }
                val audioProcessed =
                    if (hasEmbeddedAudio) {
                        EmbeddedAudioHtmlProcessor.processHtml(
                            html = convertedHtml,
                            baseUrl = link ?: "",
                            forceLinkifyTimestamps = true,
                        ).html
                    } else {
                        convertedHtml
                    }
                val finalHtml =
                    if (hasEmbeddedVideos) {
                        EmbeddedVideoHtmlProcessor.processHtml(
                            html = audioProcessed,
                            baseUrl = link ?: "",
                            presetIndexByUrl = videoIndexByUrl,
                        ).html
                    } else {
                        audioProcessed
                    }
                block.copy(originalHtml = finalHtml)
            }
        }
    val handleLinkClick: (String) -> Unit = { url ->
        val videoRequest =
            EmbeddedVideoHtmlProcessor.parseVideoPlayRequest(url)
                ?: embeddedVideos
                    .indexOfFirst { it.url == url }
                    .takeIf { it >= 0 }
                    ?.let { EmbeddedVideoHtmlProcessor.VideoPlayRequest(index = it, positionMs = 0L) }
        val seekMs = EmbeddedAudioHtmlProcessor.parseAudioSeekUrlMs(url)
        if (videoRequest != null && onVideoPlayClick != null) {
            onVideoPlayClick(
                videoRequest.index,
                videoRequest.positionMs,
                videoRequest.isLandscapeHint,
            )
        } else if (seekMs != null && onAudioTimestampClick != null) {
            onAudioTimestampClick(seekMs)
        } else {
            uriHandler.openUri(url)
        }
    }

    val headline =
        @Composable {
            Column(modifier = Modifier.then(maxWidthModifier).padding(horizontal = 12.dp)) {
                DisableSelection {
                    Metadata(
                        feedName = feedName,
                        title = displayTitle,
                        rawDescription = rawDescription,
                        shortDescription = shortDescription,
                        translatedTitle = translatedTitle,
                        author = displayAuthor,
                        publishedDate = publishedDate,
                        modifier = Modifier.roundClick { link?.let { uriHandler.openUri(it) } },
                    )
                }
            }
        }

    val summarySection =
        @Composable {
            Column(modifier = Modifier.then(maxWidthModifier).padding(horizontal = 12.dp)) {
                AiSummaryCard(
                    summary = aiSummary.orEmpty(),
                    isLoading = isAiSummaryLoading,
                    error = aiSummaryError,
                    isExpanded = isAiSummaryExpanded,
                    onToggleExpanded = onAiSummaryToggleExpand,
                    onVisibilityChanged = onAiSummaryVisibilityChanged,
                )
            }
        }

    val audioSection =
        @Composable {
            if (hasEmbeddedAudio && embeddedAudioSection != null) {
                Column(modifier = Modifier.then(maxWidthModifier).padding(horizontal = 12.dp)) {
                    embeddedAudioSection()
                }
            }
        }

    if (isLoading) {
        Column { LoadingIndicator(modifier = Modifier.size(56.dp)) }
    } else {

        when (renderer) {
            ReadingRendererPreference.WebView -> {
                Column(
                    modifier =
                        modifier
                            .padding(top = contentPadding.calculateTopPadding())
                            .fillMaxSize()
                            .drawVerticalScrollIndicator(scrollState)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(scrollState),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(modifier = Modifier.then(maxWidthModifier)) {
                            // Top bar height
                            Spacer(modifier = Modifier.height(64.dp))
                            // padding
                            headline()
                            summarySection()
                            audioSection()
                            Spacer(modifier = Modifier.height(16.dp))

                            RYWebView(
                                modifier = Modifier.fillMaxWidth(),
                                content = processedWebViewContent,
                                refererDomain = link.extractDomain(),
                                onImageClick = onImageClick,
                                onAudioTimestampClick = onAudioTimestampClick,
                                onVideoPlayClick = onVideoPlayClick,
                                onWebViewReady = onWebViewReady,
                                onScrollDelta = { delta -> scrollState.dispatchRawDelta(delta) },
                            )
                            Spacer(modifier = Modifier.height(ReadingContentBottomSpacerHeight))
                            Spacer(
                                modifier = Modifier.height(contentPadding.calculateBottomPadding())
                            )
                        }
                    }
                }
            }

            ReadingRendererPreference.NativeComponent -> {
                SelectionContainer {
                    LazyColumn(
                        modifier = modifier.fillMaxSize().drawVerticalScrollIndicator(listState),
                        state = listState,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        item(key = "reading_header") {
                            // Top bar height
                            Spacer(modifier = Modifier.height(64.dp))
                            // padding
                            Spacer(modifier = Modifier.height(contentPadding.calculateTopPadding()))
                            headline()
                        }

                        item(key = AI_SUMMARY_NATIVE_ITEM_KEY) { summarySection() }

                        if (hasEmbeddedAudio && embeddedAudioSection != null) {
                            item(key = "reading_embedded_audio") { audioSection() }
                        }

                        item(key = "reading_ai_summary_spacing") {
                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        if (!hasInlineTranslations) {
                            Reader(
                                context = context,
                                subheadUpperCase = subheadUpperCase.value,
                                link = link ?: "",
                                content = processedNativeContent,
                                onImageClick = onImageClick,
                                onLinkClick = handleLinkClick,
                            )
                        } else {
                            BilingualReader(
                                context = context,
                                subheadUpperCase = subheadUpperCase.value,
                                link = link ?: "",
                                blocks = processedNativeBlocks,
                                translatedBlockMap = translatedBlockMap,
                                onImageClick = onImageClick,
                                onLinkClick = handleLinkClick,
                            )
                        }

                        item(key = "reading_footer") {
                            Spacer(modifier = Modifier.height(ReadingContentBottomSpacerHeight))
                            Spacer(
                                modifier = Modifier.height(contentPadding.calculateBottomPadding())
                            )
                        }
                    }
                }
            }
        }
    }
}
