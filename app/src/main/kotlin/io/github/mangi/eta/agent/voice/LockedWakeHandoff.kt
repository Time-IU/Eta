package io.github.mangi.eta.agent.voice

/** Main-process, main-thread only. A mismatched request cannot consume a newer entry. */
internal class LockedWakeHandoff(
    private val now: () -> Long,
    private val ttlMs: Long = 3_000L,
) {
    private class Entry(val token: String, val text: String, val deadline: Long)
    private var pending: Entry? = null

    fun offer(token: String, text: String) {
        pending = Entry(token, text, now() + ttlMs)
    }

    fun clear(token: String) {
        if (pending?.token == token) pending = null
    }

    fun take(token: String, allowed: Boolean): String? {
        val entry = pending?.takeIf { it.token == token } ?: return null
        pending = null
        return entry.text.takeIf { allowed && now() < entry.deadline }
    }
}

internal fun permitsLockedWakeRecognition(
    always: Boolean, authorized: Boolean, foreground: Boolean, interactive: Boolean,
    keyguardLocked: Boolean, deviceLocked: Boolean, recognitionEnabled: Boolean, local: Boolean,
) = always && authorized && foreground && interactive && (keyguardLocked || deviceLocked) && recognitionEnabled && local
