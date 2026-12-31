package com.raj.rajplayer

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.WeakHashMap

object ColorGrade {
    const val DEFAULT_BRIGHT_PCT = 20
    const val DEFAULT_BRIGHT_FLOAT = 0.20f

    private val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var cachedFilterKey: String? = null
    private var cachedColorFilter: ColorMatrixColorFilter? = null
    @Volatile var extraLightGain: Float = 1f
    private val savedBrightness = WeakHashMap<Activity, Float>()

    private fun p(c: Context) = c.getSharedPreferences("rajplayer_ultra", Context.MODE_PRIVATE)

    fun on(c: Context): Boolean = p(c).getBoolean("cg_on", false)
    fun setOn(c: Context, v: Boolean) { p(c).edit().putBoolean("cg_on", v).apply() }
    fun hdrPeak(c: Context): Boolean = p(c).getBoolean("cg_hdr_peak", false)
    fun setHdrPeak(c: Context, v: Boolean) { p(c).edit().putBoolean("cg_hdr_peak", v).apply() }
    fun screenBright(c: Context): Int = p(c).getInt("cg_scr_b", DEFAULT_BRIGHT_PCT).coerceIn(1, 100)
    fun setScreenBright(c: Context, v: Int) { p(c).edit().putInt("cg_scr_b", v.coerceIn(1, 100)).apply() }

    fun hdrLevel(c: Context): Int = p(c).getInt("cg_hdr", 0).coerceIn(0, 100)
    fun bright(c: Context): Int = p(c).getInt("cg_b", 0).coerceIn(-100, 100)
    fun contrast(c: Context): Int = p(c).getInt("cg_c", 100).coerceIn(70, 160)
    fun sat(c: Context): Int = p(c).getInt("cg_s", 100).coerceIn(0, 170)
    fun warm(c: Context): Int = p(c).getInt("cg_w", 0).coerceIn(-25, 25)
    fun shadow(c: Context): Int = p(c).getInt("cg_sh", 0).coerceIn(-30, 50)

    fun setValue(c: Context, idx: Int, v: Int) {
        val key = when (idx) {
            0 -> "cg_hdr"; 1 -> "cg_b"; 2 -> "cg_c"; 3 -> "cg_s"; 4 -> "cg_w"; else -> "cg_sh"
        }
        p(c).edit().putInt(key, v).apply()
    }

    fun matrix(b: Int, con: Int, sat: Int, warm: Int): ColorMatrix = matrixPro(0, b, con, sat, warm, 0)

    fun matrixPro(hdr: Int, b: Int, con: Int, sat: Int, warm: Int, sh: Int): ColorMatrix {
        val h = hdr.coerceIn(0, 100) / 100f
        val m = ColorMatrix()
        val effSat = ((sat.coerceIn(0, 170) / 100f) * (1f + h * 0.15f)).coerceIn(0f, 1.85f)
        m.setSaturation(effSat)
        val effCon = ((con.coerceIn(70, 160) / 100f) * (1f + h * 0.13f)).coerceIn(0.65f, 1.72f)
        val t = (-0.5f * effCon + 0.5f) * 255f + (h * 4.0f)
        m.postConcat(ColorMatrix(floatArrayOf(
            effCon, 0f, 0f, 0f, t,
            0f, effCon, 0f, 0f, t,
            0f, 0f, effCon, 0f, t,
            0f, 0f, 0f, 1f, 0f
        )))
        if (warm != 0) {
            val w = (warm.coerceIn(-25, 25) / 100f) * 0.22f
            m.postConcat(ColorMatrix(floatArrayOf(
                1f + w, 0f, 0f, 0f, 0f,
                0f, 1f + (w * 0.1f), 0f, 0f, 0f,
                0f, 0f, 1f - w, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        return m
    }

    private fun findTexture(v: View?): TextureView? {
        if (v == null) return null
        if (v is TextureView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val r = findTexture(v.getChildAt(i))
                if (r != null) return r
            }
        }
        return null
    }

    fun hasTexture(root: View?): Boolean = findTexture(root) != null

    fun apply(c: Context, root: View?) {
        val tv = findTexture(root) ?: return
        val boost = (extraLightGain - 1f).coerceIn(0f, 1f)
        val gradingOn = on(c)
        if (gradingOn || boost > 0.001f) {
            val h = if (gradingOn) hdrLevel(c) else 0
            val b = if (gradingOn) bright(c) else 0
            val con = if (gradingOn) contrast(c) else 100
            val s = if (gradingOn) sat(c) else 100
            val w = if (gradingOn) warm(c) else 0
            val sh = if (gradingOn) shadow(c) else 0
            val gKey = Math.round(boost * 100)
            val key = "$gradingOn:$h:$b:$con:$s:$w:$sh:$gKey"
            if (cachedFilterKey != key || cachedColorFilter == null) {
                val m = if (gradingOn) matrixPro(h, b, con, s, w, sh) else ColorMatrix()
                if (boost > 0.001f) {
                    // Highlight-safe boost: lifts shadows & midtones without blowing out brights/HDR
                    val scale = if (gradingOn) (1f + boost * 0.10f) else (1f + boost * 0.18f)
                    val lift = if (gradingOn) (boost * 10f) else (boost * 14f)
                    m.postConcat(ColorMatrix(floatArrayOf(
                        scale, 0f, 0f, 0f, lift,
                        0f, scale, 0f, 0f, lift,
                        0f, 0f, scale, 0f, lift,
                        0f, 0f, 0f, 1f, 0f
                    )))
                }
                cachedColorFilter = ColorMatrixColorFilter(m)
                cachedFilterKey = key
            }
            layerPaint.colorFilter = cachedColorFilter
        } else {
            layerPaint.colorFilter = null
        }
        tv.setLayerPaint(layerPaint)
    }

    @Suppress("DEPRECATION")
    fun hdrSupported(a: Activity): Boolean = try {
        val d = if (Build.VERSION.SDK_INT >= 30) a.display else a.windowManager.defaultDisplay
        d?.isHdr == true
    } catch (_: Exception) { false }

    @Suppress("DEPRECATION")
    private fun wideColorSupported(a: Activity): Boolean = try {
        val d = if (Build.VERSION.SDK_INT >= 30) a.display else a.windowManager.defaultDisplay
        Build.VERSION.SDK_INT >= 26 && d?.isWideColorGamut == true
    } catch (_: Exception) { false }

    private fun setHdrHeadroomSafe(w: Window, headroom: Float) {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            Window::class.java.getMethod("setDesiredHdrHeadroom", Float::class.javaPrimitiveType).invoke(w, headroom)
        } catch (_: Throwable) {}
    }

    fun hdrWindow(a: Activity, enable: Boolean) {
        try {
            val w = a.window
            val peak = hdrPeak(a)
            if (Build.VERSION.SDK_INT >= 26) {
                val targetMode = when {
                    enable && hdrSupported(a) -> ActivityInfo.COLOR_MODE_HDR
                    (enable || on(a)) && wideColorSupported(a) -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
                    else -> ActivityInfo.COLOR_MODE_DEFAULT
                }
                if (w.colorMode != targetMode) w.colorMode = targetMode
            }
            setHdrHeadroomSafe(w, if (enable) (if (peak) 4.0f else 2.5f) else 0f)
            // Keep screen brightness untouched (always starts at 20% default unless user changes it)
            val exiting = a.isFinishing || a.isDestroyed
            if (exiting && savedBrightness.containsKey(a)) {
                val lp = w.attributes
                val prev = savedBrightness.remove(a) ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                if (lp.screenBrightness != prev) { lp.screenBrightness = prev; w.attributes = lp }
            }
        } catch (_: Exception) {}
    }

    private val presetNames = arrayOf(
        "Native (Off)",
        "Natural HDR",
        "Vivid HDR",
        "Ultra HDR+",
        "Dolby Vision+",
        "AMOLED Ultra+",
        "IMAX Pro HDR",
        "Crystal 4K HDR",
        "Cinema HDR",
        "Golden Film HDR",
        "Anime & Neon+",
        "Night HDR"
    )
    private val presetVals = arrayOf(
        intArrayOf(0, 0, 100, 100, 0, 0),      // Native (Off)
        intArrayOf(35, 0, 106, 108, 0, 0),     // Natural HDR
        intArrayOf(60, 0, 112, 118, 0, 0),     // Vivid HDR
        intArrayOf(80, 0, 116, 124, 0, 0),     // Ultra HDR+
        intArrayOf(88, 0, 120, 128, 3, 0),     // Dolby Vision+
        intArrayOf(92, 0, 124, 134, -2, 0),    // AMOLED Ultra+
        intArrayOf(75, 0, 118, 122, 4, 0),     // IMAX Pro HDR
        intArrayOf(70, 0, 115, 120, -6, 0),    // Crystal 4K HDR
        intArrayOf(45, 0, 114, 96, 8, 0),      // Cinema HDR
        intArrayOf(65, 0, 114, 116, 12, 0),    // Golden Film HDR
        intArrayOf(85, 0, 118, 142, -4, 0),    // Anime & Neon+
        intArrayOf(30, 0, 102, 104, 10, 0)     // Night HDR
    )
    private val peakPresetIndices = setOf(3, 4, 5, 6)

    private fun matchingPresetIndex(c: Context): Int {
        if (!on(c)) return 0
        val h = hdrLevel(c); val con = contrast(c); val s = sat(c); val w = warm(c)
        for (k in 1 until presetVals.size) {
            val v = presetVals[k]
            if (v[0] == h && v[2] == con && v[3] == s && v[4] == w) return k
        }
        return -1
    }

    fun dialog(
        a: Activity,
        note: String,
        onMode: () -> Unit,
        onValues: () -> Unit,
        onBrightness: ((Float) -> Unit)? = null
    ) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        box.addView(TextView(a).apply { text = note; setTextColor(0xFFCCCCCC.toInt()); textSize = 12f })

        val onBtn = Button(a)
        val peakBtn = Button(a)
        fun paintToggles() {
            val active = on(a)
            onBtn.text = "HDR ENGINE / COLOUR GRADING: " + (if (active) "ON" else "OFF (NATIVE HDR)")
            onBtn.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (active) 0xFF1B3A2C.toInt() else 0xFF2B313B.toInt())
                setStroke(dp(1), if (active) 0xFF00E676.toInt() else 0xFF555E6B.toInt())
            }
            onBtn.setTextColor(Color.WHITE)

            val pk = hdrPeak(a)
            peakBtn.text = "HDR WIDE GAMUT & HEADROOM: " + (if (pk) "ON" else "OFF")
            peakBtn.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (pk) 0xFF3A2810.toInt() else 0xFF252A33.toInt())
                setStroke(dp(1), if (pk) 0xFFFFB300.toInt() else 0xFF4F5765.toInt())
            }
            peakBtn.setTextColor(Color.WHITE)
        }
        paintToggles()
        box.addView(onBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(8), 0, dp(4)) })
        box.addView(peakBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, dp(8)) })

        fun makeSliderHeader(label: String, pctText: String, color: Int): Pair<LinearLayout, TextView> {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(2))
            }
            val titleTv = TextView(a).apply {
                text = label
                setTextColor(color)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            }
            val pctBadge = TextView(a).apply {
                text = pctText
                setTextColor(color)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(9), dp(2), dp(9), dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
                    setStroke(dp(1), color)
                }
            }
            row.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(pctBadge)
            return row to pctBadge
        }

        // ---- Screen Brightness Slider (1% to 100%, Default 20%, Live Percentage) ----
        val scrColor = 0xFFFFD166.toInt()
        val curWinB = try { a.window.attributes.screenBrightness } catch (_: Exception) { -1f }
        val initScrPct = if (curWinB in 0.01f..1.0f) Math.round(curWinB * 100f).coerceIn(1, 100) else DEFAULT_BRIGHT_PCT
        val (scrRow, scrPctTv) = makeSliderHeader("Screen Brightness (1%–100%)", "$initScrPct%", scrColor)
        val scrSb = SeekBar(a).apply {
            max = 99 // progress 0..99 => 1%..100%
            progress = (initScrPct - 1).coerceIn(0, 99)
            progressTintList = ColorStateList.valueOf(scrColor)
            thumbTintList = ColorStateList.valueOf(scrColor)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF3A424E.toInt())
        }
        scrSb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val pct = (p + 1).coerceIn(1, 100)
                scrPctTv.text = "$pct%"
                setScreenBright(a, pct)
                val bf = pct / 100f
                try {
                    val lp = a.window.attributes
                    lp.screenBrightness = bf
                    a.window.attributes = lp
                } catch (_: Exception) {}
                onBrightness?.invoke(bf)
                onValues()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        box.addView(scrRow)
        box.addView(scrSb)

        val activeLabel = TextView(a).apply { textSize = 13f; setTypeface(null, Typeface.BOLD); setPadding(0, dp(8), 0, dp(6)) }
        box.addView(activeLabel)

        val titles = arrayOf("HDR Boost", "Contrast", "Saturation")
        val sliderColors = intArrayOf(0xFF00E676.toInt(), 0xFF00E5FF.toInt(), 0xFFFF2E93.toInt())
        val sliderKeys = intArrayOf(0, 2, 3)
        val mins = intArrayOf(0, 70, 0)
        val maxs = intArrayOf(100, 160, 170)
        val bars = ArrayList<SeekBar>()
        val pctTvs = ArrayList<TextView>()
        fun cur(i: Int): Int = when (i) { 0 -> hdrLevel(a); 1 -> contrast(a); else -> sat(a) }

        val ph = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false }
        val pr = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        ph.addView(pr); box.addView(ph)

        var selectedChipView: Button? = null
        var currentRgbColor = Color.CYAN
        fun styleSelectedChip(btn: Button, color: Int) {
            btn.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(46, Color.red(color), Color.green(color), Color.blue(color)))
                setStroke(dp(2), color)
            }
            btn.setTextColor(color)
        }
        fun styleNormalChip(btn: Button) {
            btn.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0xFF2A313C.toInt())
                setStroke(dp(1), 0xFF455060.toInt())
            }
            btn.setTextColor(Color.WHITE)
        }

        fun rebuildPresets() {
            pr.removeAllViews(); selectedChipView = null
            val match = matchingPresetIndex(a)
            activeLabel.text = "Preset: " + (if (match >= 0) presetNames[match] else "Custom")
            activeLabel.setTextColor(currentRgbColor)
            val ordered = ArrayList<Pair<Int, String>>()
            if (match == -1) {
                ordered.add(-1 to "Custom")
                for (k in presetNames.indices) ordered.add(k to presetNames[k])
            } else {
                ordered.add(match to presetNames[match])
                for (k in presetNames.indices) if (k != match) ordered.add(k to presetNames[k])
            }
            for ((idx, name) in ordered) {
                val isSelected = (idx == match)
                val b = Button(a).apply {
                    text = if (isSelected) "★ $name" else name
                    textSize = 12f; isAllCaps = false
                    setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    minWidth = 0; minimumWidth = 0; minHeight = dp(38); minimumHeight = dp(38)
                }
                if (isSelected) { styleSelectedChip(b, currentRgbColor); selectedChipView = b } else styleNormalChip(b)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), dp(8), dp(8)) }
                if (idx >= 0) {
                    b.setOnClickListener {
                        val v = presetVals[idx]
                        for (k in 0..5) setValue(a, k, v[k])
                        for (i in 0..2) {
                            val sv = v[sliderKeys[i]]
                            bars[i].progress = sv - mins[i]
                            pctTvs[i].text = "$sv%"
                        }
                        if (idx == 0) {
                            setHdrPeak(a, false)
                            if (on(a)) { setOn(a, false); paintToggles(); onMode() } else paintToggles()
                        } else {
                            setHdrPeak(a, idx in peakPresetIndices)
                            if (!on(a)) { setOn(a, true); paintToggles(); onMode() } else paintToggles()
                        }
                        onValues(); rebuildPresets(); ph.smoothScrollTo(0, 0)
                    }
                }
                pr.addView(b, lp)
            }
            ph.scrollTo(0, 0)
        }

        onBtn.setOnClickListener { setOn(a, !on(a)); paintToggles(); onMode(); rebuildPresets() }
        peakBtn.setOnClickListener { setHdrPeak(a, !hdrPeak(a)); paintToggles(); onValues() }

        for (i in 0..2) {
            val col = sliderColors[i]
            val (hdrRow, pctBadge) = makeSliderHeader(titles[i], "${cur(i)}%", col)
            val sb = SeekBar(a).apply {
                max = maxs[i] - mins[i]; progress = cur(i) - mins[i]
                progressTintList = ColorStateList.valueOf(col); thumbTintList = ColorStateList.valueOf(col)
                progressBackgroundTintList = ColorStateList.valueOf(0xFF3A424E.toInt())
            }
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = p + mins[i]
                    pctBadge.text = "$v%"
                    setValue(a, sliderKeys[i], v)
                    if (!on(a)) { setOn(a, true); paintToggles(); onMode() }
                    onValues(); rebuildPresets()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            bars.add(sb); pctTvs.add(pctBadge); box.addView(hdrRow); box.addView(sb)
        }

        rebuildPresets()
        val rgbAnimator = ValueAnimator.ofArgb(Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN, Color.GREEN, Color.YELLOW, Color.RED).apply {
            duration = 3600L; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { anim -> val c = anim.animatedValue as Int; currentRgbColor = c; activeLabel.setTextColor(c); selectedChipView?.let { styleSelectedChip(it, c) } }
            start()
        }
        val dlg = AlertDialog.Builder(a).setTitle("HDR & Colour Grading").setView(ScrollView(a).apply { addView(box) })
            .setNeutralButton("Reset") { _, _ ->
                for (i in 0..5) setValue(a, i, presetVals[0][i])
                setScreenBright(a, DEFAULT_BRIGHT_PCT)
                setHdrPeak(a, false)
                try {
                    val lp = a.window.attributes
                    lp.screenBrightness = DEFAULT_BRIGHT_FLOAT
                    a.window.attributes = lp
                } catch (_: Exception) {}
                onBrightness?.invoke(DEFAULT_BRIGHT_FLOAT)
                val wasOn = on(a); setOn(a, false)
                if (wasOn) onMode()
                onValues()
            }
            .setPositiveButton("Done", null).create()
        dlg.setOnDismissListener { rgbAnimator.cancel() }
        dlg.show()
        dlg.window?.let { w -> w.setGravity(Gravity.BOTTOM); w.setDimAmount(0f); w.setBackgroundDrawable(ColorDrawable(0xEE10151C.toInt())) }
    }
}
