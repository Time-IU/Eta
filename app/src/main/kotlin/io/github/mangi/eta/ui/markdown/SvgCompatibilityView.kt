package io.github.mangi.eta.ui.markdown

import android.graphics.Color
import android.util.Base64
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Opt-in, disposable, opaque data origin. The SVG is an image, never an active document.
 * Do not reuse the JS-enabled Mermaid viewer, cookies, a file base URL or any JS bridge. */
@Composable
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal fun SvgCompatibilityView(preview: SvgPreview<*>, modifier: Modifier, onFailure: () -> Unit) {
    val doc = preview.compatibilityDocument ?: return
    var page by remember(doc) { mutableStateOf<Pair<String, String>?>(null) }
    var loaded by remember(doc) { mutableStateOf(false) }
    LaunchedEffect(doc) {
        page = withContext(svgWorker) {
            svgAttempt {
                val image = "data:image/svg+xml;base64," + Base64.encodeToString(doc.xml().toByteArray(), Base64.NO_WRAP)
                val html = """<!doctype html><meta charset="utf-8">
                    <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'">
                    <meta name="viewport" content="width=device-width,initial-scale=1">
                    <style>body{margin:0}img{display:block;width:100vw;height:100vh;object-fit:contain;pointer-events:none}</style>
                    <img src="$image">"""
                Base64.encodeToString(html.toByteArray(), Base64.NO_WRAP) to image
            }
        }
        if (page == null) {
            onFailure()
            return@LaunchedEffect
        }
        delay(8_000)
        if (!loaded) onFailure()
    }
    val (data, image) = page ?: return
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val host = FrameLayout(context)
            try {
                val web = WebView(context)
                host.addView(web, FrameLayout.LayoutParams(-1, -1))
                web.setBackgroundColor(Color.TRANSPARENT)
                web.isLongClickable = false
                web.isFocusable = false
                web.settings.apply {
                    javaScriptEnabled = false
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    allowContentAccess = false
                    allowFileAccess = false
                    allowFileAccessFromFileURLs = false
                    allowUniversalAccessFromFileURLs = false
                    blockNetworkLoads = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    domStorageEnabled = false
                    setGeolocationEnabled(false)
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    setSupportZoom(false)
                }
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun shouldOverrideUrlLoading(view: WebView, url: String) = true
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url.toString()
                        if (request.method == "GET" && (url == image || url == "data:text/html;base64,$data")) return null
                        return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                    }

                    override fun onPageFinished(view: WebView, url: String?) { loaded = true }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (view.parent === host) onFailure()
                    }
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        if (view.parent === host) {
                            host.removeView(view)
                            view.destroy()
                            onFailure()
                        }
                        return true
                    }
                }
                web.loadData(data, "text/html", "base64")
            } catch (_: RuntimeException) {
                host.post { onFailure() }
            }
            host
        },
        onRelease = { host ->
            val web = host.getChildAt(0) as? WebView
            host.removeAllViews()
            web?.destroy()
        },
    )
}
