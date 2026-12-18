package com.raj.rajplayer

import android.app.Activity
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

class CpuInfoActivity : Activity() {

    private data class CoreInfo(
        val index: Int,
        val implementer: String,
        val part: String,
        val archName: String,
        val minKhz: Long,
        val maxKhz: Long,
        val curKhz: Long,
        val online: Boolean,
        val capacity: Int,
        val governor: String,
        val driver: String
    )

    private data class GpuInfo(
        val vendor: String,
        val renderer: String,
        val version: String,
        val maxHz: Long,
        val curHz: Long
    )

    private data class LiveSnapshot(
        val cores: List<CoreInfo>,
        val peakKhz: Long,
        val minKhz: Long,
        val activeCores: Int,
        val totalCores: Int,
        val totalRamBytes: Long,
        val availRamBytes: Long,
        val swapTotalBytes: Long,
        val swapFreeBytes: Long,
        val cpuLoadPct: Int,
        val batText: String,
        val batTempStr: String,
        val thermalLabel: String,
        val thermalColorHex: String,
        val gpuCurHz: Long
    )

    private data class CoreRowViews(
        val speedTv: TextView,
        val rangeTv: TextView,
        val fillView: View,
        val emptyView: View
    )

    private data class Section(
        val title: String,
        val accentHex: String,
        val rows: List<Pair<String, String>>
    )

    private data class FullReport(
        val warnings: List<String>,
        val live: LiveSnapshot,
        val gpu: GpuInfo,
        val ramMarketingGb: Int,
        val storageTotal: Long,
        val storageAvail: Long,
        val storageMarketingGb: Int,
        val topArchLabel: String,
        val is64Bit: Boolean,
        val clusterSummary: String,
        val governorSummary: String,
        val sections: List<Section>,
        val plainText: String
    )

    private val io = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var contentBox: LinearLayout

    private var latestPlain = ""
    private var uiBuilt = false
    private var activeResumed = false
    private var prevCpuTotal = -1L
    private var prevCpuIdle = -1L
    private val prevTimeInState = HashMap<Int, Map<Long, Long>>()
    private var policyDirCache: Map<Int, File> = emptyMap()
    private var staticCoreMeta: Map<Int, Triple<String, String, String>> = emptyMap()
    private var knownTotalCores = 0

    // Live-updating UI refs (updated in-place without resetting scroll)
    private var heroClockMainTv: TextView? = null
    private var heroClockSubTv: TextView? = null
    private var heroThermalTv: TextView? = null
    private var clockSummaryTv: TextView? = null
    private var liveRamTextTv: TextView? = null
    private var liveRamFill: View? = null
    private var liveRamEmpty: View? = null
    private var liveThermalRowTv: TextView? = null
    private var liveBatteryRowTv: TextView? = null
    private var liveGpuClockTv: TextView? = null
    private val coreViews = LinkedHashMap<Int, CoreRowViews>()

    private val liveTick: Runnable = object : Runnable {
        override fun run() {
            if (!activeResumed || isFinishing || isDestroyed) return
            io.execute {
                val snap = collectLiveSnapshot()
                runOnUiThread {
                    if (!activeResumed || isFinishing || isDestroyed) return@runOnUiThread
                    applyLiveSnapshot(snap)
                    mainHandler.postDelayed(liveTick, 1200L)
                }
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#0B0F17")
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor("#0B0F17")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            val top = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(android.view.WindowInsets.Type.systemBars()).top
            } else insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(android.view.WindowInsets.Type.systemBars()).bottom
            } else insets.systemWindowInsetBottom
            v.setPadding(0, top, 0, bottom)
            insets
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#111827"))
        }
        val backBtn = TextView(this).apply {
            text = "\u2190"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(dp(6), dp(4), dp(14), dp(4))
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "Real CPU & Hardware Info"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleCol.addView(TextView(this).apply {
            text = "Live Clocks • Kernel Silicon IDs • GPU Driver"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
        })
        val refreshBtn = TextView(this).apply {
            text = "\u21BB"
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(10), dp(4), dp(12), dp(4))
            setOnClickListener { loadFullReport() }
        }
        val copyBtn = TextView(this).apply {
            text = "Copy"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0B0F17"))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#22C55E"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                if (latestPlain.isNotEmpty()) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Real CPU Info", latestPlain))
                    Toast.makeText(this@CpuInfoActivity, "Real hardware report copied", Toast.LENGTH_SHORT).show()
                }
            }
        }
        topBar.addView(backBtn)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(refreshBtn)
        topBar.addView(copyBtn)
        root.addView(topBar)

        val sv = ScrollView(this)
        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(26))
        }
        sv.addView(contentBox)
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        loadFullReport()
    }

    override fun onResume() {
        super.onResume()
        activeResumed = true
        if (uiBuilt) {
            mainHandler.removeCallbacks(liveTick)
            mainHandler.postDelayed(liveTick, 600L)
        }
    }

    override fun onPause() {
        activeResumed = false
        mainHandler.removeCallbacks(liveTick)
        super.onPause()
    }

    override fun onDestroy() {
        activeResumed = false
        mainHandler.removeCallbacks(liveTick)
        io.shutdownNow()
        super.onDestroy()
    }

    private fun loadFullReport() {
        mainHandler.removeCallbacks(liveTick)
        uiBuilt = false
        contentBox.removeAllViews()
        coreViews.clear()
        contentBox.addView(TextView(this).apply {
            text = "Reading Linux kernel, CPU clocks, silicon IDs & GPU driver..."
            textSize = 14f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(dp(4), dp(16), dp(4), dp(16))
        })
        io.execute {
            val report = collectFullReport()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                latestPlain = report.plainText
                renderFullReport(report)
                uiBuilt = true
                if (activeResumed) {
                    mainHandler.removeCallbacks(liveTick)
                    mainHandler.postDelayed(liveTick, 1200L)
                }
            }
        }
    }

    private fun renderFullReport(report: FullReport) {
        contentBox.removeAllViews()
        coreViews.clear()

        // 1. Authenticity / Spoof Check Banner
        val hasWarn = report.warnings.isNotEmpty()
        val banner = makeCard(
            if (hasWarn) "#2B1416" else "#0F291E",
            if (hasWarn) "#EF4444" else "#22C55E"
        )
        banner.addView(TextView(this).apply {
            text = if (hasWarn) "\u26A0 POSSIBLE SPOOFED / MISMATCHED SPECS" else "\u2713 REAL HARDWARE VERIFIED"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (hasWarn) "#FCA5A5" else "#86EFAC"))
        })
        banner.addView(TextView(this).apply {
            text = if (hasWarn) {
                report.warnings.joinToString("\n\u2022 ", prefix = "\u2022 ")
            } else {
                "CPU silicon IDs, GPU driver, kernel RAM/storage & board identifiers match without fake build.prop edits."
            }
            textSize = 12f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, dp(4), 0, 0)
        })
        contentBox.addView(banner)

        // 2. Quick 2x2 Hero Dashboard
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(8) }
        }
        val clockHero = makeMetricTile("PEAK CLOCK SPEED", "#38BDF8")
        heroClockMainTv = clockHero.second
        heroClockSubTv = clockHero.third
        heroClockMainTv?.text = if (report.live.peakKhz > 0) formatKhz(report.live.peakKhz) else "Kernel Locked"
        heroClockSubTv?.text = if (report.live.minKhz > 0 && report.live.peakKhz > 0) {
            "Range: ${formatKhz(report.live.minKhz)} – ${formatKhz(report.live.peakKhz)}"
        } else {
            "${report.live.activeCores}/${report.live.totalCores} cores online"
        }

        val cpuHero = makeMetricTile("CPU SILICON", "#22C55E")
        cpuHero.second.text = "${report.live.totalCores} Cores • ${if (report.is64Bit) "64-bit" else "32-bit"}"
        cpuHero.third.text = report.topArchLabel

        row1.addView(clockHero.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
        row1.addView(cpuHero.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(4) })
        contentBox.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(10) }
        }
        val gpuHero = makeMetricTile("REAL GPU", "#A78BFA")
        gpuHero.second.text = report.gpu.renderer
        gpuHero.third.text = if (report.gpu.maxHz > 0) {
            "${report.gpu.vendor} • Max ${formatHz(report.gpu.maxHz)}"
        } else {
            report.gpu.vendor
        }

        val memHero = makeMetricTile("REAL RAM & THERMAL", "#F59E0B")
        memHero.second.text = "~${report.ramMarketingGb} GB RAM • ${report.storageMarketingGb} GB"
        heroThermalTv = memHero.third
        heroThermalTv?.text = "${report.live.batTempStr} • ${report.live.thermalLabel}"

        row2.addView(gpuHero.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
        row2.addView(memHero.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(4) })
        contentBox.addView(row2)

        // 3. Dedicated LIVE CLOCK SPEEDS & CORES Card
        contentBox.addView(sectionHeader("CPU CLOCK SPEEDS & CORES (LIVE)", "#38BDF8"))
        val clockCard = makeCard("#111827", "#1F2D42")

        clockSummaryTv = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, 0, 0, dp(6))
        }
        clockCard.addView(clockSummaryTv)

        if (report.clusterSummary.isNotEmpty()) {
            clockCard.addView(TextView(this).apply {
                text = report.clusterSummary
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, dp(8))
            })
        }

        if (report.governorSummary.isNotEmpty()) {
            clockCard.addView(TextView(this).apply {
                text = report.governorSummary
                textSize = 11f
                setTextColor(Color.parseColor("#9CA3AF"))
                setPadding(0, 0, 0, dp(8))
            })
        }

        for (c in report.live.cores) {
            val coreBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            val topLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val nameTv = TextView(this).apply {
                text = "CPU ${c.index}  •  ${c.archName}"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E5E7EB"))
            }
            val speedTv = TextView(this).apply {
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#38BDF8"))
            }
            topLine.addView(nameTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            topLine.addView(speedTv)
            coreBox.addView(topLine)

            val rangeTv = TextView(this).apply {
                textSize = 11f
                setTextColor(Color.parseColor("#9CA3AF"))
                setPadding(0, dp(1), 0, dp(4))
            }
            coreBox.addView(rangeTv)

            val barPair = makeBar("#1E293B", "#38BDF8")
            coreBox.addView(barPair.first)
            clockCard.addView(coreBox)

            coreViews[c.index] = CoreRowViews(speedTv, rangeTv, barPair.second, barPair.third)
        }
        contentBox.addView(clockCard)

        // 4. Visual Live RAM & Storage Card
        contentBox.addView(sectionHeader("REAL RAM & FLASH STORAGE", "#F59E0B"))
        val memCard = makeCard("#111827", "#1F2937")
        liveRamTextTv = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(5))
        }
        memCard.addView(liveRamTextTv)
        val ramBar = makeBar("#1E293B", "#F59E0B")
        liveRamFill = ramBar.second
        liveRamEmpty = ramBar.third
        memCard.addView(ramBar.first)

        val storageUsed = (report.storageTotal - report.storageAvail).coerceAtLeast(0L)
        val storagePct = if (report.storageTotal > 0) ((storageUsed * 100f) / report.storageTotal).coerceIn(1f, 100f) else 0f
        memCard.addView(TextView(this).apply {
            text = "Internal Storage: ${formatBytes(storageUsed)} / ${formatBytes(report.storageTotal)} (~${report.storageMarketingGb} GB flash • Free: ${formatBytes(report.storageAvail)})"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, dp(10), 0, dp(5))
        })
        val stBar = makeBar("#1E293B", "#22C55E")
        updateBar(stBar.second, stBar.third, storagePct)
        memCard.addView(stBar.first)
        contentBox.addView(memCard)

        // 5. All Detailed Hardware Sections (preserving every existing detail + new useful items)
        for (sec in report.sections) {
            contentBox.addView(sectionHeader(sec.title, sec.accentHex))
            val card = makeCard("#111827", "#1F2937")
            sec.rows.forEachIndexed { idx, (k, v) ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, if (idx == 0) 0 else dp(6), 0, dp(6))
                }
                row.addView(TextView(this).apply {
                    text = k
                    textSize = 11f
                    setTextColor(Color.parseColor("#9CA3AF"))
                })
                val valTv = TextView(this).apply {
                    text = v
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(1), 0, 0)
                }
                if (k == "Thermal Status (Live)") liveThermalRowTv = valTv
                if (k == "Battery, Temp & Power (Live)") liveBatteryRowTv = valTv
                if (k == "GPU Clock Speed") liveGpuClockTv = valTv
                row.addView(valTv)
                card.addView(row)
                if (idx < sec.rows.lastIndex) {
                    card.addView(View(this).apply {
                        setBackgroundColor(Color.parseColor("#1F2937"))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    })
                }
            }
            contentBox.addView(card)
        }

        // Populate initial live values
        applyLiveSnapshot(report.live)
    }

    private fun applyLiveSnapshot(snap: LiveSnapshot) {
        if (snap.peakKhz > 0) {
            heroClockMainTv?.text = formatKhz(snap.peakKhz)
            val maxCur = snap.cores.mapNotNull { it.curKhz.takeIf { f -> f > 0 } }.maxOrNull() ?: -1L
            heroClockSubTv?.text = if (maxCur > 0) {
                "Live Max: ${formatKhz(maxCur)}  |  Min: ${if (snap.minKhz > 0) formatKhz(snap.minKhz) else "-"}"
            } else if (snap.minKhz > 0) {
                "Range: ${formatKhz(snap.minKhz)} – ${formatKhz(snap.peakKhz)}"
            } else {
                "${snap.activeCores}/${snap.totalCores} cores online"
            }
        }
        heroThermalTv?.text = "${snap.batTempStr} • ${snap.thermalLabel}"
        heroThermalTv?.setTextColor(Color.parseColor(snap.thermalColorHex))

        val summaryParts = mutableListOf<String>()
        summaryParts.add("Online: ${snap.activeCores}/${snap.totalCores} cores")
        if (snap.minKhz > 0 && snap.peakKhz > 0) {
            summaryParts.add("Range: ${formatKhz(snap.minKhz)} – ${formatKhz(snap.peakKhz)}")
        }
        if (snap.cpuLoadPct >= 0) {
            summaryParts.add("CPU Load: ${snap.cpuLoadPct}%")
        }
        clockSummaryTv?.text = summaryParts.joinToString("  •  ")

        for (c in snap.cores) {
            val rv = coreViews[c.index] ?: continue
            val speedStr = when {
                !c.online -> "Offline"
                c.curKhz > 0 -> formatKhz(c.curKhz)
                c.maxKhz > 0 -> "Max ${formatKhz(c.maxKhz)}"
                else -> "SELinux Locked"
            }
            rv.speedTv.text = speedStr
            rv.speedTv.setTextColor(
                Color.parseColor(
                    when {
                        !c.online -> "#6B7280"
                        c.curKhz > 0 -> "#38BDF8"
                        c.maxKhz > 0 -> "#22C55E"
                        else -> "#9CA3AF"
                    }
                )
            )
            val minS = if (c.minKhz > 0) formatKhz(c.minKhz) else "-"
            val maxS = if (c.maxKhz > 0) formatKhz(c.maxKhz) else "-"
            val capS = if (c.capacity > 0) " • Cap: ${c.capacity}" else ""
            val govS = if (c.governor.isNotEmpty()) " • ${c.governor}" else ""
            rv.rangeTv.text = "Min: $minS  |  Max: $maxS$capS$govS"

            val pct = when {
                !c.online -> 0f
                c.curKhz > 0 && c.maxKhz > 0 -> ((c.curKhz.toFloat() / c.maxKhz.toFloat()) * 100f).coerceIn(5f, 100f)
                c.maxKhz > 0 && snap.peakKhz > 0 -> ((c.maxKhz.toFloat() / snap.peakKhz.toFloat()) * 100f).coerceIn(10f, 100f)
                else -> 0f
            }
            updateBar(rv.fillView, rv.emptyView, pct)
        }

        val usedRam = (snap.totalRamBytes - snap.availRamBytes).coerceAtLeast(0L)
        val ramPct = if (snap.totalRamBytes > 0) ((usedRam * 100f) / snap.totalRamBytes).coerceIn(1f, 100f) else 0f
        val zramSuffix = if (snap.swapTotalBytes > 0) {
            val swapUsed = (snap.swapTotalBytes - snap.swapFreeBytes).coerceAtLeast(0L)
            "\nZRAM / Swap (Virtual): ${formatBytes(swapUsed)} / ${formatBytes(snap.swapTotalBytes)}"
        } else ""
        liveRamTextTv?.text =
            "RAM: ${formatBytes(usedRam)} / ${formatBytes(snap.totalRamBytes)} (${ramPct.toInt()}% used • Free: ${formatBytes(snap.availRamBytes)})$zramSuffix"
        liveRamFill?.let { f -> liveRamEmpty?.let { e -> updateBar(f, e, ramPct) } }

        liveThermalRowTv?.text = snap.thermalLabel
        liveThermalRowTv?.setTextColor(Color.parseColor(snap.thermalColorHex))
        liveBatteryRowTv?.text = snap.batText
        if (snap.gpuCurHz > 0) {
            liveGpuClockTv?.let { tv ->
                val baseText = tv.text.toString().substringBefore(" • Live:")
                tv.text = "$baseText • Live: ${formatHz(snap.gpuCurHz)}"
            }
        }
    }

    private fun makeCard(bgHex: String, strokeHex: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                setStroke(dp(1), Color.parseColor(strokeHex))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
    }

    private fun makeMetricTile(label: String, accentHex: String): Triple<LinearLayout, TextView, TextView> {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#131C2B"))
                setStroke(dp(1), Color.parseColor("#1F2D42"))
                cornerRadius = dp(12).toFloat()
            }
        }
        card.addView(TextView(this).apply {
            text = label
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(accentHex))
        })
        val mainTv = TextView(this).apply {
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(3), 0, dp(2))
        }
        val subTv = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#9CA3AF"))
        }
        card.addView(mainTv)
        card.addView(subTv)
        return Triple(card, mainTv, subTv)
    }

    private fun makeBar(trackHex: String, fillHex: String): Triple<LinearLayout, View, View> {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 100f
            background = GradientDrawable().apply {
                setColor(Color.parseColor(trackHex))
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6))
        }
        val fill = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor(fillHex))
                cornerRadius = dp(4).toFloat()
            }
        }
        val empty = View(this)
        track.addView(fill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
        track.addView(empty, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100f))
        return Triple(track, fill, empty)
    }

    private fun updateBar(fill: View, empty: View, pct: Float) {
        val clamped = pct.coerceIn(0f, 100f)
        val fp = fill.layoutParams as LinearLayout.LayoutParams
        val ep = empty.layoutParams as LinearLayout.LayoutParams
        if (fp.weight != clamped) {
            fp.weight = clamped
            ep.weight = 100f - clamped
            fill.layoutParams = fp
            empty.layoutParams = ep
        }
    }

    private fun sectionHeader(title: String, colorHex: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(colorHex))
            setPadding(dp(2), dp(8), dp(2), dp(6))
        }
    }

    private fun collectFullReport(): FullReport {
        val cpuinfoText = readTextSafe("/proc/cpuinfo")
        policyDirCache = discoverPolicyDirs()
        staticCoreMeta = parseCpuinfoMeta(cpuinfoText)
        knownTotalCores = detectTotalCores(staticCoreMeta)

        val live = collectLiveSnapshot()
        val cores = live.cores

        val cpuFeatures = extractCpuinfoField(cpuinfoText, "Features")
        val bogoMips = extractCpuinfoField(cpuinfoText, "BogoMIPS")
        val cpuHardwareLine = extractCpuinfoField(cpuinfoText, "Hardware")
        val kernelVer = readTextSafe("/proc/version").trim()
        val gpu = queryRealGpu()

        // Low-level SoC / Board identifiers
        val socId = readTextSafe("/sys/devices/system/soc/soc0/soc_id").trim()
        val socMachine = readTextSafe("/sys/devices/system/soc/soc0/machine").trim()
        val socFamily = readTextSafe("/sys/devices/system/soc/soc0/family").trim()
        val boardPlatform = getProp("ro.board.platform")
        val chipName = firstNonEmpty(
            getProp("ro.vendor.qti.soc_name"),
            getProp("ro.vendor.qti.soc_model"),
            getProp("ro.hardware.chipname"),
            getProp("ro.mediatek.platform"),
            getProp("ro.soc.model"),
            if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else ""
        )
        val socManuf = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else ""

        val clusterSummary = buildClusterSummary(cores)
        val governors = cores.mapNotNull { it.governor.takeIf { g -> g.isNotEmpty() } }.distinct()
        val drivers = cores.mapNotNull { it.driver.takeIf { d -> d.isNotEmpty() } }.distinct()
        val governorSummary = buildList {
            if (governors.isNotEmpty()) add("Governor: ${governors.joinToString(", ")}")
            if (drivers.isNotEmpty()) add("Driver: ${drivers.joinToString(", ")}")
        }.joinToString("  •  ")

        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val is64 = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
        val ramMarketingGb = nearestStandardRamGb(live.totalRamBytes)

        val stat = StatFs(Environment.getDataDirectory().path)
        val storageTotal = stat.totalBytes
        val storageAvail = stat.availableBytes
        val storageMarketingGb = nearestStandardStorageGb(storageTotal)

        // Real Display hardware + HDR
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        val disp = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        @Suppress("DEPRECATION")
        disp?.getRealMetrics(dm)
        var physRes = "${dm.widthPixels} x ${dm.heightPixels} px"
        var refreshInfo = ""
        var hdrInfo = "SDR only"
        if (Build.VERSION.SDK_INT >= 23 && disp != null) {
            try {
                val cur = disp.mode
                physRes = "${cur.physicalWidth} x ${cur.physicalHeight} px"
                val rates = disp.supportedModes
                    .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
                    .map { it.refreshRate.toInt() }
                    .distinct()
                    .sorted()
                refreshInfo = "${cur.refreshRate.toInt()} Hz (Supported: ${rates.joinToString("/")} Hz)"
            } catch (_: Throwable) { }
        }
        if (Build.VERSION.SDK_INT >= 24 && disp != null) {
            try {
                @Suppress("DEPRECATION")
                val types = disp.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
                val names = types.toList().mapNotNull {
                    when (it) {
                        1 -> "Dolby Vision"
                        2 -> "HDR10"
                        3 -> "HLG"
                        4 -> "HDR10+"
                        else -> null
                    }
                }.distinct()
                if (names.isNotEmpty()) hdrInfo = names.joinToString(", ")
            } catch (_: Throwable) { }
        }
        val diagIn = if (dm.xdpi > 0 && dm.ydpi > 0) {
            val wIn = dm.widthPixels / dm.xdpi.toDouble()
            val hIn = dm.heightPixels / dm.ydpi.toDouble()
            String.format(Locale.US, "%.2f\"", hypot(wIn, hIn))
        } else "N/A"

        val vulkanVer = try {
            val feats = packageManager.systemAvailableFeatures
            val vf = feats.firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
            if (vf != null && Build.VERSION.SDK_INT >= 24) {
                val v = vf.version
                "Vulkan ${(v shr 22) and 0x3ff}.${(v shr 12) and 0x3ff}.${v and 0xfff}"
            } else "Not reported"
        } catch (_: Throwable) { "N/A" }

        // Spoof / mismatch checks
        val warnings = mutableListOf<String>()
        val reportedStr = "${Build.BRAND} ${Build.MODEL} $socManuf $chipName".lowercase(Locale.US)
        val gpuLower = "${gpu.vendor} ${gpu.renderer}".lowercase(Locale.US)
        if ((reportedStr.contains("snapdragon") || reportedStr.contains("qualcomm")) &&
            (gpuLower.contains("mali") || gpuLower.contains("powervr"))
        ) {
            warnings.add("Reported Qualcomm/Snapdragon does NOT match real GPU (${gpu.renderer}).")
        }
        if ((reportedStr.contains("dimensity") || reportedStr.contains("helio") || reportedStr.contains("mediatek")) &&
            gpuLower.contains("adreno")
        ) {
            warnings.add("Reported MediaTek does NOT match real GPU (${gpu.renderer}).")
        }
        val kMatch = Regex("""Linux version (\d+)\.(\d+)""").find(kernelVer)
        if (kMatch != null) {
            val kMajor = kMatch.groupValues[1].toIntOrNull() ?: 0
            val kMinor = kMatch.groupValues[2].toIntOrNull() ?: 0
            if (Build.VERSION.SDK_INT >= 33 && (kMajor < 4 || (kMajor == 4 && kMinor < 14))) {
                warnings.add("Claims Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) on very old Linux kernel $kMajor.$kMinor.")
            }
        }
        if (cores.isNotEmpty() && cores.all { it.part.equals("0xd03", true) || it.part.equals("0xd04", true) } &&
            Build.VERSION.SDK_INT >= 33
        ) {
            warnings.add("Silicon cores are legacy Cortex-A53/A35 despite modern Android ${Build.VERSION.RELEASE} label.")
        }

        val topArchLabel = cores
            .sortedWith(compareByDescending<CoreInfo> { it.maxKhz }.thenByDescending { it.capacity })
            .firstOrNull()?.archName ?: "ARM"

        val cpuRows = mutableListOf<Pair<String, String>>()
        cpuRows.add("Real CPU Cores" to "${live.totalCores} Cores (${if (is64) "64-bit ARM" else "32-bit"})")
        if (live.minKhz > 0 && live.peakKhz > 0) {
            cpuRows.add("Clock Speed Range" to "${formatKhz(live.minKhz)} – ${formatKhz(live.peakKhz)}")
        } else if (live.peakKhz > 0) {
            cpuRows.add("Peak Clock Speed" to formatKhz(live.peakKhz))
        }
        cpuRows.add("Silicon Architecture (Unspoofable)" to clusterSummary)
        cpuRows.add("Supported ABIs" to abis)
        if (bogoMips.isNotEmpty()) cpuRows.add("BogoMIPS" to bogoMips)
        if (cpuFeatures.isNotEmpty()) cpuRows.add("CPU ISA Features" to cpuFeatures)

        val chipRows = mutableListOf<Pair<String, String>>()
        val kernelSoc = listOfNotNull(
            socMachine.takeIf { it.isNotEmpty() },
            socFamily.takeIf { it.isNotEmpty() }?.let { "Family: $it" },
            socId.takeIf { it.isNotEmpty() }?.let { "ID: $it" }
        ).joinToString(" • ")
        if (kernelSoc.isNotEmpty()) chipRows.add("Kernel SoC Node (/sys/soc0)" to kernelSoc)
        if (boardPlatform.isNotEmpty()) chipRows.add("Board Platform (ro.board.platform)" to boardPlatform)
        if (chipName.isNotEmpty()) chipRows.add("Chipset / SoC Model" to "$socManuf $chipName".trim())
        if (cpuHardwareLine.isNotEmpty()) chipRows.add("/proc/cpuinfo Hardware" to cpuHardwareLine)
        chipRows.add("Hardware / Board" to "${Build.HARDWARE} / ${Build.BOARD}")
        if (Build.BOOTLOADER.isNotBlank() && !Build.BOOTLOADER.equals("unknown", true)) {
            chipRows.add("Bootloader" to Build.BOOTLOADER)
        }

        val gpuRows = mutableListOf<Pair<String, String>>()
        gpuRows.add("Real GPU Renderer (EGL Driver)" to gpu.renderer)
        gpuRows.add("Real GPU Vendor" to gpu.vendor)
        if (gpu.maxHz > 0 || gpu.curHz > 0) {
            val gClock = buildList {
                if (gpu.maxHz > 0) add("Max: ${formatHz(gpu.maxHz)}")
                if (gpu.curHz > 0) add("Live: ${formatHz(gpu.curHz)}")
            }.joinToString(" • ")
            gpuRows.add("GPU Clock Speed" to gClock)
        }
        gpuRows.add("OpenGL ES Version" to gpu.version)
        gpuRows.add("Vulkan Hardware" to vulkanVer)

        val sysRows = mutableListOf<Pair<String, String>>()
        sysRows.add("Thermal Status (Live)" to live.thermalLabel)
        sysRows.add("Battery, Temp & Power (Live)" to live.batText)
        sysRows.add("Physical Display" to "$physRes • $diagIn • ${dm.densityDpi} dpi")
        if (refreshInfo.isNotEmpty()) sysRows.add("Refresh Rate" to refreshInfo)
        sysRows.add("HDR Display Support" to hdrInfo)
        sysRows.add("Linux Kernel (/proc/version)" to kernelVer.ifEmpty { System.getProperty("os.version") ?: "N/A" })
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SECURITY_PATCH.isNotBlank()) {
            sysRows.add("Security Patch" to Build.VERSION.SECURITY_PATCH)
        }
        sysRows.add("Reported Model (Editable in Settings)" to "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")

        val sections = listOf(
            Section("REAL CPU SILICON (KERNEL /proc/cpuinfo)", "#38BDF8", cpuRows),
            Section("REAL GPU CHIP (HARDWARE DRIVER)", "#A78BFA", gpuRows),
            Section("CHIPSET & BOARD IDENTIFIERS", "#22C55E", chipRows),
            Section("THERMAL, BATTERY, DISPLAY & KERNEL", "#94A3B8", sysRows)
        )

        val plain = buildString {
            append("Real CPU & Hardware Info\n")
            if (warnings.isNotEmpty()) {
                append("\n[WARNINGS]\n")
                warnings.forEach { append("- $it\n") }
            }
            append("\n[CLOCK SPEEDS]\n")
            for (c in cores) {
                val minS = if (c.minKhz > 0) formatKhz(c.minKhz) else "-"
                val maxS = if (c.maxKhz > 0) formatKhz(c.maxKhz) else "-"
                val curS = if (c.curKhz > 0) formatKhz(c.curKhz) else "Locked"
                append("CPU ${c.index} (${c.archName}): Min $minS | Max $maxS | Live $curS\n")
            }
            for (s in sections) {
                append("\n[${s.title}]\n")
                for ((k, v) in s.rows) append("$k: $v\n")
            }
            append("\n[REAL RAM & STORAGE]\n")
            append("Real Physical RAM: ${formatBytes(live.totalRamBytes)} usable (~$ramMarketingGb GB)\n")
            append("Real Internal Storage: ${formatBytes(storageTotal)} usable (~$storageMarketingGb GB) • Free: ${formatBytes(storageAvail)}\n")
        }.trim()

        return FullReport(
            warnings = warnings,
            live = live,
            gpu = gpu,
            ramMarketingGb = ramMarketingGb,
            storageTotal = storageTotal,
            storageAvail = storageAvail,
            storageMarketingGb = storageMarketingGb,
            topArchLabel = topArchLabel,
            is64Bit = is64,
            clusterSummary = clusterSummary,
            governorSummary = governorSummary,
            sections = sections,
            plainText = plain
        )
    }

    private fun collectLiveSnapshot(): LiveSnapshot {
        val total = knownTotalCores.coerceAtLeast(Runtime.getRuntime().availableProcessors())
        val onlineSet = parseCpuList(readTextSafe("/sys/devices/system/cpu/online").trim())
        val cores = mutableListOf<CoreInfo>()

        for (i in 0 until total) {
            val meta = staticCoreMeta[i]
            val impl = meta?.first ?: ""
            val part = meta?.second ?: ""
            val arch = meta?.third ?: "ARM Core"
            val pDir = policyDirCache[i]
            val cDir = File("/sys/devices/system/cpu/cpu$i/cpufreq")

            val availRange = readAvailFreqRange(cDir, pDir)
            val tisMap = readTimeInState(cDir, pDir)

            var minF = firstPositive(
                readLongSafe(File(cDir, "cpuinfo_min_freq")),
                readLongSafe(File(cDir, "scaling_min_freq")),
                pDir?.let { readLongSafe(File(it, "cpuinfo_min_freq")) } ?: -1L,
                pDir?.let { readLongSafe(File(it, "scaling_min_freq")) } ?: -1L,
                availRange.first,
                tisMap.keys.minOrNull() ?: -1L
            )
            var maxF = firstPositive(
                readLongSafe(File(cDir, "cpuinfo_max_freq")),
                readLongSafe(File(cDir, "scaling_max_freq")),
                pDir?.let { readLongSafe(File(it, "cpuinfo_max_freq")) } ?: -1L,
                pDir?.let { readLongSafe(File(it, "scaling_max_freq")) } ?: -1L,
                availRange.second,
                tisMap.keys.maxOrNull() ?: -1L
            )
            var curF = firstPositive(
                readLongSafe(File(cDir, "scaling_cur_freq")),
                readLongSafe(File(cDir, "cpuinfo_cur_freq")),
                pDir?.let { readLongSafe(File(it, "scaling_cur_freq")) } ?: -1L,
                pDir?.let { readLongSafe(File(it, "cpuinfo_cur_freq")) } ?: -1L
            )
            if (curF <= 0 && tisMap.isNotEmpty()) {
                val prev = prevTimeInState[i]
                if (prev != null) {
                    var bestFreq = -1L
                    var bestDelta = 0L
                    for ((freq, ticks) in tisMap) {
                        val delta = ticks - (prev[freq] ?: 0L)
                        if (delta > bestDelta) {
                            bestDelta = delta
                            bestFreq = freq
                        }
                    }
                    if (bestFreq > 0) curF = bestFreq
                }
                prevTimeInState[i] = tisMap
            }
            if (minF > 0 && maxF > 0 && minF > maxF) {
                val tmp = minF; minF = maxF; maxF = tmp
            }

            val online = if (onlineSet.isNotEmpty()) onlineSet.contains(i) else {
                val o = readLongSafe(File("/sys/devices/system/cpu/cpu$i/online"))
                o != 0L
            }
            val cap = readLongSafe(File("/sys/devices/system/cpu/cpu$i/cpu_capacity")).toInt().coerceAtLeast(0)
            val gov = firstNonEmpty(
                readTextSafe(File(cDir, "scaling_governor").path).trim(),
                pDir?.let { readTextSafe(File(it, "scaling_governor").path).trim() } ?: ""
            )
            val drv = firstNonEmpty(
                readTextSafe(File(cDir, "scaling_driver").path).trim(),
                pDir?.let { readTextSafe(File(it, "scaling_driver").path).trim() } ?: ""
            )

            cores.add(CoreInfo(i, impl, part, arch, minF, maxF, curF, online, cap, gov, drv))
        }

        val peakKhz = cores.mapNotNull { it.maxKhz.takeIf { f -> f > 0 } }.maxOrNull()
            ?: cores.mapNotNull { it.curKhz.takeIf { f -> f > 0 } }.maxOrNull() ?: -1L
        val minKhz = cores.mapNotNull { it.minKhz.takeIf { f -> f > 0 } }.minOrNull() ?: -1L
        val activeCount = cores.count { it.online }

        // RAM live
        val meminfo = readTextSafe("/proc/meminfo")
        val memTotalKb = parseMeminfoKb(meminfo, "MemTotal")
        val memAvailKb = parseMeminfoKb(meminfo, "MemAvailable")
        val swapTotalKb = parseMeminfoKb(meminfo, "SwapTotal")
        val swapFreeKb = parseMeminfoKb(meminfo, "SwapFree")
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalRamBytes = if (memTotalKb > 0) memTotalKb * 1024L else mi.totalMem
        val availRamBytes = if (memAvailKb > 0) memAvailKb * 1024L else mi.availMem

        // CPU Load % from /proc/stat (if accessible)
        val cpuLoadPct = readCpuLoadPct()

        // Battery, temp & real-time power
        val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batTempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batVoltMv = batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val batLevel = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batScale = (batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val batPct = if (batLevel >= 0) (batLevel * 100 / batScale) else -1
        val batStatus = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val chargingStr = when (batStatus) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            else -> ""
        }
        val batHealthStr = when (batIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }
        val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawCurr = try {
            bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
        } catch (_: Throwable) { Int.MIN_VALUE }
        val currMa = if (rawCurr != Int.MIN_VALUE && rawCurr != 0) {
            if (abs(rawCurr) > 20_000) rawCurr / 1000.0 else rawCurr.toDouble()
        } else Double.NaN

        val tempStr = if (batTempTenths > 0) String.format(Locale.US, "%.1f°C", batTempTenths / 10.0) else "N/A"
        val batText = buildString {
            if (batPct >= 0) append("$batPct%")
            if (chargingStr.isNotEmpty()) append(" ($chargingStr)")
            if (batTempTenths > 0) append(" • $tempStr")
            if (batVoltMv > 0) append(" • ${batVoltMv} mV")
            if (!currMa.isNaN()) {
                val absMa = abs(currMa)
                append(String.format(Locale.US, " • %.0f mA", absMa))
                if (batVoltMv > 0) {
                    val watts = (absMa * batVoltMv) / 1_000_000.0
                    append(String.format(Locale.US, " (%.2f W)", watts))
                }
            }
            append(" • Health: $batHealthStr")
        }

        // Thermal throttling status
        val (thermalLabel, thermalHex) = readThermalStatus()
        val gpuCurHz = readGpuClockHz(false)

        return LiveSnapshot(
            cores = cores,
            peakKhz = peakKhz,
            minKhz = minKhz,
            activeCores = activeCount,
            totalCores = total,
            totalRamBytes = totalRamBytes,
            availRamBytes = availRamBytes,
            swapTotalBytes = swapTotalKb * 1024L,
            swapFreeBytes = swapFreeKb * 1024L,
            cpuLoadPct = cpuLoadPct,
            batText = batText,
            batTempStr = tempStr,
            thermalLabel = thermalLabel,
            thermalColorHex = thermalHex,
            gpuCurHz = gpuCurHz
        )
    }

    private fun readThermalStatus(): Pair<String, String> {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                return when (pm.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_NONE -> "Normal (Cool)" to "#86EFAC"
                    PowerManager.THERMAL_STATUS_LIGHT -> "Warm (Light)" to "#FDE68A"
                    PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Throttling" to "#F59E0B"
                    PowerManager.THERMAL_STATUS_SEVERE -> "Severe Throttling" to "#F87171"
                    PowerManager.THERMAL_STATUS_CRITICAL -> "Critical Heat" to "#EF4444"
                    PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> "Emergency Heat" to "#DC2626"
                    else -> "Normal" to "#86EFAC"
                }
            } catch (_: Throwable) { }
        }
        return "Normal" to "#86EFAC"
    }

    private fun readCpuLoadPct(): Int {
        val line = readTextSafe("/proc/stat").lineSequence().firstOrNull { it.startsWith("cpu ") } ?: return -1
        val parts = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (parts.size < 4) return -1
        val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
        val total = parts.sum()
        val pct = if (prevCpuTotal >= 0 && total > prevCpuTotal) {
            val dt = total - prevCpuTotal
            val di = (idle - prevCpuIdle).coerceAtLeast(0L)
            (((dt - di) * 100L) / dt).toInt().coerceIn(0, 100)
        } else -1
        prevCpuTotal = total
        prevCpuIdle = idle
        return pct
    }

    private fun discoverPolicyDirs(): Map<Int, File> {
        val map = HashMap<Int, File>()
        val base = File("/sys/devices/system/cpu/cpufreq")
        val dirs = try {
            base.listFiles { f -> f.isDirectory && f.name.startsWith("policy") }
        } catch (_: Throwable) { null } ?: return map

        for (d in dirs) {
            val listText = firstNonEmpty(
                readTextSafe(File(d, "related_cpus").path).trim(),
                readTextSafe(File(d, "affected_cpus").path).trim()
            )
            val cpus = parseCpuList(listText)
            if (cpus.isNotEmpty()) {
                for (c in cpus) map[c] = d
            } else {
                val idx = d.name.removePrefix("policy").toIntOrNull()
                if (idx != null) map[idx] = d
            }
        }
        return map
    }

    private fun parseCpuList(raw: String): Set<Int> {
        val set = LinkedHashSet<Int>()
        if (raw.isBlank()) return set
        for (token in raw.split(',', ' ', '\t', '\n')) {
            val t = token.trim()
            if (t.isEmpty()) continue
            if ('-' in t) {
                val p = t.split('-')
                val a = p.getOrNull(0)?.toIntOrNull()
                val b = p.getOrNull(1)?.toIntOrNull()
                if (a != null && b != null && b >= a) {
                    for (k in a..b) set.add(k)
                }
            } else {
                t.toIntOrNull()?.let { set.add(it) }
            }
        }
        return set
    }

    private fun readAvailFreqRange(cDir: File, pDir: File?): Pair<Long, Long> {
        val raw = firstNonEmpty(
            readTextSafe(File(cDir, "scaling_available_frequencies").path).trim(),
            pDir?.let { readTextSafe(File(it, "scaling_available_frequencies").path).trim() } ?: ""
        )
        if (raw.isEmpty()) return -1L to -1L
        val nums = raw.split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }.filter { it > 0 }
        if (nums.isEmpty()) return -1L to -1L
        return (nums.minOrNull() ?: -1L) to (nums.maxOrNull() ?: -1L)
    }

    private fun readTimeInState(cDir: File, pDir: File?): Map<Long, Long> {
        val raw = firstNonEmpty(
            readTextSafe(File(cDir, "stats/time_in_state").path).trim(),
            pDir?.let { readTextSafe(File(it, "stats/time_in_state").path).trim() } ?: ""
        )
        if (raw.isEmpty()) return emptyMap()
        val map = LinkedHashMap<Long, Long>()
        for (line in raw.lineSequence()) {
            val p = line.trim().split(Regex("\\s+"))
            if (p.size >= 2) {
                val f = p[0].toLongOrNull()
                val t = p[1].toLongOrNull()
                if (f != null && f > 0 && t != null && t >= 0) map[f] = t
            }
        }
        return map
    }

    private fun readGpuClockHz(maxClock: Boolean): Long {
        val paths = if (maxClock) {
            listOf(
                "/sys/class/kgsl/kgsl-3d0/max_gpuclk",
                "/sys/class/kgsl/kgsl-3d0/devfreq/max_freq",
                "/sys/class/misc/mali0/device/devfreq/max_freq"
            )
        } else {
            listOf(
                "/sys/class/kgsl/kgsl-3d0/gpuclk",
                "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
                "/sys/class/misc/mali0/device/devfreq/cur_freq"
            )
        }
        for (p in paths) {
            val v = readLongSafe(File(p))
            if (v > 0) return v
        }
        return -1L
    }

    private fun detectTotalCores(meta: Map<Int, Triple<String, String, String>>): Int {
        val present = parseCpuList(readTextSafe("/sys/devices/system/cpu/present").trim()).size
        val possible = parseCpuList(readTextSafe("/sys/devices/system/cpu/possible").trim()).size
        val dirCount = try {
            File("/sys/devices/system/cpu").listFiles { f ->
                f.isDirectory && f.name.matches(Regex("cpu\\d+"))
            }?.size ?: 0
        } catch (_: Throwable) { 0 }
        return maxOf(present, possible, dirCount, meta.size, Runtime.getRuntime().availableProcessors())
    }

    private fun parseCpuinfoMeta(cpuinfo: String): Map<Int, Triple<String, String, String>> {
        val map = LinkedHashMap<Int, Triple<String, String, String>>()
        var curIdx = -1
        var impl = ""
        var part = ""

        fun flush() {
            if (curIdx >= 0) {
                map[curIdx] = Triple(impl, part, decodeArmCore(impl, part))
            }
        }

        for (raw in cpuinfo.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) {
                flush()
                curIdx = -1; impl = ""; part = ""
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val k = line.substring(0, colon).trim().lowercase(Locale.US)
            val v = line.substring(colon + 1).trim()
            when (k) {
                "processor" -> {
                    val idx = v.toIntOrNull()
                    if (idx != null) {
                        if (curIdx >= 0) flush()
                        curIdx = idx; impl = ""; part = ""
                    }
                }
                "cpu implementer" -> impl = v.lowercase(Locale.US)
                "cpu part" -> part = v.lowercase(Locale.US)
            }
        }
        flush()
        return map
    }

    private fun decodeArmCore(impl: String, part: String): String {
        if (impl == "0x41") {
            return when (part) {
                "0xd03" -> "ARM Cortex-A53"
                "0xd04" -> "ARM Cortex-A35"
                "0xd05" -> "ARM Cortex-A55"
                "0xd07" -> "ARM Cortex-A57"
                "0xd08" -> "ARM Cortex-A72"
                "0xd09" -> "ARM Cortex-A73"
                "0xd0a" -> "ARM Cortex-A75"
                "0xd0b" -> "ARM Cortex-A76"
                "0xd0d" -> "ARM Cortex-A77"
                "0xd41" -> "ARM Cortex-A78"
                "0xd44" -> "ARM Cortex-X1"
                "0xd46" -> "ARM Cortex-A510"
                "0xd47" -> "ARM Cortex-A710"
                "0xd48" -> "ARM Cortex-X2"
                "0xd4b" -> "ARM Cortex-A78C"
                "0xd4d" -> "ARM Cortex-A715"
                "0xd4e" -> "ARM Cortex-X3"
                "0xd80" -> "ARM Cortex-A520"
                "0xd81" -> "ARM Cortex-A720"
                "0xd82" -> "ARM Cortex-X4"
                "0xd85" -> "ARM Cortex-X925"
                "0xd87" -> "ARM Cortex-A725"
                else -> "ARM Core ($part)"
            }
        }
        if (impl == "0x51") {
            return when (part) {
                "0x800", "0x801" -> "Qualcomm Kryo 260/280"
                "0x802", "0x803" -> "Qualcomm Kryo 385"
                "0x804", "0x805" -> "Qualcomm Kryo 485/460/470"
                "0x001", "0x002" -> "Qualcomm Oryon"
                else -> "Qualcomm Custom ($part)"
            }
        }
        if (impl == "0x53") return "Samsung Mongoose ($part)"
        if (impl == "0x48") return "HiSilicon Taishan ($part)"
        if (impl.isEmpty() && part.isEmpty()) return "ARM Core"
        return "CPU ($impl:$part)"
    }

    private fun buildClusterSummary(cores: List<CoreInfo>): String {
        if (cores.isEmpty()) return "Unavailable (Kernel restricted)"
        val grouped = cores.groupBy { Triple(it.archName, "${it.implementer}:${it.part}", it.maxKhz) }
        return grouped.entries
            .sortedByDescending { it.key.third }
            .joinToString("\n") { (k, list) ->
                val freq = if (k.third > 0) " @ ${formatKhz(k.third)}" else ""
                val idTag = if (k.second != ":") " [${k.second}]" else ""
                "${list.size}x ${k.first}$freq$idTag"
            }
    }

    private fun queryRealGpu(): GpuInfo {
        var dpy = EGL14.EGL_NO_DISPLAY
        var surf = EGL14.EGL_NO_SURFACE
        var ctx = EGL14.EGL_NO_CONTEXT
        val maxHz = readGpuClockHz(true)
        val curHz = readGpuClockHz(false)
        return try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            if (!EGL14.eglInitialize(dpy, vers, 0, vers, 1)) {
                return GpuInfo("Unavailable", "Unavailable", "Unavailable", maxHz, curHz)
            }
            val attr = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numCfg = IntArray(1)
            EGL14.eglChooseConfig(dpy, attr, 0, configs, 0, 1, numCfg, 0)
            val cfg = configs[0] ?: return GpuInfo("Unavailable", "Unavailable", "Unavailable", maxHz, curHz)

            val surfAttr = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surf = EGL14.eglCreatePbufferSurface(dpy, cfg, surfAttr, 0)
            val ctxAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttr, 0)
            EGL14.eglMakeCurrent(dpy, surf, surf, ctx)

            val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: "Unknown"
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Unknown"
            val version = GLES20.glGetString(GLES20.GL_VERSION) ?: "Unknown"
            GpuInfo(vendor, renderer, version, maxHz, curHz)
        } catch (_: Throwable) {
            GpuInfo("Unavailable", "Unavailable", "Unavailable", maxHz, curHz)
        } finally {
            try {
                if (dpy != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                    if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                    EGL14.eglTerminate(dpy)
                }
            } catch (_: Throwable) { }
        }
    }

    private fun extractCpuinfoField(cpuinfo: String, key: String): String {
        for (raw in cpuinfo.lineSequence()) {
            val line = raw.trim()
            val c = line.indexOf(':')
            if (c > 0 && line.substring(0, c).trim().equals(key, ignoreCase = true)) {
                val v = line.substring(c + 1).trim()
                if (v.isNotEmpty()) return v
            }
        }
        return ""
    }

    private fun parseMeminfoKb(meminfo: String, key: String): Long {
        val m = Regex("""^$key:\s*(\d+)\s*kB""", RegexOption.MULTILINE).find(meminfo)
        return m?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
    }

    private fun getProp(key: String): String {
        return try {
            val c = Class.forName("android.os.SystemProperties")
            val m = c.getMethod("get", String::class.java, String::class.java)
            (m.invoke(null, key, "") as? String)?.trim() ?: ""
        } catch (_: Throwable) { "" }
    }

    private fun readTextSafe(path: String): String {
        return try { File(path).readText() } catch (_: Throwable) { "" }
    }

    private fun readLongSafe(file: File): Long {
        return try { file.readText().trim().toLong() } catch (_: Throwable) { -1L }
    }

    private fun firstPositive(vararg values: Long): Long = values.firstOrNull { it > 0L } ?: -1L

    private fun firstNonEmpty(vararg items: String): String {
        return items.firstOrNull { it.isNotBlank() && !it.equals("unknown", true) } ?: ""
    }

    private fun formatKhz(khz: Long): String {
        return if (khz >= 1_000_000L) {
            String.format(Locale.US, "%.2f GHz", khz / 1_000_000.0)
        } else {
            "${khz / 1000L} MHz"
        }
    }

    private fun formatHz(hz: Long): String {
        return when {
            hz >= 1_000_000_000L -> String.format(Locale.US, "%.2f GHz", hz / 1_000_000_000.0)
            hz >= 1_000_000L -> "${hz / 1_000_000L} MHz"
            hz >= 1_000L -> "${hz / 1_000L} kHz"
            else -> "$hz Hz"
        }
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format(Locale.US, "%.2f GB", gb)
        else String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
    }

    private fun nearestStandardRamGb(bytes: Long): Int {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        val standards = intArrayOf(1, 2, 3, 4, 6, 8, 12, 16, 18, 24, 32)
        return standards.firstOrNull { gb <= it.toDouble() + 0.35 } ?: gb.toInt().coerceAtLeast(1)
    }

    private fun nearestStandardStorageGb(bytes: Long): Int {
        val gb = bytes / 1_000_000_000.0
        val standards = intArrayOf(8, 16, 32, 64, 128, 256, 512, 1024)
        return standards.firstOrNull { gb <= it.toDouble() } ?: gb.toInt().coerceAtLeast(8)
    }
}
