package com.raj.rajplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object SelectActionIcons {

    enum class Kind { SHARE, FAVORITE, DELETE }

    private abstract class VectorDrawableBase : Drawable() {
        protected val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun shareDrawable(): Drawable = object : VectorDrawableBase() {
        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h) / 24f
            val ox = b.left + (w - 24f * s) * 0.5f
            val oy = b.top + (h - 24f * s) * 0.5f

            val lx = ox + 5.2f * s
            val ly = oy + 12.0f * s
            val rx = ox + 18.4f * s
            val ty = oy + 4.7f * s
            val by = oy + 19.3f * s
            val r = 3.55f * s

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.65f * s
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(lx, ly, rx, ty, paint)
            canvas.drawLine(lx, ly, rx, by, paint)

            paint.style = Paint.Style.FILL
            canvas.drawCircle(lx, ly, r, paint)
            canvas.drawCircle(rx, ty, r, paint)
            canvas.drawCircle(rx, by, r, paint)
        }
    }

    private fun starDrawable(): Drawable = object : VectorDrawableBase() {
        private val path = Path()
        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val outer = minOf(w, h) * 0.46f
            val inner = outer * 0.44f
            path.reset()
            for (i in 0 until 10) {
                val angle = (-90.0 + i * 36.0) * PI / 180.0
                val rad = if (i % 2 == 0) outer else inner
                val x = cx + (cos(angle) * rad).toFloat()
                val y = cy + (sin(angle) * rad).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            paint.style = Paint.Style.FILL
            canvas.drawPath(path, paint)
        }
    }

    private fun trashDrawable(): Drawable = object : VectorDrawableBase() {
        private val path = Path()
        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h) / 24f
            val ox = b.left + (w - 24f * s) * 0.5f
            val oy = b.top + (h - 24f * s) * 0.5f

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.0f * s
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND

            path.reset()
            path.moveTo(ox + 9.0f * s, oy + 5.5f * s)
            path.lineTo(ox + 9.0f * s, oy + 3.4f * s)
            path.lineTo(ox + 15.0f * s, oy + 3.4f * s)
            path.lineTo(ox + 15.0f * s, oy + 5.5f * s)
            canvas.drawPath(path, paint)

            canvas.drawLine(ox + 4.0f * s, oy + 6.0f * s, ox + 20.0f * s, oy + 6.0f * s, paint)

            path.reset()
            path.moveTo(ox + 5.8f * s, oy + 6.4f * s)
            path.lineTo(ox + 7.0f * s, oy + 20.2f * s)
            path.lineTo(ox + 17.0f * s, oy + 20.2f * s)
            path.lineTo(ox + 18.2f * s, oy + 6.4f * s)
            canvas.drawPath(path, paint)

            paint.strokeWidth = 1.65f * s
            canvas.drawLine(ox + 9.8f * s, oy + 9.6f * s, ox + 10.2f * s, oy + 17.2f * s, paint)
            canvas.drawLine(ox + 14.2f * s, oy + 9.6f * s, ox + 13.8f * s, oy + 17.2f * s, paint)
        }
    }

    fun makeAction(
        ctx: Context,
        kind: Kind,
        labelText: String,
        labelColor: Int,
        onClick: () -> Unit
    ): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val box = object : LinearLayout(ctx) {
            override fun setLayoutParams(params: ViewGroup.LayoutParams?) {
                if (params != null) {
                    if (params.width > 0) params.width = ViewGroup.LayoutParams.WRAP_CONTENT
                    if (params.height in 1 until dp(48)) params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                super.setLayoutParams(params)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            minimumWidth = dp(46)
            setPadding(dp(5), dp(3), dp(5), dp(3))
            setOnClickListener { onClick() }
        }

        val iv = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(
                when (kind) {
                    Kind.SHARE -> shareDrawable()
                    Kind.FAVORITE -> starDrawable()
                    Kind.DELETE -> trashDrawable()
                }
            )
        }
        box.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))

        val tv = TextView(ctx).apply {
            text = labelText
            textSize = 9.5f
            maxLines = 1
            setSingleLine(true)
            ellipsize = null
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTextColor(labelColor)
            alpha = 0.78f
            setPadding(0, dp(2), 0, 0)
        }
        box.addView(
            tv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val rgbColors = when (kind) {
            Kind.SHARE -> intArrayOf(
                0xFF00E5FF.toInt(), 0xFF2979FF.toInt(), 0xFFD500F9.toInt(),
                0xFFFF4081.toInt(), 0xFFFFEA00.toInt(), 0xFF00E676.toInt(), 0xFF00E5FF.toInt()
            )
            Kind.FAVORITE -> intArrayOf(
                0xFFFFEA00.toInt(), 0xFFFF9100.toInt(), 0xFFFF4081.toInt(),
                0xFFD500F9.toInt(), 0xFF00E5FF.toInt(), 0xFF00E676.toInt(), 0xFFFFEA00.toInt()
            )
            Kind.DELETE -> intArrayOf(
                0xFFFF1744.toInt(), 0xFFFF9100.toInt(), 0xFFFFEA00.toInt(),
                0xFF00E676.toInt(), 0xFF00E5FF.toInt(), 0xFFD500F9.toInt(), 0xFFFF1744.toInt()
            )
        }

        val rgbAnim = ValueAnimator.ofArgb(*rgbColors).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val c = it.animatedValue as Int
                iv.setColorFilter(c, PorterDuff.Mode.SRC_IN)
            }
        }

        val blinkAnim = ValueAnimator.ofFloat(1.0f, 0.36f).apply {
            duration = 540L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { iv.alpha = it.animatedValue as Float }
        }

        val motionAnim: ValueAnimator? = when (kind) {
            Kind.FAVORITE -> ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 3200L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { iv.rotation = it.animatedValue as Float }
            }
            Kind.DELETE -> null
            Kind.SHARE -> null
        }

        fun startAll() {
            if (!rgbAnim.isStarted) rgbAnim.start()
            if (!blinkAnim.isStarted) blinkAnim.start()
            if (motionAnim != null && !motionAnim.isStarted) motionAnim.start()
        }

        fun stopAll() {
            rgbAnim.cancel()
            blinkAnim.cancel()
            motionAnim?.cancel()
            iv.alpha = 1f
            iv.rotation = 0f
            iv.rotationY = 0f
        }

        box.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = startAll()
            override fun onViewDetachedFromWindow(v: View) = stopAll()
        })
        if (box.isAttachedToWindow) startAll()

        return box
    }
}
