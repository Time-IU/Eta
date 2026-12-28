package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

internal fun endpointPcm(amplitude: Int, ms: Int): ByteArray = ByteArray(ms * 32).also { pcm ->
    for (i in pcm.indices step 2) {
        val value = if (i % 4 == 0) amplitude else -amplitude
        pcm[i] = value.toByte(); pcm[i + 1] = (value shr 8).toByte()
    }
}

class SpeechEndpointDetectorTest {
    @Test fun silenceWithoutVoiceNeverEndpoints() {
        assertFalse(SpeechEndpointDetector(2000).accept(endpointPcm(0, 10_000)))
    }
    @Test fun pauseUsesSamplesAndRequiresTheFullConfiguredSilence() {
        val detector = SpeechEndpointDetector(2000)
        assertFalse(detector.accept(endpointPcm(0, 200)))
        assertFalse(detector.accept(endpointPcm(2000, 400)))
        assertFalse(detector.accept(endpointPcm(0, 1980)))
        assertTrue(detector.accept(endpointPcm(0, 20)))
        assertFalse(detector.accept(endpointPcm(0, 4000)))
    }
    @Test fun immediateSpeechSurvivesCalibrationAndDoesNotStopAfterTwoSecondsOfSpeech() {
        val detector = SpeechEndpointDetector(2000)
        assertFalse(detector.accept(endpointPcm(2000, 4000)))
        assertTrue(detector.accept(endpointPcm(0, 2000)))
    }
    @Test fun constantBackgroundAboveOld262ThresholdIsCalibrated() {
        val detector = SpeechEndpointDetector(2000)
        assertFalse(detector.accept(endpointPcm(500, 1000)))
        assertFalse(detector.accept(endpointPcm(2500, 400)))
        assertTrue(detector.accept(endpointPcm(500, 2000)))
    }
    @Test fun immediateQuietSpeechAfterPowerKeyCanEndAtOneSecondOverBackground() {
        val detector = SpeechEndpointDetector(1000)
        // The old initializer learned all of this immediate speech as background.
        assertFalse(detector.accept(endpointPcm(380, 400)))
        assertFalse(detector.accept(endpointPcm(170, 980)))
        assertTrue(detector.accept(endpointPcm(170, 20)))
        assertFalse(detector.accept(endpointPcm(170, 2000)))
    }
    @Test fun steadyBackgroundDoesNotSendAndMildNoiseDoesNotResetAnArmedPause() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(170, 2000)))
        assertFalse(detector.accept(endpointPcm(1200, 300)))
        assertFalse(detector.accept(endpointPcm(295, 980)))
        assertTrue(detector.accept(endpointPcm(295, 20)))
    }
    @Test fun clickDoesNotArmVoice() {
        val detector = SpeechEndpointDetector(2000)
        assertFalse(detector.accept(endpointPcm(0, 200)))
        assertFalse(detector.accept(endpointPcm(8000, 40)))
        assertFalse(detector.accept(endpointPcm(0, 5000)))
    }
    @Test fun zeroDisablesEndpoint() {
        val detector = SpeechEndpointDetector(0)
        assertFalse(detector.accept(endpointPcm(2500, 400) + endpointPcm(0, 5000)))
    }
    @Test fun partialWindowPrefixRequiresTheNextCompleteAnalysisWindowNotMoreLooperDraining() {
        val detector = SpeechEndpointDetector(2000)
        // Lifecycle FakeCapture starts with these two samples; this shifts every 20ms window.
        val pcm = byteArrayOf(1, 2, 3, 4) + endpointPcm(0, 200) +
            endpointPcm(2500, 400) + endpointPcm(0, 2000)
        assertFalse(detector.accept(pcm))
        // No coroutine or wall clock is involved: only new samples complete the trailing window.
        assertFalse(detector.accept(byteArrayOf()))
        assertTrue(detector.accept(endpointPcm(0, 20)))
    }

    @Test fun arbitraryByteBoundariesStillHaveTheSameSampleClock() {
        val detector = SpeechEndpointDetector(2000)
        val data = endpointPcm(0, 200) + endpointPcm(2000, 400) + endpointPcm(0, 2000)
        var events = 0
        for (part in data.toList().chunked(317)) if (detector.accept(part.toByteArray())) events++
        assertEquals(1, events)
    }
    @Test fun resumedSpeechResetsTrailingSilence() {
        val detector = SpeechEndpointDetector(2000)
        assertFalse(detector.accept(endpointPcm(0, 200) + endpointPcm(2000, 400)))
        assertFalse(detector.accept(endpointPcm(0, 1800)))
        assertFalse(detector.accept(endpointPcm(2000, 200)))
        assertFalse(detector.accept(endpointPcm(0, 1980)))
        assertTrue(detector.accept(endpointPcm(0, 20)))
    }
    @Test fun shortSyllablesAcrossGapsCountTogether() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(0, 400)))
        assertFalse(detector.accept(endpointPcm(900, 100) + endpointPcm(0, 100) + endpointPcm(850, 100)))
        assertFalse(detector.accept(endpointPcm(0, 980)))
        assertTrue(detector.accept(endpointPcm(0, 20)))
    }

    @Test fun raisedFloorInOldHysteresisBandCountsFromFirstDrop() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(170, 400) + endpointPcm(1200, 400)))
        // Old thresholds: low 314.5, high 442. Every window reset the pause.
        repeat(24) { assertFalse(detector.accept(endpointPcm(350, 20) + endpointPcm(380, 20))) }
        assertFalse(detector.accept(endpointPcm(360, 20)))
        assertTrue(detector.accept(endpointPcm(360, 20)))
    }

    @Test fun clicksOverSteadyBackgroundCannotArmEvenByInflatingStartupLevel() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(350, 2000)))
        repeat(12) { assertFalse(detector.accept(endpointPcm(8000, 40) + endpointPcm(350, 60))) }
        assertFalse(detector.accept(endpointPcm(350, 4000)))
    }

    @Test fun distantBurstsCannotAccumulateForever() {
        val detector = SpeechEndpointDetector(1000)
        repeat(8) { assertFalse(detector.accept(endpointPcm(0, 800) + endpointPcm(900, 100))) }
        assertFalse(detector.accept(endpointPcm(0, 2000)))
    }

    @Test fun clickInsidePauseDoesNotRestartClock() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(170, 400) + endpointPcm(1200, 400)))
        assertFalse(detector.accept(endpointPcm(170, 600) + endpointPcm(8000, 40)))
        assertFalse(detector.accept(endpointPcm(170, 340)))
        assertTrue(detector.accept(endpointPcm(170, 20)))
    }

    @Test fun quieterSpeechResumingAtDeadlineBlocksEndpointUntilFullNewPause() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(170, 400) + endpointPcm(1200, 400)))
        assertFalse(detector.accept(endpointPcm(170, 980)))
        assertFalse(detector.accept(endpointPcm(400, 6000)))
        assertFalse(detector.accept(endpointPcm(170, 980)))
        assertTrue(detector.accept(endpointPcm(170, 20)))
    }

    @Test fun forwardingIsExactAndCloseWaitsForCaptureRelease() = runBlocking {
        val data = listOf(endpointPcm(0, 200), endpointPcm(2000, 400), endpointPcm(0, 2000), byteArrayOf(3, 4))
        val stopped = CompletableDeferred<Unit>()
        var released = false
        var finished = 0
        val source = object : SpeechAudioCapture {
            override val frames = Channel<ByteArray>(Channel.UNLIMITED)
            override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
                try { onReady(); data.forEach { frames.send(it) }; stopped.await() }
                finally { released = true; frames.close() }
            }
            override fun finish() { finished++; stopped.complete(Unit) }
            override fun cancel() { stopped.complete(Unit); frames.cancel() }
        }
        val capture = EndpointSpeechAudioCapture(source, 2000) { source.finish() }
        assertFalse(released)
        val recording = launch { capture.record({}, {}) }
        val out = ByteArrayOutputStream()
        for (frame in capture.frames) out.write(frame)
        assertTrue(released)
        recording.join()
        assertEquals(1, finished)
        assertArrayEquals(data.reduce { a, b -> a + b }, out.toByteArray())
    }

    @Test fun raisedNoiseAboveFrozenHighStillNeedsTheWholeSecond() {
        for (startup in listOf(0, 170)) {
            val detector = SpeechEndpointDetector(1000)
            assertFalse(detector.accept(endpointPcm(startup, 600) + endpointPcm(1400, 400)))
            repeat(24) { assertFalse(detector.accept(endpointPcm(500, 20) + endpointPcm(550, 20))) }
            assertFalse(detector.accept(endpointPcm(500, 20)))
            assertTrue(detector.accept(endpointPcm(520, 20)))
        }
    }

    @Test fun softerModulatedSpeechInsideRaisedLimitIsNotAPause() {
        for (startup in listOf(0, 170)) {
            val detector = SpeechEndpointDetector(1000)
            assertFalse(detector.accept(endpointPcm(startup, 600) + endpointPcm(1600, 400)))
            repeat(12) {
                assertFalse(detector.accept(endpointPcm(500, 100) + endpointPcm(630, 100)))
            }
            assertFalse(detector.accept(endpointPcm(startup, 980)))
            assertTrue(detector.accept(endpointPcm(startup, 20)))
        }
    }

    @Test fun startupZerosThenConstantRoomNoiseCannotEndUntilSpeechAndDrop() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(0, 400) + endpointPcm(280, 5000)))
        assertFalse(detector.accept(endpointPcm(1200, 400) + endpointPcm(280, 980)))
        assertFalse(detector.accept(endpointPcm(680, 5000)))
        assertFalse(detector.accept(endpointPcm(280, 980)))
        assertTrue(detector.accept(endpointPcm(280, 20)))
    }

    @Test fun weakVoiceAndWeakRestartAfterLeadingSilence() {
        val detector = SpeechEndpointDetector(1000)
        assertFalse(detector.accept(endpointPcm(0, 4000) + endpointPcm(90, 400)))
        assertFalse(detector.accept(endpointPcm(30, 980)))
        assertFalse(detector.accept(endpointPcm(95, 3000)))
        assertFalse(detector.accept(endpointPcm(30, 980)))
        assertTrue(detector.accept(endpointPcm(30, 20)))
    }

    @Test fun endpointStopsSourceEvenWhenLastSendIsBlocked() = runBlocking {
        val stopped = CompletableDeferred<Unit>()
        val source = object : SpeechAudioCapture {
            override val frames = Channel<ByteArray>(Channel.UNLIMITED)
            override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
                onReady()
                repeat(6) { frames.send(endpointPcm(1400, 200)) }
                repeat(5) { frames.send(endpointPcm(0, 200)) }
                stopped.await()
                frames.close()
            }
            override fun finish() { stopped.complete(Unit) }
            override fun cancel() { frames.cancel() }
        }
        val capture = EndpointSpeechAudioCapture(source, 1000) { source.finish() }
        val job = launch { capture.record({}, {}) }
        kotlinx.coroutines.withTimeout(3000) {
            stopped.await()
            var count = 0
            for (frame in capture.frames) count++
            job.join()
            assertEquals(11, count)
        }
    }
}
