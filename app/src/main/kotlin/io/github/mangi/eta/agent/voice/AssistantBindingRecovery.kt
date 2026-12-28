package io.github.mangi.eta.agent.voice

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import io.github.mangi.eta.agent.accessibility.AccessibilityProtectionProtocol
import io.github.mangi.eta.core.ModuleConfig
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val PROBE_VOICE = "io.github.mangi.eta.action.PROBE_READY"
internal const val VOICE_READY = 101
internal const val REPAIR_VOICE = ".action.REPAIR_EMPTY_VOICE_BINDING"

internal class AssistantBindingRecovery(private val context: Context) {
    private val resolver = context.contentResolver
    private val component = ComponentName(context, EtaVoiceInteractionService::class.java)
    private var lastHint: Long? = null

    private fun read(): VoiceBinding = voiceBinding(
        SystemAssistantRoleGateway.isRoleHeld(context),
        Settings.Secure.getString(resolver, ModuleConfig.SECURE_ASSISTANT),
        Settings.Secure.getString(resolver, ModuleConfig.SECURE_VOICE_INTERACTION_SERVICE),
        component.flattenToString(), component.flattenToShortString(),
    )

    // :voice is a separate process. Only its live, onReady-registered receiver can acknowledge.
    private suspend fun probe(): Boolean? = withTimeoutOrNull(220L) {
        suspendCancellableCoroutine<Boolean> { continuation ->
            context.sendOrderedBroadcast(Intent(PROBE_VOICE).setPackage(context.packageName)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND), null,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        continuation.resume(resultCode == VOICE_READY)
                    }
                }, Handler(Looper.getMainLooper()), 0, null, null)
        }
    }

    suspend fun checkWake(): WakeBinding = withContext(Dispatchers.IO) {
        try {
            checkWakeBinding(::read, ::probe, ::ensureReady)
        } catch (e: CancellationException) { throw e }
        catch (_: RuntimeException) { WakeBinding.BLOCKED }
    }

    private fun requestRepair() {
        if (!budget.take(SystemClock.elapsedRealtime())) return
        // Fixed operation on the already installed system hook only; never request root or change roles.
        context.sendBroadcast(Intent(context.packageName + REPAIR_VOICE)
            .setPackage(AccessibilityProtectionProtocol.RECEIVER_PACKAGE)
            .putExtra("issued", SystemClock.elapsedRealtime()), null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
    }

    suspend fun ensureReady(): Boolean = withContext(Dispatchers.IO) {
        try {
            withTimeoutOrNull(3200L) {
                mutex.withLock {
                    val owner = currentCoroutineContext()
                    verifyVoiceBinding(::read, { owner.ensureActive(); requestRepair() }, { probe() == true }, { delay(160) })
                }
            } ?: false
        } catch (e: CancellationException) { throw e }
        catch (_: RuntimeException) { false }
    }

    fun guide() {
        val now = SystemClock.elapsedRealtime()
        if (lastHint?.let { now - it < 60_000L } == true) return
        lastHint = now
        Toast.makeText(context, "系统助理未就绪，请解锁后在系统设置 → 默认应用 → 数字助理中重新选择 Eta Flow。", Toast.LENGTH_LONG).show()
    }

    suspend fun monitor() = withContext(Dispatchers.IO) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { changes.trySend(Unit) }
        }
        try {
            for (key in listOf(ModuleConfig.SECURE_ASSISTANT, ModuleConfig.SECURE_VOICE_INTERACTION_SERVICE)) {
                runCatching { resolver.registerContentObserver(Settings.Secure.getUriFor(key), false, observer) }
            }
            changes.trySend(Unit)
            for (change in changes) {
                delay(350)
                if (!ensureReady() && SystemAssistantRoleGateway.isRoleHeld(context)) {
                    withContext(Dispatchers.Main) { guide() }
                }
            }
        } finally {
            changes.close()
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }

    private companion object {
        val mutex = Mutex()
        val budget = BindingBudget()
    }
}
