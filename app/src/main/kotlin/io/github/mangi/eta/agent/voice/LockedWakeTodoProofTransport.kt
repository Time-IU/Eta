package io.github.mangi.eta.agent.voice

import android.os.SystemClock

internal const val EXTRA_LOCKED_TODO_PROOF = "io.github.mangi.eta.extra.LOCKED_TODO_PROOF"
internal val lockedWriteWakeProofs = LockedWriteWakeProofs(SystemClock::elapsedRealtime)
