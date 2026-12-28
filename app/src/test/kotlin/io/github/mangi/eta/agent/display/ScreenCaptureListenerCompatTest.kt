package io.github.mangi.eta.agent.display

import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import java.util.function.ObjIntConsumer
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenCaptureListenerCompatTest {
    class Modern(val callback: ObjIntConsumer<Any?>)
    class Legacy(val callback: Consumer<Any?>)
    class Both(val callback: ObjIntConsumer<Any?>) {
        constructor(@Suppress("UNUSED_PARAMETER") callback: Consumer<Any?>) : this(rejectLegacy())
        private companion object {
            fun rejectLegacy(): ObjIntConsumer<Any?> = error("must not use Consumer when ObjIntConsumer exists")
        }
    }
    class BrokenModern {
        constructor(@Suppress("UNUSED_PARAMETER") callback: ObjIntConsumer<Any?>) { error("constructor failed") }
        constructor(@Suppress("UNUSED_PARAMETER") callback: Consumer<Any?>) { throw AssertionError("must not fall back") }
    }

    private class Buffer : AutoCloseable {
        var closes = 0
        override fun close() { closes++ }
    }

    private class Result(val buffer: Buffer? = Buffer(), val frame: String? = "fresh")

    private class CaptureHarness {
        var requests = 0
        var decodes = 0
        val discarded = mutableListOf<String>()

        fun capture(
            type: Class<*> = Modern::class.java,
            timeoutMs: Long = 1000L,
            decode: (Result) -> String? = { it.frame },
            request: (Any) -> Unit,
        ): String? = awaitScreenCapture(
            listenerClass = type,
            timeoutMs = timeoutMs,
            hardwareBuffer = { (it as Result).buffer },
            decode = { decodes++; decode(it as Result) },
            discard = { discarded.add(it) },
        ) { listener -> requests++; request(listener) }
    }

    @Test fun modernOnlyConstructorPublishesSuccessAndClosesBuffer() {
        val result = Result()
        val harness = CaptureHarness()
        assertEquals("fresh", harness.capture { (it as Modern).callback.accept(result, 0) })
        assertEquals(1, harness.requests)
        assertEquals(1, result.buffer!!.closes)
    }

    @Test fun legacyOnlyConstructorPublishesSuccessAndClosesBuffer() {
        val result = Result()
        val harness = CaptureHarness()
        assertEquals("fresh", harness.capture(Legacy::class.java) { (it as Legacy).callback.accept(result) })
        assertEquals(1, harness.requests)
        assertEquals(1, result.buffer!!.closes)
    }

    @Test fun modernConstructorWinsAndFailedStatusDoesNotRetryOrDecode() {
        val result = Result()
        val harness = CaptureHarness()
        assertNull(harness.capture(Both::class.java) { (it as Both).callback.accept(result, -1) })
        assertEquals(1, harness.requests)
        assertEquals(0, harness.decodes)
        assertEquals(1, result.buffer!!.closes)
    }

    @Test fun modernConstructorFailureDoesNotFallBackOrDispatch() {
        val harness = CaptureHarness()
        assertThrows(InvocationTargetException::class.java) {
            harness.capture(BrokenModern::class.java) { throw AssertionError("must not dispatch") }
        }
        assertEquals(0, harness.requests)
    }

    @Test fun nullResultAndMissingBufferDoNotPublish() {
        val harness = CaptureHarness()
        assertNull(harness.capture { (it as Modern).callback.accept(null, 0) })
        assertNull(harness.capture { (it as Modern).callback.accept(Result(buffer = null), 0) })
        assertEquals(0, harness.decodes)
    }

    @Test fun rejectedAndUnreadableResultsCloseTheirBuffers() {
        val rejected = Result(frame = null)
        val unreadable = Result()
        val harness = CaptureHarness()
        assertNull(harness.capture { (it as Modern).callback.accept(rejected, 0) })
        assertNull(harness.capture(decode = { error("decode failed") }) { (it as Modern).callback.accept(unreadable, 0) })
        assertEquals(1, rejected.buffer!!.closes)
        assertEquals(1, unreadable.buffer!!.closes)
    }

    @Test fun lateResultAfterTimeoutClosesWithoutDecoding() {
        val result = Result()
        val harness = CaptureHarness()
        lateinit var callback: ObjIntConsumer<Any?>
        assertNull(harness.capture(timeoutMs = 0) { callback = (it as Modern).callback })
        callback.accept(result, 0)
        assertEquals(1, harness.requests)
        assertEquals(0, harness.decodes)
        assertEquals(1, result.buffer!!.closes)
    }

    @Test fun decodeThatFinishesAfterTimeoutIsDiscarded() {
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val result = Result()
        val harness = CaptureHarness()
        var worker: Thread? = null
        try {
            assertNull(harness.capture(timeoutMs = 0, decode = {
                entered.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
                it.frame
            }) {
                worker = thread(isDaemon = true) { (it as Modern).callback.accept(result, 0) }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
            })
        } finally {
            resume.countDown()
            worker?.join(5000)
        }
        assertFalse(worker!!.isAlive)
        assertEquals(listOf("fresh"), harness.discarded)
        assertEquals(1, result.buffer!!.closes)
    }

    @Test fun duplicateCallbackClosesBufferWithoutReplacingFirstResult() {
        val first = Result()
        val second = Result(frame = "duplicate")
        val harness = CaptureHarness()
        assertEquals("fresh", harness.capture {
            val callback = (it as Modern).callback
            callback.accept(first, 0)
            callback.accept(second, 0)
        })
        assertEquals(1, harness.decodes)
        assertEquals(1, first.buffer!!.closes)
        assertEquals(1, second.buffer!!.closes)
    }

    @Test fun successAfterFailureCannotPublishAndBothBuffersClose() {
        val failure = Result()
        val duplicate = Result()
        val harness = CaptureHarness()
        assertNull(harness.capture {
            val callback = (it as Modern).callback
            callback.accept(failure, -1)
            callback.accept(duplicate, 0)
        })
        assertEquals(1, harness.requests)
        assertEquals(0, harness.decodes)
        assertEquals(1, failure.buffer!!.closes)
        assertEquals(1, duplicate.buffer!!.closes)
    }

    @Test fun dispatchFailureAfterSynchronousCallbackDiscardsResultAndDoesNotRetry() {
        val result = Result()
        val harness = CaptureHarness()
        assertThrows(IllegalStateException::class.java) {
            harness.capture(Both::class.java) {
                (it as Both).callback.accept(result, 0)
                error("dispatch failed")
            }
        }
        assertEquals(1, harness.requests)
        assertEquals(listOf("fresh"), harness.discarded)
        assertEquals(1, result.buffer!!.closes)
    }
}
