package io.github.mangi.eta.agent.display

import java.lang.ref.Reference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import java.util.function.ObjIntConsumer

/** One IWindowManager capture request, with ownership of every delivered buffer. */
internal fun <T : Any> awaitScreenCapture(
    listenerClass: Class<*>,
    timeoutMs: Long,
    hardwareBuffer: (Any) -> AutoCloseable?,
    decode: (Any) -> T?,
    discard: (T) -> Unit,
    request: (Any) -> Unit,
): T? {
    val latch = CountDownLatch(1)
    val lock = Any()
    var waiting = true
    var received = false
    var capture: T? = null

    fun complete(result: Any?, status: Int) {
        val first = synchronized(lock) { (!received).also { received = true } }
        var decoded: T? = null
        try {
            if (result != null) {
                // Even an error, duplicate or late callback can carry a buffer.
                hardwareBuffer(result)?.use {
                    if (first && status == 0 && synchronized(lock) { waiting }) decoded = decode(result)
                }
                synchronized(lock) {
                    if (first && waiting) {
                        capture = decoded
                        decoded = null
                    }
                }
            }
        } catch (_: Exception) {
            // Malformed or unreadable result is not evidence.
        } finally {
            try { decoded?.let(discard) } finally { if (first) latch.countDown() }
        }
    }

    // Android 15+ uses ObjIntConsumer; Android 14 uses Consumer. Only absence of the
    // new constructor permits fallback, not an invocation error or a capture failure.
    val newConstructor = try {
        listenerClass.getConstructor(ObjIntConsumer::class.java)
    } catch (_: NoSuchMethodException) { null }
    val constructor = newConstructor ?: listenerClass.getConstructor(Consumer::class.java)
    val callback: Any = if (newConstructor != null) ObjIntConsumer<Any?>(::complete)
        else Consumer<Any?> { complete(it, 0) }
    var completed = false
    val result: T?
    try {
        request(constructor.newInstance(callback))
        completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
    } finally {
        result = synchronized(lock) { waiting = false; capture.also { capture = null } }
        try { if (!completed) result?.let(discard) } finally { Reference.reachabilityFence(callback) }
    }
    return if (completed) result else null
}
