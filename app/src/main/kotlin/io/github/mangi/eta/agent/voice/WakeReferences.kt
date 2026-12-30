package io.github.mangi.eta.agent.voice

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.UUID

internal const val EXTRA_WAKE_REFERENCE = "io.github.mangi.eta.extra.WAKE_REFERENCE"
internal const val WAKE_REFERENCE_TTL_MS = 12_000L

/** Acoustic hint only, never authorization. The successful consumer must clear in finally. */
internal class WakeReference(val embedding: FloatArray, rms: Double) {
    var rms: Double = rms
        private set

    fun clear() {
        embedding.fill(0f)
        rms = 0.0
    }
}

internal class WakeReferenceCache(private val clock: () -> Long) {
    private class Entry(val token: String, val revision: Long, val expires: Long, val value: WakeReference)
    private var pending: Entry? = null

    @Synchronized fun offer(reference: WakeReference, revision: Long): String {
        val token = UUID.randomUUID().toString()
        pending?.value?.clear()
        pending = Entry(token, revision, clock() + WAKE_REFERENCE_TTL_MS, reference)
        return token
    }

    @Synchronized fun discard(token: String) {
        if (pending?.token != token) return
        pending?.value?.clear()
        pending = null
    }

    @Synchronized fun take(token: String?, revision: Long): WakeReference? {
        val entry = pending ?: return null
        if (clock() >= entry.expires) {
            discard(entry.token)
            return null
        }
        if (entry.token != token) return null
        pending = null
        if (revision == entry.revision) return entry.value
        entry.value.clear()
        return null
    }
}

internal object WakeReferences {
    private val cache = WakeReferenceCache(SystemClock::elapsedRealtime)
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    fun offer(reference: WakeReference, revision: Long): String {
        val token = cache.offer(reference, revision)
        if (!handler.postDelayed({ cache.discard(token) }, WAKE_REFERENCE_TTL_MS)) cache.discard(token)
        return token
    }

    fun discard(token: String) = cache.discard(token)
    fun take(token: String?, revision: Long): WakeReference? = cache.take(token, revision)
}
