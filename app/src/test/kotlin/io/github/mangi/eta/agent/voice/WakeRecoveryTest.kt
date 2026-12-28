package io.github.mangi.eta.agent.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeRecoveryTest {
    @Test fun onlySameBootCanRestoreAnOptIn() {
        for (mode in listOf(WakeMode.SCREEN_ON, WakeMode.ALWAYS)) {
            assertEquals(mode, recoverWakeMode(mode.name, 7, 7, false))
            assertEquals(WakeMode.OFF, recoverWakeMode(mode.name, 7, 8, false))
            assertEquals(WakeMode.OFF, recoverWakeMode(mode.name, -1, -1, false))
            assertEquals(WakeMode.OFF, recoverWakeMode(mode.name, 7, 7, true))
        }
    }

    @Test fun missingStoppedOrInvalidSelectionNeverStartsCapture() {
        for (name in listOf(null, "OFF", "unknown")) {
            assertEquals(WakeMode.OFF, recoverWakeMode(name, 7, 7, false))
        }
    }
}
