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
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.hypot

class CpuInfoActivity : Activity() {

    private data class CoreInfo(
        val index: Int,
        val implementer: String,
        val part: String,
        val archName: String,
        val minKhz: Long,
        val maxKhz: Long,
        val curKhz: Long
    )

    private data class GpuInfo(
        val vendor: String,
        val renderer: String,
        val version: String
    )

    private data class Section(
        val title: String,
        val accentHex: String,
        val rows: List<Pair<String, String>>
    )

    private data class Report(
        val warnings: List<String>,
        val sections: List<Section>,
        val plainText: String
    )

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var contentBox: LinearLayout
    private var latestPlain = ""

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
            text = "Direct Kernel, Silicon ID & GPU Driver Readout"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
        })
        val refreshBtn = TextView(this).apply {
            text = "\u21BB"
            textSize = 18f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(10), dp(4), dp(12), dp(4))
            setOnClickListener { loadReport() }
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
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        sv.addView(contentBox)
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        loadReport()
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    private fun loadReport() {
        contentBox.removeAllViews()
        contentBox.addView(TextView(this).apply {
            text = "Reading Linux kernel, CPU silicon IDs & GPU driver..."
            textSize = 14f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(dp(4), dp(16), dp(4), dp(16))
        })
        io.execute {
            val report = collectRealHardwareReport()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                latestPlain = report.plainText
                renderReport(report)
            }
        }
    }

    private fun renderReport(report: Report) {
        contentBox.removeAllViews()

        // Authenticity / Spoof Check Banner
        val hasWarn = report.warnings.isNotEmpty()
        val banner = makeCard(
            if (hasWarn) "#2B1416" else "#0F291E",
            if (hasWarn) "#EF4444" else "#22C55E"
        )
        banner.addView(TextView(this).apply {
            text = if (hasWarn) "\u26A0 POSSIBLE SPOOFED / MISMATCHED SPECS" else "\u2713 HARDWARE SIGNALS CONSISTENT"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (hasWarn) "#FCA5A5" else "#86EFAC"))
        })
        banner.addView(TextView(this).apply {
            text = if (hasWarn) {
                report.warnings.joinToString("\n• ", prefix = "• ")
            } else {
                "CPU silicon IDs, GPU driver, kernel RAM/storage & board identifiers match without obvious fake build.prop edits."
            }
            textSize = 12f
            setTextColor(Color.parseColor("#E5E7EB"))
            setPadding(0, dp(5), 0, 0)
        })
        contentBox.addView(banner)

        for (sec in report.sections) {
            contentBox.addView(TextView(this).apply {
                text = sec.title
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(sec.accentHex))
                setPadding(dp(2), dp(8), dp(2), dp(6))
            })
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
                row.addView(TextView(this).apply {
                    text = v
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(1), 0, 0)
                })
                card.addView(row)
                if (idx < sec.rows.lastIndex) {
                    card.addView(android.view.View(this).apply {
                        setBackgroundColor(Color.parseColor("#1F2937"))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    })
                }
            }
            contentBox.addView(card)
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

    private fun collectRealHardwareReport(): Report {
        val cpuinfoText = readTextSafe("/proc/cpuinfo")
        val cores = parseCpuCores(cpuinfoText)
        val cpuFeatures = extractCpuinfoField(cpuinfoText, "Features")
        val cpuHardwareLine = extractCpuinfoField(cpuinfoText, "Hardware")
        val kernelVer = readTextSafe("/proc/version").trim()
        val gpu = queryRealGpu()

        // Low-level SoC / Board identifiers
        val socId = readTextSafe("/sys/devices/system/soc/soc0/soc_id").trim()
        val socMachine = readTextSafe("/sys/devices/system/soc/soc0/machine").trim()
        val socFamily = readTextSafe("/sys/devices/system/soc/soc0/family").trim()
        val boardPlatform = getProp("ro.board.platform")
        val chipName = firstNonEmpty(
            getProp("ro.hardware.chipname"),
            getProp("ro.mediatek.platform"),
            getProp("ro.soc.model"),
            if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else ""
        )
        val socManuf = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else ""

        // Real CPU core count & clusters
        val sysCoreCount = countSysCpuDirs().takeIf { it > 0 } ?: cores.size.coerceAtLeast(Runtime.getRuntime().availableProcessors())
        val clusterSummary = buildClusterSummary(cores)
        val liveClocks = buildLiveClockSummary(cores)
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val is64 = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

        // Real RAM from kernel /proc/meminfo
        val meminfo = readTextSafe("/proc/meminfo")
        val memTotalKb = parseMeminfoKb(meminfo, "MemTotal")
        val memAvailKb = parseMeminfoKb(meminfo, "MemAvailable")
        val swapTotalKb = parseMeminfoKb(meminfo, "SwapTotal")
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalRamBytes = if (memTotalKb > 0) memTotalKb * 1024L else mi.totalMem
        val availRamBytes = if (memAvailKb > 0) memAvailKb * 1024L else mi.availMem
        val ramMarketingGb = nearestStandardRamGb(totalRamBytes)

        // Real Internal Storage from StatFs
        val stat = StatFs(Environment.getDataDirectory().path)
        val storageTotal = stat.totalBytes
        val storageAvail = stat.availableBytes
        val storageMarketing = nearestStandardStorageGb(storageTotal)

        // Real Display hardware
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        val disp = if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay
        @Suppress("DEPRECATION")
        disp?.getRealMetrics(dm)
        var physRes = "${dm.widthPixels} x ${dm.heightPixels} px"
        var refreshInfo = ""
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
        val diagIn = if (dm.xdpi > 0 && dm.ydpi > 0) {
            val wIn = dm.widthPixels / dm.xdpi.toDouble()
            val hIn = dm.heightPixels / dm.ydpi.toDouble()
            String.format(Locale.US, "%.2f\"", hypot(wIn, hIn))
        } else "N/A"

        // Battery & thermal readout
        val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batTempC = (batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1)
        val batVoltMv = (batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1)
        val batLevel = (batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1)
        val batScale = (batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val batPct = if (batLevel >= 0) (batLevel * 100 / batScale) else -1
        val batHealthStr = when (batIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }

        // Vulkan support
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

        val cpuRows = mutableListOf<Pair<String, String>>()
        cpuRows.add("Real CPU Cores" to "$sysCoreCount Cores (${if (is64) "64-bit ARM" else "32-bit"})")
        cpuRows.add("Silicon Architecture (Unspoofable)" to clusterSummary)
        if (liveClocks.isNotEmpty()) cpuRows.add("Core Clocks (Min / Max / Live)" to liveClocks)
        cpuRows.add("Supported ABIs" to abis)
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

        val gpuRows = listOf(
            "Real GPU Renderer (EGL Driver)" to gpu.renderer,
            "Real GPU Vendor" to gpu.vendor,
            "OpenGL ES Version" to gpu.version,
            "Vulkan Hardware" to vulkanVer
        )

        val memRows = mutableListOf<Pair<String, String>>()
        memRows.add(
            "Real Physical RAM (/proc/meminfo)" to
                "${formatBytes(totalRamBytes)} usable (~$ramMarketingGb GB physical)"
        )
        memRows.add("Available RAM Now" to formatBytes(availRamBytes))
        if (swapTotalKb > 0) memRows.add("ZRAM / Swap (Virtual, Not Real RAM)" to formatBytes(swapTotalKb * 1024L))
        memRows.add(
            "Real Internal Storage (/data)" to
                "${formatBytes(storageTotal)} usable (~$storageMarketing GB flash) • Free: ${formatBytes(storageAvail)}"
        )

        val sysRows = mutableListOf<Pair<String, String>>()
        sysRows.add("Physical Display" to "$physRes • $diagIn • ${dm.densityDpi} dpi")
        if (refreshInfo.isNotEmpty()) sysRows.add("Refresh Rate" to refreshInfo)
        val batText = buildString {
            if (batPct >= 0) append("$batPct% • ")
            if (batTempC > 0) append(String.format(Locale.US, "%.1f°C • ", batTempC / 10.0))
            if (batVoltMv > 0) append("${batVoltMv} mV • ")
            append("Health: $batHealthStr")
        }
        sysRows.add("Battery & Temp Sensor" to batText)
        sysRows.add("Linux Kernel (/proc/version)" to kernelVer.ifEmpty { System.getProperty("os.version") ?: "N/A" })
        sysRows.add("Reported Model (Editable in Settings)" to "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")

        val sections = listOf(
            Section("REAL CPU SILICON (KERNEL /proc/cpuinfo)", "#38BDF8", cpuRows),
            Section("REAL GPU CHIP (HARDWARE DRIVER)", "#A78BFA", gpuRows),
            Section("CHIPSET & BOARD IDENTIFIERS", "#22C55E", chipRows),
            Section("REAL RAM & FLASH STORAGE", "#F59E0B", memRows),
            Section("DISPLAY, KERNEL & REPORTED SYSTEM", "#94A3B8", sysRows)
        )

        val plain = buildString {
            append("Real CPU & Hardware Info\n")
            if (warnings.isNotEmpty()) {
                append("\n[WARNINGS]\n")
                warnings.forEach { append("- $it\n") }
            }
            for (s in sections) {
                append("\n[${s.title}]\n")
                for ((k, v) in s.rows) append("$k: $v\n")
            }
        }.trim()

        return Report(warnings, sections, plain)
    }

    private fun parseCpuCores(cpuinfo: String): List<CoreInfo> {
        val result = mutableListOf<CoreInfo>()
        var curIdx = -1
        var impl = ""
        var part = ""

        fun flush() {
            if (curIdx >= 0) {
                val minF = readLongSafe("/sys/devices/system/cpu/cpu$curIdx/cpufreq/cpuinfo_min_freq")
                val maxF = readLongSafe("/sys/devices/system/cpu/cpu$curIdx/cpufreq/cpuinfo_max_freq")
                    .takeIf { it > 0 } ?: readLongSafe("/sys/devices/system/cpu/cpu$curIdx/cpufreq/scaling_max_freq")
                val curF = readLongSafe("/sys/devices/system/cpu/cpu$curIdx/cpufreq/scaling_cur_freq")
                result.add(
                    CoreInfo(
                        index = curIdx,
                        implementer = impl,
                        part = part,
                        archName = decodeArmCore(impl, part),
                        minKhz = minF,
                        maxKhz = maxF,
                        curKhz = curF
                    )
                )
            }
        }

        for (raw in cpuinfo.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) {
                flush()
                curIdx = -1
                impl = ""
                part = ""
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
                        curIdx = idx
                        impl = ""
                        part = ""
                    }
                }
                "cpu implementer" -> impl = v.lowercase(Locale.US)
                "cpu part" -> part = v.lowercase(Locale.US)
            }
        }
        flush()
        return result.sortedBy { it.index }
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
        if (impl.isEmpty() && part.isEmpty()) return "Unknown Core"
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

    private fun buildLiveClockSummary(cores: List<CoreInfo>): String {
        if (cores.isEmpty()) return ""
        val lines = mutableListOf<String>()
        for (c in cores) {
            val minS = if (c.minKhz > 0) formatKhz(c.minKhz) else "-"
            val maxS = if (c.maxKhz > 0) formatKhz(c.maxKhz) else "-"
            val curS = if (c.curKhz > 0) formatKhz(c.curKhz) else "Restricted"
            lines.add("CPU ${c.index}: $minS – $maxS  (Now: $curS)")
        }
        return lines.joinToString("\n")
    }

    private fun queryRealGpu(): GpuInfo {
        var dpy = EGL14.EGL_NO_DISPLAY
        var surf = EGL14.EGL_NO_SURFACE
        var ctx = EGL14.EGL_NO_CONTEXT
        return try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            if (!EGL14.eglInitialize(dpy, vers, 0, vers, 1)) {
                return GpuInfo("Unavailable", "Unavailable", "Unavailable")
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
            val cfg = configs[0] ?: return GpuInfo("Unavailable", "Unavailable", "Unavailable")

            val surfAttr = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surf = EGL14.eglCreatePbufferSurface(dpy, cfg, surfAttr, 0)
            val ctxAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttr, 0)
            EGL14.eglMakeCurrent(dpy, surf, surf, ctx)

            val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: "Unknown"
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Unknown"
            val version = GLES20.glGetString(GLES20.GL_VERSION) ?: "Unknown"
            GpuInfo(vendor, renderer, version)
        } catch (_: Throwable) {
            GpuInfo("Unavailable", "Unavailable", "Unavailable")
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

    private fun countSysCpuDirs(): Int {
        return try {
            File("/sys/devices/system/cpu").listFiles { f ->
                f.isDirectory && f.name.matches(Regex("cpu\\d+"))
            }?.size ?: 0
        } catch (_: Throwable) { 0 }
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

    private fun readLongSafe(path: String): Long {
        return try { File(path).readText().trim().toLong() } catch (_: Throwable) { -1L }
    }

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
