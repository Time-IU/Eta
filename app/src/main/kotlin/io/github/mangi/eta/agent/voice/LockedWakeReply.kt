package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Main-thread, one attempt per locked entry, including skipped or failed playback. */
internal class LockedWakeReply(private val timeoutMs: Long = 3_100L) {
    var started = false
        private set
    private var pending: WakeCaptureGuard? = null

    fun revoked() = pending?.invoke() == false

    suspend fun prepare(
        enabled: () -> Boolean,
        allowed: () -> Boolean,
        speak: suspend (() -> Boolean) -> Unit,
        drain: suspend () -> Unit,
    ): Boolean {
        if (started) return false
        started = true
        currentCoroutineContext().ensureActive()
        if (!allowed()) return false
        val playback = enabled()
        val guard = WakeCaptureGuard { allowed() && (!playback || enabled()) }
        pending = guard
        try {
            if (playback) withTimeoutOrNull(timeoutMs) {
                if (!guard()) return@withTimeoutOrNull
                try {
                    speak(guard)
                } catch (_: CancellationException) {
                    // Focus loss can stop just TTS. Never swallow timeout or entry cancellation.
                    currentCoroutineContext().ensureActive()
                } catch (_: Exception) {
                    // Offline TTS or audio focus unavailable: keep local recognition usable.
                }
            }
            currentCoroutineContext().ensureActive()
            if (!guard()) return false
            drain()
            currentCoroutineContext().ensureActive()
            return guard()
        } finally {
            pending = null
        }
    }
}
