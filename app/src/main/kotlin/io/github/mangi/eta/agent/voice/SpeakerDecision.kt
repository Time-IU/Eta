package io.github.mangi.eta.agent.voice

internal const val MIN_WAKE_VOICED_MS = 600

internal data class SpeakerThresholds(
    val independent: Boolean = false,
    val unified: Int = 40,
    val wake: Int = 40,
    val command: Int = 45,
) {
    fun normalized() = copy(
        unified = unified.coerceIn(20, 70), wake = wake.coerceIn(20, 70), command = command.coerceIn(20, 70),
    )

    fun threshold(wakeKeyword: Boolean): Double = when {
        !independent -> unified
        wakeKeyword -> wake
        else -> command
    }.coerceIn(20, 70) / 100.0
}

internal enum class SpeakerReason { MATCH, TOO_SHORT, TOO_QUIET, CLIPPED, NOISY, MISMATCH, INVALID_TEMPLATE, ERROR }

internal data class SpeakerDiagnostic(
    val reason: SpeakerReason,
    val threshold: Double,
    val voicedMs: Int = 0,
    val score: Double? = null,
    val windows: Int = 0,
    val legacy: Boolean = false,
    val shortWake: Boolean = false,
) {
    val accepted get() = reason == SpeakerReason.MATCH
}

/** Balanced disjoint windows cover even the tail. Require consensus as well as a passing mean. */
internal fun evaluateSpeaker(
    audio: SpeakerAudio,
    threshold: Double,
    template: SpeakerTemplate,
    wakeKeyword: Boolean = false,
    timeReply: Boolean = false,
    extract: (FloatArray) -> FloatArray,
): SpeakerDiagnostic {
    // Count only the retained, preprocessed frames, not the raw KWS interval.
    val shortWake = wakeKeyword && audio.voicedMs in MIN_WAKE_VOICED_MS until 1000
    val shortTime = timeReply && audio.voicedMs in MIN_WAKE_VOICED_MS until 1000
    val reason = when (audio.issue) {
        SpeakerSegmentIssue.CLIPPED -> SpeakerReason.CLIPPED
        SpeakerSegmentIssue.NOISY -> SpeakerReason.NOISY
        SpeakerSegmentIssue.TOO_QUIET -> SpeakerReason.TOO_QUIET
        SpeakerSegmentIssue.SILENT -> SpeakerReason.TOO_SHORT
        else -> if (audio.voicedMs < 1000 && !shortWake && !shortTime) SpeakerReason.TOO_SHORT else SpeakerReason.MISMATCH
    }
    val base = SpeakerDiagnostic(
        reason, threshold, audio.voicedMs, legacy = template.segments.isEmpty(), shortWake = shortWake,
    )
    if (reason != SpeakerReason.MISMATCH) return base
    val count = if (audio.voicedMs < 5000) 1 else (audio.voicedMs + 2999) / 3000
    val samples = audio.samples
    val scores = DoubleArray(count) { i ->
        val part = samples.copyOfRange(i * samples.size / count, (i + 1) * samples.size / count)
        try { template.score(extract(part)) } finally { part.fill(0f) }
    }
    val mean = scores.average()
    val accepted = mean >= base.threshold && scores.count { it >= base.threshold } > count / 2 &&
        scores.all { it >= base.threshold - 0.12 }
    return base.copy(reason = if (accepted) SpeakerReason.MATCH else reason, score = mean, windows = count)
}
