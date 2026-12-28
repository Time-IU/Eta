package io.github.mangi.eta.agent.voice

import com.k2fsa.sherpa.onnx.KeywordSpotterResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WakeCheckTest {
    private fun hit(word: String = "eta", last: String = "ǎ") =
        KeywordSpotterResult(word, arrayOf("āi", "t", last), floatArrayOf(0.32f, 0.64f, 0.88f))

    @Test fun onlyFinalMatchingReplayCanLocateTheSameKeyword() {
        val original = hit()
        val fresh = hit()
        assertArrayEquals(fresh.timestamps, confirmedWakeTimes(original, fresh, true), 0f)
        assertNull(confirmedWakeTimes(original, fresh, false))
        assertNull(confirmedWakeTimes(original, hit("eta_custom"), true))
        assertNull(confirmedWakeTimes(original, hit(last = "à"), true))
        assertNull(confirmedWakeTimes(original, fresh.copy(tokens = emptyArray()), true))
        assertNull(confirmedWakeTimes(original, fresh.copy(timestamps = floatArrayOf(0.2f, 0.9f)), true))
    }

    @Test fun keywordHitIsNotAVerifiedSpeaker() {
        for (result in WakeCheck.entries) {
            assertEquals(result == WakeCheck.VERIFIED, result.permitsWake(true, 0L, 0L))
            assertEquals(result == WakeCheck.DETECTED, result.permitsWake(false, 0L, 0L))
        }
    }

    @Test fun changedFilterOrReplacedTemplateInvalidatesInFlightHits() {
        assertTrue(WakeCheck.VERIFIED.permitsWake(true, 5L, 5L))
        assertFalse(WakeCheck.VERIFIED.permitsWake(true, 5L, 6L))
        assertFalse(WakeCheck.DETECTED.permitsWake(false, 5L, 7L))
        assertFalse(WakeCheck.DETECTED.permitsWake(true, 5L, 5L))
    }

    @Test fun firstPassAlsoRequiresOneTimestampPerToken() {
        assertTrue(hit().hasWakeTiming())
        assertFalse(hit().copy(tokens = emptyArray()).hasWakeTiming())
        assertFalse(hit().copy(timestamps = floatArrayOf(.2f, .5f)).hasWakeTiming())
    }

    @Test fun verificationObservesSameDiagnosticEvenWhenMismatchThrows() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(32000) { 0.03f })
        assertTrue(window.select(floatArrayOf(0.5f, 1.76f)))
        for (reason in listOf(SpeakerReason.MATCH, SpeakerReason.MISMATCH)) {
            val result = SpeakerDiagnostic(reason, 0.48, 800,
                score = if (reason == SpeakerReason.MATCH) 0.48 else 0.46, shortWake = true)
            var observed: SpeakerDiagnostic? = null
            val check = window.checkSpeaker(onDiagnostic = { observed = it }) { _, report ->
                report(result)
                check(result.accepted)
            }
            assertEquals(if (result.accepted) WakeCheck.VERIFIED else WakeCheck.MISMATCH, check)
            assertEquals(result, observed)
        }
    }

    @Test fun serviceAndLocalTestUseTheSameSpeakerGate() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(32000) { 0.03f })
        var calls = 0
        suspend fun run(reason: SpeakerReason) = window.checkSpeaker { _, report ->
            calls++
            report(SpeakerDiagnostic(reason, 0.40))
            check(reason == SpeakerReason.MATCH)
        }
        assertEquals(WakeCheck.UNALIGNED, run(SpeakerReason.MATCH))
        assertTrue(window.select(floatArrayOf(1.5f, 1.8f)))
        assertEquals(WakeCheck.SHORT, run(SpeakerReason.MATCH))
        assertEquals(0, calls)
        assertTrue(window.select(floatArrayOf(0.5f, 1.76f)))
        assertEquals(WakeCheck.MISMATCH, run(SpeakerReason.MISMATCH))
        assertEquals(WakeCheck.SHORT, run(SpeakerReason.TOO_SHORT))
        assertEquals(WakeCheck.QUALITY, run(SpeakerReason.NOISY))
        assertEquals(WakeCheck.QUALITY, run(SpeakerReason.TOO_QUIET))
        assertEquals(WakeCheck.QUALITY, run(SpeakerReason.CLIPPED))
        assertEquals(WakeCheck.UNAVAILABLE, run(SpeakerReason.INVALID_TEMPLATE))
        assertEquals(WakeCheck.UNAVAILABLE, window.checkSpeaker { _, _ -> throw UnsatisfiedLinkError() })
        assertEquals(WakeCheck.UNAVAILABLE, window.checkSpeaker { _, _ -> })
        assertEquals(WakeCheck.UNAVAILABLE, window.checkSpeaker { _, report -> report(SpeakerDiagnostic(SpeakerReason.MATCH, 0.40)); error("failed") })
        assertEquals(WakeCheck.VERIFIED, run(SpeakerReason.MATCH))
        window.clear()
        assertEquals(WakeCheck.UNALIGNED, run(SpeakerReason.MATCH))
    }

    @Test(expected = CancellationException::class)
    fun cancelledVerificationNeverCompletes() {
        runBlocking {
            val w = WakeSpeakerWindow()
            w.append(FloatArray(20000))
            assertTrue(w.select(floatArrayOf(0.1f, 1f)))
            w.checkSpeaker { _, _ -> throw CancellationException() }
        }
    }
}
