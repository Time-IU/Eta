package io.github.mangi.eta.agent.voice

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.asr.SpeechInputController
import io.github.mangi.eta.agent.voice.ui.AssistantVoiceEntry
import io.github.mangi.eta.agent.voice.ui.EtaSpeechState
import io.github.mangi.eta.agent.voice.ui.EtaVoicePanelColors
import io.github.mangi.eta.agent.voice.ui.drawVoiceCushion
import io.github.mangi.eta.agent.voice.ui.EtaAssistantEdgeGlow
import io.github.mangi.eta.agent.voice.ui.EtaAssistantWave
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.agent.voice.ui.rememberEtaVoicePanelColors
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.AgentAppTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import io.github.mangi.eta.agent.voice.LockedWakeTurn.Route
import io.github.mangi.eta.agent.voice.LockedWakeWindow.Stage
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** No agent session, screen context, persisted state or draft previews on keyguard. */
class EtaLockedWakeActivity : ComponentActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val guard get() = getSystemService(KeyguardManager::class.java)
    private val interactive get() = getSystemService(PowerManager::class.java)?.isInteractive == true
    private var status by mutableIntStateOf(R.string.locked_wake_starting)
    private var registered = false
    private val startup = LockedWakeStartup(SystemClock.elapsedRealtime())
    private val reply = LockedWakeReply()
    private val mismatch = LockedWakeReply(LockedWakeWindow.NOTICE_MS)
    private var mismatchJob: Job? = null
    private val started get() = reply.started
    private var replyJob: Job? = null
    @Volatile private var foreground = false
    private var resumed = false
    private var transcript: String? = null
    private var continuing = false
    private var dismissalConfirmed = false
    private val wakeWindow = LockedWakeWindow()
    private val turn = LockedWakeTurn()
    private val preview = LockedWakePreview()
    private var question by mutableStateOf<String?>(null)
    private var seconds by mutableIntStateOf(LockedWakePreview.SECONDS)
    private var answer by mutableStateOf<String?>(null)
    private var answerJob: Job? = null
    private var config: SpeechSettings? = null
    @Volatile private var localConfigured = false
    private val speech by lazy {
        SpeechInputController(this, scope, automaticEndpoint = true, onResult = ::onRecognized)
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) close("screen_off")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState != null || wakeEntryMode(intent.getStringExtra(EXTRA_WAKE_MODE)) != WakeMode.ALWAYS ||
            !authorized()) {
            close("entry_denied")
            return
        }
        showPanel()
        setStage(Stage.STARTUP)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        registered = true
        scope.launch {
            SpeechSettingsRepository.settingsFlow().collect { value ->
                config = value
                localConfigured = value.recognitionEnabled && value.asr.isLocal
                if (!value.recognitionEnabled || (started && !localConfigured)) close("settings_revoked")
                else advance()
            }
        }
        scope.launch {
            speech.state.collect { state ->
                if (!started || turn.accepted || continuing || mismatch.started) return@collect
                // Capture cleanup can emit an idle state before the terminal error.
                if (!state.active && state.error != null && state.speakerRejection == SpeakerReason.MISMATCH) {
                    status = R.string.speaker_mismatch
                    notifyMismatch()
                    return@collect
                }
                if (wakeWindow.stage == Stage.CAPTURE && (!state.active || state.error != null)) {
                    setStage(Stage.IDLE)
                }
                when {
                    state.error != null -> status = when (state.speakerRejection) {
                        SpeakerReason.TOO_SHORT -> R.string.speaker_test_short
                        SpeakerReason.TOO_QUIET -> R.string.speaker_test_quiet
                        SpeakerReason.CLIPPED -> R.string.speaker_test_clipped
                        SpeakerReason.NOISY -> R.string.speaker_noisy
                        SpeakerReason.MISMATCH -> R.string.speaker_mismatch
                        SpeakerReason.ERROR, SpeakerReason.INVALID_TEMPLATE -> R.string.speaker_unavailable
                        else -> R.string.locked_wake_no_result
                    }
                    state.phase == EtaSpeechPhase.LISTENING -> status = R.string.locked_wake_listening
                    state.phase == EtaSpeechPhase.RECOGNIZING -> status = R.string.locked_wake_recognizing
                    state.phase == EtaSpeechPhase.STARTING -> status = R.string.locked_wake_starting
                }
            }
        }
        scope.launch {
            while (!isFinishing) {
                delay(if (started) WAKE_REVOCATION_POLL_MS else 50L)
                advance()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        foreground = hasWindowFocus()
        advance()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        foreground = resumed && hasFocus
        if (!hasFocus) setStage(Stage.IDLE)
        advance()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // ColorOS reports userLeaving=true for the initial sleep pause too.
        if (!continuing && (started || foreground && interactive && hasWindowFocus())) close("user_leave")
    }

    override fun onPause() {
        resumed = false
        foreground = false
        setStage(Stage.IDLE)
        if (registered && !isFinishing) {
            // Credential UI may pause us; retain only the completed result.
            when {
                continuing -> speech.cancel()
                started -> close("pause")
                else -> {
                    advance()
                    if (!isFinishing) Log.d(TAG, "startup_pause_wait")
                }
            }
        }
        super.onPause()
    }

    private fun advance() {
        if (!registered || isFinishing || isDestroyed) return
        if (expired()) return close("expired")
        val allowed = authorized()
        if (started) {
            if (!allowed) return close("revoked")
            if (!interactive) return close("non_interactive")
            if (reply.revoked() || mismatch.revoked()) return close("reply_revoked")
            if (question != null && !LockedWakeOptions.enabled(this)) return close("question_revoked")
            if (continuing) transferIfUnlocked()
            else if (!foreground) close("focus_lost")
            else if ((turn.accepted || wakeWindow.stage == Stage.CAPTURE) && !canCapture()) close("result_revoked")
            else if (answerJob?.isActive == true) {
                if (answer != null && !WakeReplyRecording.builtinEnabled(this)) {
                    setStage(Stage.RESULT)
                    answerJob?.cancel()
                }
            }
            return
        }
        val keyguard = guard ?: return close("guard_missing")
        val decision = startup.evaluate(
            SystemClock.elapsedRealtime(), resumed, foreground && hasWindowFocus(), interactive,
            allowed, keyguard.isKeyguardLocked, keyguard.isDeviceLocked,
        )
        when (decision) {
            LockedWakeStartup.Decision.WAIT -> return
            LockedWakeStartup.Decision.LOCAL -> {
                if (config == null) return
                if (localConfigured) startCapture() else status = R.string.locked_wake_local_only
            }
            LockedWakeStartup.Decision.OVERLAY -> {
                if (!Settings.canDrawOverlays(this)) return close("overlay_missing")
                if (!mayPresentWakeEntry(WakeMode.ALWAYS)) return
                EtaAssistantOverlayService.show(this, null, wakeMode = WakeMode.ALWAYS)
                close("unlocked_overlay")
            }
            else -> close(decision.name)
        }
    }

    override fun onDestroy() {
        foreground = false
        setStage(Stage.IDLE)
        question = null
        answer = null
        transcript = null
        if (registered) {
            unregisterReceiver(screenOff)
            speech.cancel()
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun authorized() = EtaWakeService.activeMode.value == WakeMode.ALWAYS && wakePlatformAuthorized(WakeMode.ALWAYS)

    private fun canCapture(): Boolean {
        val keyguard = guard ?: return false
        return !isFinishing && !isDestroyed && permitsLockedWakeRecognition(
            always = EtaWakeService.activeMode.value == WakeMode.ALWAYS, authorized = authorized(),
            foreground = foreground, interactive = interactive, keyguardLocked = keyguard.isKeyguardLocked,
            deviceLocked = keyguard.isDeviceLocked, recognitionEnabled = localConfigured, local = localConfigured,
        )
    }

    private fun startCapture() {
        if (started || !canCapture()) return
        Log.d(TAG, "stable_local_start")
        setStage(Stage.REPLY)
        replyJob = scope.launch {
            // A focused Activity already qualifies for audio focus; no overlay service needed.
            val ready = reply.prepare(
                enabled = { WakeReplyRecording.builtinEnabled(this@EtaLockedWakeActivity) },
                allowed = { resumed && hasWindowFocus() && !expired() && canCapture() },
                speak = { allowed ->
                    WakeReplyRecording.speakBuiltin(
                        this@EtaLockedWakeActivity,
                        getString(listOf(R.string.wake_reply_here, R.string.wake_reply_listening).random()),
                        beforeFocus = {}, afterFocus = {}, allowed = allowed,
                    )
                },
                drain = {
                    if (WakeReplyRecording.suppressesWakeDetection()) delay(WakeReplyRecording.DRAIN_MS)
                },
            )
            if (!ready) return@launch close("reply_revoked")
            listen()
            if (!turn.accepted && !mismatch.started) setStage(if (speech.state.value.active) Stage.CAPTURE else Stage.IDLE)
        }
    }

    private fun listen() {
        val settings = config?.takeIf { it.recognitionEnabled && it.asr.isLocal } ?: return close("settings_revoked")
        speech.start(
            settings = settings.copy(refineTranscript = false, autoSendSilenceMs = settings.autoSendSilenceMs.takeIf { it > 0 } ?: 900),
            captureAllowed = WakeCaptureGuard(::canCapture),
            localOnly = true,
        )
    }

    private fun notifyMismatch() {
        if (expired() || !canCapture() || !WakeReplyRecording.builtinEnabled(this)) return setStage(Stage.IDLE)
        setStage(Stage.NOTICE)
        mismatchJob = scope.launch {
            val activity = this@EtaLockedWakeActivity
            try {
                mismatch.prepare(
                    enabled = { WakeReplyRecording.builtinEnabled(activity) },
                    allowed = { isActive && !expired() && canCapture() },
                    speak = { allowed ->
                        // Let the recorder unwind and abandon focus before requesting playback.
                        delay(WakeReplyRecording.DRAIN_MS)
                        if (allowed() && hasWindowFocus() && !speech.state.value.active) {
                            WakeReplyRecording.speakBuiltin(
                                activity, getString(R.string.locked_wake_mismatch_notice),
                                beforeFocus = {}, afterFocus = {}, allowed = allowed,
                            )
                        }
                    },
                    // speakBuiltin suppresses detection through its post-playback drain.
                    drain = {},
                )
            } finally {
                if (wakeWindow.stage == Stage.NOTICE) setStage(Stage.IDLE)
            }
        }
    }

    private fun onRecognized(text: String) {
        if (mismatch.started || expired() || !canCapture()) return
        val route = turn.accept(text, LockedWakeOptions.enabled(this)) ?: return
        transcript = text
        if (route == Route.DRAFT) {
            setStage(Stage.RESULT)
            status = R.string.locked_wake_ready
            return
        }
        setStage(Stage.WAITING)
        if (!resumed || !hasWindowFocus() || !LockedWakeOptions.enabled(this)) return close("question_revoked")
        question = text
        status = R.string.locked_wake_countdown
        answerJob = scope.launch {
            try {
                // Provider can call this off-main; foreground mirrors resume + window focus.
                val activity = this@EtaLockedWakeActivity
                val forecast = route is Route.Weather && LockedWakeOptions.weatherEnabled(activity)
                val allowed = {
                    isActive && !expired() && canCapture() && LockedWakeOptions.enabled(activity) &&
                        (!forecast || LockedWakeOptions.weatherEnabled(activity))
                }
                val confirmed = preview.awaitSubmission(
                    allowed = { resumed && hasWindowFocus() && question == text && allowed() },
                    tick = { seconds = it },
                )
                if (!confirmed) return@launch close("question_revoked")
                status = R.string.locked_wake_thinking
                val result = when (route) {
                    Route.DRAFT -> return@launch
                    Route.QUESTION -> lockedWakeShortAnswer(LockedWakeQuestion.ask(text, allowed), text)
                    is Route.Local -> route.answer
                    is Route.Weather -> if (forecast) {
                        LockedWakeWeather.forecast(activity, route.daysAhead, allowed)
                    } else {
                        "请先解锁，在语音唤醒设置中开启锁屏天气查询。"
                    }
                }
                if (!isActive) return@launch
                if (!allowed()) return@launch close("question_revoked")
                val short = result
                if (short == null) {
                    status = R.string.locked_wake_unavailable
                    return@launch
                }
                transcript = null
                answer = if (forecast) "$short\n来源：Open-Meteo" else short
                status = R.string.locked_wake_answered
                val audible = { allowed() && WakeReplyRecording.builtinEnabled(activity) }
                if (!audible()) return@launch
                setStage(Stage.PLAYBACK)
                try {
                    WakeReplyRecording.speakBuiltin(activity, short, beforeFocus = {}, afterFocus = {}, allowed = audible)
                } catch (_: kotlinx.coroutines.CancellationException) {
                    // Audio focus loss ends playback only. No further work in this job.
                } catch (_: Exception) {
                    // Keep the visible answer even without an offline voice.
                }
            } finally {
                // A late provider or cancelled player must not reopen a closed window.
                if (wakeWindow.stage == Stage.WAITING || wakeWindow.stage == Stage.PLAYBACK) {
                    setStage(if (expired()) Stage.IDLE else Stage.RESULT)
                }
            }
        }
    }

    private fun continueAfterUnlock() {
        if (status != R.string.locked_wake_ready && status != R.string.locked_wake_unavailable) return
        if (!foreground || continuing || transcript == null || expired() || !interactive || !authorized() || !localConfigured) {
            close()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            transcript = null
            status = R.string.locked_wake_overlay_missing
            return
        }
        question = null
        continuing = true
        setStage(Stage.IDLE)
        status = R.string.locked_wake_unlocking
        val keyguard = guard ?: return close()
        if (!keyguard.isKeyguardLocked && !keyguard.isDeviceLocked) {
            dismissalConfirmed = true
            transferIfUnlocked()
            return
        }
        runCatching {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    dismissalConfirmed = true
                    transferIfUnlocked()
                }
                override fun onDismissCancelled() = close()
                override fun onDismissError() = close()
            })
        }.onFailure { close() }
    }

    private fun transferIfUnlocked() {
        if (!continuing || !dismissalConfirmed || !foreground || isFinishing || isDestroyed) return
        if (expired() || !localConfigured || !authorized()) return close()
        if (!mayPresentWakeEntry(WakeMode.ALWAYS)) return
        val text = transcript ?: return close()
        transcript = null
        EtaAssistantOverlayService.showLockedWakeDraft(this, text)
        close("draft")
    }

    private fun expired() = wakeWindow.expired(SystemClock.elapsedRealtime())

    private fun setStage(stage: Stage) {
        val now = SystemClock.elapsedRealtime()
        wakeWindow.enter(stage, now)
        val keep = wakeWindow.keepScreenOn(now, resumed && foreground && hasWindowFocus(), !continuing && stage.active && canCapture())
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (keep != (window.attributes.flags and flag != 0)) {
            if (keep) window.addFlags(flag) else window.clearFlags(flag)
        }
    }

    private fun close(reason: String = "cancel") {
        setStage(Stage.IDLE)
        if (isFinishing || isDestroyed) return
        Log.d(TAG, "close:$reason")
        transcript = null
        foreground = false
        question = null
        answer = null
        answerJob?.cancel()
        mismatchJob?.cancel()
        replyJob?.cancel()
        if (registered) speech.cancel()
        finish()
    }

    private fun showPanel() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            BackHandler { close() }
            val appearanceFlow: kotlinx.coroutines.flow.Flow<AppearanceSettings?> = remember { AppearanceSettingsRepository.settingsFlow() }
            val appearance by appearanceFlow.collectAsStateWithLifecycle(initialValue = null)
            val fallback by androidx.compose.runtime.produceState(false) { delay(180); value = true }
            val theme = appearance ?: if (fallback) AppearanceSettings() else return@setContent
            AgentAppTheme(appearance = theme) {
                CompositionLocalProvider(LocalSquircleEnabled provides false) {
                    LockedWakePanel(
                        status = status,
                        question = question,
                        seconds = seconds,
                        onQuestionDrawn = {
                            // Start no earlier than the frame following the first full draw.
                            window.decorView.postOnAnimation { preview.drawn() }
                        },
                        answer = answer,
                        level = { speech.state.value.level },
                        onCancel = { close() },
                        onFinish = {
                            if (speech.state.value.phase == EtaSpeechPhase.LISTENING && canCapture()) {
                                speech.finish()
                            }
                        },
                        onContinue = { if (!continuing) continueAfterUnlock() },
                    )
                }
            }
        }
    }

    private companion object {
        const val TAG = "EtaLockedWake"
    }
}

// Presentation only: neither first composition nor entrance completion gates capture.
@Composable
private fun LockedWakePanel(
    status: Int,
    question: String?,
    seconds: Int,
    onQuestionDrawn: () -> Unit,
    answer: String?,
    level: () -> Float,
    onCancel: () -> Unit,
    onFinish: () -> Unit,
    onContinue: () -> Unit,
) {
    val colors = rememberEtaVoicePanelColors()
    val listening = status == R.string.locked_wake_listening
    val unavailable = status == R.string.locked_wake_unavailable
    val ready = status == R.string.locked_wake_ready || unavailable
    val active = listening || status == R.string.locked_wake_starting || status == R.string.locked_wake_recognizing
    val scrim = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    val slide = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { scrim.animateTo(1f, tween(240, delayMillis = 50, easing = LinearOutSlowInEasing)) }
        launch { fade.animateTo(1f, tween(180, easing = FastOutSlowInEasing)) }
        slide.animateTo(1f, tween(210, easing = CubicBezierEasing(0.20f, 0f, 0f, 1f)))
    }
    val navigation = WindowInsets.navigationBars
    val phase = when (status) {
        R.string.locked_wake_listening -> EtaSpeechPhase.LISTENING
        R.string.locked_wake_starting -> EtaSpeechPhase.STARTING
        R.string.locked_wake_recognizing -> EtaSpeechPhase.RECOGNIZING
        else -> EtaSpeechPhase.IDLE
    }
    val counting = status == R.string.locked_wake_countdown
    val error = !counting && !active && !ready && status != R.string.locked_wake_unlocking &&
        status != R.string.locked_wake_thinking && status != R.string.locked_wake_answered
    val label = when {
        error -> R.string.locked_wake_error
        ready -> R.string.locked_wake_ready
        else -> status
    }
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(colors.idleScrim, alpha = scrim.value)
        drawVoiceCushion(colors, navigation.getBottom(this).toFloat(), scrim.value)
    }) {
        EtaAssistantEdgeGlow(active = active, onEntranceFinished = {}, level = level)
        EtaAssistantWave(active = active, level = level, modifier = Modifier.align(Alignment.BottomCenter))
        Column(
            Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                .windowInsetsPadding(navigation.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal))
                .padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 14.dp)
                .graphicsLayer {
                    alpha = fade.value
                    translationY = (1f - slide.value) * 14.dp.toPx()
                }
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (question != null) {
                LockedAnswerCard(
                    text = question,
                    colors = colors,
                    notice = true,
                    heading = stringResource(R.string.locked_wake_your_question),
                    modifier = Modifier.weight(1f, fill = false).padding(bottom = 12.dp)
                        .drawWithContent {
                            drawContent()
                            if (counting && fade.value == 1f && slide.value == 1f &&
                                size.width > 0 && size.height >= 54.dp.toPx()) onQuestionDrawn()
                        },
                )
            }
            if (error || unavailable || answer != null) {
                LockedAnswerCard(
                    text = answer ?: stringResource(status),
                    colors = colors,
                    notice = answer == null,
                    modifier = Modifier.weight(1f, fill = false).padding(bottom = 14.dp),
                )
            }
            AssistantVoiceEntry(
                speech = EtaSpeechState(phase = phase),
                speechLevel = level,
                colors = colors,
                lockedStatus = if (counting) stringResource(label, seconds) else stringResource(label),
                unlockReady = ready,
                onSecondary = onCancel,
                onFinishSpeech = if (ready) onContinue else onFinish,
            )
        }
    }
}

/** A lightweight tinted surface; never samples the lock-screen wallpaper. */
@Composable
private fun LockedAnswerCard(
    text: String,
    colors: EtaVoicePanelColors,
    notice: Boolean,
    heading: String? = null,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(26.dp)
    val tint = if (notice) colors.inputSecondary else colors.accent
    val surface = remember(colors, notice) {
        val base = colors.content
        val glow = if (colors.dark) 0.24f else 0.16f
        val edge = if (colors.dark) Color(0xFF7583BD) else Color(0xFF9DAFE8)
        Brush.linearGradient(
            listOf(
                lerp(base, tint, if (notice) 0.08f else glow).copy(alpha = 0.95f),
                lerp(base, tint, 0.045f).copy(alpha = 0.94f),
                lerp(base, edge, 0.18f).copy(alpha = 0.96f),
            ),
        )
    }
    val rim = remember(colors, notice) {
        Brush.linearGradient(
            listOf(colors.panelSpecular, colors.chipStroke, tint.copy(alpha = 0.26f)),
        )
    }
    val entrance = remember { Animatable(if (heading == null) 0f else 1f) }
    LaunchedEffect(Unit) { entrance.animateTo(1f, tween(200, easing = LinearOutSlowInEasing)) }
    val source = "来源：Open-Meteo"
    val weather = !notice && text.endsWith("\n$source")
    val body = if (weather) text.removeSuffix("\n$source") else text
    Column(
        modifier.widthIn(max = 480.dp).heightIn(max = 240.dp)
            .graphicsLayer {
                alpha = entrance.value
                translationY = (1f - entrance.value) * 8.dp.toPx()
            }
            .shadow(8.dp, shape, clip = true)
            .background(surface, shape)
            .border(1.dp, rim, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 15.dp),
    ) {
        if (heading != null) {
            Text(text = heading, color = colors.inputSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
        Text(
            text = body, color = colors.inputPrimary,
            fontSize = if (notice) 15.sp else 16.sp,
            lineHeight = if (notice) 22.sp else 24.sp,
            textAlign = TextAlign.Start,
        )
        if (weather) {
            Text(
                text = source, color = colors.inputSecondary,
                fontSize = 12.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
