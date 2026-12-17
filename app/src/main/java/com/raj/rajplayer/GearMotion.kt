package com.raj.rajplayer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.TextView

class GearMotion(private val view: View) {
    private var rotationAnimator: ObjectAnimator? = null
    private var colorAnimator: ValueAnimator? = null
    private var stopped = true
    private var generation = 0

    fun start() {
        stopped = false
        view.alpha = 1f
        if (Prefs.tuneGearMs(view.context) <= 0) {
            rotationAnimator?.cancel()
            rotationAnimator = null
            colorAnimator?.cancel()
            colorAnimator = null
            return
        }
        startSlowRotation()
        startRgb()
    }

    fun tap() {
        if (stopped || Prefs.tuneGearMs(view.context) <= 0) return
        generation++
        val token = generation
        rotationAnimator?.cancel()
        val startAngle = view.rotation
        rotationAnimator = ObjectAnimator.ofFloat(view, View.ROTATION, startAngle, startAngle + 360f).apply {
            duration = 650L
            interpolator = LinearInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!stopped && token == generation) startSlowRotation()
                }
            })
            start()
        }
    }

    private fun startSlowRotation() {
        generation++
        rotationAnimator?.cancel()
        val startAngle = view.rotation
        rotationAnimator = ObjectAnimator.ofFloat(view, View.ROTATION, startAngle, startAngle + 360f).apply {
            duration = 5000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun startRgb() {
        val density = view.resources.displayMetrics.density
        val strokePx = (1f * density).toInt().coerceAtLeast(1)
        val ringBg = if (view is ImageView) {
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
            }.also { view.background = it }
        } else null
        var lastUpdateMs = 0L
        colorAnimator?.cancel()
        colorAnimator = ValueAnimator.ofArgb(
            Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN,
            Color.GREEN, Color.YELLOW, Color.RED
        ).apply {
            duration = 4200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                if (stopped || !view.isShown) return@addUpdateListener
                val step = Prefs.tuneGearMs(view.context).toLong()
                if (step <= 0L) return@addUpdateListener
                val now = SystemClock.uptimeMillis()
                if (now - lastUpdateMs < step) return@addUpdateListener
                lastUpdateMs = now
                val c = it.animatedValue as Int
                if (view is ImageView) {
                    view.setColorFilter(c)
                    ringBg?.setColor(Color.argb(24, Color.red(c), Color.green(c), Color.blue(c)))
                    ringBg?.setStroke(strokePx, c)
                } else if (view is TextView) {
                    view.setTextColor(c)
                }
            }
            start()
        }
    }

    fun stop() {
        stopped = true
        generation++
        rotationAnimator?.cancel()
        rotationAnimator = null
        colorAnimator?.cancel()
        colorAnimator = null
        view.alpha = 1f
        if (view is ImageView) {
            view.clearColorFilter()
            view.background = null
        } else if (view is TextView) {
            view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }
}
