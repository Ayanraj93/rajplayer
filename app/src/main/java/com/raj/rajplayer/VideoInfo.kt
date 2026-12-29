package com.raj.rajplayer

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Locale

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// Video ki jaankari: resolution label (144p..4K), FPS, codec, HDR, audio details
object VideoInfo {

    class Info(
        val w: Int, val h: Int, val fps: Float, val vMime: String, val vBitrate: Long,
        val aMime: String, val aChannels: Int, val aRate: Int, val aBitrate: Long,
        val durMs: Long, val hdr: String, val std: String, val range: String, val rot: Int
    )

    private val EMPTY = Info(0, 0, 0f, "", 0L, "", 0, 0, 0L, 0L, "SDR", "", "", 0)
    private val cache = ConcurrentHashMap<String, Info>()
    private val pending = ConcurrentHashMap<String, Boolean>()
    private val pool = Executors.newFixedThreadPool(3)

    fun cached(u: Uri): Info? = cache[u.toString()]

    // ---------- labels ----------
    fun classifyDecoder(decoderName: String?): String {
        val d = (decoderName ?: "").trim()
        if (d.isEmpty()) return "Auto"
        val low = d.lowercase()
        val isSw = low.startsWith("c2.android.") ||
            low.startsWith("omx.google.") ||
            low.contains("dav1d") ||
            low.contains("ffmpeg") ||
            low.contains(".sw.") ||
            low.endsWith(".sw")
        return if (isSw) "SW" else "HW"
    }

    fun shortDecoderName(decoderName: String?): String {
        val d = (decoderName ?: "").trim()
        if (d.isEmpty()) return "MediaCodec"
        return d
            .removePrefix("c2.android.")
            .removePrefix("c2.")
            .removePrefix("OMX.google.")
            .removePrefix("OMX.")
            .removeSuffix(".low_latency")
            .removeSuffix(".secure")
            .removeSuffix(".decoder")
            .ifEmpty { d }
    }

    fun formatLiveTelemetry(
        decoderName: String?,
        fps: Float,
        droppedFrames: Long,
        compact: Boolean = false
    ): String {
        val decRaw = (decoderName ?: "").trim().ifEmpty { "MediaCodec" }
        val mode = classifyDecoder(decRaw)
        val fpsStr = if (fps > 0.5f) String.format(java.util.Locale.US, "%.1f", fps) else "--"
        val drops = if (droppedFrames < 0L) 0L else droppedFrames
        return if (compact) {
            "[$mode] ${shortDecoderName(decRaw)} \u2022 $fpsStr fps \u2022 Drop: $drops"
        } else {
            "Decoder: $decRaw ($mode)\nLive FPS: $fpsStr fps\nDropped frames: $drops"
        }
    }

    fun resLabel(w: Int, h: Int): String {
        val s = Math.min(w, h)
        val l = Math.max(w, h)
        return when {
            s >= 2000 || l >= 3600 -> "4K"
            s >= 1300 || l >= 2400 -> "1440p (2K)"
            s >= 960 || l >= 1800 -> "1080p"
            s >= 640 || l >= 1200 -> "720p"
            s >= 420 || l >= 800 -> "480p"
            s >= 300 || l >= 600 -> "360p"
            s >= 200 || l >= 400 -> "240p"
            else -> "144p"
        }
    }

    // Compact quality labels for Video List only.
    // Video Details continues using resLabel() and full width x height.
    fun listResLabel(w: Int, h: Int): String {
        val shortSide = minOf(w, h)
        return when {
            shortSide >= 4320 -> "8K"
            shortSide >= 2160 -> "4K"
            shortSide >= 1440 -> "2K"
            shortSide >= 1080 -> "1080p"
            shortSide >= 720 -> "720p"
            shortSide >= 480 -> "480p"
            shortSide >= 360 -> "360p"
            shortSide >= 240 -> "240p"
            else -> "144p"
        }
    }

    fun fpsLabel(f: Float): String {
        val r = Math.round(f)
        return if (Math.abs(f - r) < 0.05f) r.toString() else String.format("%.2f", f)
    }

    fun codecName(m: String): String = when (m) {
        "video/avc" -> "H.264 (AVC)"
        "video/hevc" -> "H.265 (HEVC)"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/av01" -> "AV1"
        "video/mp4v-es" -> "MPEG-4"
        "video/dolby-vision" -> "Dolby Vision"
        "video/3gpp" -> "H.263"
        "audio/mp4a-latm" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/ac3" -> "AC-3 (Dolby Digital)"
        "audio/eac3" -> "E-AC-3"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "PCM"
        else -> if (m.isEmpty()) "-" else m
    }

    private fun bitrateLabel(b: Long): String =
        if (b <= 0) "" else if (b >= 1000000) String.format("%.1f Mbps", b / 1000000.0) else (b / 1000).toString() + " kbps"

    private fun sizeLabel(b: Long): String =
        if (b >= 1073741824L) String.format("%.2f GB", b / 1073741824.0) else String.format("%.1f MB", b / 1048576.0)

    private fun durLabel(ms: Long): String {
        val s = ms / 1000
        val hh = s / 3600
        val mm = (s % 3600) / 60
        val ss = s % 60
        return if (hh > 0) String.format("%d:%02d:%02d", hh, mm, ss) else String.format("%d:%02d", mm, ss)
    }

    // ---------- probing ----------
    private fun geti(f: MediaFormat, key: String): Int {
        if (!f.containsKey(key)) return 0
        return try {
            f.getInteger(key)
        } catch (e: Exception) {
            0
        }
    }

    private fun getf(f: MediaFormat, key: String): Float {
        if (!f.containsKey(key)) return 0f
        return try {
            f.getInteger(key).toFloat()
        } catch (e: Exception) {
            try {
                f.getFloat(key)
            } catch (e2: Exception) {
                0f
            }
        }
    }

    fun probe(c: Context, u: Uri): Info {
        val key = u.toString()
        val hit = cache[key]
        if (hit != null) return hit
        var info = EMPTY
        val ex = MediaExtractor()
        try {
            ex.setDataSource(c, u, null)
            var w = 0
            var h = 0
            var fps = 0f
            var vm = ""
            var vb = 0L
            var dur = 0L
            var am = ""
            var ch = 0
            var sr = 0
            var ab = 0L
            var hdr = "SDR"
            var std = ""
            var range = ""
            var rot = 0
            var videoTrackIdx = -1
            var audioTrackIdx = -1
            var frameCount = 0L
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (m.startsWith("video/") && vm.isEmpty()) {
                    videoTrackIdx = i
                    vm = m
                    w = geti(f, MediaFormat.KEY_WIDTH)
                    h = geti(f, MediaFormat.KEY_HEIGHT)
                    fps = getf(f, MediaFormat.KEY_FRAME_RATE)
                    vb = geti(f, MediaFormat.KEY_BIT_RATE).toLong()
                    rot = geti(f, MediaFormat.KEY_ROTATION)
                    if (f.containsKey(MediaFormat.KEY_DURATION)) dur = f.getLong(MediaFormat.KEY_DURATION) / 1000
                    val tr = geti(f, MediaFormat.KEY_COLOR_TRANSFER)
                    hdr = when {
                        m == "video/dolby-vision" -> "Dolby Vision"
                        tr == MediaFormat.COLOR_TRANSFER_ST2084 -> "HDR10"
                        tr == MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
                        f.containsKey(MediaFormat.KEY_HDR_STATIC_INFO) -> "HDR10"
                        else -> "SDR"
                    }
                    std = when (geti(f, MediaFormat.KEY_COLOR_STANDARD)) {
                        1 -> "BT.709"
                        2, 4 -> "BT.601"
                        6 -> "BT.2020"
                        else -> ""
                    }
                    range = when (geti(f, MediaFormat.KEY_COLOR_RANGE)) {
                        1 -> "Full"
                        2 -> "Limited"
                        else -> ""
                    }
                } else if (m.startsWith("audio/") && am.isEmpty()) {
                    audioTrackIdx = i
                    am = m
                    ch = geti(f, MediaFormat.KEY_CHANNEL_COUNT)
                    sr = geti(f, MediaFormat.KEY_SAMPLE_RATE)
                    ab = geti(f, MediaFormat.KEY_BIT_RATE).toLong()
                    if (dur <= 0L && f.containsKey(MediaFormat.KEY_DURATION)) dur = f.getLong(MediaFormat.KEY_DURATION) / 1000
                }
            }
            if ((fps <= 0f && vm.isNotEmpty()) || dur <= 0L) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(c, u)
                    val fc = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0L
                    val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (fc > 0L) frameCount = fc
                    if (fps <= 0f && fc > 0 && d > 0) fps = fc * 1000f / d
                    if (dur <= 0L && d > 0L) dur = d
                } catch (e: Exception) {
                } finally {
                    r.release()
                }
            }
            if (fps <= 0f && videoTrackIdx >= 0) {
                fps = estimateFpsFromExtractor(ex, videoTrackIdx)
            }
            if (dur <= 0L && videoTrackIdx >= 0) {
                dur = estimateDurationMsFromExtractor(ex, videoTrackIdx, fps)
            }
            if (dur <= 0L && audioTrackIdx >= 0) {
                if (videoTrackIdx >= 0) {
                    try { ex.unselectTrack(videoTrackIdx) } catch (_: Exception) {}
                }
                dur = estimateDurationMsFromExtractor(ex, audioTrackIdx, 0f)
            }
            if (dur <= 0L && frameCount > 0L && fps > 0f) {
                dur = (frameCount * 1000.0 / fps).toLong()
            }
            if (rot == 90 || rot == 270) {
                val t = w
                w = h
                h = t
            }
            info = Info(w, h, fps, vm, vb, am, ch, sr, ab, dur, hdr, std, range, rot)
        } catch (e: Exception) {
        } finally {
            ex.release()
        }
        cache[key] = info
        return info
    }

    private fun estimateDurationMsFromExtractor(ex: MediaExtractor, trackIdx: Int, fps: Float): Long {
        if (trackIdx < 0) return 0L
        return try {
            ex.selectTrack(trackIdx)
            // Fast jump near end (100 hours in us) to read actual final frame PTS
            ex.seekTo(360_000_000_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var maxPtsUs = ex.sampleTime
            if (maxPtsUs < 0L) {
                ex.seekTo(0L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                maxPtsUs = ex.sampleTime
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 800L
            var steps = 0
            while (steps < 60_000 && android.os.SystemClock.elapsedRealtime() < deadline) {
                val t = ex.sampleTime
                if (t > maxPtsUs) maxPtsUs = t
                if (!ex.advance()) break
                steps++
            }
            try { ex.unselectTrack(trackIdx) } catch (_: Exception) {}
            if (maxPtsUs > 0L) {
                val oneFrameMs = if (fps in 1f..240f) (1000f / fps).toLong() else 0L
                (maxPtsUs / 1000L) + oneFrameMs
            } else 0L
        } catch (_: Exception) {
            try { ex.unselectTrack(trackIdx) } catch (_: Exception) {}
            0L
        }
    }

    // list ke liye: background me jaanch, phir done()
    fun probeAsync(c: Context, u: Uri, done: () -> Unit) {
        val key = u.toString()
        if (cache.containsKey(key)) return
        if (pending.putIfAbsent(key, true) != null) return
        val app = c.applicationContext
        pool.execute {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            probe(app, u)
            pending.remove(key)
            done()
        }
    }

    private fun estimateFpsFromExtractor(ex: MediaExtractor, trackIdx: Int): Float {
        return try {
            ex.selectTrack(trackIdx)
            val times = ArrayList<Long>(36)
            var steps = 0
            while (steps < 56 && times.size < 32) {
                val t = ex.sampleTime
                if (t >= 0L) times.add(t)
                if (!ex.advance()) break
                steps++
            }
            if (times.size < 4) return 0f
            times.sort()
            val deltas = ArrayList<Long>(times.size)
            for (k in 1 until times.size) {
                val dt = times[k] - times[k - 1]
                if (dt in 3_000L..250_000L) deltas.add(dt)
            }
            if (deltas.isEmpty()) return 0f
            deltas.sort()
            val medianUs = deltas[deltas.size / 2]
            if (medianUs <= 0L) return 0f
            val raw = (1_000_000.0 / medianUs.toDouble()).toFloat()
            val stdRates = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 48f, 50f, 59.94f, 60f, 90f, 120f, 144f, 240f)
            for (sr in stdRates) {
                if (kotlin.math.abs(raw - sr) <= sr * 0.015f) return sr
            }
            raw
        } catch (_: Throwable) {
            0f
        }
    }

    // ---------- details dialog ----------
    private fun exactSizeLabel(b: Long): String = when {
        b <= 0L -> "0 B"
        b < 1000L -> "$b B"
        b < 1_000_000L -> String.format(Locale.US, "%.2f KB", b / 1000.0)
        b < 1_000_000_000L -> String.format(Locale.US, "%.2f MB", b / 1_000_000.0)
        else -> String.format(Locale.US, "%.2f GB", b / 1_000_000_000.0)
    }

    private fun basic(c: Context, u: Uri): Triple<Long, String, Long> {
        var size = 0L
        var path = ""
        var dateSec = 0L
        try {
            val proj = arrayOf(
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.DATE_ADDED
            )
            c.contentResolver.query(u, proj, null, null, null)?.use { q ->
                if (q.moveToFirst()) {
                    size = q.getLong(0)
                    path = q.getString(1) ?: ""
                    val mod = q.getLong(2)
                    val add = q.getLong(3)
                    dateSec = if (mod > 0L) mod else add
                }
            }
        } catch (_: Exception) {
            try {
                c.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { q ->
                    if (q.moveToFirst()) size = q.getLong(0)
                }
            } catch (_: Exception) { }
        }
        return Triple(size, path, dateSec)
    }

    private fun formatDateStr(sec: Long): String {
        if (sec <= 0L) return ""
        return try {
            val ms = if (sec > 10_000_000_000L) sec else sec * 1000L
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ms))
        } catch (_: Throwable) {
            ""
        }
    }

    private fun buildDetailsPairs(c: Context, u: Uri, name: String, i: Info): List<Pair<String, String>> {
        val rows = ArrayList<Pair<String, String>>()
        rows.add("Title" to name)
        val meta = basic(c, u)
        if (meta.first > 0L) rows.add("Size" to exactSizeLabel(meta.first))
        if (i.durMs > 0L) rows.add("Duration" to durLabel(i.durMs))
        val dateStr = formatDateStr(meta.third)
        if (dateStr.isNotEmpty()) rows.add("Date" to dateStr)
        if (meta.second.isNotEmpty()) {
            val fullPath = if (meta.second.startsWith("/")) {
                meta.second.trimEnd('/')
            } else {
                "/storage/emulated/0/" + meta.second.trim('/')
            }
            rows.add("Path" to fullPath)
        }
        val mimeType = try { c.contentResolver.getType(u) } catch (_: Exception) { null }
        if (!mimeType.isNullOrEmpty()) rows.add("Format" to mimeType)
        if (i.w > 0) {
            rows.add("Resolution" to "${i.w} x ${i.h}  (${resLabel(i.w, i.h)})")
            if (i.fps > 0f) rows.add("Frame rate" to "${fpsLabel(i.fps)} fps")
            rows.add("Video codec" to codecName(i.vMime))
            val vbl = bitrateLabel(i.vBitrate)
            if (vbl.isNotEmpty()) {
                rows.add("Video bitrate" to vbl)
            } else if (meta.first > 0L && i.durMs > 0L) {
                val estimated = (meta.first.toDouble() * 8_000.0 / i.durMs.toDouble()).toLong()
                rows.add("Overall bitrate" to bitrateLabel(estimated))
            }
            rows.add("HDR" to i.hdr)
            if (i.std.isNotEmpty() || i.range.isNotEmpty()) {
                val col = buildString {
                    append(i.std)
                    if (i.std.isNotEmpty() && i.range.isNotEmpty()) append("  \u2022  ")
                    append(i.range)
                }
                rows.add("Colour" to col)
            }
            if (i.rot != 0) rows.add("Rotation" to "${i.rot}\u00B0")
        }
        if (i.aMime.isNotEmpty()) {
            val aud = buildString {
                append(codecName(i.aMime))
                if (i.aChannels > 0) append("  \u2022  ").append(i.aChannels).append(" ch")
                if (i.aRate > 0) append("  \u2022  ").append(String.format(Locale.US, "%.1f kHz", i.aRate / 1000.0))
                val abl = bitrateLabel(i.aBitrate)
                if (abl.isNotEmpty()) append("  \u2022  ").append(abl)
            }
            rows.add("Audio" to aud)
        }
        if (i.w == 0 && i.aMime.isEmpty()) {
            rows.add("Info" to "Detailed stream info is not available for this source")
        }
        return rows
    }

    private fun pairsToSpannable(rows: List<Pair<String, String>>): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        for ((idx, pair) in rows.withIndex()) {
            if (idx > 0) sb.append("\n")
            val kStart = sb.length
            sb.append(pair.first).append(": ")
            sb.setSpan(ForegroundColorSpan(Color.parseColor("#38BDF8")), kStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), kStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val vStart = sb.length
            sb.append(pair.second)
            sb.setSpan(ForegroundColorSpan(Color.parseColor("#F1F5F9")), vStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun pairsToPlainText(rows: List<Pair<String, String>>): String =
        rows.joinToString("\n") { "${it.first}: ${it.second}" }

    private fun buildLiveStatsSpannable(act: Activity): Pair<SpannableStringBuilder, String> {
        val dec = Engine.videoDecoderName.ifBlank { "Initializing..." }
        val decType = classifyDecoder(dec)
        val rendered = Engine.liveRenderedFps
        val source = Engine.liveSourceFps
        val liveFpsText = when {
            rendered > 0.5f -> String.format(Locale.US, "%.1f fps", rendered)
            source > 0.5f -> String.format(Locale.US, "%.1f fps (src)", source)
            else -> "Measuring..."
        }
        val drops = Engine.droppedFrames
        val maxHz = DisplayHz.currentMaxHz(act)
        val hzStr = String.format(Locale.US, "%.0f Hz", maxHz)

        val rows = listOf(
            "Decoder" to "$dec ($decType)",
            "Live FPS" to liveFpsText,
            "Dropped frames" to "$drops",
            "Display" to hzStr
        )
        val sb = SpannableStringBuilder()
        val hStart = sb.length
        sb.append("\u26A1 LIVE PLAYBACK\n")
        sb.setSpan(ForegroundColorSpan(Color.parseColor("#00E676")), hStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), hStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        for ((idx, pair) in rows.withIndex()) {
            if (idx > 0) sb.append("\n")
            val kStart = sb.length
            sb.append(pair.first).append(": ")
            sb.setSpan(ForegroundColorSpan(Color.parseColor("#FFD54F")), kStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), kStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val vStart = sb.length
            sb.append(pair.second)
            val valColor = if (pair.first == "Dropped frames" && drops > 0L) {
                Color.parseColor("#FF7043")
            } else {
                Color.parseColor("#E6EEFF")
            }
            sb.setSpan(ForegroundColorSpan(valColor), vStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val plain = "LIVE PLAYBACK\n" + rows.joinToString("\n") { "${it.first}: ${it.second}" }
        return sb to plain
    }

    private fun copy(a: Activity, text: String) {
        try {
            val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Love Player details", text))
            Toast.makeText(a, "Copied", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) { }
    }

    fun show(a: Activity, u: Uri, name: String, showLiveStats: Boolean = false) {
        Toast.makeText(a, "Loading details...", Toast.LENGTH_SHORT).show()
        val app = a.applicationContext
        Thread {
            val info = probe(app, u)
            val rows = buildDetailsPairs(app, u, name, info)
            val plainDetails = pairsToPlainText(rows)
            val richDetails = pairsToSpannable(rows)
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                val d = a.resources.displayMetrics.density
                fun dp(v: Int) = (v * d).toInt()

                val card = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(14), dp(16), dp(12))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0F1524"))
                        cornerRadius = dp(18).toFloat()
                        setStroke(dp(2), Color.parseColor(if (showLiveStats) "#00E5FF" else "#FF4081"))
                    }
                }

                val titleTv = TextView(a).apply {
                    text = if (showLiveStats) "Video Info (Live)" else "File Details"
                    textSize = 18f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#FFD740"))
                }
                card.addView(titleTv)

                val hintTv = TextView(a).apply {
                    text = "Long-press any text to select & copy part"
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(2), 0, dp(10))
                }
                card.addView(hintTv)

                val scroll = ScrollView(a).apply {
                    isVerticalScrollBarEnabled = true
                }
                val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

                val detailsTv = TextView(a).apply {
                    text = richDetails
                    textSize = 13.5f
                    setLineSpacing(dp(3).toFloat(), 1.05f)
                    setTextIsSelectable(true)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#161E31"))
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), Color.parseColor("#2A3654"))
                    }
                }
                content.addView(detailsTv, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ))

                var liveTv: TextView? = null
                var livePlainRef = ""
                if (showLiveStats) {
                    val initLive = buildLiveStatsSpannable(a)
                    livePlainRef = initLive.second
                    liveTv = TextView(a).apply {
                        text = initLive.first
                        textSize = 13.2f
                        setLineSpacing(dp(3).toFloat(), 1.05f)
                        setTextIsSelectable(true)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#11222A"))
                            cornerRadius = dp(12).toFloat()
                            setStroke(dp(1), Color.parseColor("#00E676"))
                        }
                    }
                    content.addView(liveTv, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) })
                }

                scroll.addView(content)
                val maxH = (a.resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(dp(220))
                card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    weight = 1f
                })
                // Cap ScrollView height cleanly so buttons always remain visible
                scroll.post {
                    if (scroll.height > maxH) {
                        scroll.layoutParams = scroll.layoutParams.apply { height = maxH }
                    }
                }

                val btnRow = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(12), 0, 0)
                }

                var dlg: AlertDialog? = null

                val copyBtn = TextView(a).apply {
                    text = "Copy All"
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#00E5FF"))
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#2200E5FF"))
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(1), Color.parseColor("#00E5FF"))
                    }
                    setOnClickListener {
                        val full = if (showLiveStats && livePlainRef.isNotEmpty()) {
                            plainDetails + "\n\n" + livePlainRef
                        } else {
                            plainDetails
                        }
                        copy(a, full)
                    }
                }

                val okBtn = TextView(a).apply {
                    text = "OK"
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#061612"))
                    gravity = Gravity.CENTER
                    setPadding(dp(18), dp(10), dp(18), dp(10))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#00E676"))
                        cornerRadius = dp(22).toFloat()
                    }
                    setOnClickListener { dlg?.dismiss() }
                }

                btnRow.addView(copyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                })
                btnRow.addView(okBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(btnRow)

                val h = Handler(Looper.getMainLooper())
                val liveTick = object : Runnable {
                    override fun run() {
                        val tv = liveTv ?: return
                        if (a.isFinishing || a.isDestroyed || dlg?.isShowing != true) return
                        val res = buildLiveStatsSpannable(a)
                        livePlainRef = res.second
                        if (!tv.hasSelection()) {
                            tv.text = res.first
                        }
                        h.postDelayed(this, 500L)
                    }
                }

                val dialog = AlertDialog.Builder(a)
                    .setView(card)
                    .setOnDismissListener { h.removeCallbacks(liveTick) }
                    .create()
                dlg = dialog
                dialog.window?.apply {
                    setBackgroundDrawableResource(android.R.color.transparent)
                    setLayout(
                        (a.resources.displayMetrics.widthPixels * 0.94f).toInt(),
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                dialog.show()
                if (showLiveStats) h.postDelayed(liveTick, 500L)
            }
        }.start()
    }
}
