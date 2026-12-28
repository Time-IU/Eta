package io.github.mangi.eta.agent.voice.audio

import kotlin.math.abs
import kotlin.math.sqrt

/** Recorder-thread only. 16 kHz mono; reads can split a 20 ms window. */
internal class OverlayPause private constructor(private val silenceMs: Int) {
    companion object {
        fun create(overlay: Boolean, hold: Boolean, silenceMs: Int): OverlayPause? =
            if (overlay && !hold && silenceMs > 0) OverlayPause(silenceMs) else null
    }

    private var sum = 0.0
    private var samples = 0
    private val recent = DoubleArray(40)
    private var windows = 0
    private var baseline = 0.0
    private var reference = 0.0
    private var floor = 0.0
    private var quietMs = 0
    private var fired = false

    fun sample(value: Double): Boolean {
        if (fired) return false
        sum += value * value
        if (++samples < 320) return false
        val rms = sqrt(sum / samples)
        samples = 0
        sum = 0.0
        // Only credit elevated silence already present before the utterance.
        if (windows == 10) {
            val initial = recent.take(10).sorted()
            if (initial[8] <= initial[1] * 1.35) baseline = initial[1]
        }
        recent[windows++ % recent.size] = rms
        // Require two sustained crests separated by a trough, not a single step,
        // click or a steady fan. The sixth loudest window rejects isolated peaks.
        if (rms >= 80 && windows >= 10) {
            val sorted = recent.sortedArray()
            val crest = sorted[recent.size - 6]
            if (crest >= 100 && rms >= crest * .8) {
                var first = 0
                var dip = 0
                var second = 0
                for (i in maxOf(0, windows - recent.size) until windows) {
                    val level = recent[i % recent.size]
                    if (level >= crest * .8) {
                        if (dip >= 2) second++ else { first++; dip = 0 }
                    } else if (first >= 3 && level <= crest * .52) dip++
                }
                if (second >= 3) reference = crest
            }
        }
        if (reference == 0.0 || rms > reference * .45 || rms > maxOf(115.0, minOf(baseline * 1.35, reference * .36))) {
            quietMs = 0
            return false
        }
        // Anchor the whole pause, not adjacent windows: even a slow rise resets it.
        if (quietMs == 0 || abs(rms - floor) > maxOf(24.0, floor * .28)) {
            floor = rms
            quietMs = 0
        }
        quietMs += 20
        fired = quietMs >= silenceMs
        return fired
    }
}
