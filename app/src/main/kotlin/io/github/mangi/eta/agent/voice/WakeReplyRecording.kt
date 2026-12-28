package io.github.mangi.eta.agent.voice

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible

internal object WakeReplyRecording {
    private const val AUTHORITY = "com.android.externalstorage.documents"
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private const val KEY = "uri"
    private const val DIGEST = "sha256"
    private const val OWNS_GRANT = "owns_grant"
    const val DRAIN_MS = 160L

    @Volatile private var drainUntilMs = 0L
    fun suppressesWakeDetection(): Boolean = SystemClock.elapsedRealtime() < drainUntilMs

    data class Selection(val uri: Uri, val digest: String)

    private fun prefs(context: Context) = context.getSharedPreferences("eta_wake_reply", Context.MODE_PRIVATE)

    fun builtinEnabled(context: Context): Boolean = prefs(context).getBoolean("builtin_enabled", true)

    fun setBuiltinEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("builtin_enabled", enabled).apply()
        EtaAssistantOverlayService.cancelActiveWakeReply()
    }

    suspend fun speakBuiltin(
        context: Context, text: String, beforeFocus: () -> Unit, afterFocus: () -> Unit,
        allowed: () -> Boolean,
    ) {
        if (!allowed() || SpeechAudioLease.isInUse() ||
            context.getSystemService(AudioManager::class.java)?.mode != AudioManager.MODE_NORMAL
        ) return
        val speech = SystemSpeechPlayback(context)
        val lease = SpeechAudioLease(context) { speech.close() }
        var foreground = false
        try {
            lease.acquire(playback = true) { beforeFocus(); foreground = true }
            if (allowed()) speech.play(text, io.github.mangi.eta.data.model.SystemTtsConfig(), "zh-CN",
                onStart = { drainUntilMs = SystemClock.elapsedRealtime() + DRAIN_MS },
                playbackAllowed = allowed,
            )
        } finally {
            speech.close()
            drainUntilMs = SystemClock.elapsedRealtime() + DRAIN_MS
            runCatching { lease.close() }
            if (foreground) afterFocus()
        }
    }

    fun selected(context: Context): Selection? {
        val values = prefs(context).all
        val uri = values[KEY] as? String ?: return null
        val digest = values[DIGEST] as? String ?: return null
        return Selection(Uri.parse(uri), digest)
    }

    fun hasReadGrant(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }.getOrDefault(false)

    // EXTRA_LOCAL_ONLY is advisory. Reject cloud, Downloads virtual documents, tree and other
    // provider URIs before opening anything; accept only the system's internal shared storage.
    private fun isLocal(context: Context, uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.encodedAuthority != AUTHORITY ||
            uri.encodedQuery != null || uri.encodedFragment != null || uri.pathSegments.size != 2 ||
            !DocumentsContract.isDocumentUri(context, uri)
        ) return false
        val id = DocumentsContract.getDocumentId(uri)
        if (!id.startsWith("primary:") || id.removePrefix("primary:").split('/').any {
                it.isEmpty() || it == "." || it == ".." || '\u0000' in it
            }) return false
        val provider = context.packageManager.resolveContentProvider(AUTHORITY, 0) ?: return false
        return provider.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    private fun <T> read(
        context: Context, uri: Uri, block: (DataInputStream, WakeReplyWav.Format, ByteArray) -> T,
    ): T? {
        if (!isLocal(context, uri)) return null
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
        return DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(descriptor)).use { input ->
            val stat = Os.fstat(descriptor.fileDescriptor)
            if (!OsConstants.S_ISREG(stat.st_mode) ||
                stat.st_size !in (WakeReplyWav.HEADER_BYTES + 2L)..WakeReplyWav.MAX_FILE_BYTES.toLong()
            ) return null
            val header = ByteArray(WakeReplyWav.HEADER_BYTES).also(input::readFully)
            val format = WakeReplyWav.parse(header, stat.st_size) ?: return null
            val value = block(input, format, header)
            if (input.read() == -1) value else null
        }
    }

    private fun digest(header: ByteArray, pcm: ByteArray): String = MessageDigest.getInstance("SHA-256").run {
        update(header)
        digest(pcm).joinToString("") { "%02x".format(it) }
    }

    suspend fun validate(context: Context, uri: Uri): Selection? = onFileThread {
        if (context.checkUriPermission(uri, Process.myPid(), Process.myUid(), READ) != PackageManager.PERMISSION_GRANTED) null
        else read(context, uri) { input, format, header ->
            Selection(uri, digest(header, ByteArray(format.pcmBytes).also(input::readFully)))
        }
    }

    // Main thread: persist only a validated, explicitly selected document. Retain the old
    // selection on cancel or error. Keep the fingerprint, not a copy of the recording.
    fun select(context: Context, value: Selection): Boolean {
        val old = selected(context)
        val prefs = prefs(context)
        val ownedOldGrant = prefs.getBoolean(OWNS_GRANT, false)
        val ownsGrant = (old?.uri == value.uri && ownedOldGrant) || !hasReadGrant(context, value.uri)
        if (!runCatching { context.contentResolver.takePersistableUriPermission(value.uri, READ) }.isSuccess) return false
        prefs.edit().putString(KEY, value.uri.toString()).putString(DIGEST, value.digest)
            .putBoolean(OWNS_GRANT, ownsGrant).apply()
        if (old != value) EtaAssistantOverlayService.cancelActiveWakeReply()
        if (ownedOldGrant && old != null && old.uri != value.uri) release(context, old.uri)
        return true
    }

    fun remove(context: Context) {
        val old = selected(context) ?: return
        val prefs = prefs(context)
        val ownsGrant = prefs.getBoolean(OWNS_GRANT, false)
        prefs.edit().remove(KEY).remove(DIGEST).remove(OWNS_GRANT).apply()
        EtaAssistantOverlayService.cancelActiveWakeReply()
        if (ownsGrant) release(context, old.uri)
    }

    private fun release(context: Context, uri: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, READ) }
    }

    class Clip(val format: WakeReplyWav.Format, val pcm: ShortArray)

    suspend fun load(context: Context, value: Selection): Clip? = onFileThread {
        if (selected(context) != value || !hasReadGrant(context, value.uri)) null
        else read(context, value.uri) { input, format, header ->
            val bytes = ByteArray(format.pcmBytes).also(input::readFully)
            if (digest(header, bytes) != value.digest) null
            else Clip(format, ShortArray(format.frames).also {
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
            })
        }
    }

    private suspend fun <T> onFileThread(block: () -> T?): T? = try {
        runInterruptible(Dispatchers.IO, block)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    // Main thread. Ownership and immediate cleanup stay with the entry job, never with file IO.
    suspend fun play(context: Context, clip: Clip, allowed: () -> Boolean) {
        if (!allowed() || SpeechAudioLease.isInUse() ||
            context.getSystemService(AudioManager::class.java)?.mode != AudioManager.MODE_NORMAL
        ) return
        val interrupted = AtomicBoolean()
        val lease = SpeechAudioLease(context) { interrupted.set(true) }
        var output: AudioTrack? = null
        var started = false
        try {
            lease.acquire(playback = true)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(clip.format.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(clip.format.pcmBytes)
                .build().also { output = it }
            if (track.write(clip.pcm, 0, clip.pcm.size) != clip.pcm.size || interrupted.get() || !allowed()) return
            track.play()
            started = true
            while (!interrupted.get() && allowed() && track.playbackHeadPosition < clip.format.frames) delay(40)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Invalidated file/audio route or unavailable focus is silent, never a different clip.
        } finally {
            output?.let { track ->
                runCatching { track.pause() }
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            if (started) drainUntilMs = SystemClock.elapsedRealtime() + DRAIN_MS
            runCatching { lease.close() }
        }
    }
}
