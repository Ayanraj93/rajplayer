package com.raj.rajplayer

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.*
import com.google.mlkit.nl.translate.*
import java.util.concurrent.TimeUnit

internal object OfflineSubtitleTranslator {

    @Volatile
    var hindiPackReady: Boolean = false
        private set

    @Volatile
    var downloading: Boolean = false
        private set

    @Volatile
    var downloadStartMs: Long = 0L
        private set

    private val downloadListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean, String) -> Unit>()

    private fun notifyDownloadDone(ok: Boolean, msg: String) {
        downloadStartMs = 0L
        val snapshot = downloadListeners.toList()
        downloadListeners.clear()
        for (cb in snapshot) {
            try { cb(ok, msg) } catch (_: Throwable) {}
        }
    }

    private val lock = Any()
    private var enToHi: Translator? = null
    private var hiToEn: Translator? = null

    private val htmlTagRx = Regex("<[^>]*>?")
    private val assTagRx = Regex("\\{[^}]*\\}?")
    private val zeroWidthRx = Regex("[\\u200B-\\u200F\\uFEFF\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]")
    private val repeatGarbageRx = Regex("(.)\\1{7,}")
    private val multiSpaceRx = Regex("[ \\t]{2,}")

    fun sanitizeSubtitle(raw: String): String {
        if (raw.isEmpty()) return ""
        val s = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\\N", "\n")
            .replace("\\n", "\n")
            .replace(htmlTagRx, "")
            .replace(assTagRx, "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(zeroWidthRx, "")
            .replace("\uFFFD", "")
        val lines = s.lines()
            .map { it.replace(multiSpaceRx, " ").trim() }
            .filter { it.isNotEmpty() && isValidDisplayLine(it) }
        return lines.joinToString("\n").trim()
    }

    private fun isValidDisplayLine(line: String): Boolean {
        if (line.isBlank()) return false
        if (line.contains('\uFFFD')) return false
        if (repeatGarbageRx.containsMatchIn(line)) return false
        var alnum = 0
        var total = 0
        for (ch in line) {
            if (!ch.isWhitespace()) {
                total++
                if (ch.isLetterOrDigit() || ch in '\u0900'..'\u097F') alnum++
            }
        }
        if (alnum == 0) return false
        if (total >= 6 && alnum * 100 / total < 25) return false
        return true
    }

    fun isValidTranslation(original: String, translated: String): Boolean {
        if (translated.isBlank()) return false
        if (translated.contains('\uFFFD') || translated.contains('<') || translated.contains('{')) return false
        if (repeatGarbageRx.containsMatchIn(translated)) return false
        if (translated.length > (original.length * 4 + 48)) return false
        return translated.lines().any { isValidDisplayLine(it) }
    }

    private fun hasDevanagari(text: String): Boolean {
        for (ch in text) {
            if (ch in '\u0900'..'\u097F') return true
        }
        return false
    }

    fun refreshPackState(onResult: ((Boolean) -> Unit)? = null) {
        try {
            val mgr = RemoteModelManager.getInstance()
            val hiModel = TranslateRemoteModel.Builder(TranslateLanguage.HINDI).build()
            val enModel = TranslateRemoteModel.Builder(TranslateLanguage.ENGLISH).build()
            mgr.isModelDownloaded(hiModel)
                .addOnSuccessListener { hiOk ->
                    if (!hiOk) {
                        hindiPackReady = false
                        onResult?.invoke(false)
                    } else {
                        mgr.isModelDownloaded(enModel)
                            .addOnSuccessListener { enOk ->
                                hindiPackReady = hiOk && enOk
                                onResult?.invoke(hindiPackReady)
                            }
                            .addOnFailureListener {
                                hindiPackReady = hiOk
                                onResult?.invoke(hiOk)
                            }
                    }
                }
                .addOnFailureListener {
                    onResult?.invoke(hindiPackReady)
                }
        } catch (_: Throwable) {
            onResult?.invoke(false)
        }
    }

    fun downloadHindiPack(onComplete: (Boolean, String) -> Unit) {
        downloadListeners.add(onComplete)
        if (downloading) return
        downloading = true
        downloadStartMs = android.os.SystemClock.elapsedRealtime()
        try {
            val cond = DownloadConditions.Builder().build()
            clientFor(TranslateLanguage.ENGLISH, TranslateLanguage.HINDI)
                .downloadModelIfNeeded(cond)
                .addOnSuccessListener {
                    downloading = false
                    hindiPackReady = true
                    notifyDownloadDone(true, "Offline Hindi pack ready")
                }
                .addOnFailureListener { e ->
                    downloading = false
                    notifyDownloadDone(false, e.localizedMessage ?: "Download failed")
                }
        } catch (t: Throwable) {
            downloading = false
            notifyDownloadDone(false, t.localizedMessage ?: "Download error")
        }
    }

    fun deleteHindiPack(onComplete: (Boolean) -> Unit) {
        try {
            closeClients()
            val model = TranslateRemoteModel.Builder(TranslateLanguage.HINDI).build()
            RemoteModelManager.getInstance().deleteDownloadedModel(model)
                .addOnSuccessListener {
                    hindiPackReady = false
                    onComplete(true)
                }
                .addOnFailureListener {
                    onComplete(false)
                }
        } catch (_: Throwable) {
            onComplete(false)
        }
    }

    private fun clientFor(src: String, dst: String): Translator = synchronized(lock) {
        if (src == TranslateLanguage.ENGLISH && dst == TranslateLanguage.HINDI) {
            enToHi ?: Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.ENGLISH)
                    .setTargetLanguage(TranslateLanguage.HINDI)
                    .build()
            ).also { enToHi = it }
        } else {
            hiToEn ?: Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.HINDI)
                    .setTargetLanguage(TranslateLanguage.ENGLISH)
                    .build()
            ).also { hiToEn = it }
        }
    }

    private fun closeClients() = synchronized(lock) {
        try { enToHi?.close() } catch (_: Throwable) {}
        try { hiToEn?.close() } catch (_: Throwable) {}
        enToHi = null
        hiToEn = null
    }

    fun translateOfflineSync(cleanText: String, targetLang: String): String? {
        if (!hindiPackReady) {
            try {
                val model = TranslateRemoteModel.Builder(TranslateLanguage.HINDI).build()
                val ready = Tasks.await(
                    RemoteModelManager.getInstance().isModelDownloaded(model),
                    1500,
                    TimeUnit.MILLISECONDS
                )
                hindiPackReady = ready
                if (!ready) return null
            } catch (_: Throwable) {
                return null
            }
        }
        val src = if (hasDevanagari(cleanText)) TranslateLanguage.HINDI else TranslateLanguage.ENGLISH
        val dst = if (targetLang == "hi") TranslateLanguage.HINDI else TranslateLanguage.ENGLISH
        if (src == dst) return cleanText
        return try {
            val client = clientFor(src, dst)
            val rawOut = Tasks.await(client.translate(cleanText), 4, TimeUnit.SECONDS)
            val cleaned = sanitizeSubtitle(rawOut ?: "")
            if (isValidTranslation(cleanText, cleaned)) cleaned else null
        } catch (_: Throwable) {
            null
        }
    }
}
