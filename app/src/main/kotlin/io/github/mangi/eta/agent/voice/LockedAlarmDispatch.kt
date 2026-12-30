package io.github.mangi.eta.agent.voice

import java.time.ZonedDateTime

/** The Android public alarm contract only accepts hours and minutes, not an arbitrary date. */
internal object LockedAlarmDispatch {
    enum class Result { SENT, NO_HANDLER, DUPLICATE, DENIED, TIME_CHANGED, UNKNOWN }

    fun target(command: LockedWakeClockCommand.Alarm, dayOffset: Int?, now: ZonedDateTime): ZonedDateTime? {
        if (command.explicitDay != (dayOffset != null)) return null
        val next = command.nextOccurrence(now) ?: return null
        if (dayOffset == null) return next
        return next.takeIf { dayOffset in 0..1 && it.toLocalDate() == now.toLocalDate().plusDays(dayOffset.toLong()) }
    }

    // Only after a definite pre-submission failure. Dispatch ≠ confirmation; there is no retry.
    fun send(
        preSubmission: Boolean, hasHandler: Boolean, duplicate: Boolean, stillCurrent: () -> Boolean,
        authorize: () -> Boolean, launch: () -> Unit,
    ): Result {
        if (!preSubmission) return Result.DENIED
        if (!hasHandler) return Result.NO_HANDLER
        if (duplicate) return Result.DUPLICATE
        if (!stillCurrent()) return Result.TIME_CHANGED
        if (!authorize()) return Result.DENIED
        return try { launch(); Result.SENT } catch (_: RuntimeException) { Result.UNKNOWN }
    }
}
