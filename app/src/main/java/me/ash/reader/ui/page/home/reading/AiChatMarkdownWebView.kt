package me.ash.reader.ui.page.home.reading

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.viewinterop.AndroidView
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import me.ash.reader.R
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.infrastructure.preference.LocalDarkTheme
import me.ash.reader.infrastructure.preference.LocalReadingFonts
import me.ash.reader.infrastructure.preference.LocalReadingTextFontSize
import me.ash.reader.infrastructure.preference.LocalReadingTextLetterSpacing
import me.ash.reader.infrastructure.preference.LocalReadingTextLineHeight
import me.ash.reader.infrastructure.preference.ReadingFontsPreference
import me.ash.reader.ui.component.webview.JavaScriptInterface
import me.ash.reader.ui.component.webview.WebViewClient
import me.ash.reader.ui.component.webview.WebViewHtml
import me.ash.reader.ui.component.webview.WebViewLayout
import me.ash.reader.ui.component.webview.WebViewStyle
import me.ash.reader.ui.ext.ExternalFonts
import me.ash.reader.ui.ext.showToast
import me.ash.reader.ui.theme.palette.alwaysLight
import org.json.JSONObject

private const val AI_CHAT_JS_BRIDGE_NAME = "ReadYouAiChatBridge"

private class AiChatWebViewController {
    var isDisposed: Boolean = false
    var isShellLoaded: Boolean = false
    var loadedStyle: String = ""
    var lastMessagesHtml: String = ""
    var lastMessageCount: Int = 0
    var lastSessionKey: Any? = null
    var lastStreamVisible: Boolean = false
    var lastStreamStatus: String = ""
    var lastStreamHtml: String = ""
    var pendingMessagesHtml: String = ""
    var pendingForceScroll: Boolean = false
    var pendingStreamVisible: Boolean = false
    var pendingStreamStatus: String = ""
    var pendingStreamHtml: String = ""

    fun pushMessages(
        webView: WebView,
        messagesHtml: String,
        forceScroll: Boolean,
    ) {
        if (isDisposed) return
        pendingMessagesHtml = messagesHtml
        pendingForceScroll = forceScroll
        if (!isShellLoaded) return
        val script =
            "window.__rySetMessages && window.__rySetMessages(${JSONObject.quote(messagesHtml)}, $forceScroll);"
        webView.evaluateJavascript(script, null)
    }

    fun pushStreaming(
        webView: WebView,
        visible: Boolean,
        statusText: String,
        markdownHtml: String,
    ) {
        if (isDisposed) return
        pendingStreamVisible = visible
        pendingStreamStatus = statusText
        pendingStreamHtml = markdownHtml
        if (!isShellLoaded) return
        val script =
            "window.__rySetStreaming && window.__rySetStreaming($visible, ${JSONObject.quote(statusText)}, ${JSONObject.quote(markdownHtml)});"
        webView.evaluateJavascript(script, null)
    }

    fun flushPending(webView: WebView) {
        if (isDisposed || !isShellLoaded) return
        pushMessages(webView, pendingMessagesHtml, pendingForceScroll)
        pushStreaming(webView, pendingStreamVisible, pendingStreamStatus, pendingStreamHtml)
    }

    fun notifyViewportResize(webView: WebView) {
        if (isDisposed || !isShellLoaded) return
        webView.evaluateJavascript("window.__ryOnViewportResize && window.__ryOnViewportResize();", null)
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
internal fun AiChatConversationContent(
    messages: List<AiChatMessage>,
    isSending: Boolean,
    streamingStatusText: String = "",
    streamingPartialText: String = "",
    useReadingFontSize: Boolean = false,
    sessionKey: Any? = null,
    copyTextTransform: ((String) -> String)? = null,
    onCustomLinkClick: ((String) -> Boolean)? = null,
    modifier: Modifier = Modifier,
) {
    if (messages.isEmpty() && !isSending) return

    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val readingFonts = LocalReadingFonts.current
    val readingFontSize = LocalReadingTextFontSize.current
    val letterSpacing = LocalReadingTextLetterSpacing.current
    val readingLineHeight = LocalReadingTextLineHeight.current
    val copyLabel = stringResource(R.string.ai_chat_copy)
    val copiedLabel = stringResource(R.string.ai_chat_copied)
    val chatBodyStyle = MaterialTheme.typography.bodyMedium
    val fontSize =
        if (useReadingFontSize) {
            readingFontSize.coerceIn(15, 22)
        } else if (chatBodyStyle.fontSize.type == TextUnitType.Sp) {
            chatBodyStyle.fontSize.value.roundToInt()
        } else {
            readingFontSize
        }
    val lineHeight =
        if (useReadingFontSize) {
            readingLineHeight.coerceAtLeast(1.1f)
        } else if (
            chatBodyStyle.fontSize.type == TextUnitType.Sp &&
            chatBodyStyle.lineHeight.type == TextUnitType.Sp &&
            chatBodyStyle.fontSize.value > 0f
        ) {
            (chatBodyStyle.lineHeight.value / chatBodyStyle.fontSize.value / 1.5f).coerceAtLeast(0.8f)
        } else {
            readingLineHeight
        }
    val useDarkTheme = LocalDarkTheme.current.isDarkTheme()
    val assistantTextColor = MaterialTheme.colorScheme.onSurface
    val userTextColor = MaterialTheme.colorScheme.onPrimaryContainer
    val selectionTextColor = Color.Black.toArgb()
    val selectionBgColor = (MaterialTheme.colorScheme.tertiaryContainer alwaysLight true).toArgb()
    val linkTextColor = MaterialTheme.colorScheme.primary.toArgb()
    val highlightColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f).toArgb()
    val codeTextColor = MaterialTheme.colorScheme.tertiary.toArgb()
    val codeBackgroundColor = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb()
    val tableBorderColor = MaterialTheme.colorScheme.outlineVariant.toArgb()
    val tableHeaderBackgroundColor = MaterialTheme.colorScheme.surfaceContainerHighest.toArgb()
    val tableAltRowBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    val assistantBubbleColor = MaterialTheme.colorScheme.surfaceContainerHigh.toArgb()
    val userBubbleColor = MaterialTheme.colorScheme.primaryContainer.toArgb()
    val mutedTextColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()

    val fontPath =
        if (readingFonts is ReadingFontsPreference.External) {
            ExternalFonts.FontType.ReadingFont.toPath(context)
        } else if (readingFonts is ReadingFontsPreference.GoogleSans) {
            "/android_res/font/google_sans_flex.ttf"
        } else {
            null
        }

    val messagesHtml =
        remember(messages, copyLabel, copiedLabel) {
            buildAiChatMessagesFragmentHtml(
                messages = messages,
                copyLabel = copyLabel,
                copiedLabel = copiedLabel,
            )
        }
    val streamMarkdownHtml =
        remember(isSending, streamingPartialText) {
            if (!isSending || streamingPartialText.isBlank()) {
                ""
            } else {
                buildAiChatMarkdownHtml(streamingPartialText)
            }
        }
    val style =
        remember(
            fontSize,
            fontPath,
            lineHeight,
            letterSpacing,
            assistantTextColor,
            assistantBubbleColor,
            userTextColor,
            userBubbleColor,
            mutedTextColor,
            linkTextColor,
            selectionTextColor,
            selectionBgColor,
            codeTextColor,
            codeBackgroundColor,
            highlightColor,
            tableBorderColor,
            tableHeaderBackgroundColor,
            tableAltRowBackgroundColor,
            useDarkTheme,
        ) {
            buildAiChatWebViewStyle(
                fontSize = fontSize,
                fontPath = fontPath,
                lineHeight = lineHeight,
                letterSpacing = letterSpacing,
                textColor = assistantTextColor.toArgb(),
                boldTextColor = assistantTextColor.toArgb(),
                linkTextColor = linkTextColor,
                selectionTextColor = selectionTextColor,
                selectionBgColor = selectionBgColor,
                codeTextColor = codeTextColor,
                codeBgColor = codeBackgroundColor,
                highlightColor = highlightColor,
                tableBorderColor = tableBorderColor,
                tableHeaderBackgroundColor = tableHeaderBackgroundColor,
                tableAltRowBackgroundColor = tableAltRowBackgroundColor,
                useDarkTheme = useDarkTheme,
                extraCss =
                    buildAiChatConversationCss(
                        assistantTextColor = assistantTextColor.toArgb(),
                        assistantBubbleColor = assistantBubbleColor,
                        userTextColor = userTextColor.toArgb(),
                        userBubbleColor = userBubbleColor,
                        mutedTextColor = mutedTextColor,
                    ),
            )
        }

    val latestMessagesRef = remember { AtomicReference(messages) }
    val latestCopiedLabelRef = remember { AtomicReference(copiedLabel) }
    val latestCustomLinkClickRef = remember { AtomicReference(onCustomLinkClick) }
    val latestCopyTransformRef = remember { AtomicReference(copyTextTransform) }
    latestMessagesRef.set(messages)
    latestCopiedLabelRef.set(copiedLabel)
    latestCustomLinkClickRef.set(onCustomLinkClick)
    latestCopyTransformRef.set(copyTextTransform)

    val controller = remember(readingFonts, uriHandler) { AiChatWebViewController() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val nestedScrollInterop = rememberNestedScrollInteropConnection()
    val layoutChangeListener =
        remember(controller) {
            View.OnLayoutChangeListener { view, _, top, _, bottom, _, oldTop, _, oldBottom ->
                val newHeight = bottom - top
                val oldHeight = oldBottom - oldTop
                if (newHeight > 0 && oldHeight > 0 && newHeight != oldHeight && view is WebView) {
                    view.post { controller.notifyViewportResize(view) }
                }
            }
        }
    val webView =
        remember(readingFonts, uriHandler) {
            lateinit var created: WebView
            created =
                WebViewLayout.get(
                    context = context,
                    readingFontsPreference = readingFonts,
                    webViewClient =
                        WebViewClient(
                            context = context,
                            refererDomainProvider = { null },
                            onOpenLink = { url ->
                                if (latestCustomLinkClickRef.get()?.invoke(url) != true) {
                                    if (isAllowedExternalAiChatUrl(url)) {
                                        runCatching { uriHandler.openUri(url) }
                                    }
                                }
                            },
                            onPageLoaded = {
                                if (!controller.isDisposed) {
                                    controller.isShellLoaded = true
                                    controller.flushPending(created)
                                }
                            },
                        ),
                ).apply {
                    isVerticalScrollBarEnabled = false
                    overScrollMode = WebView.OVER_SCROLL_NEVER
                    addOnLayoutChangeListener(layoutChangeListener)
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun copyMessage(index: Int) {
                                mainHandler.post {
                                    if (controller.isDisposed) return@post
                                    val rawText = latestMessagesRef.get().getOrNull(index)?.content ?: return@post
                                    val text = latestCopyTransformRef.get()?.invoke(rawText) ?: rawText
                                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("AI Chat", text))
                                    context.showToast(latestCopiedLabelRef.get())
                                }
                            }
                        },
                        AI_CHAT_JS_BRIDGE_NAME,
                    )
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN,
                            MotionEvent.ACTION_MOVE -> {
                                view.parent?.requestDisallowInterceptTouchEvent(true)
                            }

                            MotionEvent.ACTION_UP,
                            MotionEvent.ACTION_CANCEL -> {
                                view.parent?.requestDisallowInterceptTouchEvent(false)
                            }
                        }
                        false
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        settings.isAlgorithmicDarkeningAllowed = false
                    }
                }
            created
        }

    DisposableEffect(webView, controller, layoutChangeListener) {
        onDispose {
            controller.isDisposed = true
            mainHandler.removeCallbacksAndMessages(null)
            runCatching {
                webView.removeOnLayoutChangeListener(layoutChangeListener)
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.removeJavascriptInterface(AI_CHAT_JS_BRIDGE_NAME)
                webView.removeJavascriptInterface(JavaScriptInterface.NAME)
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.removeAllViews()
                webView.destroy()
            }
        }
    }

    key(webView) {
        AndroidView(
            modifier = modifier.fillMaxSize().nestedScroll(nestedScrollInterop),
            factory = { webView },
            update = { view ->
                if (controller.isDisposed) return@AndroidView
                val sessionChanged = sessionKey != null && controller.lastSessionKey != sessionKey
                val forceScrollOnCountChange =
                    sessionChanged || messages.size > controller.lastMessageCount
                if (sessionKey != null) {
                    controller.lastSessionKey = sessionKey
                }
                if (controller.loadedStyle != style) {
                    controller.loadedStyle = style
                    controller.isShellLoaded = false
                    controller.lastMessagesHtml = messagesHtml
                    controller.lastMessageCount = messages.size
                    controller.lastStreamVisible = isSending
                    controller.lastStreamStatus = streamingStatusText
                    controller.lastStreamHtml = streamMarkdownHtml
                    controller.pendingMessagesHtml = messagesHtml
                    controller.pendingForceScroll = true
                    controller.pendingStreamVisible = isSending
                    controller.pendingStreamStatus = streamingStatusText
                    controller.pendingStreamHtml = streamMarkdownHtml
                    val shellHtml =
                        WebViewHtml.HTML.format(
                            style,
                            "",
                            buildAiChatWebViewShellBodyHtml(messagesHtml),
                            AI_CHAT_WEBVIEW_SCRIPT,
                        )
                    view.settings.defaultFontSize = fontSize
                    view.loadDataWithBaseURL(
                        null,
                        shellHtml,
                        "text/HTML",
                        "UTF-8",
                        null,
                    )
                } else {
                    if (controller.lastMessagesHtml != messagesHtml || sessionChanged) {
                        controller.lastMessagesHtml = messagesHtml
                        controller.lastMessageCount = messages.size
                        controller.pushMessages(view, messagesHtml, forceScrollOnCountChange)
                    }
                    if (
                        controller.lastStreamVisible != isSending ||
                            controller.lastStreamStatus != streamingStatusText ||
                            controller.lastStreamHtml != streamMarkdownHtml
                    ) {
                        controller.lastStreamVisible = isSending
                        controller.lastStreamStatus = streamingStatusText
                        controller.lastStreamHtml = streamMarkdownHtml
                        controller.pushStreaming(view, isSending, streamingStatusText, streamMarkdownHtml)
                    }
                }
            },
        )
    }
}

private fun buildAiChatWebViewStyle(
    fontSize: Int,
    fontPath: String?,
    lineHeight: Float,
    letterSpacing: Float,
    textColor: Int,
    boldTextColor: Int,
    linkTextColor: Int,
    selectionTextColor: Int,
    selectionBgColor: Int,
    codeTextColor: Int,
    codeBgColor: Int,
    highlightColor: Int,
    tableBorderColor: Int,
    tableHeaderBackgroundColor: Int,
    tableAltRowBackgroundColor: Int,
    useDarkTheme: Boolean,
    extraCss: String = "",
): String =
    buildString {
        append(
            WebViewStyle.get(
                fontSize = fontSize,
                fontPath = fontPath,
                lineHeight = lineHeight,
                letterSpacing = letterSpacing,
                textMargin = 0,
                textColor = textColor,
                textBold = false,
                textAlign = "start",
                boldTextColor = boldTextColor,
                subheadBold = true,
                subheadUpperCase = false,
                imgMargin = 0,
                imgBorderRadius = 12,
                linkTextColor = linkTextColor,
                codeTextColor = codeTextColor,
                codeBgColor = codeBgColor,
                tableMargin = 0,
                selectionTextColor = selectionTextColor,
                selectionBgColor = selectionBgColor,
            )
        )
        append(
            """

.ry-ai-chat-markdown > :first-child {
    margin-top: 0 !important;
}

.ry-ai-chat-markdown > :last-child {
    margin-bottom: 0 !important;
}

html,
body,
main,
article,
.ry-ai-chat-markdown {
    background: transparent !important;
    color: ${textColor.toCssColor()} !important;
}

body {
    color-scheme: ${if (useDarkTheme) "dark" else "light"};
}

.ry-ai-chat-markdown p,
.ry-ai-chat-markdown h1,
.ry-ai-chat-markdown h2,
.ry-ai-chat-markdown h3,
.ry-ai-chat-markdown h4,
.ry-ai-chat-markdown h5,
.ry-ai-chat-markdown h6,
.ry-ai-chat-markdown blockquote,
.ry-ai-chat-markdown pre,
.ry-ai-chat-markdown hr,
.ry-ai-chat-markdown table {
    margin-left: 0 !important;
    margin-right: 0 !important;
}

.ry-ai-chat-markdown p {
    margin-top: 0.45em !important;
    margin-bottom: 0.45em !important;
}

.ry-ai-chat-markdown h1,
.ry-ai-chat-markdown h2,
.ry-ai-chat-markdown h3,
.ry-ai-chat-markdown h4,
.ry-ai-chat-markdown h5,
.ry-ai-chat-markdown h6 {
    margin-top: 0.85em !important;
    margin-bottom: 0.35em !important;
    line-height: 1.35 !important;
    font-weight: 600 !important;
}

.ry-ai-chat-markdown h1 {
    font-size: 1.22em !important;
}

.ry-ai-chat-markdown h2 {
    font-size: 1.14em !important;
}

.ry-ai-chat-markdown h3 {
    font-size: 1.06em !important;
}

.ry-ai-chat-markdown h4,
.ry-ai-chat-markdown h5,
.ry-ai-chat-markdown h6 {
    font-size: 1.0em !important;
}

.ry-ai-chat-markdown ul,
.ry-ai-chat-markdown ol {
    margin-top: 0.45em !important;
    margin-bottom: 0.45em !important;
    padding-left: 1.3em !important;
}

.ry-ai-chat-markdown li {
    margin-left: 0 !important;
}

.ry-ai-chat-markdown li + li {
    margin-top: 0.32em !important;
}

.ry-ai-chat-markdown hr {
    border: 0 !important;
    border-top: 1px solid ${tableBorderColor.toCssColor()} !important;
    margin: 0.8em 0 !important;
}

.ry-ai-chat-markdown mark {
    background-color: ${highlightColor.toCssColor()} !important;
    color: inherit !important;
    padding: 0 2px;
    border-radius: 3px;
}

.ry-ai-chat-markdown del {
    text-decoration: line-through !important;
}

.ry-ai-chat-markdown a {
    color: ${linkTextColor.toCssColor()} !important;
    text-decoration: none !important;
    font-weight: 600 !important;
}

.ry-ai-chat-table-wrap {
    width: 100%;
    overflow-x: auto;
    margin: 0.45em 0 !important;
    border: 1px solid ${tableBorderColor.toCssColor()};
    border-radius: 10px;
}

.ry-ai-chat-table-wrap table {
    display: table !important;
    width: max-content !important;
    min-width: 100% !important;
    border-collapse: collapse !important;
    table-layout: auto !important;
    margin: 0 !important;
}

.ry-ai-chat-table-wrap thead {
    display: table-header-group !important;
}

.ry-ai-chat-table-wrap tbody {
    display: table-row-group !important;
}

.ry-ai-chat-table-wrap tr {
    display: table-row !important;
}

.ry-ai-chat-table-wrap th,
.ry-ai-chat-table-wrap td {
    display: table-cell !important;
    min-width: 88px;
    padding: 8px 10px !important;
    font-size: 0.92em !important;
    border: 1px solid ${tableBorderColor.toCssColor()} !important;
    vertical-align: top !important;
    text-align: left !important;
    white-space: pre-wrap !important;
    word-break: break-word;
}

.ry-ai-chat-table-wrap th {
    background-color: ${tableHeaderBackgroundColor.toCssColor()} !important;
    font-weight: 600 !important;
}

.ry-ai-chat-table-wrap tbody tr:nth-child(even) td {
    background-color: ${tableAltRowBackgroundColor.toCssColor()} !important;
}

.ry-ai-chat-code-language {
    margin: 0 0 6px !important;
    color: ${linkTextColor.toCssColor()} !important;
    font-size: 0.8em !important;
    font-weight: 600 !important;
    letter-spacing: 0.02em !important;
}

.ry-ai-chat-task-marker {
    color: var(--bold-text-color) !important;
    font-weight: 600 !important;
}
            """.trimIndent()
        )
        append(extraCss)
    }

private fun buildAiChatConversationCss(
    assistantTextColor: Int,
    assistantBubbleColor: Int,
    userTextColor: Int,
    userBubbleColor: Int,
    mutedTextColor: Int,
): String =
    """

.ry-ai-chat-conversation {
    display: flex;
    flex-direction: column;
    gap: 8px;
    min-height: 100%;
    padding: 0 0 12px;
    box-sizing: border-box;
}

#ry-chat-root {
    display: flex;
    flex-direction: column;
    gap: 8px;
}

.ry-ai-chat-message {
    display: flex;
    width: 100%;
}

.ry-ai-chat-message.user {
    justify-content: flex-end;
}

.ry-ai-chat-message.assistant {
    justify-content: flex-start;
}

.ry-ai-chat-bubble {
    box-sizing: border-box;
    max-width: 88%;
    padding: 8px 12px;
    border-radius: 20px;
    overflow: hidden;
}

.ry-ai-chat-message.assistant .ry-ai-chat-bubble {
    background: ${assistantBubbleColor.toCssColor()} !important;
    color: ${assistantTextColor.toCssColor()} !important;
}

.ry-ai-chat-message.user .ry-ai-chat-bubble {
    background: ${userBubbleColor.toCssColor()} !important;
    color: ${userTextColor.toCssColor()} !important;
}

.ry-ai-chat-message.user .ry-ai-chat-bubble,
.ry-ai-chat-message.user .ry-ai-chat-bubble * {
    color: ${userTextColor.toCssColor()} !important;
}

.ry-ai-chat-message-actions {
    display: flex;
    justify-content: flex-end;
    margin-top: 6px;
}

.ry-ai-chat-copy-btn {
    border: none;
    background: transparent;
    color: ${mutedTextColor.toCssColor()};
    font-size: 0.78em;
    padding: 2px 4px;
    line-height: 1.2;
    cursor: pointer;
    opacity: 0.85;
}

.ry-ai-chat-copy-btn:active {
    opacity: 0.5;
}

.ry-ai-chat-stream-status {
    display: flex;
    align-items: center;
    gap: 6px;
    font-size: 0.88em;
    color: ${mutedTextColor.toCssColor()};
    line-height: 1.35;
}

.ry-ai-chat-stream-dot {
    width: 6px;
    height: 6px;
    border-radius: 999px;
    background: currentColor;
    flex-shrink: 0;
    animation: ry-ai-chat-typing 1.2s infinite ease-in-out;
}

.ry-ai-chat-typing {
    display: flex;
    align-items: center;
    gap: 6px;
    min-height: 20px;
}

.ry-ai-chat-typing span {
    width: 6px;
    height: 6px;
    border-radius: 999px;
    background: currentColor;
    opacity: 0.32;
    animation: ry-ai-chat-typing 1.2s infinite ease-in-out;
}

.ry-ai-chat-typing span:nth-child(2) {
    animation-delay: 0.16s;
}

.ry-ai-chat-typing span:nth-child(3) {
    animation-delay: 0.32s;
}

@keyframes ry-ai-chat-typing {
    0%, 80%, 100% {
        transform: scale(0.72);
        opacity: 0.24;
    }
    40% {
        transform: scale(1);
        opacity: 0.88;
    }
}
    """.trimIndent()

private fun Int.toCssColor(): String = String.format("#%06X", 0xFFFFFF and this)

private val AI_CHAT_WEBVIEW_SCRIPT =
    """
    (function() {
        window.__ryPinnedToBottom = true;
        function getScrollTop() {
            return window.pageYOffset || document.documentElement.scrollTop || document.body.scrollTop || 0;
        }
        function getViewportHeight() {
            return window.innerHeight || document.documentElement.clientHeight || 0;
        }
        function getScrollHeight() {
            return document.documentElement.scrollHeight || document.body.scrollHeight || 0;
        }
        var lastViewportHeight = getViewportHeight();
        var lastScrollTop = getScrollTop();
        var isHandlingResize = false;
        function updatePinnedState() {
            if (isHandlingResize) return;
            var viewport = getViewportHeight();
            if (lastViewportHeight > 0 && viewport !== lastViewportHeight) return;
            var scrollTop = getScrollTop();
            var height = getScrollHeight();
            lastScrollTop = scrollTop;
            window.__ryPinnedToBottom = (height - (scrollTop + viewport)) <= 72;
        }
        function handleViewportResize() {
            var newHeight = getViewportHeight();
            if (!newHeight) return;
            if (!lastViewportHeight) {
                lastViewportHeight = newHeight;
                lastScrollTop = getScrollTop();
                updatePinnedState();
                return;
            }
            var delta = lastViewportHeight - newHeight;
            if (delta === 0) return;
            var wasPinned = window.__ryPinnedToBottom;
            isHandlingResize = true;
            lastViewportHeight = newHeight;
            if (wasPinned) {
                window.scrollTo(0, getScrollHeight());
                window.__ryPinnedToBottom = true;
            } else {
                window.scrollTo(0, Math.max(0, lastScrollTop + delta));
            }
            lastScrollTop = getScrollTop();
            isHandlingResize = false;
            if (!wasPinned) {
                updatePinnedState();
            }
        }
        window.__ryOnViewportResize = handleViewportResize;
        window.addEventListener('scroll', updatePinnedState, { passive: true });
        window.addEventListener('touchstart', updatePinnedState, { passive: true });
        window.addEventListener('resize', handleViewportResize, { passive: true });
        if (window.visualViewport) {
            window.visualViewport.addEventListener('resize', handleViewportResize, { passive: true });
        }
        function scrollIfNeeded(force) {
            if (force || window.__ryPinnedToBottom) {
                window.scrollTo(0, getScrollHeight());
                lastScrollTop = getScrollTop();
            }
        }
        window.__rySetMessages = function(html, forceScroll) {
            var root = document.getElementById('ry-chat-root');
            if (!root) return;
            root.innerHTML = html || '';
            if (forceScroll) {
                window.__ryPinnedToBottom = true;
            }
            scrollIfNeeded(forceScroll);
            setTimeout(function() { scrollIfNeeded(forceScroll); }, 48);
        };
        window.__rySetStreaming = function(visible, statusText, markdownHtml) {
            var stream = document.getElementById('ry-chat-stream');
            if (!stream) return;
            if (!visible) {
                stream.style.display = 'none';
                stream.innerHTML = '';
                return;
            }
            stream.style.display = 'flex';
            var bubble = stream.querySelector('.ry-ai-chat-bubble');
            if (!bubble) {
                bubble = document.createElement('div');
                bubble.className = 'ry-ai-chat-bubble';
                stream.appendChild(bubble);
            }
            bubble.innerHTML = '';
            if (statusText) {
                var statusRow = document.createElement('div');
                statusRow.className = 'ry-ai-chat-stream-status';
                var dot = document.createElement('span');
                dot.className = 'ry-ai-chat-stream-dot';
                var label = document.createElement('span');
                label.textContent = statusText;
                statusRow.appendChild(dot);
                statusRow.appendChild(label);
                bubble.appendChild(statusRow);
            }
            if (markdownHtml) {
                var body = document.createElement('div');
                body.innerHTML = markdownHtml;
                if (statusText) {
                    body.style.marginTop = '6px';
                }
                bubble.appendChild(body);
            } else if (!statusText) {
                var typing = document.createElement('div');
                typing.className = 'ry-ai-chat-typing';
                typing.setAttribute('aria-label', 'loading');
                typing.innerHTML = '<span></span><span></span><span></span>';
                bubble.appendChild(typing);
            }
            scrollIfNeeded(false);
        };
        window.__ryCopyMsg = function(index, btn) {
            if (window.$AI_CHAT_JS_BRIDGE_NAME && window.$AI_CHAT_JS_BRIDGE_NAME.copyMessage) {
                window.$AI_CHAT_JS_BRIDGE_NAME.copyMessage(index);
            }
            if (btn) {
                var copiedLabel = btn.getAttribute('data-copied-label') || btn.textContent;
                var origLabel = btn.getAttribute('data-label') || btn.textContent;
                btn.textContent = copiedLabel;
                setTimeout(function() {
                    btn.textContent = origLabel;
                }, 1200);
            }
        };
        setTimeout(function() { scrollIfNeeded(true); }, 32);
    })();
    """.trimIndent()
