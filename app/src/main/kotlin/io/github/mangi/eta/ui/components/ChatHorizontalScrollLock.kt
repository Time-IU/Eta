package io.github.mangi.eta.ui.components

/** Gesture reservations are UI-thread confined; no recomposition is needed on touch. */
internal class ChatHorizontalScrollLock {
    private val tokens = mutableSetOf<Any>()
    val active: Boolean get() = tokens.isNotEmpty()
    fun acquire(token: Any) { tokens.add(token) }
    fun release(token: Any) { tokens.remove(token) }
}
