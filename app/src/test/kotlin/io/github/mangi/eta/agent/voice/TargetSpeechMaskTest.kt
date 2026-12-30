package io.github.mangi.eta.agent.voice

import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class TargetSpeechMaskTest {
    private val reference = WakeReference(floatArrayOf(1f, 0f), 3000.0)

    private fun tone(i: Int, hz: Int) = sin(2 * PI * hz * i / 16000)

    private fun signal(size: Int = 40960, sample: (Int) -> Double): ByteArray {
        val bytes = ByteArray(size * 2)
        for (i in 0 until size) {
            val envelope = if (i / 1280 % 2 == 0) 0.5 else 1.0
            val v = (sample(i) * envelope).roundToInt()
            bytes[i * 2] = v.toByte()
            bytes[i * 2 + 1] = (v shr 8).toByte()
        }
        return bytes
    }

    private fun amplitude(pcm: ByteArray, hz: Int, range: IntRange): Double = abs(range.sumOf { i ->
        val v = (pcm[2 * i].toInt() and 255) or (pcm[2 * i + 1].toInt() shl 8)
        v * tone(i, hz)
    })

    @Test fun separatesSimultaneousTonesAndKeepsWeakEnding() {
        val pcm = signal { i ->
            val target = when {
                i < 10240 -> 0
                i < 35840 -> 8000
                else -> 600
            }
            target * tone(i, 500) + 1600 * tone(i, 1500)
        }
        val original = pcm.copyOf()
        val temporary = mutableListOf<FloatArray>()
        val out = TargetSpeechMask.enhance(pcm, reference) { samples ->
            temporary += samples
            fun energy(hz: Int) = abs(samples.indices.sumOf { samples[it] * tone(it, hz) })
            val vector = if (energy(500) > energy(1500)) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
            temporary += vector
            vector
        }
        assertArrayEquals(original, pcm)
        assertEquals(pcm.size, out.size)
        assertArrayEquals(floatArrayOf(1f, 0f), reference.embedding, 0f)
        assertTrue(temporary.isNotEmpty() && temporary.all { a -> a.all { it == 0f } })
        fun ratio(hz: Int, range: IntRange) = amplitude(out, hz, range) / amplitude(original, hz, range)
        val mixed = 15360 until 30720
        assertTrue(ratio(500, mixed) > 0.90)
        assertTrue(ratio(1500, mixed) in 0.1..0.65)
        assertTrue(ratio(500, 37120 until 40960) > 0.80)
    }

    @Test fun cleanSpeechAndQuieterSameSpectrumAreUntouched() {
        val pcm = signal { (if (it < 10240) 1000 else 6000) * tone(it, 500) }
        assertSame(pcm, TargetSpeechMask.enhance(pcm, reference) { floatArrayOf(1f, 0f) })
        var calls = 0
        assertSame(pcm, TargetSpeechMask.enhance(pcm, reference) {
            if (calls++ == 0) floatArrayOf(0f, 1f) else floatArrayOf(1f, 0f)
        })
        assertTrue(calls > 1)
    }

    @Test fun boundsInferenceAndRejectsUnsupportedInput() {
        val pcm = signal(240000) { 5000 * tone(it, 500) }
        var calls = 0
        assertSame(pcm, TargetSpeechMask.enhance(pcm, reference) { calls++; floatArrayOf(0f, 1f) })
        assertTrue(calls in 1..10)
        for (input in listOf(pcm.copyOf(24000), pcm.copyOf(480002), pcm.copyOf(60001), ByteArray(64000))) {
            assertSame(input, TargetSpeechMask.enhance(input, reference) { throw AssertionError("unexpected inference") })
        }
    }

    @Test fun failedInferenceFallsBackButCancellationEscapes() {
        val pcm = signal { 5000 * tone(it, 500) }
        val invalid = floatArrayOf(Float.NaN, 1f)
        assertSame(pcm, TargetSpeechMask.enhance(pcm, reference) { invalid })
        assertTrue(invalid.all { it == 0f })
        assertSame(pcm, TargetSpeechMask.enhance(pcm, reference) { error("model unavailable") })
        val cancelled = CancellationException()
        try {
            TargetSpeechMask.enhance(pcm, reference) { throw cancelled }
            fail("cancellation swallowed")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
    }
}
