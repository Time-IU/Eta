package io.github.mangi.eta.agent.voice

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeakerEnrollmentTest {
    @Test fun deskUsesLockedCaptureAndOtherSlotsKeepRawWakeCapture() {
        val scenes = EnrollmentScene.entries
        assertEquals(SPEAKER_SEGMENT_COUNT, scenes.size)
        assertEquals(listOf(EnrollmentScene.CLOSE, EnrollmentScene.DESK, EnrollmentScene.OFF_AXIS), scenes)
        assertEquals(listOf(false, true, false), scenes.map { it.nearSpeech })
    }

    @get:Rule val files = TemporaryFolder()
    @Test fun onlyExplicitStopSubmitsEvenAfterTenSeconds() = runBlocking {
        val frames = Channel<ByteArray>(12)
        val stop = CompletableDeferred<Unit>()
        val progress = mutableListOf<Int>()
        val buffer = ByteArray(60 * 32_000)
        repeat(12) { frames.trySend(ByteArray(32_000) { 42 }).getOrThrow() }
        val recording = async(start = CoroutineStart.UNDISPATCHED) {
            collectSpeakerSegment(frames, stop, buffer, 32_000, 60_000L, progress::add)
        }
        assertEquals((1..12).toList(), progress)
        assertFalse(recording.isCompleted)
        stop.complete(Unit)
        assertEquals(12 * 32_000, recording.await())
        assertEquals(42.toByte(), buffer[12 * 32_000 - 1])
        assertEquals(0.toByte(), buffer[12 * 32_000])
    }

    @Test fun fullBufferAndWallClockTimeoutDoNotSubmit() = runBlocking {
        val frames = Channel<ByteArray>(1)
        frames.trySend(ByteArray(4)).getOrThrow()
        assertThrows(SpeakerSegmentLimitReached::class.java) {
            runBlocking { collectSpeakerSegment(frames, CompletableDeferred(), ByteArray(4), 2, 60_000L) {} }
        }
        assertThrows(SpeakerSegmentLimitReached::class.java) {
            runBlocking { collectSpeakerSegment(frames, CompletableDeferred(), ByteArray(4), 2, 25L) {} }
        }
        Unit
    }

    @Test fun cancellationAndUnexpectedEndDoNotSubmit() = runBlocking {
        val frames = Channel<ByteArray>()
        val stop = CompletableDeferred<Unit>()
        val recording = async(start = CoroutineStart.UNDISPATCHED) {
            collectSpeakerSegment(frames, stop, ByteArray(4), 2, 60_000L) {}
        }
        recording.cancelAndJoin()
        assertEquals(true, recording.isCancelled)
        assertFalse(stop.isCompleted)
        frames.close()
        assertThrows(kotlinx.coroutines.channels.ClosedReceiveChannelException::class.java) {
            runBlocking { collectSpeakerSegment(frames, stop, ByteArray(4), 2, 60_000L) {} }
        }
        Unit
    }

    @Test fun qualityGateChecksOnlyCapturedBytes() {
        val longerBuffer = pcm { 1_200 }
        assertEquals(SpeakerSegmentIssue.SILENT, speakerSegmentIssue(longerBuffer, 2 * 32_000))
        assertNull(speakerSegmentIssue(longerBuffer, 3 * 32_000))
    }

    @Test fun silenceAndInsufficientCoverageAreRejected() {
        assertEquals(SpeakerSegmentIssue.SILENT, speakerSegmentIssue(pcm { 0 }))
        assertEquals(SpeakerSegmentIssue.SILENT, speakerSegmentIssue(pcm { if (it < 32_000) 1_000 else 0 }))
    }

    @Test fun quietPassageAndNormalPausesAreDistinguished() {
        assertEquals(SpeakerSegmentIssue.TOO_QUIET, speakerSegmentIssue(pcm { if (it % 16_000 < 8_000) 200 else 0 }))
        assertNull(speakerSegmentIssue(pcm { if (it % 16_000 < 8_000) 1_200 else 0 }))
    }

    @Test fun clippingInOneWindowRejectsTheCurrentPassage() {
        assertEquals(SpeakerSegmentIssue.CLIPPED, speakerSegmentIssue(pcm { if (it < 16) -32768 else 1_200 }))
        assertEquals(SpeakerSegmentIssue.CLIPPED, speakerSegmentIssue(pcm { if (it < 16) 32767 else 0 }))
        assertNull(speakerSegmentIssue(pcm { if (it == 0) 32767 else 1_200 }))
    }

    @Test fun completeEnrollmentWeightsAllThreeNormalizedVectorsEqually() {
        assertArrayEquals(floatArrayOf(0.4472136f, 0.8944272f), mergeSpeakerSegments(listOf(
            floatArrayOf(10f, 0f), floatArrayOf(0f, 1f), floatArrayOf(0f, 2f),
        )), 1e-6f)
    }

    @Test fun incompleteOrInvalidEnrollmentCannotProduceATemplate() {
        val valid = floatArrayOf(1f, 1f)
        assertThrows(IllegalArgumentException::class.java) { mergeSpeakerSegments(listOf(valid, valid)) }
        for (bad in listOf(floatArrayOf(0f, 0f), floatArrayOf(Float.NaN, 1f), floatArrayOf(1f))) {
            assertThrows(IllegalArgumentException::class.java) { mergeSpeakerSegments(listOf(valid, valid, bad)) }
        }
    }

    @Test fun templateCommitPreservesExistingFileOnFailureAndCancellation() = runBlocking {
        val template = files.newFile("speaker-template").apply { writeText("old") }
        val valid = List(3) { floatArrayOf(3f, 4f) }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { replaceSpeakerTemplate(template, valid.take(2)) }
        }
        assertEquals("old", template.readText())
        val stagedWork = Channel<Runnable>(1)
        val controlledDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                check(stagedWork.trySend(block).isSuccess)
            }
        }
        val enrollment = launch { replaceSpeakerTemplate(template, valid, controlledDispatcher) }
        stagedWork.receive().run()
        enrollment.cancel()
        enrollment.join()
        assertEquals("old", template.readText())
        assertEquals(listOf(template.name), files.root.list()!!.toList())
        replaceSpeakerTemplate(template, valid)
        val decoded = decodeSpeakerTemplate(template.readBytes(), 2)
        assertEquals(3, decoded.segments.size)
        assertArrayEquals(floatArrayOf(0.6f, 0.8f), decoded.centroid, 1e-6f)
    }

    private fun pcm(sample: (Int) -> Int): ByteArray {
        val n = 16_000 * 10
        return ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(n) { putShort((if (it % 2 == 0) sample(it) else -sample(it)).toShort()) }
        }.array()
    }
}
