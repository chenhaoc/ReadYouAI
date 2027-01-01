package me.ash.reader.ui.component.webview

import android.content.Context
import android.net.http.SslError
import android.util.Log
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import me.ash.reader.ui.ext.isUrl
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.URI

const val INJECTION_TOKEN = "/android_asset_font/"

class WebViewClient(
    private val context: Context,
    private val refererDomainProvider: () -> String?,
    private val onOpenLink: (url: String) -> Unit,
    private val onPageLoaded: (() -> Unit)? = null,
) : WebViewClient() {

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        val url = request?.url?.toString()
        if (url != null && url.contains(INJECTION_TOKEN)) {
            try {
                val assetPath = url.substring(
                    url.indexOf(INJECTION_TOKEN) + INJECTION_TOKEN.length,
                    url.length
                ).substringBefore('?').substringBefore('#')
                if (assetPath.contains("..") || assetPath.startsWith("/")) {
                    return null
                }
                val isJs = assetPath.endsWith(".js", ignoreCase = true)
                if (isJs && !url.startsWith(READY_OU_ASSET_PREFIX)) {
                    return null
                }
                val mimeType = if (isJs) "application/javascript" else "text/HTML"
                return WebResourceResponse(
                    mimeType,
                    "UTF-8",
                    200,
                    "OK",
                    mapOf("Access-Control-Allow-Origin" to "*"),
                    context.assets.open(assetPath),
                )
            } catch (e: Exception) {
                Log.e("RLog", "WebView shouldInterceptRequest: $e")
            }
        } else if (url != null && url.isUrl() && !shouldBypassRefererProbe(url, request)) {
            var connection: HttpURLConnection? = null
            try {
                connection = URI.create(url).toURL().openConnection() as HttpURLConnection
                if (connection.responseCode == 403) {
                    connection.disconnect()
                    connection = URI.create(url).toURL().openConnection() as HttpURLConnection
                    refererDomainProvider()?.let { connection.setRequestProperty("Referer", it) }
                    val inputStream = DataInputStream(connection.inputStream)
                    return WebResourceResponse(connection.contentType, "UTF-8", inputStream)
                } else {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                connection?.disconnect()
                Log.e("RLog", "shouldInterceptRequest url: $e")
            }
        }
        return super.shouldInterceptRequest(view, request)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        view?.evaluateJavascript(OnImgClickScript, null)
        onPageLoaded?.invoke()
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        if (null == request?.url) return false
        val url = request.url.toString()
        if (url.isNotEmpty()) onOpenLink(url)
        return true
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        super.onReceivedError(view, request, error)
        Log.e("RLog", "RYWebView onReceivedError: $error")
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        handler?.cancel()
    }

    private fun shouldBypassRefererProbe(url: String, request: WebResourceRequest?): Boolean {
        val headers = request?.requestHeaders
        if (headers != null) {
            for ((key, value) in headers) {
                if (key.equals("Range", ignoreCase = true)) return true
                if (key.equals("Origin", ignoreCase = true)) return true
                if (key.equals("Sec-Fetch-Dest", ignoreCase = true) &&
                    value.lowercase() in BypassFetchDestinations
                ) {
                    return true
                }
            }
        }
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase()
        return MediaExtensions.any(cleanPath::endsWith)
    }

    companion object {
        private const val READY_OU_ASSET_PREFIX = "https://readyou.local/android_asset_font/"
        private val BypassFetchDestinations = setOf("video", "audio")
        private val MediaExtensions =
            listOf(
                ".m3u8", ".ts", ".m4s", ".key", ".mpd", ".m4v", ".flv",
                ".mp4", ".webm", ".mov", ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav",
            )
        private const val OnImgClickScript = """
            javascript:(function() {
                var imgs = document.getElementsByTagName("img");
                for(var i = 0; i < imgs.length; i++){
                    if (imgs[i].closest && (imgs[i].closest('a[data-ry-video-cover="1"]') || imgs[i].closest('a[data-ry-video-card="1"]'))) {
                        continue;
                    }
                    imgs[i].pos = i;
                    imgs[i].onclick = function(event) {
                        event.preventDefault();
                        window.${JavaScriptInterface.NAME}.onImgTagClick(this.src, this.alt);
                    }
                }
            })()
            """
    }
}
