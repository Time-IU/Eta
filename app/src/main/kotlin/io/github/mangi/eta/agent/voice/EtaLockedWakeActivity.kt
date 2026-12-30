package io.github.mangi.eta.agent.voice

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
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
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.Role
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
import io.github.mangi.eta.agent.phone.ClockOperations
import io.github.mangi.eta.agent.voice.LockedWakeTurn.Route
import io.github.mangi.eta.agent.voice.LockedWakeWindow.Stage
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** No agent session, screen context, persisted state or draft previews on keyguard. */
import java.time.ZonedDateTime
import java.util.Locale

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
    private data class ClockExit(
        val handoff: LockedWakeAlarmHandoff, val component: ComponentName,
        val proof: LockedWriteRevision, val previewText: String, val notice: Int,
    )
    private var clockExit by mutableStateOf<ClockExit?>(null)
    private val canOpenClock get() = clockExit?.notice == status
    // Receiver, submission and read-back time checks all run on Main.
    private var clockTimeChanged = false
    private val wakeWindow = LockedWakeWindow()
    private val turn = LockedWakeTurn()
    private var wakeReferenceToken: String? = null
    private var writeWakeProof: LockedWriteRevision? = null
    private var writeCaptureConfig: SpeechSettings? = null
    private var writeRevisionRevoked = false
    private var writeHandled = false
    private data class TimeSlot(val command: LockedReminderFollowUp, val proof: LockedWriteRevision)
    private var timeSlot: TimeSlot? = null
    private var awaitingTime = false
    private val timePrompt = LockedWakeReply(5_000L)
    private val preview = LockedWakePreview()
    private var question by mutableStateOf<String?>(null)
    private var clockPreview by mutableStateOf(false)
    private var seconds by mutableIntStateOf(LockedWakePreview.SECONDS)
    private var answer by mutableStateOf<String?>(null)
    private var answerJob: Job? = null
    private var answerSkill: LockedWakeSkill? = null
    private var config: SpeechSettings? = null
    @Volatile private var localConfigured = false
    private val speech by lazy {
        SpeechInputController(
            this, scope, automaticEndpoint = true,
            onVerifiedLocalResult = { text, revision -> onRecognized(text, revision) },
            onResult = { text -> onRecognized(text, null) },
        )
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> close("screen_off")
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                    clockTimeChanged = true
                    if (clockExit != null || timeSlot != null) close("clock_time_changed")
                }
            }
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
        wakeReferenceToken = intent.getStringExtra(EXTRA_WAKE_REFERENCE)
        intent.removeExtra(EXTRA_WAKE_REFERENCE)
        writeWakeProof = lockedWriteWakeProofs.take(intent.getStringExtra(EXTRA_LOCKED_TODO_PROOF))
        intent.removeExtra(EXTRA_LOCKED_TODO_PROOF)
        showPanel()
        setStage(Stage.STARTUP)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, Context.RECEIVER_NOT_EXPORTED)
        registered = true
        scope.launch {
            SpeechSettingsRepository.settingsFlow().collect { value ->
                if (writeCaptureConfig?.let { it != value } == true) writeRevisionRevoked = true
                config = value
                localConfigured = value.recognitionEnabled && value.asr.isLocal
                if (!value.recognitionEnabled || (started && !localConfigured)) close("settings_revoked")
                else advance()
            }
        }
        scope.launch {
            speech.state.collect { state ->
                if (!started || turn.accepted || (writeHandled && !awaitingTime) || continuing || mismatch.started) return@collect
                // Cleanup may publish IDLE immediately before the result callback or
                // a more specific failure. Let that transition win, including slot replies.
                if (!state.active && state.error == null && wakeWindow.stage == Stage.CAPTURE) {
                    kotlinx.coroutines.yield()
                    if (speech.state.value !== state || wakeWindow.stage != Stage.CAPTURE ||
                        turn.accepted || (writeHandled && !awaitingTime) || continuing || mismatch.started) return@collect
                    status = R.string.locked_wake_no_result
                }
                if (awaitingTime && !state.active) {
                    awaitingTime = false
                    timeSlot = null
                    question = null
                }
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Never associate a replacement launch with the previous capture or preview.
        lockedWriteWakeProofs.take(intent.getStringExtra(EXTRA_LOCKED_TODO_PROOF))
        intent.removeExtra(EXTRA_LOCKED_TODO_PROOF)
        close("new_intent")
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
        if (continuing && clockExit != null) close("clock_user_leave")
        else if (!continuing && (started || foreground && interactive && hasWindowFocus())) close("user_leave")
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
            if (reply.revoked() || mismatch.revoked() || timePrompt.revoked()) return close("reply_revoked")
            if (answerSkill?.let { !LockedWakeOptions.enabled(this, it) } == true) return close("question_revoked")
            if (timeSlot?.let { !writeAllowed(LockedWriteSkill.TODO, it.proof) } == true) return close("slot_revoked")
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
        clockExit = null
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

    private fun listen(timeReply: Boolean = false) {
        val settings = config?.takeIf { it.recognitionEnabled && it.asr.isLocal } ?: return close("settings_revoked")
        if (!timeReply) writeCaptureConfig = settings
        else if (writeCaptureConfig != settings || writeRevisionRevoked) return close("slot_revoked")
        speech.start(
            settings = settings.copy(refineTranscript = false, autoSendSilenceMs = wakeCommandPauseMs(settings.autoSendSilenceMs)),
            captureAllowed = WakeCaptureGuard(::canCapture),
            localOnly = true, lockedTimeReply = timeReply,
            wakeReferenceToken = if (timeReply) null else wakeReferenceToken.also { wakeReferenceToken = null },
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

    private fun onRecognized(text: String, verifiedSpeakerRevision: Long?) {
        if (mismatch.started || expired() || !canCapture() || turn.accepted) return
        if (writeHandled) {
            // No dispatch or fallback to a new utterance while filling the one missing slot.
            val pending = timeSlot?.takeIf { awaitingTime } ?: return
            timeSlot = null
            awaitingTime = false
            question = null
            val proof = pending.proof
            val completed = pending.command.take(text, ZonedDateTime.now(), !clockTimeChanged &&
                proof.acceptsCommand(verifiedSpeakerRevision) && writeAllowed(LockedWriteSkill.TODO, proof))
            if (completed == null) {
                status = R.string.locked_reminder_invalid
                setStage(Stage.RESULT)
                return
            }
            return runReminder(completed, verifiedSpeakerRevision, proof)
        }
        val recognition = LockedWakeClockCommand.recognize(text)
        val clock = recognition.command
        val alarmLike = clock == null && LockedWakeClockCommand.isAlarmLike(text)
        val isOther = clock == null && !alarmLike
        val todo = if (isOther) LockedWakeTodoCommand.recognize(text) else null
        val reminder = if (isOther && todo != null) LockedReminderCommand.parse(text, ZonedDateTime.now()) else null
        val control = if (isOther && todo == null) LockedDailyControl.parse(text) else null
        if (clock != null || alarmLike || todo != null || control != null) {
            writeHandled = true
            val proof = writeWakeProof
            writeWakeProof = null
            val title = (todo as? LockedWakeTodoCommand.Create)?.title
            val skill = when (clock) {
                is LockedWakeClockCommand.Alarm -> LockedWriteSkill.ALARM
                is LockedWakeClockCommand.Timer -> LockedWriteSkill.TIMER
                null -> when {
                    title != null || reminder != null -> LockedWriteSkill.TODO
                    control != null -> LockedWriteSkill.CONTROL
                    else -> null
                }
            }
            if (proof == null || skill == null || !proof.acceptsCommand(verifiedSpeakerRevision) || !writeAllowed(skill, proof)
            ) {
                setStage(Stage.RESULT)
                status = when {
                    alarmLike -> when (recognition.alarmIssue) {
                        LockedWakeClockCommand.AlarmIssue.TIME_REQUIRED -> R.string.locked_alarm_time_required
                        LockedWakeClockCommand.AlarmIssue.DAY_PART_REQUIRED -> R.string.locked_alarm_day_part_required
                        LockedWakeClockCommand.AlarmIssue.DATE_UNSUPPORTED -> R.string.locked_alarm_date_unsupported
                        null -> R.string.locked_alarm_phrase_unsupported
                    }
                    clock is LockedWakeClockCommand.Alarm && !LockedWakeOptions.writeOptedIn(this, LockedWriteSkill.ALARM) ->
                        R.string.locked_alarm_skill_disabled
                    clock is LockedWakeClockCommand.Alarm -> R.string.locked_alarm_voiceprint_required
                    skill != null && !LockedWakeOptions.writeOptedIn(this, skill) -> R.string.locked_daily_disabled
                    skill != null -> R.string.locked_clock_not_run
                    todo == LockedWakeTodoCommand.Reminder.TIME_REQUIRED -> R.string.locked_todo_reminder_time_required
                    todo == LockedWakeTodoCommand.Reminder.SCHEDULING_UNAVAILABLE -> R.string.locked_todo_reminder_unavailable
                    clock == null -> R.string.locked_todo_not_run
                    else -> R.string.locked_clock_not_run
                }
                return
            }
            if (reminder != null) return runReminder(reminder, verifiedSpeakerRevision, proof)
            val permit = LockedWritePermit(proof, verifiedSpeakerRevision, skill)
            when {
                control != null -> runControl(text, control, permit, proof)
                clock != null -> runClock(clock, skill, permit, proof, recognition.dayOffset)
                else -> runTodo(text, checkNotNull(title), permit, proof)
            }
            return
        }
        writeWakeProof = null
        val route = turn.accept(text) { LockedWakeOptions.enabled(this, it) } ?: return
        transcript = text
        if (route == Route.DRAFT) {
            setStage(Stage.RESULT)
            status = R.string.locked_wake_ready
            return
        }
        val skill = route.skill ?: return
        setStage(Stage.WAITING)
        if (!resumed || !hasWindowFocus() || !LockedWakeOptions.enabled(this, skill)) return close("question_revoked")
        answerSkill = skill
        question = text
        status = R.string.locked_wake_countdown
        answerJob = scope.launch {
            try {
                // Provider can call this off-main; foreground mirrors resume + window focus.
                val activity = this@EtaLockedWakeActivity
                val allowed = {
                    isActive && !expired() && canCapture() && LockedWakeOptions.enabled(activity, skill)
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
                    is Route.Weather -> LockedWakeWeather.forecast(activity, route.daysAhead, allowed)
                }
                if (!isActive) return@launch
                if (!allowed()) return@launch close("question_revoked")
                val short = result
                if (short == null) {
                    status = R.string.locked_wake_unavailable
                    return@launch
                }
                transcript = null
                answer = if (route is Route.Weather) getString(R.string.locked_skill_weather_source, short) else short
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

    private fun writeAllowed(skill: LockedWriteSkill, proof: LockedWriteRevision): Boolean =
        resumed && foreground && hasWindowFocus() && !expired() && canCapture() && writeProofValid(skill, proof)

    private fun writeProofValid(skill: LockedWriteSkill, proof: LockedWriteRevision): Boolean =
        !writeRevisionRevoked && writeCaptureConfig != null && writeCaptureConfig == config &&
            proof.permits(skill, LockedWakeOptions.writeRevision(this))

    private fun runControl(text: String, control: LockedDailyControl, permit: LockedWritePermit, proof: LockedWriteRevision) {
        val activity = this
        question = text
        status = R.string.locked_wake_thinking
        setStage(Stage.WAITING)
        answerJob = scope.launch {
            val result = LockedDailyAndroid.perform(activity, control) {
                permit.take(LockedWakeOptions.writeRevision(activity), previewComplete = true) {
                    isActive && question == text && writeAllowed(LockedWriteSkill.CONTROL, proof)
                }
            }
            if (!isActive || !writeAllowed(LockedWriteSkill.CONTROL, proof)) return@launch close("control_revoked")
            answer = result
            status = if (result == null) R.string.locked_daily_unavailable else R.string.locked_wake_answered
            setStage(Stage.RESULT)
        }
    }

    private fun runReminder(command: LockedReminderCommand, verified: Long?, proof: LockedWriteRevision) {
        val activity = this
        val target = command.at
        if (target != null) {
            val whenText = target.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm VV", Locale.ROOT))
            val alert = EtaLocalTodos.alertTime(target.toInstant().toEpochMilli(), System.currentTimeMillis())
            val params = getString(if (alert == target.toInstant().toEpochMilli()) R.string.locked_reminder_preview
                else R.string.locked_reminder_early, whenText, command.title)
            clockPreview = true
            return runTodo(params, command.title, LockedWritePermit(proof, verified, LockedWriteSkill.TODO), proof, target, alert)
        }
        if (timePrompt.started || clockTimeChanged) return close("slot_revoked")
        val day = when (java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(command.zone), command.day)) {
            0L -> getString(R.string.locked_reminder_today)
            1L -> getString(R.string.locked_reminder_tomorrow)
            2L -> getString(R.string.locked_reminder_day_after)
            else -> command.day.toString()
        }
        val prompt = getString(R.string.locked_reminder_ask, day)
        val pending = TimeSlot(LockedReminderFollowUp(command), proof)
        timeSlot = pending
        question = prompt
        status = R.string.locked_reminder_prompt
        setStage(Stage.WAITING)
        answerJob = scope.launch {
            delay(WakeReplyRecording.DRAIN_MS)
            val ready = timePrompt.prepare(
                enabled = { WakeReplyRecording.builtinEnabled(activity) },
                allowed = { timeSlot === pending && !clockTimeChanged && writeAllowed(LockedWriteSkill.TODO, proof) },
                speak = { allowed -> WakeReplyRecording.speakBuiltin(activity, prompt,
                    beforeFocus = {}, afterFocus = {}, allowed = allowed) },
                drain = { if (WakeReplyRecording.suppressesWakeDetection()) delay(WakeReplyRecording.DRAIN_MS) },
            )
            if (!ready || !isActive || timeSlot !== pending) return@launch close("slot_revoked")
            awaitingTime = true
            status = R.string.locked_wake_starting
            setStage(Stage.CAPTURE)
            listen(timeReply = true)
        }
    }

    private fun runTodo(text: String, title: String, permit: LockedWritePermit, proof: LockedWriteRevision,
                        target: ZonedDateTime? = null, alert: Long? = null) {
        question = text
        status = if (target == null) R.string.locked_todo_countdown else R.string.locked_clock_countdown
        setStage(Stage.WAITING)
        answerJob = scope.launch {
            val confirmed = preview.awaitSubmission(
                allowed = { isActive && question == text && writeAllowed(LockedWriteSkill.TODO, proof) }, tick = { seconds = it },
            )
            if (!confirmed) {
                if (isActive) close("todo_revoked")
                return@launch
            }
            val result = EtaLocalTodos.createFromLockedTurn(this@EtaLockedWakeActivity, title, target?.toInstant()?.toEpochMilli(), alert) {
                permit.take(LockedWakeOptions.writeRevision(this@EtaLockedWakeActivity), previewComplete = confirmed) {
                    isActive && question == text && writeAllowed(LockedWriteSkill.TODO, proof) &&
                        (target == null || !clockTimeChanged && target.zone == java.time.ZoneId.systemDefault() &&
                            target.isAfter(ZonedDateTime.now().plusSeconds(1)))
                }
            }
            if (target == null) question = null
            status = when (result) {
                EtaLocalTodos.Creation.CREATED -> if (target == null) R.string.locked_todo_created else R.string.locked_reminder_created
                EtaLocalTodos.Creation.DUPLICATE -> R.string.locked_reminder_duplicate
                EtaLocalTodos.Creation.UNAVAILABLE -> R.string.locked_reminder_unavailable
                EtaLocalTodos.Creation.UNKNOWN -> R.string.locked_reminder_unknown
                EtaLocalTodos.Creation.FULL -> R.string.locked_todo_full
                EtaLocalTodos.Creation.DENIED -> R.string.locked_todo_not_run
                EtaLocalTodos.Creation.FAILED -> R.string.locked_todo_failed
            }
            setStage(Stage.RESULT)
        }
    }

    private fun runClock(
        command: LockedWakeClockCommand, skill: LockedWriteSkill, permit: LockedWritePermit, proof: LockedWriteRevision,
        dayOffset: Int?,
    ) {
        val planned = if (command is LockedWakeClockCommand.Alarm) {
            clockTimeChanged = false
            LockedAlarmDispatch.target(command, dayOffset, ZonedDateTime.now()) ?: run {
                status = if (command.explicitDay) R.string.locked_alarm_date_unsupported else R.string.locked_alarm_time_changed
                setStage(Stage.RESULT)
                return
            }
        } else null
        val params = when (command) {
            is LockedWakeClockCommand.Alarm -> getString(R.string.locked_alarm_preview, checkNotNull(planned).toLocalDate(), command.time)
            is LockedWakeClockCommand.Timer -> getString(R.string.locked_timer_preview,
                String.format(Locale.ROOT, "%02d:%02d:%02d", command.seconds / 3600, command.seconds / 60 % 60, command.seconds % 60))
        }
        clockPreview = true
        question = params
        status = R.string.locked_clock_countdown
        setStage(Stage.WAITING)
        answerJob = scope.launch {
            fun allowed() = isActive && question == params && writeAllowed(skill, proof)
            val confirmed = preview.awaitSubmission(allowed = ::allowed, tick = { seconds = it })
            if (!confirmed) {
                if (isActive) close("clock_revoked")
                return@launch
            }
            val activity = this@EtaLockedWakeActivity
            fun authorize() = permit.take(LockedWakeOptions.writeRevision(activity), previewComplete = confirmed, allowed = ::allowed)
            status = when (command) {
                is LockedWakeClockCommand.Alarm -> {
                    val result = ClockOperations.createFromLockedTurn(
                        activity, command.time.hour, command.time.minute,
                        stillAtPreviewTime = { !clockTimeChanged && command.nextOccurrence(ZonedDateTime.now()) == planned },
                        authorize = ::authorize,
                    )
                    val notice = when (result) {
                        ClockOperations.LockedCreation.CREATED -> R.string.locked_alarm_created
                        ClockOperations.LockedCreation.DENIED -> R.string.locked_clock_not_run
                        ClockOperations.LockedCreation.DUPLICATE -> R.string.locked_alarm_duplicate
                        ClockOperations.LockedCreation.PERMISSION -> R.string.locked_alarm_permission
                        ClockOperations.LockedCreation.UNSUPPORTED -> R.string.locked_alarm_unsupported
                        ClockOperations.LockedCreation.PROVIDER_NOT_SYSTEM -> R.string.locked_alarm_open_unavailable
                        ClockOperations.LockedCreation.TIME_CHANGED -> R.string.locked_alarm_time_changed
                        ClockOperations.LockedCreation.UNKNOWN -> R.string.locked_alarm_unknown
                    }
                    if (!result.mayOfferManualList) notice else {
                        val target = checkNotNull(planned)
                        when (LockedAndroidAlarm.dispatch(activity, target, result.mayOfferManualList,
                            stillCurrent = { !clockTimeChanged && command.nextOccurrence(ZonedDateTime.now()) == target },
                            authorize = ::authorize,
                        )) {
                            LockedAlarmDispatch.Result.SENT -> R.string.locked_alarm_sent
                            LockedAlarmDispatch.Result.DUPLICATE -> R.string.locked_alarm_duplicate
                            LockedAlarmDispatch.Result.DENIED -> R.string.locked_clock_not_run
                            LockedAlarmDispatch.Result.TIME_CHANGED -> R.string.locked_alarm_time_changed
                            LockedAlarmDispatch.Result.UNKNOWN -> R.string.locked_alarm_unknown
                            LockedAlarmDispatch.Result.NO_HANDLER -> {
                                val manual = if (result == ClockOperations.LockedCreation.PROVIDER_NOT_SYSTEM)
                                    R.string.locked_alarm_manual_only else notice
                                if (command.explicitDay) notice else offerClockExit(command, target, proof, params, notice, manual)
                            }
                        }
                    }
                }
                is LockedWakeClockCommand.Timer -> when (LockedWakeTimer.start(activity, command.seconds, ::authorize)) {
                    LockedWakeTimer.Result.SENT -> R.string.locked_timer_sent
                    LockedWakeTimer.Result.STARTED -> R.string.locked_timer_started
                    LockedWakeTimer.Result.DENIED -> R.string.locked_clock_not_run
                    LockedWakeTimer.Result.EXACT_ALARM -> R.string.locked_timer_exact_permission
                    LockedWakeTimer.Result.NOTIFICATIONS -> R.string.locked_timer_notification_permission
                    LockedWakeTimer.Result.UNAVAILABLE -> R.string.locked_timer_unavailable
                    LockedWakeTimer.Result.UNKNOWN -> R.string.locked_timer_unknown
                }
            }
            setStage(Stage.RESULT)
        }
    }

    private fun offerClockExit(
        command: LockedWakeClockCommand.Alarm, planned: ZonedDateTime, proof: LockedWriteRevision, params: String,
        unavailableNotice: Int, manualNotice: Int,
    ): Int {
        val handoff = LockedWakeAlarmHandoff(command, planned)
        if (clockTimeChanged || !handoff.matchesPreview(ZonedDateTime.now())) return R.string.locked_alarm_time_changed
        if (question != params || !writeAllowed(LockedWriteSkill.ALARM, proof)) return R.string.locked_clock_not_run
        val component = resolveClockList() ?: return unavailableNotice
        clockExit = ClockExit(handoff, component, proof, params, manualNotice)
        return manualNotice
    }

    private fun resolveClockList(): ComponentName? {
        val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS).setPackage(COLOROS_CLOCK_PACKAGE)
        val activity = packageManager.resolveActivity(
            intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
        )?.activityInfo ?: return null
        if (!activity.exported || activity.packageName != COLOROS_CLOCK_PACKAGE ||
            activity.permission?.let { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } == true
        ) return null
        return ComponentName(activity.packageName, activity.name)
    }

    private fun continueAfterUnlock() {
        clockExit?.let { exit ->
            if (continuing || !canOpenClock) return
            if (clockTimeChanged || !exit.handoff.matchesPreview(ZonedDateTime.now())) {
                clockExit = null
                status = R.string.locked_alarm_time_changed
                return
            }
            if (question != exit.previewText || !writeAllowed(LockedWriteSkill.ALARM, exit.proof)) return close()
            requestUnlock()
            return
        }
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
        answerSkill = null
        requestUnlock()
    }

    private fun requestUnlock() {
        continuing = true
        setStage(Stage.IDLE)
        status = R.string.locked_wake_unlocking
        val keyguard = guard ?: return close()
        if (!keyguard.isKeyguardLocked && !keyguard.isDeviceLocked) {
            if (clockExit != null) return close("clock_already_unlocked")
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
        if (!continuing || isFinishing || isDestroyed) return
        clockExit?.let { return transferToClock(it) }
        if (!dismissalConfirmed || !foreground) return
        if (expired() || !localConfigured || !authorized()) return close()
        if (!mayPresentWakeEntry(WakeMode.ALWAYS)) return
        val text = transcript ?: return close()
        transcript = null
        EtaAssistantOverlayService.showLockedWakeDraft(this, text)
        close("draft")
    }

    private fun transferToClock(exit: ClockExit) {
        val keyguard = guard ?: return close("clock_guard_missing")
        val focused = resumed && foreground && hasWindowFocus()
        val component = if (focused && dismissalConfirmed) resolveClockList() else null
        val decision = exit.handoff.afterUnlock(
            now = ZonedDateTime.now(),
            valid = !expired() && !clockTimeChanged && interactive && authorized() && localConfigured &&
                question == exit.previewText && writeProofValid(LockedWriteSkill.ALARM, exit.proof),
            dismissed = dismissalConfirmed, focused = focused,
            locked = keyguard.isKeyguardLocked || keyguard.isDeviceLocked,
        )
        when (decision) {
            LockedWakeAlarmHandoff.Decision.WAIT -> return
            LockedWakeAlarmHandoff.Decision.STOP -> return close("clock_exit_revoked")
            LockedWakeAlarmHandoff.Decision.TIME_CHANGED -> {
                if (focused && dismissalConfirmed && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked) {
                    Toast.makeText(this, R.string.locked_alarm_time_changed, Toast.LENGTH_SHORT).show()
                }
                return close("clock_time_changed")
            }
            LockedWakeAlarmHandoff.Decision.OPEN -> Unit
        }
        // SHOW_ALARMS has no creation extras; never submit SET_ALARM on this path.
        val opened = component != null && component == exit.component && try {
            startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (!opened) Toast.makeText(this, R.string.locked_alarm_open_unavailable, Toast.LENGTH_SHORT).show()
        close(if (opened) "clock_open_requested" else "clock_open_unavailable")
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
        writeWakeProof = null
        timeSlot = null
        awaitingTime = false
        clockExit = null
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
                        clockPreview = clockPreview,
                        canOpenClock = canOpenClock,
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
        const val COLOROS_CLOCK_PACKAGE = "com.coloros.alarmclock"
    }
}

// Presentation only: neither first composition nor entrance completion gates capture.
@Composable
private fun LockedWakePanel(
    status: Int,
    question: String?,
    clockPreview: Boolean,
    canOpenClock: Boolean,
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
    val clockCounting = status == R.string.locked_clock_countdown
    val counting = status == R.string.locked_wake_countdown || status == R.string.locked_todo_countdown || clockCounting
    val clockSuccess = status == R.string.locked_alarm_created || status == R.string.locked_timer_started
    val error = !clockSuccess && status != R.string.locked_reminder_created && status != R.string.locked_reminder_prompt &&
        status != R.string.locked_alarm_sent && status != R.string.locked_timer_sent && !counting && !active && !ready && status != R.string.locked_wake_unlocking &&
        status != R.string.locked_wake_thinking && status != R.string.locked_wake_answered && status != R.string.locked_todo_created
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
                    heading = stringResource(if (clockPreview) R.string.locked_clock_preview_heading else R.string.locked_wake_your_question),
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
            if (canOpenClock) {
                val shape = RoundedCornerShape(24.dp)
                Box(
                    modifier = Modifier.padding(bottom = 8.dp).heightIn(min = 48.dp)
                        .background(colors.content, shape).border(1.dp, colors.chipStroke, shape)
                        .clickable(role = Role.Button, onClick = onContinue).padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.locked_alarm_open_after_unlock), color = colors.inputPrimary, fontSize = 15.sp)
                }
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
