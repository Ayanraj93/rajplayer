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
    private const val VIEW_TAG = "lp_cold_launch_splash_v3"

    // Cold start par hi dikhega (app fresh open / swipe-kill ke baad).
    @Volatile
    private var shownInProcess = false
    @Volatile
    var isShowing: Boolean = false
        private set
    private var afterDismissAction: (() -> Unit)? = null

    fun runAfterDismiss(action: () -> Unit) {
        if (!isShowing) {
            action()
        } else {
            afterDismissAction = action
        }
    }

    private fun notifySplashFinished() {
        isShowing = false
        val cb = afterDismissAction
        afterDismissAction = null
        cb?.invoke()
    }

    fun showIfColdStart(activity: Activity) {
        if (shownInProcess || activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        shownInProcess = true
        isShowing = true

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
            val color: Int,
            val isDiamond: Boolean
        )

        private val d = ctx.resources.displayMetrics.density
        private val bgDeep = Color.parseColor("#030612")
        private val isProUser: Boolean = try {
            ProManager.isPaidPro(ctx)
        } catch (_: Throwable) {
            false
        }

        private val waveColors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF2962FF.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1774.toInt(),
            0xFF00E5FF.toInt(),
            0xFF00E676.toInt(),
            0xFF00E5FF.toInt()
        )
        private val ringColors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF3D5AFE.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1774.toInt(),
            0xFFFFAB00.toInt(),
            0xFF00E676.toInt(),
            0xFF00E5FF.toInt()
        )
        private val counterRingColors = intArrayOf(
            Color.TRANSPARENT,
            0xFF00E5FF.toInt(),
            Color.TRANSPARENT,
            0xFFFF1774.toInt(),
            Color.TRANSPARENT,
            0xFF7C4DFF.toInt(),
            Color.TRANSPARENT
        )
        private val beamColors = intArrayOf(
            Color.TRANSPARENT,
            0xFF00E5FF.toInt(),
            0xFF536DFE.toInt(),
            0xFFFF1774.toInt(),
            0xFF00E676.toInt(),
            Color.TRANSPARENT
        )
        private val progColors = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF536DFE.toInt(),
            0xFFD500F9.toInt(),
            0xFFFF1774.toInt(),
            0xFF00E676.toInt()
        )

        private val sparks = ArrayList<Spark>(30)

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

        private val topPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.16f
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.03f
        }
        private val titleGlowPaint = Paint(titlePaint)
        private val titleSweepPaint = Paint(titlePaint)
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE8F4FF.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.15f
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
            letterSpacing = 0.07f
        }
        private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB8D4F5.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.18f
        }

        private val wavePath = Path()
        private val clipPath = Path()
        private val speakerPath = Path()
        private val diamondPath = Path()
        private val logoRect = RectF()
        private val ringRect = RectF()
        private val outerRingRect = RectF()
        private val reflRect = RectF()
        private val badgeRect = RectF()
        private val pillRect = RectF()
        private val arcRect = RectF()
        private val progTrackRect = RectF()
        private val progFillRect = RectF()

        private val mat1 = Matrix()
        private val mat2 = Matrix()

        private var bgRadial: RadialGradient? = null
        private var auroraCyan: RadialGradient? = null
        private var auroraViolet: RadialGradient? = null
        private var vignetteShader: RadialGradient? = null
        private var waveShader: LinearGradient? = null
        private var ringSweep: SweepGradient? = null
        private var counterRingSweep: SweepGradient? = null
        private var badgeRgbSweep: SweepGradient? = null
        private var beamShader: LinearGradient? = null
        private var progShader: LinearGradient? = null
        private var titleMetalShader: LinearGradient? = null
        private var titleSweepShader: LinearGradient? = null
        private var iconSheenShader: LinearGradient? = null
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
            val rnd = java.util.Random(2027)
            val palette = intArrayOf(
                0xFF00E5FF.toInt(),
                0xFFFF1774.toInt(),
                0xFFD500F9.toInt(),
                0xFF00E676.toInt(),
                0xFF40C4FF.toInt(),
                0xFFFFD740.toInt()
            )
            for (i in 0 until 30) {
                sparks.add(
                    Spark(
                        xFrac = rnd.nextFloat(),
                        yFrac = rnd.nextFloat(),
                        radius = (1.1f + rnd.nextFloat() * 1.9f) * d,
                        speed = 0.35f + rnd.nextFloat() * 1.15f,
                        phase = rnd.nextFloat() * 6.283f,
                        color = palette[i % palette.size],
                        isDiamond = (i % 3 == 0)
                    )
                )
            }
            logoBitmap = loadLogoBitmap(ctx, (164f * d).toInt().coerceIn(224, 512))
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
            val cy = hf * 0.44f

            bgRadial = RadialGradient(
                cx, cy, maxOf(wf, hf) * 0.78f,
                intArrayOf(0xFF101E46.toInt(), 0xFF070C1F.toInt(), bgDeep),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            auroraCyan = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x4000E5FF.toInt(), 0x182962FF.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            auroraViolet = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x3CD500F9.toInt(), 0x1AFF1774.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP
            )
            vignetteShader = RadialGradient(
                cx, hf * 0.5f, maxOf(wf, hf) * 0.68f,
                intArrayOf(Color.TRANSPARENT, 0x2602040D.toInt(), 0x9902040B.toInt()),
                floatArrayOf(0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            waveShader = LinearGradient(
                0f, 0f, wf, 0f,
                waveColors, null,
                Shader.TileMode.MIRROR
            )
            ringSweep = SweepGradient(0f, 0f, ringColors, null)
            counterRingSweep = SweepGradient(0f, 0f, counterRingColors, null)
            badgeRgbSweep = SweepGradient(0f, 0f, ringColors, null)
            beamShader = LinearGradient(
                -0.5f, 0f, 0.5f, 0f,
                beamColors,
                floatArrayOf(0f, 0.20f, 0.42f, 0.64f, 0.84f, 1f),
                Shader.TileMode.CLAMP
            )
            progShader = LinearGradient(
                0f, 0f, 1f, 0f,
                progColors, null,
                Shader.TileMode.CLAMP
            )
            titleMetalShader = LinearGradient(
                0f, -1f, 0f, 0.22f,
                intArrayOf(0xFFFFFFFF.toInt(), 0xFFEAF3FF.toInt(), 0xFFA2BAE3.toInt()),
                floatArrayOf(0f, 0.54f, 1f),
                Shader.TileMode.CLAMP
            )
            titleSweepShader = LinearGradient(
                -95f * d, -22f * d, 95f * d, 26f * d,
                intArrayOf(
                    Color.TRANSPARENT,
                    0x55B8F6FF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0x55FFD54F.toInt(),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.28f, 0.50f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            iconSheenShader = LinearGradient(
                -40f * d, -40f * d, 40f * d, 40f * d,
                intArrayOf(Color.TRANSPARENT, 0x35FFFFFF.toInt(), 0x85FFFFFF.toInt(), 0x35FFFFFF.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
            goldShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0xFFFFF5B0.toInt(), 0xFFFFC400.toInt(), 0xFFFF8F00.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            auraShader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x7800E5FF.toInt(), 0x4BD500F9.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            reflGlowShader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(0x8CFF1766.toInt(), 0x5800E5FF.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            reflMaskShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0x38050918.toInt(), 0xE6040714.toInt(), bgDeep),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            glassTopShader = LinearGradient(
                0f, 0f, 0f, 1f,
                intArrayOf(0x4AFFFFFF.toInt(), 0x12FFFFFF.toInt(), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        fun startAnimation() {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 5200L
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
            notifySplashFinished()
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            logoBitmap?.let { if (!it.isRecycled) it.recycle() }
            logoBitmap = null
            notifySplashFinished()
            super.onDetachedFromWindow()
        }

        private fun seg(t: Float, start: Float, end: Float): Float =
            ((t - start) / (end - start)).coerceIn(0f, 1f)

        private fun easeOutCubic(x: Float): Float = 1f - (1f - x).pow(3)

        private fun easeOutBack(x: Float): Float {
            val c1 = 1.62f
            val c3 = c1 + 1f
            return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2)
        }

        private fun withAlpha(color: Int, a: Int): Int =
            (a.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

        private fun centeredTextY(cy: Float, p: Paint): Float {
            val fm = p.fontMetrics
            return cy - (fm.ascent + fm.descent) * 0.5f
        }

        private fun drawDiamondStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, alpha: Float) {
            fillPaint.shader = null
            fillPaint.color = withAlpha(color, (85 * alpha).toInt())
            canvas.drawCircle(cx, cy, r * 1.6f, fillPaint)

            diamondPath.reset()
            diamondPath.moveTo(cx, cy - r * 1.85f)
            diamondPath.quadTo(cx, cy, cx + r * 1.85f, cy)
            diamondPath.quadTo(cx, cy, cx, cy + r * 1.85f)
            diamondPath.quadTo(cx, cy, cx - r * 1.85f, cy)
            diamondPath.quadTo(cx, cy, cx, cy - r * 1.85f)
            diamondPath.close()

            fillPaint.color = withAlpha(Color.WHITE, (225 * alpha).toInt())
            canvas.drawPath(diamondPath, fillPaint)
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
            val steps = 20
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

            wavePaint.strokeWidth = 26f * scale
            wavePaint.alpha = (28 * alpha).toInt()
            canvas.drawPath(wavePath, wavePaint)

            wavePaint.strokeWidth = 9.5f * scale
            wavePaint.alpha = (84 * alpha).toInt()
            canvas.drawPath(wavePath, wavePaint)

            wavePaint.strokeWidth = 2.8f * scale
            wavePaint.alpha = (220 * alpha).toInt()
            canvas.drawPath(wavePath, wavePaint)

            waveCorePaint.strokeWidth = 1.1f * scale
            waveCorePaint.alpha = (150 * alpha).toInt()
            canvas.drawPath(wavePath, waveCorePaint)
        }

        private fun drawTopCapsule(canvas: Canvas, cx: Float, cy: Float, s: Float, t: Float, masterAlpha: Float) {
            val pt = seg(t, 0.06f, 0.18f)
            if (pt <= 0.005f) return
            val e = easeOutCubic(pt)
            val a = (e * masterAlpha).coerceIn(0f, 1f)
            val y = cy - (1f - e) * 10f * s
            val label = if (isProUser) "\u2605  VIP PRO EDITION" else "\u2726  MEDIA3 CINEMA ENGINE"
            topPillPaint.textSize = 9.6f * s
            val tw = topPillPaint.measureText(label)
            val pw = tw + 26f * s
            val ph = 22f * s
            pillRect.set(cx - pw * 0.5f, y - ph * 0.5f, cx + pw * 0.5f, y + ph * 0.5f)
            val rad = ph * 0.5f

            fillPaint.shader = null
            fillPaint.color = withAlpha(if (isProUser) 0xFF241B08.toInt() else 0xFF0C152E.toInt(), (205 * a).toInt())
            canvas.drawRoundRect(pillRect, rad, rad, fillPaint)

            strokePaint.shader = null
            strokePaint.strokeWidth = 1.15f * s
            strokePaint.color = withAlpha(if (isProUser) 0xFFFFC400.toInt() else 0xFF38BDF8.toInt(), (180 * a).toInt())
            canvas.drawRoundRect(pillRect, rad, rad, strokePaint)

            topPillPaint.color = withAlpha(if (isProUser) 0xFFFFE57F.toInt() else 0xFFBAE6FD.toInt(), (245 * a).toInt())
            canvas.drawText(label, cx, centeredTextY(y, topPillPaint), topPillPaint)
        }

        private fun drawLogoSection(
            canvas: Canvas,
            cx: Float,
            baseCy: Float,
            baseHalf: Float,
            s: Float,
            t: Float,
            exitT: Float,
            masterAlpha: Float
        ) {
            val popT = seg(t, 0.02f, 0.14f)
            if (popT <= 0.005f) return

            val floatY = sin(t * 10.5f) * 3.8f * s
            val cy = baseCy + floatY
            val breathe = 1f + 0.015f * sin(t * 14f)
            val popScale = easeOutBack(popT) * breathe * (1f + 0.05f * easeOutCubic(exitT))
            val logoAlpha = (easeOutCubic(seg(t, 0.02f, 0.09f)) * masterAlpha).coerceIn(0f, 1f)
            val half = baseHalf * popScale
            val corner = half * 0.44f
            logoRect.set(cx - half, cy - half, cx + half, cy + half)

            // Ambient RGB aura behind card
            auraShader?.let { aura ->
                val auraR = half * 2.35f
                mat1.setScale(auraR, auraR)
                mat1.postTranslate(cx, cy)
                aura.setLocalMatrix(mat1)
                fillPaint.shader = aura
                fillPaint.alpha = (235 * logoAlpha).toInt()
                canvas.drawCircle(cx, cy, auraR, fillPaint)
                fillPaint.shader = null
            }

            // Outer counter-rotating subtle orbital halo + 2 glowing comets
            counterRingSweep?.let { cs ->
                val orbitR = half * 1.46f
                outerRingRect.set(cx - orbitR, cy - orbitR, cx + orbitR, cy + orbitR)
                mat1.setRotate(-t * 420f)
                mat1.postTranslate(cx, cy)
                cs.setLocalMatrix(mat1)
                strokePaint.shader = cs
                strokePaint.strokeWidth = 2.0f * s
                strokePaint.alpha = (155 * logoAlpha).toInt()
                canvas.drawOval(outerRingRect, strokePaint)
                strokePaint.shader = null

                val ang1 = (-t * 420f) * (PI.toFloat() / 180f)
                val ang2 = ang1 + PI.toFloat()
                drawDiamondStar(canvas, cx + cos(ang1) * orbitR, cy + sin(ang1) * orbitR, 2.2f * s, 0xFF00E5FF.toInt(), logoAlpha * 0.9f)
                drawDiamondStar(canvas, cx + cos(ang2) * orbitR, cy + sin(ang2) * orbitR, 2.0f * s, 0xFFFF1774.toInt(), logoAlpha * 0.9f)
            }

            // Glossy obsidian floor reflection beneath neon card
            val reflGap = 6f * s
            val reflH = half * 0.56f
            reflRect.set(logoRect.left, logoRect.bottom + reflGap, logoRect.right, logoRect.bottom + reflGap + reflH)
            reflGlowShader?.let { rg ->
                mat1.setScale(half * 1.25f, reflH * 0.9f)
                mat1.postTranslate(cx, reflRect.top + reflH * 0.36f)
                rg.setLocalMatrix(mat1)
                fillPaint.shader = rg
                fillPaint.alpha = (155 * logoAlpha).toInt()
                canvas.drawOval(
                    cx - half * 1.25f,
                    reflRect.top - reflH * 0.16f,
                    cx + half * 1.25f,
                    reflRect.bottom + reflH * 0.16f,
                    fillPaint
                )
                fillPaint.shader = null
            }
            logoBitmap?.let { bmp ->
                val saveRefl = canvas.save()
                canvas.clipRect(reflRect)
                canvas.translate(0f, logoRect.bottom + reflRect.top)
                canvas.scale(1f, -0.44f, cx, 0f)
                logoBitmapPaint.alpha = (68 * logoAlpha).toInt()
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

            fillPaint.shader = null
            fillPaint.color = withAlpha(0xFF0A1024.toInt(), (255 * logoAlpha).toInt())
            canvas.drawRect(logoRect, fillPaint)

            logoBitmap?.let { bmp ->
                logoBitmapPaint.alpha = (255 * logoAlpha).toInt()
                canvas.drawBitmap(bmp, null, logoRect, logoBitmapPaint)
            }

            // Glossy top glass bevel
            glassTopShader?.let { gt ->
                mat1.setScale(1f, logoRect.height() * 0.55f)
                mat1.postTranslate(0f, logoRect.top)
                gt.setLocalMatrix(mat1)
                fillPaint.shader = gt
                fillPaint.alpha = (195 * logoAlpha).toInt()
                canvas.drawRect(logoRect.left, logoRect.top, logoRect.right, logoRect.top + logoRect.height() * 0.55f, fillPaint)
                fillPaint.shader = null
            }

            // Animated diagonal glass sheen sweeping across the icon
            val sheenT = seg(t, 0.16f, 0.38f).let { s1 ->
                val s2 = seg(t, 0.54f, 0.76f)
                if (s2 > 0.005f) s2 else s1
            }
            if (sheenT > 0.005f && sheenT < 0.995f) {
                iconSheenShader?.let { ish ->
                    val span = half * 4.2f
                    val off = -span * 0.5f + span * easeOutCubic(sheenT)
                    mat2.setTranslate(cx + off, cy + off * 0.45f)
                    ish.setLocalMatrix(mat2)
                    fillPaint.shader = ish
                    fillPaint.alpha = (220 * logoAlpha).toInt()
                    canvas.drawRect(logoRect, fillPaint)
                    fillPaint.shader = null
                }
            }
            canvas.restoreToCount(saveLogo)

            // Primary rotating multi-pass RGB neon rounded frame
            ringSweep?.let { sweep ->
                val pad = 4.6f * s * popScale
                ringRect.set(
                    logoRect.left - pad,
                    logoRect.top - pad,
                    logoRect.right + pad,
                    logoRect.bottom + pad
                )
                val ringCorner = corner + pad * 0.85f
                mat1.setRotate(t * 1080f)
                mat1.postTranslate(cx, cy)
                sweep.setLocalMatrix(mat1)
                strokePaint.shader = sweep

                strokePaint.strokeWidth = 15f * s
                strokePaint.alpha = (62 * logoAlpha).toInt()
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)

                strokePaint.strokeWidth = 6.2f * s
                strokePaint.alpha = (150 * logoAlpha).toInt()
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)

                strokePaint.strokeWidth = 2.6f * s
                strokePaint.alpha = (255 * logoAlpha).toInt()
                canvas.drawRoundRect(ringRect, ringCorner, ringCorner, strokePaint)

                strokePaint.shader = null
                strokePaint.color = withAlpha(Color.WHITE, (185 * logoAlpha).toInt())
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

            fillPaint.shader = null
            fillPaint.color = withAlpha(0xFF0A122C.toInt(), (224 * alpha).toInt())
            canvas.drawRoundRect(badgeRect, rad, rad, fillPaint)

            glassTopShader?.let { gt ->
                val saveB = canvas.save()
                clipPath.reset()
                clipPath.addRoundRect(badgeRect, rad, rad, Path.Direction.CW)
                canvas.clipPath(clipPath)
                mat1.setScale(1f, cardH * 0.52f)
                mat1.postTranslate(0f, badgeRect.top)
                gt.setLocalMatrix(mat1)
                fillPaint.shader = gt
                fillPaint.alpha = (128 * alpha).toInt()
                canvas.drawRect(badgeRect.left, badgeRect.top, badgeRect.right, badgeRect.top + cardH * 0.52f, fillPaint)
                fillPaint.shader = null
                canvas.restoreToCount(saveB)
            }

            strokePaint.shader = null
            strokePaint.strokeWidth = 3.4f * s
            strokePaint.color = withAlpha(borderTint, (46 * alpha).toInt())
            canvas.drawRoundRect(badgeRect, rad, rad, strokePaint)

            strokePaint.strokeWidth = 1.2f * s
            strokePaint.color = withAlpha(borderTint, (185 * alpha).toInt())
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
            val starts = floatArrayOf(0.19f, 0.22f, 0.25f)
            val tints = intArrayOf(0xFFFFC400.toInt(), 0xFF00E5FF.toInt(), 0xFFD500F9.toInt())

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
                        goldShader?.let { gs ->
                            mat1.setScale(1f, 24f * s)
                            mat1.postTranslate(0f, by - 23f * s)
                            gs.setLocalMatrix(mat1)
                            badgeBigPaint.shader = gs
                        }
                        badgeBigPaint.textSize = 22.5f * s
                        badgeBigPaint.alpha = (255 * alpha).toInt()
                        canvas.drawText("4K", bx, centeredTextY(by - 11f * s, badgeBigPaint), badgeBigPaint)
                        badgeBigPaint.shader = null

                        val pw = 52f * s
                        val ph = 16.5f * s
                        pillRect.set(bx - pw * 0.5f, by + 4f * s, bx + pw * 0.5f, by + 4f * s + ph)
                        goldShader?.let { gs ->
                            mat1.setScale(1f, ph)
                            mat1.postTranslate(0f, pillRect.top)
                            gs.setLocalMatrix(mat1)
                            fillPaint.shader = gs
                        }
                        fillPaint.alpha = (255 * alpha).toInt()
                        canvas.drawRoundRect(pillRect, 5f * s, 5f * s, fillPaint)
                        fillPaint.shader = null

                        hdrTextPaint.textSize = 11f * s
                        hdrTextPaint.alpha = (255 * alpha).toInt()
                        canvas.drawText("HDR+", bx, centeredTextY(pillRect.centerY(), hdrTextPaint), hdrTextPaint)
                    }
                    1 -> {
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

                        val pulse1 = 0.50f + 0.50f * sin(t * 48f)
                        val pulse2 = 0.50f + 0.50f * sin(t * 48f - 1.1f)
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

                        badgeSmallPaint.textSize = 10.6f * s
                        badgeSmallPaint.alpha = (245 * alpha).toInt()
                        canvas.drawText("300% Audio", bx, centeredTextY(by + 15.5f * s, badgeSmallPaint), badgeSmallPaint)
                    }
                    2 -> {
                        val rCx = bx
                        val rCy = by - 10.5f * s
                        val ringR = 11.2f * s
                        badgeRgbSweep?.let { rs ->
                            mat1.setRotate(t * 1240f)
                            mat1.postTranslate(rCx, rCy)
                            rs.setLocalMatrix(mat1)
                            strokePaint.shader = rs

                            strokePaint.strokeWidth = 8.5f * s
                            strokePaint.alpha = (75 * alpha).toInt()
                            canvas.drawCircle(rCx, rCy, ringR, strokePaint)

                            strokePaint.strokeWidth = 4.2f * s
                            strokePaint.alpha = (255 * alpha).toInt()
                            canvas.drawCircle(rCx, rCy, ringR, strokePaint)
                            strokePaint.shader = null
                        }
                        badgeSmallPaint.textSize = 10.8f * s
                        badgeSmallPaint.alpha = (245 * alpha).toInt()
                        canvas.drawText("RGB Neon", bx, centeredTextY(by + 15.5f * s, badgeSmallPaint), badgeSmallPaint)
                    }
                }
                canvas.restoreToCount(saveC)
            }
        }

        private fun drawProgressCapsule(canvas: Canvas, cx: Float, y: Float, barW: Float, s: Float, t: Float, masterAlpha: Float) {
            val pt = seg(t, 0.14f, 0.24f)
            if (pt <= 0.005f) return
            val a = (easeOutCubic(pt) * masterAlpha).coerceIn(0f, 1f)
            val fillFrac = easeOutCubic(seg(t, 0.04f, 0.88f))
            val barH = 4.2f * s
            val rad = barH * 0.5f
            val left = cx - barW * 0.5f
            val right = cx + barW * 0.5f

            // Track
            progTrackRect.set(left, y - rad, right, y + rad)
            fillPaint.shader = null
            fillPaint.color = withAlpha(0xFF1A284A.toInt(), (190 * a).toInt())
            canvas.drawRoundRect(progTrackRect, rad, rad, fillPaint)

            // Active neon gradient fill
            val curW = (barW * fillFrac).coerceAtLeast(barH)
            progFillRect.set(left, y - rad, left + curW, y + rad)
            progShader?.let { ps ->
                mat1.setScale(barW.coerceAtLeast(1f), 1f)
                mat1.postTranslate(left, y)
                ps.setLocalMatrix(mat1)
                fillPaint.shader = ps
                fillPaint.alpha = (255 * a).toInt()
                canvas.drawRoundRect(progFillRect, rad, rad, fillPaint)
                fillPaint.shader = null
            }

            // Glowing comet tip
            val tipX = left + curW
            fillPaint.color = withAlpha(0xFF00E5FF.toInt(), (95 * a).toInt())
            canvas.drawCircle(tipX, y, 6.2f * s, fillPaint)
            fillPaint.color = withAlpha(Color.WHITE, (240 * a).toInt())
            canvas.drawCircle(tipX, y, 2.2f * s, fillPaint)

            // Phase caption
            val phaseTxt = when {
                t < 0.36f -> "INITIALIZING MEDIA3 ENGINE"
                t < 0.72f -> "LOADING 4K HDR & AUDIO FX"
                else -> "READY"
            }
            statusPaint.textSize = 8.8f * s
            statusPaint.alpha = (185 * a).toInt()
            canvas.drawText(phaseTxt, cx, y + 17f * s, statusPaint)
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

            val saveExit = canvas.save()
            if (exitT > 0.005f) {
                val exitScale = 1f + 0.06f * easeOutCubic(exitT)
                canvas.scale(exitScale, exitScale, cx, cy)
            }

            // 1. Deep cinema backdrop
            bgPaint.shader = bgRadial
            bgPaint.alpha = (255 * masterAlpha).toInt()
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null

            // 1b. Slowly drifting dual aurora nebula clouds
            val aR = maxOf(w, h) * 0.44f
            auroraCyan?.let { ac ->
                val ax = w * (0.20f + 0.08f * sin(t * 5.2f))
                val ay = h * (0.24f + 0.06f * cos(t * 4.6f))
                mat1.setScale(aR, aR)
                mat1.postTranslate(ax, ay)
                ac.setLocalMatrix(mat1)
                fillPaint.shader = ac
                fillPaint.alpha = (210 * masterAlpha).toInt()
                canvas.drawCircle(ax, ay, aR, fillPaint)
                fillPaint.shader = null
            }
            auroraViolet?.let { av ->
                val vx = w * (0.82f + 0.07f * cos(t * 4.8f))
                val vy = h * (0.72f + 0.06f * sin(t * 5.0f))
                mat1.setScale(aR, aR)
                mat1.postTranslate(vx, vy)
                av.setLocalMatrix(mat1)
                fillPaint.shader = av
                fillPaint.alpha = (210 * masterAlpha).toInt()
                canvas.drawCircle(vx, vy, aR, fillPaint)
                fillPaint.shader = null
            }

            // 2. Flowing top & bottom neon RGB energy waves
            val waveIn = easeOutCubic(seg(t, 0.00f, 0.11f)) * masterAlpha
            if (waveIn > 0.01f) {
                val flow = t * 11.2f
                val shift = t * w * 1.85f
                val topY = h * (if (isLand) 0.14f else 0.115f)
                val botY = h * (if (isLand) 0.88f else 0.905f)
                val amp = (if (isLand) 24f else 21f) * s

                drawNeonWave(canvas, w, topY + 12f * s, amp * 0.82f, 1.15f, -flow * 0.7f + 1.4f, s * 0.88f, waveIn * 0.50f, -shift * 0.6f)
                drawNeonWave(canvas, w, botY - 10f * s, amp * 0.82f, 1.25f, flow * 0.65f + 2.3f, s * 0.88f, waveIn * 0.50f, shift * 0.6f)
                drawNeonWave(canvas, w, topY, amp, 1.35f, flow, s, waveIn * 0.92f, shift)
                drawNeonWave(canvas, w, botY, amp, 1.45f, -flow * 0.9f + 0.8f, s, waveIn * 0.92f, -shift * 0.85f)
            }

            // 3. Floating diamond starfield & micro-bokeh sparks
            val sparkAlpha = easeOutCubic(seg(t, 0.04f, 0.15f)) * masterAlpha
            if (sparkAlpha > 0.01f) {
                for (sp in sparks) {
                    val px = sp.xFrac * w + sin(t * 8.5f * sp.speed + sp.phase) * 14f * s
                    val py = sp.yFrac * h - t * 34f * s * sp.speed
                    val twinkle = 0.35f + 0.65f * sin(t * 32f + sp.phase)
                    val a = sparkAlpha * twinkle
                    if (sp.isDiamond) {
                        drawDiamondStar(canvas, px, py, sp.radius * 1.15f, sp.color, a)
                    } else {
                        fillPaint.shader = null
                        fillPaint.color = withAlpha(sp.color, (72 * a).toInt())
                        canvas.drawCircle(px, py, sp.radius * 2.6f, fillPaint)
                        fillPaint.color = withAlpha(Color.WHITE, (195 * a).toInt())
                        canvas.drawCircle(px, py, sp.radius * 0.72f, fillPaint)
                    }
                }
            }

            // 4. Layout anchors
            val pillCy: Float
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
            val progY: Float
            val progW: Float

            if (isLand) {
                logoCx = cx - 182f * s
                logoCy = cy - 6f * s
                logoHalf = 66f * s
                contentCx = cx + 92f * s
                pillCy = cy - 72f * s
                titleY = cy - 16f * s
                beamW = 340f * s
                beamY = titleY + 18f * s
                subY = beamY + 24f * s
                cardW = 98f * s
                cardH = 60f * s
                cardGap = 12f * s
                badgeRowCy = subY + 46f * s
                progY = h * 0.855f
                progW = 240f * s
            } else {
                logoCx = cx
                pillCy = h * 0.21f
                logoCy = h * 0.345f
                logoHalf = 58f * s
                contentCx = cx
                titleY = logoCy + 118f * s
                beamW = 286f * s
                beamY = titleY + 18f * s
                subY = beamY + 24f * s
                cardW = 96f * s
                cardH = 60f * s
                cardGap = 10f * s
                badgeRowCy = subY + 48f * s
                progY = h * 0.825f
                progW = 216f * s
            }

            // 5. Top status capsule + Hero Logo + Dual Halos + Reflection
            drawTopCapsule(canvas, if (isLand) contentCx else cx, pillCy, s, t, masterAlpha)
            drawLogoSection(canvas, logoCx, logoCy, logoHalf, s, t, exitT, masterAlpha)

            // 6. Metallic "Love Player" Title + Liquid Chrome Sweep
            val titleT = seg(t, 0.09f, 0.20f)
            if (titleT > 0.005f) {
                val eTitle = easeOutCubic(titleT)
                val titleAlpha = (eTitle * masterAlpha).coerceIn(0f, 1f)
                val slideY = (1f - eTitle) * 18f * s
                val ty = titleY + slideY

                val targetSize = (if (isLand) 52f else 43f) * s
                titlePaint.textSize = targetSize
                val maxW = if (isLand) w * 0.54f else w * 0.86f
                val measured = titlePaint.measureText("Love Player")
                if (measured > maxW && measured > 0f) {
                    titlePaint.textSize = targetSize * (maxW / measured)
                }
                titleGlowPaint.textSize = titlePaint.textSize
                titleSweepPaint.textSize = titlePaint.textSize

                titleGlowPaint.shader = null
                titleGlowPaint.style = Paint.Style.STROKE
                titleGlowPaint.strokeWidth = 5.5f * s
                titleGlowPaint.color = withAlpha(0xFF00E5FF.toInt(), (58 * titleAlpha).toInt())
                canvas.drawText("Love Player", contentCx, ty, titleGlowPaint)

                titleMetalShader?.let { ms ->
                    mat1.setScale(1f, titlePaint.textSize)
                    mat1.postTranslate(0f, ty)
                    ms.setLocalMatrix(mat1)
                    titlePaint.shader = ms
                }
                titlePaint.alpha = (255 * titleAlpha).toInt()
                canvas.drawText("Love Player", contentCx, ty, titlePaint)
                titlePaint.shader = null

                val sweep1 = seg(t, 0.20f, 0.42f)
                val sweep2 = seg(t, 0.55f, 0.77f)
                val sweepT = if (sweep2 > 0.005f) sweep2 else sweep1
                if (sweepT > 0.005f && sweepT < 0.995f) {
                    titleSweepShader?.let { sh ->
                        val tw = titlePaint.measureText("Love Player")
                        val sweepX = (contentCx - tw * 0.75f) + (tw * 1.5f) * easeOutCubic(sweepT)
                        mat2.setTranslate(sweepX, ty - titlePaint.textSize * 0.35f)
                        sh.setLocalMatrix(mat2)
                        titleSweepPaint.shader = sh
                        titleSweepPaint.alpha = (240 * masterAlpha).toInt()
                        canvas.drawText("Love Player", contentCx, ty, titleSweepPaint)
                        titleSweepPaint.shader = null
                    }
                }
            }

            // 7. Expanding Glowing RGB Light Beam Divider + Twin Counter Flares
            val beamT = seg(t, 0.13f, 0.24f)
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

                val p1 = (t * 3.6f) % 1f
                val flare1 = contentCx - halfW + (halfW * 2f) * p1
                val flare2 = contentCx + halfW - (halfW * 2f) * p1
                fillPaint.shader = null
                fillPaint.color = withAlpha(Color.WHITE, (185 * beamAlpha).toInt())
                canvas.drawOval(flare1 - 18f * s, beamY - 2.2f * s, flare1 + 18f * s, beamY + 2.2f * s, fillPaint)
                fillPaint.color = withAlpha(0xFF00E5FF.toInt(), (140 * beamAlpha).toInt())
                canvas.drawOval(flare2 - 14f * s, beamY - 2.0f * s, flare2 + 14f * s, beamY + 2.0f * s, fillPaint)
            }

            // 8. Feature Subtitle
            val subT = seg(t, 0.16f, 0.26f)
            if (subT > 0.005f) {
                val eSub = easeOutCubic(subT)
                val subAlpha = (eSub * masterAlpha).coerceIn(0f, 1f)
                val subText = "ULTRA HD 4K  \u2022  AV1 HDR+  \u2022  OFFLINE AI"
                val targetSub = (if (isLand) 12.2f else 10.6f) * s
                subPaint.textSize = targetSub
                val maxSubW = if (isLand) w * 0.56f else w * 0.90f
                val subW = subPaint.measureText(subText)
                if (subW > maxSubW && subW > 0f) {
                    subPaint.textSize = targetSub * (maxSubW / subW)
                }
                subPaint.alpha = (238 * subAlpha).toInt()
                canvas.drawText(subText, contentCx, subY + (1f - eSub) * 10f * s, subPaint)
            }

            // 9. Three Glass Feature Cards
            drawBadgesRow(canvas, contentCx, badgeRowCy, cardW, cardH, cardGap, s, t, masterAlpha)

            // 10. Bottom Neon Progress Capsule
            drawProgressCapsule(canvas, cx, progY, progW, s, t, masterAlpha)

            // 11. Subtle cinematic vignette
            vignetteShader?.let { vg ->
                bgPaint.shader = vg
                bgPaint.alpha = (255 * masterAlpha).toInt()
                canvas.drawRect(0f, 0f, w, h, bgPaint)
                bgPaint.shader = null
            }

            canvas.restoreToCount(saveExit)
        }
    }
}
