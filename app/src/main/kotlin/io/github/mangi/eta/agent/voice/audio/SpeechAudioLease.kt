package io.github.mangi.eta.agent.voice.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AppStrings
import java.io.Closeable
import kotlinx.coroutines.CancellationException

/**
 * 所有入口共用进程内租约；仅明确请求时才使用系统音频焦点。
 * [interruptOnScreenOff] 为 false 时锁屏不打断：聊天朗读需要在锁屏和后台继续，
 * 录音与助手浮窗仍随熄屏结束。
 */
internal class SpeechAudioLease(
    private val context: Context,
    private val interruptOnScreenOff: Boolean = true,
    private val interrupt: () -> Unit,
) : Closeable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private var wakeLock: PowerManager.WakeLock? = null
    private val focus = transientFocus { change -> if (change < 0 && current === this) interrupt() }
    private var lockedCommandFocus: AudioFocusRequest? = null

    private fun transientFocus(listener: AudioManager.OnAudioFocusChangeListener) =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener(listener, Handler(Looper.getMainLooper()))
            .build()
    private var registered = false
    private var focused = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Recording retains its explicit interrupt policy; playback may opt into continuation.
            if (intent.action == Intent.ACTION_SCREEN_OFF && !interruptOnScreenOff) return
            if (current === this@SpeechAudioLease) interrupt()
        }
    }

    fun acquire(playback: Boolean, beforeFocus: () -> Unit = {}) {
        current?.interrupt?.invoke()
        current = this
        try {
            context.registerReceiver(receiver, IntentFilter().apply {
                addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                if (interruptOnScreenOff) addAction(Intent.ACTION_SCREEN_OFF)
            }, Context.RECEIVER_NOT_EXPORTED)
            registered = true
            // 熄屏后网络合成与播放仍要跑：短时持一把 partial wakelock，超时自释避免漏电。
            if (wakeLock == null) {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eta:speech").apply {
                    setReferenceCounted(false)
                    runCatching { acquire(WAKE_LOCK_TIMEOUT_MS) }
                }
            }
            if (playback) requestPlaybackFocus(beforeFocus)
        } catch (error: RuntimeException) {
            close()
            throw error
        }
    }

    fun requestPlaybackFocus(beforeFocus: () -> Unit = {}) {
        if (current !== this) throw CancellationException("Speech owner replaced")
        beforeFocus()
        focused = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focused) {
            throw SpeechFailure(
                SpeechErrorCode.AUDIO,
                AppStrings.get(R.string.voice_i18n_audio_focus_unavailable, "当前无法获得音频焦点，请稍后重试"),
            )
        }
    }

    /** Best effort: denial must not change locked-command recognition or verification. Main-thread only. */
    suspend fun withLockedCommandFocus(record: suspend () -> Unit) {
        if (current !== this) throw CancellationException("Speech owner replaced")
        val mediaActive = try {
            manager.isMusicActive
        } catch (_: RuntimeException) {
            null
        }
        if (mediaActive != true) {
            AndroidAgentLogger.info("Eta locked command audio media=${if (mediaActive == false) "inactive" else "unknown"}")
            record()
            return
        }

        // A distinct request and listener per capture: queued callbacks cannot outlive the grant.
        lateinit var request: AudioFocusRequest
        request = transientFocus { change ->
            if (change < 0 && current === this && lockedCommandFocus === request) {
                AndroidAgentLogger.info("Eta locked command audio focus=lost")
                interrupt()
            }
        }
        val granted = try {
            manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } catch (_: RuntimeException) {
            false
        }
        if (granted) lockedCommandFocus = request else abandonLockedCommandFocus(request)
        AndroidAgentLogger.info("Eta locked command audio media=active focus=${if (granted) "granted" else "denied"}")
        try {
            record()
        } finally {
            if (lockedCommandFocus === request) releaseLockedCommandFocus()
        }
    }

    private fun releaseLockedCommandFocus() {
        val request = lockedCommandFocus ?: return
        lockedCommandFocus = null
        abandonLockedCommandFocus(request)
    }

    private fun abandonLockedCommandFocus(request: AudioFocusRequest) {
        try {
            manager.abandonAudioFocusRequest(request)
        } catch (_: RuntimeException) {
            AndroidAgentLogger.warn("Eta locked command audio focus=abandon_failed")
        }
    }

    override fun close() {
        releaseLockedCommandFocus()
        wakeLock?.let { if (it.isHeld) runCatching { it.release() } }
        wakeLock = null
        if (registered) context.unregisterReceiver(receiver)
        registered = false
        if (focused) manager.abandonAudioFocusRequest(focus)
        focused = false
        if (current === this) current = null
    }

    companion object {
        @Volatile private var current: SpeechAudioLease? = null
        internal fun isInUse() = current != null
        private const val WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1000L
    }
}
