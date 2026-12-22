package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import java.io.PrintWriter
import java.io.StringWriter

object CrashCatcher {
    private const val PREF = "lp_crash_diag"
    private const val KEY_TRACE = "last_trace"
    @Volatile private var installed = false

    fun install(activity: Activity) {
        val app = activity.applicationContext
        if (!installed) {
            installed = true
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    val sw = StringWriter()
                    sw.append("Thread: ").append(thread.name).append('\n')
                    throwable.printStackTrace(PrintWriter(sw))
                    val trace = sw.toString().take(3500)
                    app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_TRACE, trace)
                        .commit()
                } catch (_: Throwable) {}
                prev?.uncaughtException(thread, throwable)
            }
        }
        try {
            val sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val saved = sp.getString(KEY_TRACE, null)
            if (!saved.isNullOrBlank()) {
                sp.edit().remove(KEY_TRACE).apply()
                activity.window?.decorView?.post {
                    if (activity.isFinishing || activity.isDestroyed) return@post
                    try {
                        AlertDialog.Builder(activity)
                            .setTitle("Last Startup Error Log")
                            .setMessage(saved.take(1400))
                            .setPositiveButton("Copy") { _, _ ->
                                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("crash", saved))
                                Toast.makeText(activity, "Error log copied", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Close", null)
                            .show()
                    } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {}
    }
}
