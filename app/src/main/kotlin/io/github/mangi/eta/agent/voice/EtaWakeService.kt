package io.github.mangi.eta.agent.voice

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import android.widget.Toast
import android.provider.Settings
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import io.github.mangi.eta.ui.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import kotlinx.coroutines.flow.update
import java.util.UUID

internal enum class WakePhrase(val preset: WakeKeyword?) {
    HELLO(WakeKeyword("eta-wake/keywords.txt")),
    REPEATED(WakeKeyword("eta-wake/repeated.txt")),
    CUSTOM(null),
}

internal enum class WakeSensitivity(val threshold: Float) {
    NORMAL(0.35f), HIGH(0.24f), LOW(0.50f),
}

internal object WakeOptions {
    private fun prefs(context: Context) = context.getSharedPreferences("eta_wake_options", Context.MODE_PRIVATE)
    fun phrase(context: Context) = WakePhrase.entries.firstOrNull { it.name == prefs(context).getString("phrase", null) } ?: WakePhrase.HELLO
    fun sensitivity(context: Context) = WakeSensitivity.entries.firstOrNull { it.name == prefs(context).getString("sensitivity", null) } ?: WakeSensitivity.NORMAL
    fun vibrate(context: Context) = prefs(context).getBoolean("vibrate", true)
    private val revision = MutableStateFlow(0L)
    val detectorRevision = revision.asStateFlow()
    @Volatile private var compiler: WakeKeywordCompiler? = null

    fun customText(context: Context): String = prefs(context).getString("custom_phrase", null).orEmpty()

    // Call on IO. Revalidate the saved text against the current bundled model, including after upgrades.
    fun compile(context: Context, text: String): CustomWakePhrase {
        val engine = compiler ?: synchronized(this) {
            compiler ?: WakeKeywordCompiler(
                context.assets.open("eta-wake/tokens.txt").bufferedReader().use { it.readLines() },
                context.assets.open("eta-wake/custom-pinyin.tsv").bufferedReader().use { it.readLines() },
            ).also { compiler = it }
        }
        return engine.compile(text)
    }

    fun keyword(context: Context, phrase: WakePhrase, customText: String): WakeKeyword =
        phrase.preset ?: checkNotNull((compile(context, customText) as? CustomWakePhrase.Ready)?.keyword)

    fun setPhrase(context: Context, value: WakePhrase) {
        require(value != WakePhrase.CUSTOM)
        prefs(context).edit().putString("phrase", value.name).apply()
        revision.update { it + 1 }
    }

    fun setCustom(context: Context, value: CustomWakePhrase.Ready) {
        prefs(context).edit().putString("phrase", WakePhrase.CUSTOM.name).putString("custom_phrase", value.text).apply()
        revision.update { it + 1 }
    }

    fun setSensitivity(context: Context, value: WakeSensitivity) {
        prefs(context).edit().putString("sensitivity", value.name).apply()
        revision.update { it + 1 }
    }
    fun setVibrate(context: Context, value: Boolean) { prefs(context).edit().putBoolean("vibrate", value).apply() }
}

internal fun canListenForWake(mode: WakeMode, interactive: Boolean, locked: Boolean, busy: Boolean): Boolean =
    !busy && when (mode) {
        WakeMode.OFF -> false
        WakeMode.SCREEN_ON -> interactive && !locked
        WakeMode.ALWAYS -> true
    }

/** Opt-in microphone foreground service. PCM is consumed in memory and never persisted or uploaded. */
class EtaWakeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val binding by lazy { AssistantBindingRecovery(this) }
    private enum class WakeDispatch { NONE, LOCKED_BROADCAST, LOCKED_BROADCAST_WITH_PROOF, OVERLAY_REQUESTED }
    private var lastWakeHitLogAt = -1_000L

    @Synchronized
    private fun logWakeHit(check: WakeCheck?, dispatch: WakeDispatch) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeHitLogAt < 1_000L) return
        lastWakeHitLogAt = now
        Log.i("EtaWakeService", "keyword_hit check=${check?.name ?: "ABORTED"} dispatch=${dispatch.name}")
    }
    private data class Session(val mode: WakeMode, val generation: String, val notificationOptional: Boolean)

    private var job: Job? = null
    private var latestStartId = 0
    @Volatile private var cooldown = 0L
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        // Queued starts and sticky deliveries reconcile the saved selection, never resurrect OFF.
        if (intent != null && intent.action != ACTION_START) {
            val commandGeneration = intent.data?.schemeSpecificPart ?: LEGACY_GENERATION
            if (commandGeneration != currentGeneration(this)) {
                // An ignored start ID must not prevent a later stop of the active detector.
                if (job?.isActive == true) return START_STICKY
                stopSelf(startId)
                return START_NOT_STICKY
            }
            disable()
            return START_NOT_STICKY
        }
        val session = restore(this)
        if (session == null) {
            disable()
            return START_NOT_STICKY
        }
        val next = session.mode
        running = this
        val previous = job
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.wake_title), NotificationManager.IMPORTANCE_LOW))
            val pendingFlags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val stopCommand = Intent(this, EtaWakeService::class.java).setAction(ACTION_STOP)
                .setData(Uri.fromParts("eta-wake-stop", session.generation, null))
            val stop = PendingIntent.getService(this, 4101, stopCommand, PendingIntent.FLAG_IMMUTABLE)
            val open = PendingIntent.getActivity(this, 4102, Intent(this, MainActivity::class.java), pendingFlags)
            WakeNotification.start(this, CHANNEL, next, open, stop)
        } catch (_: RuntimeException) {
            previous?.cancel()
            fail(session)
            return START_NOT_STICKY
        }
        previous?.cancel()
        mutableMode.value = WakeMode.OFF
        job = scope.launch {
            // Preserve the cleanup chain even if another mode selection cancels this job
            // while it is waiting for the previous detector to release its resources.
            withContext(NonCancellable) { previous?.join() }
            ensureActive()
            try {
                coroutineScope {
                    val settings = SpeechSettingsRepository.settingsFlow()
                    if (!settings.first().recognitionEnabled || !sessionAuthorized(this@EtaWakeService, session)) {
                        if (ownsSession(this@EtaWakeService, session)) disable()
                        return@coroutineScope
                    }
                    mutableMode.value = next
                    if (next == WakeMode.ALWAYS) launch { binding.monitor() }
                    val owner = coroutineContext.job
                    fun revoke() {
                        owner.cancel()
                        if (ownsSession(this@EtaWakeService, session)) disable()
                    }
                    launch {
                        settings.first { !it.recognitionEnabled }
                        revoke()
                    }
                    launch {
                        awaitWakeCaptureRevocation { sessionAuthorized(this@EtaWakeService, session) }
                        revoke()
                    }
                    WakeOptions.detectorRevision.collectLatest { revision ->
                        val phrase = WakeOptions.phrase(this@EtaWakeService)
                        val customText = WakeOptions.customText(this@EtaWakeService)
                        listen(session, phrase, customText, WakeOptions.sensitivity(this@EtaWakeService), revision)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ensureActive(); fail(session) }
            catch (_: LinkageError) { ensureActive(); fail(session) }
        }
        return START_STICKY
    }

    private suspend fun listen(
        session: Session,
        phrase: WakePhrase,
        customText: String,
        sensitivity: WakeSensitivity,
        revision: Long,
    ) = withContext(Dispatchers.IO) {
        val selected = session.mode
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val audioManager = getSystemService(AudioManager::class.java)
        val captureJob = currentCoroutineContext().job
        fun allowed() = captureJob.isActive && revision == WakeOptions.detectorRevision.value && canListenForWake(selected, power.isInteractive,
            keyguard.isKeyguardLocked || keyguard.isDeviceLocked,
            audioManager.mode != AudioManager.MODE_NORMAL || SpeechAudioLease.isInUse() ||
                wakeVerificationSuppressesListening() || EtaAssistantOverlayService.isAssistantOpen() ||
                WakeReplyRecording.suppressesWakeDetection() ||
                SystemClock.elapsedRealtime() < cooldown)
        val keyword = WakeOptions.keyword(this@EtaWakeService, phrase, customText)
        val spotter = createWakeSpotter(this@EtaWakeService, keyword, sensitivity)
        try {
            while (currentCoroutineContext().isActive) {
                if (!allowed()) { delay(180); continue }
                val lock = if (selected == WakeMode.ALWAYS) power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eta:wake-word") else null
                val writeRevision = withContext(Dispatchers.Main.immediate) { LockedWakeOptions.writeRevision(this@EtaWakeService) }
                val filterRevision = writeRevision.speaker
                var wakeReferenceToken: String? = null
                var keywordHit = false
                var outcome: WakeCheck? = null
                var dispatch = WakeDispatch.NONE
                try {
                    val hit = try {
                        lock?.acquire(120_000L)
                        checkWakeRound(
                            this@EtaWakeService, spotter, keyword, ::allowed,
                            onReady = { if (allowed()) recording.value = selected },
                            beforeRecording = { sessionAuthorized(this@EtaWakeService, session) },
                            onReleased = { recording.value = WakeMode.OFF },
                            onKeywordHit = { keywordHit = true },
                            onWakeReference = { wakeReferenceToken = it },
                        )
                    } finally {
                        if (lock?.isHeld == true) lock.release()
                    }
                    outcome = hit
                    fun stillPermitted() = hit.permitsWake(
                        SpeakerFilter.enabled(this@EtaWakeService), filterRevision, SpeakerFilter.revision.value,
                    )
                    if (stillPermitted()) {
                        // Recording is already closed; recheck on Main against verification and screen/lock races.
                        withContext(Dispatchers.Main.immediate) {
                            if (allowed() && stillPermitted()) {
                                dispatchWake(session, power, keyguard, writeRevision.takeIf { hit.permitsWake(it.filtered, it.speaker, SpeakerFilter.revision.value) },
                                    wakeReferenceToken, ::stillPermitted) { dispatch = it }
                            }
                        }
                    } else {
                        // Yield after capture loss or when Android silences this client.
                        delay(750)
                    }
                } finally {
                    if (dispatch == WakeDispatch.NONE) wakeReferenceToken?.let(WakeReferences::discard)
                    if (keywordHit) logWakeHit(outcome, dispatch)
                }
            }
        } finally { spotter.release() }
    }

    private suspend fun dispatchWake(
        session: Session, power: PowerManager, keyguard: KeyguardManager, writeRevision: LockedWriteRevision?,
        wakeReferenceToken: String?,
        stillPermitted: () -> Boolean,
        onDispatched: (WakeDispatch) -> Unit,
    ) {
        val selected = session.mode
        val restricted = !power.isInteractive || keyguard.isKeyguardLocked || keyguard.isDeviceLocked
        if (!sessionAuthorized(this, session) || (restricted && selected != WakeMode.ALWAYS)) return
        cooldown = SystemClock.elapsedRealtime() + 3500
        if (restricted) {
            val status = binding.checkWake()
            currentCoroutineContext().ensureActive()
            if (!stillPermitted() || mutableMode.value != selected || !sessionAuthorized(this, session)) return
            if (status == WakeBinding.BLOCKED) { binding.guide(); return }
            if (power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked) return
            // Let the selected system assistant present its private locked panel; never bypass keyguard.
            val proof = lockedWriteWakeProofs.offer(writeRevision
                ?.unchangedOptIns(LockedWakeOptions.writeRevision(this)))
            sendBroadcast(Intent(ACTION_LOCKED_WAKE).setPackage(packageName)
                .putExtra(EXTRA_WAKE_MODE, selected.name)
                .putExtra(EXTRA_WAKE_REFERENCE, wakeReferenceToken)
                .putExtra(EXTRA_LOCKED_TODO_PROOF, proof))
            onDispatched(if (proof != null) WakeDispatch.LOCKED_BROADCAST_WITH_PROOF else WakeDispatch.LOCKED_BROADCAST)
            if (status == WakeBinding.UNCONFIRMED) return // Dispatch alone is not a success signal.
        } else {
            EtaAssistantOverlayService.show(this, null, wakeMode = selected, wakeReferenceToken = wakeReferenceToken)
            onDispatched(WakeDispatch.OVERLAY_REQUESTED)
            Toast.makeText(this, R.string.wake_detected, Toast.LENGTH_SHORT).show()
        }
        if (WakeOptions.vibrate(this)) runCatching {
            getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(
                VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE),
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION),
            )
        }
    }

    private fun disable() {
        forget(this)
        job?.cancel()
        EtaAssistantOverlayService.cancelActiveWakeReply()
        stopSelf(latestStartId)
    }

    private fun fail(session: Session) {
        if (!ownsSession(this, session)) return
        forget(this)
        Toast.makeText(this, R.string.wake_failed, Toast.LENGTH_LONG).show()
        stopSelf(latestStartId)
    }

    override fun onDestroy() {
        WakeNotification.clear(this)
        scope.cancel()
        if (running === this) {
            running = null
            mutableMode.value = WakeMode.OFF
            recording.value = WakeMode.OFF
        }
        super.onDestroy()
    }

    companion object {
        internal const val ACTION_LOCKED_WAKE = "io.github.mangi.eta.action.LOCKED_WAKE_WORD"
        private const val ACTION_START = "io.github.mangi.eta.action.START_WAKE"
        private const val ACTION_STOP = "io.github.mangi.eta.action.STOP_WAKE"
        private const val CHANNEL = "eta_wake_word"
        private val mutableMode = MutableStateFlow(WakeMode.OFF)
        internal val activeMode = mutableMode.asStateFlow()
        private val requested = MutableStateFlow(WakeMode.OFF)
        internal val requestedMode = requested.asStateFlow()
        private val recording = MutableStateFlow(WakeMode.OFF)
        internal val listeningMode = recording.asStateFlow()

        private const val SESSION_PREFS = "wake_session"
        private const val NOTIFICATION_OPTIONAL = "notification_optional"
        private const val SESSION_GENERATION = "generation"
        private const val LEGACY_GENERATION = "legacy"
        private var explicitlyStopped = false
        private fun prefs(context: Context) = context.getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE)
        private fun boot(context: Context) = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)

        private fun authorized(context: Context, mode: WakeMode): Boolean = runCatching {
            context.wakePlatformAuthorized(mode) && Settings.canDrawOverlays(context)
        }.getOrDefault(false)

        // Main looper: compare and clear without allowing a callback from an older selection
        // to clear the newly persisted mode, even when both selections use the same mode.
        private fun currentGeneration(context: Context): String? {
            val saved = prefs(context)
            if (explicitlyStopped || !saved.contains("mode")) return null
            return saved.getString(SESSION_GENERATION, LEGACY_GENERATION)
        }

        private fun ownsSession(context: Context, session: Session): Boolean =
            currentGeneration(context) == session.generation

        private fun sessionAuthorized(context: Context, session: Session): Boolean =
            authorized(context, session.mode) && (session.notificationOptional || legacyNotificationVisible(context))

        // Retain the old notification gate throughout capture until the user explicitly reselects.
        private fun legacyNotificationVisible(context: Context): Boolean = runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
                manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }.getOrDefault(false)

        private fun forget(context: Context) {
            explicitlyStopped = true
            requested.value = WakeMode.OFF
            mutableMode.value = WakeMode.OFF
            recording.value = WakeMode.OFF
            // A failed commit can leave the old session on disk despite an empty cache.
            val cleared = runCatching { prefs(context).edit().clear().commit() }.getOrDefault(false)
            if (!cleared && !runCatching { context.deleteSharedPreferences(SESSION_PREFS) }.getOrDefault(false)) {
                android.util.Log.e("EtaWakeService", "Could not remove persisted wake session")
            }
        }

        // Called only on the main looper. Never recover from a user stop or a permission kill.
        private fun restore(context: Context): Session? {
            val generation = currentGeneration(context) ?: return null
            val saved = prefs(context)
            val name = saved.getString("mode", null) ?: return null
            val blocked = requested.value == WakeMode.OFF && runCatching {
                val since = saved.getLong("since", 0L)
                context.getSystemService(android.app.ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(context.packageName, 0, 32).any {
                        it.processName == android.app.Application.getProcessName() && it.timestamp >= since &&
                            (it.reason == android.app.ApplicationExitInfo.REASON_USER_REQUESTED ||
                                it.reason == android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE)
                    }
            }.getOrDefault(true)
            val mode = recoverWakeMode(name, saved.getInt("boot", -1), boot(context), blocked)
            val session = Session(mode, generation, saved.getBoolean(NOTIFICATION_OPTIONAL, false))
            if (mode == WakeMode.OFF || !sessionAuthorized(context, session)) {
                forget(context)
                return null
            }
            requested.value = mode
            return session
        }

        internal fun resumeVisible(context: Context) {
            val session = restore(context)
            if (session == null) {
                if (running != null) select(context, WakeMode.OFF)
            } else if (running?.job?.isActive != true || mutableMode.value != session.mode) {
                start(context)
            }
        }

        private var running: EtaWakeService? = null
        private fun start(context: Context) {
            try {
                checkNotNull(context.startForegroundService(Intent(context, EtaWakeService::class.java).setAction(ACTION_START)))
            } catch (_: RuntimeException) {
                // Android may deny microphone FGS startup. Leave no session to recover on resume.
                forget(context)
                running?.job?.cancel()
                runCatching { context.stopService(Intent(context, EtaWakeService::class.java)) }
                Toast.makeText(context, R.string.wake_failed, Toast.LENGTH_LONG).show()
            }
        }

        internal fun select(context: Context, mode: WakeMode) {
            if (mode == WakeMode.OFF) {
                forget(context)
                running?.job?.cancel()
                EtaAssistantOverlayService.cancelActiveWakeReply()
                context.stopService(Intent(context, EtaWakeService::class.java))
                return
            }
            if (!authorized(context, mode)) {
                Toast.makeText(context, R.string.wake_setup, Toast.LENGTH_LONG).show()
                return
            }
            val count = boot(context)
            check(count >= 0)
            check(prefs(context).edit().putInt("boot", count).putString("mode", mode.name)
                .putLong("since", System.currentTimeMillis()).putBoolean(NOTIFICATION_OPTIONAL, true)
                .putString(SESSION_GENERATION, UUID.randomUUID().toString()).commit())
            explicitlyStopped = false
            running?.job?.cancel()
            if (requested.value != mode) mutableMode.value = WakeMode.OFF
            requested.value = mode
            start(context)
        }
    }
}

internal fun recoverWakeMode(name: String?, savedBoot: Int, currentBoot: Int, blocked: Boolean): WakeMode {
    if (blocked || currentBoot < 0 || savedBoot != currentBoot) return WakeMode.OFF
    return WakeMode.entries.firstOrNull { it.name == name } ?: WakeMode.OFF
}
