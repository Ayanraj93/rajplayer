package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object GestureGuideDialog {

    fun show(act: Activity, onClosed: () -> Unit) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1524"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#FF4081"))
            }
        }

        val title = TextView(act).apply {
            text = "\u2728 Love Player Gesture Guide"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD740"))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(title)

        val sub = TextView(act).apply {
            text = "Quick touch controls, captions & shortcuts"
            textSize = 12f
            setTextColor(Color.parseColor("#9FB0CC"))
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(10))
        }
        card.addView(sub)

        val scroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = ScrollView.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val body = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        fun addSection(header: String, accentHex: String, rows: List<Triple<String, String, String>>) {
            val accent = Color.parseColor(accentHex)
            val sec = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#161E31"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), (accent and 0x00FFFFFF) or 0x7A000000)
                }
            }
            val secLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9) }

            val hTv = TextView(act).apply {
                text = header
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(accent)
                setPadding(0, 0, 0, dp(5))
            }
            sec.addView(hTv)

            for ((key, keyHex, desc) in rows) {
                val sb = SpannableStringBuilder()
                val bulletStart = sb.length
                sb.append("\u25CF ")
                sb.setSpan(ForegroundColorSpan(accent), bulletStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val kStart = sb.length
                sb.append(key)
                sb.setSpan(ForegroundColorSpan(Color.parseColor(keyHex)), kStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), kStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val dStart = sb.length
                sb.append(" : $desc")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#E6EEFF")), dStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val rowTv = TextView(act).apply {
                    text = sb
                    textSize = 12.4f
                    setLineSpacing(dp(1).toFloat(), 1.05f)
                    setPadding(0, dp(2), 0, dp(2))
                }
                sec.addView(rowTv)
            }
            body.addView(sec, secLp)
        }

        addSection(
            "\uD83C\uDFAC VIDEO PLAYER",
            "#00E5FF",
            listOf(
                Triple("Single Tap", "#FFD54F", "Show controls & Android bars"),
                Triple("Next Single Tap", "#FFD54F", "Hide Android bars only"),
                Triple("Left / Right Drag", "#FF4081", "Adjust Brightness & Volume"),
                Triple("Horizontal Drag", "#00E676", "Smooth timeline seek"),
                Triple("Left / Right Double Tap", "#FFAB40", "Skip backward / forward"),
                Triple("Centre Double Tap", "#E040FB", "Show / hide all controls"),
                Triple("Pinch (2 Fingers)", "#40C4FF", "Zoom video in or out"),
                Triple("CC Icon", "#38BDF8", "Live Auto Caption (None / English / Hindi)")
            )
        )

        addSection(
            "\uD83C\uDFB5 AUDIO PLAYER / MODE",
            "#FF4081",
            listOf(
                Triple("Double Tap Empty Area", "#FFD54F", "Show / hide Android bars"),
                Triple("Back Arrow / Phone Back", "#00E676", "Return to list while audio keeps playing"),
                Triple("Back to Video", "#40C4FF", "Reopen full video player")
            )
        )

        addSection(
            "\uD83C\uDFE0 MAIN SCREEN & SHORTCUTS",
            "#00E676",
            listOf(
                Triple("Single Tap \"Love Player\"", "#00E676", "Resume or play latest video instantly"),
                Triple("Long Press \"Love Player\"", "#FFD54F", "Multi-select, Convert to Audio, Codec Info & Real CPU Info"),
                Triple("App Icon Long Press", "#00E5FF", "Quick Codec Info shortcut (HW / SW decoders)"),
                Triple("Fast-Scroll Roller", "#FFAB40", "Tap or drag to jump fast (color shifts on press)"),
                Triple("Settings Gear (\u2699)", "#E040FB", "Customize Theme, Battery Usage & App Settings")
            )
        )

        scroll.addView(body)
        val maxH = (act.resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(dp(260))
        val scrollLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH)
        card.addView(scroll, scrollLp)

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }

        var dlg: AlertDialog? = null

        val skipBtn = TextView(act).apply {
            text = "Skip"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF7043"))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#24FF7043"))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#FF7043"))
            }
            setOnClickListener {
                dlg?.dismiss()
                onClosed()
            }
        }

        val gotItBtn = TextView(act).apply {
            text = "Got it \u2713"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#061612"))
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00E676"))
                cornerRadius = dp(24).toFloat()
            }
            setOnClickListener {
                dlg?.dismiss()
                onClosed()
            }
        }

        btnRow.addView(skipBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })
        btnRow.addView(gotItBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f))
        card.addView(btnRow)

        val dialog = AlertDialog.Builder(act)
            .setView(card)
            .setOnCancelListener { onClosed() }
            .create()
        dlg = dialog
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(
                (act.resources.displayMetrics.widthPixels * 0.94f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        dialog.show()
    }
}
