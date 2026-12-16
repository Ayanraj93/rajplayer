package com.raj.rajplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.widget.TextView

class OsdTextView(context: Context) : TextView(context) {
    private var glowColor: Int = Color.TRANSPARENT
    private var glowRadius: Float = 0f
    private val strokePx: Float = (3.2f * context.resources.displayMetrics.density).coerceAtLeast(3f)

    fun setGlow(radius: Float, color: Int) {
        glowRadius = radius
        glowColor = color
        if (radius > 0f && color != Color.TRANSPARENT) {
            setShadowLayer(radius, 0f, 0f, color)
        } else {
            setShadowLayer(0f, 0f, 0f, 0)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout
        if (l != null) {
            val p = paint
            val savedStyle = p.style
            val savedStrokeWidth = p.strokeWidth
            val savedJoin = p.strokeJoin
            val savedColor = p.color

            canvas.save()
            canvas.translate(compoundPaddingLeft.toFloat(), extendedPaddingTop.toFloat())
            p.style = Paint.Style.STROKE
            p.strokeWidth = strokePx
            p.strokeJoin = Paint.Join.ROUND
            p.color = 0xE6000000.toInt()
            p.clearShadowLayer()
            l.draw(canvas)
            canvas.restore()

            p.style = savedStyle
            p.strokeWidth = savedStrokeWidth
            p.strokeJoin = savedJoin
            p.color = savedColor
            if (glowRadius > 0f && glowColor != Color.TRANSPARENT) {
                p.setShadowLayer(glowRadius, 0f, 0f, glowColor)
            } else {
                p.clearShadowLayer()
            }
        }
        super.onDraw(canvas)
    }
}
