package io.github.mangi.eta.agent.voice

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class LockedAlarmDispatchTest {
    @Test fun explicitDayOnlyWhenItIsPreciselyTheNextOccurrence() {
        val now = ZonedDateTime.parse("2026-12-29T20:00:00+08:00[Asia/Shanghai]")
        fun plan(s: String, at: ZonedDateTime) = LockedWakeClockCommand.recognize(s).let {
            LockedAlarmDispatch.target(it.command as LockedWakeClockCommand.Alarm, it.dayOffset, at)
        }
        assertEquals(now.plusMinutes(30), plan("定个闹钟20:30", now))
        assertEquals(now.plusHours(11), plan("定个明早七点的闹钟", now))
        assertNull(plan("定个明早七点的闹钟", now.withHour(6)))
        assertNull(plan("设个今晚七点的闹钟", now))
        assertNull(plan("set an alarm for tomorrow at 21:00", now))
    }

    @Test fun nonFilteredIsNotFallbackForVerificationFailure() {
        val skill = LockedWriteSkill.TODO
        val on = LockedWriteRevision(1, mapOf(skill to 1L))
        val off = on.copy(filtered = false)
        assertTrue(LockedWritePermit(off, null, skill).take(off, true) { true })
        assertFalse(LockedWritePermit(on, null, skill).take(on, true) { true })
        assertFalse(LockedWritePermit(on, 1, skill).take(off, true) { true })
        assertFalse(LockedWritePermit(off, null, skill).take(on, true) { true })
    }

    @Test fun resultUncertaintyNeverReplaysAndInvalidCasesDoNotDispatch() {
        val skill = LockedWriteSkill.ALARM
        val on = LockedWriteRevision(7, mapOf(skill to 1L))
        val permit = LockedWritePermit(on, 7, skill)
        var sends = 0
        fun send(pre: Boolean = true, handler: Boolean = true, duplicate: Boolean = false, valid: Boolean = true) =
            LockedAlarmDispatch.send(pre, handler, duplicate, { valid }, { permit.take(on, true) { true } }) {
                sends++
                throw IllegalStateException()
            }
        assertEquals(LockedAlarmDispatch.Result.DENIED, send(pre = false))
        assertEquals(LockedAlarmDispatch.Result.NO_HANDLER, send(handler = false))
        assertEquals(LockedAlarmDispatch.Result.DUPLICATE, send(duplicate = true))
        assertEquals(LockedAlarmDispatch.Result.TIME_CHANGED, send(valid = false))
        assertEquals(0, sends)
        assertEquals(LockedAlarmDispatch.Result.UNKNOWN, send())
        assertEquals(LockedAlarmDispatch.Result.DENIED, send())
        assertEquals(1, sends)
    }
}
