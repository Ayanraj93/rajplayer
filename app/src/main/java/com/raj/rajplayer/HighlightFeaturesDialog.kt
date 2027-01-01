package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

object HighlightFeaturesDialog {

    private data class FeatureItem(
        val icon: String,
        val titleEn: String,
        val descEn: String,
        val titleHi: String,
        val descHi: String
    )

    fun show(a: Activity) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val ac = Prefs.accent(a)
        val tc = Prefs.text(a)
        val bgCol = Prefs.bg(a)
        val cardBg = if (Color.red(bgCol) + Color.green(bgCol) + Color.blue(bgCol) > 380) {
            0xFFF1F5F9.toInt()
        } else {
            0xFF151C2C.toInt()
        }
        val subCol = (tc and 0x00FFFFFF) or 0xCC000000.toInt()
        val hiCol = (tc and 0x00FFFFFF) or 0xB8000000.toInt()

        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), ac)
            }
        }

        root.addView(TextView(a).apply {
            text = "\u2B50 Love Player — Highlight Features"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ac)
        })
        root.addView(TextView(a).apply {
            text = "Key smart features in English & Hindi / मुख्य स्मार्ट फीचर्स (English और हिंदी में)"
            textSize = 12f
            setTextColor(subCol)
            setPadding(0, dp(3), 0, dp(12))
        })

        // Interactive Card 1: Smart Bluetooth Disconnect & Reconnect Auto-Play
        val btCard = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(cardBg)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(2), ac)
            }
        }
        val btTop = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btTitle = TextView(a).apply {
            text = "\uD83C\uDFA7 Bluetooth Auto-Reconnect Play"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ac)
        }
        val btToggleBtn = Button(a).apply {
            textSize = 12.5f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            minWidth = dp(74)
            minimumWidth = dp(74)
            minHeight = dp(34)
            minimumHeight = dp(34)
        }
        fun paintBtBtn() {
            val isOn = Prefs.btAutoResume(a)
            btToggleBtn.text = if (isOn) "ON" else "OFF"
            btToggleBtn.setTextColor(Color.WHITE)
            btToggleBtn.background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (isOn) 0xFF00C853.toInt() else 0xFF546E7A.toInt())
                setStroke(dp(1), if (isOn) 0xFF69F0AE.toInt() else 0xFF90A4AE.toInt())
            }
        }
        paintBtBtn()
        btToggleBtn.setOnClickListener {
            val next = !Prefs.btAutoResume(a)
            Prefs.setBtAutoResume(a, next)
            paintBtBtn()
            val toastMsg = if (next) {
                "Bluetooth Auto-Play ON (रिकनेक्ट पर गाना अपने-आप बजेगा)"
            } else {
                "Bluetooth Auto-Play OFF (रिकनेक्ट पर ऑटो-प्ले बंद)"
            }
            Toast.makeText(a, toastMsg, Toast.LENGTH_SHORT).show()
        }
        btTop.addView(btTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        btTop.addView(btToggleBtn)
        btCard.addView(btTop)

        btCard.addView(TextView(a).apply {
            text = "EN: While playing any song or video, if Bluetooth disconnects, playback pauses automatically. As soon as Bluetooth reconnects, playback resumes automatically without pressing any button."
            textSize = 12.8f
            setTextColor(tc)
            setPadding(0, dp(8), 0, dp(5))
        })
        btCard.addView(TextView(a).apply {
            text = "हिंदी: गाना या वीडियो चलते समय यदि ब्लूटूथ डिस्कनेक्ट हो जाए तो प्लेबैक अपने-आप रुक जाता है, और जैसे ही ब्लूटूथ दोबारा कनेक्ट होता है, बिना कोई बटन दबाए गाना अपने-आप फिर से बजने लगता है।"
            textSize = 12.5f
            setTextColor(hiCol)
            setPadding(0, dp(2), 0, 0)
        })
        root.addView(btCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        val items = listOf(
            FeatureItem(
                "\uD83C\uDFAC",
                "4K, AV1 & Hardware Media3 Engine",
                "Ultra-smooth 4K/HD & AV1 decoding with 0.25x–5x speed ruler, A-B repeat, PiP mode, pinch-to-zoom and instant resume.",
                "4K, AV1 और हार्डवेयर Media3 इंजन",
                "स्मूद 4K/HD और AV1 वीडियो प्लेबैक, 0.25x–5x स्पीड कंट्रोल, A-B रिपीट, PiP मोड, पिंच ज़ूम और इंस्टेंट रिज़्यूम।"
            ),
            FeatureItem(
                "\uD83C\uDF08",
                "Pro HDR & Colour Grading (12 Presets)",
                "Ultra HDR+, Dolby Vision+, AMOLED Ultra+ & IMAX Pro presets with safe 20% default brightness and 1%–200% highlight-safe swipe control.",
                "प्रो HDR और कलर ग्रेडिंग (12 प्रीसेट्स)",
                "Ultra HDR+, Dolby Vision+, AMOLED Ultra+ और IMAX Pro प्रीसेट, सेफ 20% डिफ़ॉल्ट ब्राइटनेस और 1%–200% स्मूद स्वाइप कंट्रोल।"
            ),
            FeatureItem(
                "\uD83D\uDD0A",
                "300% Super Audio Booster & Equalizer",
                "Boost low-volume media up to 300% with Studio Equalizer, Bass Boost and built-in Video-to-MP3 Audio Converter.",
                "300% सुपर ऑडियो बूस्टर और इक्वलाइज़र",
                "कम आवाज़ वाले वीडियो/गाने को 300% तक बढ़ाएँ, स्टूडियो इक्वलाइज़र, बेस बूस्ट और वीडियो से सीधे MP3 कन्वर्टर के साथ।"
            ),
            FeatureItem(
                "\uD83E\uDD16",
                "Offline AI Captions & Subtitle Translator",
                "Generate live offline captions using Whisper AI and translate subtitles into multiple languages without internet.",
                "ऑफ़लाइन AI कैप्शन और सबटाइटल ट्रांसलेटर",
                "बिना इंटरनेट के Whisper AI से लाइव ऑफ़लाइन सबटाइटल बनाएँ और कई भाषाओं में अनुवाद करें।"
            ),
            FeatureItem(
                "\uD83C\uDFB5",
                "Background Play & One-Tap Audio Mode",
                "Listen to any video in the background or switch to Audio Mode with lock-screen and notification playback controls.",
                "बैकग्राउंड प्ले और वन-टैप ऑडियो मोड",
                "किसी भी वीडियो को बैकग्राउंड या ऑडियो मोड में सुनें, लॉक-स्क्रीन और नोटिफिकेशन कंट्रोल के साथ।"
            ),
            FeatureItem(
                "\u2728",
                "Ultra-Premium Themes & RGB Neon UI",
                "Personalize colors, wallpapers, animated RGB neon borders, gestures and privacy-safe minimal permissions.",
                "अल्ट्रा-प्रीमियम थीम्स और RGB नियॉन UI",
                "कस्टम कलर, वॉलपेपर, एनिमेटेड RGB नियॉन बॉर्डर, स्मार्ट जेस्चर और सिर्फ़ ज़रूरी परमिशन्स के साथ सुरक्षित अनुभव।"
            )
        )

        for (it in items) {
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13), dp(10), dp(13), dp(10))
                background = GradientDrawable().apply {
                    setColor(cardBg)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), (ac and 0x00FFFFFF) or 0x55000000)
                }
            }
            card.addView(TextView(a).apply {
                text = "${it.icon} ${it.titleEn}"
                textSize = 14.2f
                setTypeface(null, Typeface.BOLD)
                setTextColor(tc)
            })
            card.addView(TextView(a).apply {
                text = it.descEn
                textSize = 12.5f
                setTextColor(subCol)
                setPadding(0, dp(3), 0, dp(6))
            })
            card.addView(TextView(a).apply {
                text = it.titleHi
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ac)
            })
            card.addView(TextView(a).apply {
                text = it.descHi
                textSize = 12.3f
                setTextColor(hiCol)
                setPadding(0, dp(2), 0, 0)
            })
            root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(9)
            })
        }

        val closeBtn = Button(a).apply {
            text = "Close / बंद करें"
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(ac)
            }
        }
        root.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        val sv = ScrollView(a).apply { addView(root) }
        val dlg = AlertDialog.Builder(a).setView(sv).create()
        closeBtn.setOnClickListener { dlg.dismiss() }
        dlg.show()
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }
}
