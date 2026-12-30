package io.github.mangi.eta.agent.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.KeywordSpotterResult
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val WAKE_VERIFICATION_ROUNDS = 4
internal const val WAKE_VERIFICATION_SECONDS = 6
internal val wakeCaptureMutex = Mutex()

// Verification takes the same capture mutex and suppresses hits still in flight after a round.
@Volatile private var verificationQuietUntil = 0L
internal fun wakeVerificationSuppressesListening() = SystemClock.elapsedRealtime() < verificationQuietUntil

internal fun createWakeSpotter(context: Context, keyword: WakeKeyword, sensitivity: WakeSensitivity) =
    KeywordSpotter(context.assets, KeywordSpotterConfig(
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig("eta-wake/encoder.onnx", "eta-wake/decoder.onnx", "eta-wake/joiner.onnx"),
            tokens = "eta-wake/tokens.txt", numThreads = 1,
        ), keywordsFile = keyword.asset,
        keywordsThreshold = sensitivity.threshold,
    ))

internal class WakeVerificationResult(val check: WakeCheck, val diagnostic: SpeakerDiagnostic?)

/** Test the live keyword and speaker gates locally, without dispatching any wake action. */
internal suspend fun verifyWakeRound(
    context: Context,
    phrase: WakePhrase,
    customText: String,
    sensitivity: WakeSensitivity,
    onReady: suspend () -> Unit,
): WakeVerificationResult {
    val parent = currentCoroutineContext().job
    val lease = SpeechAudioLease(context) { parent.cancel() }
    try {
        lease.acquire(playback = false)
        return checkNotNull(withTimeoutOrNull(15_000) {
            withContext(Dispatchers.IO) {
                val keyword = WakeOptions.keyword(context, phrase, customText)
                val spotter = createWakeSpotter(context, keyword, sensitivity)
                try {
                    var diagnostic: SpeakerDiagnostic? = null
                    val check = checkWakeRound(
                        context, spotter, keyword, { parent.isActive }, WAKE_VERIFICATION_SECONDS * 1000L,
                        onReady = { withContext(Dispatchers.Main.immediate) { onReady() } },
                        verifying = true,
                        onDiagnostic = { diagnostic = it },
                    )
                    WakeVerificationResult(check, if (check == WakeCheck.MISSED) null else diagnostic)
                } finally { spotter.release() }
            }
        })
    } finally {
        verificationQuietUntil = SystemClock.elapsedRealtime() + 1000
        lease.close()
    }
}

/** Both verification and background listening release the microphone before checking the hit. */
internal suspend fun checkWakeRound(
    context: Context,
    spotter: KeywordSpotter,
    keyword: WakeKeyword,
    allowed: () -> Boolean,
    windowMs: Long = 110_000,
    onReady: suspend () -> Unit = {},
    verifying: Boolean = false,
    onDiagnostic: ((SpeakerDiagnostic) -> Unit)? = null,
    beforeRecording: () -> Boolean = { true },
    onReleased: () -> Unit = {},
    onKeywordHit: () -> Unit = {},
    onWakeReference: ((String) -> Unit)? = null,
): WakeCheck {
    val owner = currentCoroutineContext().job
    val revision = SpeakerFilter.revision.value
    val filtered = SpeakerFilter.enabled(context)
    var reference: WakeReference? = null
    val speaker = if (filtered) WakeSpeakerWindow() else null
    fun active() = owner.isActive && SpeakerFilter.revision.value == revision &&
        allowed() && SpeakerFilter.enabled(context) == filtered
    try {
        val detected = wakeCaptureMutex.withLock {
            try {
                readWakeKeyword(spotter, keyword, ::active, windowMs, onReady, verifying, speaker, beforeRecording)
            } finally { onReleased() }
        } ?: return WakeCheck.MISSED
        onKeywordHit()
        if (!active()) return WakeCheck.MISSED
        if (speaker == null) return WakeCheck.DETECTED
        if (!detected.hasWakeTiming()) return WakeCheck.UNALIGNED
        val aligned = speaker.selectHit(detected.timestamps) { samples ->
            replayWakeHit(spotter, keyword, detected, samples, ::active)
        }
        if (!aligned) return WakeCheck.UNALIGNED
        if (!active()) return WakeCheck.MISSED
        val thresholds = SpeakerFilter.thresholds(context)
        val checked = speaker.checkSpeaker(if (verifying) onDiagnostic else null) { pcm, report ->
            SpeakerFilter.requireWakeKeywordMatch(context, pcm, thresholds, report,
                onReference = if (verifying || onWakeReference == null) null else { value -> reference = value },
            )
        }
        if (!active() || SpeakerFilter.thresholds(context) != thresholds) return WakeCheck.MISSED
        if (checked == WakeCheck.VERIFIED && onWakeReference != null) {
            reference?.let {
                val token = WakeReferences.offer(it, revision)
                reference = null
                onWakeReference(token)
            }
        }
        return checked
    } finally {
        reference?.clear()
        speaker?.clear()
    }
}

// A decoder silence reset can leave token times relative to a later segment, while the
// Android result lacks the segment offset. Never guess it or match arbitrary older audio.
private fun replayWakeHit(
    spotter: KeywordSpotter,
    keyword: WakeKeyword,
    detected: KeywordSpotterResult,
    samples: FloatArray,
    allowed: () -> Boolean,
): FloatArray? {
    if (!allowed()) return null
    val fresh = spotter.createStream(keyword.streamKeywords)
    try {
        fresh.acceptWaveform(samples, 16000)
        while (allowed() && spotter.isReady(fresh)) {
            spotter.decode(fresh)
            val result = spotter.getResult(fresh)
            if (result.keyword.isNotEmpty()) {
                return confirmedWakeTimes(detected, result, allowed() && !spotter.isReady(fresh))
            }
        }
        return null
    } finally { fresh.release() }
}

@SuppressLint("MissingPermission")
private suspend fun readWakeKeyword(
    spotter: KeywordSpotter,
    keyword: WakeKeyword,
    allowed: () -> Boolean,
    windowMs: Long,
    onReady: suspend () -> Unit,
    verifying: Boolean,
    speaker: WakeSpeakerWindow?,
    beforeRecording: () -> Boolean,
): KeywordSpotterResult? {
    if (!allowed()) return null
    val rate = 16000
    val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    check(min > 0)
    val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400))
    try {
        check(audio.state == AudioRecord.STATE_INITIALIZED)
        var stream = spotter.createStream(keyword.streamKeywords)
        try {
            if (!allowed() || !beforeRecording()) return null
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            onReady()
            val pcm = ShortArray(1600)
            val waveform = FloatArray(pcm.size)
            var pendingSamples = 0
            var quietFrames = 0
            var gated = false
            val preroll = ArrayDeque<FloatArray>(3)
            val expires = SystemClock.elapsedRealtime() + windowMs
            while (allowed() && SystemClock.elapsedRealtime() < expires) {
                currentCoroutineContext().ensureActive()
                // Never let a stalled microphone hold the wake lease after revocation.
                val unitsRead = audio.read(pcm, pendingSamples, pcm.size - pendingSamples, AudioRecord.READ_NON_BLOCKING)
                val silenced = audio.activeRecordingConfiguration?.isClientSilenced == true
                if (unitsRead == 0 && !silenced) {
                    delay(20)
                    continue
                }
                if (unitsRead <= 0 || silenced) {
                    check(!verifying) { "Verification microphone unavailable" }
                    return null
                }
                if (!allowed()) return null
                val count = pendingSamples + unitsRead
                if (count < pcm.size) {
                    pendingSamples = count
                    delay(20)
                    continue
                }
                pendingSamples = 0
                var peak = 0
                for (i in 0 until count) {
                    val sample = pcm[i].toInt()
                    peak = maxOf(peak, kotlin.math.abs(sample))
                    waveform[i] = sample / 32768f
                }
                quietFrames = if (peak < 80) quietFrames + 1 else 0
                if (quietFrames >= 8) {
                    if (!gated) {
                        if (speaker == null) spotter.reset(stream) else {
                            // Use a fresh timestamp origin; reset can retain decoder lookahead.
                            stream.release()
                            stream = spotter.createStream(keyword.streamKeywords)
                            speaker.clear()
                        }
                        gated = true
                    }
                    if (preroll.size == 3) preroll.removeFirst()
                    preroll.addLast(waveform.copyOf(count))
                    continue
                }
                if (gated) {
                    gated = false
                    for (frame in preroll) {
                        stream.acceptWaveform(frame, rate)
                        speaker?.append(frame)
                    }
                    preroll.clear()
                }
                stream.acceptWaveform(waveform, rate)
                speaker?.append(waveform)
                while (allowed() && spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val result = spotter.getResult(stream)
                    if (keyword.matches(result.keyword)) return result
                }
            }
        } finally { stream.release() }
    } finally { audio.release() }
    return null
}
