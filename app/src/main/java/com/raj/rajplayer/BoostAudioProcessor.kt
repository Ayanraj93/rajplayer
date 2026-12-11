package com.raj.rajplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

@OptIn(UnstableApi::class)
class BoostAudioProcessor : BaseAudioProcessor() {

    companion object {
        // Leave ~1 dB headroom so Android AudioFlinger & phone speakers never crackle
        private const val CEILING = 0.90f
        private const val HARD_LIMIT = 0.93f
    }

    @Volatile
    private var boostPercent: Int = 100

    @Volatile
    private var targetGain: Float = 1f

    private var channelCount: Int = 2
    private var holdFrames: Int = 864
    private var releaseCoeff: Float = 0.99985f
    private var gainReleaseCoeff: Float = 0.0002f

    private var peakEnv: Float = 0f
    private var holdCounter: Int = 0
    private var curGain: Float = 1f

    fun setBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(0, 300)
        boostPercent = clamped
        targetGain = if (clamped <= 100) {
            1f
        } else {
            val extra = (clamped - 100) / 100f
            // Clean perceptual loudness boost: 150%->1.95x, 200%->3.2x, 250%->4.65x, 300%->6.3x
            1f + extra * 1.70f + extra * extra * 0.475f
        }
    }

    fun getBoostPercent(): Int = boostPercent

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000).toDouble()
        // 18ms peak hold prevents bass-wave ripple/buzzing; 150ms smooth release keeps loudness clean
        holdFrames = ((sr * 0.018).toInt()).coerceAtLeast(1)
        releaseCoeff = exp(-1.0 / (sr * 0.15)).toFloat()
        gainReleaseCoeff = (1.0 - exp(-1.0 / (sr * 0.12))).toFloat()
        peakEnv = 0f
        holdCounter = 0
        curGain = 1f
        return inputAudioFormat
    }

    private fun nextFrameGain(framePeak: Float, gainTarget: Float): Float {
        if (framePeak >= peakEnv) {
            peakEnv = framePeak
            holdCounter = holdFrames
        } else if (holdCounter > 0) {
            holdCounter--
        } else {
            peakEnv *= releaseCoeff
        }
        val maxAllowed = if (peakEnv > 0.0005f) CEILING / peakEnv else gainTarget
        val desiredGain = min(gainTarget, maxAllowed)
        if (desiredGain < curGain) {
            curGain = desiredGain
        } else {
            curGain += (desiredGain - curGain) * gainReleaseCoeff
        }
        return curGain
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val gainTarget = targetGain
        val out = replaceOutputBuffer(remaining)

        if (gainTarget <= 1.001f) {
            peakEnv = 0f
            holdCounter = 0
            curGain = 1f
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
                    var framePeak = 0f
                    var c = 0
                    while (c < ch) {
                        val a = abs(inputBuffer.getShort(pos + c * 2) / 32768f)
                        if (a > framePeak) framePeak = a
                        c++
                    }
                    val g = nextFrameGain(framePeak, gainTarget)
                    c = 0
                    while (c < ch) {
                        val s = (inputBuffer.getShort(pos + c * 2) / 32768f) * g
                        val safe = s.coerceIn(-HARD_LIMIT, HARD_LIMIT)
                        val outSample = (safe * 32767f).toInt().coerceIn(-32768, 32767).toShort()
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
                    var framePeak = 0f
                    var c = 0
                    while (c < ch) {
                        val a = abs(inputBuffer.getFloat(pos + c * 4))
                        if (a > framePeak) framePeak = a
                        c++
                    }
                    val g = nextFrameGain(framePeak, gainTarget)
                    c = 0
                    while (c < ch) {
                        val s = inputBuffer.getFloat(pos + c * 4) * g
                        out.putFloat(s.coerceIn(-HARD_LIMIT, HARD_LIMIT))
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
