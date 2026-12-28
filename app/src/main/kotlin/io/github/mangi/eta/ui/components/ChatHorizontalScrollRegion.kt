package io.github.mangi.eta.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

internal val LocalChatHorizontalScrollLock = compositionLocalOf<ChatHorizontalScrollLock?> { null }

/**
 * Reserve only this viewport, from down until every pointer is up/cancelled.
 * The drawer checks in Final, after this observer acquires in Initial. Keeping the
 * reservation for the entire sequence also protects edges, reversals and drags
 * outside the viewport. This observer never consumes events: selection, clicks
 * and vertical scrolling still belong to the original child handlers.
 */
internal fun Modifier.chatHorizontalScrollRegion(): Modifier = composed {
    val lock = LocalChatHorizontalScrollLock.current ?: return@composed this
    val token = remember(lock) { Any() }
    DisposableEffect(lock, token) {
        onDispose { lock.release(token) }
    }
    this.pointerInput(lock, token) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            lock.acquire(token)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    if (event.changes.none { it.pressed }) break
                }
            } finally {
                lock.release(token)
            }
        }
    }
}

/** Always reserve the visible viewport, not the wider scrolling child. */
internal fun Modifier.chatHorizontalScroll(state: ScrollState): Modifier =
    chatHorizontalScrollRegion().horizontalScroll(state)
