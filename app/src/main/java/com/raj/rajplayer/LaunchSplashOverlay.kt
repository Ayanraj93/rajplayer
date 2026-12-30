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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

object LaunchSplashOverlay {
    private const val VIEW_TAG = "lp_cold_launch_splash_v2"

    // Cold start par hi dikhega (app fresh open / swipe-kill ke baad).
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

        private class Spark(
            val xFrac: Float,
            val yFrac: Float,
            val radius: Float,
            val speed: Float,
            val phase: Float,
            val color: Int
        )

        private val d = ctx.resources.displayMetrics.density
        private val bgDeep = Color.parseColor("#040713")

        private val waveColors = intArrayOf(
            0xFF00C2FF.toInt(),
            0xFF2962FF.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1774.toInt(),
            0xFF00E5FF.toInt(),
            0xFF00E676.toInt(),
            0xFF00C2FF.toInt()
        )
        private val ringColors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF2979FF.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1744.toInt(),
            0xFFFF9100.toInt(),
            0xFF00E676.toInt(),
            0xFF00E5FF.toInt()
        )
        private val beamColors = intArrayOf(
            Color.TRANSPARENT,
            0xFF00E5FF.toInt(),
            0xFF3D5AFE.toInt(),
            0xFFFF1774.toInt(),
            0xFF00E676.toInt(),
            Color.TRANSPARENT
        )

        private val sparks = ArrayList<Spark>(22)

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val waveCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val logoBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.02f
        }
        private val titleGlowPaint = Paint(titlePaint)
        private val titleSweepPaint = Paint(titlePaint)
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE6F3FF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        private val badgeBigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val badgeSmallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF2F7FF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val hdrTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0A0E1E.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.06f
        }

        private val wavePath = Path()
        private val clipPath = Path()
        private val speakerPath = Path()
        private val logoRect = RectF()
        private val ringRect = RectF()
        private val reflRect = RectF()
        private val badgeRect = RectF()
        private val pillRect = RectF()
        private val arcRect = RectF()

        private val mat1 = Matrix()
        private val mat2 = Matrix()

        private var bgRadial: RadialGradient? = null
        private var waveShader: LinearGradient? = null
        private var ringSweep: SweepGradient? = null
        private var badgeRgbSweep: SweepGradient? = null
        private var beamShader: LinearGradient? = null
        private var titleMetalShader: LinearGradient? = null
        private var titleSweepShader: LinearGradient? = null
        private var goldShader: LinearGradient? = null
        private var auraShader: RadialGradient? = null
        private var reflGlowShader: RadialGradient? = null
        private var reflMaskShader: LinearGradient? = null
        private var glassTopShader: LinearGradient? = null

        private var logoBitmap: Bitmap? = null
        private var progress = 0f
        private var animator: ValueAnimator? = null
        private var finished = false

        init {
            isClickable = true
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            val rnd = java.util.Random(2026)
            val palette = intArrayOf(
                0xFF00E5FF.toInt(),
                0xFFFF1774.toInt(),
                0xFFD500F9.toInt(),
                0xFF00E676.toInt(),
                0xFF40C4FF.toInt()
            )
            for (i in 0 until 22) {
                sparks.add(
                    Spark(
                        xFrac = rnd.nextFloat(),
                        yFrac = rnd.nextFloat(),
                        radius = (1.1f + rnd.nextFloat() * 1.8f) * d,
                        speed = 0.4f + rnd.nextFloat() * 1.2f,
                        phase = rnd.nextFloat() * 6.283f,
                        color = palette[i % palette.size]
                    )
                )
            }
            logoBitmap = loadLogoBitmap(ctx, (148f * d).toInt().coerceIn(192, 512))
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
            val wf = w.toFloat()
            val hf = h.toFloat()
            val cx = wf * 0.5f
            val cy = hf * 0.46f

            bgRadial = RadialGradient(
                cx, cy, maxOf(wf, hf) * 0.72f,
                intArrayOf(0xFF0F1A3B.toInt(), 0xFF070C1E.toInt(), bgDeep),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            waveShader = LinearGradient(
                0f, 0f, wf, 0f,
                waveColors, null,
                Shader.TileMode.MIRROR
            )
            ringSweep = SweepGradient(0f, 0f, ringColors, null)
            badgeRgbSweep = SweepGradient(0f, 0f, ringColors, null)
            beamShader = LinearGradient(
                -0.5f, 0f, 0.5f, 0f,
                beamColors,
                floatArrayOf(0f, 0.22f, 0.42f, 0.64f, 0.84f, 1f),
                Shader.TileMode.CLAMP
            )
            titleMetalShader = LinearGradient(
                0f, -1f, 0f, 0.2f,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFE8F1FF.toInt(), 0xFFAABDE0.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            titleSweepShader = LinearGradient(
                -90f * d, -20f * d, 90f * d, 24f * d,
                intArrayOf(
                    Color.TRANSPARENT,
                    0x55B8F6FF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0x55B8F6FF.toInt(),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
            goldShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0xFFFFF3A1.toInt(), 0xFFFFC400.toInt(), 0xFFFF8F00.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            auraShader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x7000E5FF.toInt(), 0x45D500F9.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
            reflGlowShader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x88FF1766.toInt(), 0x5500E5FF.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            reflMaskShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0x40050918.toInt(), 0xE6050816.toInt(), bgDeep),
                floatArrayOf(0f, 0.60f, 1f),
                Shader.TileMode.CLAMP
            )
            glassTopShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0x44FFFFFF.toInt(), 0x10FFFFFF.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        fun startAnimation() {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 5500L
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    progress = va.animatedValue as Float
                    if (progress >= 0.89f && isClickable) {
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
            val c1 = 1.65f
            val c3 = c1 + 1f
            return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2)
        }

        private fun withAlpha(color: Int, a: Int): Int =
            (a.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

        private fun centeredTextY(cy: Float, p: Paint): Float {
            val fm = p.fontMetrics
            return cy - (fm.ascent + fm.descent) * 0.5f
        }

        private fun drawNeonWave(
            canvas: Canvas,
            w: Float,
            baseY: Float,
            amp: Float,
            freq: Float,
            phase: Float,
            scale: Float,
            alpha: Float,
            shaderShift: Float
        ) {
            val ws = waveShader ?: return
            val steps = 18
            val startX = -w * 0.06f
            val spanX = w * 1.12f
            wavePath.reset()
            var prevX = startX
            var prevY = baseY +
                sin(phase) * amp +
                cos(phase * 0.65f) * (amp * 0.35f)
            wavePath.moveTo(prevX, prevY)
            for (i in 1..steps) {
                val f = i.toFloat() / steps
                val x = startX + spanX * f
                val ang = f * freq * (PI.toFloat() * 2f) + phase
                val y = baseY +
                    sin(ang) * amp +
                    cos(ang * 0.65f - phase * 0.5f) * (amp * 0.35f)
                val midX = (prevX + x) * 0.5f
                val midY = (prevY + y) * 0.5f
                wavePath.quadTo(prevX, prevY, midX, midY)
                prevX = x
                prevY = y
            }
            wavePath.lineTo(prevX, prevY)

            mat1.setTranslate(shaderShift, 0f)
            ws.setLocalMatrix(mat1)
            wavePaint.shader = ws

            // Outer atmospheric glow
            wavePaint.strokeWidth = 24f * scale
            wavePaint.alpha = (30 * alpha).toInt()
            canvas.drawPath(wavePath, wavePaint)

            // Mid neon ribbon bloom
            wavePaint.strokeWidth = 9.5f * scale
            wavePaint.alpha = (88 * alpha).toInt()
            canvas.drawPath(wavePath, wavePaint)

            // Crisp neon body
            wavePaint.strokeWidth = 3.0f * scale
            wavePaint.alpha = (225 * alpha).toInt()
            canvas.drawPath(wavePath, wavePaint)

            // Hot white core filament
            waveCorePaint.strokeWidth = 1.15f * scale
            waveCorePaint.alpha = (155 * alpha).toInt()
            canvas.drawPath(wavePath, waveCorePaint)
        }

        private fun drawLogoSection(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            baseHalf: Float,
            s: Float,
            t: Float,
            exitT: Float,
            masterAlpha: Float
        ) {
            val popT = seg(t, 0.03f, 0.15f)
            if (popT <= 0.005f) return

            val popScale = easeOutBack(popT) * (1f + 0.04f * easeOutCubic(exitT))
            val logoAlpha = (easeOutCubic(seg(t, 0.03f, 0.10f)) * masterAlpha).coerceIn(0f, 1f)
            val half = baseHalf * popScale
            val corner = half * 0.44f
            logoRect.set(cx - half, cy - half, cx + half, cy + half)

            // Ambient RGB aura behind card
            auraShader?.let { aura ->
                val auraR = half * 2.15f
                mat1.setScale(auraR, auraR)
                mat1.postTranslate(cx, cy)
                aura.setLocalMatrix(mat1)
                fillPaint.shader = aura
                fillPaint.alpha = (235 * logoAlpha).toInt()
                canvas.drawCircle(cx, cy, auraR, fillPaint)
                fillPaint.shader = null
            }

            // Glossy dark floor reflection right beneath neon card
            val reflGap = 4f * s
            val reflH = half * 0.62f
            reflRect.set(logoRect.left, logoRect.bottom + reflGap, logoRect.right, logoRect.bottom + reflGap + reflH)
            reflGlowShader?.let { rg ->
                mat1.setScale(half * 1.18f, reflH * 0.9f)
                mat1.postTranslate(cx, reflRect.top + reflH * 0.38f)
                rg.setLocalMatrix(mat1)
                fillPaint.shader = rg
                fillPaint.alpha = (165 * logoAlpha).toInt()
                canvas.drawOval(
                    cx - half * 1.18f,
                    reflRect.top - reflH * 0.15f,
                    cx + half * 1.18f,
                    reflRect.bottom + reflH * 0.15f,
                    fillPaint
                )
                fillPaint.shader = null
            }
            logoBitmap?.let { bmp ->
                val saveRefl = canvas.save()
                canvas.clipRect(reflRect)
                canvas.translate(0f, logoRect.bottom + reflRect.top)
                canvas.scale(1f, -0.45f, cx, 0f)
                logoBitmapPaint.alpha = (75 * logoAlpha).toInt()
                canvas.drawBitmap(bmp, null, logoRect, logoBitmapPaint)
                canvas.restoreToCount(saveRefl)

                reflMaskShader?.let { rm ->
                    mat1.setScale(1f, reflH.coerceAtLeast(1f))
                    mat1.postTranslate(0f, reflRect.top)
                    rm.setLocalMatrix(mat1)
                    fillPaint.shader = rm
                    fillPaint.alpha = (255 * masterAlpha).toInt()
                    canvas.drawRect(reflRect, fillPaint)
                    fillPaint.shader = null
                }
            }

            // Rounded-square dark glass icon card
            val saveLogo = canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(logoRect, corner, corner, Path.Direction.CW)
            canvas.clipPath(clipPath)

            fillPaint.color = withAlpha(0xFF0A1024.toInt(), (255 * logoAlpha).toInt())
            canvas.drawRect(logoRect, fillPaint)

            logoBitmap?.let { bmp ->
                logoBitmapPaint.alpha = (255 * logoAlpha).toInt()
                canvas.drawBitmap(bmp, null, logoRect, logoBitmapPaint)
            }

            // Subtle glossy top highlight
            glassTopShader?.let { gt ->
                mat1.setScale(1f, logoRect.height() * 0.55f)
                mat1.postTranslate(0f, logoRect.top)
                gt.setLocalMatrix(mat1)
                fillPaint.shader = gt
                fillPaint.alpha = (210 * logoAlpha).toInt()
                canvas.drawRect(logoRect.left, logoRect.top, logoRect.right, logoRect.top + logoRect.height() * 0.55f, fillPaint)
                fillPaint.shader = null
            }
            canvas.restoreToCount(saveLogo)

            // Rotating multi-pass RGB neon rounded frame
            ringSweep?.let { sweep ->
                val pad = 4.5f * s * popScale
                ringRect.set(
                    logoRect.left - pad,
                    logoRect.top - pad,
                    logoRect.right + pad,
                    logoRect.bottom + pad
                )
                val ringCorner = corner + pad * 0.85f
                mat1.setRotate(t * 1050f)
                mat1.postTranslate(cx, cy)
                sweep.setLocalMatrix(mat1)
                strokePaint.shader = sweep

                strokePaint.strokeWidth = 14f * s
                strokePaint.alpha = (60 * logoAlpha).toInt()
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)

                strokePaint.strokeWidth = 6.2f * s
                strokePaint.alpha = (145 * logoAlpha).toInt()
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)

                strokePaint.strokeWidth = 2.5f * s
                strokePaint.alpha = (255 * logoAlpha).toInt()
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)

                // Hot white inner rim
                strokePaint.shader = null
                strokePaint.color = withAlpha(Color.WHITE, (175 * logoAlpha).toInt())
                strokePaint.strokeWidth = 1.0f * s
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)
            }
        }

        private fun drawBadgeShell(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            cardW: Float,
            cardH: Float,
            s: Float,
            alpha: Float,
            borderTint: Int
        ) {
            val rad = 14f * s
            badgeRect.set(cx - cardW * 0.5f, cy - cardH * 0.5f, cx + cardW * 0.5f, cy + cardH * 0.5f)

            // Dark glass fill
            fillPaint.shader = null
            fillPaint.color = withAlpha(0xFF0A1128.toInt(), (218 * alpha).toInt())
            canvas.drawRoundRect(badgeRect, rad, rad, fillPaint)

            // Top specular sheen
            glassTopShader?.let { gt ->
                val saveB = canvas.save()
                clipPath.reset()
                clipPath.addRoundRect(badgeRect, rad, rad, Path.Direction.CW)
                canvas.clipPath(clipPath)
                mat1.setScale(1f, cardH * 0.5f)
                mat1.postTranslate(0f, badgeRect.top)
                gt.setLocalMatrix(mat1)
                fillPaint.shader = gt
                fillPaint.alpha = (120 * alpha).toInt()
                canvas.drawRect(badgeRect.left, badgeRect.top, badgeRect.right, badgeRect.top + cardH * 0.5f, fillPaint)
                fillPaint.shader = null
                canvas.restoreToCount(saveB)
            }

            // Soft outer neon rim + crisp border
            strokePaint.shader = null
            strokePaint.strokeWidth = 3.2f * s
            strokePaint.color = withAlpha(borderTint, (42 * alpha).toInt())
            canvas.drawRoundRect(badgeRect, rad, rad, strokePaint)

            strokePaint.strokeWidth = 1.15f * s
            strokePaint.color = withAlpha(borderTint, (165 * alpha).toInt())
            canvas.drawRoundRect(badgeRect, rad, rad, strokePaint)
        }

        private fun drawBadgesRow(
            canvas: Canvas,
            centerX: Float,
            rowCy: Float,
            cardW: Float,
            cardH: Float,
            gap: Float,
            s: Float,
            t: Float,
            masterAlpha: Float
        ) {
            val step = cardW + gap
            val centers = floatArrayOf(centerX - step, centerX, centerX + step)
            val starts = floatArrayOf(0.20f, 0.23f, 0.26f)
            val tints = intArrayOf(0xFF7CA6FF.toInt(), 0xFF66E0FF.toInt(), 0xFFC07CFF.toInt())

            for (i in 0..2) {
                val bt = seg(t, starts[i], starts[i] + 0.09f)
                if (bt <= 0.005f) continue
                val eBack = easeOutBack(bt)
                val alpha = (easeOutCubic(bt) * masterAlpha).coerceIn(0f, 1f)
                val slideY = (1f - easeOutCubic(bt)) * 16f * s
                val bx = centers[i]
                val by = rowCy + slideY

                val saveC = canvas.save()
                canvas.scale(0.84f + 0.16f * eBack, 0.84f + 0.16f * eBack, bx, by)
                drawBadgeShell(canvas, bx, by, cardW, cardH, s, alpha, tints[i])

                when (i) {
                    0 -> {
                        // Badge 1: Gold 4K HDR
                        goldShader?.let { gs ->
                            mat1.setScale(1f, 24f * s)
                            mat1.postTranslate(0f, by - 23f * s)
                            gs.setLocalMatrix(mat1)
                            badgeBigPaint.shader = gs
                        }
                        badgeBigPaint.textSize = 23f * s
                        badgeBigPaint.alpha = (255 * alpha).toInt()
                        canvas.drawText("4K", bx, centeredTextY(by - 11f * s, badgeBigPaint), badgeBigPaint)
                        badgeBigPaint.shader = null

                        val pw = 48f * s
                        val ph = 16.5f * s
                        pillRect.set(bx - pw * 0.5f, by + 4f * s, bx + pw * 0.5f, by + 4f * s + ph)
                        goldShader?.let { gs ->
                            mat1.setScale(1f, ph)
                            mat1.postTranslate(0f, pillRect.top)
                            gs.setLocalMatrix(mat1)
                            fillPaint.shader = gs
                        }
                        fillPaint.alpha = (255 * alpha).toInt()
                        canvas.drawRoundRect(pillRect, 4.5f * s, 4.5f * s, fillPaint)
                        fillPaint.shader = null

                        hdrTextPaint.textSize = 11.5f * s
                        hdrTextPaint.alpha = (255 * alpha).toInt()
                        canvas.drawText("HDR", bx, centeredTextY(pillRect.centerY(), hdrTextPaint), hdrTextPaint)
                    }
                    1 -> {
                        // Badge 2: 300% Audio with live pulsing sound waves
                        val iconCy = by - 10f * s
                        val iconCx = bx - 5f * s
                        speakerPath.reset()
                        speakerPath.moveTo(iconCx - 9f * s, iconCy - 4.2f * s)
                        speakerPath.lineTo(iconCx - 3.5f * s, iconCy - 4.2f * s)
                        speakerPath.lineTo(iconCx + 3.5f * s, iconCy - 9.5f * s)
                        speakerPath.lineTo(iconCx + 3.5f * s, iconCy + 9.5f * s)
                        speakerPath.lineTo(iconCx - 3.5f * s, iconCy + 4.2f * s)
                        speakerPath.lineTo(iconCx - 9f * s, iconCy + 4.2f * s)
                        speakerPath.close()
                        fillPaint.shader = null
                        fillPaint.color = withAlpha(0xFFFFFFFF.toInt(), (245 * alpha).toInt())
                        canvas.drawPath(speakerPath, fillPaint)

                        val pulse1 = 0.55f + 0.45f * sin(t * 48f)
                        val pulse2 = 0.55f + 0.45f * sin(t * 48f - 1.1f)
                        strokePaint.shader = null
                        strokePaint.strokeWidth = 2.0f * s

                        val r1 = 6.5f * s
                        arcRect.set(iconCx + 3f * s - r1, iconCy - r1, iconCx + 3f * s + r1, iconCy + r1)
                        strokePaint.color = withAlpha(0xFF80F4FF.toInt(), (235 * alpha * pulse1).toInt())
                        canvas.drawArc(arcRect, -42f, 84f, false, strokePaint)

                        val r2 = 11.2f * s
                        arcRect.set(iconCx + 3f * s - r2, iconCy - r2, iconCx + 3f * s + r2, iconCy + r2)
                        strokePaint.color = withAlpha(0xFFFFFFFF.toInt(), (215 * alpha * pulse2).toInt())
                        canvas.drawArc(arcRect, -46f, 92f, false, strokePaint)

                        badgeSmallPaint.textSize = 10.8f * s
                        badgeSmallPaint.alpha = (245 * alpha).toInt()
                        canvas.drawText("300% Audio", bx, centeredTextY(by + 15.5f * s, badgeSmallPaint), badgeSmallPaint)
                    }
                    2 -> {
                        // Badge 3: RGB UI with live rotating rainbow ring
                        val rCx = bx
                        val rCy = by - 10.5f * s
                        val ringR = 11.2f * s
                        badgeRgbSweep?.let { rs ->
                            mat1.setRotate(t * 1240f)
                            mat1.postTranslate(rCx, rCy)
                            rs.setLocalMatrix(mat1)
                            strokePaint.shader = rs

                            strokePaint.strokeWidth = 8.5f * s
                            strokePaint.alpha = (72 * alpha).toInt()
                            canvas.drawCircle(rCx, rCy, ringR, strokePaint)

                            strokePaint.strokeWidth = 4.2f * s
                            strokePaint.alpha = (255 * alpha).toInt()
                            canvas.drawCircle(rCx, rCy, ringR, strokePaint)
                            strokePaint.shader = null
                        }
                        badgeSmallPaint.textSize = 11.2f * s
                        badgeSmallPaint.alpha = (245 * alpha).toInt()
                        canvas.drawText("RGB UI", bx, centeredTextY(by + 15.5f * s, badgeSmallPaint), badgeSmallPaint)
                    }
                }
                canvas.restoreToCount(saveC)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val t = progress
            val exitT = seg(t, 0.89f, 1.00f)
            val masterAlpha = (1f - easeOutCubic(exitT)).coerceIn(0f, 1f)
            if (masterAlpha <= 0.005f) return

            val isLand = w > h
            val s = if (isLand) minOf(w / 680f, h / 360f) else minOf(w / 360f, h / 680f)
            val cx = w * 0.5f
            val cy = h * 0.5f

            // 1. Deep navy-black backdrop
            bgPaint.shader = bgRadial
            bgPaint.alpha = (255 * masterAlpha).toInt()
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null

            // 2. Flowing top & bottom neon RGB energy waves
            val waveIn = easeOutCubic(seg(t, 0.00f, 0.11f)) * masterAlpha
            if (waveIn > 0.01f) {
                val flow = t * 11.5f
                val shift = t * w * 1.9f
                val topY = h * (if (isLand) 0.16f else 0.135f)
                val botY = h * (if (isLand) 0.86f else 0.885f)
                val amp = (if (isLand) 28f else 24f) * s

                // Secondary soft background waves
                drawNeonWave(canvas, w, topY + 14f * s, amp * 0.85f, 1.15f, -flow * 0.7f + 1.4f, s * 0.9f, waveIn * 0.55f, -shift * 0.6f)
                drawNeonWave(canvas, w, botY - 12f * s, amp * 0.85f, 1.25f, flow * 0.65f + 2.3f, s * 0.9f, waveIn * 0.55f, shift * 0.6f)

                // Primary bright hero waves
                drawNeonWave(canvas, w, topY, amp, 1.35f, flow, s, waveIn, shift)
                drawNeonWave(canvas, w, botY, amp, 1.45f, -flow * 0.9f + 0.8f, s, waveIn, -shift * 0.85f)
            }

            // 3. Subtle floating neon micro-sparks
            val sparkAlpha = easeOutCubic(seg(t, 0.05f, 0.16f)) * masterAlpha
            if (sparkAlpha > 0.01f) {
                fillPaint.shader = null
                for (sp in sparks) {
                    val px = sp.xFrac * w + sin(t * 9f * sp.speed + sp.phase) * 14f * s
                    val py = sp.yFrac * h - t * 38f * s * sp.speed
                    val twinkle = 0.45f + 0.55f * sin(t * 34f + sp.phase)
                    val a = sparkAlpha * twinkle
                    fillPaint.color = withAlpha(sp.color, (70 * a).toInt())
                    canvas.drawCircle(px, py, sp.radius * 2.8f, fillPaint)
                    fillPaint.color = withAlpha(Color.WHITE, (195 * a).toInt())
                    canvas.drawCircle(px, py, sp.radius * 0.75f, fillPaint)
                }
            }

            // 4. Layout anchors (Portrait vertical stack / Landscape widescreen banner)
            val logoCx: Float
            val logoCy: Float
            val logoHalf: Float
            val contentCx: Float
            val titleY: Float
            val beamW: Float
            val beamY: Float
            val subY: Float
            val badgeRowCy: Float
            val cardW: Float
            val cardH: Float
            val cardGap: Float

            if (isLand) {
                logoCx = cx - 178f * s
                logoCy = cy - 4f * s
                logoHalf = 68f * s
                contentCx = cx + 92f * s
                titleY = cy - 18f * s
                beamW = 340f * s
                beamY = titleY + 18f * s
                subY = beamY + 25f * s
                cardW = 98f * s
                cardH = 62f * s
                cardGap = 12f * s
                badgeRowCy = subY + 46f * s
            } else {
                logoCx = cx
                logoCy = h * 0.34f
                logoHalf = 58f * s
                contentCx = cx
                titleY = logoCy + 114f * s
                beamW = 286f * s
                beamY = titleY + 18f * s
                subY = beamY + 25f * s
                cardW = 96f * s
                cardH = 62f * s
                cardGap = 10f * s
                badgeRowCy = subY + 50f * s
            }

            // 5. Logo + Rotating Neon Frame + Floor Reflection
            drawLogoSection(canvas, logoCx, logoCy, logoHalf, s, t, exitT, masterAlpha)

            // 6. Metallic "Love Player" Title + Diagonal Shimmer Sweep
            val titleT = seg(t, 0.10f, 0.21f)
            if (titleT > 0.005f) {
                val eTitle = easeOutCubic(titleT)
                val titleAlpha = (eTitle * masterAlpha).coerceIn(0f, 1f)
                val slideY = (1f - eTitle) * 18f * s
                val ty = titleY + slideY

                val targetSize = (if (isLand) 54f else 43f) * s
                titlePaint.textSize = targetSize
                val maxW = if (isLand) w * 0.54f else w * 0.86f
                val measured = titlePaint.measureText("Love Player")
                if (measured > maxW && measured > 0f) {
                    titlePaint.textSize = targetSize * (maxW / measured)
                }
                titleGlowPaint.textSize = titlePaint.textSize
                titleSweepPaint.textSize = titlePaint.textSize

                // Soft cyan atmospheric text glow behind title
                titleGlowPaint.shader = null
                titleGlowPaint.style = Paint.Style.STROKE
                titleGlowPaint.strokeWidth = 5f * s
                titleGlowPaint.color = withAlpha(0xFF00E5FF.toInt(), (55 * titleAlpha).toInt())
                canvas.drawText("Love Player", contentCx, ty, titleGlowPaint)

                // Metallic silver-white vertical gradient fill
                titleMetalShader?.let { ms ->
                    mat1.setScale(1f, titlePaint.textSize)
                    mat1.postTranslate(0f, ty)
                    ms.setLocalMatrix(mat1)
                    titlePaint.shader = ms
                }
                titlePaint.alpha = (255 * titleAlpha).toInt()
                canvas.drawText("Love Player", contentCx, ty, titlePaint)
                titlePaint.shader = null

                // Animated diagonal light sweep across letters
                val sweep1 = seg(t, 0.22f, 0.44f)
                val sweep2 = seg(t, 0.56f, 0.78f)
                val sweepT = if (sweep2 > 0.005f) sweep2 else sweep1
                if (sweepT > 0.005f && sweepT < 0.995f) {
                    titleSweepShader?.let { sh ->
                        val tw = titlePaint.measureText("Love Player")
                        val sweepX = (contentCx - tw * 0.75f) + (tw * 1.5f) * easeOutCubic(sweepT)
                        mat2.setTranslate(sweepX, ty - titlePaint.textSize * 0.35f)
                        sh.setLocalMatrix(mat2)
                        titleSweepPaint.shader = sh
                        titleSweepPaint.alpha = (235 * masterAlpha).toInt()
                        canvas.drawText("Love Player", contentCx, ty, titleSweepPaint)
                        titleSweepPaint.shader = null
                    }
                }
            }

            // 7. Expanding Glowing RGB Light Beam Divider
            val beamT = seg(t, 0.14f, 0.25f)
            if (beamT > 0.005f) {
                val eBeam = easeOutCubic(beamT)
                val halfW = (beamW * 0.5f) * eBeam
                val beamAlpha = (eBeam * masterAlpha).coerceIn(0f, 1f)
                beamShader?.let { bs ->
                    mat1.setScale((halfW * 2f).coerceAtLeast(1f), 1f)
                    mat1.postTranslate(contentCx, beamY)
                    bs.setLocalMatrix(mat1)
                    strokePaint.shader = bs

                    strokePaint.strokeWidth = 10f * s
                    strokePaint.alpha = (75 * beamAlpha).toInt()
                    canvas.drawLine(contentCx - halfW, beamY, contentCx + halfW, beamY, strokePaint)

                    strokePaint.strokeWidth = 2.6f * s
                    strokePaint.alpha = (245 * beamAlpha).toInt()
                    canvas.drawLine(contentCx - halfW, beamY, contentCx + halfW, beamY, strokePaint)
                    strokePaint.shader = null
                }

                // Bright flare traveling along beam
                val flareX = contentCx - halfW + (halfW * 2f) * ((t * 3.8f) % 1f)
                fillPaint.shader = null
                fillPaint.color = withAlpha(Color.WHITE, (180 * beamAlpha).toInt())
                canvas.drawOval(flareX - 18f * s, beamY - 2.2f * s, flareX + 18f * s, beamY + 2.2f * s, fillPaint)
            }

            // 8. Feature Subtitle: ULTRA HD 4K • 300% BOOST • OFFLINE AI
            val subT = seg(t, 0.17f, 0.27f)
            if (subT > 0.005f) {
                val eSub = easeOutCubic(subT)
                val subAlpha = (eSub * masterAlpha).coerceIn(0f, 1f)
                val subText = "ULTRA HD 4K  \u2022  300% BOOST  \u2022  OFFLINE AI"
                val targetSub = (if (isLand) 12.2f else 10.6f) * s
                subPaint.textSize = targetSub
                val maxSubW = if (isLand) w * 0.56f else w * 0.90f
                val subW = subPaint.measureText(subText)
                if (subW > maxSubW && subW > 0f) {
                    subPaint.textSize = targetSub * (maxSubW / subW)
                }
                subPaint.alpha = (232 * subAlpha).toInt()
                canvas.drawText(subText, contentCx, subY + (1f - eSub) * 10f * s, subPaint)
            }

            // 9. Three Animated Feature Badges (4K HDR, 300% Audio, RGB UI)
            drawBadgesRow(canvas, contentCx, badgeRowCy, cardW, cardH, cardGap, s, t, masterAlpha)
        }
    }
}
