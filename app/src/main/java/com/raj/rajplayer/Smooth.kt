package com.raj.rajplayer

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import java.util.concurrent.atomic.AtomicBoolean

private val smoothH = Handler(Looper.getMainLooper())

// Pause ke baad resume par decoder/clock ko dobara sync karta hai
fun Engine.resync() {
    smoothH.postDelayed({
        val m = mp
        if (m != null && m.isPlaying) m.setTime(m.getTime())
    }, 250)
}

object DisplayHz {
    private val installed = AtomicBoolean(false)

    fun install(app: Application) {
        if (!installed.compareAndSet(false, true)) return
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) { applyMaxHz(a) }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) { applyMaxHz(a) }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, out: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun getDisplayCompat(act: Activity): Display? {
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                act.display
            } else {
                @Suppress("DEPRECATION")
                act.windowManager?.defaultDisplay
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun currentMaxHz(act: Activity): Float {
        return try {
            val d = getDisplayCompat(act) ?: return 60f
            if (Build.VERSION.SDK_INT >= 23) {
                val cur = d.mode
                val best = d.supportedModes
                    .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                    .maxByOrNull { it.refreshRate }
                best?.refreshRate ?: d.refreshRate
            } else {
                d.refreshRate
            }
        } catch (_: Throwable) {
            60f
        }
    }

    fun applyMaxHz(act: Activity) {
        try {
            val w = act.window ?: return
            val d = getDisplayCompat(act) ?: return
            val lp = w.attributes
            if (Build.VERSION.SDK_INT >= 23) {
                val cur = d.mode
                val best = d.supportedModes
                    .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                    .maxByOrNull { it.refreshRate }
                if (best != null) {
                    if (lp.preferredDisplayModeId != best.modeId || lp.preferredRefreshRate != best.refreshRate) {
                        lp.preferredDisplayModeId = best.modeId
                        lp.preferredRefreshRate = best.refreshRate
                        w.attributes = lp
                    }
                }
            } else {
                val maxRate = d.refreshRate
                if (maxRate > 0f && lp.preferredRefreshRate != maxRate) {
                    lp.preferredRefreshRate = maxRate
                    w.attributes = lp
                }
            }
        } catch (_: Throwable) { }
    }
}
