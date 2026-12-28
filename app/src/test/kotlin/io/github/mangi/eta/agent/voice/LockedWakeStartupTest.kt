package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.LockedWakeStartup.Decision.*
import org.junit.Assert.assertEquals
import org.junit.Test

class LockedWakeStartupTest {
    private fun LockedWakeStartup.tick(
        ms: Long, resumed: Boolean = true, focus: Boolean = true, awake: Boolean = true,
        authorized: Boolean = true, keyguard: Boolean = true, locked: Boolean = false,
    ) = evaluate(ms, resumed, focus, awake, authorized, keyguard, locked)

    @Test fun `ColorOS pauses before first frame then wakes with trusted watch`() {
        for (pause in listOf(40L, 60L)) with(LockedWakeStartup(0)) {
            assertEquals(WAIT, tick(0, focus = false, awake = false))
            assertEquals(WAIT, tick(pause, resumed = false, focus = false, awake = false))
            assertEquals(WAIT, tick(400, resumed = false))
            assertEquals(WAIT, tick(700, focus = false))
            assertEquals(WAIT, tick(800))
            assertEquals(WAIT, tick(949))
            assertEquals(LOCAL, tick(950))
            assertEquals(LOST_FOREGROUND, tick(960, resumed = false))
        }
    }

    @Test fun `brief focus does not count across sleep and only full unlock routes overlay`() {
        val gate = LockedWakeStartup(0)
        assertEquals(WAIT, gate.tick(0))
        assertEquals(WAIT, gate.tick(60, awake = false))
        assertEquals(WAIT, gate.tick(300, keyguard = false))
        assertEquals(LOCAL, gate.tick(450, keyguard = false, locked = true))
        assertEquals(OVERLAY, gate.tick(500, keyguard = false))
        assertEquals(LOST_FOREGROUND, gate.tick(510, awake = false))
    }

    @Test fun `no extension or authorization grace`() {
        val gate = LockedWakeStartup(100)
        assertEquals(WAIT, gate.tick(150, resumed = false))
        assertEquals(WAIT, gate.tick(2450))
        assertEquals(TIMEOUT, gate.tick(2600))
        assertEquals(REVOKED, LockedWakeStartup(0).tick(40, awake = false, authorized = false))
    }
}
