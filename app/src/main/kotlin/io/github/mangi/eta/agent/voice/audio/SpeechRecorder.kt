package io.github.mangi.eta.agent.voice.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withContext

internal interface SpeechAudioCapture {
    val frames: ReceiveChannel<ByteArray>
    suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit)
    fun finish()
    /** Only true when this source accepts a new stop while its own capture is live. */
    fun finishIfRecording(): Boolean = false
    fun cancel()
}

internal class SpeechRecorder(
    private val captureAllowed: (() -> Boolean)? = null,
    private val overlayPause: OverlayPause? = null,
    private val onPause: () -> Unit = {},
    private val nearSpeech: Boolean = false,
) : SpeechAudioCapture {
    override val frames = Channel<ByteArray>(10)
    private val finishing = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    private var stopEligible = false // Guarded by the finishing monitor.

    @SuppressLint("MissingPermission")
    override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) {
            throw SpeechFailure(
                SpeechErrorCode.AUDIO,
                AppStrings.get(R.string.voice_i18n_recorder_format_unsupported, "设备不支持语音录音格式"),
            )
        }
        val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, FRAME_BYTES * 2))
        var suppressor: android.media.audiofx.NoiseSuppressor? = null
        recorder = audio
        try {
            if (audio.state != AudioRecord.STATE_INITIALIZED) {
                throw SpeechFailure(
                    SpeechErrorCode.AUDIO,
                    AppStrings.get(R.string.voice_i18n_recorder_init_failed, "无法初始化麦克风"),
                )
            }
            if (finishing.get()) return@withContext
            if (captureAllowed?.invoke() == false) throw CancellationException("Wake capture no longer allowed")
            // A single capture feeds the pause detector, ASR and the complete speaker check.
            if (nearSpeech) {
                val directional = runCatching {
                    audio.setPreferredMicrophoneDirection(android.media.MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER) &&
                        audio.setPreferredMicrophoneFieldDimension(0.5f)
                }.getOrDefault(false)
                val noise = runCatching {
                    if (android.media.audiofx.NoiseSuppressor.isAvailable() && audio.audioSessionId > 0) {
                        suppressor = android.media.audiofx.NoiseSuppressor.create(audio.audioSessionId)
                        suppressor?.enabled = true
                    }
                    suppressor?.enabled == true
                }.getOrDefault(false)
                android.util.Log.d("EtaLockedCapture", "MIC directional=$directional noise=$noise")
                if (finishing.get()) return@withContext
                if (captureAllowed?.invoke() == false) throw CancellationException()
            }
            audio.startRecording()
            if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw SpeechFailure(
                    SpeechErrorCode.AUDIO,
                    AppStrings.get(R.string.voice_i18n_recorder_mic_busy, "麦克风不可用，可能正被其他应用占用"),
                )
            }
            synchronized(finishing) { stopEligible = true }
            onReady()
            var total = 0
            while (!finishing.get() && total < MAX_BYTES) {
                val frame = ByteArray(minOf(FRAME_BYTES, MAX_BYTES - total))
                val count = audio.read(frame, 0, frame.size)
                if (captureAllowed?.invoke() == false) {
                    throw CancellationException("Wake capture no longer allowed")
                }
                if (count <= 0 && finishing.get()) break
                if (count <= 0 || count % 2 != 0) {
                    throw SpeechFailure(
                        SpeechErrorCode.AUDIO,
                        AppStrings.get(R.string.voice_i18n_recorder_read_failed, "麦克风读取失败"),
                    )
                }
                val bytes = if (count == frame.size) frame else frame.copyOf(count)
                total += count
                // A cap-truncated last frame can still be queued and analyzed after EOF.
                if (total == MAX_BYTES) synchronized(finishing) { stopEligible = false }
                val sent = frames.trySend(bytes)
                if (sent.isFailure) {
                    if (finishing.get() && sent.isClosed) break
                    throw SpeechFailure(
                        SpeechErrorCode.BACKPRESSURE,
                        AppStrings.get(R.string.voice_i18n_upload_backpressure, "网络上传不及时，请重试"),
                    )
                }
                var energy = 0.0
                var paused = false
                for (index in bytes.indices step 2) {
                    val sample = ((bytes[index].toInt() and 255) or (bytes[index + 1].toInt() shl 8)).toShort().toDouble()
                    energy += sample * sample
                    if (overlayPause?.sample(sample) == true) paused = true
                }
                if (paused && !finishing.get()) onPause()
                onLevel((sqrt(energy / (count / 2)) / 4000).toFloat().coerceIn(0f, 1f))
            }
        } finally {
            finishing.set(true)
            try {
                synchronized(finishing) {
                    stopEligible = false
                    recorder = null
                    runCatching { suppressor?.release() }
                    audio.release()
                }
            } finally {
                frames.close()
            }
        }
    }

    override fun finish() {
        if (!finishing.compareAndSet(false, true)) return
        // stop 解除阻塞 read；由录音协程在 finally 中唯一释放实例。
        synchronized(finishing) {
            try { recorder?.stop() } catch (_: IllegalStateException) { /* 初始化尚未完成或已经停止。 */ }
        }
    }

    override fun finishIfRecording(): Boolean = synchronized(finishing) {
        val audio = recorder ?: return@synchronized false
        if (!stopEligible || captureAllowed?.invoke() == false ||
            audio.recordingState != AudioRecord.RECORDSTATE_RECORDING ||
            !finishing.compareAndSet(false, true)
        ) return@synchronized false
        try {
            audio.stop()
            true
        } catch (_: IllegalStateException) {
            false
        }
    }

    override fun cancel() { finish(); frames.cancel() }

    companion object {
        const val RATE = 16_000
        const val FRAME_BYTES = 6_400
        const val MAX_BYTES = RATE * 2 * 60
    }
}

internal fun pcmToWav(pcm: ByteArray): ByteArray = ByteBuffer.allocate(44 + pcm.size)
    .order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray())
        putInt(16); putShort(1); putShort(1); putInt(SpeechRecorder.RATE)
        putInt(SpeechRecorder.RATE * 2); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(pcm.size); put(pcm)
    }.array()

internal suspend fun collectSpeechAudio(frames: kotlinx.coroutines.channels.ReceiveChannel<ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    for (frame in frames) {
        if (out.size() + frame.size > SpeechRecorder.MAX_BYTES) {
            throw SpeechFailure(
                SpeechErrorCode.AUDIO,
                AppStrings.get(R.string.voice_i18n_recording_too_long, "录音超过长度限制"),
            )
        }
        out.write(frame)
    }
    if (out.size() == 0) {
        throw SpeechFailure(
            SpeechErrorCode.NO_SPEECH,
            AppStrings.get(R.string.voice_i18n_no_audio_recorded, "没有录到语音，请重试"),
        )
    }
    return pcmToWav(out.toByteArray())
}
