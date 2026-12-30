package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** One reader of the actual capture stream; every byte is forwarded, including the endpoint frame.
 * Created per session and started only by the recognizer's ready callback. Closing the output waits
 * for capture release and for all queued frames, so file/local decoding cannot race the microphone.
 */
internal class EndpointSpeechAudioCapture(
    private val source: SpeechAudioCapture,
    silenceMs: Int,
    lockedCapture: Boolean = false,
    private val diagnostic: (String) -> Unit = {},
    private val onFirstFrame: (() -> Unit)? = null,
    wakeRms: Double? = null,
    private val onEndpoint: () -> Unit,
) : SpeechAudioCapture {
    private val detector = SpeechEndpointDetector(silenceMs, lockedCapture, wakeRms)
    override val frames = Channel<ByteArray>(10)

    override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
        try {
            coroutineScope {
                val forwarding = launch {
                    var bytes = 0L
                    var nextReport = 32000L
                    for (frame in source.frames) {
                        // Stop before a potentially suspended downstream send. Still drain
                        // the endpoint frame and any in-flight reads before publishing EOF.
                        if (bytes == 0L && frame.isNotEmpty()) onFirstFrame?.invoke()
                        bytes += frame.size
                        val hit = detector.accept(frame)
                        if (hit) onEndpoint()
                        if (hit || bytes >= nextReport) {
                            diagnostic("pcmMs=${bytes / 32} ${detector.diagnostic()}")
                            nextReport = bytes + 160000L
                        }
                        frames.send(frame)
                    }
                }
                source.record(onReady, onLevel)
                forwarding.join()
                diagnostic("code=pcm_drained ${detector.diagnostic()}")
            }
        } finally {
            frames.close()
        }
    }

    override fun finish() = source.finish()
    override fun finishIfRecording(): Boolean = source.finishIfRecording()
    override fun cancel() { source.cancel(); frames.cancel() }
}
