package io.github.mangi.eta.agent.voice

import java.time.ZonedDateTime

internal class LockedWakeAlarmHandoff(
    private val command: LockedWakeClockCommand.Alarm,
    private val planned: ZonedDateTime,
) {
    enum class Decision { WAIT, STOP, TIME_CHANGED, OPEN }

    private var consumed = false

    fun matchesPreview(now: ZonedDateTime): Boolean = !command.explicitDay && command.nextOccurrence(now) == planned

    fun afterUnlock(now: ZonedDateTime, valid: Boolean, dismissed: Boolean, focused: Boolean, locked: Boolean): Decision {
        val decision = when {
            consumed || !valid -> Decision.STOP
            !matchesPreview(now) -> Decision.TIME_CHANGED
            !dismissed || !focused -> Decision.WAIT
            locked -> Decision.STOP
            else -> Decision.OPEN
        }
        if (decision != Decision.WAIT) consumed = true
        return decision
    }
}
