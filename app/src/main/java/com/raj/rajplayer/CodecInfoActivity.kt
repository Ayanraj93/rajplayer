package com.raj.rajplayer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class CodecInfoActivity : Activity() {

    private data class DecoderItem(
        val codecLabel: String,
        val mime: String,
        val name: String,
        val isHardware: Boolean,
        val isSecure: Boolean,
        val maxRes: String,
        val maxFps: String,
        val supportTag: String,
        val sortRank: Int
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.parseColor("#0B0F17")
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.parseColor("#0B0F17")

        val all = scanAvailableVideoDecoders()
        val hwList = all.filter { it.isHardware }
        val swList = all.filter { !it.isHardware }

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

        // Top Bar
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
            text = "Device Video Codec Info"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleCol.addView(TextView(this).apply {
            text = "Available only • HW: ${hwList.size}  |  SW: ${swList.size}"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
        })
        val copyBtn = TextView(this).apply {
            text = "Copy"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0B0F17"))
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#38BDF8"))
                cornerRadius = dp(18).toFloat()
            }
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Codec Info", buildPlainReport(hwList, swList)))
                Toast.makeText(this@CodecInfoActivity, "Codec info copied", Toast.LENGTH_SHORT).show()
            }
        }
        topBar.addView(backBtn)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(copyBtn)
        root.addView(topBar)

        val sv = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }

        // Quick summary chips of available HW formats
        val hwFormats = hwList.filter { !it.isSecure }.map { it.codecLabel }.distinct()
        val swFormats = swList.filter { !it.isSecure }.map { it.codecLabel }.distinct()
        val summaryCard = makeCard("#131C2B", "#1F2D42")
        summaryCard.addView(TextView(this).apply {
            text = "Available On This Device"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#38BDF8"))
        })
        if (hwFormats.isNotEmpty()) {
            summaryCard.addView(TextView(this).apply {
                text = "Hardware (Chip): ${hwFormats.joinToString(", ")}"
                textSize = 13f
                setTextColor(Color.parseColor("#86EFAC"))
                setPadding(0, dp(6), 0, 0)
            })
        }
        if (swFormats.isNotEmpty()) {
            summaryCard.addView(TextView(this).apply {
                text = "Software (CPU): ${swFormats.joinToString(", ")}"
                textSize = 13f
                setTextColor(Color.parseColor("#FDE68A"))
                setPadding(0, dp(4), 0, 0)
            })
        }
        content.addView(summaryCard)

        if (hwList.isNotEmpty()) {
            content.addView(sectionHeader("HARDWARE VIDEO DECODERS (${hwList.size})", "#22C55E"))
            for (d in hwList) content.addView(decoderCard(d))
        }

        if (swList.isNotEmpty()) {
            content.addView(sectionHeader("SOFTWARE VIDEO DECODERS (${swList.size})", "#F59E0B"))
            for (d in swList) content.addView(decoderCard(d))
        }

        if (all.isEmpty()) {
            content.addView(TextView(this).apply {
                text = "No video decoders reported by device."
                textSize = 14f
                setTextColor(Color.parseColor("#9CA3AF"))
                setPadding(dp(4), dp(16), dp(4), dp(16))
            })
        }

        sv.addView(content)
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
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

    private fun sectionHeader(title: String, colorHex: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(colorHex))
            setPadding(dp(2), dp(10), dp(2), dp(8))
        }
    }

    private fun decoderCard(d: DecoderItem): View {
        val accent = if (d.isHardware) "#22C55E" else "#F59E0B"
        val badgeBg = if (d.isHardware) "#14532D" else "#451A03"
        val card = makeCard("#111827", "#1F2937")

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val codecTv = TextView(this).apply {
            text = if (d.isSecure) "${d.codecLabel} (DRM Secure)" else d.codecLabel
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val badge = TextView(this).apply {
            text = if (d.isHardware) "HW CHIP" else "SW CPU"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(accent))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(badgeBg))
                setStroke(dp(1), Color.parseColor(accent))
                cornerRadius = dp(8).toFloat()
            }
        }
        row.addView(codecTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(badge)
        card.addView(row)

        card.addView(TextView(this).apply {
            text = "${d.name}  •  ${d.mime}"
            textSize = 12f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, dp(4), 0, 0)
        })

        val metaParts = mutableListOf<String>()
        if (d.maxRes.isNotEmpty()) metaParts.add("Max: ${d.maxRes}")
        if (d.maxFps.isNotEmpty()) metaParts.add("FPS: ${d.maxFps}")
        if (d.supportTag.isNotEmpty()) metaParts.add(d.supportTag)
        if (metaParts.isNotEmpty()) {
            card.addView(TextView(this).apply {
                text = metaParts.joinToString("  •  ")
                textSize = 12f
                setTextColor(Color.parseColor("#D1D5DB"))
                setPadding(0, dp(3), 0, 0)
            })
        }
        return card
    }

    private fun scanAvailableVideoDecoders(): List<DecoderItem> {
        val list = mutableListOf<DecoderItem>()
        val seen = HashSet<String>()
        val infos = try {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        } catch (_: Throwable) {
            emptyArray()
        }

        for (info in infos) {
            if (info.isEncoder) continue
            if (Build.VERSION.SDK_INT >= 29 && info.isAlias) continue

            val name = info.name ?: continue
            val isSw = isSoftwareCodec(info)
            val isHw = !isSw
            val isSecure = name.endsWith(".secure", ignoreCase = true)

            for (mime in info.supportedTypes) {
                if (!mime.startsWith("video/", ignoreCase = true)) continue
                val key = "${name.lowercase(Locale.US)}|${mime.lowercase(Locale.US)}"
                if (!seen.add(key)) continue

                var maxRes = ""
                var maxFps = ""
                var supportTag = ""
                try {
                    val caps = info.getCapabilitiesForType(mime)
                    val vc = caps?.videoCapabilities
                    if (vc != null) {
                        val w = vc.supportedWidths.upper
                        val h = vc.supportedHeights.upper
                        val resTag = when {
                            w >= 7680 || h >= 4320 -> "8K"
                            w >= 3840 || h >= 2160 -> "4K"
                            w >= 2560 || h >= 1440 -> "2K"
                            w >= 1920 || h >= 1080 -> "1080p"
                            w >= 1280 || h >= 720 -> "720p"
                            else -> ""
                        }
                        maxRes = if (resTag.isNotEmpty()) "${w}x${h} ($resTag)" else "${w}x${h}"
                        maxFps = "up to ${vc.supportedFrameRates.upper}"

                        supportTag = when {
                            vc.areSizeAndRateSupported(7680, 4320, 30.0) -> "8K@30 OK"
                            vc.areSizeAndRateSupported(3840, 2160, 60.0) -> "4K@60 OK"
                            vc.areSizeAndRateSupported(3840, 2160, 30.0) -> "4K@30 OK"
                            vc.areSizeAndRateSupported(1920, 1080, 60.0) -> "1080p@60 OK"
                            vc.areSizeAndRateSupported(1920, 1080, 30.0) -> "1080p@30 OK"
                            else -> ""
                        }
                    }
                } catch (_: Throwable) { }

                val (label, rank) = friendlyCodec(mime)
                list.add(
                    DecoderItem(
                        codecLabel = label,
                        mime = mime,
                        name = name,
                        isHardware = isHw,
                        isSecure = isSecure,
                        maxRes = maxRes,
                        maxFps = maxFps,
                        supportTag = supportTag,
                        sortRank = rank
                    )
                )
            }
        }

        return list.sortedWith(
            compareBy<DecoderItem>({ !it.isHardware }, { it.isSecure }, { it.sortRank }, { it.name })
        )
    }

    private fun isSoftwareCodec(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            if (info.isSoftwareOnly) return true
            if (info.isHardwareAccelerated) return false
        }
        val n = info.name.lowercase(Locale.US)
        return n.startsWith("omx.google.") ||
            n.startsWith("c2.android.") ||
            n.startsWith("c2.google.") ||
            n.contains(".sw.") ||
            n.contains("ffmpeg") ||
            n.contains("dav1d") ||
            n.contains("gav1")
    }

    private fun friendlyCodec(mime: String): Pair<String, Int> {
        return when (mime.lowercase(Locale.US)) {
            "video/av01" -> "AV1" to 1
            "video/hevc" -> "HEVC (H.265)" to 2
            "video/avc" -> "AVC (H.264)" to 3
            "video/x-vnd.on2.vp9" -> "VP9" to 4
            "video/dolby-vision" -> "Dolby Vision" to 5
            "video/x-vnd.on2.vp8" -> "VP8" to 6
            "video/mp4v-es" -> "MPEG-4" to 7
            "video/mpeg2" -> "MPEG-2" to 8
            "video/3gpp" -> "H.263" to 9
            "video/apv" -> "APV" to 10
            else -> mime.removePrefix("video/").uppercase(Locale.US) to 20
        }
    }

    private fun buildPlainReport(hw: List<DecoderItem>, sw: List<DecoderItem>): String {
        val sb = StringBuilder()
        sb.append("Device Video Codec Info (Available Only)\n")
        if (hw.isNotEmpty()) {
            sb.append("\n[HARDWARE DECODERS - ${hw.size}]\n")
            for (d in hw) {
                sb.append("- ${d.codecLabel}${if (d.isSecure) " [Secure]" else ""}: ${d.name} (${d.maxRes}, ${d.maxFps})\n")
            }
        }
        if (sw.isNotEmpty()) {
            sb.append("\n[SOFTWARE DECODERS - ${sw.size}]\n")
            for (d in sw) {
                sb.append("- ${d.codecLabel}${if (d.isSecure) " [Secure]" else ""}: ${d.name} (${d.maxRes}, ${d.maxFps})\n")
            }
        }
        return sb.toString().trim()
    }
}
