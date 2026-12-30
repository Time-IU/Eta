package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.LockedWakeAlarmHandoff.Decision
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class LockedWakeAlarmHandoffTest {
    private val before = ZonedDateTime.parse("2026-12-29T07:00:00+08:00[Asia/Shanghai]")
    private val planned = ZonedDateTime.parse("2026-12-29T07:30:00+08:00[Asia/Shanghai]")
    private fun handoff(explicitDay: Boolean = false) =
        LockedWakeAlarmHandoff(LockedWakeClockCommand.Alarm(LocalTime.of(7, 30), explicitDay), planned)

    @Test fun requiresUnlockAndForegroundAndCanOpenOnlyOnce() {
        val exit = handoff()
        assertEquals(Decision.WAIT, exit.afterUnlock(before, valid = true, dismissed = false, focused = true, locked = false))
        assertEquals(Decision.WAIT, exit.afterUnlock(before, valid = true, dismissed = true, focused = false, locked = false))
        assertEquals(Decision.OPEN, exit.afterUnlock(before, valid = true, dismissed = true, focused = true, locked = false))
        assertEquals(Decision.STOP, exit.afterUnlock(before, valid = true, dismissed = true, focused = true, locked = false))
    }

    @Test fun relockOrRevocationCannotBeReplayed() {
        for ((valid, locked) in listOf(false to false, true to true)) {
            val exit = handoff()
            assertEquals(Decision.STOP, exit.afterUnlock(before, valid, dismissed = true, focused = true, locked))
            assertEquals(Decision.STOP, exit.afterUnlock(before, valid = true, dismissed = true, focused = true, locked = false))
        }
    }

    @Test fun refusesChangedOccurrenceEvenIfFocusReturns() {
        for (changed in listOf(planned.minusSeconds(3), planned.plusSeconds(1), before.withZoneSameInstant(java.time.ZoneOffset.UTC))) {
            val exit = handoff()
            assertEquals(Decision.TIME_CHANGED, exit.afterUnlock(changed, valid = true, dismissed = true, focused = false, locked = false))
            assertEquals(Decision.STOP, exit.afterUnlock(before, valid = true, dismissed = true, focused = true, locked = false))
        }
    }

    @Test fun rejectsDateSpecificRequest() {
        assertEquals(Decision.TIME_CHANGED, handoff(explicitDay = true).afterUnlock(
            before, valid = true, dismissed = true, focused = true, locked = false,
        ))
    }
}
