package io.github.mangi.eta.agent.voice

import kotlin.math.sqrt

/** Conservative energy VAD, not a neural speech/noise classifier. PCM16 LE, mono, 16 kHz.
 * Uses the sample clock, never wall time/network latency. No audio is retained or modified.
 */
internal class SpeechEndpointDetector(
    private val silenceMs: Int,
    private val lockedCapture: Boolean = false,
    wakeRms: Double? = null,
) {
    private val relative = wakeRms?.takeIf { it in 500.0..18000.0 }?.let { RelativePause(it, silenceMs) }

    // The wake level bounds the model; it is not a distance or identity measurement.
    private class RelativePause(private val wake: Double, private val ms: Int) {
        private var onset = 0
        private var near = 0.0
        private var floor = 0.0
        private var quiet = 0L
        private var returns = 0L
        private var above = 0
        fun accept(level: Double, sparse: Boolean): Boolean {
            if (sparse || level > wake * 3.5) {
                onset = 0; quiet = 0; returns = 0; above = 0
                return false
            }
            if (level >= wake * 0.62) {
                if (++onset >= 10) near = if (near == 0.0) level else near * .9 + level * .1
            } else onset = 0
            val low = minOf(wake, near) * .13
            if (near == 0.0 || level > minOf(wake, near) * .24) {
                quiet = 0; returns = 0; above = 0
                return false
            }
            if (level <= low) {
                floor = if (floor == 0.0) maxOf(40.0, level) else floor * .92 + level * .08
                returns++
                above = 0
            } else if (floor == 0.0 || level > maxOf(low, floor * 3.5) || ++above > 7) {
                quiet = 0; returns = 0
                return false
            }
            quiet++
            return quiet * 20 >= ms && returns * 2 >= quiet && above == 0
        }
    }
    private data class Level(val rms: Double, val sparse: Boolean)
    // A supplementary endpoint vote only. No audio selection, gain or speaker decisions.
    private val background = if (lockedCapture) ReturningBackground(silenceMs) else null
    private class ReturningBackground(private val pauseMs: Int) {
        private val start = DoubleArray(10)
        private var count = 0
        private var ceiling = 0.0
        private var floor = 0.0
        private var strong = 0
        private var heard = false
        private var quiet = 0L
        private var low = 0L

        fun observe(level: Double, sparse: Boolean): Boolean {
            if (count < start.size) {
                start[count++] = if (sparse) 0.0 else level
                if (count == start.size) {
                    start.sort()
                    floor = start[2]
                    val high = start[8]
                    // Only trust an existing variable bed, never learn a new voice as background.
                    if (floor >= 45 && high in floor * 1.45..minOf(650.0, floor * 4)) ceiling = high * 1.10
                }
                return false
            }
            if (ceiling == 0.0) return false
            if (!heard) {
                strong = if (!sparse && level >= ceiling * 4) strong + 1 else 0
                heard = strong >= 10
                return false
            }
            if (sparse || level > ceiling) {
                quiet = 0
                low = 0
                return false
            }
            quiet++
            if (level <= floor * 1.20) low++
            return quiet * 20 >= pauseMs && low * 4 >= quiet
        }
    }
    private val lowContrast = if (lockedCapture) LowContrastPause(silenceMs) else null

    // A separate, opt-in sample-clock path. A stable measured floor and two sustained
    // crests with a trough between them are required; no global energy threshold changes.
    private class LowContrastPause(private val silenceMs: Int) {
        private var floor: Double? = null
        private var candidate = 0.0
        private var floorRun = 0
        private var crestRun = 0
        private var firstCrestAge = 0
        private var troughRun = 0
        private var troughSeen = false
        private var armed = false
        private var quietWindows = 0L

        fun observe(rms: Double, sparse: Boolean): Boolean {
            if (sparse) {
                floorRun = 0
                clearEvidence()
                quietWindows = 0
                return false
            }
            val measuredFloor = floor
            if (measuredFloor == null) {
                // Require 200 ms at a stable level. Do not estimate it from one quiet window.
                if (floorRun == 0 || kotlin.math.abs(rms - candidate) > maxOf(8.0, candidate * 0.10)) {
                    candidate = rms
                    floorRun = 0
                }
                if (++floorRun == 10) floor = candidate
                return false
            }
            val floorBand = maxOf(8.0, measuredFloor * 0.14)
            if (armed) {
                // Count only consecutive received windows at the observed floor; a
                // resumed syllable, raised noise or click breaks the whole pause.
                if (kotlin.math.abs(rms - measuredFloor) <= floorBand) quietWindows++ else quietWindows = 0
                return quietWindows * 20 >= silenceMs
            }
            if (firstCrestAge > 0 && ++firstCrestAge > 40) clearEvidence() // 800 ms envelope
            if (rms >= measuredFloor + maxOf(22.0, measuredFloor * 0.26)) {
                troughRun = 0
                if (++crestRun == 4) { // 80 ms, not an impulse or a one-window fluctuation
                    if (troughSeen) armed = true else if (firstCrestAge == 0) firstCrestAge = 1
                }
            } else {
                crestRun = 0
                if (firstCrestAge > 0 && rms <= measuredFloor + floorBand) {
                    if (++troughRun == 2) troughSeen = true
                } else troughRun = 0
            }
            return false
        }

        private fun clearEvidence() {
            crestRun = 0
            firstCrestAge = 0
            troughRun = 0
            troughSeen = false
        }
    }

    private val windowSamples = 320 // 20 ms, independent of capture frame boundaries
    private val calibration = ArrayList<Level>(10)
    private var noiseFloor = 40.0
    private var energy = 0.0
    private var peak = 0.0
    private var raisedLimit = 0.0
    private val plateauLevels = DoubleArray(6) // 120 ms of RMS, oldest first
    private var plateauWindows = 0
    private var samples = 0
    private var lowByte = -1
    private val recent = DoubleArray(25) // 500 ms of RMS, oldest first
    private var silenceSamples = 0L
    private var armed = false
    private var voiceLevel = 0.0
    private var pauseLevel = 0.0
    private val pendingLevels = DoubleArray(3) // defer a click vs. a restart for up to 60 ms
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
                    calibration.add(Level(rms, sparse))
                    if (calibration.size == 10) {
                        // Bounded startup calibration: do not learn immediate loud speech as noise.
                        // Replay energies (not PCM) so speech at capture start still counts.
                        noiseFloor = (calibration.filterNot { it.sparse }.minOfOrNull { it.rms } ?: 40.0)
                            .coerceIn(40.0, 600.0)
                        for ((level, impulse) in calibration) triggered = observeWindow(level, impulse) || triggered
                    }
                } else {
                    triggered = observeWindow(rms, sparse) || triggered
                }
            }
        }
        return triggered
    }

    private fun observeWindow(rms: Double, sparse: Boolean): Boolean {
        if (ended) return false
        if (observe(rms, sparse)) return true
        if (lowContrast?.observe(rms, sparse) != true && background?.observe(rms, sparse) != true &&
            relative?.accept(rms, sparse) != true) return false
        ended = true
        return true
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

    private fun remember(rms: Double) {
        recent.copyInto(recent, startIndex = 1)
        recent[recent.lastIndex] = rms
    }

    private fun resetPause() {
        silenceSamples = 0
        pendingWindows = 0
        raisedLimit = 0.0
        plateauWindows = 0
        recent.fill(0.0) // a restart needs its own evidence for a new drop
    }

    private fun defer(rms: Double) {
        if (pendingWindows < pendingLevels.size) pendingLevels[pendingWindows++] = rms
    }

    private fun steadyRaisedFloor(rms: Double): Boolean {
        plateauLevels.copyInto(plateauLevels, startIndex = 1)
        plateauLevels[plateauLevels.lastIndex] = rms
        if (plateauWindows < plateauLevels.size) plateauWindows++
        if (plateauWindows < plateauLevels.size) return true // provisional; cannot endpoint yet
        // Compare adjacent 60 ms averages. Frame-to-frame jitter around one
        // floor is OK, but a sustained change in the envelope is not a pause.
        val earlier = plateauLevels[0] + plateauLevels[1] + plateauLevels[2]
        val later = plateauLevels[3] + plateauLevels[4] + plateauLevels[5]
        return maxOf(earlier, later) <= minOf(earlier, later) * 1.12
    }

    private fun observe(rms: Double, sparse: Boolean): Boolean {
        if (ended) return false
        if (sparse) {
            // A peak with little sustained energy is neither speech evidence
            // nor an endpoint. Bridge at most two such windows on return to quiet.
            remember(0.0)
            if (silenceSamples > 0) {
                defer(0.0)
                if (pendingWindows == pendingLevels.size) resetPause()
            } else {
                pendingWindows = 0
            }
            return false
        }
        if (!armed) {
            val high = maxOf(170.0, noiseFloor * 2.6)
            // At power-key startup calibration may itself contain speech. Check
            // actual preceding windows against the drop, not a smoothed peak.
            if (hasVoice(maxOf(75.0, rms / 0.55, rms + 45.0))) {
                armed = true
                voiceLevel = rms / 0.55
                noiseFloor = rms.coerceIn(40.0, 600.0)
            } else {
                remember(rms)
                if (rms >= high && hasVoice(high)) {
                    armed = true
                    voiceLevel = rms
                } else if (rms < maxOf(115.0, noiseFloor * 1.85)) {
                    noiseFloor = (noiseFloor * 0.95 + rms * 0.05).coerceIn(40.0, 600.0)
                }
                return false
            }
        }

        // Ordinary capture keeps the historical raised-floor heuristic. In locked capture
        // a newly raised plateau is not evidence of quiet: it may be softer speech.
        val high = maxOf(170.0, noiseFloor * 2.6)
        val low = minOf(maxOf(115.0, noiseFloor * 1.85), maxOf(75.0, voiceLevel * 0.85))
        if (!lockedCapture && silenceSamples == 0L && rms >= high && hasVoice(rms / 0.55)) {
            raisedLimit = rms * 1.3
            plateauWindows = 0
        }
        val plateau = raisedLimit > 0 && rms <= raisedLimit
        val rising = silenceSamples > 0 && rms >= 75 && rms > pauseLevel * 1.45
        if (rising || (!plateau && (rms >= high || (rms >= low && rms > voiceLevel * 0.75)))) {
            if (silenceSamples == 0L) remember(rms)
            // Hold off even at the deadline until a click and a restart diverge.
            defer(rms)
            if (pendingWindows == pendingLevels.size) {
                if (silenceSamples > 0) {
                    resetPause()
                    // Keep the onset once it proves sustained, not just the third window.
                    pendingLevels.copyInto(recent, destinationOffset = recent.size - pendingLevels.size)
                }
                voiceLevel = rms
            }
            return false
        }
        if (plateau && !steadyRaisedFloor(rms)) {
            resetPause()
            remember(rms)
            voiceLevel = rms
            return false
        }
        if (silenceSamples > 0) silenceSamples += pendingWindows * windowSamples
        pendingWindows = 0
        pauseLevel = if (silenceSamples == 0L) rms else pauseLevel * 0.9 + rms * 0.1
        silenceSamples += windowSamples
        if (silenceSamples >= silenceMs.toLong() * 16 && (!plateau || plateauWindows == plateauLevels.size)) {
            ended = true
            return true
        }
        return false
    }
}

// Voice-wake turns use automatic endpointing even if the normal input is manual.
internal fun wakeCommandPauseMs(configured: Int): Int = configured.takeIf { it > 0 } ?: 900
