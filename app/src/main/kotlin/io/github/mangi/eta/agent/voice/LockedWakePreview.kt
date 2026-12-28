package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/** Single accepted direct turn. Repeated draws never restart the grace period. */
internal class LockedWakePreview {
    companion object { const val SECONDS = 2 }

    private val visible = CompletableDeferred<Unit>()

    fun drawn() {
        visible.complete(Unit)
    }

    suspend fun awaitSubmission(
        allowed: () -> Boolean,
        tick: (Int) -> Unit,
        wait: suspend (Long) -> Unit = { delay(it) },
    ): Boolean {
        visible.await()
        for (remaining in SECONDS downTo 1) {
            if (!allowed()) return false
            tick(remaining)
            wait(1_000L)
        }
        return allowed()
    }
}
