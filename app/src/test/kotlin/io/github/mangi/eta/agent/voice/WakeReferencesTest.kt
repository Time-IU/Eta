package io.github.mangi.eta.agent.voice

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test

class WakeReferencesTest {
    private var now = 0L
    private val cache = WakeReferenceCache { now }
    private fun ref() = WakeReference(floatArrayOf(1f, -1f), 400.0)

    @Test fun wrongTokenCannotConsumeAndWrongRevisionBurnsReference() {
        val value = ref()
        val token = cache.offer(value, 7)
        assertNull(cache.take(null, 7))
        assertNull(cache.take("wrong", 7))
        assertEquals(400.0, value.rms, 0.0)
        assertNull(cache.take(token, 8))
        assertNull(cache.take(token, 7))
        assertTrue(value.embedding.all { it == 0f })
        assertEquals(0.0, value.rms, 0.0)
    }

    @Test fun replacementAndExpiryWipeOnlyOwnedReference() {
        val first = ref()
        val old = cache.offer(first, 1)
        val next = ref()
        val token = cache.offer(next, 1)
        assertNotEquals(old, token)
        assertEquals(0.0, first.rms, 0.0)
        cache.discard(old)
        assertEquals(400.0, next.rms, 0.0)
        now = WAKE_REFERENCE_TTL_MS
        assertNull(cache.take(token, 1))
        assertTrue(next.embedding.all { it == 0f })
    }

    @Test fun concurrentTakeTransfersOwnershipOnce() {
        val value = ref()
        val token = cache.offer(value, 2)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val start = CountDownLatch(1)
            val attempts = List(8) { pool.submit<WakeReference?> { start.await(); cache.take(token, 2) } }
            start.countDown()
            assertSame(value, attempts.mapNotNull { it.get() }.single())
            cache.discard(token)
            assertEquals(400.0, value.rms, 0.0)
            value.clear()
            assertTrue(value.embedding.all { it == 0f })
        } finally { pool.shutdownNow() }
    }

    @Test fun rawRmsUsesOnlyRetainedFramesBeforeGain() {
        val pcm = ByteArray(4 * 640)
        listOf(0, 300, 400, 32767).forEachIndexed { frame, sample ->
            repeat(320) {
                val offset = frame * 640 + it * 2
                pcm[offset] = sample.toByte()
                pcm[offset + 1] = (sample shr 8).toByte()
            }
        }
        val audio = prepareSpeakerAudio(pcm)
        assertEquals(40, audio.voicedMs)
        assertEquals(kotlin.math.sqrt(125000.0), audio.rawRms, 1e-8)
        assertEquals(0.0, prepareSpeakerAudio(ByteArray(640)).rawRms, 0.0)
    }
}
