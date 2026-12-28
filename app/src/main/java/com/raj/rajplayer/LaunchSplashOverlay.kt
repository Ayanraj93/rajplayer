package com.raj.rajplayer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

object LaunchSplashOverlay {
    private const val VIEW_TAG = "lp_cold_launch_splash_v1"

    // Process-scoped flag: fresh install ya Recents se swipe-kill ke baad hi false hota hai.
    // App Recents me rahne par (Home/Switch/Player back/Rotate) dobara nahi chalega.
    @Volatile
    private var shownInProcess = false

    fun showIfColdStart(activity: Activity) {
        if (shownInProcess || activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        shownInProcess = true

        content.findViewWithTag<View>(VIEW_TAG)?.let { content.removeView(it) }
        val overlay = SplashCanvasView(activity).apply {
            tag = VIEW_TAG
            elevation = activity.resources.displayMetrics.density * 48f
        }
        content.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        overlay.bringToFront()
        overlay.startAnimation()
    }

    private class SplashCanvasView(ctx: Context) : View(ctx) {

        private class Particle(
            val angle: Float,
            val baseDist: Float,
            val travel: Float,
            val size: Float,
            val phase: Float,
            val cyan: Boolean
        ) {
            var x = 0f
            var y = 0f
        }

        private val d = ctx.resources.displayMetrics.density
        private val sp = ctx.resources.displayMetrics.scaledDensity

        private val bgColor = Color.parseColor("#080B16")
        private val rgbColors = intArrayOf(
            0xFFFF1744.toInt(),
            0xFFFF9100.toInt(),
            0xFFFFEA00.toInt(),
            0xFF00E676.toInt(),
            0xFF00E5FF.toInt(),
            0xFF3D5AFE.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1744.toInt()
        )

        private val particles = ArrayList<Particle>()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bondPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.15f * d
            strokeCap = Paint.Cap.ROUND
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val logoBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4F8FF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = 27f * sp
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.04f
        }
        private val titleSweepPaint = Paint(titlePaint)
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF8BE8FF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = 11f * sp
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.24f
        }

        private val logoRect = RectF()
        private val ringRect = RectF()
        private val borderRect = RectF()
        private val clipPath = Path()
        private val starPath = Path()
        private val ringMatrix = Matrix()
        private val borderMatrix = Matrix()
        private val sweepMatrix = Matrix()

        private var ringSweep: SweepGradient? = null
        private var borderSweep: SweepGradient? = null
        private var titleSweepShader: LinearGradient? = null
        private var bgRadial: RadialGradient? = null
        private var logoBitmap: Bitmap? = null

        private var progress = 0f
        private var animator: ValueAnimator? = null
        private var finished = false

        init {
            isClickable = true
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            buildParticles()
            logoBitmap = loadLogoBitmap(ctx, (108f * d).toInt().coerceAtLeast(128))
        }

        private fun buildParticles() {
            val rnd = java.util.Random(93)
            for (i in 0 until 26) {
                val angle = (i / 26f) * (Math.PI.toFloat() * 2f) + (rnd.nextFloat() - 0.5f) * 0.28f
                val baseDist = (46f + rnd.nextFloat() * 90f) * d
                val travel = (58f + rnd.nextFloat() * 115f) * d
                val size = (1.6f + rnd.nextFloat() * 1.9f) * d
                val phase = rnd.nextFloat() * 6.28f
                particles.add(Particle(angle, baseDist, travel, size, phase, i % 3 != 0))
            }
        }

        private fun loadLogoBitmap(ctx: Context, sizePx: Int): Bitmap? {
            return try {
                val dr = ctx.getDrawable(R.drawable.ic_brand_header)
                    ?: ctx.getDrawable(R.mipmap.ic_launcher)
                    ?: return null
                val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                dr.setBounds(0, 0, sizePx, sizePx)
                dr.draw(c)
                bmp
            } catch (_: Throwable) {
                null
            }
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            if (w <= 0 || h <= 0) return
            val cx = w * 0.5f
            val cy = h * 0.44f
            bgRadial = RadialGradient(
                cx, cy, maxOf(w, h) * 0.65f,
                intArrayOf(0xFF101936.toInt(), bgColor, 0xFF04060D.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            ringSweep = SweepGradient(cx, cy, rgbColors, null)
            borderSweep = SweepGradient(w * 0.5f, h * 0.5f, rgbColors, null)
            titleSweepShader = LinearGradient(
                -70f * d, 0f, 70f * d, 18f * d,
                intArrayOf(
                    Color.TRANSPARENT,
                    0x55A8F5FF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0x55A8F5FF.toInt(),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        fun startAnimation() {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1850L
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    progress = va.animatedValue as Float
                    if (progress >= 0.80f && isClickable) {
                        isClickable = false
                        isFocusable = false
                    }
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        dismissNow()
                    }
                })
                start()
            }
        }

        private fun dismissNow() {
            if (finished) return
            finished = true
            animator?.cancel()
            animator = null
            (parent as? ViewGroup)?.removeView(this)
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            logoBitmap?.let { if (!it.isRecycled) it.recycle() }
            logoBitmap = null
            super.onDetachedFromWindow()
        }

        private fun seg(t: Float, start: Float, end: Float): Float =
            ((t - start) / (end - start)).coerceIn(0f, 1f)

        private fun easeOutCubic(x: Float): Float = 1f - (1f - x).pow(3)

        private fun easeOutBack(x: Float): Float {
            val c1 = 1.70158f
            val c3 = c1 + 1f
            return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2)
        }

        private fun withAlpha(color: Int, a: Int): Int =
            (a.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val t = progress
            val exitT = seg(t, 0.80f, 1.00f)
            val masterAlpha = (1f - easeOutCubic(exitT)).coerceIn(0f, 1f)
            if (masterAlpha <= 0.005f) return

            val cx = w * 0.5f
            val cy = h * 0.44f

            // 1. Deep navy background with subtle center radial glow
            bgPaint.shader = bgRadial
            bgPaint.alpha = (255 * masterAlpha).toInt()
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null

            // 2. Diamond-bond constellation particles radiating gently outward
            val partIn = easeOutCubic(seg(t, 0.16f, 0.48f))
            if (partIn > 0.01f) {
                val spread = easeOutCubic(seg(t, 0.16f, 0.92f))
                for (p in particles) {
                    val dist = p.baseDist + p.travel * spread
                    val drift = sin(t * 7f + p.phase) * 4f * d
                    p.x = cx + cos(p.angle) * dist + drift
                    p.y = cy + sin(p.angle) * dist - drift * 0.6f
                }

                val maxBond = 96f * d
                for (i in 0 until particles.size) {
                    val a = particles[i]
                    for (j in (i + 1) until particles.size) {
                        val b = particles[j]
                        val dist = hypot(a.x - b.x, a.y - b.y)
                        if (dist < maxBond) {
                            val strength = (1f - dist / maxBond) * partIn * masterAlpha
                            bondPaint.color = withAlpha(0xFF00E5FF.toInt(), (strength * 75).toInt())
                            canvas.drawLine(a.x, a.y, b.x, b.y, bondPaint)
                        }
                    }
                }

                val pulse = 0.5f + 0.5f * sin(t * 14f)
                for (p in particles) {
                    val c = if (p.cyan) 0xFF00E5FF.toInt() else 0xFFE040FB.toInt()
                    val al = partIn * masterAlpha
                    glowPaint.shader = null
                    glowPaint.color = withAlpha(c, (al * (55 + 30 * pulse)).toInt())
                    canvas.drawCircle(p.x, p.y, p.size * 3.2f, glowPaint)
                    glowPaint.color = withAlpha(c, (al * 205).toInt())
                    canvas.drawCircle(p.x, p.y, p.size, glowPaint)
                    glowPaint.color = withAlpha(Color.WHITE, (al * 185).toInt())
                    canvas.drawCircle(p.x, p.y, p.size * 0.45f, glowPaint)
                }
            }

            // 3. Opening cyan-white diamond spark (0.0s - 0.42s)
            val sparkIn = easeOutCubic(seg(t, 0.00f, 0.18f))
            val sparkOut = 1f - easeOutCubic(seg(t, 0.22f, 0.44f))
            val sparkAlpha = (sparkIn * sparkOut * masterAlpha).coerceIn(0f, 1f)
            if (sparkAlpha > 0.01f) {
                val sparkPulse = 1f + 0.25f * sin(t * 28f)
                val haloR = (42f * d) * (0.5f + 0.8f * sparkIn) * sparkPulse
                glowPaint.shader = RadialGradient(
                    cx, cy, haloR.coerceAtLeast(1f),
                    intArrayOf(
                        withAlpha(Color.WHITE, (240 * sparkAlpha).toInt()),
                        withAlpha(0xFF00E5FF.toInt(), (165 * sparkAlpha).toInt()),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, haloR, glowPaint)
                glowPaint.shader = null

                // Crisp 4-point diamond star
                val outerR = 22f * d * sparkIn * sparkPulse
                val innerR = 4.2f * d * sparkIn
                starPath.reset()
                starPath.moveTo(cx, cy - outerR)
                starPath.lineTo(cx + innerR, cy - innerR)
                starPath.lineTo(cx + outerR, cy)
                starPath.lineTo(cx + innerR, cy + innerR)
                starPath.lineTo(cx, cy + outerR)
                starPath.lineTo(cx - innerR, cy + innerR)
                starPath.lineTo(cx - outerR, cy)
                starPath.lineTo(cx - innerR, cy - innerR)
                starPath.close()
                glowPaint.color = withAlpha(Color.WHITE, (255 * sparkAlpha).toInt())
                canvas.drawPath(starPath, glowPaint)
            }

            // 4. Glossy App Logo + Rotating RGB Neon Halo Ring (0.18s -> end)
            val logoT = seg(t, 0.17f, 0.46f)
            if (logoT > 0.005f) {
                val scale = easeOutBack(logoT) * (1f + 0.05f * easeOutCubic(exitT))
                val logoAlpha = (easeOutCubic(seg(t, 0.17f, 0.32f)) * masterAlpha).coerceIn(0f, 1f)
                val half = 48f * d * scale
                val corner = 22f * d * scale
                logoRect.set(cx - half, cy - half, cx + half, cy + half)

                // Ambient RGB aura behind logo
                val auraR = half * 1.95f
                glowPaint.shader = RadialGradient(
                    cx, cy, auraR.coerceAtLeast(1f),
                    intArrayOf(
                        withAlpha(0xFF00E5FF.toInt(), (82 * logoAlpha).toInt()),
                        withAlpha(0xFFD500F9.toInt(), (48 * logoAlpha).toInt()),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, auraR, glowPaint)
                glowPaint.shader = null

                // Draw clipped rounded-square glossy logo
                val saveLogo = canvas.save()
                clipPath.reset()
                clipPath.addRoundRect(logoRect, corner, corner, Path.Direction.CW)
                canvas.clipPath(clipPath)

                glowPaint.color = withAlpha(0xFF141B30.toInt(), (255 * logoAlpha).toInt())
                canvas.drawRect(logoRect, glowPaint)

                logoBitmap?.let { bmp ->
                    logoBitmapPaint.alpha = (255 * logoAlpha).toInt()
                    canvas.drawBitmap(bmp, null, logoRect, logoBitmapPaint)
                }

                // Subtle top glass gloss reflection
                sheenPaint.shader = LinearGradient(
                    logoRect.left, logoRect.top,
                    logoRect.left, logoRect.top + logoRect.height() * 0.55f,
                    withAlpha(Color.WHITE, (72 * logoAlpha).toInt()),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(logoRect, sheenPaint)
                sheenPaint.shader = null
                canvas.restoreToCount(saveLogo)

                // Rotating luminous RGB neon border ring around logo
                ringSweep?.let { sweep ->
                    val pad = 4.5f * d * scale
                    ringRect.set(
                        logoRect.left - pad,
                        logoRect.top - pad,
                        logoRect.right + pad,
                        logoRect.bottom + pad
                    )
                    val ringCorner = corner + pad * 0.85f
                    ringMatrix.setRotate(t * 420f, cx, cy)
                    sweep.setLocalMatrix(ringMatrix)
                    ringPaint.shader = sweep

                    // Outer soft neon bloom
                    ringPaint.strokeWidth = 13f * d
                    ringPaint.alpha = (62 * logoAlpha).toInt()
                    canvas.drawRoundRect(ringRect, ringCorner, ringCorner, ringPaint)

                    // Mid glow halo
                    ringPaint.strokeWidth = 6f * d
                    ringPaint.alpha = (145 * logoAlpha).toInt()
                    canvas.drawRoundRect(ringRect, ringCorner, ringCorner, ringPaint)

                    // Crisp luminous core ring
                    ringPaint.strokeWidth = 2.6f * d
                    ringPaint.alpha = (255 * logoAlpha).toInt()
                    canvas.drawRoundRect(ringRect, ringCorner, ringCorner, ringPaint)
                }
            }

            // 5. "Love Player" title + diagonal silver-white gloss sweep + subtitle
            val titleT = seg(t, 0.42f, 0.68f)
            if (titleT > 0.005f) {
                val eTitle = easeOutCubic(titleT)
                val titleAlpha = (eTitle * masterAlpha).coerceIn(0f, 1f)
                val slideY = (1f - eTitle) * 16f * d
                val titleY = cy + 94f * d + slideY

                titlePaint.alpha = (255 * titleAlpha).toInt()
                titlePaint.setShadowLayer(12f * d, 0f, 0f, withAlpha(0xFF00E5FF.toInt(), (95 * titleAlpha).toInt()))
                canvas.drawText("Love Player", cx, titleY, titlePaint)

                // Diagonal silver-white light sweep across letters
                val sweepT = seg(t, 0.54f, 0.82f)
                if (sweepT > 0.005f && sweepT < 0.995f) {
                    titleSweepShader?.let { sh ->
                        val textW = titlePaint.measureText("Love Player")
                        val sweepX = (cx - textW * 0.75f) + (textW * 1.5f) * easeOutCubic(sweepT)
                        sweepMatrix.setTranslate(sweepX, titleY - 14f * d)
                        sh.setLocalMatrix(sweepMatrix)
                        titleSweepPaint.shader = sh
                        titleSweepPaint.alpha = (245 * masterAlpha).toInt()
                        canvas.drawText("Love Player", cx, titleY, titleSweepPaint)
                    }
                }
            }

            val subT = seg(t, 0.56f, 0.78f)
            if (subT > 0.005f) {
                val eSub = easeOutCubic(subT)
                val subAlpha = (eSub * masterAlpha).coerceIn(0f, 1f)
                val subY = cy + 120f * d + (1f - eSub) * 10f * d
                subPaint.alpha = (210 * subAlpha).toInt()
                canvas.drawText("ULTRA HD  \u2022  OFFLINE AI", cx, subY, subPaint)
            }

            // 6. Subtle screen-edge RGB border reveal transitioning into Home
            val edgeT = seg(t, 0.60f, 0.84f)
            if (edgeT > 0.005f) {
                val edgeAlpha = (easeOutCubic(edgeT) * masterAlpha).coerceIn(0f, 1f)
                borderSweep?.let { bs ->
                    borderMatrix.setRotate(t * 240f, w * 0.5f, h * 0.5f)
                    bs.setLocalMatrix(borderMatrix)
                    borderPaint.shader = bs
                    val inset = 2f * d
                    borderRect.set(inset, inset, w - inset, h - inset)

                    borderPaint.strokeWidth = 12f * d
                    borderPaint.alpha = (75 * edgeAlpha).toInt()
                    canvas.drawRoundRect(borderRect, 14f * d, 14f * d, borderPaint)

                    borderPaint.strokeWidth = 2.8f * d
                    borderPaint.alpha = (215 * edgeAlpha).toInt()
                    canvas.drawRoundRect(borderRect, 14f * d, 14f * d, borderPaint)
                }
            }
        }
    }
}
