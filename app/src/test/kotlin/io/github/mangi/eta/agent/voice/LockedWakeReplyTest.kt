package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockedWakeReplyTest {
    @Test fun `one reply then drain before capture even with repeated starts`() = runBlocking {
        val reply = LockedWakeReply()
        val events = mutableListOf<String>()
        repeat(2) {
            if (reply.prepare({ true }, { true }, { guard ->
                    assertTrue(reply.started && guard())
                    events.add("reply")
                }, { events.add("drain") })) events.add("listen")
        }
        assertEquals(listOf("reply", "drain", "listen"), events)
    }

    @Test fun `disabled skips playback and denied entry cannot listen`() = runBlocking {
        for (allowed in listOf(true, false)) {
            assertEquals(allowed, LockedWakeReply().prepare({ !allowed }, { allowed }, {
                throw AssertionError("unexpected playback")
            }, {}))
        }
    }

    @Test fun `focus interruption playback failure and timeout still drain`() = runBlocking {
        val failures = listOf<suspend () -> Unit>(
            { throw CancellationException("focus lost") },
            { error("offline voice unavailable") },
            { awaitCancellation() },
        )
        for (fail in failures) {
            var drained = false
            assertTrue(LockedWakeReply(50).prepare({ true }, { true }, { fail() }, { drained = true }))
            assertTrue(drained)
        }
    }

    @Test fun `revocation stays denied even after recovery`() = runBlocking {
        val reply = LockedWakeReply()
        var allowed = true
        assertFalse(reply.prepare({ true }, { allowed }, { guard ->
            allowed = false
            assertTrue(reply.revoked())
            allowed = true
            assertFalse(guard())
        }, {}))
    }

    @Test fun `switch and authorization rechecked after playback and drain`() = runBlocking {
        var enabled = true
        assertFalse(LockedWakeReply().prepare({ enabled }, { true }, { enabled = false }, {}))
        var allowed = true
        assertFalse(LockedWakeReply().prepare({ true }, { allowed }, {}, { allowed = false }))
    }

    @Test fun `entry cancellation during playback or drain never falls through`() = runBlocking {
        for (playing in listOf(true, false)) {
            var returned = false
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                LockedWakeReply().prepare({ true }, { true }, {
                    if (playing) awaitCancellation()
                }, { if (!playing) awaitCancellation() })
                returned = true
            }
            job.cancelAndJoin()
            assertFalse(returned)
        }
    }
}
