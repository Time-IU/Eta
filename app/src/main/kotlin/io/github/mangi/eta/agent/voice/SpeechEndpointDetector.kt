package io.github.mangi.eta.agent.voice

import kotlin.math.sqrt

/** Conservative energy VAD, not a neural speech/noise classifier. PCM16 LE, mono, 16 kHz.
 * Uses the sample clock, never wall time/network latency. No audio is retained or modified.
 */
internal class SpeechEndpointDetector(private val silenceMs: Int) {
    private val windowSamples = 320 // 20 ms, independent of capture frame boundaries
    private val calibration = ArrayList<Double>(10)
    private var noiseFloor = 40.0
    private var energy = 0.0
    private var peak = 0.0
    private var raisedLimit = 0.0
    private var plateauMin = 0.0
    private var plateauMax = 0.0
    private var samples = 0
    private var lowByte = -1
    private val recent = DoubleArray(25) // 500 ms of RMS, oldest first
    private var silenceSamples = 0L
    private var armed = false
    private var voiceLevel = 0.0
    private var pauseLevel = 0.0
    private var pendingWindows = 0
    private var ended = false

    fun diagnostic() = "armed=$armed raised=${raisedLimit > 0} pauseMs=${silenceSamples / 16} ended=$ended"

    fun accept(pcm: ByteArray): Boolean {
        if (silenceMs <= 0 || ended) return false
        var triggered = false
        for (byte in pcm) {
            if (lowByte < 0) { lowByte = byte.toInt() and 255; continue }
            val sample = (lowByte or (byte.toInt() shl 8)).toShort().toDouble()
            lowByte = -1
            peak = maxOf(peak, kotlin.math.abs(sample))
            energy += sample * sample
            if (++samples == windowSamples) {
                val rms = sqrt(energy / samples)
                val sparse = peak > rms * 8
                peak = 0.0
                samples = 0
                energy = 0.0
                if (calibration.size < 10) {
                    calibration.add(rms)
                    if (calibration.size == 10) {
                        // Bounded startup calibration: do not learn immediate loud speech as noise.
                        // Replay energies (not PCM) so speech at capture start still counts.
                        noiseFloor = calibration.minOrNull()!!.coerceIn(40.0, 600.0)
                        for (value in calibration) triggered = observe(value) || triggered
                    }
                } else {
                    triggered = observe(rms, sparse) || triggered
                }
            }
        }
        return triggered
    }

    // Require 160 ms in total, counting only runs of at least 60 ms. A loud
    // click must not raise an average enough to turn flat noise into speech.
    private fun hasVoice(threshold: Double): Boolean {
        var run = 0
        var total = 0
        for (level in recent) {
            if (level < threshold) {
                run = 0
            } else {
                run++
                if (run == 3) total += 3 else if (run > 3) total++
            }
        }
        return total >= 8
    }

    private fun observe(rms: Double, sparse: Boolean = false): Boolean {
        if (ended) return false
        if (!armed) {
            val high = maxOf(170.0, noiseFloor * 2.6)
            // At power-key startup calibration may itself contain speech. Check
            // actual preceding windows against the drop, not a smoothed peak.
            if (hasVoice(maxOf(75.0, rms / 0.55, rms + 45.0))) {
                armed = true
                voiceLevel = rms / 0.55
                noiseFloor = rms.coerceIn(40.0, 600.0)
            } else {
                recent.copyInto(recent, startIndex = 1)
                recent[recent.lastIndex] = rms
                if (rms >= high && hasVoice(high)) {
                    armed = true
                    voiceLevel = rms
                } else if (rms < maxOf(115.0, noiseFloor * 1.85)) {
                    noiseFloor = (noiseFloor * 0.95 + rms * 0.05).coerceIn(40.0, 600.0)
                }
                return false
            }
        }

        // A quiet startup can freeze high below the eventual room noise. Require
        // sustained contrast, not a single peak, before accepting a higher plateau.
        val high = maxOf(170.0, noiseFloor * 2.6)
        val low = minOf(maxOf(115.0, noiseFloor * 1.85), maxOf(75.0, voiceLevel * 0.85))
        if (silenceSamples == 0L && rms >= high && !sparse && hasVoice(rms / 0.55)) {
            raisedLimit = rms * 1.3
            plateauMin = rms
            plateauMax = rms
        }
        // A lower, modulated syllable is not a stationary noise floor. Count
        // only the current stable stretch, including its first 20 ms window.
        if (raisedLimit > 0 && rms <= raisedLimit && !sparse) {
            plateauMin = minOf(plateauMin, rms)
            plateauMax = maxOf(plateauMax, rms)
            if (plateauMax > plateauMin * 1.12) {
                silenceSamples = 0
                pendingWindows = 0
                plateauMin = rms
                plateauMax = rms
                raisedLimit = if (rms >= high) rms * 1.3 else 0.0
            }
        }
        val plateau = raisedLimit > 0 && rms <= raisedLimit
        val rising = silenceSamples > 0 && rms >= 75 && rms > pauseLevel * 1.45
        if (rising || (!plateau && (rms >= high || (rms >= low && rms > voiceLevel * 0.75)))) {
            if (silenceSamples == 0L) {
                recent.copyInto(recent, startIndex = 1)
                recent[recent.lastIndex] = rms
            }
            // Hold off even at the deadline until a click and a restart diverge.
            if (pendingWindows < 3) pendingWindows++
            if (pendingWindows >= 3) {
                if (silenceSamples > 0) {
                    recent.fill(0.0) // a restart needs its own evidence for a new drop
                    raisedLimit = 0.0
                }
                silenceSamples = 0
                voiceLevel = rms
            }
            return false
        }
        if (silenceSamples > 0 && pendingWindows < 3) silenceSamples += pendingWindows * windowSamples
        pendingWindows = 0
        pauseLevel = if (silenceSamples == 0L) rms else pauseLevel * 0.9 + rms * 0.1
        silenceSamples += windowSamples
        if (silenceSamples >= silenceMs.toLong() * 16) {
            ended = true
            return true
        }
        return false
    }
}
