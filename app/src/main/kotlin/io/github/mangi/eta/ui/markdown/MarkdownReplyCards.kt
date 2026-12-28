package io.github.mangi.eta.ui.markdown

import android.content.Intent
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.UiCoreTextButton
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun RenderReplyCard(choice: Boolean, source: String): Boolean {
    if (choice) {
        val draft = LocalChatRichReplyDraft.current ?: return false
        val card = remember(source) { parseMarkdownChoice(source) } ?: return false
        MarkdownRichReplyCard(
            title = card.title ?: stringResource(R.string.reply_choice),
            label = stringResource(R.string.chat_rich_reply_add_to_draft),
        ) {
            card.options.forEach { option ->
                MarkdownRichReplyAction(option, modifier = Modifier.fillMaxWidth()) { draft(option) }
            }
        }
    } else {
        val video = remember(source) { parseMarkdownVideo(source) } ?: return false
        VideoReplyCard(video)
    }
    return true
}

@Composable
private fun VideoReplyCard(video: MarkdownVideo) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) playing = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    MarkdownRichReplyCard(title = video.title ?: stringResource(R.string.reply_video), label = video.host) {
        if (playing) {
            LocalVideoPlayer(video) { playing = false; failed = true }
        }
        MarkdownRichReplyActions {
            val action = when {
                playing -> R.string.reply_video_stop
                failed -> R.string.reply_video_retry
                else -> R.string.reply_video_play
            }
            UiCoreTextButton(stringResource(action), onClick = { failed = false; playing = !playing })
            UiCoreTextButton(stringResource(R.string.reply_video_external), onClick = {
                playing = false
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(video.address)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                failed = runCatching { context.startActivity(intent) }.isFailure
            })
        }
    }
}

private const val MAX_VIDEO_BYTES = 48L * 1024 * 1024

// The complete file must arrive before playback. Preserve the gallery DNS and redirect policy.
internal val videoHttp by lazy {
    galleryHttp.newBuilder()
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()
}

/** Never pass untrusted network URLs or playlists to the system player. Reuse the public HTTPS client. */
@Composable
private fun LocalVideoPlayer(video: MarkdownVideo, onError: () -> Unit) {
    val cacheDir = LocalContext.current.cacheDir
    var path by remember { mutableStateOf<String?>(null) }
    val call = remember(video) {
        videoHttp.newCall(Request.Builder().url(video.address).header("Accept", "video/mp4,video/webm").build())
    }
    DisposableEffect(call) { onDispose { call.cancel() } }
    LaunchedEffect(call) {
        var temp: File? = null
        try {
            path = withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    require(response.code == 200)
                    val body = response.body
                    require(body.contentType()?.let { it.type == "video" && it.subtype in setOf("mp4", "webm") } == true)
                    require(body.contentLength() <= MAX_VIDEO_BYTES)
                    val file = File.createTempFile("eta-video-", ".media", cacheDir)
                    temp = file
                    body.byteStream().use { input ->
                        file.outputStream().use { output ->
                            val header = input.readNBytes(12)
                            require(header.size == 12 && (header.decodeToString(4, 8) == "ftyp" ||
                                header.take(4).map { it.toInt() and 255 } == listOf(26, 69, 223, 163)))
                            output.write(header)
                            val buffer = ByteArray(32768)
                            var total = 12L
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= MAX_VIDEO_BYTES)
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    file.absolutePath
                }
            }
            awaitCancellation()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            ensureActive()
            onError()
        } finally {
            temp?.delete()
        }
    }
    val local = path
    if (local == null) {
        Text(stringResource(R.string.reply_video_loading))
    } else {
        AndroidView(
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            factory = { context ->
                VideoView(context).apply {
                    setMediaController(MediaController(context))
                    setOnErrorListener { _, _, _ -> onError(); true }
                    setVideoPath(local)
                    start()
                }
            },
            onReset = null,
            onRelease = { it.setOnErrorListener(null); it.stopPlayback() },
        )
    }
}
