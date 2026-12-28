package io.github.mangi.eta.ui.markdown

import androidx.activity.compose.LocalActivity

import android.content.Context
import android.graphics.Color
import android.util.Base64
import android.view.MotionEvent
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.UiCoreTextButton
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val MERMAID_ORIGIN = "https://eta-mermaid.invalid/"
private const val MERMAID_PAGE = "${MERMAID_ORIGIN}index.html"
private const val MERMAID_MAX_SOURCE_BYTES = 24 * 1024
private const val MERMAID_TIMEOUT_MS = 8_000L

private enum class MermaidStatus { Loading, Ready, Failed }

/** Render only on explicit expansion; the caller owns the original source block. */
@Composable
internal fun MarkdownMermaidPreview(
    source: String,
    tint: androidx.compose.ui.graphics.Color,
    codeBlock: @Composable (@Composable () -> Unit) -> Unit,
) {
    var expanded by remember(source) { mutableStateOf(false) }
    val canShowDialog = LocalActivity.current != null
    var fullscreen by remember(source, canShowDialog) { mutableStateOf(false) }
    val dark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    // Do not encode or allocate a byte buffer for an already oversized string.
    val encoded = if (expanded) remember(source) {
        source.takeIf { it.length <= MERMAID_MAX_SOURCE_BYTES && it.isNotBlank() }
            ?.toByteArray(Charsets.UTF_8)
            ?.takeIf { it.size <= MERMAID_MAX_SOURCE_BYTES }
            ?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
    } else null
    var inlineStatus by remember(encoded, dark, fullscreen) { mutableStateOf(MermaidStatus.Loading) }

    Column(Modifier.fillMaxWidth()) {
        codeBlock {
            MarkdownHeaderAction(
                glyph = if (expanded) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                label = stringResource(if (expanded) R.string.markdown_mermaid_hide else R.string.markdown_mermaid_show),
                tint = tint,
                onClick = { expanded = !expanded },
            )
            if (canShowDialog && expanded && !fullscreen && inlineStatus == MermaidStatus.Ready) {
                MarkdownHeaderAction(
                    glyph = Icons.Rounded.Fullscreen,
                    label = stringResource(R.string.markdown_mermaid_fullscreen),
                    tint = tint,
                    onClick = { fullscreen = true },
                )
            }
        }
        if (expanded && !fullscreen) {
            if (encoded == null) {
                MermaidFallback(R.string.markdown_mermaid_input_error)
            } else {
                MermaidViewport(encoded, dark, zoom = false, modifier = Modifier.fillMaxWidth()) {
                    inlineStatus = it
                }
            }
        }
    }

    if (canShowDialog && fullscreen && encoded != null) {
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        ) {
            Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = stringResource(R.string.markdown_mermaid_title), modifier = Modifier.weight(1f))
                    UiCoreTextButton(
                        text = stringResource(R.string.markdown_mermaid_close),
                        onClick = { fullscreen = false },
                    )
                }
                MermaidViewport(encoded, dark, zoom = true, modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
internal fun MarkdownHeaderAction(
    glyph: ImageVector,
    label: String,
    tint: androidx.compose.ui.graphics.Color,
    touchSize: androidx.compose.ui.unit.Dp = 48.dp,
    iconDescription: String = label,
    onClick: () -> Unit,
) {
    var hint by remember(label) { mutableStateOf(0) }
    LaunchedEffect(hint) {
        if (hint != 0) {
            delay(2_000)
            hint = 0
        }
    }
    Box(
        modifier = Modifier.size(touchSize).combinedClickable(
            role = Role.Button,
            onClick = { hint = 0; onClick() },
            onLongClick = { hint++ },
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, contentDescription = iconDescription, modifier = Modifier.size(14.dp), tint = tint)
        if (hint != 0) {
            Popup(
                alignment = Alignment.BottomEnd,
                onDismissRequest = { hint = 0 },
                properties = PopupProperties(focusable = false),
            ) {
                Text(
                    text = label,
                    modifier = Modifier.background(MiuixTheme.colorScheme.onSurface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.surface,
                )
            }
        }
    }
}

@Composable
private fun MermaidFallback(message: Int) {
    Text(
        text = stringResource(message),
        color = MiuixTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun MermaidViewport(
    encoded: String,
    dark: Boolean,
    zoom: Boolean,
    modifier: Modifier,
    onStatus: (MermaidStatus) -> Unit = {},
) = key(encoded, dark, zoom) {
    var status by remember { mutableStateOf(MermaidStatus.Loading) }
    LaunchedEffect(status) {
        onStatus(status)
        if (status == MermaidStatus.Loading) {
            delay(MERMAID_TIMEOUT_MS)
            status = MermaidStatus.Failed
        }
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        if (status != MermaidStatus.Failed) {
            AndroidView(
                modifier = if (zoom) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(240.dp),
                factory = { context ->
                    FrameLayout(context).apply {
                        val host = this
                        // Keep the container alive for Compose, even if the system WebView is unavailable.
                        try {
                            val web = MermaidWebView(context, zoom)
                            addView(web, FrameLayout.LayoutParams(-1, -1))
                            web.start(encoded, dark) { if (status != MermaidStatus.Failed) status = it }
                        } catch (_: RuntimeException) {
                            host.post { status = MermaidStatus.Failed }
                        }
                    }
                },
                onRelease = { host ->
                    val web = host.getChildAt(0) as? MermaidWebView
                    host.removeAllViews()
                    web?.release()
                },
            )
        }
        when (status) {
            MermaidStatus.Loading -> MermaidFallback(R.string.markdown_mermaid_loading)
            MermaidStatus.Failed -> MermaidFallback(R.string.markdown_mermaid_error)
            MermaidStatus.Ready -> Unit
        }
    }
}

@Suppress("SetJavaScriptEnabled", "DEPRECATION")
private class MermaidWebView(context: Context, private val zoom: Boolean) : WebView(context) {
    private var released = false
    private var rendererGone = false
    private var finishedLoading = false
    private val pageServed = AtomicBoolean(false)
    private val previewAssets = context.assets

    fun start(encoded: String, dark: Boolean, onStatus: (MermaidStatus) -> Unit) {
        setBackgroundColor(Color.TRANSPARENT)
        isLongClickable = false
        setOnLongClickListener { true }
        isFocusable = zoom
        isVerticalScrollBarEnabled = zoom
        isHorizontalScrollBarEnabled = zoom
        settings.apply {
            javaScriptEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            domStorageEnabled = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setGeolocationEnabled(false)
            textZoom = 100
            useWideViewPort = true
            setSupportZoom(zoom)
            builtInZoomControls = zoom
            displayZoomControls = false
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url.toString()
                val asset = when {
                    request.method != "GET" -> null
                    request.isForMainFrame -> if (url == MERMAID_PAGE && pageServed.compareAndSet(false, true)) {
                        "index.html" to "text/html"
                    } else null
                    url == "${MERMAID_ORIGIN}mermaid.min.js" -> "mermaid.min.js" to "text/javascript"
                    url == "${MERMAID_ORIGIN}preview.js" -> "preview.js" to "text/javascript"
                    else -> null
                }
                if (asset != null) {
                    try {
                        return WebResourceResponse(asset.second, "UTF-8", previewAssets.open("mermaid/${asset.first}"))
                    } catch (_: IOException) {
                        // Fail closed, including for a missing APK asset.
                    }
                }
                return WebResourceResponse(
                    "text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()),
                )
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (released || rendererGone || finishedLoading || url != MERMAID_PAGE) return
                finishedLoading = true
                // Base64 is an inert argument, never inserted into HTML, a URL or a script tag.
                evaluateJavascript("window.etaRenderMermaid('$encoded', $dark); null") {
                    pollStatus(onStatus)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!released && request.isForMainFrame) onStatus(MermaidStatus.Failed)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                rendererGone = true
                if (!released) onStatus(MermaidStatus.Failed)
                return true
            }
        }
        loadUrl(MERMAID_PAGE)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = zoom && super.onTouchEvent(event)

    private fun pollStatus(onStatus: (MermaidStatus) -> Unit) {
        if (released || rendererGone) return
        evaluateJavascript("document.body.dataset.previewState") { raw ->
            if (released || rendererGone) return@evaluateJavascript
            when (raw) {
                "\"ready\"" -> onStatus(MermaidStatus.Ready)
                "\"working\"" -> postDelayed({ pollStatus(onStatus) }, 100L)
                else -> onStatus(MermaidStatus.Failed)
            }
        }
    }

    fun release() {
        released = true
        if (!rendererGone) stopLoading()
        destroy()
    }
}
