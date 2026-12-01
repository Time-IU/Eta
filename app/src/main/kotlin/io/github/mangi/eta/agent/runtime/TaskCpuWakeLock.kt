package io.github.mangi.eta.agent.runtime

import android.content.Context
import android.os.PowerManager
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** CPU only: never wakes the display, unlocks the device, or changes system settings.
 * Agent runs (including bound/root fallback) and opted-in finite execution leases are ORed.
 * Idle PTYs, virtual-screen sessions and ordinary daemons do not opt in.
 */
internal object TaskCpuWakeLock {
    private val timer = ScheduledThreadPoolExecutor(1) { work ->
        Thread(work, "eta-task-cpu-lease").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var wakeLock: PowerManager.WakeLock? = null
    private var leaseActive = false
    private var runActive = false
    private val preparations = HashSet<String>()

    @Synchronized fun setPreparationActive(context: Context, id: String, active: Boolean) {
        initialize(context)
        if (active) preparations.add(id) else preparations.remove(id)
        policy.setActive(leaseActive || runActive || preparations.isNotEmpty())
    }
    private val policy = RenewingTaskWakeLock(
        acquire = { timeout -> wakeLock?.acquire(timeout) },
        release = { wakeLock?.let { if (it.isHeld) it.release() } },
        schedule = { delay, action ->
            val future = timer.schedule({ action() }, delay, TimeUnit.MILLISECONDS)
            val cancel: () -> Unit = { future.cancel(false) }
            cancel
        },
        onFailure = { failure ->
            AndroidAgentLogger.warn("Task CPU lease failed: type=${failure.safeLogType()}")
        },
    )

    @Synchronized fun initialize(context: Context) {
        if (wakeLock == null) {
            try {
                wakeLock = context.applicationContext.getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Eta:TaskCpu")
                    ?.apply { setReferenceCounted(false) }
            } catch (failure: RuntimeException) {
                AndroidAgentLogger.warn("Task CPU lock unavailable: type=${failure.safeLogType()}")
            }
        }
    }

    @Synchronized fun updateLeases(active: Boolean) {
        leaseActive = active
        policy.setActive(leaseActive || runActive || preparations.isNotEmpty())
    }

    @Synchronized fun updateRuns(context: Context, count: Int) {
        initialize(context)
        runActive = count > 0
        policy.setActive(leaseActive || runActive || preparations.isNotEmpty())
    }
}
