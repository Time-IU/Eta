package io.github.mangi.eta.agent.voice.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayPauseTest {
    private fun detector(ms: Int = 1000) = requireNotNull(OverlayPause.create(true, false, ms))

    private fun OverlayPause.feed(level: Int, ms: Int, expected: Int = 0) {
        var hits = 0
        repeat(ms * 16) { if (sample(if (it % 2 == 0) level.toDouble() else -level.toDouble())) hits++ }
        assertEquals(expected, hits)
    }

    private fun OverlayPause.voice() {
        feed(1500, 160)
        feed(480, 100)
        feed(1400, 160)
    }

    @Test fun disabledHoldAndOtherEntrancesHaveNoDetector() {
        assertNull(OverlayPause.create(true, false, 0))
        assertNull(OverlayPause.create(true, true, 1000))
        assertNull(OverlayPause.create(false, false, 1000))
    }

    @Test fun elevatedFloorUsesFullConfiguredSamplesOnce() {
        for (ms in listOf(1000, 1500, 2000, 3000)) with(detector(ms)) {
            feed(500, 1200)
            voice()
            feed(500, ms - 1)
            feed(500, 1, expected = 1)
            feed(500, 4000)
        }
    }

    @Test fun continuingAndResumedSpeechRestartPause() = with(detector()) {
        repeat(12) { voice() }
        feed(1200, 3000)
        feed(0, 980)
        feed(900, 100)
        feed(0, 980)
        feed(0, 20, expected = 1)
    }

    @Test fun silenceFanClickAndStepDownAreNotSpeech() = with(detector()) {
        feed(0, 2000)
        repeat(100) { feed(600 + it % 40, 20) }
        feed(3000, 20)
        feed(600, 2000)
        feed(0, 3000)
    }

    @Test fun varyingLowEnergyIsNotStableSilence() = with(detector()) {
        voice()
        repeat(30) { feed(150, 100); feed(500, 100) }
        feed(0, 1000, expected = 1)
    }
    @Test fun sustainedQuieterSpeechAbovePriorFloorIsNotSilence() = with(detector()) {
        feed(50, 600)
        voice()
        feed(400, 2000)
        feed(50, 1000, expected = 1)
    }
}
