package io.github.mangi.eta.ui.markdown

import androidx.activity.compose.LocalActivity

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.UiCoreTextButton
import io.github.mangi.eta.ui.components.chatHorizontalScroll
import java.util.concurrent.Semaphore
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class SvgViewer { Native, Compatibility }

private enum class SvgBackground(val label: Int) {
    Transparent(R.string.markdown_svg_transparent), Checker(R.string.markdown_svg_grid),
    Black(R.string.markdown_svg_black), White(R.string.markdown_svg_white),
}

// Bound resident previews even in a single non-lazy message with many manually opened fences.
private val previewSlots = Semaphore(4)

/** Like Mermaid, require explicit expansion. Nothing is parsed or allocated while scrolling history. */
@Composable
internal fun MarkdownSvgPreview(
    source: String,
    tint: Color,
    codeBlock: @Composable (Boolean, @Composable () -> Unit) -> Unit,
) = key(source) {
    var expanded by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf<SvgPreview<Bitmap>?>(null) }
    var viewer by remember { mutableStateOf<SvgViewer?>(null) }
    var background by remember { mutableStateOf(SvgBackground.Checker) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val canShowDialog = LocalActivity.current != null
    val context = LocalContext.current.applicationContext
    val save: (Boolean) -> Unit = { png ->
        val current = preview
        // MediaStore needs no Activity. Recheck at tap time in case the overlay outlived unlock.
        val canSave = canShowDialog || context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == false
        if (canSave && current != null && !saving) {
            saving = true
            scope.launch {
                val message = withContext(svgWorker) {
                    svgAttempt { saveSvg(context.contentResolver, current, png) } ?: R.string.markdown_svg_save_failed
                }
                saving = false
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(expanded) {
        if (!expanded) return@LaunchedEffect
        if (!previewSlots.tryAcquire()) {
            failure = R.string.markdown_svg_busy
            expanded = false
            return@LaunchedEffect
        }
        try {
            val (result, reason) = withContext(svgWorker) {
                var rejected = SvgRejection.SafetyPolicy
                val prepared = SvgPreview.prepare(source, onRejected = { rejected = it }) { it.rasterize(hd = false) }
                prepared to rejected
            }
            preview = result
            if (result == null) {
                failure = when (reason) {
                    SvgRejection.UnsupportedAttribute -> R.string.markdown_svg_unsupported_attribute
                    SvgRejection.MalformedXml -> R.string.markdown_svg_malformed
                    SvgRejection.SizeLimit -> R.string.markdown_svg_size_limit
                    SvgRejection.SafetyPolicy -> R.string.markdown_svg_error
                }
                expanded = false
            } else {
                awaitCancellation()
            }
        } finally {
            previewSlots.release()
        }
    }
    val ready = preview
    val canUseCompatibility = ready?.compatibilityDocument != null
    val nativeFailed = ready != null && ready.bitmap == null
    Column(Modifier.fillMaxWidth()) {
        codeBlock(!expanded || ready?.bitmap == null) {
            MarkdownHeaderAction(
                glyph = if (expanded) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                label = stringResource(when {
                    !expanded -> R.string.markdown_svg_preview
                    nativeFailed -> R.string.markdown_mermaid_close
                    else -> R.string.markdown_svg_source
                }),
                tint = tint,
            ) {
                failure = null
                viewer = null
                preview = null
                expanded = !expanded
            }
            if (canShowDialog && ready?.bitmap != null) {
                MarkdownHeaderAction(Icons.Rounded.Fullscreen, stringResource(R.string.markdown_mermaid_fullscreen), tint) {
                    viewer = SvgViewer.Native
                }
            }
        }
        if (failure != null || expanded && ready == null) {
            Text(
                text = stringResource(failure ?: R.string.markdown_mermaid_loading),
                modifier = Modifier.padding(12.dp),
                style = MiuixTheme.textStyles.footnote2,
            )
        }
        if (ready != null) {
            if (ready.bitmap == null) {
                val message = if (canUseCompatibility) R.string.markdown_svg_native_error else R.string.markdown_svg_clip_native_error
                Text(stringResource(message), modifier = Modifier.padding(12.dp))
                Row(Modifier.fillMaxWidth().chatHorizontalScroll(rememberScrollState())) {
                    // A failed native draw must never implicitly instantiate a WebView.
                    if (canShowDialog && canUseCompatibility) {
                        UiCoreTextButton(stringResource(R.string.markdown_svg_compat), { viewer = SvgViewer.Compatibility })
                    }
                    UiCoreTextButton(stringResource(R.string.markdown_svg_save_svg), { save(false) }, enabled = !saving)
                }
            } else {
                SvgViewport(ready, background, false, false, Modifier.fillMaxWidth().height(256.dp)) {}
                if (!canUseCompatibility) {
                    Text(
                        stringResource(R.string.markdown_svg_clip_native_only),
                        modifier = Modifier.padding(horizontal = 12.dp),
                        style = MiuixTheme.textStyles.footnote2,
                    )
                }
                SvgActions(background, { background = it }, saving, save, canSavePng = true)
            }
        }
    }
    val activeViewer = viewer?.takeUnless { it == SvgViewer.Compatibility && !canUseCompatibility }
    if (canShowDialog && activeViewer != null && ready != null) {
        Dialog(
            onDismissRequest = { viewer = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        ) {
            val nativeAvailable = ready.bitmap != null
            val compatibility = activeViewer == SvgViewer.Compatibility
            Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.markdown_svg_gestures), modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.footnote2)
                    UiCoreTextButton(stringResource(R.string.markdown_mermaid_close), { viewer = null })
                }
                SvgViewport(ready, background, true, compatibility, Modifier.fillMaxWidth().weight(1f)) {
                    viewer = if (nativeAvailable) SvgViewer.Native else null
                    Toast.makeText(context, R.string.markdown_svg_compat_error, Toast.LENGTH_SHORT).show()
                }
                SvgActions(
                    background, { background = it }, saving, save, canSavePng = nativeAvailable,
                    compatibility = compatibility,
                    toggle = if (!nativeAvailable || !canUseCompatibility) null else ({
                        viewer = if (compatibility) SvgViewer.Native else SvgViewer.Compatibility
                    }),
                )
            }
        }
    }
}

@Composable
private fun SvgActions(
    background: SvgBackground,
    change: (SvgBackground) -> Unit,
    saving: Boolean,
    save: (Boolean) -> Unit,
    canSavePng: Boolean,
    compatibility: Boolean = false,
    toggle: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().chatHorizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        UiCoreTextButton(stringResource(background.label), {
            change(SvgBackground.entries[(background.ordinal + 1) % SvgBackground.entries.size])
        })
        if (toggle != null) {
            UiCoreTextButton(stringResource(if (compatibility) R.string.markdown_svg_native else R.string.markdown_svg_compat), toggle)
        }
        UiCoreTextButton(stringResource(R.string.markdown_svg_save_svg), { save(false) }, enabled = !saving)
        if (canSavePng) UiCoreTextButton(stringResource(R.string.markdown_svg_save_png), { save(true) }, enabled = !saving)
    }
}

@Composable
private fun SvgViewport(
    preview: SvgPreview<Bitmap>,
    background: SvgBackground,
    fullscreen: Boolean,
    compatibility: Boolean,
    modifier: Modifier,
    onFailure: () -> Unit,
) {
    var scale by remember { mutableStateOf(1f) }
    var translation by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.clipToBounds().drawBehind {
        when (background) {
            SvgBackground.Transparent -> Unit
            SvgBackground.Black -> drawRect(Color.Black)
            SvgBackground.White -> drawRect(Color.White)
            SvgBackground.Checker -> {
                drawRect(Color.White)
                val cell = 14.dp.toPx()
                for (row in 0..(size.height / cell).toInt()) {
                    for (col in (row % 2)..(size.width / cell).toInt() step 2) {
                        drawRect(Color(0xffdddddd), Offset(col * cell, row * cell), Size(cell, cell))
                    }
                }
            }
        }
    }) {
        val layer = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = translation.x
            translationY = translation.y
        }
        if (compatibility) {
            SvgCompatibilityView(preview, layer, onFailure)
        } else {
            Image(checkNotNull(preview.bitmap).asImageBitmap(), stringResource(R.string.markdown_svg_preview), layer)
        }
        if (fullscreen) {
            // One overlay owns gestures for both viewers, never dispatch taps to WebView.
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    scale = 1f
                    translation = Offset.Zero
                })
            }.pointerInput(Unit) {
                detectTransformGestures { center, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 8f)
                    val focus = center - Offset(size.width / 2f, size.height / 2f)
                    val offset = focus + (translation - focus) * (next / scale) + pan
                    val dx = size.width * (next - 1f) / 2f
                    val dy = size.height * (next - 1f) / 2f
                    translation = Offset(offset.x.coerceIn(-dx, dx), offset.y.coerceIn(-dy, dy))
                    scale = next
                }
            })
        }
    }
}

/** Only publish complete files. PNG always uses the transparent native scene, not a viewport capture. */
private fun saveSvg(resolver: ContentResolver, preview: SvgPreview<Bitmap>, png: Boolean): Int {
    val collection = if (png) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "Eta-${System.currentTimeMillis()}.${if (png) "png" else "svg"}")
        put(MediaStore.MediaColumns.MIME_TYPE, if (png) "image/png" else "image/svg+xml")
        put(MediaStore.MediaColumns.RELATIVE_PATH, if (png) "Pictures/Eta" else "Download/Eta")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(collection, values))
    var published = false
    try {
        val message = checkNotNull(resolver.openOutputStream(uri)).use { output ->
            if (png) {
                val hd = preview.exportPng({ it.rasterize(hd = true) }, Bitmap::recycle) { bitmap ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
                if (hd) R.string.markdown_svg_saved_png else R.string.markdown_svg_saved_preview
            } else {
                output.write(preview.document.xml().toByteArray())
                R.string.markdown_svg_saved_svg
            }
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) == 1)
        published = true
        return message
    } finally {
        if (!published) resolver.delete(uri, null, null)
    }
}
