package io.github.mangi.eta.agent.voice

import com.k2fsa.sherpa.onnx.KeywordSpotterResult

/** Per-attempt outcomes. No transcript, audio, score or embedding is retained. */
internal enum class WakeCheck {
    MISSED, UNALIGNED, SHORT, QUALITY, MISMATCH, UNAVAILABLE, DETECTED, VERIFIED;

    fun permitsWake(filtered: Boolean, captured: Long, current: Long) =
        captured == current && this == (if (filtered) VERIFIED else DETECTED)
}

internal fun KeywordSpotterResult.hasWakeTiming() =
    tokens.size >= 2 && tokens.size == timestamps.size && tokens.none { it.isBlank() }

/** Reject older hits in the replay, alternate pronunciations, and incomplete timing output. */
internal fun confirmedWakeTimes(
    original: KeywordSpotterResult,
    fresh: KeywordSpotterResult,
    finalBatch: Boolean,
): FloatArray? {
    if (!finalBatch || original.keyword.isBlank() || original.keyword != fresh.keyword ||
        !original.hasWakeTiming() || !fresh.hasWakeTiming() || !original.tokens.contentEquals(fresh.tokens)
    ) return null
    return fresh.timestamps
}

/** A matcher must both report MATCH and return normally. All other paths fail closed. */
internal suspend fun WakeSpeakerWindow.checkSpeaker(
    onDiagnostic: ((SpeakerDiagnostic) -> Unit)? = null,
    match: suspend (ByteArray, (SpeakerDiagnostic) -> Unit) -> Unit,
): WakeCheck {
    if (!hasSelection) return WakeCheck.UNALIGNED
    var reason = SpeakerReason.TOO_SHORT
    val completed = verify { pcm ->
        reason = SpeakerReason.ERROR
        match(pcm) {
            reason = it.reason
            onDiagnostic?.invoke(it)
        }
    }
    return when (reason) {
        SpeakerReason.MATCH -> if (completed) WakeCheck.VERIFIED else WakeCheck.UNAVAILABLE
        SpeakerReason.TOO_SHORT -> WakeCheck.SHORT
        SpeakerReason.NOISY, SpeakerReason.CLIPPED, SpeakerReason.TOO_QUIET -> WakeCheck.QUALITY
        SpeakerReason.MISMATCH -> WakeCheck.MISMATCH
        SpeakerReason.INVALID_TEMPLATE, SpeakerReason.ERROR -> WakeCheck.UNAVAILABLE
    }
}
