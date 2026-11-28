package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType

/** Callers snapshot mutable UI state first; channel/notify/cancel Binder calls belong in work. */
internal object NotificationWork {
    // Keys are the actual NotificationManager (tag, id), shared by all publishers of the same card.
    data class Key(val id: Int, val tag: String? = null)
    private val queue = CoalescingWorkQueue<Key>(onFailure = { failure ->
        AndroidAgentLogger.warn("Notification worker failed: type=${failure.safeLogType()}")
    })

    fun publish(id: Int, tag: String? = null, retainUntilCancelled: Boolean = true, work: () -> Unit) {
        if (!queue.publish(Key(id, tag), retainUntilCancelled, work)) rejected()
    }

    fun cancel(id: Int, tag: String? = null, work: () -> Unit) {
        if (!queue.cancel(Key(id, tag), work)) rejected()
    }

    private fun rejected() {
        AndroidAgentLogger.warnThrottled("notification_mailbox_full") {
            "Notification mailbox full; new key rejected (existing cancellation slots preserved)"
        }
    }
}
