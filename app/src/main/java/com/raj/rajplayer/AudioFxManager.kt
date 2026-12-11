package com.raj.rajplayer

import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

object AudioFxManager {

    private const val PREF = "rajplayer_audio_fx_v1"
    private const val K_ON = "eq_on"
    private const val K_PRESET = "eq_preset" // -1 = Custom, >=0 = device preset index
    private const val K_BANDS = "eq_bands"
    private const val K_REVERB = "eq_reverb"
    private const val K_BASS = "eq_bass"
    private const val K_VIRT = "eq_virt"

    private val FALLBACK_ACCENT = Color.parseColor("#E8B7B7")

    private val REVERB_NAMES = arrayOf(
        "None", "Small Room", "Medium Room", "Large Room",
        "Medium Hall", "Large Hall", "Plate"
    )
    private val REVERB_CODES = shortArrayOf(
        PresetReverb.PRESET_NONE,
        PresetReverb.PRESET_SMALLROOM,
        PresetReverb.PRESET_MEDIUMROOM,
        PresetReverb.PRESET_LARGEROOM,
        PresetReverb.PRESET_MEDIUMHALL,
        PresetReverb.PRESET_LARGEHALL,
        PresetReverb.PRESET_PLATE
    )

    private var appCtx: Context? = null
    private var attachedSessionId: Int = 0

    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var virt: Virtualizer? = null
    private var reverb: PresetReverb? = null

    private var enabled: Boolean = false
    private var selectedPreset: Int = -1
    private var bandLevels: ShortArray = shortArrayOf(0, 0, 0, 0, 0)
    private var reverbIdx: Int = 0
    private var bassStrength: Int = 0 // 0..1000
    private var virtStrength: Int = 0 // 0..1000
    private var minBandMb: Int = -1500
    private var maxBandMb: Int = 1500
    private var loaded: Boolean = false

    private fun isLightColor(color: Int): Boolean {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return lum >= 165.0
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        val red = (Color.red(c1) * inv + Color.red(c2) * r).roundToInt().coerceIn(0, 255)
        val grn = (Color.green(c1) * inv + Color.green(c2) * r).roundToInt().coerceIn(0, 255)
        val blu = (Color.blue(c1) * inv + Color.blue(c2) * r).roundToInt().coerceIn(0, 255)
        return Color.rgb(red, grn, blu)
    }

    private fun fallbackSurface(themeName: String): Int {
        return when {
            themeName.contains("light") -> Color.parseColor("#F5F6FA")
            themeName.contains("pink") -> Color.parseColor("#21161C")
            else -> Color.parseColor("#18181E")
        }
    }

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        loadPrefs(ctx.applicationContext)
    }

    private fun loadPrefs(ctx: Context) {
        if (loaded) return
        loaded = true
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        enabled = sp.getBoolean(K_ON, false)
        selectedPreset = sp.getInt(K_PRESET, -1)
        reverbIdx = sp.getInt(K_REVERB, 0).coerceIn(0, REVERB_NAMES.lastIndex)
        bassStrength = sp.getInt(K_BASS, 0).coerceIn(0, 1000)
        virtStrength = sp.getInt(K_VIRT, 0).coerceIn(0, 1000)
        val rawBands = sp.getString(K_BANDS, null)
        if (!rawBands.isNullOrBlank()) {
            val parsed = rawBands.split(",").mapNotNull { it.trim().toShortOrNull() }
            if (parsed.isNotEmpty()) bandLevels = parsed.toShortArray()
        }
    }

    private fun savePrefs() {
        val ctx = appCtx ?: return
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean(K_ON, enabled)
            .putInt(K_PRESET, selectedPreset)
            .putString(K_BANDS, bandLevels.joinToString(","))
            .putInt(K_REVERB, reverbIdx)
            .putInt(K_BASS, bassStrength)
            .putInt(K_VIRT, virtStrength)
            .apply()
    }

    fun release() {
        try { eq?.release() } catch (_: Exception) {}
        try { bass?.release() } catch (_: Exception) {}
        try { virt?.release() } catch (_: Exception) {}
        try { reverb?.release() } catch (_: Exception) {}
        eq = null
        bass = null
        virt = null
        reverb = null
        attachedSessionId = 0
    }

    fun attachSession(sessionId: Int) {
        if (sessionId <= 0) return
        appCtx?.let { loadPrefs(it) }
        if (attachedSessionId != sessionId || eq == null) {
            release()
            attachedSessionId = sessionId
            try {
                eq = Equalizer(0, sessionId).also { e ->
                    val range = e.bandLevelRange
                    if (range != null && range.size >= 2) {
                        minBandMb = range[0].toInt()
                        maxBandMb = range[1].toInt()
                    }
                    val count = e.numberOfBands.toInt().coerceAtLeast(1)
                    if (bandLevels.size != count) {
                        bandLevels = ShortArray(count) { i ->
                            if (i < bandLevels.size) bandLevels[i] else 0.toShort()
                        }
                    }
                }
            } catch (_: Exception) {
                eq = null
            }
            try {
                bass = BassBoost(0, sessionId)
            } catch (_: Exception) {
                bass = null
            }
            try {
                virt = Virtualizer(0, sessionId)
            } catch (_: Exception) {
                virt = null
            }
            try {
                reverb = PresetReverb(0, sessionId)
            } catch (_: Exception) {
                reverb = null
            }
        }
        applyAll()
    }

    private fun applyAll() {
        val e = eq
        if (e != null) {
            try {
                e.enabled = enabled
                if (enabled) {
                    val numPresets = e.numberOfPresets.toInt()
                    if (selectedPreset in 0 until numPresets) {
                        e.usePreset(selectedPreset.toShort())
                        val count = e.numberOfBands.toInt()
                        if (bandLevels.size != count) bandLevels = ShortArray(count)
                        for (i in 0 until count) {
                            bandLevels[i] = e.getBandLevel(i.toShort())
                        }
                    } else {
                        val count = e.numberOfBands.toInt()
                        for (i in 0 until count) {
                            val lvl = (bandLevels.getOrNull(i)?.toInt() ?: 0)
                                .coerceIn(minBandMb, maxBandMb).toShort()
                            e.setBandLevel(i.toShort(), lvl)
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        try {
            bass?.let { b ->
                val on = enabled && bassStrength > 0
                b.enabled = on
                if (on && b.strengthSupported) {
                    b.setStrength(bassStrength.coerceIn(0, 1000).toShort())
                }
            }
        } catch (_: Exception) {}

        try {
            virt?.let { v ->
                val on = enabled && virtStrength > 0
                v.enabled = on
                if (on && v.strengthSupported) {
                    v.setStrength(virtStrength.coerceIn(0, 1000).toShort())
                }
            }
        } catch (_: Exception) {}

        try {
            reverb?.let { r ->
                val code = REVERB_CODES.getOrElse(reverbIdx) { PresetReverb.PRESET_NONE }
                val on = enabled && code != PresetReverb.PRESET_NONE
                r.preset = code
                r.enabled = on
            }
        } catch (_: Exception) {}
    }

    // ---- Theme-Synced Pill Switch ----
    private class PillSwitchView(
        ctx: Context,
        initial: Boolean,
        initAccent: Int,
        private val surfaceBg: Int,
        private val trackOffColor: Int,
        private val thumbOffColor: Int,
        private val onToggle: (Boolean) -> Unit
    ) : View(ctx) {
        var checked: Boolean = initial
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        var accentColor: Int = initAccent
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pThumb = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            setOnClickListener {
                checked = !checked
                onToggle(checked)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = h * 0.5f
            val trackH = h * 0.72f
            val top = (h - trackH) * 0.5f
            pTrack.color = if (checked) blendColors(surfaceBg, accentColor, 0.42f) else trackOffColor
            canvas.drawRoundRect(0f, top, w, top + trackH, trackH * 0.5f, trackH * 0.5f, pTrack)
            val thumbR = r * 0.92f
            val cx = if (checked) w - thumbR else thumbR
            pThumb.color = if (checked) accentColor else thumbOffColor
            canvas.drawCircle(cx, h * 0.5f, thumbR, pThumb)
        }
    }

    // ---- Theme-Synced Vertical Band Slider ----
    private class VerticalEqSlider(
        ctx: Context,
        initialFraction: Float,
        initAccent: Int,
        private val trackOffColor: Int,
        private val fillOffColor: Int,
        private val thumbOffColor: Int,
        private val onChange: (Float) -> Unit
    ) : View(ctx) {
        var fraction: Float = initialFraction.coerceIn(0f, 1f)
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        var activeEnabled: Boolean = true
            set(value) {
                field = value
                invalidate()
            }
        var accentColor: Int = initAccent
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        private val d = ctx.resources.displayMetrics.density
        private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val pThumb = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        private fun updateFromY(y: Float) {
            val pad = 12f * d
            val top = pad
            val bottom = (height - pad).coerceAtLeast(top + 1f)
            val f = (1f - (y - top) / (bottom - top)).coerceIn(0f, 1f)
            fraction = f
            onChange(f)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isEnabled) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    updateFromY(event.y)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    updateFromY(event.y)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val pad = 12f * d
            val top = pad
            val bottom = (height - pad).coerceAtLeast(top + 1f)
            val thumbY = bottom - fraction * (bottom - top)

            pTrack.strokeWidth = 2.6f * d
            pTrack.color = trackOffColor
            canvas.drawLine(cx, top, cx, bottom, pTrack)

            pFill.strokeWidth = 3.0f * d
            pFill.color = if (activeEnabled) accentColor else fillOffColor
            canvas.drawLine(cx, thumbY, cx, bottom, pFill)

            val r = 8.2f * d
            pThumb.color = if (activeEnabled) Color.WHITE else thumbOffColor
            canvas.drawCircle(cx, thumbY, r, pThumb)

            if (activeEnabled) {
                pRing.strokeWidth = 1.6f * d
                pRing.color = accentColor
                canvas.drawCircle(cx, thumbY, r - 0.8f * d, pRing)
            }
        }
    }

    // ---- Theme-Synced Horizontal Slider (BassBooster & Virtualizer) ----
    private class HorizontalFxSlider(
        ctx: Context,
        initialFraction: Float,
        initAccent: Int,
        private val trackOffColor: Int,
        private val fillOffColor: Int,
        private val thumbOffColor: Int,
        private val onChange: (Float) -> Unit
    ) : View(ctx) {
        var fraction: Float = initialFraction.coerceIn(0f, 1f)
            set(value) {
                field = value.coerceIn(0f, 1f)
                invalidate()
            }
        var activeEnabled: Boolean = true
            set(value) {
                field = value
                invalidate()
            }
        var accentColor: Int = initAccent
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }
        private val d = ctx.resources.displayMetrics.density
        private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val pThumb = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        private fun updateFromX(x: Float) {
            val pad = 11f * d
            val left = pad
            val right = (width - pad).coerceAtLeast(left + 1f)
            val f = ((x - left) / (right - left)).coerceIn(0f, 1f)
            fraction = f
            onChange(f)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!isEnabled) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    updateFromX(event.x)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    updateFromX(event.x)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val cy = height * 0.5f
            val pad = 11f * d
            val left = pad
            val right = (width - pad).coerceAtLeast(left + 1f)
            val thumbX = left + fraction * (right - left)

            pTrack.strokeWidth = 2.6f * d
            pTrack.color = trackOffColor
            canvas.drawLine(left, cy, right, cy, pTrack)

            pFill.strokeWidth = 3.0f * d
            pFill.color = if (activeEnabled) accentColor else fillOffColor
            canvas.drawLine(left, cy, thumbX, cy, pFill)

            val r = 8.2f * d
            pThumb.color = if (activeEnabled) Color.WHITE else thumbOffColor
            canvas.drawCircle(thumbX, cy, r, pThumb)

            if (activeEnabled) {
                pRing.strokeWidth = 1.6f * d
                pRing.color = accentColor
                canvas.drawCircle(thumbX, cy, r - 0.8f * d, pRing)
            }
        }
    }

    fun showDialog(act: Activity) {
        init(act)
        val sid = Engine.mp?.player?.audioSessionId ?: 0
        if (sid > 0) attachSession(sid)

        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        // Resolve active Love Player theme + slider accent colour
        val themeName = (try { act.getSharedPreferences("rajplayer_ultra", Context.MODE_PRIVATE).getString("theme", "") ?: "" } catch (_: Exception) { "" }).lowercase()
        val isRgbTheme = themeName.contains("rgb")
        val rawAccent = try { Prefs.accent(act) } catch (_: Exception) { 0 }
        var currentAccent = if ((rawAccent ushr 24) == 0 || rawAccent == 0) FALLBACK_ACCENT else rawAccent

        val rawSurface = try { Prefs.bg(act) } catch (_: Exception) { fallbackSurface(themeName) }
        val surfaceBg = if ((rawSurface ushr 24) == 0 || rawSurface == 0) fallbackSurface(themeName) else rawSurface
        val lightSurface = isLightColor(surfaceBg)

        val fgPrimary = if (lightSurface) Color.parseColor("#14141A") else Color.WHITE
        val fgSecondary = if (lightSurface) Color.parseColor("#474754") else Color.parseColor("#E8E4E4")
        val mutedText = if (lightSurface) Color.parseColor("#7A7A88") else Color.parseColor("#888484")
        val trackOff = if (lightSurface) Color.parseColor("#D5D5DF") else Color.parseColor("#3E3A3A")
        val fillOff = if (lightSurface) Color.parseColor("#9B9BA8") else Color.parseColor("#6A6666")
        val thumbOff = if (lightSurface) Color.parseColor("#8C8C99") else Color.parseColor("#9E9A9A")
        val borderDim = if (lightSurface) Color.parseColor("#BDBDC9") else Color.parseColor("#6E6A6A")
        val chipOffFill = if (lightSurface) Color.parseColor("#C7C7D2") else Color.parseColor("#5C5656")

        val rootBg = GradientDrawable().apply {
            setColor(surfaceBg)
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), withAlpha(currentAccent, 130))
        }

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(20))
            background = rootBg
        }

        var dlg: AlertDialog? = null

        // ---- Top Bar: < Equalizer    ON [Switch] ----
        val topRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        val backTv = TextView(act).apply {
            text = "\u2039"
            textSize = 30f
            setTextColor(fgPrimary)
            setPadding(0, 0, dp(12), dp(2))
            setOnClickListener { dlg?.dismiss() }
        }
        val titleTv = TextView(act).apply {
            text = "Equalizer"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(fgPrimary)
        }
        val onOffTv = TextView(act).apply {
            text = if (enabled) "ON" else "OFF"
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(fgPrimary)
            setPadding(0, 0, dp(10), 0)
        }

        val presetItems = ArrayList<Triple<Int, TextView, GradientDrawable>>()
        val bandSliders = ArrayList<VerticalEqSlider>()
        lateinit var bassSlider: HorizontalFxSlider
        lateinit var virtSlider: HorizontalFxSlider
        lateinit var bassValTv: TextView
        lateinit var virtValTv: TextView
        lateinit var reverbValTv: TextView
        lateinit var toggleSwitch: PillSwitchView
        lateinit var divView: View

        fun refreshPresetChips() {
            val activeChipText = if (isLightColor(currentAccent)) Color.parseColor("#111116") else Color.WHITE
            for ((idx, tv, bgDraw) in presetItems) {
                val sel = (idx == selectedPreset)
                if (sel) {
                    bgDraw.setColor(if (enabled) currentAccent else chipOffFill)
                    bgDraw.setStroke(0, Color.TRANSPARENT)
                    tv.setTextColor(if (enabled) activeChipText else fgPrimary)
                } else {
                    bgDraw.setColor(surfaceBg)
                    bgDraw.setStroke(dp(1), if (enabled) withAlpha(currentAccent, 110) else borderDim)
                    tv.setTextColor(fgSecondary)
                }
            }
        }

        fun applyThemeAccent(col: Int) {
            currentAccent = col
            rootBg.setStroke(dp(1), withAlpha(col, if (enabled) 160 else 65))
            toggleSwitch.accentColor = col
            for (s in bandSliders) s.accentColor = col
            bassSlider.accentColor = col
            virtSlider.accentColor = col
            reverbValTv.setTextColor(if (enabled) col else mutedText)
            bassValTv.setTextColor(if (enabled) col else mutedText)
            virtValTv.setTextColor(if (enabled) col else mutedText)
            divView.setBackgroundColor(withAlpha(col, if (enabled) 80 else 35))
            refreshPresetChips()
        }

        fun refreshEnabledUi() {
            onOffTv.text = if (enabled) "ON" else "OFF"
            toggleSwitch.checked = enabled
            for (s in bandSliders) s.activeEnabled = enabled
            bassSlider.activeEnabled = enabled
            virtSlider.activeEnabled = enabled
            applyThemeAccent(currentAccent)
        }

        fun syncBandSlidersFromLevels() {
            val span = (maxBandMb - minBandMb).coerceAtLeast(1).toFloat()
            for (i in bandSliders.indices) {
                val lvl = bandLevels.getOrNull(i)?.toInt() ?: 0
                bandSliders[i].fraction = ((lvl - minBandMb) / span).coerceIn(0f, 1f)
            }
        }

        toggleSwitch = PillSwitchView(act, enabled, currentAccent, surfaceBg, trackOff, thumbOff) { isOn ->
            enabled = isOn
            savePrefs()
            applyAll()
            refreshEnabledUi()
        }

        topRow.addView(backTv)
        topRow.addView(titleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(onOffTv)
        topRow.addView(toggleSwitch, LinearLayout.LayoutParams(dp(46), dp(24)))
        root.addView(topRow)

        // ---- Preset Chips Row ----
        val presetNames = ArrayList<Pair<Int, String>>()
        presetNames.add(-1 to "Custom")
        val eqInst = eq
        val devPresets = try { eqInst?.numberOfPresets?.toInt() ?: 0 } catch (_: Exception) { 0 }
        if (devPresets > 0 && eqInst != null) {
            for (i in 0 until devPresets) {
                val nm = try { eqInst.getPresetName(i.toShort()) } catch (_: Exception) { "Preset ${i + 1}" }
                presetNames.add(i to nm)
            }
        } else {
            val fallback = arrayOf("Normal", "Classical", "Dance", "Flat", "Folk", "Hip Hop", "Jazz", "Pop", "Rock")
            for (i in fallback.indices) presetNames.add(i to fallback[i])
        }

        val presetScroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
        val presetRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((idx, name) in presetNames) {
            val chipBg = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(surfaceBg)
                setStroke(dp(1), borderDim)
            }
            val chip = TextView(act).apply {
                text = name
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setSingleLine(true)
                gravity = Gravity.CENTER
                background = chipBg
                setPadding(dp(16), dp(7), dp(16), dp(7))
                setOnClickListener {
                    if (!enabled) enabled = true
                    selectedPreset = idx
                    if (idx >= 0 && eq != null && idx < devPresets) {
                        try {
                            eq?.enabled = true
                            eq?.usePreset(idx.toShort())
                            val c = eq?.numberOfBands?.toInt() ?: bandLevels.size
                            if (bandLevels.size != c) bandLevels = ShortArray(c)
                            for (b in 0 until c) {
                                bandLevels[b] = eq?.getBandLevel(b.toShort()) ?: 0
                            }
                        } catch (_: Exception) {}
                    }
                    savePrefs()
                    applyAll()
                    syncBandSlidersFromLevels()
                    refreshEnabledUi()
                }
            }
            presetItems.add(Triple(idx, chip, chipBg))
            presetRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) })
        }
        presetScroll.addView(presetRow)
        root.addView(presetScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(20) })

        // ---- 5 Vertical Band Sliders ----
        val defaultFreqs = arrayOf("60Hz", "230Hz", "910Hz", "3600Hz", "14000Hz")
        val bandCount = try { eqInst?.numberOfBands?.toInt()?.coerceIn(1, 10) ?: 5 } catch (_: Exception) { 5 }
        if (bandLevels.size != bandCount) {
            bandLevels = ShortArray(bandCount) { i -> bandLevels.getOrNull(i) ?: 0 }
        }
        val span = (maxBandMb - minBandMb).coerceAtLeast(1).toFloat()

        val bandsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        for (b in 0 until bandCount) {
            val freqLabel = try {
                val mHz = eqInst?.getCenterFreq(b.toShort()) ?: 0
                if (mHz > 0) "${mHz / 1000}Hz" else defaultFreqs.getOrElse(b) { "${b + 1}" }
            } catch (_: Exception) {
                defaultFreqs.getOrElse(b) { "${b + 1}" }
            }
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val initFrac = (((bandLevels[b].toInt()) - minBandMb) / span).coerceIn(0f, 1f)
            val slider = VerticalEqSlider(act, initFrac, currentAccent, trackOff, fillOff, thumbOff) { f ->
                if (!enabled) enabled = true
                selectedPreset = -1
                val mb = (minBandMb + f * span).roundToInt().coerceIn(minBandMb, maxBandMb).toShort()
                bandLevels[b] = mb
                try {
                    eq?.enabled = true
                    eq?.setBandLevel(b.toShort(), mb)
                } catch (_: Exception) {}
                savePrefs()
                refreshEnabledUi()
            }
            bandSliders.add(slider)
            col.addView(slider, LinearLayout.LayoutParams(dp(44), dp(158)))

            val fTv = TextView(act).apply {
                text = freqLabel
                textSize = 12f
                setTextColor(fgSecondary)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, 0)
            }
            col.addView(fTv)
            bandsRow.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(bandsRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(20) })

        // ---- Reverb Row ----
        val reverbRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(16))
        }
        reverbRow.addView(TextView(act).apply {
            text = "Reverb"
            textSize = 15.5f
            setTextColor(fgPrimary)
            setPadding(0, 0, dp(22), 0)
        })
        reverbValTv = TextView(act).apply {
            text = REVERB_NAMES.getOrElse(reverbIdx) { "None" }
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(currentAccent)
            setPadding(0, dp(4), dp(14), dp(4))
        }
        val arrowTv = TextView(act).apply {
            text = "\u25BC"
            textSize = 11f
            setTextColor(fgPrimary)
            setPadding(dp(2), dp(4), dp(10), dp(4))
        }
        val reverbClick = View.OnClickListener {
            AlertDialog.Builder(act)
                .setTitle("Reverb")
                .setSingleChoiceItems(REVERB_NAMES, reverbIdx) { d2, which ->
                    if (!enabled && which > 0) enabled = true
                    reverbIdx = which
                    reverbValTv.text = REVERB_NAMES[which]
                    savePrefs()
                    applyAll()
                    refreshEnabledUi()
                    d2.dismiss()
                }
                .show()
        }
        reverbValTv.setOnClickListener(reverbClick)
        arrowTv.setOnClickListener(reverbClick)
        reverbRow.addView(reverbValTv)
        reverbRow.addView(arrowTv)
        root.addView(reverbRow)

        // ---- Theme-Matched Divider ----
        divView = View(act).apply { setBackgroundColor(withAlpha(currentAccent, 70)) }
        root.addView(divView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
        ).apply { bottomMargin = dp(16) })

        // ---- Bottom Row: BassBooster & Virtualizer ----
        val fxRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val bassCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val bassHeader = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bassHeader.addView(TextView(act).apply {
            text = "BassBooster"
            textSize = 15f
            setTextColor(fgPrimary)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bassValTv = TextView(act).apply {
            text = "${bassStrength / 10}%"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(currentAccent)
        }
        bassHeader.addView(bassValTv)
        bassCol.addView(bassHeader)

        bassSlider = HorizontalFxSlider(act, bassStrength / 1000f, currentAccent, trackOff, fillOff, thumbOff) { f ->
            if (!enabled) enabled = true
            bassStrength = (f * 1000f).roundToInt().coerceIn(0, 1000)
            bassValTv.text = "${bassStrength / 10}%"
            try {
                bass?.enabled = bassStrength > 0
                if (bass?.strengthSupported == true) bass?.setStrength(bassStrength.toShort())
            } catch (_: Exception) {}
            savePrefs()
            refreshEnabledUi()
        }
        bassCol.addView(bassSlider, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(34)
        ).apply { topMargin = dp(6) })

        val virtCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val virtHeader = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        virtHeader.addView(TextView(act).apply {
            text = "Virtualizer"
            textSize = 15f
            setTextColor(fgPrimary)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        virtValTv = TextView(act).apply {
            text = "${virtStrength / 10}%"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(currentAccent)
        }
        virtHeader.addView(virtValTv)
        virtCol.addView(virtHeader)

        virtSlider = HorizontalFxSlider(act, virtStrength / 1000f, currentAccent, trackOff, fillOff, thumbOff) { f ->
            if (!enabled) enabled = true
            virtStrength = (f * 1000f).roundToInt().coerceIn(0, 1000)
            virtValTv.text = "${virtStrength / 10}%"
            try {
                virt?.enabled = virtStrength > 0
                if (virt?.strengthSupported == true) virt?.setStrength(virtStrength.toShort())
            } catch (_: Exception) {}
            savePrefs()
            refreshEnabledUi()
        }
        virtCol.addView(virtSlider, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(34)
        ).apply { topMargin = dp(6) })

        fxRow.addView(bassCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(16)
        })
        fxRow.addView(virtCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(fxRow)

        refreshEnabledUi()

        val rgbAnim: ValueAnimator? = if (isRgbTheme) {
            ValueAnimator.ofArgb(
                0xFF00E5FF.toInt(), 0xFF2979FF.toInt(), 0xFFD500F9.toInt(),
                0xFFFF4081.toInt(), 0xFFFFEA00.toInt(), 0xFF00E676.toInt(), 0xFF00E5FF.toInt()
            ).apply {
                duration = 4200L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    applyThemeAccent(anim.animatedValue as Int)
                }
            }
        } else null

        val wrap = ScrollView(act).apply { addView(root) }
        val dialog = AlertDialog.Builder(act).setView(wrap).create()
        dlg = dialog
        dialog.setOnDismissListener {
            try { rgbAnim?.cancel() } catch (_: Exception) {}
        }
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        rgbAnim?.start()
        try {
            val lp = dialog.window?.attributes
            if (lp != null) {
                lp.width = (act.resources.displayMetrics.widthPixels * 0.94f).toInt()
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT
                dialog.window?.attributes = lp
            }
        } catch (_: Exception) {}
    }
}
