package io.github.mangi.eta.agent.voice

/** One launch, monotonic timestamps. Sleep pauses never extend the launch budget. */
internal class LockedWakeStartup(private val createdAt: Long) {
    enum class Decision { WAIT, LOCAL, OVERLAY, TIMEOUT, LOST_FOREGROUND, REVOKED }

    private var readySince: Long? = null
    private var stable = false

    fun evaluate(
        now: Long, resumed: Boolean, focused: Boolean, interactive: Boolean,
        authorized: Boolean, keyguardLocked: Boolean, deviceLocked: Boolean,
    ): Decision {
        if (!authorized) return Decision.REVOKED
        if (!stable && now - createdAt >= 2_500L) return Decision.TIMEOUT
        if (!resumed || !focused || !interactive) {
            readySince = null
            return if (stable) Decision.LOST_FOREGROUND else Decision.WAIT
        }
        val since = readySince ?: now.also { readySince = it }
        if (now - since < 150L) return Decision.WAIT
        stable = true
        return if (keyguardLocked || deviceLocked) Decision.LOCAL else Decision.OVERLAY
    }
}
