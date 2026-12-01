package io.github.mangi.eta.agent.runtime

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Bounded desired-state mailbox, not an executor task per event. One serial drain; no user/Binder
 * call runs under the mailbox lock. Accepted keys retain their slot until cancellation completes,
 * so a full mailbox never evicts the cancellation of a notification it has admitted.
 * One-shot (non-ongoing) notifications release their slot after delivery, not after user dismissal.
 * New keys are rejected at capacity (including unknown cancellations), never run on the caller.
 * A cancel clears older updates; a later intentional publish preserves cancel-before-publish.
 */
internal class CoalescingWorkQueue<K>(
    private val capacity: Int = 1024,
    private val executor: Executor = Executors.newSingleThreadExecutor { work ->
        Thread(work, "eta-notification-worker").apply { isDaemon = true }
    },
    private val onFailure: (Exception) -> Unit = {},
) {
    private class Slot {
        var update: (() -> Unit)? = null
        var cancel: (() -> Unit)? = null
        var retainUntilCancelled = true
    }
    private data class Work<K>(val key: K, val cancelling: Boolean, val retain: Boolean, val action: () -> Unit)
    private val lock = Any()
    private val slots = LinkedHashMap<K, Slot>()
    private val ready = LinkedHashSet<K>()
    private var draining = false

    init { require(capacity > 0) }

    fun publish(key: K, retainUntilCancelled: Boolean = true, action: () -> Unit): Boolean =
        submit(key, false, retainUntilCancelled, action)
    fun cancel(key: K, action: () -> Unit): Boolean = submit(key, true, true, action)
    internal fun retainedKeyCount(): Int = synchronized(lock) { slots.size }

    private fun submit(key: K, cancel: Boolean, retain: Boolean, action: () -> Unit): Boolean {
        val start = synchronized(lock) {
            val slot = slots[key] ?: run {
                if (slots.size >= capacity) return false
                Slot().also { slots[key] = it }
            }
            if (cancel) {
                slot.update = null
                slot.cancel = action
            } else {
                slot.update = action
                slot.retainUntilCancelled = retain
            }
            ready.add(key)
            if (draining) false else { draining = true; true }
        }
        // This executor is owned for the lifetime of the queue and must not be shut down externally.
        if (start) executor.execute(::drain)
        return true
    }

    private fun drain() {
        while (true) {
            val work = synchronized(lock) {
                val key = ready.firstOrNull() ?: run { draining = false; return }
                ready.remove(key)
                val slot = slots.getValue(key)
                val cancelling = slot.cancel != null
                val action = if (cancelling) slot.cancel.also { slot.cancel = null }
                    else slot.update.also { slot.update = null }
                if (slot.cancel != null || slot.update != null) ready.add(key)
                Work(key, cancelling, slot.retainUntilCancelled, requireNotNull(action))
            }
            try { work.action() } catch (failure: Exception) { runCatching { onFailure(failure) } }
            if (work.cancelling || !work.retain) synchronized(lock) {
                val slot = slots[work.key]
                if (slot != null && slot.update == null && slot.cancel == null) slots.remove(work.key)
            }
        }
    }
}
