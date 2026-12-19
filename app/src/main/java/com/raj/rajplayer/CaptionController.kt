package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream

@OptIn(UnstableApi::class)
object CaptionController {

    enum class Mode { NONE, ENGLISH, HINDI, HINGLISH }

    private const val MODEL_URL_EN = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
    private const val MODEL_URL_HI = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip"

    @Volatile
    var mode: Mode = Mode.NONE
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sttExecutor = Executors.newSingleThreadExecutor()
    private val dlExecutor = Executors.newSingleThreadExecutor()
    private val pendingChunks = AtomicInteger(0)

    @Volatile
    private var overlayRef: WeakReference<TextView>? = null
    @Volatile
    private var lastCueText: String = ""
    @Volatile
    private var liveAutoActive = false

    private var voskModel: Model? = null
    private var voskRecognizer: Recognizer? = null
    private var loadedModelLang: Mode = Mode.NONE
    private val downloading = AtomicBoolean(false)

    private val idleClearRun = Runnable {
        if (liveAutoActive) {
            lastCueText = ""
            renderCurrentText()
        }
    }

    fun bindView(tv: TextView) {
        overlayRef = WeakReference(tv)
        renderCurrentText()
    }

    fun unbindView(tv: TextView?) {
        if (tv == null || overlayRef?.get() === tv) {
            overlayRef = null
        }
    }

    fun onSeek() {
        if (!liveAutoActive) return
        lastCueText = ""
        mainHandler.removeCallbacks(idleClearRun)
        renderCurrentText()
        sttExecutor.execute {
            try { voskRecognizer?.reset() } catch (_: Throwable) { }
        }
    }

    fun resetToDefaultOff(player: ExoPlayer?) {
        mode = Mode.NONE
        stopLiveAuto()
        lastCueText = ""
        mainHandler.removeCallbacks(idleClearRun)
        try {
            player?.let { p ->
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
        } catch (_: Throwable) { }
        renderCurrentText()
    }

    private fun stopLiveAuto() {
        liveAutoActive = false
        BoostAudioProcessor.pcmTap = null
        mainHandler.removeCallbacks(idleClearRun)
        sttExecutor.execute {
            try { voskRecognizer?.close() } catch (_: Throwable) { }
            voskRecognizer = null
        }
    }

    fun onCues(cueGroup: CueGroup) {
        if (liveAutoActive) return
        val text = try {
            cueGroup.cues
                .mapNotNull { it.text?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .joinToString("\n")
        } catch (_: Throwable) {
            ""
        }
        lastCueText = text
        renderCurrentText()
    }

    private fun renderCurrentText() {
        mainHandler.post {
            val tv = overlayRef?.get() ?: return@post
            if (mode == Mode.NONE || lastCueText.isEmpty()) {
                tv.text = ""
                tv.visibility = View.GONE
            } else {
                tv.text = lastCueText
                tv.visibility = View.VISIBLE
            }
        }
    }

    fun openDialog(activity: Activity, player: ExoPlayer?) {
        val enReady = findModelDir(activity, Mode.ENGLISH) != null
        val hiReady = findModelDir(activity, Mode.HINDI) != null
        val items = arrayOf(
            if (mode == Mode.NONE) "None (Off)  \u2713" else "None (Off)",
            (if (enReady) "English (Offline Ready)" else "English (Auto Caption)") + (if (mode == Mode.ENGLISH) "  \u2713" else ""),
            (if (hiReady) "\u0939\u093F\u0902\u0926\u0940 / Hindi (Offline Ready)" else "\u0939\u093F\u0902\u0926\u0940 / Hindi (Auto Caption)") + (if (mode == Mode.HINDI) "  \u2713" else ""),
            (if (hiReady) "Hinglish (Hindi \u2192 English letters)" else "Hinglish (Auto Caption)") + (if (mode == Mode.HINGLISH) "  \u2713" else "")
        )
        AlertDialog.Builder(activity)
            .setTitle("Auto Captions / \u0915\u0948\u092A\u094D\u0936\u0928")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        resetToDefaultOff(player)
                        PlaybackErrorUi.show(
                            activity,
                            "Captions: None (Off)",
                            "\u0915\u0948\u092A\u094D\u0936\u0928 \u092C\u0902\u0926 \u0939\u0948",
                            0xFF38BDF8.toInt(),
                            0xFFFACC15.toInt()
                        )
                    }
                    1 -> selectLanguage(activity, player, Mode.ENGLISH)
                    2 -> selectLanguage(activity, player, Mode.HINDI)
                    3 -> selectLanguage(activity, player, Mode.HINGLISH)
                }
            }
            .show()
    }

    private fun selectLanguage(activity: Activity, player: ExoPlayer?, target: Mode) {
        if (player == null) {
            PlaybackErrorUi.show(activity, "No active video", "\u0915\u094B\u0908 \u0935\u0940\u0921\u093F\u092F\u094B \u092A\u094D\u0932\u0947 \u0928\u0939\u0940\u0902 \u0939\u0948")
            return
        }

        if (target == Mode.ENGLISH || target == Mode.HINDI) {
            val groups = player.currentTracks.groups
            var matchedGroupIdx = -1
            var matchedTrackIdx = -1
            for (gi in groups.indices) {
                val g = groups[gi]
                if (g.type != C.TRACK_TYPE_TEXT) continue
                for (ti in 0 until g.length) {
                    val fmt = g.getTrackFormat(ti)
                    val lang = (fmt.language ?: "").lowercase(Locale.US)
                    val label = (fmt.label ?: "").lowercase(Locale.US)
                    val hit = when (target) {
                        Mode.ENGLISH -> lang == "en" || lang.startsWith("en-") || lang.startsWith("en_") ||
                            lang == "eng" || label.contains("english") || label.contains("eng")
                        Mode.HINDI -> lang == "hi" || lang.startsWith("hi-") || lang.startsWith("hi_") ||
                            lang == "hin" || label.contains("hindi") || label.contains("hin") ||
                            label.contains("\u0939\u093F\u0902\u0926") || label.contains("\u0939\u093F\u0928\u094D\u0926")
                        else -> false
                    }
                    if (hit) {
                        matchedGroupIdx = gi
                        matchedTrackIdx = ti
                        break
                    }
                }
                if (matchedGroupIdx >= 0) break
            }

            if (matchedGroupIdx >= 0) {
                stopLiveAuto()
                val group = groups[matchedGroupIdx]
                val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(matchedTrackIdx))
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .addOverride(override)
                    .build()
                mode = target
                renderCurrentText()
                showEnabledPill(activity, target, false)
                return
            }
        }

        val modelLang = if (target == Mode.HINGLISH) Mode.HINDI else target
        val modelDir = findModelDir(activity, modelLang)
        if (modelDir != null) {
            startLiveAuto(activity, player, target, modelLang, modelDir)
        } else {
            promptDownloadModel(activity, player, target, modelLang)
        }
    }

    private fun showEnabledPill(activity: Activity, target: Mode, isAuto: Boolean) {
        when (target) {
            Mode.ENGLISH -> PlaybackErrorUi.show(
                activity,
                if (isAuto) "Live Auto Caption: English" else "Captions: English",
                if (isAuto) "\u0932\u093E\u0907\u0935 \u0907\u0902\u0917\u094D\u0932\u093F\u0936 \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942" else "\u0907\u0902\u0917\u094D\u0932\u093F\u0936 \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942",
                0xFF22C55E.toInt(),
                0xFFFACC15.toInt()
            )
            Mode.HINGLISH -> PlaybackErrorUi.show(
                activity,
                "Live Auto Caption: Hinglish",
                "\u0939\u093F\u0902\u0926\u0940 \u0906\u0935\u093E\u091C\u093C \u2192 English \u0932\u0947\u091F\u0930\u094D\u0938 \u091A\u093E\u0932\u0942",
                0xFF22C55E.toInt(),
                0xFFFACC15.toInt()
            )
            else -> PlaybackErrorUi.show(
                activity,
                if (isAuto) "Live Auto Caption: Hindi" else "Captions: Hindi",
                if (isAuto) "\u0932\u093E\u0907\u0935 \u0939\u093F\u0902\u0926\u0940 \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942" else "\u0939\u093F\u0902\u0926\u0940 \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942",
                0xFF22C55E.toInt(),
                0xFFFACC15.toInt()
            )
        }
    }

    private fun modelRoot(ctx: Context, modelLang: Mode): File {
        val code = if (modelLang == Mode.ENGLISH) "en" else "hi"
        return File(ctx.filesDir, "vosk_models/$code")
    }

    private fun findModelDir(ctx: Context, modelLang: Mode): File? {
        val root = modelRoot(ctx, modelLang)
        if (!root.exists()) return null
        if (File(root, "am").exists() && File(root, "conf").exists()) return root
        return root.listFiles()?.firstOrNull { it.isDirectory && File(it, "am").exists() }
    }

    private fun promptDownloadModel(activity: Activity, player: ExoPlayer, target: Mode, modelLang: Mode) {
        if (downloading.get()) {
            PlaybackErrorUi.show(activity, "Download in progress...", "\u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u091A\u0932 \u0930\u0939\u093E \u0939\u0948...")
            return
        }
        val langName = if (modelLang == Mode.ENGLISH) "English (~36 MB)" else "\u0939\u093F\u0902\u0926\u0940 / Hindi (~42 MB)"
        AlertDialog.Builder(activity)
            .setTitle("Download Offline Caption Pack")
            .setMessage(
                "One-time download for $langName.\n" +
                "After download, Live Auto Captions work 100% offline on Android 9\u201316 without mic.\n\n" +
                "\u090F\u0915 \u092C\u093E\u0930 \u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u0915\u0947 \u092C\u093E\u0926 \u0932\u093E\u0907\u0935 \u0915\u0948\u092A\u094D\u0936\u0928 100% \u0911\u092B\u093C\u0932\u093E\u0907\u0928 \u091A\u0932\u0947\u0917\u093E\u0964"
            )
            .setPositiveButton("Download") { _, _ ->
                downloadAndStart(activity, player, target, modelLang)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun downloadAndStart(activity: Activity, player: ExoPlayer, target: Mode, modelLang: Mode) {
        if (!downloading.compareAndSet(false, true)) return
        val urlStr = if (modelLang == Mode.ENGLISH) MODEL_URL_EN else MODEL_URL_HI
        val destDir = modelRoot(activity, modelLang)

        val statusTv = TextView(activity).apply {
            text = "Downloading offline model... 0%"
            setPadding(48, 28, 48, 12)
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            setPadding(48, 8, 48, 24)
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(statusTv)
            addView(bar)
        }
        val dlg = AlertDialog.Builder(activity)
            .setTitle("Auto Caption Setup")
            .setView(box)
            .setCancelable(false)
            .create()
        dlg.show()

        dlExecutor.execute {
            val tmpZip = File(activity.cacheDir, "vosk_${modelLang.name.lowercase(Locale.US)}.zip")
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                var readTotal = 0L
                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(tmpZip).use { output ->
                        val buf = ByteArray(16384)
                        var n: Int
                        while (input.read(buf).also { n = it } != -1) {
                            output.write(buf, 0, n)
                            readTotal += n
                            val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                            mainHandler.post {
                                bar.progress = pct
                                statusTv.text = "Downloading offline model... $pct%"
                            }
                        }
                    }
                }
                mainHandler.post {
                    bar.isIndeterminate = true
                    statusTv.text = "Extracting offline model..."
                }
                if (destDir.exists()) destDir.deleteRecursively()
                destDir.mkdirs()
                ZipInputStream(BufferedInputStream(tmpZip.inputStream())).use { zis ->
                    val buf = ByteArray(16384)
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(destDir, entry.name)
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                var n: Int
                                while (zis.read(buf).also { n = it } != -1) {
                                    fos.write(buf, 0, n)
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                tmpZip.delete()
                val readyDir = findModelDir(activity, modelLang)
                mainHandler.post {
                    try { dlg.dismiss() } catch (_: Throwable) { }
                    downloading.set(false)
                    if (readyDir != null) {
                        startLiveAuto(activity, player, target, modelLang, readyDir)
                    } else {
                        PlaybackErrorUi.show(activity, "Model extract failed", "\u092E\u0949\u0921\u0932 \u0938\u0947\u091F\u0905\u092A \u092B\u0947\u0932 \u0939\u0941\u0906")
                    }
                }
            } catch (_: Throwable) {
                tmpZip.delete()
                mainHandler.post {
                    try { dlg.dismiss() } catch (_: Throwable) { }
                    downloading.set(false)
                    PlaybackErrorUi.show(activity, "Download failed (check internet)", "\u0921\u093E\u0909\u0928\u0932\u094B\u0921 \u092B\u0947\u0932 \u0939\u0941\u0906 (\u0907\u0902\u091F\u0930\u0928\u0947\u091F \u091A\u0947\u0915 \u0915\u0930\u0947\u0902)")
                }
            }
        }
    }

    private fun startLiveAuto(
        activity: Activity,
        player: ExoPlayer,
        target: Mode,
        modelLang: Mode,
        modelDir: File
    ) {
        try {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        } catch (_: Throwable) { }

        mode = target
        liveAutoActive = true
        lastCueText = if (target == Mode.HINDI) "\u0938\u0941\u0928 \u0930\u0939\u093E \u0939\u0948..." else "Listening..."
        renderCurrentText()
        showEnabledPill(activity, target, true)

        sttExecutor.execute {
            try {
                if (loadedModelLang != modelLang || voskModel == null) {
                    try { voskRecognizer?.close() } catch (_: Throwable) { }
                    voskRecognizer = null
                    try { voskModel?.close() } catch (_: Throwable) { }
                    voskModel = Model(modelDir.absolutePath)
                    loadedModelLang = modelLang
                } else {
                    try { voskRecognizer?.close() } catch (_: Throwable) { }
                }
                voskRecognizer = Recognizer(voskModel, 16000.0f)
                pendingChunks.set(0)

                BoostAudioProcessor.pcmTap = { data, len, sampleRate, channels, encoding ->
                    if (liveAutoActive && Engine.isPlaying() && pendingChunks.get() < 10) {
                        val pcm16k = downsampleTo16kMonoPcm16(data, len, sampleRate, channels, encoding)
                        if (pcm16k.isNotEmpty()) {
                            pendingChunks.incrementAndGet()
                            sttExecutor.execute {
                                try {
                                    if (!liveAutoActive) return@execute
                                    val rec = voskRecognizer ?: return@execute
                                    val isFinal = rec.acceptWaveForm(pcm16k, pcm16k.size)
                                    val json = if (isFinal) rec.result else rec.partialResult
                                    val key = if (isFinal) "text" else "partial"
                                    val raw = JSONObject(json).optString(key, "").trim()
                                    if (raw.isNotEmpty()) {
                                        val clean = formatWordSafe(raw, 78)
                                        val display = if (mode == Mode.HINGLISH) devaToHinglish(clean) else clean
                                        if (display.isNotEmpty()) {
                                            lastCueText = display
                                            renderCurrentText()
                                            mainHandler.removeCallbacks(idleClearRun)
                                            mainHandler.postDelayed(idleClearRun, 4000L)
                                        }
                                    }
                                } catch (_: Throwable) {
                                } finally {
                                    pendingChunks.decrementAndGet()
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                liveAutoActive = false
                BoostAudioProcessor.pcmTap = null
                mainHandler.post {
                    PlaybackErrorUi.show(activity, "Auto caption init failed", "\u0911\u091F\u094B \u0915\u0948\u092A\u094D\u0936\u0928 \u0936\u0941\u0930\u0942 \u0928\u0939\u0940\u0902 \u0939\u0941\u0906")
                }
            }
        }
    }

    private fun formatWordSafe(text: String, maxChars: Int): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return ""
        val kept = ArrayList<String>()
        var total = 0
        for (i in words.lastIndex downTo 0) {
            val w = words[i]
            val addLen = if (kept.isEmpty()) w.length else w.length + 1
            if (kept.isNotEmpty() && total + addLen > maxChars) break
            kept.add(w)
            total += addLen
        }
        kept.reverse()
        return kept.joinToString(" ")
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

    private val devaVowels = mapOf(
        '\u0905' to "a", '\u0906' to "aa", '\u0907' to "i", '\u0908' to "ee",
        '\u0909' to "u", '\u090A' to "oo", '\u090B' to "ri", '\u090F' to "e",
        '\u0910' to "ai", '\u0913' to "o", '\u0914' to "au", '\u090D' to "e", '\u0911' to "o"
    )
    private val devaMatras = mapOf(
        '\u093E' to "a", '\u093F' to "i", '\u0940' to "ee", '\u0941' to "u",
        '\u0942' to "oo", '\u0943' to "ri", '\u0947' to "e", '\u0948' to "ai",
        '\u094B' to "o", '\u094C' to "au", '\u0945' to "e", '\u0949' to "o"
    )
    private val devaCons = mapOf(
        '\u0915' to "k", '\u0916' to "kh", '\u0917' to "g", '\u0918' to "gh", '\u0919' to "ng",
        '\u091A' to "ch", '\u091B' to "chh", '\u091C' to "j", '\u091D' to "jh", '\u091E' to "ny",
        '\u091F' to "t", '\u0920' to "th", '\u0921' to "d", '\u0922' to "dh", '\u0923' to "n",
        '\u0924' to "t", '\u0925' to "th", '\u0926' to "d", '\u0927' to "dh", '\u0928' to "n",
        '\u092A' to "p", '\u092B' to "ph", '\u092C' to "b", '\u092D' to "bh", '\u092E' to "m",
        '\u092F' to "y", '\u0930' to "r", '\u0932' to "l", '\u0933' to "l", '\u0935' to "v",
        '\u0936' to "sh", '\u0937' to "sh", '\u0938' to "s", '\u0939' to "h",
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh", '\u095B' to "z",
        '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f", '\u095F' to "y"
    )
    private val nuktaCons = mapOf(
        '\u0915' to "q", '\u0916' to "kh", '\u0917' to "gh", '\u091C' to "z",
        '\u0921' to "r", '\u0922' to "rh", '\u092B' to "f"
    )
    private val labialCons = setOf('\u092A', '\u092B', '\u092C', '\u092D', '\u092E')

    private fun devaToHinglish(input: String): String {
        val words = input.split(Regex("\\s+"))
        val out = StringBuilder(input.length + 16)
        for (wi in words.indices) {
            if (wi > 0) out.append(' ')
            val w = words[wi]
            var i = 0
            while (i < w.length) {
                val ch = w[i]
                val consBase = devaCons[ch]
                if (consBase != null) {
                    var base = consBase
                    if (i + 1 < w.length && w[i + 1] == '\u093C') {
                        base = nuktaCons[ch] ?: base
                        i++
                    }
                    val next = if (i + 1 < w.length) w[i + 1] else '\u0000'
                    val matra = devaMatras[next]
                    when {
                        next == '\u094D' -> {
                            out.append(base)
                            i++
                        }
                        matra != null -> {
                            out.append(base).append(matra)
                            i++
                        }
                        else -> {
                            out.append(base)
                            if (i < w.length - 1) out.append('a')
                        }
                    }
                } else {
                    val vowel = devaVowels[ch]
                    when {
                        vowel != null -> out.append(vowel)
                        ch == '\u0902' || ch == '\u0901' -> {
                            val next = if (i + 1 < w.length) w[i + 1] else '\u0000'
                            out.append(if (next in labialCons) 'm' else 'n')
                        }
                        ch == '\u0903' -> out.append('h')
                        ch == '\u0964' -> out.append('.')
                        else -> out.append(ch)
                    }
                }
                i++
            }
        }
        return out.toString()
    }
}
