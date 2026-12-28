package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

object OfflineWhisperEngine {

    private const val BASE_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main/"
    private val MODEL_FILES = listOf(
        "tiny-encoder.int8.onnx",
        "tiny-decoder.int8.onnx",
        "tiny-tokens.txt"
    )

    private val engineLock = Any()
    private val dlExec = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var recognizer: OfflineRecognizer? = null
    private var loadedLang: String? = null
    private var loadedToEn: Boolean = false

    @Volatile
    private var cancelDownload = false

    private fun modelDir(ctx: Context): File =
        File(ctx.applicationContext.filesDir, "ai_whisper_tiny")

    fun isModelReady(ctx: Context): Boolean {
        val dir = modelDir(ctx)
        return MODEL_FILES.all { name ->
            val f = File(dir, name)
            f.exists() && f.length() > 1024L
        }
    }

    fun deleteModel(ctx: Context) {
        release()
        modelDir(ctx).deleteRecursively()
    }

    fun release() {
        synchronized(engineLock) {
            try { recognizer?.release() } catch (_: Throwable) {}
            recognizer = null
            loadedLang = null
        }
    }

    fun transcribe(
        ctx: Context,
        pcm16k: ByteArray,
        langCode: String,
        toEnglish: Boolean
    ): String? {
        if (!isModelReady(ctx) || pcm16k.size < 3200) return null
        val samples = pcm16ToFloat(pcm16k)
        synchronized(engineLock) {
            if (recognizer == null || loadedLang != langCode || loadedToEn != toEnglish) {
                try { recognizer?.release() } catch (_: Throwable) {}
                val dir = modelDir(ctx)
                val whisperCfg = OfflineWhisperModelConfig(
                    encoder = File(dir, "tiny-encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "tiny-decoder.int8.onnx").absolutePath,
                    language = langCode,
                    task = if (toEnglish) "translate" else "transcribe"
                )
                val modelCfg = OfflineModelConfig(
                    whisper = whisperCfg,
                    tokens = File(dir, "tiny-tokens.txt").absolutePath,
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    provider = "cpu"
                )
                recognizer = OfflineRecognizer(
                    assetManager = null,
                    config = OfflineRecognizerConfig(modelConfig = modelCfg)
                )
                loadedLang = langCode
                loadedToEn = toEnglish
            }
            val rec = recognizer ?: return null
            val stream = rec.createStream()
            return try {
                stream.acceptWaveform(samples, 16000)
                rec.decode(stream)
                val raw = rec.getResult(stream).text.trim()
                if (raw.isBlank() || (raw.startsWith("[") && raw.endsWith("]"))) null else raw
            } finally {
                try { stream.release() } catch (_: Throwable) {}
            }
        }
    }

    fun downloadWithDialog(activity: Activity, onReady: () -> Unit) {
        if (isModelReady(activity)) {
            onReady()
            return
        }
        val appCtx = activity.applicationContext
        val taskId = "ai_whisper_download"
        cancelDownload = false
        val doneRef = java.util.concurrent.atomic.AtomicBoolean(false)
        val hidden = java.util.concurrent.atomic.AtomicBoolean(false)
        val curStatus = java.util.concurrent.atomic.AtomicReference("Downloading Offline AI Model (~75 MB)...")
        val curOverall = java.util.concurrent.atomic.AtomicInteger(0)
        val activeDlg = java.util.concurrent.atomic.AtomicReference<AlertDialog?>(null)
        val activeStatusTv = java.util.concurrent.atomic.AtomicReference<TextView?>(null)
        val activeBar = java.util.concurrent.atomic.AtomicReference<ProgressBar?>(null)

        fun showDlDialog(hostAct: Activity) {
            if (doneRef.get() || hostAct.isFinishing || hostAct.isDestroyed) return
            mainHandler.post {
                if (doneRef.get() || hostAct.isFinishing || hostAct.isDestroyed) return@post
                try { activeDlg.get()?.let { if (it.isShowing) it.dismiss() } } catch (_: Throwable) {}
                hidden.set(false)
                val d = hostAct.resources.displayMetrics.density
                val pad = (20 * d).toInt()
                val box = LinearLayout(hostAct).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pad, pad / 2, pad, pad / 2)
                }
                val statusTv = TextView(hostAct).apply {
                    text = curStatus.get()
                    textSize = 14f
                }
                val bar = ProgressBar(hostAct, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = curOverall.get().coerceIn(0, 100)
                    isIndeterminate = false
                }
                box.addView(statusTv)
                box.addView(bar)

                val dlg = AlertDialog.Builder(hostAct)
                    .setTitle("Offline AI Captions (Hindi + English)")
                    .setView(box)
                    .setCancelable(true)
                    .setPositiveButton("Hide (Background)") { dialog, _ ->
                        hidden.set(true)
                        activeDlg.set(null)
                        activeStatusTv.set(null)
                        activeBar.set(null)
                        dialog.dismiss()
                        PlaybackErrorUi.show(
                            hostAct,
                            "Downloading AI model in background...",
                            "लॉन्ग-प्रेस Love Player से देखें",
                            0xFF38BDF8.toInt(),
                            0xFFFACC15.toInt()
                        )
                    }
                    .setNegativeButton("Cancel") { _, _ ->
                        cancelDownload = true
                        activeDlg.set(null)
                        activeStatusTv.set(null)
                        activeBar.set(null)
                    }
                    .create()
                dlg.setOnCancelListener {
                    hidden.set(true)
                    activeDlg.set(null)
                    activeStatusTv.set(null)
                    activeBar.set(null)
                }
                activeStatusTv.set(statusTv)
                activeBar.set(bar)
                activeDlg.set(dlg)
                dlg.show()
            }
        }

        BgTaskHub.startOrUpdate(
            taskId,
            "AI Caption Model",
            "Downloading ~75 MB",
            0
        ) { host -> showDlDialog(host) }
        showDlDialog(activity)

        dlExec.execute {
            val dir = modelDir(appCtx)
            dir.mkdirs()
            var ok = true
            var errMsg = ""
            try {
                MODEL_FILES.forEachIndexed { idx, name ->
                    if (cancelDownload) throw InterruptedException("Cancelled")
                    val target = File(dir, name)
                    if (target.exists() && target.length() > 1024L) return@forEachIndexed
                    val tmp = File(dir, "$name.tmp")
                    downloadFile(BASE_URL + name, tmp) { pct ->
                        val overall = ((idx * 100) + pct) / MODEL_FILES.size
                        val msg = "Downloading (${idx + 1}/${MODEL_FILES.size}): $name ($pct%)"
                        curStatus.set(msg)
                        curOverall.set(overall)
                        BgTaskHub.startOrUpdate(taskId, "AI Caption Model", "${idx + 1}/${MODEL_FILES.size} \u2022 $name", overall)
                        mainHandler.post {
                            if (!hidden.get() && activeDlg.get()?.isShowing == true) {
                                activeStatusTv.get()?.text = msg
                                activeBar.get()?.progress = overall
                            }
                        }
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
            } catch (t: Throwable) {
                ok = false
                errMsg = t.message ?: "Download failed"
            } finally {
                doneRef.set(true)
                BgTaskHub.finish(taskId)
            }
            mainHandler.post {
                try { activeDlg.get()?.let { if (it.isShowing) it.dismiss() } } catch (_: Throwable) {}
                activeDlg.set(null)
                activeStatusTv.set(null)
                activeBar.set(null)
                if (ok && isModelReady(appCtx)) {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        PlaybackErrorUi.show(
                            activity,
                            "Offline AI Ready",
                            "ऑफलाइन AI मॉडल डाउनलोड हो गया",
                            0xFF22C55E.toInt(),
                            0xFFFACC15.toInt()
                        )
                    }
                    onReady()
                } else if (!cancelDownload && !activity.isFinishing && !activity.isDestroyed) {
                    PlaybackErrorUi.show(
                        activity,
                        "AI Model Download Failed",
                        errMsg,
                        0xFFEF4444.toInt(),
                        0xFFFACC15.toInt()
                    )
                }
            }
        }
    }

    private fun downloadFile(urlStr: String, outFile: File, onPct: (Int) -> Unit) {
        var currentUrl = urlStr
        var conn: HttpURLConnection? = null
        try {
            var hops = 0
            while (hops < 6) {
                val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 30000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "LovePlayer-Android")
                }
                val code = c.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = c.getHeaderField("Location") ?: break
                    c.disconnect()
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    hops++
                    continue
                }
                conn = c
                break
            }
            val active = conn ?: throw RuntimeException("Connection error")
            if (active.responseCode !in 200..299) {
                throw RuntimeException("HTTP ${active.responseCode}")
            }
            val total = active.contentLengthLong
            var readTotal = 0L
            var lastPct = -1
            active.inputStream.use { inp ->
                FileOutputStream(outFile).use { out ->
                    val buf = ByteArray(16384)
                    while (true) {
                        if (cancelDownload) throw InterruptedException("Cancelled")
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        if (total > 0L) {
                            val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onPct(pct)
                            }
                        }
                    }
                }
            }
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun pcm16ToFloat(pcm: ByteArray): FloatArray {
        val count = pcm.size / 2
        val out = FloatArray(count)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            out[i] = bb.short / 32768.0f
        }
        return out
    }
}
