package io.github.mangi.eta.agent.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

// Deliberately accept one bounded, uncompressed WAV layout. No decoder, metadata chunks,
// extra tracks, or provider-reported duration; the PCM frame count is the duration.
internal object WakeReplyWav {
    const val HEADER_BYTES = 44
    const val MAX_DURATION_SECONDS = 2
    const val MAX_FILE_BYTES = HEADER_BYTES + 48_000 * 2 * MAX_DURATION_SECONDS

    data class Format(val sampleRate: Int, val pcmBytes: Int) {
        val frames: Int get() = pcmBytes / 2
    }

    fun parse(header: ByteArray, fileBytes: Long): Format? {
        if (header.size != HEADER_BYTES || fileBytes !in (HEADER_BYTES + 2L)..MAX_FILE_BYTES.toLong()) return null
        val data = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(value: String) = value.all { data.get().toInt() == it.code }
        if (!tag("RIFF") || data.int.toLong() != fileBytes - 8 || !tag("WAVE") ||
            !tag("fmt ") || data.int != 16 || data.short.toInt() != 1 || data.short.toInt() != 1
        ) return null
        val rate = data.int
        if (rate !in 8_000..48_000 || data.int != rate * 2 || data.short.toInt() != 2 ||
            data.short.toInt() != 16 || !tag("data")
        ) return null
        val bytes = data.int
        if (bytes !in 2..rate * 2 * MAX_DURATION_SECONDS || bytes % 2 != 0 ||
            bytes.toLong() != fileBytes - HEADER_BYTES
        ) return null
        return Format(rate, bytes)
    }
}
