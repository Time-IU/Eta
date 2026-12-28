package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class WakeEntryPolicyTest {
    @Test fun onlyMarkedWakeEntriesRequireInteractiveAndBothLockChecks() {
        for (mode in listOf(WakeMode.SCREEN_ON, WakeMode.ALWAYS)) {
            val incoming = wakeEntryMode(mode.name)
            assertEquals(mode, incoming)
            assertTrue(permitsWakePresentation(incoming, true, false, false))
            assertFalse(permitsWakePresentation(incoming, false, false, false))
            assertFalse(permitsWakePresentation(incoming, true, true, false))
            assertFalse(permitsWakePresentation(incoming, true, false, true))
        }
        assertTrue(permitsWakePresentation(wakeEntryMode(null), false, true, true))
    }

    @Test fun malformedWakeMarkerDoesNotFallBackToOrdinaryAssist() {
        assertEquals(WakeMode.OFF, wakeEntryMode("invalid"))
        assertEquals(WakeMode.OFF, wakeEntryMode(null, marked = true))
        assertFalse(permitsWakePresentation(wakeEntryMode("invalid"), true, false, false))
        assertNull(wakeEntryMode(null, marked = false))
    }

    @Test fun relockAfterPresentationDeniesDelayedCaptureAndDoesNotRetryOnUnlock() {
        var locked = false
        fun freshCheck() = permitsWakePresentation(WakeMode.ALWAYS, true, locked, locked)
        assertTrue(freshCheck()) // UI entry accepted.
        val capture = WakeCaptureGuard(::freshCheck)
        locked = true
        assertFalse(capture()) // Provider's asynchronous ready callback arrives after relock.
        locked = false
        assertFalse(capture()) // The rejected attempt is not resurrected.
    }

    @Test fun eitherListeningModeStopsOnAsrDisableOrPermissionLossAndOnlyAlwaysRequiresRole() {
        for (mode in listOf(WakeMode.SCREEN_ON, WakeMode.ALWAYS)) {
            assertTrue(permitsWakeCapture(mode, true, true, true))
            assertFalse(permitsWakeCapture(mode, false, true, true))
            assertFalse(permitsWakeCapture(mode, true, false, true))
        }
        assertTrue(permitsWakeCapture(WakeMode.SCREEN_ON, true, true, false))
        assertFalse(permitsWakeCapture(WakeMode.ALWAYS, true, true, false))
        assertFalse(permitsWakeCapture(WakeMode.OFF, true, true, true))
    }

    @Test fun watchdogObservesRuntimeRevocationWithoutAnyAudioFrames() = runBlocking {
        var allowed = true
        val initialCheck = CompletableDeferred<Unit>()
        val watchdog = launch { awaitWakeCaptureRevocation { initialCheck.complete(Unit); allowed } }
        initialCheck.await()
        assertTrue(watchdog.isActive)
        allowed = false
        withTimeout(2_000) { watchdog.join() }
    }
}
