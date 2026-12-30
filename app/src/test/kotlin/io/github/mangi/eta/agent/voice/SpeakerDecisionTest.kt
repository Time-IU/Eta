package io.github.mangi.eta.agent.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class SpeakerDecisionTest {
    private val a = floatArrayOf(1f, 0f)
    private val b = floatArrayOf(3f, 4f)
    private val c = floatArrayOf(2f, 1f)
    private val vectors = listOf(a, b, c)

    @Test fun unifiedAndIndependentRoutesUseEveryHundredth() {
        for (percent in 20..70) {
            val settings = SpeakerThresholds(false, percent, 20, 70)
            for (wake in listOf(true, false)) assertEquals(percent / 100.0, settings.threshold(wake), 0.0)
            val split = settings.copy(independent = true, wake = percent, command = 90 - percent)
            assertEquals(percent / 100.0, split.threshold(true), 0.0)
            assertEquals((90 - percent) / 100.0, split.threshold(false), 0.0)
        }
    }

    @Test fun exactThresholdForBothTemplatesAndAllDurations() {
        for (template in listOf(SpeakerTemplate(a, listOf(a, a, a)), SpeakerTemplate(a, emptyList()))) {
            fun evaluate(ms: Int, threshold: Double, wake: Boolean = true) =
                evaluateSpeaker(SpeakerAudio(FloatArray(ms * 16), null, ms / 20), threshold, template, wake) {
                    floatArrayOf(0.475f, 0.88f)
                }
            assertEquals(SpeakerReason.TOO_SHORT, evaluate(599, 0.20).reason)
            assertEquals(SpeakerReason.TOO_SHORT, evaluate(999, 0.20, false).reason)
            for (ms in listOf(600, 800, 999, 1000, 1500, 1999, 2000)) {
                val result = evaluate(ms, 0.47)
                assertEquals(0.47, result.threshold, 0.0)
                assertTrue(result.accepted)
                assertFalse(evaluate(ms, 0.48).accepted)
                if (ms >= 1000) assertEquals(result, evaluate(ms, 0.47, false))
            }
        }
    }

    @Test fun shortWakeRequiresActualVoicedFramesAndConfiguredScore() {
        val mode = 0.55
        val template = SpeakerTemplate(a, listOf(a, a, a))
        fun audio(frames: Int): SpeakerAudio {
            val pcm = ByteBuffer.allocate(50 * 640).order(ByteOrder.LITTLE_ENDIAN)
            repeat(frames * 320) { pcm.putShort((if (it % 80 < 40) 900 else -900).toShort()) }
            return prepareSpeakerAudio(pcm.array())
        }
        val insufficient = evaluateSpeaker(audio(29), mode, template, wakeKeyword = true) { error("too short") }
        assertEquals(SpeakerReason.TOO_SHORT, insufficient.reason)
        val short = audio(30)
        assertEquals(600, short.voicedMs)
        assertEquals(SpeakerReason.TOO_SHORT, evaluateSpeaker(short, mode, template) { error("command") }.reason)
        val accepted = evaluateSpeaker(short, mode, template, wakeKeyword = true) {
            assertEquals(9600, it.size)
            a
        }
        assertTrue(accepted.accepted)
        val borderline = floatArrayOf(0.63f, 0.78f)
        val ordinary = evaluateSpeaker(audio(50), mode, template) { borderline }
        assertTrue(ordinary.accepted)
        assertEquals(ordinary, evaluateSpeaker(audio(50), mode, template, wakeKeyword = true) { borderline })
        assertEquals(ordinary.threshold, accepted.threshold, 0.0)
        assertTrue(evaluateSpeaker(short, mode, template, wakeKeyword = true) { borderline }.accepted)
        assertFalse(evaluateSpeaker(short, 0.64, template, wakeKeyword = true) { borderline }.accepted)
    }

    @Test fun shortTimeOnlyReplyKeepsTheCommandThresholdAndNeedsVoicedAudio() {
        val template = SpeakerTemplate(a, listOf(a, a, a))
        fun decide(ms: Int, threshold: Double, reply: Boolean) = evaluateSpeaker(
            SpeakerAudio(FloatArray(ms * 16), null, ms / 20), threshold, template, timeReply = reply,
        ) { floatArrayOf(0.63f, 0.78f) }
        assertEquals(SpeakerReason.TOO_SHORT, decide(580, 0.55, true).reason)
        assertEquals(SpeakerReason.TOO_SHORT, decide(600, 0.55, false).reason)
        assertTrue(decide(600, 0.55, true).accepted)
        assertFalse(decide(600, 0.64, true).accepted)
        assertFalse(decide(600, 0.55, true).shortWake)
    }

    @Test fun independentSegmentsAndCentroidRoundTrip() {
        val bytes = encodeSpeakerTemplate(vectors)
        val template = decodeSpeakerTemplate(bytes, 2)
        vectors.forEachIndexed { i, v -> assertArrayEquals(v, template.segments[i], 0f) }
        assertArrayEquals(mergeSpeakerSegments(vectors), template.centroid, 0f)
        assertThrows(IllegalArgumentException::class.java) { decodeSpeakerTemplate(bytes, 3) }
        for (bad in listOf(bytes.copyOf(bytes.size - 1), bytes + 0.toByte(), bytes.clone().apply { this[10] = 1 })) {
            assertThrows(IllegalArgumentException::class.java) { decodeSpeakerTemplate(bad, 2) }
        }
    }

    @Test fun legacyAndConsistency() {
        assertTrue(decodeSpeakerTemplate("0.6,0.8".toByteArray(), 2).segments.isEmpty())
        for (bad in listOf("NaN,1", "0,0", "1,", "0.6,0.2", "1,0,0")) {
            assertThrows(IllegalArgumentException::class.java) { decodeSpeakerTemplate(bad.toByteArray(), 2) }
        }
        val outlier = floatArrayOf(0f, 1f)
        assertFalse(speakerSegmentConsistent(listOf(a, b), outlier))
        assertThrows(IllegalArgumentException::class.java) { encodeSpeakerTemplate(listOf(a, b, outlier)) }
    }

    @Test fun weakFramesAndPeakBoundWithoutChangingInput() {
        val pcm = ByteBuffer.allocate(640 * 100).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(100) { frame -> repeat(320) { putShort(when (frame) {
                0 -> 30000
                in 1..19 -> 20
                in 20..39 -> 90
                else -> 500
            }.toShort()) } }
        }.array()
        val original = pcm.clone()
        val audio = prepareSpeakerAudio(pcm)
        assertEquals(81 * 320, audio.samples.size)
        assertTrue(audio.samples.max() < 0.95f)
        assertArrayEquals(original, pcm)
        val noise = kotlin.random.Random(42).nextBytes(32000)
        for (i in 1 until noise.size step 2) noise[i] = (noise[i].toInt() shr 3).toByte()
        assertEquals(SpeakerSegmentIssue.NOISY, prepareSpeakerAudio(noise).issue)
    }

    @Test fun durationThresholdsAndFullTailConsensus() {
        val known = SpeakerTemplate(a, emptyList())
        fun decide(ms: Int) = evaluateSpeaker(SpeakerAudio(FloatArray(ms * 16), null, 0), 0.55, known) { b }
        assertEquals(SpeakerReason.TOO_SHORT, decide(999).reason)
        assertTrue(decide(1000).accepted)
        assertTrue(decide(1999).accepted)
        assertTrue(decide(2000).accepted)
        assertEquals(1, decide(4999).windows)
        assertEquals(2, decide(5000).windows)
        val long = FloatArray(16 * 13000).apply { this[lastIndex] = 1f }
        val mixed = evaluateSpeaker(SpeakerAudio(long, null, 0), 0.55, known) {
            if (it.last() == 1f) floatArrayOf(0f, 1f) else a
        }
        assertTrue(mixed.score!! > mixed.threshold)
        assertFalse(mixed.accepted)
    }

    private fun frames(n: Int, level: (Int) -> Int): SpeakerAudio {
        val pcm = ByteBuffer.allocate(n * 640).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) { i -> repeat(320) { pcm.putShort(level(i).toShort()) } }
        return prepareSpeakerAudio(pcm.array())
    }

    @Test fun clippingNeverPadsEffectiveDurationOrWeakensEnrollment() {
        fun clipped(n: Int) = frames(n) { if (it == 2) 32767 else 800 }
        val clean = clipped(51)
        assertNull(clean.issue)
        assertEquals(1000, clean.voicedMs)
        assertEquals(SpeakerSegmentIssue.CLIPPED, clipped(150).enrollmentIssue())
        assertEquals(SpeakerSegmentIssue.CLIPPED, frames(100) { if (it < 5) 32767 else 800 }.issue)
        for (audio in listOf(clipped(50), frames(100) { 0 })) {
            val result = evaluateSpeaker(audio, 0.45, SpeakerTemplate(a, vectors)) {
                error("Insufficient audio must not reach extraction")
            }
            assertEquals(SpeakerReason.TOO_SHORT, result.reason)
        }
    }

    @Test fun moderateFramesBetweenFloorAndLoudSpeechSurvive() {
        val audio = frames(65) { when (it) {
            in 0..14 -> 160
            in 15..44 -> 230
            else -> 600
        } }
        assertNull(audio.issue)
        assertTrue(audio.voicedMs >= 1000)
    }

    @Test fun threeSegmentThresholdFixedWithoutBestOnlyAcceptance() {
        val known = SpeakerTemplate(a, List(3) { a })
        fun decide(ms: Int, vector: FloatArray, template: SpeakerTemplate = known) =
            evaluateSpeaker(SpeakerAudio(FloatArray(ms * 16), null, 0), 0.50, template) { vector }
        val near = floatArrayOf(55f, 84f)
        assertTrue(decide(1000, near).accepted)
        assertEquals(0.50, decide(1500, near).threshold, 1e-9)
        assertEquals(0.50, decide(2000, near).threshold, 1e-9)
        assertFalse(decide(1500, floatArrayOf(0f, 1f)).accepted)
        val segments = listOf(a, b, b)
        val varied = SpeakerTemplate(mergeSpeakerSegments(segments), segments)
        assertFalse(decide(1500, floatArrayOf(4f, -3f), varied).accepted)
    }

    @Test fun discardedLowNoiseCannotOutvoteCleanSpeech() {
        fun frames(n: Int, level: Int, period: Int) = ByteBuffer.allocate(n * 640).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(n * 320) { putShort((if (it / period % 2 == 0) level else -level).toShort()) }
        }.array()
        val clean = frames(65, 1400, 32)
        val quietNoise = frames(55, 95, 2)
        assertNull(prepareSpeakerAudio(clean + quietNoise).issue)
        assertEquals(SpeakerSegmentIssue.NOISY, prepareSpeakerAudio(frames(65, 1400, 2)).issue)
    }
}
