package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.LockedWakeWindow.Stage.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedWakeWindowTest {
    @Test fun `only authorized foreground voice work holds the screen`() {
        for (phase in listOf(REPLY, CAPTURE, NOTICE, WAITING, PLAYBACK)) with(LockedWakeWindow()) {
            enter(STARTUP, 0)
            assertFalse(keepScreenOn(0, true, true))
            enter(phase, 100)
            assertTrue(keepScreenOn(101, true, true))
            assertFalse(keepScreenOn(101, false, true))
            assertFalse(keepScreenOn(101, true, false))
            enter(IDLE, 102)
            assertFalse(keepScreenOn(102, true, true))
        }
    }

    @Test fun `startup pause reply and capture share the original timeout`() = with(LockedWakeWindow()) {
        enter(STARTUP, 0)
        enter(IDLE, 50)
        enter(REPLY, 500)
        enter(CAPTURE, 2_000)
        assertTrue(keepScreenOn(19_999, true, true))
        assertFalse(keepScreenOn(20_000, true, true))
    }

    @Test fun `waiting is bounded and silent results do not hold the screen`() = with(LockedWakeWindow()) {
        enter(WAITING, 1_000)
        assertTrue(expired(31_000))
        enter(RESULT, 20_000)
        assertFalse(keepScreenOn(20_001, true, true))
        assertTrue(expired(50_000))
    }

    @Test fun `command rejection gets a short nonrenewable budget even after late capture`() = with(LockedWakeWindow()) {
        enter(STARTUP, 0)
        enter(CAPTURE, 500)
        enter(NOTICE, 19_900)
        enter(NOTICE, 24_000)
        assertTrue(keepScreenOn(24_899, true, true))
        assertTrue(expired(24_900))
        assertFalse(keepScreenOn(24_900, true, true))
    }

    @Test fun `long playback outlives waiting then starts a fresh display timeout`() = with(LockedWakeWindow()) {
        enter(WAITING, 0)
        enter(PLAYBACK, 29_000)
        assertTrue(keepScreenOn(80_000, true, true))
        enter(RESULT, 100_000)
        assertFalse(keepScreenOn(100_001, true, true))
        assertFalse(expired(129_999))
        assertTrue(expired(130_000))
    }

    @Test fun `repeated playback notification cannot renew the ninety second cap`() = with(LockedWakeWindow()) {
        enter(PLAYBACK, 1_000)
        enter(PLAYBACK, 80_000)
        assertTrue(keepScreenOn(90_999, true, true))
        assertFalse(keepScreenOn(91_000, true, true))
        assertTrue(expired(91_000))
    }
}
