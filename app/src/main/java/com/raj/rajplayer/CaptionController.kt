package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

@OptIn(UnstableApi::class)
object CaptionController {

    const val REQ_IMPORT_SUBTITLE = 7721

    private const val PREF_NAME = "loveplayer_caption_prefs"
    private const val KEY_OS_API = "opensubtitles_api_key"
    private const val KEY_OS_REMAINING = "opensubtitles_remaining"
    private const val KEY_GROQ_API = "groq_api_key"
    private const val KEY_ONLINE_LANG = "online_sub_lang"
    private const val KEY_ONLINE_SRC = "online_sub_src"

    enum class SourceMode { NONE, EMBEDDED, EXTERNAL, LIVE_AI }
    enum class TranslateMode(val label: String, val targetLang: String, val bilingual: Boolean) {
        OFF("Off (Original)", "", false),
        BILINGUAL_HI("Bilingual (Original + Hindi)", "hi", true),
        BILINGUAL_EN("Bilingual (Original + English)", "en", true),
        ONLY_HI("Hindi Only", "hi", false),
        ONLY_EN("English Only", "en", false)
    }
    enum class LiveAiLang(val label: String, val langCode: String, val toEnglish: Boolean) {
        HINDI("Hindi", "hi", false),
        ENGLISH("English", "en", false),
        AUTO_TO_EN("Auto \u2192 English Translate", "", true)
    }

    data class SubCue(val startMs: Long, val endMs: Long, val text: String)

    data class OnlineSubItem(
        val title: String,
        val lang: String,
        val fileId: Long,
        val downloads: Int
    )

    @Volatile
    var sourceMode: SourceMode = SourceMode.NONE
        private set

    @Volatile
    var translateMode: TranslateMode = TranslateMode.OFF
        private set

    @Volatile
    var liveAiLang: LiveAiLang = LiveAiLang.HINDI
        private set

    @Volatile
    var onActiveChanged: ((Boolean) -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val netExec = Executors.newFixedThreadPool(2)
    private val liveExec = Executors.newSingleThreadExecutor()

    @Volatile
    private var overlayRef: WeakReference<TextView>? = null
    @Volatile
    private var attachedPlayerRef: WeakReference<ExoPlayer>? = null

    private val exoCueListener = object : androidx.media3.common.Player.Listener {
        override fun onCues(cueGroup: CueGroup) {
            this@CaptionController.onCues(cueGroup)
        }
    }

    private fun ensureCueListener(player: ExoPlayer?) {
        val p = player ?: try { Engine.mp?.player } catch (_: Throwable) { null } ?: return
        if (attachedPlayerRef?.get() === p) return
        try { attachedPlayerRef?.get()?.removeListener(exoCueListener) } catch (_: Throwable) {}
        attachedPlayerRef = WeakReference(p)
        mainHandler.post {
            try { p.addListener(exoCueListener) } catch (_: Throwable) {}
        }
    }
    @Volatile
    private var lastCueText: String = ""
    @Volatile
    private var externalCues: List<SubCue> = emptyList()
    @Volatile
    private var externalName: String = ""
    @Volatile
    private var lastEmbeddedGroup: Int = -1
    @Volatile
    private var lastEmbeddedTrack: Int = -1
    @Volatile
    private var lastEmbeddedLabel: String = ""
    @Volatile
    private var lastActiveBeforeOff: SourceMode = SourceMode.NONE

    private val translationCache = ConcurrentHashMap<String, String>()
    private val translationInFlight = ConcurrentHashMap.newKeySet<String>()

    // Live AI audio chunk buffer (internal ExoPlayer PCM -> works with Bluetooth!)
    private val pcmLock = Any()
    private var pcmBuf = ByteArrayOutputStream(120000)
    private var lastVoiceMs = 0L
    private var lastChunkSentMs = 0L
    @Volatile
    private var liveInFlight = false
    @Volatile
    private var liveApiKeyCache = ""

    private val idleClearRun = Runnable {
        if (sourceMode == SourceMode.LIVE_AI) {
            lastCueText = ""
            renderCurrentText()
        }
    }

    private val externalTick = object : Runnable {
        override fun run() {
            if (sourceMode != SourceMode.EXTERNAL) return
            val pos = try { Engine.mp?.getTime() ?: -1L } catch (_: Throwable) { -1L }
            if (pos >= 0L) {
                val cue = findCueAt(pos)
                val raw = cue?.text ?: ""
                updateDisplayForRawText(raw)
                if (translateMode != TranslateMode.OFF && cue != null) {
                    prefetchTranslationsAround(pos)
                }
            }
            mainHandler.postDelayed(this, 180L)
        }
    }

    fun isActive(): Boolean = sourceMode != SourceMode.NONE

    private fun notifyActiveChanged() {
        val active = isActive()
        mainHandler.post {
            try { onActiveChanged?.invoke(active) } catch (_: Throwable) { }
        }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun bindView(tv: TextView) {
        ensureCueListener(null)
        overlayRef = WeakReference(tv)
        renderCurrentText()
        notifyActiveChanged()
    }

    fun unbindView(tv: TextView?) {
        if (tv == null || overlayRef?.get() === tv) {
            overlayRef = null
        }
    }

    fun onSeek() {
        if (sourceMode == SourceMode.LIVE_AI) {
            synchronized(pcmLock) { pcmBuf.reset() }
            lastCueText = ""
            mainHandler.removeCallbacks(idleClearRun)
            renderCurrentText()
        } else if (sourceMode == SourceMode.EXTERNAL) {
            mainHandler.removeCallbacks(externalTick)
            mainHandler.post(externalTick)
        }
    }

    fun resetToDefaultOff(player: ExoPlayer?) {
        ensureCueListener(player)
        stopLiveAi()
        mainHandler.removeCallbacks(externalTick)
        mainHandler.removeCallbacks(idleClearRun)
        sourceMode = SourceMode.NONE
        lastActiveBeforeOff = SourceMode.NONE
        externalCues = emptyList()
        externalName = ""
        lastEmbeddedGroup = -1
        lastEmbeddedTrack = -1
        lastEmbeddedLabel = ""
        lastCueText = ""
        disableEmbeddedTextTrack(player)
        renderCurrentText()
        notifyActiveChanged()
    }

    private fun turnOffKeepingLast(player: ExoPlayer?) {
        if (sourceMode != SourceMode.NONE) {
            lastActiveBeforeOff = sourceMode
        }
        stopLiveAi()
        mainHandler.removeCallbacks(externalTick)
        mainHandler.removeCallbacks(idleClearRun)
        sourceMode = SourceMode.NONE
        lastCueText = ""
        disableEmbeddedTextTrack(player)
        renderCurrentText()
        notifyActiveChanged()
    }

    private fun disableEmbeddedTextTrack(player: ExoPlayer?) {
        try {
            player?.let { p ->
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
        } catch (_: Throwable) { }
    }

    private fun stopLiveAi() {
        BoostAudioProcessor.pcmTap = null
        synchronized(pcmLock) { pcmBuf.reset() }
        liveInFlight = false
        mainHandler.removeCallbacks(idleClearRun)
    }

    fun onCues(cueGroup: CueGroup) {
        if (sourceMode != SourceMode.EMBEDDED) return
        val raw = try {
            cueGroup.cues
                .mapNotNull { it.text?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .joinToString("\n")
        } catch (_: Throwable) {
            ""
        }
        updateDisplayForRawText(raw)
    }

    private fun updateDisplayForRawText(raw: String) {
        val clean = OfflineSubtitleTranslator.sanitizeSubtitle(raw)
        if (clean.isEmpty()) {
            if (lastCueText.isNotEmpty()) {
                lastCueText = ""
                renderCurrentText()
            }
            return
        }
        val tMode = translateMode
        if (tMode == TranslateMode.OFF) {
            if (lastCueText != clean) {
                lastCueText = clean
                renderCurrentText()
            }
            return
        }
        val cacheKey = "${tMode.targetLang}|$clean"
        val translated = translationCache[cacheKey]
        if (translated != null) {
            val formatted = formatTranslated(clean, translated, tMode)
            if (lastCueText != formatted) {
                lastCueText = formatted
                renderCurrentText()
            }
        } else {
            if (lastCueText != clean) {
                lastCueText = clean
                renderCurrentText()
            }
            requestAsyncTranslate(clean, tMode)
        }
    }

    private fun formatTranslated(original: String, translated: String, tMode: TranslateMode): String {
        val tr = translated.trim()
        if (tr.isEmpty()) return original
        return if (tMode.bilingual) {
            if (tr.equals(original, ignoreCase = true)) original else "$original\n$tr"
        } else {
            tr
        }
    }

    private fun requestAsyncTranslate(text: String, tMode: TranslateMode) {
        val key = "${tMode.targetLang}|$text"
        if (translationCache.containsKey(key) || !translationInFlight.add(key)) return
        netExec.execute {
            try {
                val offlineRes = OfflineSubtitleTranslator.translateOfflineSync(text, tMode.targetLang)
                val candidate = offlineRes ?: translateViaGoogleFree(text, tMode.targetLang)
                val cleanRes = OfflineSubtitleTranslator.sanitizeSubtitle(candidate ?: "")
                if (cleanRes.isNotEmpty() && OfflineSubtitleTranslator.isValidTranslation(text, cleanRes)) {
                    translationCache[key] = cleanRes
                    mainHandler.post {
                        if (translateMode == tMode && isActive()) {
                            if (sourceMode == SourceMode.EXTERNAL) {
                                val pos = try { Engine.mp?.getTime() ?: -1L } catch (_: Throwable) { -1L }
                                val cur = if (pos >= 0L) OfflineSubtitleTranslator.sanitizeSubtitle(findCueAt(pos)?.text ?: "") else ""
                                if (cur == text) {
                                    lastCueText = formatTranslated(text, cleanRes, tMode)
                                    renderCurrentText()
                                }
                            } else if (sourceMode == SourceMode.EMBEDDED && lastCueText == text) {
                                lastCueText = formatTranslated(text, cleanRes, tMode)
                                renderCurrentText()
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                translationInFlight.remove(key)
            }
        }
    }

    private fun prefetchTranslationsAround(posMs: Long) {
        val list = externalCues
        val tMode = translateMode
        if (list.isEmpty() || tMode == TranslateMode.OFF) return
        var idx = findCueIndexAtOrAfter(posMs)
        var count = 0
        while (idx in list.indices && count < 6) {
            val txt = OfflineSubtitleTranslator.sanitizeSubtitle(list[idx].text)
            if (txt.isNotEmpty()) requestAsyncTranslate(txt, tMode)
            idx++
            count++
        }
    }

    private fun translateViaGoogleFree(text: String, targetLang: String): String? {
        val q = URLEncoder.encode(text, "UTF-8")
        val urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$q"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 8000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(body)
            val segs = arr.optJSONArray(0) ?: return null
            val sb = StringBuilder()
            for (i in 0 until segs.length()) {
                val seg = segs.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                if (piece.isNotEmpty()) sb.append(piece)
            }
            sb.toString().trim().takeIf { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }

    private fun renderCurrentText() {
        mainHandler.post {
            val tv = overlayRef?.get() ?: return@post
            if (sourceMode == SourceMode.NONE || lastCueText.isEmpty()) {
                tv.text = ""
                tv.visibility = View.GONE
            } else {
                tv.text = lastCueText
                tv.visibility = View.VISIBLE
                tv.bringToFront()
            }
        }
    }

    private fun activeSourceSubtitle(): String = when (sourceMode) {
        SourceMode.NONE -> "None"
        SourceMode.EMBEDDED -> lastEmbeddedLabel.ifBlank { "Embedded Subtitle" }
        SourceMode.EXTERNAL -> externalName.ifBlank { "Imported Subtitle" }
        SourceMode.LIVE_AI -> "Live AI (${liveAiLang.label})"
    }

    private fun listEmbeddedTracks(player: ExoPlayer?): List<Triple<Int, Int, String>> {
        val out = ArrayList<Triple<Int, Int, String>>()
        if (player == null) return out
        try {
            val groups = player.currentTracks.groups
            var n = 1
            for (gi in groups.indices) {
                val g = groups[gi]
                if (g.type != C.TRACK_TYPE_TEXT) continue
                for (ti in 0 until g.length) {
                    val fmt = g.getTrackFormat(ti)
                    val lang = fmt.language?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
                    val lbl = fmt.label?.takeIf { it.isNotBlank() }
                    val title = when {
                        lbl != null && lang != null -> "$lbl ($lang)"
                        lbl != null -> lbl
                        lang != null -> "Track $n ($lang)"
                        else -> "Subtitle Track $n"
                    }
                    out.add(Triple(gi, ti, title))
                    n++
                }
            }
        } catch (_: Throwable) { }
        return out
    }


    private fun fmtElapsedMs(startMs: Long): String {
        if (startMs <= 0L) return "00:00"
        val sec = ((SystemClock.elapsedRealtime() - startMs) / 1000L).coerceAtLeast(0L)
        return String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
    }

    private fun showOfflinePackProgressDialog(activity: Activity, onStateChanged: ((Boolean) -> Unit)? = null) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1524"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
        }
        box.addView(TextView(activity).apply {
            text = "Downloading Offline Hindi Pack"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD54F"))
        })
        val subTv = TextView(activity).apply {
            text = "Size: ~30 MB  •  Elapsed: ${fmtElapsedMs(OfflineSubtitleTranslator.downloadStartMs)}"
            textSize = 13.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, dp(6), 0, dp(10))
        }
        box.addView(subTv)
        val pb = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#38BDF8"))
        }
        box.addView(pb, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
        box.addView(TextView(activity).apply {
            text = "इंटरनेट चालू रखें। Hide दबाने पर भी डाउनलोड बैकग्राउंड में चलता रहेगा और पूरा होते ही अलर्ट आ जाएगा।"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(12))
        })

        var pDlg: AlertDialog? = null
        var timerAlive = true
        val hideBtn = TextView(activity).apply {
            text = "Hide (Background)"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0B1220"))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#38BDF8"))
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener {
                timerAlive = false
                pDlg?.dismiss()
                PlaybackErrorUi.show(
                    activity,
                    "Downloading in background...",
                    "बैकग्राउंड में डाउनलोड जारी है",
                    0xFF38BDF8.toInt(),
                    0xFFFACC15.toInt()
                )
            }
        }
        box.addView(hideBtn, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val tickRun = object : Runnable {
            override fun run() {
                if (!timerAlive || !OfflineSubtitleTranslator.downloading) return
                subTv.text = "Size: ~30 MB  •  Elapsed: ${fmtElapsedMs(OfflineSubtitleTranslator.downloadStartMs)}"
                mainHandler.postDelayed(this, 1000L)
            }
        }

        val progressDialog = AlertDialog.Builder(activity).setView(box).create()
        progressDialog.setCancelable(true)
        progressDialog.setCanceledOnTouchOutside(true)
        progressDialog.setOnDismissListener { timerAlive = false }
        pDlg = progressDialog
        progressDialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((activity.resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        BgTaskHub.startOrUpdate(
            "offline_hindi_pack",
            "Offline Hindi Pack",
            "Downloading ~30 MB",
            -1
        ) { host -> showOfflinePackProgressDialog(host, onStateChanged) }
        progressDialog.show()
        mainHandler.post(tickRun)

        OfflineSubtitleTranslator.downloadHindiPack { ok, msg ->
            BgTaskHub.finish("offline_hindi_pack")
            if (ok) mainHandler.post { onOfflinePackActivated(activity) }
            mainHandler.post {
                timerAlive = false
                try { pDlg?.dismiss() } catch (_: Throwable) {}
                if (ok) translationCache.clear()
                onStateChanged?.invoke(ok)
                PlaybackErrorUi.show(
                    activity,
                    if (ok) "Offline Hindi Pack Ready ✓" else "Download failed: $msg",
                    if (ok) "ऑफलाइन हिंदी ट्रांसलेशन चालू" else "इंटरनेट चेक करें",
                    if (ok) 0xFF22C55E.toInt() else 0xFFEF4444.toInt(),
                    0xFFFACC15.toInt()
                )
            }
        }
    }

    private fun onOfflinePackActivated(activity: Activity) {
        val player = try { Engine.mp?.player } catch (_: Throwable) { null }
        ensureCueListener(player)
        if (translateMode == TranslateMode.OFF) {
            translateMode = TranslateMode.ONLY_HI
            translationCache.clear()
        }
        if (sourceMode == SourceMode.NONE) {
            val embedded = listEmbeddedTracks(player)
            if (embedded.isNotEmpty()) {
                val (gi, ti, label) = embedded[0]
                selectEmbeddedTrack(activity, player, gi, ti, label)
                android.widget.Toast.makeText(activity, "Offline Hindi Captions ON ($label)", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            if (externalCues.isNotEmpty()) {
                activateExternal(activity, player, externalName, externalCues)
                android.widget.Toast.makeText(activity, "Offline Hindi Captions ON", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            PlaybackErrorUi.show(
                activity,
                "Offline Hindi Pack Ready \u2713",
                "Is video mein built-in subtitle track nahi hai.\n'Import Subtitle (.srt/.vtt/.ass)' se subtitle load karein \u2014 turant offline Hindi dikhega.",
                0xFF00E676.toInt(),
                0xFFFFD54F.toInt()
            )
        } else {
            val cur = lastCueText
            lastCueText = ""
            if (sourceMode == SourceMode.EXTERNAL) {
                val pos = try { Engine.mp?.getTime() ?: -1L } catch (_: Throwable) { -1L }
                if (pos >= 0L) {
                    val raw = findCueAt(pos)?.text ?: ""
                    if (raw.isNotEmpty()) updateDisplayForRawText(raw)
                }
            } else if (cur.isNotEmpty()) {
                updateDisplayForRawText(cur)
            }
            android.widget.Toast.makeText(activity, "Offline Hindi Translate ON", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleOfflinePackTap(activity: Activity) {
        if (OfflineSubtitleTranslator.downloading || !OfflineSubtitleTranslator.hindiPackReady) {
            showOfflinePackProgressDialog(activity)
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Offline Hindi Pack Ready ✓")
            .setMessage("Offline ML Kit Hindi/English translation pack (~30 MB) is installed. Remove it to free storage?")
            .setPositiveButton("Keep", null)
            .setNegativeButton("Delete") { _, _ ->
                OfflineSubtitleTranslator.deleteHindiPack { ok ->
                    mainHandler.post {
                        if (ok) {
                            PlaybackErrorUi.show(
                                activity,
                                "Offline pack deleted",
                                "ऑफलाइन पैक हट गया",
                                0xFF38BDF8.toInt(),
                                0xFFFACC15.toInt()
                            )
                        }
                    }
                }
            }
            .show()
    }

    // ================= MAIN CC DIALOG =================
    fun openDialog(activity: Activity, player: ExoPlayer?) {
        ensureCueListener(player)
        OfflineSubtitleTranslator.refreshPackState()
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1524"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor(if (isActive()) "#00E676" else "#00E5FF"))
            }
        }

        var dlg: AlertDialog? = null

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(10))
        }
        val titleTv = TextView(activity).apply {
            text = "Captions / Subtitles"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD740"))
        }
        val closeTv = TextView(activity).apply {
            text = "\u2715"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(12), dp(4), dp(4), dp(4))
            setOnClickListener { dlg?.dismiss() }
        }
        header.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeTv)
        card.addView(header)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        fun addMenuButton(title: String, sub: String, accentHex: String, selected: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(11), dp(13), dp(11))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (selected) "#1C3535" else "#161E31"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor(if (selected) accentHex else "#26314A"))
                }
                setOnClickListener {
                    dlg?.dismiss()
                    onClick()
                }
            }
            val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(activity).apply {
                text = title
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (selected) accentHex else "#F1F5F9"))
            })
            if (sub.isNotEmpty()) {
                col.addView(TextView(activity).apply {
                    text = sub
                    textSize = 11.8f
                    setTextColor(Color.parseColor("#94A3B8"))
                })
            }
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                row.addView(TextView(activity).apply {
                    text = "\u2713"
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(accentHex))
                })
            }
            listBox.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) })
        }

        // 1. Off (None)
        addMenuButton(
            "Off (None)",
            if (isActive()) "Active: ${activeSourceSubtitle()}  \u2022  Tap to turn off" else "Captions are off",
            "#38BDF8",
            selected = sourceMode == SourceMode.NONE
        ) {
            turnOffKeepingLast(player)
            PlaybackErrorUi.show(activity, "Captions: OFF", "\u0915\u0948\u092A\u094D\u0936\u0928 \u092C\u0902\u0926 \u0939\u0948", 0xFF38BDF8.toInt(), 0xFFFACC15.toInt())
        }

        // 2. Built-in Embedded Subtitle Tracks (if video has any)
        val embedded = listEmbeddedTracks(player)
        for ((gi, ti, label) in embedded) {
            val isSel = sourceMode == SourceMode.EMBEDDED && lastEmbeddedGroup == gi && lastEmbeddedTrack == ti
            addMenuButton(
                "Video Subtitle: $label",
                "Built-in subtitle track",
                "#A78BFA",
                selected = isSel
            ) {
                selectEmbeddedTrack(activity, player, gi, ti, label)
            }
        }

        // 3. Import Subtitle File (.srt / .vtt / .ass / .zip)
        addMenuButton(
            "Import Subtitle",
            if (externalName.isNotEmpty() && sourceMode == SourceMode.EXTERNAL) "Loaded: $externalName"
            else "Load .srt, .vtt, .ass or .zip from storage",
            "#00E676",
            selected = sourceMode == SourceMode.EXTERNAL
        ) {
            openImportPicker(activity)
        }

        // 4. Subtitle Translation (Offline ML Kit + auto-fallback)
        addMenuButton(
            "Translate Subtitles",
            "Mode: ${translateMode.label}",
            "#FFD54F",
            selected = translateMode != TranslateMode.OFF
        ) {
            openTranslateDialog(activity)
        }

        // 5. Offline Hindi Pack (ML Kit)
        val offSub = when {
            OfflineSubtitleTranslator.downloading ->
                "Downloading (~30 MB)... ${fmtElapsedMs(OfflineSubtitleTranslator.downloadStartMs)} \u2022 Tap to view"
            OfflineSubtitleTranslator.hindiPackReady ->
                "Ready \u2713 (Offline Hindi Translate) \u2022 Tap to use / manage"
            else ->
                "~30 MB one-time download for offline Hindi subtitles"
        }
        val offAccent = when {
            OfflineSubtitleTranslator.downloading -> "#FFD54F"
            OfflineSubtitleTranslator.hindiPackReady -> "#00E676"
            else -> "#38BDF8"
        }
        addMenuButton(
            "Offline Hindi Pack (ML Kit)",
            offSub,
            offAccent,
            selected = OfflineSubtitleTranslator.hindiPackReady || OfflineSubtitleTranslator.downloading
        ) {
            if (OfflineSubtitleTranslator.hindiPackReady && !OfflineSubtitleTranslator.downloading &&
                (sourceMode == SourceMode.NONE || translateMode == TranslateMode.OFF)
            ) {
                onOfflinePackActivated(activity)
            } else {
                handleOfflinePackTap(activity)
            }
        }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }
        card.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val dialog = AlertDialog.Builder(activity).setView(card).create()
        dlg = dialog
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((activity.resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun tryResumeLastSource(activity: Activity, player: ExoPlayer?): Boolean {
        when (lastActiveBeforeOff) {
            SourceMode.EXTERNAL -> if (externalCues.isNotEmpty()) {
                activateExternal(activity, player, externalName, externalCues)
                return true
            }
            SourceMode.EMBEDDED -> if (lastEmbeddedGroup >= 0 && lastEmbeddedTrack >= 0 && player != null) {
                selectEmbeddedTrack(activity, player, lastEmbeddedGroup, lastEmbeddedTrack, lastEmbeddedLabel)
                return true
            }
            SourceMode.LIVE_AI -> {
                val key = prefs(activity).getString(KEY_GROQ_API, "")?.trim() ?: ""
                if (key.isNotEmpty() && player != null) {
                    startLiveAi(activity, player, liveAiLang, key)
                    return true
                }
            }
            else -> {}
        }
        if (externalCues.isNotEmpty()) {
            activateExternal(activity, player, externalName, externalCues)
            return true
        }
        val embedded = listEmbeddedTracks(player)
        if (embedded.isNotEmpty() && player != null) {
            val first = embedded[0]
            selectEmbeddedTrack(activity, player, first.first, first.second, first.third)
            return true
        }
        return false
    }

    private fun selectEmbeddedTrack(activity: Activity, player: ExoPlayer?, gi: Int, ti: Int, label: String) {
        ensureCueListener(player)
        if (player == null) return
        try {
            stopLiveAi()
            mainHandler.removeCallbacks(externalTick)
            val groups = player.currentTracks.groups
            if (gi !in groups.indices) return
            val group = groups[gi]
            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(ti))
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .addOverride(override)
                .build()
            sourceMode = SourceMode.EMBEDDED
            lastEmbeddedGroup = gi
            lastEmbeddedTrack = ti
            lastEmbeddedLabel = label
            lastCueText = ""
            renderCurrentText()
            notifyActiveChanged()
            PlaybackErrorUi.show(activity, "Subtitle: $label", "\u0938\u092C\u091F\u093E\u0907\u091F\u0932 \u091A\u093E\u0932\u0942", 0xFF22C55E.toInt(), 0xFFFACC15.toInt())
        } catch (_: Throwable) { }
    }

    // ================= MANUAL IMPORT CAPTION =================
    fun openImportPicker(activity: Activity) {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            activity.startActivityForResult(intent, REQ_IMPORT_SUBTITLE)
        } catch (_: Throwable) {
            try {
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                activity.startActivityForResult(intent, REQ_IMPORT_SUBTITLE)
            } catch (_: Throwable) {
                PlaybackErrorUi.show(activity, "File picker unavailable", "\u092B\u093C\u093E\u0907\u0932 \u092A\u093F\u0915\u0930 \u0928\u0939\u0940\u0902 \u0916\u0941\u0932\u093E")
            }
        }
    }

    fun handleActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_IMPORT_SUBTITLE) return false
        if (resultCode != Activity.RESULT_OK) return true
        val uri = data?.data ?: return true
        importFromUri(activity, uri)
        return true
    }

    fun importFromUri(activity: Activity, uri: Uri) {
        val appCtx = activity.applicationContext
        val name = try { Engine.nameOf(appCtx, uri) } catch (_: Throwable) { "Subtitle" }
        netExec.execute {
            try {
                val rawBytes = appCtx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (rawBytes == null || rawBytes.isEmpty()) {
                    mainHandler.post {
                        PlaybackErrorUi.show(activity, "Empty subtitle file", "\u092B\u093C\u093E\u0907\u0932 \u0916\u093E\u0932\u0940 \u0939\u0948")
                    }
                    return@execute
                }
                val (subName, subText) = extractTextFromBytes(name, rawBytes)
                val cues = parseSubtitles(subText)
                mainHandler.post {
                    if (cues.isEmpty()) {
                        PlaybackErrorUi.show(
                            activity,
                            "Unsupported or invalid subtitle file",
                            "\u0938\u0939\u0940 .srt / .vtt / .ass / .zip \u092B\u093C\u093E\u0907\u0932 \u091A\u0941\u0928\u0947\u0902"
                        )
                    } else {
                        activateExternal(activity, Engine.mp?.player, subName, cues)
                    }
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    PlaybackErrorUi.show(activity, "Failed to import subtitle", "\u0938\u092C\u091F\u093E\u0907\u091F\u0932 \u0932\u094B\u0921 \u0928\u0939\u0940\u0902 \u0939\u0941\u0906")
                }
            }
        }
    }

    private fun extractTextFromBytes(name: String, raw: ByteArray): Pair<String, String> {
        val isZip = name.lowercase(Locale.US).endsWith(".zip") ||
            (raw.size >= 4 && raw[0] == 0x50.toByte() && raw[1] == 0x4B.toByte())
        if (isZip) {
            ZipInputStream(BufferedInputStream(raw.inputStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val en = entry.name.lowercase(Locale.US)
                    if (!entry.isDirectory && (en.endsWith(".srt") || en.endsWith(".vtt") || en.endsWith(".ass") || en.endsWith(".ssa"))) {
                        val b = zis.readBytes()
                        val niceName = entry.name.substringAfterLast('/')
                        return niceName to decodeSubtitleBytes(b)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return name to decodeSubtitleBytes(raw)
    }

    private fun decodeSubtitleBytes(b: ByteArray): String {
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) {
            return String(b, 3, b.size - 3, Charsets.UTF_8)
        }
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) {
            return String(b, 2, b.size - 2, Charset.forName("UTF-16LE"))
        }
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) {
            return String(b, 2, b.size - 2, Charset.forName("UTF-16BE"))
        }
        return String(b, Charsets.UTF_8)
    }

    private fun activateExternal(activity: Activity, player: ExoPlayer?, name: String, cues: List<SubCue>) {
        stopLiveAi()
        disableEmbeddedTextTrack(player)
        externalName = name
        externalCues = cues
        sourceMode = SourceMode.EXTERNAL
        lastCueText = ""
        mainHandler.removeCallbacks(externalTick)
        mainHandler.post(externalTick)
        notifyActiveChanged()
        PlaybackErrorUi.show(
            activity,
            "Caption loaded (${cues.size} lines)",
            "\u0915\u0948\u092A\u094D\u0936\u0928 \u0932\u0917 \u0917\u092F\u093E (${cues.size} \u0932\u093E\u0907\u0928)",
            0xFF22C55E.toInt(),
            0xFFFACC15.toInt()
        )
    }

    // ================= SUBTITLE PARSER (.SRT / .VTT / .ASS / .SSA) =================
    private fun parseSubtitles(content: String): List<SubCue> {
        val text = content.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.isEmpty()) return emptyList()
        if (text.contains("[Events]", ignoreCase = true) && text.contains("Dialogue:", ignoreCase = true)) {
            return parseAss(text)
        }
        return parseSrtOrVtt(text)
    }

    private fun parseSrtOrVtt(text: String): List<SubCue> {
        val cues = ArrayList<SubCue>()
        val blocks = text.split(Regex("\n\\s*\n"))
        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue
            val arrowIdx = lines.indexOfFirst { it.contains("-->") }
            if (arrowIdx < 0) continue
            val parts = lines[arrowIdx].split("-->")
            if (parts.size < 2) continue
            val start = parseTimestampMs(parts[0].trim())
            val end = parseTimestampMs(parts[1].trim().split(Regex("\\s+")).firstOrNull() ?: "")
            if (start < 0L || end <= start) continue
            val body = lines.subList(arrowIdx + 1, lines.size)
                .joinToString("\n")
                .replace(Regex("<[^>]+>"), "")
                .replace(Regex("\\{\\\\[^}]*\\}"), "")
                .trim()
            if (body.isNotEmpty()) cues.add(SubCue(start, end, body))
        }
        cues.sortBy { it.startMs }
        return cues
    }

    private fun parseAss(text: String): List<SubCue> {
        val cues = ArrayList<SubCue>()
        for (line in text.lines()) {
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
            val payload = line.substringAfter(':').trim()
            val parts = payload.split(",", limit = 10)
            if (parts.size < 10) continue
            val start = parseAssTimeMs(parts[1].trim())
            val end = parseAssTimeMs(parts[2].trim())
            if (start < 0L || end <= start) continue
            val body = parts[9]
                .replace(Regex("\\{[^}]*\\}"), "")
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .trim()
            if (body.isNotEmpty()) cues.add(SubCue(start, end, body))
        }
        cues.sortBy { it.startMs }
        return cues
    }

    private fun parseTimestampMs(s: String): Long {
        val m3 = Regex("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})").find(s)
        if (m3 != null) {
            val h = m3.groupValues[1].toLongOrNull() ?: 0L
            val m = m3.groupValues[2].toLongOrNull() ?: 0L
            val sec = m3.groupValues[3].toLongOrNull() ?: 0L
            val msRaw = m3.groupValues[4].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            return ((h * 3600L) + (m * 60L) + sec) * 1000L + msRaw
        }
        val m2 = Regex("(\\d{1,2}):(\\d{2})[,.](\\d{1,3})").find(s)
        if (m2 != null) {
            val m = m2.groupValues[1].toLongOrNull() ?: 0L
            val sec = m2.groupValues[2].toLongOrNull() ?: 0L
            val msRaw = m2.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            return ((m * 60L) + sec) * 1000L + msRaw
        }
        return -1L
    }

    private fun parseAssTimeMs(s: String): Long {
        val m = Regex("(\\d+):(\\d{2}):(\\d{2})\\.(\\d{1,2})").find(s) ?: return -1L
        val h = m.groupValues[1].toLongOrNull() ?: 0L
        val min = m.groupValues[2].toLongOrNull() ?: 0L
        val sec = m.groupValues[3].toLongOrNull() ?: 0L
        val cs = m.groupValues[4].padEnd(2, '0').take(2).toLongOrNull() ?: 0L
        return ((h * 3600L) + (min * 60L) + sec) * 1000L + (cs * 10L)
    }

    private fun findCueAt(posMs: Long): SubCue? {
        val list = externalCues
        if (list.isEmpty()) return null
        var lo = 0
        var hi = list.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].startMs <= posMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (ans >= 0 && posMs <= list[ans].endMs) return list[ans]
        return null
    }

    private fun findCueIndexAtOrAfter(posMs: Long): Int {
        val list = externalCues
        var lo = 0
        var hi = list.lastIndex
        var ans = list.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].endMs >= posMs) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return ans
    }

    // ================= ONLINE SUBTITLES DIALOG =================
    private val onlineSources = arrayOf("opensubtitles.com", "subtitles.com", "caption.com")
    private val onlineLangNames = arrayOf("Hindi", "English", "All", "Urdu", "Tamil", "Telugu", "Bengali")
    private val onlineLangCodes = arrayOf("hi", "en", "", "ur", "ta", "te", "bn")

    private fun cleanQueryTitle(raw: String): String {
        return raw.substringBeforeLast('.')
            .replace(Regex("[_#]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun openOnlineSubtitleDialog(activity: Activity, player: ExoPlayer?) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val sp = prefs(activity)
        var srcIdx = sp.getInt(KEY_ONLINE_SRC, 0).coerceIn(0, onlineSources.lastIndex)
        var langIdx = sp.getInt(KEY_ONLINE_LANG, 0).coerceIn(0, onlineLangNames.lastIndex)
        val remaining = sp.getInt(KEY_OS_REMAINING, 5)
        val hasOsKey = !sp.getString(KEY_OS_API, "").isNullOrBlank()

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141820"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#00E676"))
            }
        }

        var dlg: AlertDialog? = null

        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        top.addView(TextView(activity).apply {
            text = "Online subtitles"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(activity).apply {
            text = "\u2715"
            textSize = 19f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(10), dp(2), dp(2), dp(2))
            setOnClickListener { dlg?.dismiss() }
        })
        card.addView(top)

        card.addView(TextView(activity).apply {
            text = "Search subtitle from:"
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
        })
        val srcTv = TextView(activity).apply {
            text = "${onlineSources[srcIdx]}  \u25BE"
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E676"))
            setPadding(0, dp(4), 0, dp(10))
            setOnClickListener {
                AlertDialog.Builder(activity)
                    .setTitle("Subtitle Source")
                    .setItems(onlineSources) { _, which ->
                        srcIdx = which
                        sp.edit().putInt(KEY_ONLINE_SRC, which).apply()
                        text = "${onlineSources[srcIdx]}  \u25BE"
                    }
                    .show()
            }
        }
        card.addView(srcTv)

        val remRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val remText = TextView(activity).apply {
            text = if (hasOsKey) "Remaining downloads: $remaining  (API Ready)"
            else "Remaining downloads: $remaining  \u2022  Tap to set free API Key"
            textSize = 13.5f
            setTextColor(Color.parseColor("#00E676"))
            setOnClickListener {
                promptApiKeyDialog(
                    activity,
                    "OpenSubtitles.com Free API Key",
                    "Get a free API Key from opensubtitles.com/consumers for direct 1-tap in-app search & download (leave empty to search in browser).",
                    KEY_OS_API
                ) {
                    dlg?.dismiss()
                    openOnlineSubtitleDialog(activity, player)
                }
            }
        }
        remRow.addView(remText)
        card.addView(remRow)

        card.addView(TextView(activity).apply {
            text = "Language:"
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
        })
        val langTv = TextView(activity).apply {
            text = "${onlineLangNames[langIdx]}  >"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E676"))
            setPadding(0, dp(4), 0, dp(12))
            setOnClickListener {
                AlertDialog.Builder(activity)
                    .setTitle("Subtitle Language")
                    .setItems(onlineLangNames) { _, which ->
                        langIdx = which
                        sp.edit().putInt(KEY_ONLINE_LANG, which).apply()
                        text = "${onlineLangNames[langIdx]}  >"
                    }
                    .show()
            }
        }
        card.addView(langTv)

        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2432"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#00E676"))
            }
        }
        val queryEt = EditText(activity).apply {
            setText(cleanQueryTitle(Engine.title))
            hint = "Enter movie / video name"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 14f
            background = null
            maxLines = 2
        }
        val clearBtn = TextView(activity).apply {
            text = "\u2715"
            textSize = 15f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(8), dp(6), dp(6), dp(6))
            setOnClickListener { queryEt.setText("") }
        }
        inputRow.addView(queryEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(clearBtn)
        card.addView(inputRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = TextView(activity).apply {
            text = "Cancel"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener { dlg?.dismiss() }
        }
        val searchBtn = TextView(activity).apply {
            text = "Search"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E676"))
            setPadding(dp(16), dp(10), dp(10), dp(10))
            setOnClickListener {
                val q = queryEt.text?.toString()?.trim() ?: ""
                if (q.isEmpty()) {
                    PlaybackErrorUi.show(activity, "Enter a search title", "\u0935\u0940\u0921\u093F\u092F\u094B \u0915\u093E \u0928\u093E\u092E \u0932\u093F\u0916\u0947\u0902")
                    return@setOnClickListener
                }
                val langCode = onlineLangCodes[langIdx]
                dlg?.dismiss()
                executeOnlineSearch(activity, player, srcIdx, q, langCode)
            }
        }
        btnRow.addView(cancelBtn)
        btnRow.addView(searchBtn)
        card.addView(btnRow)

        val dialog = AlertDialog.Builder(activity).setView(card).create()
        dlg = dialog
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((activity.resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun executeOnlineSearch(activity: Activity, player: ExoPlayer?, srcIdx: Int, query: String, langCode: String) {
        val enc = URLEncoder.encode(query, "UTF-8")
        if (srcIdx == 0) {
            val apiKey = prefs(activity).getString(KEY_OS_API, "")?.trim() ?: ""
            if (apiKey.isNotEmpty()) {
                searchOpenSubtitlesApi(activity, player, query, langCode, apiKey)
                return
            }
            val langPart = if (langCode.isNotEmpty()) "/sublanguageid-$langCode" else ""
            openUrlInBrowser(activity, "https://www.opensubtitles.com/en/en/search-all/q-$enc$langPart")
            return
        }
        if (srcIdx == 1) {
            openUrlInBrowser(activity, "https://subtitles.com/search?q=$enc")
            return
        }
        openUrlInBrowser(activity, "https://caption.com/?s=$enc")
    }

    private fun openUrlInBrowser(activity: Activity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            PlaybackErrorUi.show(
                activity,
                "Download subtitle then tap Import Caption",
                "\u0938\u092C\u091F\u093E\u0907\u091F\u0932 \u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u0915\u0930\u0915\u0947 Import Caption \u0938\u0947 \u0932\u0917\u093E\u090F\u0902",
                0xFF38BDF8.toInt(),
                0xFFFACC15.toInt()
            )
        } catch (_: Throwable) {
            PlaybackErrorUi.show(activity, "No browser found", "\u092C\u094D\u0930\u093E\u0909\u091C\u093C\u0930 \u0928\u0939\u0940\u0902 \u0916\u0941\u0932\u093E")
        }
    }

    private fun searchOpenSubtitlesApi(activity: Activity, player: ExoPlayer?, query: String, langCode: String, apiKey: String) {
        PlaybackErrorUi.show(activity, "Searching opensubtitles.com...", "\u0938\u092C\u091F\u093E\u0907\u091F\u0932 \u0916\u094B\u091C \u0930\u0939\u093E \u0939\u0948...", 0xFF38BDF8.toInt(), 0xFFFACC15.toInt())
        netExec.execute {
            try {
                val enc = URLEncoder.encode(query, "UTF-8")
                val langParam = if (langCode.isNotEmpty()) "&languages=$langCode" else ""
                val urlStr = "https://api.opensubtitles.com/api/v1/subtitles?query=$enc$langParam"
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Api-Key", apiKey)
                    setRequestProperty("User-Agent", "LovePlayer v1.0")
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                val stream: InputStream? = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                conn.disconnect()
                if (code !in 200..299) {
                    mainHandler.post {
                        PlaybackErrorUi.show(activity, "API error ($code) - check API key", "\u0938\u0930\u094D\u091A \u092B\u0947\u0932 ($code)")
                    }
                    return@execute
                }
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: JSONArray()
                val results = ArrayList<OnlineSubItem>()
                for (i in 0 until data.length().coerceAtMost(20)) {
                    val item = data.optJSONObject(i) ?: continue
                    val attrs = item.optJSONObject("attributes") ?: continue
                    val files = attrs.optJSONArray("files") ?: continue
                    if (files.length() == 0) continue
                    val f0 = files.optJSONObject(0) ?: continue
                    val fid = f0.optLong("file_id", 0L)
                    if (fid <= 0L) continue
                    val fname = f0.optString("file_name", "").ifBlank {
                        attrs.optString("release", "Subtitle #${i + 1}")
                    }
                    val lang = attrs.optString("language", "").uppercase(Locale.US)
                    val dlCount = attrs.optInt("download_count", 0)
                    results.add(OnlineSubItem(fname, lang, fid, dlCount))
                }
                mainHandler.post {
                    if (results.isEmpty()) {
                        PlaybackErrorUi.show(activity, "No subtitles found for this title", "\u0915\u094B\u0908 \u0938\u092C\u091F\u093E\u0907\u091F\u0932 \u0928\u0939\u0940\u0902 \u092E\u093F\u0932\u093E")
                    } else {
                        val labels = results.map { "[${it.lang}] ${it.title} (${it.downloads} DLs)" }.toTypedArray()
                        AlertDialog.Builder(activity)
                            .setTitle("Select Subtitle (${results.size})")
                            .setItems(labels) { _, which ->
                                downloadOpenSubtitleFile(activity, player, results[which], apiKey)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    PlaybackErrorUi.show(activity, "Search failed (check internet)", "\u0907\u0902\u091F\u0930\u0928\u0947\u091F \u091A\u0947\u0915 \u0915\u0930\u0947\u0902")
                }
            }
        }
    }

    private fun downloadOpenSubtitleFile(activity: Activity, player: ExoPlayer?, item: OnlineSubItem, apiKey: String) {
        PlaybackErrorUi.show(activity, "Downloading subtitle...", "\u0938\u092C\u091F\u093E\u0907\u091F\u0932 \u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u0939\u094B \u0930\u0939\u093E \u0939\u0948...", 0xFF38BDF8.toInt(), 0xFFFACC15.toInt())
        netExec.execute {
            try {
                val conn = (URL("https://api.opensubtitles.com/api/v1/download").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Api-Key", apiKey)
                    setRequestProperty("User-Agent", "LovePlayer v1.0")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                }
                val payload = JSONObject().put("file_id", item.fileId).toString()
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                conn.disconnect()
                if (code !in 200..299) {
                    mainHandler.post {
                        PlaybackErrorUi.show(activity, "Download limit or API error ($code)", "\u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u092B\u0947\u0932 ($code)")
                    }
                    return@execute
                }
                val json = JSONObject(body)
                if (json.has("remaining")) {
                    prefs(activity).edit().putInt(KEY_OS_REMAINING, json.optInt("remaining", 0)).apply()
                }
                val link = json.optString("link", "")
                if (link.isBlank()) {
                    mainHandler.post { PlaybackErrorUi.show(activity, "No download link returned", "\u0932\u093F\u0902\u0915 \u0928\u0939\u0940\u0902 \u092E\u093F\u0932\u093E") }
                    return@execute
                }
                val dlConn = (URL(link).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 25000
                    instanceFollowRedirects = true
                }
                val bytes = dlConn.inputStream.use { it.readBytes() }
                dlConn.disconnect()
                val (subName, subText) = extractTextFromBytes(item.title, bytes)
                val cues = parseSubtitles(subText)
                mainHandler.post {
                    if (cues.isEmpty()) {
                        PlaybackErrorUi.show(activity, "Downloaded file could not be parsed", "\u092B\u093C\u093E\u0907\u0932 \u092A\u0922\u093C\u0940 \u0928\u0939\u0940\u0902 \u091C\u093E \u0938\u0915\u0940")
                    } else {
                        activateExternal(activity, player, subName, cues)
                    }
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    PlaybackErrorUi.show(activity, "Subtitle download failed", "\u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u092B\u0947\u0932 \u0939\u0941\u0906")
                }
            }
        }
    }

    // ================= AI CAPTION TRANSLATE DIALOG =================
    private fun openTranslateDialog(activity: Activity) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1524"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#FFD54F"))
            }
        }

        card.addView(TextView(activity).apply {
            text = "AI Subtitle Translation"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD54F"))
        })
        card.addView(TextView(activity).apply {
            text = "1. Bilingual / Translated subtitles for imported & embedded tracks\n2. Offline ML Kit (fast, zero-garbage) with automatic online fallback"
            textSize = 12.2f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, dp(10))
        })

        val packRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#132638"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
        }
        val packStatusTv = TextView(activity).apply {
            text = if (OfflineSubtitleTranslator.hindiPackReady)
                "Offline Hindi Pack: Ready ✓ (Instant Offline)"
            else
                "Offline Hindi Pack (~30 MB): Tap to download"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (OfflineSubtitleTranslator.hindiPackReady) "#00E676" else "#38BDF8"))
        }
        val packActionTv = TextView(activity).apply {
            text = if (OfflineSubtitleTranslator.hindiPackReady) "Delete" else "Download"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0B1220"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (OfflineSubtitleTranslator.hindiPackReady) "#F87171" else "#38BDF8"))
                cornerRadius = dp(10).toFloat()
            }
        }
        packRow.addView(packStatusTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        packRow.addView(packActionTv)
        card.addView(packRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        fun syncPackUi(ready: Boolean) {
            packStatusTv.text = if (ready) "Offline Hindi Pack: Ready ✓ (Instant Offline)"
            else "Offline Hindi Pack (~30 MB): Tap to download"
            packStatusTv.setTextColor(Color.parseColor(if (ready) "#00E676" else "#38BDF8"))
            packActionTv.text = if (ready) "Delete" else "Download"
            packActionTv.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (ready) "#F87171" else "#38BDF8"))
                cornerRadius = dp(10).toFloat()
            }
        }
        OfflineSubtitleTranslator.refreshPackState { ready -> mainHandler.post { syncPackUi(ready) } }
        packRow.setOnClickListener {
            if (OfflineSubtitleTranslator.downloading) return@setOnClickListener
            if (OfflineSubtitleTranslator.hindiPackReady) {
                OfflineSubtitleTranslator.deleteHindiPack { ok ->
                    mainHandler.post {
                        syncPackUi(false)
                        if (ok) PlaybackErrorUi.show(activity, "Offline pack deleted", "ऑफलाइन पैक हट गया", 0xFF38BDF8.toInt(), 0xFFFACC15.toInt())
                    }
                }
            } else {
                packStatusTv.text = "Downloading Offline Hindi Pack..."
                packActionTv.text = "..."
                OfflineSubtitleTranslator.downloadHindiPack { ok, msg ->
                    mainHandler.post {
                        syncPackUi(ok)
                        translationCache.clear()
                        PlaybackErrorUi.show(
                            activity,
                            if (ok) "Offline Hindi Pack Ready ✓" else "Download failed: $msg",
                            if (ok) "ऑफलाइन हिंदी ट्रांसलेशन चालू" else "इंटरनेट चेक करें",
                            if (ok) 0xFF22C55E.toInt() else 0xFFEF4444.toInt(),
                            0xFFFACC15.toInt()
                        )
                    }
                }
            }
        }

        var dlg: AlertDialog? = null
        for (m in TranslateMode.values()) {
            val active = (m == translateMode)
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(11), dp(13), dp(11))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (active) "#1F332B" else "#161E31"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor(if (active) "#00E676" else "#26314A"))
                }
                setOnClickListener {
                    translateMode = m
                    dlg?.dismiss()
                    if (sourceMode == SourceMode.EXTERNAL) {
                        mainHandler.removeCallbacks(externalTick)
                        mainHandler.post(externalTick)
                    }
                    PlaybackErrorUi.show(
                        activity,
                        "AI Translate: ${m.label}",
                        "\u091F\u094D\u0930\u093E\u0902\u0938\u0932\u0947\u0936\u0928: ${m.label}",
                        0xFF22C55E.toInt(),
                        0xFFFACC15.toInt()
                    )
                }
            }
            row.addView(TextView(activity).apply {
                text = m.label
                textSize = 14.2f
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(Color.parseColor(if (active) "#00E676" else "#F1F5F9"))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (active) {
                row.addView(TextView(activity).apply {
                    text = "\u2713"
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#00E676"))
                })
            }
            card.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) })
        }

        val dialog = AlertDialog.Builder(activity).setView(card).create()
        dlg = dialog
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((activity.resources.displayMetrics.widthPixels * 0.90f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    // ================= LIVE AI CAPTION (BLUETOOTH COMPATIBLE - GROQ WHISPER) =================
    private fun openLiveAiDialog(activity: Activity, player: ExoPlayer?) {
        val sp = prefs(activity)
        val savedKey = sp.getString(KEY_GROQ_API, "")?.trim() ?: ""
        val offlineReady = OfflineWhisperEngine.isModelReady(activity)
        val engineTag = if (savedKey.isNotEmpty()) "Groq Cloud" else if (offlineReady) "Offline AI" else "Offline AI - 75MB"
        val items = arrayOf(
            "Live AI: Hindi ($engineTag)" + (if (sourceMode == SourceMode.LIVE_AI && liveAiLang == LiveAiLang.HINDI) "  \u2713" else ""),
            "Live AI: English ($engineTag)" + (if (sourceMode == SourceMode.LIVE_AI && liveAiLang == LiveAiLang.ENGLISH) "  \u2713" else ""),
            "Live AI: Auto \u2192 English Translate" + (if (sourceMode == SourceMode.LIVE_AI && liveAiLang == LiveAiLang.AUTO_TO_EN) "  \u2713" else ""),
            if (offlineReady) "Delete Offline AI Model (75 MB)" else "Download Free Offline AI Model (~75 MB)",
            if (savedKey.isNotEmpty()) "Update / Clear Groq API Key (Saved \u2713)" else "Optional: Set Groq Cloud API Key"
        )
        AlertDialog.Builder(activity)
            .setTitle("Live AI Caption (Offline + Bluetooth OK)")
            .setItems(items) { _, which ->
                when (which) {
                    0, 1, 2 -> {
                        val target = when (which) {
                            0 -> LiveAiLang.HINDI
                            1 -> LiveAiLang.ENGLISH
                            else -> LiveAiLang.AUTO_TO_EN
                        }
                        if (player == null) return@setItems
                        val keyNow = prefs(activity).getString(KEY_GROQ_API, "")?.trim() ?: ""
                        if (keyNow.isNotEmpty()) {
                            startLiveAi(activity, player, target, keyNow)
                        } else if (OfflineWhisperEngine.isModelReady(activity)) {
                            startLiveAi(activity, player, target, "")
                        } else {
                            OfflineWhisperEngine.downloadWithDialog(activity) {
                                startLiveAi(activity, player, target, "")
                            }
                        }
                    }
                    3 -> {
                        if (offlineReady) {
                            OfflineWhisperEngine.deleteModel(activity)
                            PlaybackErrorUi.show(activity, "Offline AI Model Deleted", "ऑफलाइन AI मॉडल हटा दिया गया", 0xFFF59E0B.toInt(), 0xFFFACC15.toInt())
                        } else {
                            OfflineWhisperEngine.downloadWithDialog(activity) { }
                        }
                    }
                    4 -> promptApiKeyDialog(
                        activity,
                        "Optional: Groq Cloud API Key",
                        "Leave empty to use 100% Free Offline AI. Paste a Groq key only if you want cloud transcription.",
                        KEY_GROQ_API
                    ) { }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptApiKeyDialog(
        activity: Activity,
        title: String,
        message: String,
        prefKey: String,
        onSaved: (String) -> Unit
    ) {
        val sp = prefs(activity)
        val et = EditText(activity).apply {
            setText(sp.getString(prefKey, "") ?: "")
            hint = "Paste API Key here"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(40, 28, 40, 24)
        }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setView(et)
            .setPositiveButton("Save") { _, _ ->
                val v = et.text?.toString()?.trim() ?: ""
                sp.edit().putString(prefKey, v).apply()
                PlaybackErrorUi.show(
                    activity,
                    if (v.isNotEmpty()) "API Key saved" else "API Key cleared",
                    if (v.isNotEmpty()) "API Key \u0938\u0947\u0935 \u0939\u094B \u0917\u0908" else "API Key \u0939\u091F\u093E \u0926\u0940 \u0917\u0908",
                    0xFF22C55E.toInt(),
                    0xFFFACC15.toInt()
                )
                onSaved(v)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startLiveAi(activity: Activity, player: ExoPlayer, target: LiveAiLang, apiKey: String) {
        stopLiveAi()
        mainHandler.removeCallbacks(externalTick)
        disableEmbeddedTextTrack(player)

        liveAiLang = target
        liveApiKeyCache = apiKey
        sourceMode = SourceMode.LIVE_AI
        lastCueText = if (target == LiveAiLang.HINDI) "\u0938\u0941\u0928 \u0930\u0939\u093E \u0939\u0948..." else "Listening..."
        lastChunkSentMs = SystemClock.elapsedRealtime()
        renderCurrentText()
        notifyActiveChanged()
        PlaybackErrorUi.show(
            activity,
            "Live AI Caption: ${target.label}",
            "\u0932\u093E\u0907\u0935 AI \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942 (Bluetooth OK)",
            0xFF22C55E.toInt(),
            0xFFFACC15.toInt()
        )

        // Internal ExoPlayer PCM tap: no mic needed -> works with Bluetooth earphones!
        BoostAudioProcessor.pcmTap = { data, len, sampleRate, channels, encoding ->
            if (sourceMode == SourceMode.LIVE_AI) {
                val pcm16k = downsampleTo16kMonoPcm16(data, len, sampleRate, channels, encoding)
                if (pcm16k.isNotEmpty()) {
                    val rms = computePcm16Rms(pcm16k)
                    val now = SystemClock.elapsedRealtime()
                    if (rms >= 240.0) lastVoiceMs = now
                    var toSend: ByteArray? = null
                    synchronized(pcmLock) {
                        if (pcmBuf.size() < 220000) {
                            pcmBuf.write(pcm16k)
                        }
                        val minBytes = 96000 // ~3.0 seconds of 16kHz 16-bit mono
                        if (!liveInFlight && pcmBuf.size() >= minBytes && (now - lastChunkSentMs) >= 2400L) {
                            val hadVoice = (now - lastVoiceMs) <= 3500L
                            val bytes = pcmBuf.toByteArray()
                            pcmBuf.reset()
                            lastChunkSentMs = now
                            if (hadVoice) {
                                liveInFlight = true
                                toSend = bytes
                            }
                        }
                    }
                    val chunk = toSend
                    if (chunk != null) {
                        val langSnap = liveAiLang
                        val keySnap = liveApiKeyCache
                        liveExec.execute {
                            try {
                                val text = if (keySnap.isNotBlank()) {
                                    callGroqWhisper(chunk, langSnap, keySnap)
                                } else {
                                    OfflineWhisperEngine.transcribe(activity, chunk, langSnap.langCode, langSnap.toEnglish)
                                }
                                if (sourceMode == SourceMode.LIVE_AI && !text.isNullOrBlank()) {
                                    val clean = text.trim()
                                    lastCueText = clean
                                    renderCurrentText()
                                    mainHandler.removeCallbacks(idleClearRun)
                                    mainHandler.postDelayed(idleClearRun, 5000L)
                                }
                            } catch (_: Throwable) {
                            } finally {
                                liveInFlight = false
                            }
                        }
                    }
                }
            }
        }
    }

    private fun callGroqWhisper(pcm16k: ByteArray, lang: LiveAiLang, apiKey: String): String? {
        val wav = wrapPcm16AsWav(pcm16k, 16000)
        val endpoint = if (lang.toEnglish) {
            "https://api.groq.com/openai/v1/audio/translations"
        } else {
            "https://api.groq.com/openai/v1/audio/transcriptions"
        }
        val modelName = if (lang.toEnglish) "whisper-large-v3" else "whisper-large-v3-turbo"
        val boundary = "----LovePlayerBoundary${System.currentTimeMillis()}"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        return try {
            DataOutputStream(conn.outputStream).use { dos ->
                fun writeField(name: String, value: String) {
                    dos.writeBytes("--$boundary\r\n")
                    dos.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    dos.write(value.toByteArray(Charsets.UTF_8))
                    dos.writeBytes("\r\n")
                }
                writeField("model", modelName)
                writeField("response_format", "json")
                if (!lang.toEnglish && lang.langCode.isNotEmpty()) {
                    writeField("language", lang.langCode)
                }
                dos.writeBytes("--$boundary\r\n")
                dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n")
                dos.writeBytes("Content-Type: audio/wav\r\n\r\n")
                dos.write(wav)
                dos.writeBytes("\r\n--$boundary--\r\n")
                dos.flush()
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JSONObject(body).optString("text", "").trim().takeIf { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }

    private fun wrapPcm16AsWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val totalDataLen = pcm.size + 36
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcm.size)
        val out = ByteArray(44 + pcm.size)
        System.arraycopy(header.array(), 0, out, 0, 44)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }

    private fun computePcm16Rms(pcm: ByteArray): Double {
        val samples = pcm.size / 2
        if (samples <= 0) return 0.0
        var sumSq = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toDouble()
            sumSq += s * s
            i += 2
        }
        return kotlin.math.sqrt(sumSq / samples.toDouble())
    }

    private fun downsampleTo16kMonoPcm16(
        data: ByteArray,
        len: Int,
        sampleRate: Int,
        channels: Int,
        encoding: Int
    ): ByteArray {
        val ch = channels.coerceAtLeast(1)
        val sr = sampleRate.coerceAtLeast(8000)
        val step = (sr.toDouble() / 16000.0).coerceAtLeast(1.0)
        val bb = ByteBuffer.wrap(data, 0, len).order(ByteOrder.LITTLE_ENDIAN)

        if (encoding == C.ENCODING_PCM_16BIT) {
            val totalFrames = len / (ch * 2)
            if (totalFrames <= 0) return ByteArray(0)
            val outFrames = (totalFrames / step).toInt().coerceAtLeast(1)
            val out = ByteArray(outFrames * 2)
            val ob = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < outFrames) {
                val fStart = (i * step).toInt().coerceIn(0, totalFrames - 1)
                val fEnd = ((i + 1) * step).toInt().coerceIn(fStart + 1, totalFrames)
                var sum = 0L
                var count = 0
                var f = fStart
                while (f < fEnd) {
                    val baseOff = f * ch * 2
                    var c = 0
                    while (c < ch) {
                        sum += bb.getShort(baseOff + c * 2).toInt()
                        count++
                        c++
                    }
                    f++
                }
                val avg = if (count > 0) (sum / count).toInt().coerceIn(-32768, 32767) else 0
                ob.putShort(avg.toShort())
                i++
            }
            return out
        } else if (encoding == C.ENCODING_PCM_FLOAT) {
            val totalFrames = len / (ch * 4)
            if (totalFrames <= 0) return ByteArray(0)
            val outFrames = (totalFrames / step).toInt().coerceAtLeast(1)
            val out = ByteArray(outFrames * 2)
            val ob = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < outFrames) {
                val fStart = (i * step).toInt().coerceIn(0, totalFrames - 1)
                val fEnd = ((i + 1) * step).toInt().coerceIn(fStart + 1, totalFrames)
                var sum = 0.0
                var count = 0
                var f = fStart
                while (f < fEnd) {
                    val baseOff = f * ch * 4
                    var c = 0
                    while (c < ch) {
                        sum += bb.getFloat(baseOff + c * 4).toDouble()
                        count++
                        c++
                    }
                    f++
                }
                val avg = if (count > 0) ((sum / count) * 32767.0).toInt().coerceIn(-32768, 32767) else 0
                ob.putShort(avg.toShort())
                i++
            }
            return out
        }
        return ByteArray(0)
    }
}
