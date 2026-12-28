package io.github.mangi.eta.agent.voice

internal enum class VoiceBinding { UNTRUSTED, EMPTY, CONFIGURED }

// Never coalesce a missing, unreadable or malformed value into the explicit empty string.
internal fun voiceBinding(held: Boolean, assistant: String?, service: String?, full: String, short: String): VoiceBinding {
    fun eta(value: String?) = value == full || value == short
    return when {
        !held || !eta(assistant) -> VoiceBinding.UNTRUSTED
        service == "" -> VoiceBinding.EMPTY
        eta(service) -> VoiceBinding.CONFIGURED
        else -> VoiceBinding.UNTRUSTED
    }
}

internal class BindingBudget {
    private val attempts = ArrayDeque<Long>()

    @Synchronized fun take(now: Long): Boolean {
        while (attempts.isNotEmpty() && now - attempts.first() >= 600_000L) attempts.removeFirst()
        if (attempts.size >= 3 || attempts.lastOrNull()?.let { now - it < 15_000L } == true) return false
        attempts.addLast(now)
        return true
    }
}

internal suspend fun verifyVoiceBinding(
    read: () -> VoiceBinding,
    repair: () -> Unit,
    ready: suspend () -> Boolean,
    pause: suspend () -> Unit,
): Boolean {
    when (read()) {
        VoiceBinding.UNTRUSTED -> return false
        VoiceBinding.CONFIGURED -> Unit
        VoiceBinding.EMPTY -> {
            pause() // let an in-progress assistant change settle
            when (read()) {
                VoiceBinding.UNTRUSTED -> return false
                VoiceBinding.EMPTY -> repair()
                VoiceBinding.CONFIGURED -> Unit
            }
        }
    }
    repeat(8) { index ->
        when (read()) {
            VoiceBinding.UNTRUSTED -> return false
            VoiceBinding.CONFIGURED -> if (ready()) return read() == VoiceBinding.CONFIGURED
            VoiceBinding.EMPTY -> Unit
        }
        if (index < 7) pause()
    }
    return false
}

internal enum class WakeBinding { READY, UNCONFIRMED, BLOCKED }

// Only a timed-out probe of an already configured binding permits best-effort dispatch.
internal suspend fun checkWakeBinding(
    read: () -> VoiceBinding,
    probe: suspend () -> Boolean?,
    recover: suspend () -> Boolean,
): WakeBinding {
    when (read()) {
        VoiceBinding.UNTRUSTED -> return WakeBinding.BLOCKED
        VoiceBinding.EMPTY -> Unit // Recovery must receive a real acknowledgement.
        VoiceBinding.CONFIGURED -> {
            val acknowledged = probe()
            if (read() != VoiceBinding.CONFIGURED) return WakeBinding.BLOCKED
            if (acknowledged == null) return WakeBinding.UNCONFIRMED
            if (acknowledged) return WakeBinding.READY
        }
    }
    return if (recover()) WakeBinding.READY else WakeBinding.BLOCKED
}
