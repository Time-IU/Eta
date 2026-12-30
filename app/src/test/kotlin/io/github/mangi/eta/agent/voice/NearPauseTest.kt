package io.github.mangi.eta.agent.voice

import org.junit.Assert.*
import org.junit.Test

class NearPauseTest {
    @Test fun referenceRequiresNearOnsetAndReturnToChangingBackground() {
        val d = SpeechEndpointDetector(1000, true, 1800.0)
        val band = endpointPcm(120, 120) + endpointPcm(340, 80)
        val start = endpointPcm(45, 220) + endpointPcm(1800, 500)
        assertFalse(d.accept(start))
        repeat(4) { assertFalse(d.accept(band)) }
        assertFalse(d.accept(endpointPcm(750, 140)))
        repeat(5) { assertFalse(d.accept(band)) }
        assertTrue(d.accept(endpointPcm(115, 20)))
        val noRef = SpeechEndpointDetector(1000, true)
        assertFalse(noRef.accept(start))
        repeat(7) { assertFalse(noRef.accept(band)) }
    }
    // Synthetic levels only. Same changing background before and after a much louder phrase.
    private val room = endpointPcm(100, 100) + endpointPcm(310, 100)
    private val phrase = endpointPcm(1800, 200) + room + endpointPcm(2300, 200)
    @Test fun previouslyObservedBackgroundDoesNotKeepRestartingPause() {
        val d = SpeechEndpointDetector(1000, true)
        assertFalse(d.accept(room + phrase))
        repeat(4) { assertFalse(d.accept(room)) }
        assertFalse(d.accept(room.copyOf(980 % 200 * 32)))
        assertTrue(d.accept(room.takeLast(640).toByteArray()))
        assertFalse(d.accept(room + phrase))
    }
    @Test fun resumedSofterSpeechNeedsANewPause() {
        val d = SpeechEndpointDetector(1000, true)
        assertFalse(d.accept(room + phrase))
        repeat(4) { assertFalse(d.accept(room)) }
        assertFalse(d.accept(endpointPcm(600, 200)))
        repeat(4) { assertFalse(d.accept(room)) }
        assertTrue(d.accept(room))
    }
    @Test fun roomByItselfDoesNotArm() {
        val d = SpeechEndpointDetector(1000, true)
        repeat(25) { assertFalse(d.accept(room)) }
    }
}
