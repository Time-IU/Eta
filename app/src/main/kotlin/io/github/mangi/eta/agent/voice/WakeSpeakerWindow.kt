package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One KWS stream, including only the preroll actually submitted to that stream. */
internal class WakeSpeakerWindow {
    private companion object {
        const val RATE = 16000
        const val REPLAY_GRID = 5120 // 320 ms, relative to the original stream
        const val REPLAY_CONTEXT = 1050 * 16
        const val MAX_SPAN_CHANGE = 200 * 16
        const val MAX_ONSET_LEAD = 240 * 16
        const val FRAME = 10 * 16
        const val QUIET_FRAMES = 4
    }

    private val ring = ShortArray(4 * RATE)
    private var written = 0
    private val oldest get() = maxOf(0, written - ring.size)
    private var start = 0
    private var end = 0
    val hasSelection: Boolean get() = end > start

    fun clear() {
        ring.fill(0)
        written = 0
        start = 0
        end = 0
    }

    fun append(frame: FloatArray) {
        for (sample in frame) ring[written++ % ring.size] = (sample * 32768f).toInt().toShort()
    }

    fun select(times: FloatArray): Boolean = select(tokenRange(times))

    /**
     * Only stale hits may have a segment-relative clock. [replay] must use a fresh stream and
     * return relative seconds only for the same keyword and tokens in the final decode batch.
     * Its audio is borrowed for this call only.
     */
    fun selectHit(times: FloatArray, replay: (FloatArray) -> FloatArray?): Boolean {
        val hit = tokenRange(times)
        if (select(hit)) return true
        if (hit == null || hit.last >= written - RATE) return false
        val span = hit.last - hit.first
        if (span > ring.size) return false

        // Round back for context, but never replay a partially overwritten grid interval.
        val wanted = (written - span - REPLAY_CONTEXT) / REPLAY_GRID
        val earliest = (oldest + REPLAY_GRID - 1) / REPLAY_GRID
        val origin = maxOf(wanted, earliest) * REPLAY_GRID
        if (written - origin < span) return false
        val samples = FloatArray(written - origin) { ring[(origin + it) % ring.size] / 32768f }
        return try {
            val timesAgain = replay(samples) ?: return false
            if (timesAgain.size != times.size) return false
            val confirmed = tokenRange(timesAgain, origin) ?: return false
            if (abs(confirmed.last - confirmed.first - span) > MAX_SPAN_CHANGE) return false
            select(confirmed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        } finally {
            samples.fill(0f)
        }
    }

    // Validate in the decoder's own clock before adding the exact sample offset.
    private fun tokenRange(times: FloatArray, origin: Int = 0): IntRange? {
        if (times.size < 2) return null
        var previous = 0f
        for (time in times) {
            if (!time.isFinite() || time < previous) return null
            previous = time
        }
        val first = (times.first() * RATE).roundToInt()
        val last = (times.last() * RATE).roundToInt()
        if (first >= last || last > written - origin) return null
        return (origin + first)..(origin + last)
    }

    private fun select(hit: IntRange?): Boolean {
        start = 0
        end = 0
        if (hit == null || hit.first < oldest || hit.last !in (written - RATE)..written) return false
        start = speechStart(hit.first)
        // The final timestamp marks a token, not its end. Exclude later decoder lookahead.
        end = minOf(written, hit.last + 160 * 16)
        return true
    }

    // Accept only a continuous attack up to the token, preceded by a clear 40 ms quiet run.
    // Never cross a dip looking for more speech, or take the limit itself as an onset.
    private fun speechStart(first: Int): Int {
        val earliest = maxOf(oldest + QUIET_FRAMES * FRAME, first - MAX_ONSET_LEAD)
        if (first - FRAME < earliest || first + FRAME > written) return first
        var next = rms(first)
        if (next < 120.0) return first
        val quiet = (next / 3).coerceIn(65.0, 250.0)
        var weakest = next
        var edge = first
        while (edge - FRAME >= earliest) {
            val level = rms(edge - FRAME)
            if (level <= quiet) break
            if (level < 120.0 || level > next * 3 || next > level * 3) return first
            weakest = minOf(weakest, level)
            next = level
            edge -= FRAME
        }
        if (first - edge < 2 * FRAME) return first
        val floor = minOf(quiet, weakest / 3)
        for (i in 1..QUIET_FRAMES) if (rms(edge - i * FRAME) > floor) return first
        // A similarly loud but different source must not supply missing duration.
        // Only use a voiced onset that also stays continuous across the token boundary.
        if (first + 2 * FRAME > written || hardCutAt(first)) return first
        val reference = slope(first)
        if (reference <= 0.0) return first
        for (offset in edge until first step FRAME) {
            val ratio = slope(offset) / reference
            if (ratio !in 0.60..1.67) return first
        }
        return edge
    }

    // Similar frame levels can hide a splice. Reject a step larger than twice any nearby step.
    private fun hardCutAt(first: Int): Boolean {
        fun delta(i: Int) = abs(ring[i % ring.size] - ring[(i - 1) % ring.size])
        val jump = delta(first)
        if (jump < 120) return false
        for (i in first - FRAME + 1 until first + FRAME) {
            if (i != first && delta(i) * 2 >= jump) return false
        }
        return true
    }

    // Normalized first-difference energy is insensitive to gain. Check overlapping
    // 20 ms frames, rejecting an abrupt change even if the splice lands at a zero.
    private fun slope(offset: Int): Double {
        var power = 0L
        var diff = 0L
        var previous = ring[offset % ring.size].toInt()
        for (i in offset + 1 until offset + 2 * FRAME) {
            val value = ring[i % ring.size].toInt()
            val step = value - previous
            power += value.toLong() * value
            diff += step.toLong() * step
            previous = value
        }
        return if (power > 0L) sqrt(diff.toDouble() / power) else 0.0
    }

    private fun rms(offset: Int): Double {
        var power = 0L
        for (i in offset until offset + FRAME) {
            val sample = ring[i % ring.size].toInt()
            power += sample.toLong() * sample
        }
        return sqrt(power.toDouble() / FRAME)
    }

    suspend fun verify(match: suspend (ByteArray) -> Unit): Boolean {
        if (end - start < MIN_WAKE_VOICED_MS * 16) return false
        val pcm = ByteArray((end - start) * 2)
        return try {
            for (i in 0 until end - start) {
                val sample = ring[(start + i) % ring.size].toInt()
                pcm[2 * i] = sample.toByte()
                pcm[2 * i + 1] = (sample shr 8).toByte()
            }
            match(pcm)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        } finally {
            pcm.fill(0)
        }
    }
}
