package com.raj.rajplayer

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.InputType
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object LaunchPassLock {

    private const val PREF_NAME = "lp_sys_gate_v1"
    private const val K_LOCKED = "lk"
    private const val K_TOKEN = "tk"
    private const val LOCK_FILE_1 = ".lp_g1"
    private const val LOCK_FILE_2 = ".lp_g2"

    private val SALT_MASKED = intArrayOf(112, 23, 13, 26, 41, 39, 59, 214, 173, 166, 147, 134, 159, 157, 231, 190, 190, 182, 72)
    private val HASH_MASKED = intArrayOf(214, 127, 8, 48, 186, 116, 162, 193, 80, 0, 84, 78, 159, 64, 50, 66, 195, 209, 120, 9, 90, 245, 128, 94, 94, 207, 109, 209, 46, 46, 146, 4)

    // Instant dot mask with zero character preview flash while typing or pasting
    private class InstantMaskMethod : PasswordTransformationMethod() {
        override fun getTransformation(source: CharSequence, view: View): CharSequence {
            return MaskedSeq(source)
        }
        private class MaskedSeq(private val src: CharSequence) : CharSequence {
            override val length: Int get() = src.length
            override fun get(index: Int): Char = '\u2022'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
                val len = (endIndex - startIndex).coerceAtLeast(0)
                val sb = StringBuilder(len)
                for (i in 0 until len) sb.append('\u2022')
                return sb
            }
        }
    }

    private fun decodeSalt(): ByteArray =
        ByteArray(SALT_MASKED.size) { i -> ((SALT_MASKED[i] xor ((0x3C + i * 11) and 0xFF)) and 0xFF).toByte() }

    private fun deviceId(ctx: Context): String {
        return try {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "lp_dev"
        } catch (_: Exception) {
            "lp_dev"
        }
    }

    private fun expectedUnlockToken(ctx: Context): String {
        val salt = decodeSalt()
        val dev = deviceId(ctx)
        val sig = AppSecurity.getApkSha256(ctx)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val out = mac.doFinal("UNLOCKED|$dev|$sig|V1".toByteArray(Charsets.UTF_8))
        return out.joinToString("") { "%02X".format(it) }
    }

    private fun writeSyncMarker(file: File) {
        try {
            FileOutputStream(file).use { fos ->
                fos.write(byteArrayOf(0x58, 0x4C, 0x4B))
                fos.flush()
                try { fos.fd.sync() } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    private fun hasSyncMarker(file: File): Boolean {
        return try {
            file.exists() && file.length() >= 3L
        } catch (_: Exception) {
            false
        }
    }

    fun isLocked(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val f1 = File(app.filesDir, LOCK_FILE_1)
        val f2 = File(app.noBackupFilesDir, LOCK_FILE_2)
        val locked = sp.getBoolean(K_LOCKED, false) || hasSyncMarker(f1) || hasSyncMarker(f2)
        if (locked) {
            lockPermanently(app)
        }
        return locked
    }

    fun lockPermanently(ctx: Context) {
        val app = ctx.applicationContext
        try {
            val sp = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            sp.edit().remove(K_TOKEN).putBoolean(K_LOCKED, true).commit()
        } catch (_: Exception) {}
        writeSyncMarker(File(app.filesDir, LOCK_FILE_1))
        writeSyncMarker(File(app.noBackupFilesDir, LOCK_FILE_2))
    }

    fun crashNow(): Nothing {
        try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Throwable) {}
        try { Runtime.getRuntime().halt(1) } catch (_: Throwable) {}
        throw Error("Fatal runtime state")
    }

    fun isUnlocked(ctx: Context): Boolean {
        AppSecurity.enforce(ctx)
        if (isLocked(ctx)) crashNow()
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val saved = sp.getString(K_TOKEN, "") ?: ""
        if (saved.isEmpty()) return false
        return saved == expectedUnlockToken(app)
    }

    fun guardExternalActivity(act: Activity): Boolean {
        AppSecurity.enforce(act)
        if (isLocked(act)) crashNow()
        if (isUnlocked(act)) return true
        try {
            val i = Intent(act, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            act.startActivity(i)
        } catch (_: Exception) {}
        act.finish()
        return false
    }

    private fun verifyPassword(input: String): Boolean {
        val salt = decodeSalt()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(salt + input.toByteArray(Charsets.UTF_8))
        if (digest.size != 32) return false
        var diff = 0
        for (i in 0 until 32) {
            val expected = (HASH_MASKED[i] xor ((0x6D + i * 17) and 0xFF)) and 0xFF
            val actual = digest[i].toInt() and 0xFF
            diff = diff or (expected xor actual)
        }
        return diff == 0
    }

    private fun markUnlocked(ctx: Context) {
        val app = ctx.applicationContext
        val tok = expectedUnlockToken(app)
        app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(K_LOCKED, false)
            .putString(K_TOKEN, tok)
            .commit()
    }

    fun showLockScreen(act: Activity, host: FrameLayout, onUnlocked: () -> Unit) {
        AppSecurity.enforce(act)
        if (isLocked(act)) crashNow()

        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        host.removeAllViews()
        host.setBackgroundColor(Color.parseColor("#080B12"))

        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(24), dp(22), dp(24))
        }

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111726"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#FFD740"))
            }
        }

        val title = TextView(act).apply {
            text = "\uD83D\uDD12 Love Player Locked"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD740"))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(title)

        val subtitle = TextView(act).apply {
            text = "Owner access password required.\nWrong password will permanently lock this app."
            textSize = 12.5f
            setTextColor(Color.parseColor("#FF8A80"))
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, dp(16))
        }
        card.addView(subtitle)

        val inputRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1A2236"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#384B70"))
            }
        }

        val maskMethod = InstantMaskMethod()
        val showMethod = HideReturnsTransformationMethod.getInstance()
        var showing = false

        val et = EditText(act).apply {
            hint = "Enter or paste password"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#7D8DA8"))
            textSize = 15f
            setSingleLine(true)
            isLongClickable = true
            background = null
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            transformationMethod = maskMethod
        }
        inputRow.addView(et, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val pasteBtn = TextView(act).apply {
            text = "PASTE"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD740"))
            setPadding(dp(7), dp(8), dp(6), dp(8))
            setOnClickListener {
                val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip
                val raw = if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(act)?.toString() ?: ""
                } else ""
                val cleaned = raw.replace("\r", "").replace("\n", "")
                if (cleaned.isEmpty()) {
                    Toast.makeText(act, "Clipboard empty", Toast.LENGTH_SHORT).show()
                } else {
                    et.setText(cleaned)
                    et.setSelection(cleaned.length)
                }
            }
        }
        inputRow.addView(pasteBtn)

        val eyeBtn = TextView(act).apply {
            text = "SHOW"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E5FF"))
            setPadding(dp(6), dp(8), dp(7), dp(8))
            setOnClickListener {
                showing = !showing
                val start = et.selectionStart.coerceAtLeast(0)
                val end = et.selectionEnd.coerceAtLeast(0)
                et.transformationMethod = if (showing) showMethod else maskMethod
                val len = et.text?.length ?: 0
                et.setSelection(start.coerceAtMost(len), end.coerceAtMost(len))
                text = if (showing) "HIDE" else "SHOW"
            }
        }
        inputRow.addView(eyeBtn)

        card.addView(inputRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        val unlockBtn = TextView(act).apply {
            text = "UNLOCK APP"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#061612"))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00E676"))
                cornerRadius = dp(24).toFloat()
            }
            setOnClickListener {
                val entered = et.text?.toString() ?: ""
                if (entered.isEmpty()) {
                    Toast.makeText(act, "Please enter password", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (verifyPassword(entered)) {
                    markUnlocked(act)
                    Toast.makeText(act, "Unlocked!", Toast.LENGTH_SHORT).show()
                    onUnlocked()
                } else {
                    lockPermanently(act)
                    crashNow()
                }
            }
        }
        card.addView(unlockBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        outer.addView(card, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        host.addView(outer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }
}
