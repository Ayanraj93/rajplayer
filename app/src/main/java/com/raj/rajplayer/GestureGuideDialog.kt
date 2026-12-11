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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object GestureGuideDialog {

    fun show(act: Activity, onClosed: () -> Unit) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#101522"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#FF4081"))
            }
        }

        val title = TextView(act).apply {
            text = "\u2728 Love Player Gesture Guide"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD740"))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        card.addView(title)

        val sub = TextView(act).apply {
            text = "Master quick touch controls for ultra-smooth playback"
            textSize = 12f
            setTextColor(Color.parseColor("#9FB0CC"))
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(3), 0, dp(12))
        }
        card.addView(sub)

        val scroll = ScrollView(act)
        val body = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        fun addSection(header: String, accentHex: String, rows: List<Triple<String, String, String>>) {
            val accent = Color.parseColor(accentHex)
            val sec = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#171E30"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), (accent and 0x00FFFFFF) or 0x77000000)
                }
            }
            val secLp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }

            val hTv = TextView(act).apply {
                text = header
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(accent)
                setPadding(0, 0, 0, dp(6))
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
                    textSize = 12.8f
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(2), 0, dp(3))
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
                Triple("Pinch (2 Fingers)", "#40C4FF", "Zoom video in or out")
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
            "\uD83C\uDFE0 MAIN SCREEN",
            "#00E676",
            listOf(
                Triple("Long Press \"Love Player\"", "#FFD54F", "Multi-select, Share, Stream & Convert to Audio"),
                Triple("Settings Gear (\u2699)", "#E040FB", "Quick Customize Theme & App Settings")
            )
        )

        scroll.addView(body)
        val scrollLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        card.addView(scroll, scrollLp)

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }

        var dlg: AlertDialog? = null

        val skipBtn = TextView(act).apply {
            text = "Skip"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF7043"))
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(11), dp(18), dp(11))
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
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#061612"))
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(11), dp(20), dp(11))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#00E676"))
                cornerRadius = dp(24).toFloat()
            }
            setOnClickListener {
                dlg?.dismiss()
                onClosed()
            }
        }

        btnRow.addView(skipBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(10)
        })
        btnRow.addView(gotItBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.25f))
        card.addView(btnRow)

        val dialog = AlertDialog.Builder(act)
            .setView(card)
            .setOnCancelListener { onClosed() }
            .create()
        dlg = dialog
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }
}
