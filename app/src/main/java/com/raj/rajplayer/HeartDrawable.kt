package com.raj.rajplayer

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable

class HeartDrawable(
    initialColor: Int,
    private val density: Float = 2.5f
) : Drawable() {

    private var baseColor: Int = initialColor
    private val heartPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = 0x70FFFFFF
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x48000000
    }

    private var lastW = -1
    private var lastH = -1

    fun setColor(color: Int) {
        if (baseColor != color) {
            baseColor = color
            updateShader(bounds)
            invalidateSelf()
        }
    }

    private fun shiftLuminance(color: Int, delta: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) + (255 * delta)).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 * delta)).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 * delta)).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun updateShader(b: Rect) {
        val h = b.height().toFloat()
        if (h <= 0f) {
            fillPaint.shader = null
            fillPaint.color = baseColor
            return
        }
        val topCol = shiftLuminance(baseColor, 0.14f)
        val botCol = shiftLuminance(baseColor, -0.14f)
        fillPaint.shader = LinearGradient(
            b.exactCenterX(), b.top.toFloat(),
            b.exactCenterX(), b.bottom.toFloat(),
            intArrayOf(topCol, baseColor, botCol),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun buildPath(b: Rect) {
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = minOf(w, h) * 0.04f
        val ox = b.left + pad
        val oy = b.top + pad
        val sx = (w - pad * 2f) / 24f
        val sy = (h - pad * 2f) / 24f

        fun x(v: Float) = ox + v * sx
        fun y(v: Float) = oy + v * sy

        heartPath.reset()
        heartPath.moveTo(x(12.0f), y(5.6f))
        heartPath.cubicTo(x(10.2f), y(2.2f), x(6.2f), y(1.4f), x(3.6f), y(3.4f))
        heartPath.cubicTo(x(0.8f), y(5.5f), x(0.7f), y(9.8f), x(3.2f), y(13.0f))
        heartPath.cubicTo(x(5.4f), y(15.8f), x(9.2f), y(19.0f), x(12.0f), y(22.2f))
        heartPath.cubicTo(x(14.8f), y(19.0f), x(18.6f), y(15.8f), x(20.8f), y(13.0f))
        heartPath.cubicTo(x(23.3f), y(9.8f), x(23.2f), y(5.5f), x(20.4f), y(3.4f))
        heartPath.cubicTo(x(17.8f), y(1.4f), x(13.8f), y(2.2f), x(12.0f), y(5.6f))
        heartPath.close()

        strokePaint.strokeWidth = (1.35f * density).coerceAtLeast(1.5f)
        updateShader(b)
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        lastW = bounds.width()
        lastH = bounds.height()
        buildPath(bounds)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (b.width() != lastW || b.height() != lastH) {
            lastW = b.width()
            lastH = b.height()
            buildPath(b)
        }
        canvas.save()
        canvas.translate(0f, 1.8f * density)
        canvas.drawPath(heartPath, shadowPaint)
        canvas.restore()

        canvas.drawPath(heartPath, fillPaint)
        canvas.drawPath(heartPath, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = (alpha * 0.44f).toInt()
        shadowPaint.alpha = (alpha * 0.28f).toInt()
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
