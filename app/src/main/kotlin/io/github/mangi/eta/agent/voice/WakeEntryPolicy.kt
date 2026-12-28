package io.github.mangi.eta.agent.voice

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay

internal enum class WakeMode { OFF, SCREEN_ON, ALWAYS }

// Only the keyword path sets this marker. In particular, an ordinary system assist has no marker.
internal const val EXTRA_WAKE_MODE = "io.github.mangi.eta.extra.WAKE_WORD_MODE"
internal fun wakeEntryMode(value: String?, marked: Boolean = value != null): WakeMode? =
    if (!marked) null else WakeMode.entries.firstOrNull { it.name == value } ?: WakeMode.OFF

internal fun permitsWakeCapture(mode: WakeMode, asrEnabled: Boolean, microphone: Boolean, assistant: Boolean) =
    mode != WakeMode.OFF && asrEnabled && microphone && (mode != WakeMode.ALWAYS || assistant)

internal fun permitsWakePresentation(mode: WakeMode?, interactive: Boolean, keyguardLocked: Boolean, deviceLocked: Boolean) =
    mode == null || (mode != WakeMode.OFF && interactive && !keyguardLocked && !deviceLocked)

internal fun Context.wakePlatformAuthorized(mode: WakeMode): Boolean = permitsWakeCapture(
    mode, asrEnabled = true,
    microphone = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
    assistant = mode != WakeMode.ALWAYS || SystemAssistantRoleGateway.isRoleHeld(this),
)

internal fun Context.mayPresentWakeEntry(mode: WakeMode?): Boolean {
    if (mode == null) return true
    val power = getSystemService(PowerManager::class.java)
    val keyguard = getSystemService(KeyguardManager::class.java)
    return permitsWakePresentation(mode, power?.isInteractive == true,
        keyguard?.isKeyguardLocked != false, keyguard?.isDeviceLocked != false) && wakePlatformAuthorized(mode)
}

// A denied automatic request must not resume if the state changes back before cleanup.
internal class WakeCaptureGuard(private val allowed: () -> Boolean) : () -> Boolean {
    private val denied = AtomicBoolean(false)
    override fun invoke(): Boolean {
        if (!denied.get() && !allowed()) denied.set(true)
        return !denied.get()
    }
}

// Poll only while opted-in detection / wake-origin automatic input is active. Android scheduling,
// binder latency and an in-flight native operation are outside this polling interval.
internal const val WAKE_REVOCATION_POLL_MS = 180L
internal suspend fun awaitWakeCaptureRevocation(allowed: () -> Boolean) {
    while (allowed()) delay(WAKE_REVOCATION_POLL_MS)
}
