package io.github.mangi.eta.agent.voice

internal object LockedTimerSchedule {
    enum class Outcome { STARTED, DENIED, PERMISSION, UNKNOWN }

    fun once(durationSeconds: Int, elapsed: () -> Long, authorize: () -> Boolean, submit: (Long) -> Unit): Outcome {
        if (durationSeconds !in 1..LockedWakeClockCommand.MAX_TIMER_SECONDS || !authorize()) return Outcome.DENIED
        val deadline = elapsed() + durationSeconds * 1_000L
        return try {
            submit(deadline)
            Outcome.STARTED
        } catch (_: SecurityException) {
            Outcome.PERMISSION
        } catch (_: RuntimeException) {
            // The service may have accepted the request; no fallback and no retry.
            Outcome.UNKNOWN
        }
    }
}
