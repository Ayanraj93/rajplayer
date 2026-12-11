package com.raj.rajplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.tanh

@OptIn(UnstableApi::class)
class BoostAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var boostPercent: Int = 100

    @Volatile
    private var linearGain: Float = 1f

    fun setBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 300)
        boostPercent = clamped
        linearGain = if (clamped <= 100) {
            1f
        } else {
            val extra = (clamped - 100) / 100f
            // 150% -> ~1.85x, 200% -> ~2.85x, 250% -> ~3.95x, 300% -> ~5.2x with soft limiter
            1f + extra * 1.55f + extra * extra * 0.28f
        }
    }

    fun getBoostPercent(): Int = boostPercent

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    private fun softLimit(v: Float): Float {
        val a = abs(v)
        if (a <= 0.72f) return v
        val over = (a - 0.72f) / 0.275f
        val comp = 0.72f + 0.275f * tanh(over.toDouble()).toFloat()
        return if (v < 0f) -comp else comp
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val gain = linearGain
        val out = replaceOutputBuffer(remaining)

        if (gain <= 1.001f) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                var pos = inputBuffer.position()
                val limit = inputBuffer.limit()
                while (pos + 1 < limit) {
                    val sample = inputBuffer.getShort(pos)
                    val norm = (sample / 32768f) * gain
                    val limited = softLimit(norm)
                    val outSample = (limited * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    out.putShort(outSample)
                    pos += 2
                }
                inputBuffer.position(limit)
            }
            C.ENCODING_PCM_FLOAT -> {
                var pos = inputBuffer.position()
                val limit = inputBuffer.limit()
                while (pos + 3 < limit) {
                    val sample = inputBuffer.getFloat(pos)
                    out.putFloat(softLimit(sample * gain))
                    pos += 4
                }
                inputBuffer.position(limit)
            }
            else -> out.put(inputBuffer)
        }
        out.flip()
    }
}
