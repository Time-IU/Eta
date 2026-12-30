package io.github.mangi.eta.agent.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import io.github.mangi.eta.agent.voice.audio.SpeechErrorCode
import io.github.mangi.eta.agent.voice.audio.SpeechFailure
import io.github.mangi.eta.agent.voice.audio.SpeechRecorder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.util.AtomicFile

/** Saves only enrolled embeddings, outside Android and Eta's backup data. */
internal object SpeakerFilter {
    private val mutex = Mutex()
    // Settings UI and the wake service share the main process. A round may not outlive
    // an opt-in, threshold or template change, even when the switch is toggled back.
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()
    private fun file(context: Context) = context.noBackupFilesDir.resolve("speaker-campplus-v1")
    private fun prefs(context: Context) = context.getSharedPreferences("eta_speaker_filter", Context.MODE_PRIVATE)
    fun enrolled(context: Context) = file(context).isFile
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)
    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("enabled", enabled).apply()
        changes.update { it + 1 }
    }
    // Ignore both legacy scales, retaining their keys for rollback. Read one atomic snapshot.
    fun thresholds(context: Context): SpeakerThresholds {
        val saved = prefs(context).all
        val defaults = SpeakerThresholds()
        return SpeakerThresholds(
            independent = saved["threshold_independent"] as? Boolean ?: defaults.independent,
            unified = saved["threshold_unified"] as? Int ?: defaults.unified,
            wake = saved["threshold_wake"] as? Int ?: defaults.wake,
            command = saved["threshold_command"] as? Int ?: defaults.command,
        ).normalized()
    }

    fun setThresholds(context: Context, value: SpeakerThresholds) {
        val settings = value.normalized()
        prefs(context).edit()
            .putBoolean("threshold_independent", settings.independent)
            .putInt("threshold_unified", settings.unified)
            .putInt("threshold_wake", settings.wake)
            .putInt("threshold_command", settings.command)
            .apply()
        changes.update { it + 1 }
    }
    fun clear(context: Context) { setEnabled(context, false); AtomicFile(file(context)).delete() }

    class RejectedSegment(val issue: SpeakerSegmentIssue) : Exception()

    const val SEGMENT_LIMIT_SECONDS = SpeechRecorder.MAX_BYTES / (SpeechRecorder.RATE * 2)

    suspend fun captureSegment(
        context: Context,
        stop: CompletableDeferred<Unit>,
        scene: EnrollmentScene,
        onProgress: (Int) -> Unit,
    ): FloatArray {
        val pcm = ByteArray(SpeechRecorder.MAX_BYTES)
        try {
            val length = recordSegment(context, stop, pcm, scene, onProgress)
            return withContext(Dispatchers.Default) {
                val audio = prepareSpeakerAudio(pcm, length)
                try {
                    audio.enrollmentIssue()?.let { throw RejectedSegment(it) }
                    withModel(context) { extractEmbedding(it, audio.samples) }
                } finally { audio.samples.fill(0f) }
            }
        } finally { pcm.fill(0) }
    }

    private suspend fun recordSegment(
        context: Context,
        stop: CompletableDeferred<Unit>,
        pcm: ByteArray,
        scene: EnrollmentScene,
        onProgress: (Int) -> Unit,
    ): Int {
        val parent = currentCoroutineContext().job
        val lease = SpeechAudioLease(context) { parent.cancel() }
        try {
            lease.acquire(playback = false)
            // An active wake service may be finishing its last read after seeing the lease.
            val owner = Any()
            try {
                check(withTimeoutOrNull(4_000L) { wakeCaptureMutex.lock(owner); true } == true)
                return coroutineScope {
                    val recorder = SpeechRecorder(nearSpeech = scene.nearSpeech)
                    val producer = launch { recorder.record({}, {}) }
                    try {
                        collectSpeakerSegment(
                            recorder.frames, stop, pcm, SpeechRecorder.RATE * 2,
                            SEGMENT_LIMIT_SECONDS * 1_000L, onProgress,
                        )
                    } finally {
                        recorder.cancel()
                        producer.cancel()
                    }
                }
            } finally { if (wakeCaptureMutex.holdsLock(owner)) wakeCaptureMutex.unlock(owner) }
        } finally { lease.close() }
    }

    suspend fun saveEnrollment(context: Context, segments: List<FloatArray>) {
        if (segments.indices.any { !speakerSegmentConsistent(segments.take(it), segments[it]) }) {
            throw RejectedSegment(SpeakerSegmentIssue.INCONSISTENT)
        }
        replaceSpeakerTemplate(file(context), segments)
        changes.update { it + 1 }
    }

    suspend fun requireMatch(
        context: Context,
        pcm: ByteArray,
        timeReply: Boolean = false,
        onDiagnostic: (SpeakerDiagnostic) -> Unit = {},
    ) = match(context, pcm, thresholds(context), wakeKeyword = false, timeReply = timeReply, onDiagnostic = onDiagnostic)

    suspend fun requireWakeKeywordMatch(
        context: Context,
        pcm: ByteArray,
        settings: SpeakerThresholds,
        report: (SpeakerDiagnostic) -> Unit,
        onReference: ((WakeReference) -> Unit)? = null,
    ) = match(context, pcm, settings, wakeKeyword = true, onDiagnostic = report, onReference = onReference)

    private suspend fun match(
        context: Context,
        pcm: ByteArray,
        settings: SpeakerThresholds,
        wakeKeyword: Boolean,
        timeReply: Boolean = false,
        onDiagnostic: (SpeakerDiagnostic) -> Unit,
        onReference: ((WakeReference) -> Unit)? = null,
    ) {
        val threshold = settings.threshold(wakeKeyword)
        val job = currentCoroutineContext().job
        val result = try {
            withModel(context) { model ->
                val audio = prepareSpeakerAudio(pcm)
                try {
                    val dimension = model.dim()
                    val template = try {
                        file(context).inputStream().use { input ->
                            val size = input.channel.size()
                            require(size in 1L..MAX_TEMPLATE_BYTES.toLong())
                            val bytes = ByteArray(size.toInt())
                            java.io.DataInputStream(input).readFully(bytes)
                            require(input.read() == -1)
                            decodeSpeakerTemplate(bytes, dimension)
                        }
                    } catch (_: java.io.IOException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                    if (template == null) {
                        SpeakerDiagnostic(SpeakerReason.INVALID_TEMPLATE, threshold, audio.voicedMs)
                    } else {
                        // WakeSpeakerWindow holds at most four seconds: one scoring window.
                        var vector: FloatArray? = null
                        try {
                            val diagnostic = evaluateSpeaker(audio, threshold, template, wakeKeyword = wakeKeyword, timeReply = timeReply) {
                                job.ensureActive()
                                vector?.fill(0f)
                                extractEmbedding(model, it).also { result -> vector = result }
                            }
                            if (diagnostic.accepted && diagnostic.windows == 1 && onReference != null) {
                                vector?.let { onReference(WakeReference(it.copyOf(), audio.rawRms)) }
                            }
                            diagnostic
                        } finally { vector?.fill(0f) }
                    }
                } finally { audio.samples.fill(0f) }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: LinkageError) {
            onDiagnostic(SpeakerDiagnostic(SpeakerReason.ERROR, threshold))
            throw SpeechFailure(SpeechErrorCode.CONFIGURATION, context.getString(R.string.speaker_unavailable))
        } catch (error: Exception) {
            onDiagnostic(SpeakerDiagnostic(SpeakerReason.ERROR, threshold))
            throw error
        }
        onDiagnostic(result)
        if (!result.accepted) {
            val message = if (result.reason == SpeakerReason.TOO_SHORT) R.string.speaker_short else R.string.speaker_mismatch
            throw SpeechFailure(SpeechErrorCode.NO_SPEECH, context.getString(message))
        }
    }

    private var extractor: SpeakerEmbeddingExtractor? = null
    private val extractorLock = Any()

    private fun <T> useExtractor(context: Context, block: (SpeakerEmbeddingExtractor) -> T): T = synchronized(extractorLock) {
        val model = extractor ?: SpeakerEmbeddingExtractor(
            context.applicationContext.assets, SpeakerEmbeddingExtractorConfig(model = "eta-speaker/campplus.onnx"),
        ).also { extractor = it }
        block(model)
    }

    private suspend fun <T> withModel(context: Context, block: (SpeakerEmbeddingExtractor) -> T): T = mutex.withLock {
        withContext(Dispatchers.IO) { useExtractor(context, block) }
    }

    /** Blocking. Caller owns and clears the returned vector. */
    fun commandEmbedding(context: Context, samples: FloatArray): FloatArray =
        useExtractor(context) { extractEmbedding(it, samples) }

    private fun extractEmbedding(model: SpeakerEmbeddingExtractor, samples: FloatArray): FloatArray {
        val stream = model.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            stream.inputFinished()
            check(model.isReady(stream))
            return model.compute(stream).also {
                if (it.size != model.dim() || !(speakerCosine(it, it) > 0.99)) {
                    it.fill(0f)
                    error("Invalid speaker embedding")
                }
            }
        } finally { stream.release() }
    }
}
