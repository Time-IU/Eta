package io.github.mangi.eta.agent.voice.asr

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AppStrings

import io.github.mangi.eta.agent.voice.offline.OfflineAsrEngine
import io.github.mangi.eta.agent.voice.qwen.QwenAsrEngine
import io.github.mangi.eta.agent.voice.local.LocalSpeechEngine
import io.github.mangi.eta.agent.voice.EndpointSpeechAudioCapture
import io.github.mangi.eta.agent.voice.awaitWakeCaptureRevocation
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.SpeechCredentials
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import java.io.ByteArrayOutputStream
import io.github.mangi.eta.agent.voice.SpeakerDiagnostic
import io.github.mangi.eta.agent.voice.SpeakerReason
import io.github.mangi.eta.agent.voice.WakeReferences
import io.github.mangi.eta.agent.voice.TargetSpeechMask
import io.github.mangi.eta.agent.voice.SpeakerFilter
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import io.github.mangi.eta.agent.voice.audio.SpeechErrorCode
import io.github.mangi.eta.agent.voice.audio.SpeechFailure
import io.github.mangi.eta.agent.voice.audio.OverlayPause
import io.github.mangi.eta.agent.voice.audio.SpeechRecorder
import io.github.mangi.eta.agent.voice.audio.collectSpeechAudio
import io.github.mangi.eta.agent.voice.audio.speechFailure
import io.github.mangi.eta.agent.voice.audio.validateSpeechSettings



private enum class LockedCaptureEvent {
    START, POLICY, FIRST_FRAME, ENDPOINT_RAW, ENDPOINT_PCM, STOP_REQUESTED, STOP_ACCEPTED, STOP_REJECTED,
    STOP_DRAINED, DRAINED_WITHOUT_STOP, END,
}

internal data class SpeechInputState(
    val phase: EtaSpeechPhase = EtaSpeechPhase.IDLE,
    val preview: String = "",
    val level: Float = 0f,
    val progress: String = "",
    val error: String? = null,
    val configureAvailable: Boolean = false,
    val systemIssue: EtaSpeechIssue? = null,
    val downloadAvailable: Boolean = false,
    val holdToTalk: Boolean = false,
    val speakerDiagnostic: SpeakerDiagnostic? = null,
    val speakerRejection: SpeakerReason? = null,
) {
    val active: Boolean get() = phase != EtaSpeechPhase.IDLE
}

internal class SpeechInputController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val automaticEndpoint: Boolean = false,
    private val beforeCapture: () -> Unit = {},
    private val afterCapture: () -> Unit = {},
    private val refiner: SpeechTranscriptRefiner = SpeechTranscriptRefiner(),
    private val createRecorder: (() -> SpeechAudioCapture)? = null,
    private val pcmRecorder: (((() -> Boolean)?, OverlayPause?, () -> Unit) -> SpeechAudioCapture)? = null,
    private val recognizeStream: suspend (
        SpeechSettings,
        SpeechCredentials,
        ReceiveChannel<ByteArray>,
        () -> Unit,
        (String) -> Unit,
        () -> Unit,
        Int,
    ) -> String = ::recognizeSpeechStream,
    private val recognizeFile: suspend (
        Context,
        SpeechSettings,
        SpeechCredentials,
        ByteArray,
        (String) -> Unit,
    ) -> String = ::recognizeSpeechFile,
    private val recognizeOffline: suspend (
        Context,
        ReceiveChannel<ByteArray>,
        () -> Unit,
        (String) -> Unit,
        () -> Unit,
        Int,
    ) -> String = OfflineAsrEngine::recognize,
    private val recognizeQwen: suspend (
        Context, ReceiveChannel<ByteArray>, () -> Unit, (String) -> Unit, () -> Unit, Int,
    ) -> String = QwenAsrEngine::recognize,
    private val recognizeLocal: suspend (
        Context, ReceiveChannel<ByteArray>, () -> Unit, (String) -> Unit, () -> Unit, Int,
    ) -> String = LocalSpeechEngine::recognize,
    private val loadSettings: suspend () -> SpeechSettings = SpeechSettingsRepository::settings,
    private val loadCredentials: suspend () -> SpeechCredentials = { SpeechSettingsRepository.credentials(context) },
    private val overlayInput: Boolean = false,
    private val recognitionTest: Boolean = false,
    private val onHoldResult: ((String) -> Unit)? = null,
    private val onVerifiedLocalResult: ((String, Long) -> Unit)? = null,
    private val onResult: (String) -> Unit,
) {
    private val mutableState = MutableStateFlow(SpeechInputState())
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var finishRequested = false
    private var acceptLockedStop: ((SpeechAudioCapture) -> Boolean)? = null
    private var pendingLockedStop: CompletableDeferred<Unit>? = null
    private var job: Job? = null
    private var recorder: SpeechAudioCapture? = null
    private var lease: SpeechAudioLease? = null
    private var capturing = false
    private var system: EtaSpeechInput? = null
    private var pendingSystemResult: String? = null
    private var autoSubmit = false
    private var systemRefine = false
    private var systemCaptureAllowed: (() -> Boolean)? = null
    private var delivery: Job? = null

    /**
     * [holdToTalk] 表示用户按住说话：松手才结束，期间的停顿不会自动发送。
     * 停顿自动发送只对构造时声明 [automaticEndpoint] 的入口生效，聊天听写始终等待用户确认。
     */
    private var systemRecognition = false

    fun start(
        settings: SpeechSettings? = null,
        credentials: SpeechCredentials? = null,
        holdToTalk: Boolean = false,
        captureAllowed: (() -> Boolean)? = null,
        localOnly: Boolean = false,
        lockedTimeReply: Boolean = false,
        wakeReferenceToken: String? = null,
    ) {
        cancel()
        val session = generation
        // Only the local, auto-endpointing lock-screen route. One line per stage per capture.
        val lockedCapture = localOnly && automaticEndpoint
        val lockedEvents = if (lockedCapture) mutableSetOf<LockedCaptureEvent>() else null
        fun trace(event: LockedCaptureEvent, detail: String = "") {
            if (lockedEvents?.add(event) == true) Log.i("EtaLockedCapture", event.name + detail)
        }
        if (lockedCapture) acceptLockedStop = { audio ->
            trace(LockedCaptureEvent.STOP_REQUESTED)
            val accepted = captureAllowed?.invoke() != false && audio.finishIfRecording()
            trace(if (accepted) LockedCaptureEvent.STOP_ACCEPTED else LockedCaptureEvent.STOP_REJECTED)
            accepted
        }
        trace(LockedCaptureEvent.START)
        var diagnostic: SpeakerDiagnostic? = null
        var rejection: SpeakerReason? = null
        var verifiedSpeaker = false
        mutableState.value = SpeechInputState(
            phase = EtaSpeechPhase.STARTING,
            progress = AppStrings.get(R.string.voice_i18n_progress_connecting, "正在连接"),
            holdToTalk = holdToTalk,
        )
        job = scope.launch(Dispatchers.Main.immediate, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val speakerRevision = SpeakerFilter.revision.value
            val speakerChanges = launch {
                SpeakerFilter.revision.first { it != speakerRevision }
                if (generation == session) this@SpeechInputController.cancel()
            }
            val revocation = captureAllowed?.let { allowed ->
                launch {
                    awaitWakeCaptureRevocation(allowed)
                    if (generation == session) this@SpeechInputController.cancel()
                }
            }
            val reference = if (!holdToTalk && !lockedTimeReply && wakeReferenceToken != null)
                WakeReferences.take(wakeReferenceToken, speakerRevision) else null
            try {
                val rawConfig = (settings ?: loadSettings()).canonicalized()
                if (!rawConfig.recognitionEnabled || captureAllowed?.invoke() == false) return@launch
                if (localOnly && !rawConfig.asr.isLocal) return@launch
                val checkSpeaker = SpeakerFilter.enabled(context)
                if (checkSpeaker && !rawConfig.asr.isLocal) {
                    throw SpeechFailure(SpeechErrorCode.CONFIGURATION, context.getString(R.string.speaker_local_only))
                }
                val audioLease = SpeechAudioLease(context) {
                    if (generation == session) this@SpeechInputController.cancel()
                }.also { it.acquire(playback = false) }
                lease = audioLease
                systemRecognition = rawConfig.asr == AsrProvider.SYSTEM
                val offline = rawConfig.asr.isLocal || systemRecognition
                // Strict local recognition never opens either speech or provider credentials.
                val (config, secrets) = if (offline) rawConfig to null else {
                    val rawSecrets = credentials ?: loadCredentials()
                    SpeechSettingsRepository.resolveDeepSeekFallback(rawConfig, rawSecrets).also {
                        validateSpeechSettings(it.first, it.second, synthesis = false)
                    }
                }
                if (offline) mutableState.value = mutableState.value.copy(progress = "正在加载本机语音引擎")
                val endpointSilenceMs = if (automaticEndpoint && !holdToTalk) config.autoSendSilenceMs else 0
                trace(LockedCaptureEvent.POLICY, " silenceMs=$endpointSilenceMs lowContrast=${endpointSilenceMs > 0}")
                // Locked local ASR does not authorize stops; capture or the user must do so.
                val endpoint: () -> Unit = {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (!lockedCapture && endpointSilenceMs > 0 && generation == session && !finishRequested) {
                            AndroidAgentLogger.info("Eta speech endpoint code=pause silenceMs=$endpointSilenceMs")
                            finishCapture(pcmEndpoint = false)
                        }
                    }
                }
                if (systemRecognition) {
                    autoSubmit = endpointSilenceMs > 0
                    systemRefine = config.refineTranscript
                    systemCaptureAllowed = captureAllowed
                    startSystem(session, endpointSilenceMs, captureAllowed)
                    kotlinx.coroutines.awaitCancellation()
                }
                // Locked wake uses local-only ASR without setting overlayInput.
                val pause = OverlayPause.create(
                    overlayInput || lockedCapture, holdToTalk, endpointSilenceMs,
                )
                val onRawPause: () -> Unit = {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (generation == session) trace(LockedCaptureEvent.ENDPOINT_RAW)
                        if (generation == session && job?.isActive == true && capturing &&
                            !finishRequested && captureAllowed?.invoke() != false) {
                            AndroidAgentLogger.info("Eta overlay speech stage=raw_pause silenceMs=$endpointSilenceMs")
                            finishCapture(pcmEndpoint = true)
                        }
                    }
                }
                val pcmSource = createRecorder?.invoke() ?: pcmRecorder?.invoke(captureAllowed, pause, onRawPause)
                    ?: SpeechRecorder(captureAllowed, pause, onRawPause, nearSpeech = lockedCapture)
                val source = if (lockedCapture && checkSpeaker) {
                    // Release when the microphone stops, not after queued PCM drains or ASR finishes.
                    object : SpeechAudioCapture by pcmSource {
                        override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
                            kotlin.coroutines.coroutineContext.ensureActive()
                            if (generation != session || captureAllowed?.invoke() == false) throw CancellationException()
                            audioLease.withLockedCommandFocus { pcmSource.record(onReady, onLevel) }
                        }
                    }
                } else pcmSource
                val audio = if (endpointSilenceMs > 0) {
                    EndpointSpeechAudioCapture(source, endpointSilenceMs, lockedCapture = lockedCapture, wakeRms = if (checkSpeaker) reference?.rms else null, diagnostic = {
                        AndroidAgentLogger.info("Eta speech endpoint $it")
                    }, onFirstFrame = if (lockedEvents != null) ({
                        if (generation == session) trace(LockedCaptureEvent.FIRST_FRAME)
                    }) else null) {
                        // PCM proves capture started, even if Main has not applied onReady yet.
                        if (generation == session) {
                            trace(LockedCaptureEvent.ENDPOINT_PCM)
                            if (!finishRequested && (!lockedCapture || captureAllowed?.invoke() != false)) {
                                finishCapture(pcmEndpoint = true)
                            }
                        }
                    }
                } else source
                if (automaticEndpoint) AndroidAgentLogger.info(
                    "Eta speech endpoint policy=${if (endpointSilenceMs > 0) "adaptive_pcm" else "manual"} " +
                        "silenceMs=$endpointSilenceMs hold=$holdToTalk",
                )
                // Locked stop/cancel acts on the live source. The forwarding job owns
                // its output and closes it in finally, including on rejected stops.
                recorder = if (lockedCapture) pcmSource else audio
                fun update(transform: (SpeechInputState) -> SpeechInputState) {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (generation == session) mutableState.value = transform(mutableState.value)
                    }
                }
                val text = coroutineScope {
                    var recording: Job? = null
                    var drainedAfterStop = false
                    suspend fun requireLockedStop(drained: Boolean) {
                        if (!lockedCapture) return
                        pendingLockedStop?.await()
                        if (generation != session || captureAllowed?.invoke() == false) throw CancellationException()
                        if (!finishRequested || (drained && !drainedAfterStop)) {
                            throw SpeechFailure(
                                SpeechErrorCode.NO_SPEECH,
                                AppStrings.get(R.string.voice_i18n_no_speech_recognized, "没有识别到语音，请重试"),
                            )
                        }
                    }
                    val begin = begin@{
                        if (generation == session && !finishRequested && recording == null) {
                            if (captureAllowed?.invoke() == false) {
                                this@coroutineScope.cancel()
                                return@begin Unit
                            }
                            ensureActive()
                            beforeCapture()
                            // The hook may cancel/replace this session synchronously.
                            if (generation != session || finishRequested) return@begin Unit
                            ensureActive()
                            capturing = true
                            recording = launch {
                                try {
                                    audio.record(
                                        onReady = {
                                            update {
                                                if (finishRequested || it.phase != EtaSpeechPhase.STARTING) return@update it
                                                it.copy(
                                                    phase = EtaSpeechPhase.LISTENING,
                                                    progress = if (it.holdToTalk) {
                                                        AppStrings.get(
                                                            R.string.voice_i18n_progress_hold_to_talk,
                                                            "松开发送，移出取消",
                                                        )
                                                    } else if (endpointSilenceMs > 0) {
                                                        "正在等待停顿，点击完成结束"
                                                    } else if (config.asr.isLocal) {
                                                        "说完识别，非实时逐字；最长 30 秒"
                                                    } else {
                                                        AppStrings.get(
                                                            R.string.voice_i18n_progress_listening_tap_done,
                                                            "正在聆听，点击完成结束",
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                        onLevel = { level -> update {
                                            if (it.phase == EtaSpeechPhase.LISTENING) it.copy(level = level) else it
                                        } },
                                    )
                                    if (lockedCapture) {
                                        pendingLockedStop?.await()
                                        if (generation == session) recorder = null // record returned; no live source to abort
                                        drainedAfterStop = generation == session && finishRequested
                                        trace(if (drainedAfterStop) LockedCaptureEvent.STOP_DRAINED else LockedCaptureEvent.DRAINED_WITHOUT_STOP)
                                        // Do not wait for a decoder FINAL after natural/capped EOF.
                                        requireLockedStop(drained = true)
                                    }
                                } catch (cancelled: CancellationException) {
                                    // Child cancellation alone does not cancel a suspended recognizer.
                                    if (lockedCapture) this@coroutineScope.cancel(cancelled)
                                    throw cancelled
                                } finally {
                                    if (generation == session) releaseCapture()
                                }
                                update {
                                    it.copy(
                                        phase = EtaSpeechPhase.RECOGNIZING,
                                        level = 0f,
                                        progress = if (it.holdToTalk) {
                                            AppStrings.get(
                                                R.string.voice_i18n_progress_recognizing_and_sending,
                                                "正在识别并发送",
                                            )
                                        } else {
                                            AppStrings.get(R.string.voice_i18n_progress_recognizing, "正在识别")
                                        },
                                    )
                                }
                            }
                        }
                        Unit
                    }
                    try {
                        val recognized = when (config.asr) {
                            AsrProvider.SYSTEM -> error("System recognition uses its own recorder")
                            AsrProvider.LOCAL, AsrProvider.SHERPA_NCNN, AsrProvider.QWEN3_LOCAL -> recognizeLocal(
                                context, if (!checkSpeaker) audio.frames else {
                                    begin()
                                    val pcm = withTimeout(65_000) {
                                        val buffer = ByteArrayOutputStream()
                                        for (chunk in audio.frames) {
                                            check(buffer.size() + chunk.size <= SpeechRecorder.MAX_BYTES)
                                            buffer.write(chunk)
                                        }
                                        buffer.toByteArray()
                                    }
                                    recording?.join()
                                    ensureActive()
                                    requireLockedStop(drained = true)
                                    try {
                                        if (pause != null) AndroidAgentLogger.info("Eta overlay speech stage=verify")
                                        SpeakerFilter.requireMatch(context, pcm, timeReply = lockedCapture && lockedTimeReply) {
                                            if (recognitionTest) diagnostic = it
                                            if (overlayInput || localOnly) AndroidAgentLogger.info(
                                                "Eta speech verification stage=command mode=${if (localOnly) "locked" else "overlay"} " +
                                                    "reason=${it.reason.name} voicedMs=${it.voicedMs} windows=${it.windows}",
                                            )
                                            if (localOnly) {
                                                verifiedSpeaker = it.reason == SpeakerReason.MATCH
                                                if (!it.accepted) rejection = it.reason
                                            }
                                        }
                                    } catch (error: LinkageError) {
                                        throw SpeechFailure(SpeechErrorCode.CONFIGURATION, context.getString(R.string.speaker_unavailable))
                                    }
                                    ensureActive()
                                    if (SpeakerFilter.revision.value != speakerRevision) throw CancellationException()
                                    // Never derive authorization from selected or enhanced audio.
                                    val input = if (reference == null) pcm else kotlinx.coroutines.withContext(Dispatchers.Default) {
                                        val worker = coroutineContext
                                        val deadline = SystemClock.elapsedRealtime() + 1800L
                                        try {
                                            TargetSpeechMask.enhance(pcm, reference) { samples ->
                                                worker.ensureActive()
                                                check(SystemClock.elapsedRealtime() < deadline)
                                                SpeakerFilter.commandEmbedding(context, samples)
                                            }
                                        } catch (_: LinkageError) { pcm }
                                    }
                                    ensureActive()
                                    if (generation != session || captureAllowed?.invoke() == false ||
                                        SpeakerFilter.revision.value != speakerRevision) throw CancellationException()
                                    Channel<ByteArray>(1).apply {
                                        check(trySend(input).isSuccess)
                                        close()
                                    }
                                }, if (checkSpeaker) ({}) else begin,
                                { preview -> update { it.copy(preview = preview) } },
                                // Capture owns local endpointing; the old fixed-threshold service VAD
                                // otherwise cuts PCM independently before the shared stream is drained.
                                endpoint, 0,
                            )
                            AsrProvider.QWEN_REALTIME, AsrProvider.DOUBAO -> recognizeStream(
                                config,
                                requireNotNull(secrets),
                                audio.frames,
                                begin,
                                { preview -> update { it.copy(preview = preview) } },
                                endpoint,
                                endpointSilenceMs,
                            )
                            AsrProvider.MIMO, AsrProvider.QWEN_FLASH, AsrProvider.QWEN_FILE, AsrProvider.DEEPSEEK -> {
                                begin()
                                val wav = withTimeout(65_000) { collectSpeechAudio(audio.frames) }
                                // 关闭通道可能同步唤醒收集器，旧会话不能在取消传播完成前启动请求。
                                coroutineContext.ensureActive()
                                if (generation != session) throw CancellationException("Speech session replaced")
                                // Drain capture cleanup/foreground release before file decoding starts.
                                recording?.join()
                                coroutineContext.ensureActive()
                                if (generation != session) throw CancellationException("Speech session replaced")
                                recognizeFile(context, config, requireNotNull(secrets), wav) { progress ->
                                    update { it.copy(phase = EtaSpeechPhase.RECOGNIZING, progress = progress) }
                                }
                            }
                        }
                        if (lockedCapture) {
                            // EOF is not approval, even if buffered audio decodes to nonblank text.
                            requireLockedStop(drained = false)
                            recording?.join()
                            ensureActive()
                            requireLockedStop(drained = true)
                        }
                        recognized
                    } finally {
                        if (!lockedCapture) audio.cancel()
                        recording?.cancel()
                    }
                }
                if (pause != null) AndroidAgentLogger.info("Eta overlay speech stage=recognized blank=${text.isBlank()}")
                if (text.isBlank()) {
                    throw SpeechFailure(
                        SpeechErrorCode.NO_SPEECH,
                        AppStrings.get(R.string.voice_i18n_no_speech_recognized, "没有识别到语音，请重试"),
                    )
                }
                val final = refined(session, !offline && config.refineTranscript, text)
                coroutineContext.ensureActive()
                if (generation == session && captureAllowed?.invoke() != false && SpeakerFilter.revision.value == speakerRevision) {
                    val holdMode = mutableState.value.holdToTalk
                    if (lockedCapture) {
                        if (checkSpeaker && !verifiedSpeaker) throw CancellationException()
                        // FINAL and acknowledged drain are complete. Retire this generation
                        // before calling out, without cancelling the delivering coroutine.
                        job = null
                    }
                    this@SpeechInputController.cancel()
                    diagnostic?.let { mutableState.value = SpeechInputState(speakerDiagnostic = it) }
                    if (holdMode && onHoldResult != null) {
                        onHoldResult(final)
                    } else if (localOnly && verifiedSpeaker && onVerifiedLocalResult != null) {
                        onVerifiedLocalResult.invoke(final, speakerRevision)
                    } else {
                        onResult(final)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                if (generation == session) {
                    val failure = error.speechFailure()
                    AndroidAgentLogger.warn("Eta speech recognition failed: code=${failure.code} type=${error.javaClass.simpleName}")
                    this@SpeechInputController.cancel()
                    mutableState.value = SpeechInputState(
                        error = failure.userMessage,
                        speakerDiagnostic = diagnostic,
                        speakerRejection = rejection,
                        configureAvailable = failure.code == SpeechErrorCode.CONFIGURATION ||
                            failure.code == SpeechErrorCode.CREDENTIALS ||
                            failure.code == SpeechErrorCode.AUTHENTICATION,
                    )
                }
            } finally {
                reference?.clear()
                trace(LockedCaptureEvent.END)
                speakerChanges.cancel()
                revocation?.cancel()
                if (generation == session) this@SpeechInputController.cancel()
            }
        }
        job?.start()
    }

    /** 纠错失败不影响交付；只有纠错仍属于当前会话时才展示进度。 */
    private suspend fun refined(session: Long, refineTranscript: Boolean, text: String): String {
        if (!refineTranscript || generation != session) return text
        mutableState.value = mutableState.value.copy(
            phase = EtaSpeechPhase.RECOGNIZING,
            preview = text,
            progress = AppStrings.get(R.string.voice_i18n_progress_refining, "正在校对"),
            level = 0f,
        )
        return try {
            refiner.refine(text)
        } catch (error: Exception) {
            if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
            val failure = error.speechFailure()
            AndroidAgentLogger.warn("Eta speech refine skipped: code=${failure.code} type=${error.javaClass.simpleName}")
            text
        }
    }

    private fun deliverSystem(session: Long, text: String, captureAllowed: (() -> Boolean)?) {
        if (generation != session || text.isBlank()) return
        val held = mutableState.value.holdToTalk
        val refine = systemRefine
        pendingSystemResult = null
        finishRequested = true
        delivery = scope.launch(Dispatchers.Main.immediate) {
            val final = refined(session, refine, text)
            coroutineContext.ensureActive()
            if (generation == session && captureAllowed?.invoke() != false) {
                this@SpeechInputController.cancel()
                if (held && onHoldResult != null) onHoldResult.invoke(final) else onResult(final)
            }
        }
    }

    private fun startSystem(session: Long, endpointSilenceMs: Int, captureAllowed: (() -> Boolean)?) {
        fun update(transform: (SpeechInputState) -> SpeechInputState) {
            if (generation == session) mutableState.value = transform(mutableState.value)
        }
        system = EtaSpeechInput(context,
            onListening = { update { it.copy(phase = EtaSpeechPhase.LISTENING, progress = "正在聆听") } },
            onRecognizing = { update { it.copy(phase = EtaSpeechPhase.RECOGNIZING, progress = "正在识别") } },
            onLevel = { level -> update {
                                            if (it.phase == EtaSpeechPhase.LISTENING) it.copy(level = level) else it
                                        } },
            onPartial = { text -> update { it.copy(preview = text) } },
            onResult = { text ->
                if (generation == session) {
                    if (autoSubmit || finishRequested) deliverSystem(session, text, captureAllowed)
                    else {
                        pendingSystemResult = text
                        lease?.close(); lease = null
                        update { it.copy(phase = EtaSpeechPhase.LISTENING, preview = text,
                            progress = if (it.holdToTalk) "松开发送，移出取消" else "识别完成，点击完成插入", level = 0f) }
                    }
                }
            },
            onError = { issue ->
                if (generation == session) { lease?.close(); lease = null }
                update { SpeechInputState(error = context.getString(speechIssueMessage(issue)), systemIssue = issue,
                    configureAvailable = true, downloadAvailable = issue.kind == EtaSpeechIssueKind.DOWNLOAD_AVAILABLE) }
            },
            onDownloadStatus = { status -> update {
                SpeechInputState(progress = context.getString(when (status) {
                    EtaSpeechDownloadStatus.DOWNLOADING -> io.github.mangi.eta.R.string.voice_model_downloading
                    EtaSpeechDownloadStatus.SCHEDULED -> io.github.mangi.eta.R.string.voice_model_scheduled
                    EtaSpeechDownloadStatus.READY -> io.github.mangi.eta.R.string.voice_model_ready
                    EtaSpeechDownloadStatus.FAILED -> io.github.mangi.eta.R.string.voice_model_download_failed
                }), downloadAvailable = status == EtaSpeechDownloadStatus.FAILED)
            } },
            completeSilenceMs = endpointSilenceMs.takeIf { it > 0 },
            captureAllowed = captureAllowed,
        ).also { it.start() }
    }

    fun downloadModel() { system?.downloadModel() }

    fun finish() = finishCapture(pcmEndpoint = false)

    private fun finishCapture(pcmEndpoint: Boolean) {
        if (!mutableState.value.active || finishRequested) return
        pendingSystemResult?.let { deliverSystem(generation, it, systemCaptureAllowed); return }
        if (!pcmEndpoint && mutableState.value.phase == EtaSpeechPhase.STARTING) { cancel(); return }
        val session = generation
        val acceptStop = acceptLockedStop
        if (acceptStop != null) {
            val audio = recorder ?: return
            // The wrapper can still be draining after the source has already ended.
            // Only acknowledgement from the live source authorizes locked delivery.
            if (!capturing || job?.isActive != true || pendingLockedStop != null) return
            // Source shutdown may resume EOF readers before finishIfRecording returns.
            // They must wait for its verdict, not treat an in-flight attempt as approval.
            val pending = CompletableDeferred<Unit>()
            pendingLockedStop = pending
            try {
                val accepted = acceptStop(audio)
                if (generation != session) return
                if (!accepted) {
                    // There may be neither EOF nor a decoder callback after rejection.
                    cancel()
                    return
                }
                finishRequested = true
            } finally {
                if (generation == session) pendingLockedStop = null
                pending.complete(Unit)
            }
        } else {
            finishRequested = true
            recorder?.finish()
        }
        if (generation != session) return
        if (pcmEndpoint) AndroidAgentLogger.info("Eta speech endpoint code=pcm_stop")
        system?.finish()
        if (generation != session) return
        val progressText = if (mutableState.value.holdToTalk) {
            AppStrings.get(R.string.voice_i18n_progress_recognizing_and_sending, "正在识别并发送")
        } else {
            AppStrings.get(R.string.voice_i18n_progress_recognizing, "正在识别")
        }
        mutableState.value = mutableState.value.copy(phase = EtaSpeechPhase.RECOGNIZING, progress = progressText, level = 0f)
    }

    fun cancel() {
        generation++
        finishRequested = false
        acceptLockedStop = null
        pendingLockedStop = null
        // 先取消识别协程，避免关闭录音通道被当作正常录音完成而提交请求。
        job?.cancel(); job = null
        autoSubmit = false
        systemRefine = false
        systemCaptureAllowed = null
        delivery?.cancel(); delivery = null
        systemRecognition = false
        pendingSystemResult = null
        system?.cancel(); system = null
        recorder?.cancel(); recorder = null
        releaseCapture()
        lease?.close(); lease = null
        mutableState.value = SpeechInputState()
    }

    private fun releaseCapture() {
        if (capturing) afterCapture()
        capturing = false
    }
}


internal enum class EtaSpeechIssueKind { RECOGNITION, NO_SERVICE, SERVICE_TIMEOUT, DOWNLOAD_AVAILABLE, DOWNLOAD_PENDING }

internal data class EtaSpeechIssue(
    val errorCode: Int,
    val kind: EtaSpeechIssueKind = EtaSpeechIssueKind.RECOGNITION,
)

internal enum class EtaSpeechDownloadStatus { DOWNLOADING, SCHEDULED, READY, FAILED }

internal enum class EtaSpeechSupportDecision { START, DOWNLOAD, PENDING }

internal fun speechSupportDecision(support: RecognitionSupport, languageTag: String): EtaSpeechSupportDecision {
    val requested = Locale.forLanguageTag(languageTag)
    fun List<String>.containsLanguage() = any { offered ->
        val available = Locale.forLanguageTag(offered)
        available.language.equals(requested.language, ignoreCase = true) &&
            (available.country.isEmpty() || requested.country.isEmpty() ||
                available.country.equals(requested.country, ignoreCase = true)) &&
            (available.script.isEmpty() || requested.script.isEmpty() ||
                available.script.equals(requested.script, ignoreCase = true))
    }
    if (support.installedOnDeviceLanguages.containsLanguage() || support.onlineLanguages.containsLanguage()) {
        return EtaSpeechSupportDecision.START
    }
    if (support.pendingOnDeviceLanguages.containsLanguage()) return EtaSpeechSupportDecision.PENDING
    if (support.supportedOnDeviceLanguages.containsLanguage()) return EtaSpeechSupportDecision.DOWNLOAD
    // 服务给出的语言列表可能不完整；最终能否识别仍由 startListening 的回调决定。
    return EtaSpeechSupportDecision.START
}

/** 单次识别由浮窗持有；关闭、切换输入方式和重新唤醒都会使旧回调失效。 */
internal class EtaSpeechInput(
    private val context: Context,
    private val onListening: () -> Unit,
    private val onRecognizing: () -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onPartial: (String) -> Unit,
    private val onResult: (String) -> Unit,
    private val onError: (EtaSpeechIssue) -> Unit,
    private val onDownloadStatus: (EtaSpeechDownloadStatus) -> Unit,
    /** 期望的说完判定静音时长；系统服务可以忽略该提示，结果仍以服务回调为准。 */
    private val completeSilenceMs: Int? = null,
    private val captureAllowed: (() -> Boolean)? = null,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var downloadRecognizer: SpeechRecognizer? = null
    private var downloadSource: SystemSpeechRecognizer.Source? = null
    private var generation = 0
    private var preflightTimeout: Runnable? = null
    private var recognitionTimeout: Runnable? = null
    private var listeningStarted = false
    private var startedAt = 0L
    private var startupLatencyMs: Long? = null
    private val languageTag = Locale.getDefault().toLanguageTag()

    fun start() {
        cancel()
        startedAt = SystemClock.elapsedRealtime()
        val session = generation
        val selection = try {
            SystemSpeechRecognizer.select(context)
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn("Eta speech service selection failed: type=${error.javaClass.simpleName}")
            onError(EtaSpeechIssue(
                if (error is SecurityException) SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                else SpeechRecognizer.ERROR_CLIENT,
            ))
            return
        }
        if (selection == null) {
            AndroidAgentLogger.warn("Eta speech unavailable: reason=no_service")
            onError(EtaSpeechIssue(SpeechRecognizer.ERROR_CLIENT, EtaSpeechIssueKind.NO_SERVICE))
            return
        }
        val delegate = selection.recognizer
        val source = selection.source
        val intent = recognitionIntent()
        recognizer = delegate
        AndroidAgentLogger.info("Eta speech selected: source=${source.label}")

        fun current() = generation == session && recognizer === delegate
        fun fail(issue: EtaSpeechIssue) {
            if (!current()) return
            if (issue.kind == EtaSpeechIssueKind.DOWNLOAD_AVAILABLE) downloadSource = source
            AndroidAgentLogger.warn(
                "Eta speech failed: source=${source.label} code=${issue.errorCode} kind=${issue.kind} " +
                    "startupMs=${startupLatencyMs ?: SystemClock.elapsedRealtime() - startedAt}",
            )
            releaseRecognition()
            onError(issue)
        }
        fun begin() {
            if (!current() || listeningStarted) return
            if (captureAllowed?.invoke() == false) { cancel(); return }
            preflightTimeout?.let(handler::removeCallbacks)
            preflightTimeout = null
            listeningStarted = true
            recognitionTimeout = Runnable {
                fail(EtaSpeechIssue(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, EtaSpeechIssueKind.SERVICE_TIMEOUT))
            }.also { handler.postDelayed(it, RECOGNITION_TIMEOUT_MS) }
            try {
                delegate.startListening(intent)
            } catch (error: RuntimeException) {
                AndroidAgentLogger.warn("Eta speech start failed: source=${source.label} type=${error.javaClass.simpleName}")
                fail(EtaSpeechIssue(
                    if (error is SecurityException) SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                    else SpeechRecognizer.ERROR_CLIENT,
                ))
            }
        }

        var listenerSet = false
        try {
            delegate.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (!current()) return
                    startupLatencyMs = SystemClock.elapsedRealtime() - startedAt
                    AndroidAgentLogger.info(
                        "Eta speech ready: source=${source.label} startupMs=$startupLatencyMs",
                    )
                    onListening()
                }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (current()) onLevel((rmsdB / 10f).coerceIn(0f, 1f))
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (current()) onRecognizing()
                }
                override fun onError(error: Int) = fail(EtaSpeechIssue(error))
                override fun onResults(results: Bundle?) {
                    if (!current()) return
                    val text = results.text()
                    AndroidAgentLogger.info("Eta speech completed: source=${source.label}")
                    releaseRecognition()
                    if (text.isBlank()) onError(EtaSpeechIssue(SpeechRecognizer.ERROR_NO_MATCH)) else onResult(text)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (current()) partialResults.text().takeIf(String::isNotBlank)?.let(onPartial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            listenerSet = true
            preflightTimeout = Runnable {
                if (current() && !listeningStarted) {
                    AndroidAgentLogger.info("Eta speech support timed out: source=${source.label}")
                    begin()
                }
            }.also { handler.postDelayed(it, SUPPORT_TIMEOUT_MS) }
            delegate.checkRecognitionSupport(intent, context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                    if (!current() || listeningStarted) return
                    val decision = speechSupportDecision(recognitionSupport, languageTag)
                    AndroidAgentLogger.info("Eta speech support: source=${source.label} decision=$decision")
                    when (decision) {
                        EtaSpeechSupportDecision.START -> begin()
                        EtaSpeechSupportDecision.DOWNLOAD -> fail(
                            EtaSpeechIssue(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, EtaSpeechIssueKind.DOWNLOAD_AVAILABLE),
                        )
                        EtaSpeechSupportDecision.PENDING -> fail(
                            EtaSpeechIssue(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, EtaSpeechIssueKind.DOWNLOAD_PENDING),
                        )
                    }
                }
                override fun onError(error: Int) {
                    if (!current() || listeningStarted) return
                    AndroidAgentLogger.info("Eta speech support unavailable: source=${source.label} code=$error")
                    begin()
                }
            })
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn(
                "Eta speech setup failed: source=${source.label} phase=${if (listenerSet) "support" else "listener"} " +
                    "type=${error.javaClass.simpleName}",
            )
            if (listenerSet) begin() else fail(EtaSpeechIssue(SpeechRecognizer.ERROR_CLIENT))
        }
    }

    fun downloadModel() {
        val source = downloadSource ?: return
        releaseDownload()
        val delegate = try {
            SystemSpeechRecognizer.create(context, source)
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn("Eta speech model request failed: source=${source.label} type=${error.javaClass.simpleName}")
            onDownloadStatus(EtaSpeechDownloadStatus.FAILED)
            return
        }
        downloadRecognizer = delegate
        onDownloadStatus(EtaSpeechDownloadStatus.DOWNLOADING)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                delegate.triggerModelDownload(recognitionIntent())
                downloadSource = null
                // Android 13 没有下载回调，保留识别器到入口取消，避免服务连接前请求就被销毁。
                onDownloadStatus(EtaSpeechDownloadStatus.SCHEDULED)
                return
            }
            delegate.triggerModelDownload(recognitionIntent(), context.mainExecutor, object : ModelDownloadListener {
                private fun current() = downloadRecognizer === delegate
                override fun onProgress(completedPercent: Int) {
                    if (current()) onDownloadStatus(EtaSpeechDownloadStatus.DOWNLOADING)
                }
                override fun onSuccess() {
                    if (!current()) return
                    AndroidAgentLogger.info("Eta speech model ready: source=${source.label}")
                    downloadSource = null
                    releaseDownload()
                    onDownloadStatus(EtaSpeechDownloadStatus.READY)
                }
                override fun onScheduled() {
                    if (!current()) return
                    AndroidAgentLogger.info("Eta speech model scheduled: source=${source.label}")
                    downloadSource = null
                    releaseDownload()
                    onDownloadStatus(EtaSpeechDownloadStatus.SCHEDULED)
                }
                override fun onError(error: Int) {
                    if (!current()) return
                    AndroidAgentLogger.warn("Eta speech model request failed: source=${source.label} code=$error")
                    releaseDownload()
                    onDownloadStatus(EtaSpeechDownloadStatus.FAILED)
                }
            })
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn("Eta speech model request failed: source=${source.label} type=${error.javaClass.simpleName}")
            releaseDownload()
            onDownloadStatus(EtaSpeechDownloadStatus.FAILED)
        }
    }

    fun finish() {
        if (!listeningStarted) {
            cancel()
            onError(EtaSpeechIssue(SpeechRecognizer.ERROR_NO_MATCH))
            return
        }
        try {
            recognizer?.stopListening()
            onRecognizing()
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn("Eta speech stop failed: type=${error.javaClass.simpleName}")
            releaseRecognition()
            onError(EtaSpeechIssue(SpeechRecognizer.ERROR_CLIENT))
        }
    }

    fun cancel() {
        releaseRecognition()
        releaseDownload()
        downloadSource = null
    }

    private fun releaseRecognition() {
        generation++
        preflightTimeout?.let(handler::removeCallbacks)
        recognitionTimeout?.let(handler::removeCallbacks)
        preflightTimeout = null
        recognitionTimeout = null
        listeningStarted = false
        startedAt = 0L
        startupLatencyMs = null
        val previous = recognizer
        recognizer = null
        try {
            previous?.destroy()
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn("Eta speech release failed: type=${error.javaClass.simpleName}")
        }
    }

    private fun releaseDownload() {
        val previous = downloadRecognizer
        downloadRecognizer = null
        try {
            previous?.destroy()
        } catch (error: RuntimeException) {
            AndroidAgentLogger.warn("Eta speech model release failed: type=${error.javaClass.simpleName}")
        }
    }

    private fun recognitionIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        .apply {
            completeSilenceMs?.let {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, it.toLong())
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, it.toLong())
            }
        }

    private fun Bundle?.text(): String =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()

    private companion object {
        const val SUPPORT_TIMEOUT_MS = 750L
        const val RECOGNITION_TIMEOUT_MS = 30_000L
    }
}

internal fun speechIssueMessage(issue: EtaSpeechIssue): Int = when (issue.kind) {
    EtaSpeechIssueKind.NO_SERVICE -> io.github.mangi.eta.R.string.voice_speech_no_service
    EtaSpeechIssueKind.SERVICE_TIMEOUT -> io.github.mangi.eta.R.string.voice_speech_service_timeout
    EtaSpeechIssueKind.DOWNLOAD_AVAILABLE -> io.github.mangi.eta.R.string.voice_model_needed
    EtaSpeechIssueKind.DOWNLOAD_PENDING -> io.github.mangi.eta.R.string.voice_model_pending
    EtaSpeechIssueKind.RECOGNITION -> when (issue.errorCode) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> io.github.mangi.eta.R.string.voice_audio_permission
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> io.github.mangi.eta.R.string.voice_no_speech
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> io.github.mangi.eta.R.string.voice_speech_network_error
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> io.github.mangi.eta.R.string.voice_speech_service_error
        SpeechRecognizer.ERROR_AUDIO -> io.github.mangi.eta.R.string.voice_speech_audio_error
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> io.github.mangi.eta.R.string.voice_speech_busy
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> io.github.mangi.eta.R.string.voice_speech_rate_limited
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> io.github.mangi.eta.R.string.voice_language_not_supported
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> io.github.mangi.eta.R.string.voice_language_unavailable
        else -> io.github.mangi.eta.R.string.voice_speech_unavailable
    }
}
