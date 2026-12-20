package me.ash.reader.ui.component.webview

import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.ash.reader.R
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import me.ash.reader.infrastructure.html.EmbeddedAudioHtmlProcessor
import me.ash.reader.infrastructure.html.EmbeddedVideoHtmlProcessor
import me.ash.reader.infrastructure.preference.LocalOpenLink
import me.ash.reader.infrastructure.preference.LocalOpenLinkSpecificBrowser
import me.ash.reader.infrastructure.preference.LocalReadingBoldCharacters
import me.ash.reader.infrastructure.preference.LocalReadingFonts
import me.ash.reader.infrastructure.preference.LocalReadingImageHorizontalPadding
import me.ash.reader.infrastructure.preference.LocalReadingImageRoundedCorners
import me.ash.reader.infrastructure.preference.LocalReadingPageTonalElevation
import me.ash.reader.infrastructure.preference.LocalReadingSubheadBold
import me.ash.reader.infrastructure.preference.LocalReadingSubheadUpperCase
import me.ash.reader.infrastructure.preference.LocalReadingTextAlign
import me.ash.reader.infrastructure.preference.LocalReadingTextBold
import me.ash.reader.infrastructure.preference.LocalReadingTextFontSize
import me.ash.reader.infrastructure.preference.LocalReadingTextHorizontalPadding
import me.ash.reader.infrastructure.preference.LocalReadingTextLetterSpacing
import me.ash.reader.infrastructure.preference.LocalReadingTextLineHeight
import me.ash.reader.infrastructure.preference.LocalDarkTheme
import me.ash.reader.infrastructure.preference.ReadingFontsPreference
import me.ash.reader.ui.ext.ExternalFonts
import me.ash.reader.ui.ext.openURL
import me.ash.reader.ui.ext.surfaceColorAtElevation
import me.ash.reader.ui.theme.palette.alwaysLight

@Composable
fun RYWebView(
    modifier: Modifier = Modifier,
    content: String,
    refererDomain: String? = null,
    onImageClick: ((imgUrl: String, altText: String) -> Unit)? = null,
    onAudioTimestampClick: ((positionMs: Long) -> Unit)? = null,
    onVideoPlayClick: ((videoIndex: Int, positionMs: Long, isLandscapeHint: Boolean?) -> Unit)? = null,
    onWebViewReady: (WebView) -> Unit = {},
    onScrollDelta: ((Float) -> Unit)? = null,
) {
    val context = LocalContext.current
    val maxWidth = LocalConfiguration.current.screenWidthDp.dp.value
    val openLink = LocalOpenLink.current
    val openLinkSpecificBrowser = LocalOpenLinkSpecificBrowser.current
    val latestRefererDomain by rememberUpdatedState(refererDomain)
    val latestOpenLink by rememberUpdatedState(openLink)
    val latestOpenLinkSpecificBrowser by rememberUpdatedState(openLinkSpecificBrowser)
    val latestOnImageClick by rememberUpdatedState(onImageClick)
    val latestOnAudioTimestampClick by rememberUpdatedState(onAudioTimestampClick)
    val latestOnVideoPlayClick by rememberUpdatedState(onVideoPlayClick)
    val latestOnScrollDelta by rememberUpdatedState(onScrollDelta)
    val videoInlineFullscreenLabel = stringResource(R.string.video_inline_fullscreen)
    val videoInlineErrorLabel = stringResource(R.string.video_inline_play_error)
    val videoOpenNativeLabel = stringResource(R.string.video_open_native_player)
    val tonalElevation = LocalReadingPageTonalElevation.current
    val backgroundColor =
        MaterialTheme.colorScheme.surfaceColorAtElevation(tonalElevation.value.dp).toArgb()
    val selectionTextColor = Color.Black.toArgb()
    val selectionBgColor = (MaterialTheme.colorScheme.tertiaryContainer alwaysLight true).toArgb()
    val textColor: Int = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val textBold: Boolean = LocalReadingTextBold.current.value
    val textAlign: String = LocalReadingTextAlign.current.toTextAlignCSS()
    val textMargin: Int = LocalReadingTextHorizontalPadding.current
    val boldTextColor: Int = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkTextColor: Int = MaterialTheme.colorScheme.primary.toArgb()
    val subheadBold: Boolean = LocalReadingSubheadBold.current.value
    val subheadUpperCase: Boolean = LocalReadingSubheadUpperCase.current.value
    val readingFonts = LocalReadingFonts.current
    val fontSize: Int = LocalReadingTextFontSize.current
    val letterSpacing: Float = LocalReadingTextLetterSpacing.current
    val lineHeight: Float = LocalReadingTextLineHeight.current
    val imgMargin: Int = LocalReadingImageHorizontalPadding.current
    val imgBorderRadius: Int = LocalReadingImageRoundedCorners.current
    val codeTextColor: Int = MaterialTheme.colorScheme.tertiary.toArgb()
    val codeBgColor: Int =
        MaterialTheme.colorScheme.surfaceColorAtElevation((tonalElevation.value + 6).dp).toArgb()
    val boldCharacters = LocalReadingBoldCharacters.current
    val useDarkTheme = LocalDarkTheme.current.isDarkTheme()
    var contentHeightDp by remember { mutableIntStateOf(1) }
    var customFullscreenView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    val dismissCustomView: () -> Unit = {
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        customFullscreenView = null
    }

    val webView by
        remember(backgroundColor) {
            mutableStateOf(
                WebViewLayout.get(
                    context = context,
                    readingFontsPreference = readingFonts,
                    webViewClient =
                        WebViewClient(
                            context = context,
                            refererDomainProvider = { latestRefererDomain },
                            onOpenLink = { url ->
                                val videoRequest = EmbeddedVideoHtmlProcessor.parseVideoPlayRequest(url)
                                val seekMs = EmbeddedAudioHtmlProcessor.parseAudioSeekUrlMs(url)
                                val videoClick = latestOnVideoPlayClick
                                val audioClick = latestOnAudioTimestampClick
                                if (videoRequest != null && videoClick != null) {
                                    videoClick(
                                        videoRequest.index,
                                        videoRequest.positionMs,
                                        videoRequest.isLandscapeHint,
                                    )
                                } else if (seekMs != null && audioClick != null) {
                                    audioClick(seekMs)
                                } else {
                                    context.openURL(
                                        url,
                                        latestOpenLink,
                                        latestOpenLinkSpecificBrowser,
                                    )
                                }
                            },
                    ),
                    onImageClick = { imgUrl, altText ->
                        latestOnImageClick?.invoke(imgUrl, altText)
                    },
                    onContentHeightChanged = { height ->
                        contentHeightDp = height.coerceAtLeast(1)
                    },
                    onScrollDelta = if (onScrollDelta != null) {
                        { delta -> latestOnScrollDelta?.invoke(delta) }
                    } else {
                        null
                    },
                    onShowCustomView = { view, callback ->
                        if (customFullscreenView != null) {
                            callback.onCustomViewHidden()
                        } else {
                            customFullscreenView = view
                            customViewCallback = callback
                        }
                    },
                    onHideCustomView = {
                        customViewCallback = null
                        customFullscreenView = null
                    },
                )
            )
        }

    DisposableEffect(webView) {
        onDispose {
            webView.evaluateJavascript(
                "window.__ryDisposeInlineVideos && window.__ryDisposeInlineVideos()",
                null,
            )
            customViewCallback?.onCustomViewHidden()
            customViewCallback = null
            customFullscreenView = null
        }
    }

    val fontPath =
        if (readingFonts is ReadingFontsPreference.External)
            ExternalFonts.FontType.ReadingFont.toPath(context)
        else if (readingFonts is ReadingFontsPreference.GoogleSans) {
            "/android_res/font/google_sans_flex.ttf"
        } else null

    AndroidView(
        modifier = modifier.height(contentHeightDp.dp),
        factory = {
            onWebViewReady(webView)
            webView
        },
        update = {
            onWebViewReady(it)
            it.apply {
                Log.i("RLog", "maxWidth: ${maxWidth}")
                Log.i("RLog", "readingFont: ${context.filesDir.absolutePath}")
                Log.i("RLog", "CustomWebView: ${content}")
                settings.defaultFontSize = fontSize
                loadDataWithBaseURL(
                    null,
                    WebViewHtml.HTML.format(
                        WebViewStyle.get(
                            fontSize = fontSize,
                            fontPath = fontPath,
                            lineHeight = lineHeight,
                            letterSpacing = letterSpacing,
                            textMargin = textMargin,
                            textColor = textColor,
                            textBold = textBold,
                            textAlign = textAlign,
                            boldTextColor = boldTextColor,
                            subheadBold = subheadBold,
                            subheadUpperCase = subheadUpperCase,
                            imgMargin = imgMargin,
                            imgBorderRadius = imgBorderRadius,
                            linkTextColor = linkTextColor,
                            codeTextColor = codeTextColor,
                            codeBgColor = codeBgColor,
                            tableMargin = textMargin,
                            selectionTextColor = selectionTextColor,
                            selectionBgColor = selectionBgColor,
                        ),
                        url,
                        content,
                        WebViewScript.get(
                            boldCharacters = boldCharacters.value,
                            normalizeDarkTextColors = useDarkTheme,
                            videoFullscreenLabel = videoInlineFullscreenLabel,
                            videoInlineErrorLabel = videoInlineErrorLabel,
                            videoOpenNativeLabel = videoOpenNativeLabel,
                        ),
                    ),
                    "text/HTML",
                    "UTF-8",
                    null,
                )
            }
        },
    )

    val fullscreenView = customFullscreenView
    if (fullscreenView != null) {
        Dialog(
            onDismissRequest = dismissCustomView,
            properties =
                DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
        ) {
            val dialogView = LocalView.current
            DisposableEffect(dialogView) {
                val window = (dialogView.parent as? DialogWindowProvider)?.window
                val insetsController =
                    window?.let { WindowCompat.getInsetsController(it, dialogView) }
                insetsController?.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                insetsController?.hide(WindowInsetsCompat.Type.systemBars())
                onDispose {
                    insetsController?.show(WindowInsetsCompat.Type.systemBars())
                    (fullscreenView.parent as? ViewGroup)?.removeView(fullscreenView)
                }
            }
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (fullscreenView.parent as? ViewGroup)?.removeView(fullscreenView)
                            addView(
                                fullscreenView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                    },
                )
            }
        }
    }
}
