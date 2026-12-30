package io.github.mangi.eta.agent.voice

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val SPEAKER_SEGMENT_COUNT = 3

// Use the draft slot, not the number already accepted: a redo keeps its original capture mode.
internal enum class EnrollmentScene(val nearSpeech: Boolean) {
    CLOSE(false), DESK(true), OFF_AXIS(false),
}

internal class SpeakerSegmentLimitReached : Exception()

/** Only an explicit stop submits a segment. A full buffer or timeout discards it. */
internal suspend fun collectSpeakerSegment(
    frames: ReceiveChannel<ByteArray>,
    stop: CompletableDeferred<Unit>,
    pcm: ByteArray,
    bytesPerSecond: Int,
    limitMillis: Long,
    onProgress: (Int) -> Unit,
): Int = withTimeoutOrNull(limitMillis) {
    var captured = 0
    var shown = -1
    while (true) {
        currentCoroutineContext().ensureActive()
        val frame = select<ByteArray?> {
            stop.onAwait { null }
            frames.onReceive { it }
        } ?: break
        if (frame.size >= pcm.size - captured) throw SpeakerSegmentLimitReached()
        frame.copyInto(pcm, captured)
        captured += frame.size
        val seconds = captured / bytesPerSecond
        if (seconds != shown) {
            shown = seconds
            onProgress(seconds)
        }
    }
    captured
} ?: throw SpeakerSegmentLimitReached()

internal enum class SpeakerSegmentIssue { SILENT, TOO_QUIET, CLIPPED, NOISY, INCONSISTENT }

internal fun speakerSegmentIssue(pcm: ByteArray, length: Int = pcm.size): SpeakerSegmentIssue? {
    val audio = prepareSpeakerAudio(pcm, length)
    return try { audio.enrollmentIssue() } finally { audio.samples.fill(0f) }
}

/** Equal weight for each accepted paragraph regardless of embedding magnitude. */
internal fun mergeSpeakerSegments(segments: List<FloatArray>): FloatArray {
    require(segments.size == SPEAKER_SEGMENT_COUNT)
    val mean = FloatArray(segments.first().size)
    require(mean.isNotEmpty())
    for (segment in segments) {
        require(segment.size == mean.size)
        val norm = speakerNorm(segment)
        for (i in mean.indices) mean[i] += (segment[i] / norm).toFloat()
    }
    val norm = speakerNorm(mean)
    return FloatArray(mean.size) { (mean[it] / norm).toFloat() }
}

private fun speakerNorm(vector: FloatArray): Double = sqrt(vector.sumOf { it.toDouble() * it })
    .also { require(it.isFinite() && it > 0) }

/** Stage off-main, then commit in the caller's context (serialized with settings UI cancellation). */
internal suspend fun replaceSpeakerTemplate(
    target: File,
    segments: List<FloatArray>,
    stagingDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    val staged = Files.createTempFile(target.parentFile!!.toPath(), target.name, ".pending")
    try {
        withContext(stagingDispatcher) {
            val bytes = encodeSpeakerTemplate(segments)
            FileOutputStream(staged.toFile()).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
        }
        currentCoroutineContext().ensureActive()
        Files.move(staged, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { Files.deleteIfExists(staged) }
}
