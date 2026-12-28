package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AssistantBindingPolicyTest {
    private fun state(held: Boolean = true, assistant: String? = "eta/.Voice", service: String? = "") =
        voiceBinding(held, assistant, service, "eta/eta.Voice", "eta/.Voice")

    @Test fun exactOwnershipAndExplicitEmptyOnly() {
        assertEquals(VoiceBinding.EMPTY, state())
        assertEquals(VoiceBinding.EMPTY, state(assistant = "eta/eta.Voice"))
        assertEquals(VoiceBinding.CONFIGURED, state(service = "eta/.Voice"))
        assertEquals(VoiceBinding.UNTRUSTED, state(held = false))
        for (other in listOf(null, " ", "null", "other/.Voice", "eta/.Other")) {
            assertEquals(VoiceBinding.UNTRUSTED, state(assistant = other))
            assertEquals(VoiceBinding.UNTRUSTED, state(service = other))
        }
    }

    @Test fun changedDuringDebounceCannotWrite() = runBlocking {
        var value = VoiceBinding.EMPTY
        assertFalse(verifyVoiceBinding({ value }, { fail() }, { error("unexpected probe") },
            { value = VoiceBinding.UNTRUSTED }))
    }

    @Test fun waitsForActualReadyAfterOneRepair() = runBlocking {
        var value = VoiceBinding.EMPTY
        var repairs = 0
        var probes = 0
        assertTrue(verifyVoiceBinding({ value }, { repairs++; value = VoiceBinding.CONFIGURED },
            { ++probes == 3 }, {}))
        assertEquals(1, repairs)
        assertEquals(3, probes)
    }

    @Test fun noBackendOrStaleReadyCannotSucceed() = runBlocking {
        assertFalse(verifyVoiceBinding({ VoiceBinding.EMPTY }, {}, { true }, {}))
        assertFalse(verifyVoiceBinding({ VoiceBinding.CONFIGURED }, { fail() }, { false }, {}))
        var value = VoiceBinding.CONFIGURED
        assertFalse(verifyVoiceBinding({ value }, { fail() }, { value = VoiceBinding.UNTRUSTED; true }, {}))
    }

    @Test fun configuredTimeoutPermitsOnlyUnconfirmedWake() = runBlocking {
        var probes = 0
        val configured = state(service = "eta/eta.Voice")
        assertEquals(WakeBinding.UNCONFIRMED, checkWakeBinding({ configured }, { probes++; null },
            { error("unexpected recovery") }))
        assertEquals(1, probes)
        assertEquals(WakeBinding.READY, checkWakeBinding({ configured }, { true }, { false }))
        assertEquals(WakeBinding.BLOCKED, checkWakeBinding({ configured }, { false }, { false }))
    }

    @Test fun changedBindingBlocksTimeoutAndLateAcknowledgement() = runBlocking {
        for (changed in listOf(state(held = false, service = "eta/.Voice"),
            state(assistant = "other/.Voice", service = "eta/.Voice"), state(), state(service = null))) {
            for (reply in listOf(null, true)) {
                var value = VoiceBinding.CONFIGURED
                assertEquals(WakeBinding.BLOCKED, checkWakeBinding({ value },
                    { value = changed; reply }, { error("unexpected recovery") }))
            }
        }
    }

    @Test fun onlyConfirmedRecoveryCanUnlockEmptyBinding() = runBlocking {
        var recoveries = 0
        for (confirmed in listOf(false, true)) {
            assertEquals(if (confirmed) WakeBinding.READY else WakeBinding.BLOCKED,
                checkWakeBinding({ state() }, { error("unexpected probe") }, { recoveries++; confirmed }))
        }
        assertEquals(2, recoveries)
        assertEquals(WakeBinding.BLOCKED, checkWakeBinding({ state(service = "other/.Voice") },
            { error("unexpected probe") }, { error("unexpected recovery") }))
    }

    @Test fun cooldownAndSlidingWindow() {
        val budget = BindingBudget()
        assertTrue(budget.take(0))
        assertFalse(budget.take(14999))
        assertTrue(budget.take(15000))
        assertTrue(budget.take(30000))
        assertFalse(budget.take(599999))
        assertTrue(budget.take(600000))
    }
}
