package io.github.mangi.eta.agent.runtime

/** Pure JVM policy. Each platform acquire has a timeout; active tasks renew at half that timeout.
 * Finish and renewal are serialized. Epoch checks make already-dispatched stale timers harmless,
 * including finish -> new task reentry. A failed acquire is retried, never an untimed acquire.
 */
internal class RenewingTaskWakeLock(
    private val acquire: (Long) -> Unit,
    private val release: () -> Unit,
    private val schedule: (Long, () -> Unit) -> (() -> Unit),
    private val onFailure: (Exception) -> Unit = {},
    private val timeoutMs: Long = 120_000L,
) {
    private var active = false
    private var epoch = 0L
    private var cancelTimer: (() -> Unit)? = null

    init { require(timeoutMs >= 2) }

    @Synchronized fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        epoch++
        cancelTimer?.invoke()
        cancelTimer = null
        if (value) renew(epoch) else safely(release)
    }

    @Synchronized private fun renew(expected: Long) {
        if (!active || expected != epoch) return
        safely { acquire(timeoutMs) }
        if (!active || expected != epoch) return
        cancelTimer = schedule(timeoutMs / 2) { renew(expected) }
    }

    private fun safely(block: () -> Unit) {
        try { block() } catch (failure: Exception) { onFailure(failure) }
    }
}
