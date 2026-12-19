package com.raj.rajplayer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.PlaybackException
import java.lang.ref.WeakReference
import java.util.Locale

object PlaybackErrorUi {

    private const val PILL_TAG = "raj_playback_err_pill"
    private const val EN_COLOR = 0xFFFF6B6B.toInt() // Coral Red
    private const val HI_COLOR = 0xFFFACC15.toInt() // Golden Yellow

    @Volatile
    private var attached = false

    @Volatile
    private var topActivityRef: WeakReference<Activity>? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingDismiss: Runnable? = null

    fun attach(context: Context) {
        if (context is Activity && !context.isFinishing && !context.isDestroyed) {
            topActivityRef = WeakReference(context)
        }
        if (attached) return
        val app = context.applicationContext as? Application ?: return
        synchronized(this) {
            if (attached) return
            attached = true
            app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                    topActivityRef = WeakReference(activity)
                }
                override fun onActivityStarted(activity: Activity) {
                    topActivityRef = WeakReference(activity)
                }
                override fun onActivityResumed(activity: Activity) {
                    topActivityRef = WeakReference(activity)
                }
                override fun onActivityPaused(activity: Activity) {}
                override fun onActivityStopped(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
                override fun onActivityDestroyed(activity: Activity) {
                    if (topActivityRef?.get() === activity) topActivityRef = null
                }
            })
        }
    }

    fun resolve(
        context: Context,
        error: PlaybackException,
        errText: String,
        mediaUri: String,
        mediaTitle: String
    ): Pair<String, String> {
        val displayName = queryDisplayName(context, mediaUri)
        val combined = "$mediaUri $mediaTitle $displayName $errText".lowercase(Locale.US)
        val code = error.errorCode

        // 1. Incomplete / pending download
        if (combined.contains(".pending-") ||
            combined.contains(".part") ||
            combined.contains(".crdownload") ||
            combined.contains(".tmp") ||
            combined.contains("eofexception") ||
            combined.contains("unexpected end")
        ) {
            return "Incomplete download" to "वीडियो अधूरा है"
        }

        // 2. File deleted / renamed / moved / permission
        if (code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            code == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ||
            combined.contains("filenotfound") ||
            combined.contains("enoent") ||
            combined.contains("no such file") ||
            combined.contains("does not exist") ||
            combined.contains("permission denied")
        ) {
            return "File not found" to "फ़ाइल नहीं मिली"
        }

        // 3. Network / online stream link error
        val isRemoteUri = mediaUri.startsWith("http://", true) ||
            mediaUri.startsWith("https://", true) ||
            mediaUri.startsWith("rtsp://", true) ||
            mediaUri.startsWith("rtmp://", true) ||
            mediaUri.startsWith("magnet:", true)

        if (code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            code == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ||
            code == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED ||
            combined.contains("unknownhost") ||
            combined.contains("connectexception") ||
            combined.contains("sockettimeout") ||
            (isRemoteUri && code in 2000..2099)
        ) {
            return "Network or link error" to "नेटवर्क या लिंक एरर"
        }

        // 4. Unsupported format / codec
        if (code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            code == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
            code == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
            code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
            code == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
            code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
            combined.contains("exceeds capabilities") ||
            combined.contains("unsupported")
        ) {
            return "Format not supported" to "फ़ॉर्मेट सपोर्ट नहीं है"
        }

        // 5. Corrupt / broken file
        if (code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
            code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
            code == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            code == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
            combined.contains("parserexception") ||
            combined.contains("unrecognizedinputformat") ||
            combined.contains("malformed") ||
            combined.contains("corrupt") ||
            combined.contains("source error")
        ) {
            return "Corrupt video file" to "वीडियो फ़ाइल खराब है"
        }

        // 6. General fallback
        return "Cannot play video" to "वीडियो प्ले नहीं हुआ"
    }

    fun show(context: Context, english: String, hindi: String) {
        mainHandler.post {
            val act = topActivityRef?.get()
            val decor = if (act != null && !act.isFinishing && !act.isDestroyed) {
                act.window?.decorView as? FrameLayout
            } else null

            if (act != null && decor != null) {
                try {
                    pendingDismiss?.let { mainHandler.removeCallbacks(it) }
                    decor.findViewWithTag<LinearLayout>(PILL_TAG)?.let { old ->
                        decor.removeView(old)
                    }

                    val density = act.resources.displayMetrics.density
                    fun dp(v: Int) = (v * density).toInt()

                    val pill = LinearLayout(act).apply {
                        tag = PILL_TAG
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        isClickable = false
                        isFocusable = false
                        elevation = dp(12).toFloat()
                        setPadding(dp(20), dp(10), dp(20), dp(10))
                        background = GradientDrawable().apply {
                            setColor(0xEB0F172A.toInt())
                            setStroke(dp(1), 0xFF475569.toInt())
                            cornerRadius = dp(22).toFloat()
                        }
                        alpha = 0f
                    }

                    val enTv = TextView(act).apply {
                        text = english
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(EN_COLOR)
                        gravity = Gravity.CENTER
                    }
                    val hiTv = TextView(act).apply {
                        text = hindi
                        textSize = 13.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(HI_COLOR)
                        gravity = Gravity.CENTER
                        setPadding(0, dp(2), 0, 0)
                    }
                    pill.addView(enTv)
                    pill.addView(hiTv)

                    val lp = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    ).apply {
                        bottomMargin = dp(86)
                        leftMargin = dp(20)
                        rightMargin = dp(20)
                    }

                    decor.addView(pill, lp)
                    pill.animate().alpha(1f).setDuration(180L).start()

                    val dismiss = Runnable {
                        pill.animate().alpha(0f).setDuration(240L).withEndAction {
                            try {
                                (pill.parent as? ViewGroup)?.removeView(pill)
                            } catch (_: Throwable) { }
                        }.start()
                    }
                    pendingDismiss = dismiss
                    mainHandler.postDelayed(dismiss, 4000L)
                    return@post
                } catch (_: Throwable) { }
            }

            // Background fallback Toast
            val sb = SpannableStringBuilder()
            sb.append(english)
            sb.setSpan(ForegroundColorSpan(EN_COLOR), 0, english.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append("\n")
            val hiStart = sb.length
            sb.append(hindi)
            sb.setSpan(ForegroundColorSpan(HI_COLOR), hiStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            Toast.makeText(context.applicationContext, sb, Toast.LENGTH_LONG).show()
        }
    }

    private fun queryDisplayName(context: Context, uriStr: String): String {
        if (!uriStr.startsWith("content://", ignoreCase = true)) return ""
        return try {
            context.contentResolver.query(
                Uri.parse(uriStr),
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) c.getString(0) ?: "" else ""
            } ?: ""
        } catch (_: Throwable) { "" }
    }
}
