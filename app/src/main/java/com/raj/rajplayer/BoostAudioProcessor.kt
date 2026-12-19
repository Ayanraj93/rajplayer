package com.raj.rajplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

@OptIn(UnstableApi::class)
class BoostAudioProcessor : BaseAudioProcessor() {

    companion object {
        @Volatile
        var pcmTap: ((ByteArray, Int, Int, Int, Int) -> Unit)? = null

        private const val KNEE = 0.78f
        private const val HEADROOM = 0.17f // Smooth ceiling at 0.95f (zero harsh digital clipping)
    }

    @Volatile
    private var boostPercent: Int = 100

    @Volatile
    private var driveGain: Float = 1f

    private var channelCount: Int = 2
    private var rmsSq: Float = 0f

    fun setBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 300)
        boostPercent = clamped
        driveGain = if (clamped <= 100) {
            1f
        } else {
            val t = (clamped - 100) / 200f // 0..1
            // Clear audible step-up: 150% -> 1.61x, 200% -> 2.40x, 250% -> 3.36x, 300% -> 4.50x
            1f + t * 2.10f + t * t * 1.40f
        }
    }

    fun getBoostPercent(): Int = boostPercent

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
        rmsSq = 0f
        return inputAudioFormat
    }

    private fun softCeiling(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        val over = (a - KNEE) / HEADROOM
        val shaped = KNEE + HEADROOM * tanh(over.toDouble()).toFloat()
        return if (x < 0f) -shaped else shaped
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val tap = pcmTap
        if (tap != null) {
            try {
                val dup = inputBuffer.duplicate()
                val copy = ByteArray(remaining)
                dup.get(copy)
                tap(copy, remaining, inputAudioFormat.sampleRate, inputAudioFormat.channelCount, inputAudioFormat.encoding)
            } catch (_: Throwable) { }
        }

        val drive = driveGain
        val out = replaceOutputBuffer(remaining)

        if (drive <= 1.001f) {
            rmsSq = 0f
            out.put(inputBuffer)
            out.flip()
            return
        }

        val ch = channelCount
        var pos = inputBuffer.position()
        val limit = inputBuffer.limit()

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                val frameBytes = ch * 2
                val endAligned = pos + ((limit - pos) / frameBytes) * frameBytes
                while (pos < endAligned) {
                    var sumSq = 0f
                    var c = 0
                    while (c < ch) {
                        val s = inputBuffer.getShort(pos + c * 2) / 32768f
                        sumSq += s * s
                        c++
                    }
                    val frameEnergy = sumSq / ch
                    val coeff = if (frameEnergy > rmsSq) 0.012f else 0.0015f
                    rmsSq += (frameEnergy - rmsSq) * coeff
                    val rms = sqrt(rmsSq.toDouble()).toFloat()
                    // Gentle AGC keeps loud bass clean without squashing boost back to 1.0x
                    val excess = (rms * drive - 0.58f).coerceAtLeast(0f)
                    val effGain = drive / (1f + excess * 0.38f)

                    c = 0
                    while (c < ch) {
                        val s = (inputBuffer.getShort(pos + c * 2) / 32768f) * effGain
                        val shaped = softCeiling(s)
                        val outSample = (shaped * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                        out.putShort(outSample)
                        c++
                    }
                    pos += frameBytes
                }
                while (pos < limit) {
                    out.put(inputBuffer.get(pos))
                    pos++
                }
                inputBuffer.position(limit)
            }
            C.ENCODING_PCM_FLOAT -> {
                val frameBytes = ch * 4
                val endAligned = pos + ((limit - pos) / frameBytes) * frameBytes
                while (pos < endAligned) {
                    var sumSq = 0f
                    var c = 0
                    while (c < ch) {
                        val s = inputBuffer.getFloat(pos + c * 4)
                        sumSq += s * s
                        c++
                    }
                    val frameEnergy = sumSq / ch
                    val coeff = if (frameEnergy > rmsSq) 0.012f else 0.0015f
                    rmsSq += (frameEnergy - rmsSq) * coeff
                    val rms = sqrt(rmsSq.toDouble()).toFloat()
                    val excess = (rms * drive - 0.58f).coerceAtLeast(0f)
                    val effGain = drive / (1f + excess * 0.38f)

                    c = 0
                    while (c < ch) {
                        val s = inputBuffer.getFloat(pos + c * 4) * effGain
                        out.putFloat(softCeiling(s))
                        c++
                    }
                    pos += frameBytes
                }
                while (pos < limit) {
                    out.put(inputBuffer.get(pos))
                    pos++
                }
                inputBuffer.position(limit)
            }
            else -> out.put(inputBuffer)
        }
        out.flip()
    }
}
