package io.github.mangi.eta.agent.runtime

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.provider.CalendarContract
import android.view.Display
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.display.UnifiedCanvasFacade
import io.github.mangi.eta.agent.display.UnifiedCanvasTransportPolicy
import io.github.mangi.eta.agent.display.VirtualDisplayInfo
import io.github.mangi.eta.agent.display.VirtualScreenSession
import io.github.mangi.eta.agent.display.dashboard.AgentInjectionGate
import io.github.mangi.eta.agent.voice.LockedSystemTodo
import io.github.mangi.eta.data.datastore.SettingsDataStore
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object TodoCanvas {
    /** True means the callback ran, not that Calendar saved anything. Check valid before each input. */
    suspend fun withEditor(
        context: Context,
        intent: Intent,
        block: suspend (displayId: Int, previous: Set<Int>, valid: () -> Boolean) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        if (Application.getProcessName() != context.applicationInfo.processName) return@withContext false
        val owner = "todo-${UUID.randomUUID()}"
        val control = GuiControlCoordinator.shared.openRun(owner, AgentRunController())
        var entered = false
        var attemptedCreate = false
        try {
            val owns = control.tryAcquireIdle() ?: return@withContext false
            val scope = currentCoroutineContext()
            val lock = context.getSystemService(KeyguardManager::class.java) ?: return@withContext false
            fun available() = scope.isActive && owns() && AgentInjectionGate.isOpen() &&
                !UnifiedCanvasFacade.userControlling && !lock.isDeviceLocked && !lock.isKeyguardLocked
            if (!available() || VirtualScreenSession.blocksTodoForeground()) return@withContext false
            val editor = Intent(intent)
            if (!trusted(context, editor)) return@withContext false
            val settings = SettingsDataStore.settings()
            var target: VirtualDisplayInfo? = null
            if (!VirtualScreenSession.hasActiveSession() && settings.virtualScreenEnabled && settings.unifiedCanvasBackgroundEnabled &&
                Build.VERSION.SDK_INT >= 34 && UnifiedCanvasTransportPolicy.available(
                    RootAccess.isGranted, EtaApp.serviceInstance != null,
                )) {
                attemptedCreate = true
                val result = VirtualScreenSession.execute(context, owner, JSONObject().put("action", "create"),
                    isCancelled = { !available() }, runId = owner)
                val response = JSONObject(result.content)
                if (response.optBoolean("ok")) {
                    val info = VirtualScreenSession.displayFor(owner) ?: return@withContext false
                    if (info.displayId <= 0 || info.manualInputGeneration != 0L) return@withContext false
                    editor.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    if (context.getSystemService(ActivityManager::class.java)
                            ?.isActivityStartAllowedOnDisplay(context, info.displayId, editor) == true) {
                        target = info
                    } else {
                        if (!available() || !VirtualScreenSession.isCurrentRun(info, owner)) return@withContext false
                        VirtualScreenSession.closeOwner(owner)
                        editor.flags = 0
                    }
                } else if (response.optString("code") !in setOf("INSUFFICIENT_MEMORY", "ROOT_DISPLAY_UNAVAILABLE",
                        "CANVAS_BACKEND_UNAVAILABLE", "DEVICE_UNSUPPORTED", "VIRTUAL_SCREEN_DISABLED")) {
                    return@withContext false
                }
            }
            val screen = target
            val id = screen?.displayId ?: Display.DEFAULT_DISPLAY
            fun valid() = available() && if (screen == null) !VirtualScreenSession.blocksTodoForeground()
                else VirtualScreenSession.isCurrentRun(screen, owner)
            val service = AgentAccessibilityService.current() ?: return@withContext false
            val previous = service.windowsOnAllDisplays.get(id).orEmpty().map { it.id }.toSet()
            if (screen == null && previous.isEmpty()) return@withContext false
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle()
            // No alternate route after submission, including ambiguous launch failures.
            if (screen != null) {
                VirtualScreenSession.withAgentInput(owner, owner, screen, { !valid() }) {
                    context.applicationContext.startActivity(editor, options)
                }
            } else {
                val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                    .filterIsInstance<Activity>().firstOrNull() ?: return@withContext false
                val launched = withContext(Dispatchers.Main.immediate) {
                    if (activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus() || !valid()) false
                    else {
                        activity.startActivity(editor, options)
                        true
                    }
                }
                if (!launched) return@withContext false
            }
            if (!valid()) return@withContext false
            entered = true
            block(id, previous) { valid() && service === AgentAccessibilityService.current() }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            entered
        } finally {
            try {
                if (attemptedCreate) VirtualScreenSession.closeOwner(owner)
            } finally {
                control.close()
            }
        }
    }

    private fun trusted(context: Context, editor: Intent): Boolean {
        val component = editor.component ?: return false
        if (component.packageName != "com.coloros.calendar" || editor.action != Intent.ACTION_INSERT ||
            editor.type != "vnd.android.cursor.dir/task" || editor.selector != null || editor.clipData != null ||
            editor.flags != 0) return false
        val title = editor.getStringExtra(CalendarContract.Events.TITLE) ?: return false
        val expected = LockedSystemTodo.request(context, title, null) ?: return false
        return editor.filterEquals(expected)
    }
}
