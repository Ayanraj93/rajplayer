package com.raj.rajplayer

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.graphics.BlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.Toast
import java.lang.ref.WeakReference
import java.util.LinkedHashMap

object BgTaskHub {

    data class TaskInfo(
        val id: String,
        val title: String,
        val detail: String = "",
        val progress: Int = -1,
        val onShow: ((Activity) -> Unit)? = null
    )

    private val lock = Any()
    private val tasks = LinkedHashMap<String, TaskInfo>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pulseViewRef: WeakReference<View>? = null
    private var pulseAnimator: ValueAnimator? = null
    private var baseAlpha = 1f
    private var baseElevation = 0f
    private var attachListener: View.OnAttachStateChangeListener? = null

    fun startOrUpdate(
        id: String,
        title: String,
        detail: String = "",
        progress: Int = -1,
        onShow: ((Activity) -> Unit)? = null
    ) {
        synchronized(lock) {
            val prev = tasks[id]
            tasks[id] = TaskInfo(
                id = id,
                title = title,
                detail = detail,
                progress = progress,
                onShow = onShow ?: prev?.onShow
            )
        }
        mainHandler.post { syncPulse() }
    }

    fun finish(id: String) {
        synchronized(lock) {
            tasks.remove(id)
        }
        mainHandler.post { syncPulse() }
    }

    fun hasActive(): Boolean = synchronized(lock) { tasks.isNotEmpty() }

    fun activeCount(): Int = synchronized(lock) { tasks.size }

    fun summaryLabel(): String {
        val snap = synchronized(lock) { tasks.values.toList() }
        if (snap.isEmpty()) return ""
        return if (snap.size == 1) {
            val t = snap[0]
            val pct = if (t.progress in 0..100) " (${t.progress}%)" else ""
            "Background: ${t.title}$pct  \u2022  Tap to View"
        } else {
            "Background Tasks (${snap.size} running)  \u2022  Tap to View"
        }
    }

    fun bindPulseView(view: View) {
        val old = pulseViewRef?.get()
        if (old === view) {
            syncPulse()
            return
        }
        if (old != null) {
            attachListener?.let { old.removeOnAttachStateChangeListener(it) }
            stopAnimator(old)
        }
        pulseViewRef = WeakReference(view)
        baseAlpha = if (view.alpha > 0.4f) view.alpha else 1f
        baseElevation = view.elevation

        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                syncPulse()
            }

            override fun onViewDetachedFromWindow(v: View) {
                stopAnimator(v)
            }
        }
        attachListener = listener
        view.addOnAttachStateChangeListener(listener)
        syncPulse()
    }

    private fun syncPulse() {
        val v = pulseViewRef?.get() ?: return
        val active = hasActive()
        if (!active || !v.isAttachedToWindow) {
            stopAnimator(v)
            return
        }
        if (pulseAnimator?.isRunning == true) return

        val density = v.resources.displayMetrics.density
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { va ->
                val target = pulseViewRef?.get() ?: run {
                    va.cancel()
                    return@addUpdateListener
                }
                val t = va.animatedValue as Float
                target.alpha = baseAlpha - (t * (baseAlpha - 0.35f))
                val sc = 1f + (0.10f * t)
                target.scaleX = sc
                target.scaleY = sc
                target.elevation = baseElevation + (4f * density * t)
                if (target is ImageView) {
                    val glowAlpha = (t * 95f).toInt().coerceIn(0, 255)
                    val color = Color.argb(glowAlpha, 255, 215, 64)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        target.colorFilter = BlendModeColorFilter(color, BlendMode.SRC_ATOP)
                    } else {
                        @Suppress("DEPRECATION")
                        target.setColorFilter(color, PorterDuff.Mode.SRC_ATOP)
                    }
                }
            }
        }
        pulseAnimator = anim
        anim.start()
    }

    private fun stopAnimator(v: View?) {
        pulseAnimator?.cancel()
        pulseAnimator = null
        if (v != null) {
            v.alpha = baseAlpha
            v.scaleX = 1f
            v.scaleY = 1f
            v.elevation = baseElevation
            if (v is ImageView) {
                v.clearColorFilter()
            }
        }
    }

    fun openPopup(activity: Activity) {
        val snap = synchronized(lock) { tasks.values.toList() }
        if (snap.isEmpty()) {
            Toast.makeText(activity, "No background tasks running", Toast.LENGTH_SHORT).show()
            return
        }
        if (snap.size == 1) {
            val t = snap[0]
            if (t.onShow != null) {
                t.onShow.invoke(activity)
            } else {
                showSimpleDialog(activity, t)
            }
            return
        }
        val labels = snap.map { t ->
            val pct = if (t.progress in 0..100) " (${t.progress}%)" else ""
            val sub = if (t.detail.isNotBlank()) " \u2014 ${t.detail}" else ""
            "${t.title}$pct$sub"
        }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Running in Background")
            .setItems(labels) { _, idx ->
                val chosen = snap.getOrNull(idx) ?: return@setItems
                if (chosen.onShow != null) {
                    chosen.onShow.invoke(activity)
                } else {
                    showSimpleDialog(activity, chosen)
                }
            }
            .setNegativeButton("Hide", null)
            .show()
    }

    private fun showSimpleDialog(activity: Activity, t: TaskInfo) {
        val pct = if (t.progress in 0..100) "${t.progress}%" else "In progress..."
        val msg = if (t.detail.isNotBlank()) "${t.detail}\n\nProgress: $pct" else "Progress: $pct"
        AlertDialog.Builder(activity)
            .setTitle(t.title)
            .setMessage(msg)
            .setPositiveButton("Hide (Background)", null)
            .show()
    }
}
