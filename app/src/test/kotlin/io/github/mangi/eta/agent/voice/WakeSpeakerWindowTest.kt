package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WakeSpeakerWindowTest {
    @Test fun wrappedHitExcludesPreviousSpeakerAndLookahead() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(56000) { 0.5f })
        window.append(FloatArray(18560) { -0.25f })
        window.append(FloatArray(3200) { 0.5f })
        assertTrue(window.select(floatArrayOf(3.5f, 4.5f)))
        lateinit var captured: ByteArray
        assertTrue(window.verify { pcm ->
            captured = pcm
            assertEquals(18560 * 2, pcm.size)
            for (i in pcm.indices step 2) {
                assertEquals(0, pcm[i].toInt())
                assertEquals(-32, pcm[i + 1].toInt())
            }
        })
        assertTrue(captured.all { it == 0.toByte() })
    }

    @Test fun exactMinimumUsesOnlyCapturedKeywordSamples() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(16000) { -0.5f })
        window.append(FloatArray(9600) { (it + 1) / 32768f })
        window.append(FloatArray(3200) { -0.25f })
        assertTrue(window.select(floatArrayOf(1f, 1.44f)))
        assertTrue(window.verify { pcm ->
            assertEquals(19200, pcm.size)
            repeat(9600) { i ->
                assertEquals(i + 1, (pcm[2 * i].toInt() and 255) or (pcm[2 * i + 1].toInt() shl 8))
            }
        })
        assertFalse(window.verify { error("extractor not ready") })
    }

    @Test fun noBackfillForShortOrInvalidHit() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(80000) { 0.25f })
        assertTrue(window.select(floatArrayOf(4.5f, 4.9f)))
        assertFalse(window.verify { fail() })
        assertFalse(window.select(floatArrayOf()))
        assertFalse(window.select(floatArrayOf(0f, 4.9f)))
        assertFalse(window.select(floatArrayOf(2f, 3f)))
        assertFalse(window.select(floatArrayOf(3f, 5.1f)))
        assertFalse(window.select(floatArrayOf(Float.NaN, 4.9f)))
        assertFalse(window.select(floatArrayOf(3f, 4f, 3.5f, 4.9f)))
        assertFalse(window.verify { fail() })
    }

    @Test fun failureClearsCopyAndNextStreamCanMatch() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(19200) { 0.25f })
        assertTrue(window.select(floatArrayOf(0f, 1f)))
        lateinit var captured: ByteArray
        assertFalse(window.verify { captured = it; error("mismatch") })
        assertTrue(captured.all { it == 0.toByte() })
        assertFalse(window.verify { throw UnsatisfiedLinkError() })
        window.clear()
        assertFalse(window.verify { fail() })
        window.append(FloatArray(19200) { 0.5f })
        assertTrue(window.select(floatArrayOf(0f, 1f)))
        assertTrue(window.verify { assertEquals(64, it[1].toInt()) })
    }

    @Test fun freshAndMalformedHitsNeverReplay() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(6 * 16000) { 0.25f })
        val unexpected: (FloatArray) -> FloatArray? = { fail("unexpected replay"); null }
        // Exactly one second of lookahead still belongs to the direct path.
        assertTrue(window.selectHit(floatArrayOf(4f, 5f), unexpected))
        assertTrue(window.verify { assertEquals(1160 * 32, it.size) })
        for (times in listOf(
            floatArrayOf(), floatArrayOf(1f), floatArrayOf(1f, 1f), floatArrayOf(-1f, 1f),
            floatArrayOf(0f, Float.NaN, 1f), floatArrayOf(0f, Float.POSITIVE_INFINITY),
            floatArrayOf(0f, 2f, 1f), floatArrayOf(0f, 4.1f), // longer than the ring
            floatArrayOf(1.9f, 5.5f), // recent but first token already overwritten
            floatArrayOf(5f, 6.1f),
        )) {
            assertFalse(window.selectHit(times, unexpected))
            assertFalse(window.verify { fail() })
        }
    }

    @Test fun segmentRelativeHitReplaysOnlyTheAlignedSuffixAndSelectsOriginalPcm() = runBlocking {
        val window = WakeSpeakerWindow()
        val keyword = voiced(1520)
        val audio = FloatArray(40960) { 0.25f } + keyword + FloatArray(5120) { -0.5f }
        window.append(audio) // 4.40 s; the keyword straddles the ring wrap.
        val stale = floatArrayOf(0.96f, 2.32f)
        assertFalse(window.select(stale))
        lateinit var replayed: FloatArray
        assertTrue(window.selectHit(stale) { samples ->
            replayed = samples
            // floor((4.40 - 1.36 - 1.05) / 0.32) * 0.32 = 1.92 s.
            assertArrayEquals(audio.copyOfRange(30720, audio.size), samples, 0f)
            floatArrayOf(0.64f, 2f) // absolute [2.56, 3.92], end at 4.08, not 4.40
        })
        assertTrue(replayed.all { it == 0f })
        assertTrue(window.verify { assertPcm(keyword, it) })
        assertFalse(window.select(stale))
        assertFalse(window.verify { fail() })
    }

    @Test fun longReplayStartsAtFirstIntactGridPoint() = runBlocking {
        val window = WakeSpeakerWindow()
        val audio = FloatArray(6 * 16000) { (it % 4096 + 1000) / 32768f }
        window.append(audio)
        assertTrue(window.selectHit(floatArrayOf(0.12f, 3.52f)) { samples ->
            // Oldest sample is at 2 s; the 1.92 s grid point has been overwritten.
            assertArrayEquals(audio.copyOfRange(7 * 5120, audio.size), samples, 0f)
            floatArrayOf(0.20f, 3.60f)
        })
        assertTrue(window.verify { assertPcm(audio.copyOfRange(39040, audio.size), it) })
    }

    @Test fun failedReplayCannotReuseSelectionAndNextHitCanStillMatch() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(70400) { 0.25f })
        val stale = floatArrayOf(0.96f, 1.4f, 2.32f)
        for (result in listOf(
            null, floatArrayOf(0.64f, 2f), floatArrayOf(0.64f, Float.NaN, 2f),
            floatArrayOf(0.64f, 0.5f, 2f), floatArrayOf(-0.04f, 0.8f, 1.48f),
            floatArrayOf(1.2f, 1.4f, 2.56f), // beyond the replay audio
            floatArrayOf(0.08f, 0.5f, 1.44f), // still stale
            floatArrayOf(0.439f, 0.9f, 2f), floatArrayOf(0.841f, 0.9f, 2f), // ±201 ms
        )) {
            assertTrue(window.select(floatArrayOf(2.56f, 3.92f)))
            lateinit var copy: FloatArray
            assertFalse(window.selectHit(stale) { copy = it; result })
            assertTrue(copy.all { it == 0f })
            assertFalse(window.verify { fail() })
        }
        // A fresh replay may differ by exactly 200 ms; use its actual boundaries.
        assertTrue(window.selectHit(stale) { floatArrayOf(0.44f, 0.9f, 2f) })
        assertTrue(window.verify { assertEquals(1720 * 32, it.size) })
    }

    @Test fun replayExceptionsWipeAudioAndPropagateCancellation() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(FloatArray(70400) { -0.5f })
        val stale = floatArrayOf(0.96f, 2.32f)
        lateinit var copy: FloatArray
        assertFalse(window.selectHit(stale) { copy = it; error("decode failed") })
        assertTrue(copy.all { it == 0f })
        assertFalse(window.selectHit(stale) { copy = it; throw UnsatisfiedLinkError() })
        assertTrue(copy.all { it == 0f })
        try {
            window.selectHit(stale) { copy = it; throw CancellationException() }
            fail("cancellation swallowed")
        } catch (_: CancellationException) {
            assertTrue(copy.all { it == 0f })
        }
        assertFalse(window.verify { fail() })
    }

    @Test fun noisyBoundaryRecoversActualClippedWordForBothPaths() = runBlocking {
        val window = WakeSpeakerWindow()
        val word = voiced(600)
        window.append(FloatArray(3760 * 16) { -0.25f })
        window.append(roomNoise(80))
        window.append(word) // [3.84, 4.44], with the first 240 ms missing from the token range
        window.append(FloatArray(360 * 16) { 0.5f })
        val checkWord: (ByteArray) -> Unit = { pcm ->
            assertPcm(word, pcm)
            val audio = prepareSpeakerAudio(pcm)
            assertNull(audio.issue)
            assertEquals(600, audio.voicedMs)
        }
        assertTrue(window.select(floatArrayOf(4.08f, 4.28f)))
        assertTrue(window.verify { checkWord(it) })
        assertTrue(window.selectHit(floatArrayOf(0.24f, 0.44f)) { samples ->
            assertEquals(1280 * 16, samples.size) // aligned origin 3.52 s
            floatArrayOf(0.56f, 0.76f)
        })
        assertTrue(window.verify { checkWord(it) })
    }

    @Test fun noExtensionFromNoiseAnotherUtteranceOrUnboundedSpeech() = runBlocking {
        for (prefix in listOf(
            roomNoise(240),
            voiced(160) + roomNoise(40),
            voiced(260), // the onset lies outside the 240 ms search
            FloatArray(140 * 16) { -0.5f }, // abrupt level change at the token
            FloatArray(140 * 16) { -640 / 32768f }, // hard cut even though the RMS matches
        )) {
            val window = WakeSpeakerWindow()
            window.append(FloatArray(80 * 16))
            window.append(prefix)
            window.append(voiced(580))
            val first = 0.08f + prefix.size / 16000f
            assertTrue(window.select(floatArrayOf(first, first + 0.42f)))
            assertFalse(window.verify { fail("must not borrow even 20 ms") })
        }
    }

    @Test fun earlierVoiceAtSimilarLevelCannotMakeShortWakeLongEnough() = runBlocking {
        val window = WakeSpeakerWindow()
        val earlier = FloatArray(120 * 16) { i ->
            (1300 * kotlin.math.sin(i * Math.PI / 20)).toInt() / 32768f
        }
        window.append(FloatArray(80 * 16) + earlier + voiced(560))
        assertTrue(window.select(floatArrayOf(0.20f, 0.60f)))
        assertFalse(window.verify { fail("different attack before the token") })
    }

    @Test fun realOnsetStillTooShortCannotBorrowAcrossQuietGap() = runBlocking {
        val window = WakeSpeakerWindow()
        window.append(voiced(800) + roomNoise(60) + voiced(580))
        assertTrue(window.select(floatArrayOf(1.02f, 1.28f))) // 160 ms late, only 580 ms spoken
        assertFalse(window.verify { fail() })
    }

    // Deterministic PCM16: varying syllable energy and a nonzero room floor, not padded duration.
    private fun voiced(ms: Int) = FloatArray(ms * 16) { i ->
        val amplitude = 900 + 300 * (i / 320 % 5)
        (amplitude * kotlin.math.sin(i * Math.PI / 40)).toInt() / 32768f
    }

    private fun roomNoise(ms: Int) = FloatArray(ms * 16) { (it * 73 % 481 - 240) / 32768f }

    private fun assertPcm(expected: FloatArray, pcm: ByteArray) {
        assertEquals(expected.size * 2, pcm.size)
        for (i in expected.indices) {
            val sample = (pcm[2 * i].toInt() and 255) or (pcm[2 * i + 1].toInt() shl 8)
            assertEquals((expected[i] * 32768f).toInt(), sample)
        }
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotAMismatch() {
        runBlocking {
            val window = WakeSpeakerWindow()
            window.append(FloatArray(19200))
            assertTrue(window.select(floatArrayOf(0f, 1f)))
            window.verify { throw CancellationException() }
        }
    }
}
