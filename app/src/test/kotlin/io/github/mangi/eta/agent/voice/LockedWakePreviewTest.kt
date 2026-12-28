package io.github.mangi.eta.agent.voice

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LockedWakePreviewTest {
    @Test fun waitsForDrawThenCountsTwoSeconds() = runBlocking {
        val preview = LockedWakePreview()
        var elapsed = 0L
        val ticks = mutableListOf<Int>()
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            preview.awaitSubmission({ true }, { ticks.add(it) }) {
                preview.drawn()
                elapsed += it
            }
        }
        assertTrue(ticks.isEmpty())
        assertFalse(result.isCompleted)
        preview.drawn()
        assertTrue(result.await())
        assertEquals(listOf(2, 1), ticks)
        assertEquals(2_000L, elapsed)
    }

    @Test fun revocationAtLastTickBlocksSubmission() = runBlocking {
        val preview = LockedWakePreview()
        preview.drawn()
        var seconds = 0
        assertFalse(preview.awaitSubmission({ seconds < 2 }, {}) { seconds++ })
        assertEquals(2, seconds)
    }

    @Test fun cancellationDuringCountdownStopsSubmission() = runBlocking {
        val preview = LockedWakePreview()
        preview.drawn()
        var submitted = false
        val job = async(start = CoroutineStart.UNDISPATCHED) {
            submitted = preview.awaitSubmission({ true }, {})
        }
        job.cancelAndJoin()
        assertFalse(submitted)
    }
}
