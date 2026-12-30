package io.github.mangi.eta.agent.voice

import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** ASR only, after verification of the complete unmodified utterance. Never use for authorization. */
internal object TargetSpeechMask {
    private const val SEGMENT = 10240 // 640 ms at 16 kHz
    private const val N = 512
    private const val HOP = N / 2
    private val window = DoubleArray(N) { sin(PI * (it + 0.5) / N) }
    private val cosine = DoubleArray(HOP) { cos(2 * PI * it / N) }
    private val sine = DoubleArray(HOP) { sin(2 * PI * it / N) }

    private class Probe(val start: Int, val rms: Double, val similarity: Double)

    fun enhance(pcm: ByteArray, reference: WakeReference, extract: (FloatArray) -> FloatArray): ByteArray {
        val size = pcm.size / 2
        if (pcm.size % 2 != 0 || size !in (2 * SEGMENT)..(16_000 * 15)) return pcm
        val ref = reference.embedding
        if (!reference.rms.isFinite() || reference.rms <= 0 || speakerCosine(ref, ref) < 0.99) return pcm
        val probes = mutableListOf<Probe>()
        val intervals = minOf(9, (size - SEGMENT) / (SEGMENT / 2))
        for (i in 0..intervals) {
            val start = i * (size - SEGMENT) / intervals
            val bytes = pcm.copyOfRange(start * 2, (start + SEGMENT) * 2)
            val audio = try { prepareSpeakerAudio(bytes) } finally { bytes.fill(0) }
            try {
                if (audio.issue != null || audio.voicedMs < 400) continue
                val vector = try {
                    extract(audio.samples)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                } catch (_: Exception) {
                    return pcm
                }
                try {
                    if (vector.size != ref.size || speakerCosine(vector, vector) < 0.99) return pcm
                    probes += Probe(start, audio.rawRms, speakerCosine(vector, ref))
                } finally {
                    if (vector !== ref) vector.fill(0f)
                }
            } finally {
                audio.samples.fill(0f)
            }
        }
        val targets = probes.filter { it.similarity >= 0.50 }
        if (targets.isEmpty()) return pcm
        val levels = targets.map { it.rms }.sorted()
        val limit = levels[levels.size / 2] * 0.70
        val others = probes.filter { it.similarity <= 0.22 && it.rms < limit }
        if (others.isEmpty()) return pcm
        val stft = Spectrum(pcm)
        val speech = stft.profile(targets)
        val noise = stft.profile(others)
        val total = noise.sum()
        val scale = speech.sum() / total
        if (!scale.isFinite() || scale <= 0) return pcm
        // Compare spectral shapes, not loudness. A quieter copy is not an interferer.
        val contrast = DoubleArray(noise.size) { k ->
            val b = noise[k]
            val t = speech[k] / scale
            ((b - 1.5 * t) / (b + t + total * 1e-6)).coerceAtLeast(0.0)
        }
        if (noise.indices.sumOf { noise[it] * contrast[it] } < total * 0.15) return pcm
        return stft.render(noise, contrast)
    }

    private class Spectrum(val pcm: ByteArray) {
        private val re = DoubleArray(N)
        private val im = DoubleArray(N)
        private val power = DoubleArray(HOP + 1)

        private fun analyze(start: Int) {
            im.fill(0.0)
            for (i in re.indices) {
                val p = (start + i) * 2
                re[i] = if (p in pcm.indices) {
                    ((pcm[p].toInt() and 255) or (pcm[p + 1].toInt() shl 8)) * window[i]
                } else 0.0
            }
            fft(false)
            for (k in power.indices) power[k] = re[k] * re[k] + im[k] * im[k]
        }

        fun profile(probes: List<Probe>): DoubleArray {
            val mean = DoubleArray(power.size)
            var count = 0
            for (probe in probes) {
                for (offset in 0..(SEGMENT - N) step HOP) {
                    analyze(probe.start + offset)
                    for (k in mean.indices) mean[k] += power[k]
                    count++
                }
            }
            for (k in mean.indices) mean[k] = mean[k] / count
            return mean
        }

        fun render(noise: DoubleArray, contrast: DoubleArray): ByteArray {
            val background = noise.copyOf()
            val gain = DoubleArray(power.size) { 1.0 }
            val output = DoubleArray(pcm.size / 2)
            // Sine analysis/synthesis windows sum to unity in squared overlap, including both ends.
            for (start in -HOP until output.size step HOP) {
                analyze(start)
                for (k in power.indices) {
                    val p = power[k]
                    // Bound tracking to the observed background so a new syllable cannot train it up.
                    val observed = p.coerceIn(noise[k] * 0.25, noise[k] * 3.0)
                    background[k] += 0.06 * (observed - background[k])
                    val fraction = (1.6 * background[k] / (p + 1.0)).coerceAtMost(1.0)
                    val desired = 1.0 - 0.78 * contrast[k] * fraction
                    gain[k] += (desired - gain[k]) * if (desired < gain[k]) 0.32 else 0.65
                }
                for (i in re.indices) {
                    val k = minOf(i, N - i)
                    val g = (gain[maxOf(0, k - 1)] + 2 * gain[k] + gain[minOf(HOP, k + 1)]) / 4
                    re[i] *= g
                    im[i] *= g
                }
                fft(true)
                for (i in re.indices) {
                    val j = start + i
                    if (j in output.indices) output[j] += re[i] * window[i] / N
                }
            }
            val result = ByteArray(pcm.size)
            for (i in output.indices) {
                val sample = output[i].roundToInt().coerceIn(-32768, 32767)
                result[2 * i] = sample.toByte()
                result[2 * i + 1] = (sample shr 8).toByte()
            }
            return result
        }

        // In-place radix-2 transform; inverse normalization is folded into overlap-add.
        private fun fft(inverse: Boolean) {
            for (i in 0 until N) {
                val j = Integer.reverse(i) ushr (32 - Integer.numberOfTrailingZeros(N))
                if (j > i) {
                    val r = re[i]; val s = im[i]
                    re[i] = re[j]; im[i] = im[j]
                    re[j] = r; im[j] = s
                }
            }
            var half = 1
            while (half < N) {
                val stride = HOP / half
                for (base in 0 until N step (2 * half)) {
                    for (k in 0 until half) {
                        val a = base + k
                        val b = a + half
                        val c = cosine[k * stride]
                        val s = if (inverse) sine[k * stride] else -sine[k * stride]
                        val r = c * re[b] - s * im[b]
                        val t = s * re[b] + c * im[b]
                        re[b] = re[a] - r; im[b] = im[a] - t
                        re[a] += r; im[a] += t
                    }
                }
                half *= 2
            }
        }
    }
}
