package io.github.mangi.eta.agent.voice

/** Main-thread transitions; provider callbacks may read the elapsed-realtime deadline. */
internal class LockedWakeWindow {
    enum class Stage(val active: Boolean) {
        STARTUP(false), REPLY(true), CAPTURE(true), NOTICE(true), WAITING(true), PLAYBACK(true), RESULT(false), IDLE(false)
    }

    companion object { const val NOTICE_MS = 5_000L }

    var stage = Stage.IDLE
        private set
    @Volatile private var deadline = 0L

    fun enter(next: Stage, now: Long) {
        if (stage == next) return
        stage = next
        when (next) {
            Stage.STARTUP -> deadline = now + 20_000L
            Stage.WAITING, Stage.RESULT -> deadline = now + 30_000L
            Stage.NOTICE -> deadline = now + NOTICE_MS
            Stage.PLAYBACK -> deadline = now + 90_000L
            // Reply and ASR share the original startup budget. Releasing never extends it.
            Stage.REPLY, Stage.CAPTURE, Stage.IDLE -> Unit
        }
    }

    fun expired(now: Long) = now >= deadline

    fun keepScreenOn(now: Long, foreground: Boolean, authorized: Boolean) =
        stage.active && foreground && authorized && !expired(now)
}
