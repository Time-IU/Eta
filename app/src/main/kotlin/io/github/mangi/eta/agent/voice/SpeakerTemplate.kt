package io.github.mangi.eta.agent.voice

import java.nio.ByteBuffer
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.sqrt

private const val MAGIC = 0x45544132 // ETA2
private const val MAX_DIM = 2048
internal const val MAX_TEMPLATE_BYTES = 65536

internal class SpeakerTemplate(val centroid: FloatArray, val segments: List<FloatArray>) {
    fun score(vector: FloatArray): Double {
        val center = speakerCosine(centroid, vector)
        if (segments.isEmpty()) return center
        val median = segments.map { speakerCosine(it, vector) }.sorted()[1]
        return 0.6 * center + 0.4 * median
    }
}

internal fun speakerSegmentConsistent(previous: List<FloatArray>, candidate: FloatArray): Boolean =
    previous.size < SPEAKER_SEGMENT_COUNT && candidate.size in 1..MAX_DIM &&
        speakerCosine(candidate, candidate) > 0.99 && previous.all { speakerCosine(it, candidate) >= 0.45 }

private fun validateSegments(segments: List<FloatArray>) {
    require(segments.size == SPEAKER_SEGMENT_COUNT)
    segments.forEachIndexed { i, vector ->
        require(speakerSegmentConsistent(segments.take(i), vector))
    }
}

private fun checksum(bytes: ByteArray) = CRC32().apply { update(bytes, 0, bytes.size - 4) }.value.toInt()

internal fun encodeSpeakerTemplate(segments: List<FloatArray>): ByteArray {
    val snapshot = segments.map { it.copyOf() }
    validateSegments(snapshot)
    val center = mergeSpeakerSegments(snapshot)
    val out = ByteBuffer.allocate(12 + 16 * center.size)
    out.putInt(MAGIC).putInt(center.size)
    for (vector in snapshot + listOf(center)) for (value in vector) out.putFloat(value)
    out.putInt(checksum(out.array()))
    return out.array()
}

private val decimal = Regex("[+-]?[0-9]+([.][0-9]+)?([Ee][+-]?[0-9]+)?")

internal fun decodeSpeakerTemplate(bytes: ByteArray, dimension: Int): SpeakerTemplate {
    require(bytes.size in 1..MAX_TEMPLATE_BYTES && dimension in 1..MAX_DIM)
    val input = ByteBuffer.wrap(bytes)
    if (bytes.size < 4 || input.int != MAGIC) {
        val tokens = bytes.toString(Charsets.US_ASCII).split(',')
        require(tokens.size == dimension)
        val vector = FloatArray(dimension) {
            val token = tokens[it]
            require(token.length <= 32 && decimal.matches(token))
            token.toFloat()
        }
        // The legacy writer stored a normalized mean.
        require(abs(vector.sumOf { it.toDouble() * it } - 1.0) < 1e-4)
        return SpeakerTemplate(vector, emptyList())
    }
    require(bytes.size == 12 + 16 * dimension && input.int == dimension)
    require(input.getInt(bytes.size - 4) == checksum(bytes))
    val segments = List(SPEAKER_SEGMENT_COUNT) { FloatArray(dimension) { input.float } }
    validateSegments(segments)
    val center = FloatArray(dimension) { input.float }
    val expected = mergeSpeakerSegments(segments)
    require(center.indices.all { abs(center[it] - expected[it]) < 1e-6f })
    return SpeakerTemplate(center, segments)
}

internal fun speakerCosine(a: FloatArray, b: FloatArray): Double {
    if (a.size != b.size || a.isEmpty()) return -1.0
    var aa = 0.0; var bb = 0.0; var ab = 0.0
    for (i in a.indices) {
        val x = a[i].toDouble(); val y = b[i].toDouble()
        aa += x * x; bb += y * y; ab += x * y
    }
    return (ab / sqrt(aa * bb)).takeIf { it.isFinite() } ?: -1.0
}
