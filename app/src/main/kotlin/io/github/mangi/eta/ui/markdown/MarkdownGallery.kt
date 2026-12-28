package io.github.mangi.eta.ui.markdown

import android.content.Context
import io.github.mangi.eta.agent.media.imageShareChooser
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mangi.eta.ui.components.UiCoreTextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.mangi.eta.R
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface GalleryImageState {
    data object Idle : GalleryImageState
    data object Loading : GalleryImageState
    data object Failed : GalleryImageState
    data class Ready(val bitmap: Bitmap) : GalleryImageState
}

/** Renders trusted attachment IDs and explicit HTTPS loads only. Remote bytes are never requested on composition. */
@Composable
internal fun MarkdownGalleryContent(
    source: String,
    trustedAttachments: Map<String, Uri>,
    cacheScope: String?,
) {
    val gallery = remember(source) { parseMarkdownGallery(source) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val states = remember(source, trustedAttachments, cacheScope) { mutableStateMapOf<Int, GalleryImageState>() }
    var previewIndex by remember(states) { mutableStateOf<Int?>(null) }
    var pendingSave by remember { mutableStateOf<Bitmap?>(null) }
    var fileActionFailed by remember(states) { mutableStateOf(false) }
    val application = context.applicationContext
    val cache = remember(application) { MarkdownGalleryDiskCache(File(application.cacheDir, "markdown-gallery-v1")) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        val bitmap = pendingSave
        pendingSave = null
        if (uri != null && bitmap != null) scope.launch {
            fileActionFailed = !withContext(Dispatchers.IO) {
                runCatching {
                    val stream = checkNotNull(application.contentResolver.openOutputStream(uri))
                    stream.use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
                }.isSuccess
            }
        }
    }
    if (gallery == null) {
        Text(stringResource(R.string.markdown_gallery_invalid), color = MiuixTheme.colorScheme.onSurface)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        gallery.items.chunked(2).forEachIndexed { rowIndex, rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                rowItems.forEachIndexed { columnIndex, item ->
                    val index = rowIndex * 2 + columnIndex
                    val local = if (item.kind == MarkdownGalleryItem.Kind.Attachment) trustedAttachments[item.value] else null
                    val canLoad = local != null || item.kind == MarkdownGalleryItem.Kind.Https
                    val cacheKey = remember(cacheScope, index, local, item) {
                        if (canLoad) cacheScope?.let {
                            markdownGalleryCacheKey(it, index, item.kind.name, local?.toString() ?: item.value)
                        } else null
                    }
                    // Null means only a disk lookup is pending; it must never start a network load.
                    val state = states[index] ?: if (cacheKey == null) GalleryImageState.Idle else null
                    LaunchedEffect(states, index, state) {
                        when (state) {
                            null -> {
                                val bitmap = cacheKey?.let { readGalleryCache(cache, it) }
                                states[index] = bitmap?.let { GalleryImageState.Ready(it) } ?: GalleryImageState.Idle
                            }
                            GalleryImageState.Loading -> {
                                val bitmap = loadGalleryImage(application, local, item.value, cache, cacheKey)
                                states[index] = bitmap?.let { GalleryImageState.Ready(it) } ?: GalleryImageState.Failed
                            }
                            else -> Unit
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        val tile = Modifier.fillMaxWidth().aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.surfaceVariant)
                        Box(
                            modifier = when {
                                state is GalleryImageState.Ready -> tile.clickable(
                                    onClickLabel = stringResource(R.string.markdown_gallery_open_preview),
                                ) { previewIndex = index }
                                canLoad && (state == GalleryImageState.Idle || state == GalleryImageState.Failed) -> tile.clickable {
                                    if (states[index] != GalleryImageState.Loading) states[index] = GalleryImageState.Loading
                                }
                                else -> tile
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (state is GalleryImageState.Ready) {
                                Image(remember(state) { state.bitmap.asImageBitmap() },
                                    contentDescription = item.alt.ifBlank { stringResource(R.string.markdown_gallery_image) },
                                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            } else {
                                val statusString = when {
                                    !canLoad -> R.string.markdown_gallery_unavailable
                                    state == null || state == GalleryImageState.Loading -> R.string.markdown_gallery_loading
                                    state == GalleryImageState.Failed -> R.string.markdown_gallery_retry
                                    else -> R.string.markdown_gallery_load
                                }
                                Text(stringResource(statusString), Modifier.padding(12.dp), color = MiuixTheme.colorScheme.onSurface)
                            }
                        }
                        if (item.alt.isNotBlank()) {
                            Text(item.alt, Modifier.padding(vertical = 4.dp), color = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                }
                if (rowItems.size == 1 && gallery.items.size > 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    val selected = previewIndex
    val bitmap = (selected?.let { states[it] } as? GalleryImageState.Ready)?.bitmap
    if (selected != null && bitmap != null) {
        Dialog(onDismissRequest = { previewIndex = null; fileActionFailed = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).padding(16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    UiCoreTextButton(text = stringResource(R.string.markdown_gallery_save), onClick = {
                        if (pendingSave == null) {
                            fileActionFailed = false
                            pendingSave = bitmap
                            runCatching { saveLauncher.launch("image.jpg") }.onFailure {
                                pendingSave = null
                                fileActionFailed = true
                            }
                        }
                    })
                    UiCoreTextButton(text = stringResource(R.string.markdown_gallery_share), onClick = {
                        scope.launch { fileActionFailed = !shareGalleryImage(context, bitmap) }
                    })
                    UiCoreTextButton(text = stringResource(R.string.markdown_gallery_close_preview), onClick = {
                        previewIndex = null; fileActionFailed = false
                    })
                }
                if (fileActionFailed) Text(stringResource(R.string.markdown_gallery_file_error))
                Image(remember(bitmap) { bitmap.asImageBitmap() },
                    contentDescription = gallery.items[selected].alt,
                    modifier = Modifier.fillMaxWidth().weight(1f), contentScale = ContentScale.Fit)
            }
        }
    }
}

private suspend fun shareGalleryImage(context: Context, bitmap: Bitmap): Boolean = runCatching {
    val uri = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "shared_images/markdown_gallery").apply { mkdirs() }
        directory.listFiles()?.filter { it.isFile && it.name.startsWith("shared-") }
            ?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
        val file = File.createTempFile("shared-", ".jpg", directory)
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }
    context.startActivity(imageShareChooser(uri, "image/jpeg", context.getString(R.string.markdown_gallery_share)))
}.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.isSuccess

private val galleryDecodeDispatcher = Dispatchers.IO.limitedParallelism(2)

private val galleryMemory = object : android.util.LruCache<String, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount.coerceAtLeast(1)
}

private suspend fun readGalleryCache(cache: MarkdownGalleryDiskCache, key: String): Bitmap? =
    withContext(galleryDecodeDispatcher) {
        galleryMemory.get(key) ?: galleryResult { cache.read(key, ::decodeGalleryImage) }
            ?.also { galleryMemory.put(key, it) }
    }

private suspend fun loadGalleryImage(
    context: Context,
    uri: Uri?,
    address: String,
    cache: MarkdownGalleryDiskCache,
    cacheKey: String?,
): Bitmap? = withContext(galleryDecodeDispatcher) {
    galleryResult {
        val bytes = if (uri == null) fetchGalleryImage(address) else {
            require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
            context.contentResolver.openInputStream(uri)?.use { it.readNBytes(maxGalleryBytes + 1) }
        } ?: return@galleryResult null
        val bitmap = decodeGalleryImage(bytes) ?: return@galleryResult null
        // A cache write failure must not turn a successful explicit load into a UI error.
        if (cacheKey != null) {
            galleryMemory.put(cacheKey, bitmap)
            galleryResult { cache.write(cacheKey, bytes) }
        }
        bitmap
    }
}

private inline fun <T> galleryResult(block: () -> T): T? = runCatching(block)
    .onFailure { if (it is CancellationException) throw it }
    .getOrNull()

private fun decodeGalleryImage(bytes: ByteArray): Bitmap? {
    if (bytes.size !in 1..maxGalleryBytes) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..16_384 || bounds.outHeight !in 1..16_384) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal val galleryHttp by lazy {
    OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(MarkdownGalleryRedirects)
        .proxy(Proxy.NO_PROXY)
        .dns(Dns { host ->
            // Validate the addresses actually returned to the connector, not a separate DNS lookup.
            Dns.SYSTEM.lookup(host).also { addresses ->
                if (addresses.isEmpty() || addresses.any { !galleryPublicAddress(it) }) {
                    throw UnknownHostException("Gallery requires a public address")
                }
            }
        })
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
}

private fun galleryPublicAddress(address: InetAddress): Boolean {
    val bytes = address.address.map { it.toInt() and 255 }
    val a = bytes[0]
    val b = bytes[1]
    val c = bytes[2]
    if (bytes.size == 16) {
        // Global unicast only; omit tunneling and special-purpose prefixes.
        return a in 0x20..0x3f && !(a == 0x20 && b == 0x02) &&
            !(a == 0x20 && b == 0x01 && c < 0x20) &&
            !(a == 0x20 && b == 0x01 && c == 0x0d && bytes[3] == 0xb8) &&
            !(a == 0x3f && b == 0xff)
    }
    return a in 1..223 && a !in setOf(10, 127) &&
        !(a == 100 && b in 64..127) && !(a == 169 && b == 254) && !(a == 172 && b in 16..31) &&
        !(a == 192 && (b == 168 || (b == 0 && c in setOf(0, 2)) || (b == 88 && c == 99))) &&
        !(a == 198 && (b in 18..19 || (b == 51 && c == 100))) && !(a == 203 && b == 0 && c == 113)
}

private fun fetchGalleryImage(address: String): ByteArray {
    val request = Request.Builder().url(address).header("Accept", "image/*").build()
    require(request.url.isHttps)
    return galleryHttp.newCall(request).execute().use { response ->
        require(response.code == 200)
        val body = response.body
        require(body.contentType()?.type == "image" && body.contentLength() <= maxGalleryBytes)
        body.byteStream().readNBytes(maxGalleryBytes + 1)
    }
}
