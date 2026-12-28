package io.github.mangi.eta.agent.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeReplyWavTest {
    @Test fun acceptsExactDurationAndSizeLimits() {
        val bytes = 192_000
        assertEquals(WakeReplyWav.Format(48_000, bytes), WakeReplyWav.parse(header(48_000, bytes), 192_044))
        assertNull(WakeReplyWav.parse(header(48_000, bytes + 2), 192_046))
        assertNull(WakeReplyWav.parse(header(8_000, 32_002), 32_046))
    }

    @Test fun requiresWholeFramesAndAnExactContainer() {
        assertNull(WakeReplyWav.parse(header(16_000, 3), 47))
        assertNull(WakeReplyWav.parse(header(16_000, 2), 48))
        assertNull(WakeReplyWav.parse(header(16_000, 2).copyOf(43), 46))
        assertNull(WakeReplyWav.parse(header(16_000, 0), 44))
    }

    @Test fun rejectsCompressedStereoAndUnexpectedChunks() {
        val wav = header(16_000, 2)
        assertNull(WakeReplyWav.parse(wav.clone().apply { this[20] = 3 }, 46))
        assertNull(WakeReplyWav.parse(wav.clone().apply { this[22] = 2 }, 46))
        assertNull(WakeReplyWav.parse(wav.clone().apply { this[36] = 'L'.code.toByte() }, 46))
    }

    private fun header(rate: Int, payloadBytes: Int): ByteArray =
        ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + payloadBytes).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(payloadBytes)
        }.array()
}
