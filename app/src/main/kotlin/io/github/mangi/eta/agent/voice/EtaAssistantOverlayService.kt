package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.data.model.TtsProvider
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import io.github.mangi.eta.ui.components.openSpeechSettings
import io.github.mangi.eta.ui.components.SpeechPlaybackErrors
import io.github.mangi.eta.ui.components.LocalSpeechPlayback
import io.github.mangi.eta.ui.components.LocalSpeechPlaybackEnabled
import io.github.mangi.eta.ui.components.LocalSpeechPlaybackProgress
import android.os.PowerManager
import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.overlay.AgentOverlayVisibilityPolicy
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.MainActivity
import io.github.mangi.eta.ui.conversationHandoffStartMode
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.state.AgentRunEventCoalescer
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.UserMessageUi
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.agent.voice.ui.EtaSpeechState
import io.github.mangi.eta.agent.voice.ui.EtaVoicePanel
import io.github.mangi.eta.agent.voice.ui.EtaVoicePhase
import io.github.mangi.eta.agent.voice.ui.EtaVoiceUiState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.mangi.eta.agent.voice.asr.SpeechInputController
import io.github.mangi.eta.agent.voice.tts.SpeechPlaybackController

/**
 * Eta 数字助理的用户界面窗口。
 *
 * 系统助理会话承接电源键入口并采集上下文；这里固定使用全屏 TYPE_APPLICATION_OVERLAY，
 * 让输入法、动画和厂商助手式浮窗拥有同一个窗口生命周期。
 */
internal class EtaAssistantOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancellationExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "EtaAssistantRuntimeCancel")
    }
    private val runtimeClient = AgentRuntimeClient(this, AndroidAgentLogger)
    private val runMessageProjector = AgentRunMessageProjector()
    private val eventCoalescer = AgentRunEventCoalescer()
    private var deltaFlushJob: Job? = null
    private var speechLevel by mutableFloatStateOf(0f)
    private var speechState by mutableStateOf(EtaSpeechState())
    private var speechSettings by mutableStateOf<SpeechSettings?>(null)
    @Volatile private var wakeRecognitionEnabled = false
    private var speechHeld = false
    private val speechForeground by lazy { AssistantSpeechForeground(this) }
    private val playback by lazy {
        SpeechPlaybackController(this, scope, beforePlayback = speechForeground::playback, afterPlayback = speechForeground::stop)
    }
    private val speechInput by lazy {
        SpeechInputController(
            context = this,
            scope = scope,
            automaticEndpoint = true,
            overlayInput = true,
            /** 系统识别由外部识别服务录音，本进程不申请 microphone 前台类型。 */
            beforeCapture = { if (speechSettings?.asr != AsrProvider.SYSTEM) speechForeground.recording() },
            afterCapture = speechForeground::stop,
            onResult = { text ->
                AndroidAgentLogger.info("Eta overlay speech stage=result")
                speechState = EtaSpeechState()
                submitPromptInternal(text, fromSpeech = true)
            },
        )
    }
    private val conversationKey = "eta_assistant_${UUID.randomUUID()}"
    private var conversationHistory = emptyList<AgentModelClient.ConversationMessage>()

    private var windowManager: WindowManager? = null
    private var windowView: EtaAssistantWindowView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var detachingWindowView: View? = null
    private val windowDetachCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var backInvokedDispatcher: OnBackInvokedDispatcher? = null
    private var backInvokedCallback: OnBackInvokedCallback? = null
    private var runJob: Job? = null
    private var dismissalJob: Job? = null
    private var activeRunId: String? = null
    private var entryGeneration = 0L
    private var presentedEntryGeneration = -1L
    @Volatile
    private var entryShownUptimeMs = 0L
    private var entryInputPending = false
    private var entryWakeReferenceToken: String? = null
    private var entryWakeMode: WakeMode? = null
    private var lockedWakeDraftEntry = false
    private var entryEntranceComplete by mutableStateOf(false)
    private var entryContentReady = false
    private var entryWakeReplyAttempted = false
    private var entryWakeReplyJob: Job? = null
    private var entryScreenContext: EtaAssistantScreenContext? = null
    private var hiddenForForegroundOperation = false
    private var handoffInProgress by mutableStateOf(false)
    private var handoffExitRequested by mutableStateOf(false)
    private val inputText = TextFieldState()
    private var inputFocusRequestKey by mutableIntStateOf(-1)
    private var uiState by mutableStateOf(EtaVoiceUiState())

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        activeService = this
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        scope.launch(Dispatchers.Main.immediate) {
            SpeechSettingsRepository.settingsFlow().collect { settings ->
                val wasEnabled = speechSettings?.recognitionEnabled == true
                wakeRecognitionEnabled = settings.recognitionEnabled
                speechSettings = settings
                if (wasEnabled && !settings.recognitionEnabled) {
                    cancelSpeech()
                    if (windowView != null && activeRunId == null) entryInputPending = true
                }
                presentEntryInput()
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            EtaWakeService.activeMode.collect { mode ->
                if (entryWakeReplyJob != null && entryWakeMode != mode) bypassWakeReply()
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            speechInput.state.collect { state ->
                speechLevel = state.level
                if (state.preview.isNotBlank() && state.preview != inputText.text.toString()) {
                    inputText.setTextAndPlaceCursorAtEnd(state.preview)
                }
                speechState = EtaSpeechState(
                    phase = state.phase,
                    // 连接、聆听、识别中的阶段播报由语音条目与波形承担，反馈条只保留错误提示，
                    // 避免与语音界面重复叙事。
                    message = state.error,
                    configureAvailable = state.configureAvailable,
                    feedbackIsError = state.error != null,
                    holdToTalk = speechHeld && state.active,
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AssistantSpeechForeground.ACTION_STOP -> {
                if (entryWakeReplyJob != null) bypassWakeReply()
                speechInput.cancel()
                playback.stop()
            }
            ACTION_SHOW -> showEntry(
                intent.getStringExtra(EXTRA_SCREEN_CONTEXT_ID),
                wakeEntryMode(intent.getStringExtra(EXTRA_WAKE_MODE), intent.hasExtra(EXTRA_WAKE_MODE)),
                startId, wakeReferenceToken = intent.getStringExtra(EXTRA_WAKE_REFERENCE),
            )
            ACTION_LOCKED_WAKE_DRAFT -> {
                val token = intent.getStringExtra(EXTRA_LOCKED_WAKE_TOKEN)
                val text = token?.let { lockedWakeHandoff.take(it, acceptsLockedWakeDraft()) }
                if (text != null) showEntry(null, WakeMode.ALWAYS, startId, lockedWakeDraft = text)
                else if (windowView == null && detachingWindowView == null && !handoffInProgress) stopSelf(startId)
            }
            ACTION_HANDOFF_READY -> finishHandoff()
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        entryGeneration++
        entryShownUptimeMs = 0L
        EtaAssistantScreenContexts.release(entryScreenContext?.id)
        entryScreenContext = null
        cancelCurrentRun()
        removeWindow()
        scope.cancel()
        cancellationExecutor.shutdown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun acceptsLockedWakeDraft() = EtaWakeService.activeMode.value == WakeMode.ALWAYS &&
        mayPresentWakeEntry(WakeMode.ALWAYS) && Settings.canDrawOverlays(this)

    private fun showEntry(screenContextId: String?, wakeMode: WakeMode?, startId: Int, lockedWakeDraft: String? = null,
        wakeReferenceToken: String? = null,
    ) {
        if (!mayPresentWakeEntry(wakeMode)) {
            if (entryScreenContext?.id != screenContextId) EtaAssistantScreenContexts.release(screenContextId)
            // Do not close an existing entry because a different, stale request was denied.
            if (windowView == null && detachingWindowView == null && !handoffInProgress) stopSelf(startId)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            EtaAssistantScreenContexts.release(screenContextId)
            AndroidAgentLogger.warnThrottled("eta_assistant_overlay_permission_missing") {
                "Eta assistant overlay permission is missing"
            }
            stopSelf()
            return
        }
        // 长按电源键的按下/松开或双路派发可能跨越 1s 去重窗后再次到达，
        // 浮窗仍处于刚唤起的初始空闲态时直接合并，避免重建窗口重播入场光效。
        if (lockedWakeDraft == null && !lockedWakeDraftEntry && entryWakeMode == wakeMode && isFreshVisibleEntry()) {
            if (entryScreenContext == null && screenContextId != null) {
                entryScreenContext = EtaAssistantScreenContexts.find(screenContextId)
            } else if (entryScreenContext?.id != screenContextId) {
                EtaAssistantScreenContexts.release(screenContextId)
            }
            return
        }
        dismissalJob?.cancel()
        dismissalJob = null
        cancelCurrentRun()
        if (entryScreenContext?.id != screenContextId) {
            EtaAssistantScreenContexts.release(entryScreenContext?.id)
            entryScreenContext = EtaAssistantScreenContexts.find(screenContextId)
        }
        removeWindow()
        entryWakeReferenceToken = wakeReferenceToken.takeIf { wakeMode != null }
        entryWakeMode = wakeMode
        lockedWakeDraftEntry = lockedWakeDraft != null
        val generation = ++entryGeneration
        presentedEntryGeneration = -1L
        entryInputPending = lockedWakeDraft == null
        entryEntranceComplete = false
        entryContentReady = false
        entryWakeReplyAttempted = false
        inputFocusRequestKey = -1
        inputText.clearText()
        uiState = EtaVoiceUiState()
        hiddenForForegroundOperation = false
        handoffInProgress = false
        handoffExitRequested = false
        if (lockedWakeDraft != null) inputText.setTextAndPlaceCursorAtEnd(lockedWakeDraft)
        presentEntry(generation)
        if (lockedWakeDraftEntry) scope.launch(Dispatchers.Main.immediate) {
            while (entryGeneration == generation && windowView != null) {
                if (!acceptsLockedWakeDraft()) {
                    inputText.clearText()
                    removeWindow()
                    stopSelf()
                    break
                }
                delay(WAKE_REVOCATION_POLL_MS)
            }
        }
    }

    private fun presentEntry(generation: Long) {
        if (generation != entryGeneration || presentedEntryGeneration == generation) return
        presentedEntryGeneration = generation
        showWindow()
        if (windowView == null) {
            entryShownUptimeMs = 0L
            stopSelf()
            return
        }
        entryShownUptimeMs = SystemClock.uptimeMillis()
        presentEntryInput()
    }

    private fun isFreshVisibleEntry(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean =
        shouldCoalesceFreshEntry(
            hasWindow = windowView != null,
            isDetaching = detachingWindowView != null,
            isDismissing = dismissalJob != null,
            hiddenForForegroundOperation = hiddenForForegroundOperation,
            handoffInProgress = handoffInProgress,
            handoffExitRequested = handoffExitRequested,
            hasActiveRun = activeRunId != null,
            hasMessages = uiState.messages.isNotEmpty(),
            entryShownUptimeMs = entryShownUptimeMs,
            nowUptimeMs = nowUptimeMs,
        )

    private fun presentEntryInput() {
        if (!entryInputPending || windowView == null || activeRunId != null) return
        val wakeMode = entryWakeMode
        if (!mayPresentWakeEntry(wakeMode)) {
            entryInputPending = false
            removeWindow()
            stopSelf()
            return
        }
        val settings = speechSettings ?: return
        val canRecord = settings.recognitionEnabled &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (entryWakeReplyJob != null) return
        if (canRecord && wakeMode != null && !entryWakeReplyAttempted) {
            entryWakeReplyAttempted = true
            if (WakeReplyRecording.builtinEnabled(this) && EtaWakeService.activeMode.value == wakeMode) {
                beginWakeReply(checkNotNull(windowView), wakeMode)
                return
            }
        }
        // 文字模式先完成唤醒光效和输入栏显现，最后才交接焦点并请求键盘。
        if (!canRecord && (!entryEntranceComplete || !entryContentReady)) return
        entryInputPending = false
        if (canRecord) {
            val guard = wakeMode?.let { mode -> WakeCaptureGuard { wakeRecognitionEnabled && mayPresentWakeEntry(mode) } }
            val token = entryWakeReferenceToken
            entryWakeReferenceToken = null
            startSpeech(captureAllowed = guard, wakeReferenceToken = token)
        } else {
            if (settings.recognitionEnabled) {
                speechState = EtaSpeechState(errorRes = R.string.voice_audio_permission)
            }
            showKeyboard()
        }
    }

    private fun bypassWakeReply() {
        entryInputPending = false
        val job = entryWakeReplyJob
        entryWakeReplyJob = null
        job?.cancel()
    }

    private fun beginWakeReply(view: View, mode: WakeMode) {
        val generation = entryGeneration
        val entryAllowed = WakeCaptureGuard {
            generation == entryGeneration && entryInputPending && windowView === view &&
                wakeRecognitionEnabled && EtaWakeService.activeMode.value == mode &&
                Settings.canDrawOverlays(this) && mayPresentWakeEntry(mode)
        }
        fun visible() = view.isAttachedToWindow && view.isShown &&
            view.windowVisibility == View.VISIBLE && view.hasWindowFocus()
        fun authorized() = entryAllowed() && WakeReplyRecording.builtinEnabled(this)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (generation == entryGeneration && windowView === view) bypassWakeReply()
            }
        }
        val job = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) {
            val registered = runCatching {
                registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
            }.isSuccess
            val owner = currentCoroutineContext().job
            try {
                if (registered) withTimeoutOrNull(3_100L) {
                    while (!entryContentReady || !visible()) {
                        if (!authorized()) return@withTimeoutOrNull
                        delay(40)
                    }
                    if (!authorized() || !view.isHardwareAccelerated || !awaitWakeReplyFrame(view)) return@withTimeoutOrNull
                    if (!authorized() || !visible()) return@withTimeoutOrNull
                    try {
                        WakeReplyRecording.speakBuiltin(
                            this@EtaAssistantOverlayService,
                            getString(listOf(R.string.wake_reply_here, R.string.wake_reply_listening).random()),
                            speechForeground::playback, speechForeground::stop,
                        ) { authorized() && visible() }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        // Audio focus can close TTS while the entry itself is still valid.
                        if (!currentCoroutineContext().isActive) throw e
                    } catch (_: Exception) {
                        // No installed offline voice, restricted audio focus, or failed playback.
                        // Do not fall back to a network voice or block microphone capture.
                    }
                }
                // Let queued speaker output drain before automatic microphone capture.
                if (WakeReplyRecording.suppressesWakeDetection()) delay(WakeReplyRecording.DRAIN_MS)
                entryWakeReplyJob = null
                if (entryAllowed() && visible()) presentEntryInput() else entryInputPending = false
            } finally {
                if (entryWakeReplyJob === owner) {
                    entryWakeReplyJob = null
                    entryInputPending = false
                }
                if (registered) unregisterReceiver(receiver)
            }
        }
        entryWakeReplyJob = job
        job.start()
    }

    private suspend fun awaitWakeReplyFrame(view: View) = suspendCancellableCoroutine<Boolean> { continuation ->
        val observer = view.viewTreeObserver
        if (!observer.isAlive) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }
        // addView alone does not prove the assistant content was drawn. Require a submitted
        // hardware frame after the content's entrance animation finished; otherwise time out silently.
        val callback = Runnable { continuation.resume(true) }
        observer.registerFrameCommitCallback(callback)
        continuation.invokeOnCancellation {
            if (observer.isAlive) observer.unregisterFrameCommitCallback(callback)
        }
        view.postInvalidateOnAnimation()
    }

    private fun startSpeech(holdToTalk: Boolean = false) = startSpeech(holdToTalk, captureAllowed = null)

    private fun startSpeech(holdToTalk: Boolean = false, captureAllowed: (() -> Boolean)?, wakeReferenceToken: String? = null) {
        if (captureAllowed?.invoke() == false) return
        val settings = speechSettings ?: return
        if (activeRunId != null || !settings.recognitionEnabled) return
        bypassWakeReply()
        playback.stop()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                dismissAndStop()
            } catch (_: RuntimeException) {
                speechState = EtaSpeechState(errorRes = R.string.voice_audio_permission)
            }
            return
        }
        inputFocusRequestKey = -1
        inputText.clearText()
        updateSoftInput(visible = false)
        windowView?.let { view ->
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
        }
        speechLevel = 0f
        speechHeld = holdToTalk
        speechState = EtaSpeechState(phase = EtaSpeechPhase.STARTING, holdToTalk = holdToTalk)
        val effective = if (captureAllowed != null && !holdToTalk) {
            settings.copy(autoSendSilenceMs = wakeCommandPauseMs(settings.autoSendSilenceMs))
        } else settings
        speechInput.start(settings = effective, holdToTalk = holdToTalk, captureAllowed = captureAllowed,
            wakeReferenceToken = wakeReferenceToken)
    }

    private fun cancelSpeech() {
        if (entryWakeReplyJob != null) bypassWakeReply()
        speechInput.cancel()
        speechHeld = false
        speechState = EtaSpeechState()
    }

    private fun switchToKeyboard() {
        speechInput.cancel()
        speechState = EtaSpeechState()
        showKeyboard()
    }

    private fun showWindow() {
        if (windowView != null) return
        val generation = entryGeneration
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val compose = createComposeView {
            val appearance by AppearanceSettingsRepository.settingsFlow()
                .collectAsStateWithLifecycle(initialValue = AppearanceSettings())
            AgentAppTheme(
                appearance = appearance,
            ) {
                // ColorOS 在 Overlay 窗口切换期间可能短暂使用软件画布；RuntimeShader
                // 无法在该画布绘制，因此浮窗统一使用 Miuix 的圆角回退路径。
                val speechSettings by remember { SpeechSettingsRepository.settingsFlow() }
                    .collectAsStateWithLifecycle(initialValue = null)
                val playbackState = playback.state.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalSquircleEnabled provides false,
                    LocalSpeechPlayback provides playback,
                    LocalSpeechPlaybackEnabled provides (speechSettings?.let { it.tts != TtsProvider.NONE } == true),
                    LocalSpeechPlaybackProgress provides playbackState) {
                    SpeechPlaybackErrors(playback)
                    EtaVoicePanel(
                        state = uiState,
                        speech = speechState,
                        recognitionEnabled = speechSettings?.recognitionEnabled,
                        entranceComplete = entryEntranceComplete,
                        onEntranceFinished = {
                            if (generation == entryGeneration) {
                                entryEntranceComplete = true
                                presentEntryInput()
                            }
                        },
                        onContentReady = {
                            if (generation == entryGeneration) {
                                entryContentReady = true
                                presentEntryInput()
                            }
                        },
                        onInputFocus = {
                            bypassWakeReply()
                            if (!speechState.active && speechState.hasFeedback) {
                                speechState = EtaSpeechState()
                            }
                        },
                        speechLevel = { speechLevel },
                        onMicrophone = ::startSpeech,
                        onCancelSpeech = ::cancelSpeech,
                        onFinishSpeech = { speechInput.finish() },
                        onOpenSpeechSettings = {
                            openSpeechSettings(this)
                            dismissAndStop()
                        },
                        onKeyboard = ::switchToKeyboard,
                        input = inputText,
                        inputFocusRequestKey = inputFocusRequestKey,
                        onInputEdited = {
                            if (!speechState.active && speechState.hasFeedback) {
                                speechState = EtaSpeechState()
                            }
                        },
                        onSuggestionClick = ::submitScreenPrompt,
                        onSubmit = ::submitInput,
                        onStop = ::stopCurrentRun,
                        onClose = ::dismissAndStop,
                        canOpenConversation = activeRunId == null &&
                            uiState.messages.any { message ->
                                message is AgentMessageUi && message.content.isNotBlank()
                            },
                        handoffRunning = handoffInProgress,
                        exitRequested = handoffExitRequested,
                        onOpenConversation = ::openConversation,
                    )
                }
            }
        }
        val view = EtaAssistantWindowView(this, compose,
            onFocusReady = { if (windowView === it) registerSystemBackCallback(it) },
            onBack = { if (windowView === it) dismissAndStop() },
        ).apply {
            // Window-owned recomposition resolves both owners from the actual WindowManager root.
            setViewTreeLifecycleOwner(this@EtaAssistantOverlayService)
            setViewTreeSavedStateRegistryOwner(this@EtaAssistantOverlayService)
        }
        // 窗口由 Service 通过 WindowManager 挂载，Activity.setShowWhenLocked 无法作用于该窗口。
        @Suppress("DEPRECATION")
        val showWhenLocked = if (entryWakeMode == null) WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED else 0
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                showWhenLocked or
                (if (lockedWakeDraftEntry) WindowManager.LayoutParams.FLAG_SECURE else 0) or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            dimAmount = 0f
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            title = "EtaAssistantOverlay"
        }
        if (!mayPresentWakeEntry(entryWakeMode)) return
        runCatching { wm.addView(view, params) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("eta_assistant_overlay_add_failed") {
                "Eta assistant overlay addView failed: type=${throwable.javaClass.simpleName}"
            }
            return
        }
        windowManager = wm
        windowView = view
        windowParams = params
        registerSystemBackCallback(view)
        view.post {
            if (windowView === view && backInvokedDispatcher == null) registerSystemBackCallback(view)
        }
        view.requestFocus()
    }

    private fun createComposeView(content: @Composable () -> Unit): ComposeView =
        ComposeView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setViewTreeLifecycleOwner(this@EtaAssistantOverlayService)
            setViewTreeSavedStateRegistryOwner(this@EtaAssistantOverlayService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent(content)
        }

    private fun registerSystemBackCallback(view: View) {
        val dispatcher = view.findOnBackInvokedDispatcher()
        if (dispatcher != null && backInvokedDispatcher === dispatcher) return
        unregisterSystemBackCallback()
        if (dispatcher == null) {
            AndroidAgentLogger.warn("Eta assistant overlay back dispatcher unavailable")
            return
        }
        val callback = OnBackInvokedCallback { if (windowView === view) dismissAndStop() }
        dispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_OVERLAY,
            callback,
        )
        backInvokedDispatcher = dispatcher
        backInvokedCallback = callback
    }

    private fun unregisterSystemBackCallback() {
        val dispatcher = backInvokedDispatcher
        val callback = backInvokedCallback
        backInvokedDispatcher = null
        backInvokedCallback = null
        if (dispatcher != null && callback != null) {
            dispatcher.unregisterOnBackInvokedCallback(callback)
        }
    }

    private fun showKeyboard() {
        bypassWakeReply()
        // Current UI state models messages + phase; input prompting lives in the composer hint.
        // Keep existing speech feedback (for example microphone permission) and the user's draft.
        uiState = uiState.copy(phase = EtaVoicePhase.READY)
        updateSoftInput(visible = true)
        inputFocusRequestKey++
    }

    private fun submitInput() {
        val prompt = inputText.text.toString().trim()
        if (prompt.isBlank() || activeRunId != null) return
        submitPrompt(prompt)
    }

    private fun submitPrompt(prompt: String) = submitPromptInternal(prompt, fromSpeech = false)

    // These chips explicitly ask about the screen under the assistant. Ordinary
    // typed and spoken questions do not opt in to either the image or assist text.
    private fun submitScreenPrompt(prompt: String) =
        submitPromptInternal(prompt, fromSpeech = false, includeScreenContext = true)

    private fun submitPromptInternal(prompt: String, fromSpeech: Boolean, includeScreenContext: Boolean = false) {
        if (lockedWakeDraftEntry && !acceptsLockedWakeDraft()) return
        val normalized = prompt.trim()
        if (normalized.isBlank() || activeRunId != null) {
            if (fromSpeech) AndroidAgentLogger.info("Eta overlay speech stage=skipped busy=${activeRunId != null}")
            return
        }
        if (fromSpeech) AndroidAgentLogger.info("Eta overlay speech stage=accepted")
        bypassWakeReply()
        inputFocusRequestKey = -1
        speechInput.cancel()
        speechState = EtaSpeechState()
        playback.stop()
        val restrictedEntry = lockedWakeDraftEntry
        val capture = entryScreenContext.takeIf { includeScreenContext && !restrictedEntry }
        inputText.clearText()
        activeRunId = UUID.randomUUID().toString()
        val runId = activeRunId ?: return
        uiState = uiState.copy(
            phase = EtaVoicePhase.PROCESSING,
            messages = uiState.messages + UserMessageUi(
                id = "user-$runId",
                content = normalized,
            ),
        )
        updateSoftInput(visible = false)
        runJob = scope.launch {
            val speechConfig = if (fromSpeech) SpeechSettingsRepository.settings() else null
            val screen = capture?.snapshot() ?: EtaAssistantScreenContext.Snapshot()
            val runImages = listOfNotNull(screen.image)
            val config = AgentModelClient.loadConfig()
            val payload = AgentExternalArchivePayload(
                userText = normalized,
                conversationKey = conversationKey,
                title = normalized.take(40),
            )
            if (restrictedEntry && !acceptsLockedWakeDraft()) return@launch
            if (fromSpeech) AndroidAgentLogger.info("Eta overlay speech stage=dispatch")
            val result = runtimeClient.run(
                request = AgentRuntimeWire.RunRequest(
                    runId = runId,
                    prompt = normalized,
                    assistantScreenContext = screen.text,
                    config = config,
                    images = runImages,
                    history = conversationHistory,
                    modelSessionId = conversationKey,
                    handoff = AgentRuntimeWire.EntryHandoff(
                        id = "$conversationKey:$runId",
                        source = AgentRuntimeWire.ETA_VOICE_HANDOFF_SOURCE,
                        payload = payload.toJson(),
                        dismissEntrySurfaceOnForegroundOperation = true,
                    ),
                ),
                onEvent = { event -> handleRuntimeEvent(runId, event) },
            )
            if (fromSpeech) AndroidAgentLogger.info("Eta overlay speech stage=returned ok=${result.ok}")
            val shouldStopAfterResult = withContext(Dispatchers.Main.immediate) {
                if (activeRunId != runId) return@withContext false
                flushPendingDelta(runId)
                activeRunId = null
                runJob = null
                if (result.contextSnapshot != null) {
                    conversationHistory = result.contextSnapshot.messages
                } else if (result.ok) {
                    conversationHistory = conversationHistory +
                        AgentModelClient.buildUserHistoryMessage(normalized, runImages) + result.transcript
                }
                if (result.ok) {
                    uiState = uiState.copy(
                        phase = EtaVoicePhase.READY,
                        messages = finishRunMessages(runId, result),
                    )
                } else {
                    uiState = uiState.copy(
                        phase = EtaVoicePhase.ERROR,
                        messages = finishRunMessages(runId, result),
                    )
                }
                // 熄屏不再拦掉自动播报：配合"熄屏继续朗读"，耳机里也能听完这一轮回答。
                if (!hiddenForForegroundOperation && windowView?.isShown == true && result.ok &&
                    speechConfig?.autoSpeak == true && speechConfig.tts != TtsProvider.NONE) {
                    val messageId = uiState.messages.filterIsInstance<AgentMessageUi>().lastOrNull()?.id ?: runId
                    playback.speak(messageId, result.content, settings = speechConfig)
                }
                if (!hiddenForForegroundOperation) {
                    updateSoftInput(visible = false)
                }
                hiddenForForegroundOperation
            }
            runtimeClient.ackResult(runId)
            if (shouldStopAfterResult) {
                withContext(Dispatchers.Main.immediate) {
                    if (activeRunId == null) {
                        removeWindow()
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun handleRuntimeEvent(runId: String, event: AgentEvent) {
        scope.launch(Dispatchers.Main.immediate) {
            if (activeRunId != runId) return@launch
            if (AgentOverlayVisibilityPolicy.shouldDismissEntrySurfaceFor(event)) {
                hideForForegroundOperation()
            }
            if (event is AgentEvent.AssistantBlockDelta) {
                if (event.kind == AgentEvent.AssistantBlockKind.TOOL_CALL || event.delta.isEmpty()) return@launch
                eventCoalescer.append(runId, event)?.let { ready ->
                    uiState = projectRuntimeEvent(runId, ready, uiState)
                }
                if (deltaFlushJob?.isActive != true) {
                    deltaFlushJob = scope.launch(Dispatchers.Main.immediate) {
                        delay(50)
                        deltaFlushJob = null
                        if (activeRunId == runId) flushPendingDelta(runId)
                    }
                }
            } else {
                flushPendingDelta(runId)
                uiState = projectRuntimeEvent(runId, event, uiState)
            }
        }
    }

    private fun flushPendingDelta(runId: String) {
        deltaFlushJob?.cancel()
        deltaFlushJob = null
        eventCoalescer.flush(runId)?.let { event ->
            uiState = projectRuntimeEvent(runId, event, uiState)
        }
    }

    private fun projectRuntimeEvent(
        runId: String,
        event: AgentEvent,
        state: EtaVoiceUiState,
    ): EtaVoiceUiState {
        var messages = runMessageProjector.applyEvent(runId, event, state.messages)
        var phase = state.phase
        when (event) {
            is AgentEvent.UserSupplementReceived -> {
                val id = "user-$runId-supplement-${event.index}"
                if (messages.none { it.id == id }) {
                    messages = messages + UserMessageUi(id = id, content = event.text)
                }
            }
            is AgentEvent.RunFailed -> phase = EtaVoicePhase.ERROR
            else -> Unit
        }
        return state.copy(messages = messages, phase = phase)
    }

    private fun finishRunMessages(
        runId: String,
        result: AgentRuntimeWire.RunResult,
    ): List<AgentChatMessageUi> {
        var messages = runMessageProjector.finalizeText(
            runId,
            runMessageProjector.finalizeThinking(runId, uiState.messages),
        )
        if (!result.ok) {
            messages = runMessageProjector.failRunningTools(
                result.error ?: SYNTHETIC_RUNTIME_FAILED,
                messages,
            )
        }
        val notice = when {
            result.ok && result.content.isBlank() -> SystemNoticeCode.EmptyResult
            !result.ok && (
                result.error == LEGACY_STOPPED_ERROR ||
                    result.error == SYNTHETIC_STOPPED ||
                    result.error == "Stopped" ||
                    result.error == getString(R.string.runtime_err_stopped)
                ) -> SystemNoticeCode.Stopped
            !result.ok -> SystemNoticeCode.RuntimeFailed
            else -> null
        }
        messages = AgentRunMessageProjector.applyResult(
            runId, messages, result.content, notice,
            detail = result.error.takeIf { notice == SystemNoticeCode.RuntimeFailed },
        )
        runMessageProjector.clearRun(runId)
        return messages
    }

    private fun stopCurrentRun() {
        val runId = activeRunId
        if (runId != null) {
            flushPendingDelta(runId)
            activeRunId = null
            requestRuntimeCancellation(runId)
            runJob?.cancel()
            runJob = null
            uiState = uiState.copy(
                phase = EtaVoicePhase.READY,
                messages = runMessageProjector.failRunningTools(
                    SYNTHETIC_STOPPED,
                    runMessageProjector.finalizeText(
                        runId,
                        runMessageProjector.finalizeThinking(runId, uiState.messages),
                    ),
                ),
            )
            runMessageProjector.clearRun(runId)
            updateSoftInput(visible = true)
            inputFocusRequestKey++
        } else {
            dismissAndStop()
        }
    }

    private fun cancelCurrentRun() {
        playback.stop()
        speechInput.cancel()
        speechState = EtaSpeechState()
        val runId = activeRunId ?: return
        flushPendingDelta(runId)
        activeRunId = null
        requestRuntimeCancellation(runId)
        runJob?.cancel()
        runJob = null
    }

    private fun requestRuntimeCancellation(runId: String) {
        runCatching {
            cancellationExecutor.execute { runtimeClient.cancelRun(runId) }
        }
    }

    private fun updateSoftInput(visible: Boolean) {
        val wm = windowManager ?: return
        val view = windowView ?: return
        val params = windowParams ?: return
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
            if (visible) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            }
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun hideForForegroundOperation(onComplete: ((Boolean) -> Unit)? = null) {
        hiddenForForegroundOperation = true
        EtaVoiceInteractionSession.requestHideForForegroundOperation(this)
        removeWindow(onComplete)
    }

    private fun removeWindow(onComplete: ((Boolean) -> Unit)? = null) {
        entryShownUptimeMs = 0L
        bypassWakeReply()
        playback.stop()
        speechInput.cancel()
        speechState = EtaSpeechState()
        unregisterSystemBackCallback()
        detachingWindowView?.let { detachingView ->
            onComplete?.let(windowDetachCallbacks::add)
            if (!detachingView.isAttachedToWindow) {
                finishWindowDetach(success = true)
            }
            return
        }

        val view = windowView
        val wm = windowManager
        if (view == null || wm == null || !view.isAttachedToWindow) {
            windowView = null
            windowParams = null
            windowManager = null
            onComplete?.invoke(true)
            return
        }

        onComplete?.let(windowDetachCallbacks::add)
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit

            override fun onViewDetachedFromWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                finishWindowDetach(success = true)
            }
        }
        detachingWindowView = view
        view.addOnAttachStateChangeListener(attachListener)

        val removed = runCatching {
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
            wm.removeView(view)
            view.content.disposeComposition()
            true
        }.getOrElse { throwable ->
            view.removeOnAttachStateChangeListener(attachListener)
            AndroidAgentLogger.warnThrottled("eta_assistant_overlay_remove_failed") {
                "Eta assistant overlay removeView failed: type=${throwable.javaClass.simpleName}"
            }
            false
        }
        if (!removed) {
            finishWindowDetach(success = false)
            return
        }

        windowView = null
        windowParams = null
        windowManager = null
        if (!view.isAttachedToWindow) {
            view.removeOnAttachStateChangeListener(attachListener)
            finishWindowDetach(success = true)
        }
    }

    private fun finishWindowDetach(success: Boolean) {
        detachingWindowView = null
        val callbacks = windowDetachCallbacks.toList()
        windowDetachCallbacks.clear()
        callbacks.forEach { callback -> callback(success) }
    }

    private fun dismissAndStop() {
        if (dismissalJob?.isActive == true) return
        bypassWakeReply()
        entryGeneration++
        EtaAssistantScreenContexts.release(entryScreenContext?.id)
        entryScreenContext = null
        cancelCurrentRun()
        handoffExitRequested = true
        dismissalJob = scope.launch(Dispatchers.Main.immediate) {
            delay(HANDOFF_EXIT_DURATION_MS)
            removeWindow()
            stopSelf()
        }
    }

    private fun openConversation() {
        if (handoffInProgress || activeRunId != null || uiState.messages.isEmpty()) return
        handoffInProgress = true
        AndroidAgentLogger.info("Eta assistant handoff requested")
        updateSoftInput(visible = false)
        val intent = Intent(this, MainActivity::class.java)
            .setAction(ACTION_OPEN_CONVERSATION)
            .putExtra(EXTRA_CONVERSATION_KEY, conversationKey)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        val creatorOptions = ActivityOptions.makeBasic().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                pendingIntentCreatorBackgroundActivityStartMode = conversationHandoffStartMode()
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            HANDOFF_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions.toBundle(),
        )
        val senderOptions = ActivityOptions.makeBasic().apply {
            pendingIntentBackgroundActivityStartMode = conversationHandoffStartMode()
        }
        runCatching { pendingIntent.send(this, 0, null, null, null, null, senderOptions.toBundle()) }
            .onFailure {
                handoffInProgress = false
                AndroidAgentLogger.warn("Eta assistant handoff activity launch failed")
                return
            }
        scope.launch(Dispatchers.Main.immediate) {
            delay(HANDOFF_TIMEOUT_MS)
            if (handoffInProgress) {
                AndroidAgentLogger.warn("Eta assistant handoff timed out waiting for chat")
                handoffInProgress = false
            }
        }
    }

    private fun finishHandoff() {
        if (!handoffInProgress) return
        if (handoffExitRequested) return
        AndroidAgentLogger.info("Eta assistant handoff chat ready")
        handoffExitRequested = true
        scope.launch(Dispatchers.Main.immediate) {
            delay(HANDOFF_EXIT_DURATION_MS)
            handoffInProgress = false
            removeWindow()
            stopSelf()
        }
    }

    internal companion object {
        const val ACTION_SHOW = "io.github.mangi.eta.agent.voice.SHOW"
        const val ACTION_OPEN_CONVERSATION = "io.github.mangi.eta.agent.voice.OPEN_CONVERSATION"
        const val EXTRA_CONVERSATION_KEY = "io.github.mangi.eta.agent.voice.extra.CONVERSATION_KEY"
        private const val EXTRA_SCREEN_CONTEXT_ID = "assistant_screen_context_id"
        private const val ACTION_HANDOFF_READY = "io.github.mangi.eta.agent.voice.HANDOFF_READY"
        private const val HANDOFF_TIMEOUT_MS = 5_000L
        private const val HANDOFF_EXIT_DURATION_MS = 220L
        private const val HANDOFF_REQUEST_CODE = 0x455441
        private const val LEGACY_STOPPED_ERROR = "已停止"
        private const val SYNTHETIC_STOPPED = "eta_status:stopped"
        private const val SYNTHETIC_RUNTIME_FAILED = "eta_status:runtime_failed"
        private const val FOREGROUND_DISMISS_TIMEOUT_MS = 2_000L
        internal const val FRESH_ENTRY_COALESCE_WINDOW_MS = 5_000L
        private const val ACTION_LOCKED_WAKE_DRAFT = "io.github.mangi.eta.agent.voice.LOCKED_WAKE_DRAFT"
        private const val EXTRA_LOCKED_WAKE_TOKEN = "locked_wake_token"
        private const val LOCKED_WAKE_HANDOFF_TTL_MS = 3_000L
        private val mainHandler = Handler(Looper.getMainLooper())
        private val lockedWakeHandoff = LockedWakeHandoff(SystemClock::elapsedRealtime, LOCKED_WAKE_HANDOFF_TTL_MS)

        @Volatile
        private var activeService: EtaAssistantOverlayService? = null


        internal fun isAssistantOpen(): Boolean = activeService != null

        // The picker and wake service both live in the overlay process and call on Main.
        internal fun cancelActiveWakeReply() {
            val service = activeService ?: return
            if (service.entryWakeReplyJob != null) service.bypassWakeReply()
        }

        fun hasFreshVisibleEntry(wakeMode: WakeMode?): Boolean =
            activeService?.let { it.entryWakeMode == wakeMode && it.isFreshVisibleEntry() } == true

        internal fun shouldCoalesceFreshEntry(
            hasWindow: Boolean,
            isDetaching: Boolean,
            isDismissing: Boolean,
            hiddenForForegroundOperation: Boolean,
            handoffInProgress: Boolean,
            handoffExitRequested: Boolean,
            hasActiveRun: Boolean,
            hasMessages: Boolean,
            entryShownUptimeMs: Long,
            nowUptimeMs: Long,
            coalesceWindowMs: Long = FRESH_ENTRY_COALESCE_WINDOW_MS,
        ): Boolean {
            if (!hasWindow || isDetaching || isDismissing) return false
            if (hiddenForForegroundOperation || handoffInProgress || handoffExitRequested) return false
            if (hasActiveRun || hasMessages) return false
            if (entryShownUptimeMs <= 0L) return false
            return nowUptimeMs - entryShownUptimeMs in 0L..coalesceWindowMs
        }

        /**
         * Eta 自己拥有入口浮层，直接关闭并等待具体 View detach；不能按包名猜测，
         * 因为入口、Runtime 与结果浮层都属于同一个包。
         */
        fun dismissForForegroundOperation(context: Context): Boolean {
            val service = activeService
            if (service == null) {
                EtaVoiceInteractionSession.requestHideForForegroundOperation(context)
                return true
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                service.hideForForegroundOperation()
                return service.windowView == null && service.detachingWindowView == null
            }

            val completed = CountDownLatch(1)
            val dismissed = AtomicBoolean(false)
            mainHandler.post {
                val current = activeService
                if (current == null) {
                    EtaVoiceInteractionSession.requestHideForForegroundOperation(context)
                    dismissed.set(true)
                    completed.countDown()
                } else if (current !== service) {
                    completed.countDown()
                } else {
                    current.hideForForegroundOperation { success ->
                        dismissed.set(success)
                        completed.countDown()
                    }
                }
            }
            return try {
                completed.await(FOREGROUND_DISMISS_TIMEOUT_MS, TimeUnit.MILLISECONDS) &&
                    dismissed.get()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }

        fun showLockedWakeDraft(context: Context, text: String) {
            if (!context.mayPresentWakeEntry(WakeMode.ALWAYS) || !Settings.canDrawOverlays(context) ||
                EtaWakeService.activeMode.value != WakeMode.ALWAYS) return
            val token = UUID.randomUUID().toString()
            lockedWakeHandoff.offer(token, text)
            mainHandler.postDelayed({ lockedWakeHandoff.clear(token) }, LOCKED_WAKE_HANDOFF_TTL_MS)
            runCatching {
                context.startService(Intent(context, EtaAssistantOverlayService::class.java)
                    .setAction(ACTION_LOCKED_WAKE_DRAFT).putExtra(EXTRA_LOCKED_WAKE_TOKEN, token))
            }.onFailure { lockedWakeHandoff.clear(token) }
        }

        fun show(context: Context, screenContextId: String?, wakeMode: WakeMode? = null, wakeReferenceToken: String? = null) {
            context.applicationContext.startService(
                Intent(context.applicationContext, EtaAssistantOverlayService::class.java)
                    .setAction(ACTION_SHOW)
                    .putExtra(EXTRA_SCREEN_CONTEXT_ID, screenContextId)
                    .apply {
                        if (wakeMode != null) putExtra(EXTRA_WAKE_MODE, wakeMode.name)
                        if (wakeReferenceToken != null) putExtra(EXTRA_WAKE_REFERENCE, wakeReferenceToken)
                    },
            )
        }

        fun dismiss(context: Context) {
            context.applicationContext.stopService(
                Intent(context.applicationContext, EtaAssistantOverlayService::class.java),
            )
        }

        fun notifyHandoffReady(context: Context) {
            context.applicationContext.startService(
                Intent(context.applicationContext, EtaAssistantOverlayService::class.java)
                    .setAction(ACTION_HANDOFF_READY),
            )
        }
    }
}
