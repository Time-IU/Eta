package io.github.mangi.eta.agent.voice

import kotlin.math.abs
import kotlin.math.sqrt

private const val FRAME = 320 // 20 ms mono PCM16LE, 16 kHz

internal class SpeakerAudio(
    val samples: FloatArray,
    val issue: SpeakerSegmentIssue?,
    private val clearFrames: Int,
    private val clippedFrames: Int = 0,
    val rawRms: Double = 0.0,
) {
    val voicedMs get() = samples.size / 16
    fun enrollmentIssue(): SpeakerSegmentIssue? = when {
        clippedFrames > 0 -> SpeakerSegmentIssue.CLIPPED
        issue != null -> issue
        voicedMs < 2500 -> SpeakerSegmentIssue.SILENT
        clearFrames < 125 -> SpeakerSegmentIssue.TOO_QUIET
        else -> null
    }
}

private fun ByteArray.sample(i: Int): Int =
    (this[2 * i].toInt() and 255) or (this[2 * i + 1].toInt() shl 8)

/** Analyze before gain. Only compact the private model input, never the ASR buffer. */
internal fun prepareSpeakerAudio(pcm: ByteArray, length: Int = pcm.size): SpeakerAudio {
    require(length in 0..pcm.size && length % 2 == 0)
    val frames = length / (FRAME * 2)
    val rms = DoubleArray(frames)
    var clippedFrames = 0
    val noisy = BooleanArray(frames)
    for (i in rms.indices) {
        var power = 0L
        var rails = 0
        var crossings = 0
        var previous = 0
        repeat(FRAME) { j ->
            val value = pcm.sample(i * FRAME + j)
            if (abs(value) >= 32760) rails++
            if ((value xor previous) < 0) crossings++
            previous = value
            power += value.toLong() * value
        }
        // Discard damaged frames before measuring levels, duration or gain.
        if (rails >= 16) {
            clippedFrames++
            continue
        }
        rms[i] = sqrt(power.toDouble() / FRAME)
        noisy[i] = rms[i] >= 80 && crossings in 115..215
    }
    // Skipped frames have zero RMS and sort first.
    val levels = rms.sortedArray()
    val low = levels.getOrNull(clippedFrames + (frames - clippedFrames) / 10) ?: 0.0
    val high = levels.getOrNull(clippedFrames + (frames - clippedFrames) * 9 / 10) ?: 0.0
    // Cap the floor estimate for continuous speech without a quiet lead-in.
    val gate = (low * 1.35).coerceAtMost(high * 0.32).coerceAtLeast(65.0)
    val keep = BooleanArray(frames) { i ->
        rms[i] >= gate || (rms[i] >= gate * 0.55 &&
            ((i > 0 && rms[i - 1] >= gate) || (i + 1 < frames && rms[i + 1] >= gate)))
    }
    // Same population for the noise fraction numerator and denominator.
    val broadband = keep.indices.count { keep[it] && noisy[it] }
    val count = keep.count { it }
    val clear = rms.count { it >= maxOf(gate, 300.0) }
    val issue = when {
        clippedFrames > 1 || (clippedFrames == 1 && count == 0) -> SpeakerSegmentIssue.CLIPPED
        count == 0 -> SpeakerSegmentIssue.SILENT
        broadband > count * 0.6 || (low >= 350 && high < low * 1.6 && high > low) -> SpeakerSegmentIssue.NOISY
        rms.count { it >= maxOf(gate, 120.0) } < count * 0.2 -> SpeakerSegmentIssue.TOO_QUIET
        else -> null
    }
    val samples = FloatArray(count * FRAME)
    var peak = 1
    var power = 0.0
    var index = 0
    for (i in rms.indices) if (keep[i]) {
        power += rms[i] * rms[i]
        repeat(FRAME) { j ->
            val value = pcm.sample(i * FRAME + j)
            peak = maxOf(peak, abs(value))
            samples[index++] = value.toFloat()
        }
    }
    val rawRms = if (count > 0) sqrt(power / count) else 0.0
    if (count > 0) {
        val gain = minOf(8.0, 3000.0 / rawRms, 31000.0 / peak) / 32768.0
        for (i in samples.indices) samples[i] = (samples[i] * gain).toFloat()
    }
    return SpeakerAudio(samples, issue, clear, clippedFrames, rawRms)
}
