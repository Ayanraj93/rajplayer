package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

object PaywallDialog {
    fun show(activity: Activity, onEntitlementChanged: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        AppSecurity.enforce(activity)

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val st = ProManager.status(activity)

        val gold = 0xFFFFC107.toInt()
        val goldLight = 0xFFFFDF73.toInt()
        val goldDeep = 0xFFFF8F00.toInt()
        val cardBg = 0xFF141B26.toInt()
        val cardSelectedBg = 0xFF231E12.toInt()
        val borderMuted = 0xFF2B3648.toInt()
        val textMuted = 0xFF94A3B8.toInt()
        val emerald = 0xFF10B981.toInt()

        var dlgRef: AlertDialog? = null
        var selectedLifetime = true // Lifetime pre-selected like flagship apps

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF131926.toInt(), 0xFF0A0E15.toInt())
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0x80FFC107.toInt())
            }
        }
        outer.addView(shell, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- Top Row: PRO Tag + Close X ----
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val proChip = TextView(activity).apply {
            text = "★  VIP PRO MEMBERSHIP"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(goldLight)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(0x28FFC107)
                setStroke(dp(1), 0x70FFC107)
            }
        }
        topRow.addView(proChip)
        topRow.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        val closeX = TextView(activity).apply {
            text = "✕"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF1E2636.toInt())
                setStroke(dp(1), 0xFF334155.toInt())
            }
            setOnClickListener { try { dlgRef?.dismiss() } catch (_: Exception) {} }
        }
        topRow.addView(closeX, LinearLayout.LayoutParams(dp(32), dp(32)))
        shell.addView(topRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- Hero Icon + Title + Status ----
        val crownCircle = TextView(activity).apply {
            text = "👑"
            textSize = 26f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x26FFC107)
                setStroke(dp(2), gold)
            }
        }
        shell.addView(crownCircle, LinearLayout.LayoutParams(dp(58), dp(58)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(10)
        })

        shell.addView(TextView(activity).apply {
            text = "Upgrade to Love Player Pro"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(2))
        })

        shell.addView(TextView(activity).apply {
            text = "Cinema-grade 4K HDR playback with zero interruptions."
            textSize = 12.5f
            setTextColor(textMuted)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(10))
        })

        val statusPill = TextView(activity).apply {
            text = "CURRENT: ${st.label}"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (st.isAdFree) emerald else goldLight)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (st.isAdFree) 0x2210B981 else 0x1FFFFFFF)
                setStroke(dp(1), if (st.isAdFree) emerald else borderMuted)
            }
        }
        shell.addView(statusPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })

        // ---- Feature Checklist Box ----
        val featBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xFF101622.toInt())
                setStroke(dp(1), 0xFF1F2B3D.toInt())
            }
        }
        val features = listOf(
            "100% Ad-Free Experience (No Banner, No Popups)",
            "Unlock HDR Grading, Equalizer, 300% Boost & Style Center",
            "Unlock Codec Info, Real CPU Info & Batch Audio Convert",
            "Exclusive Animated RGB \u2605 VIP Badge next to Love Player"
        )
        for ((idx, feat) in features.withIndex()) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, if (idx == 0) 0 else dp(6), 0, 0)
            }
            row.addView(TextView(activity).apply {
                text = "✓"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(emerald)
                setPadding(0, 0, dp(10), 0)
            })
            row.addView(TextView(activity).apply {
                text = feat
                textSize = 12.5f
                setTextColor(0xFFE2E8F0.toInt())
            })
            featBox.addView(row)
        }
        shell.addView(featBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })

        // ---- Interactive Plan Cards (Lifetime ₹3999 & Monthly ₹99) ----
        data class PlanUi(val card: LinearLayout, val radio: TextView, val priceTv: TextView)

        fun buildPlanCard(
            title: String,
            subtitle: String,
            priceAmount: String,
            priceUnit: String,
            badgeText: String?
        ): PlanUi {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            val radio = TextView(activity).apply {
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, 0, dp(12), 0)
            }
            card.addView(radio)

            val mid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val titleRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(activity).apply {
                text = title
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            if (badgeText != null) {
                titleRow.addView(TextView(activity).apply {
                    text = badgeText
                    textSize = 9.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(0xFF111827.toInt())
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(goldLight, goldDeep)
                    ).apply { cornerRadius = dp(10).toFloat() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = dp(8)
                })
            }
            mid.addView(titleRow)
            mid.addView(TextView(activity).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(textMuted)
                setPadding(0, dp(3), 0, 0)
            })
            card.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val right = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            val priceTv = TextView(activity).apply {
                text = priceAmount
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            }
            right.addView(priceTv)
            right.addView(TextView(activity).apply {
                text = priceUnit
                textSize = 10.5f
                setTextColor(textMuted)
            })
            card.addView(right)

            return PlanUi(card, radio, priceTv)
        }

        var planCfg = ProManager.getCachedPlanConfig(activity)
        val lifetimeUi = buildPlanCard(
            MonetizationConfig.LIFETIME_PLAN_LABEL,
            "Pay once • Permanent ad-free access",
            planCfg.lifetimePriceAmount,
            MonetizationConfig.LIFETIME_PRICE_UNIT,
            "BEST VALUE"
        )
        val monthlyUi = buildPlanCard(
            MonetizationConfig.MONTHLY_PLAN_LABEL,
            "Flexible 30-day Pro pass",
            planCfg.monthlyPriceAmount,
            MonetizationConfig.MONTHLY_PRICE_UNIT,
            null
        )

        val planLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(5), 0, dp(5))
        }
        shell.addView(lifetimeUi.card, planLp)
        shell.addView(monthlyUi.card, planLp)

        // ---- Primary Gold Gradient CTA Button ----
        val ctaBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF0F172A.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(goldLight, gold, goldDeep)
            ).apply {
                cornerRadius = dp(14).toFloat()
            }
        }

        fun paintSelection() {
            fun styleCard(ui: PlanUi, active: Boolean) {
                ui.card.background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (active) cardSelectedBg else cardBg)
                    setStroke(dp(if (active) 2 else 1), if (active) gold else borderMuted)
                }
                ui.radio.text = if (active) "●" else "○"
                ui.radio.setTextColor(if (active) gold else 0xFF64748B.toInt())
                ui.priceTv.setTextColor(if (active) goldLight else Color.WHITE)
            }
            styleCard(lifetimeUi, selectedLifetime)
            styleCard(monthlyUi, !selectedLifetime)
            ctaBtn.text = if (selectedLifetime) {
                "Continue with Lifetime  •  ${planCfg.lifetimePriceAmount}"
            } else {
                "Continue with Monthly  •  ${planCfg.monthlyPriceAmount}/mo"
            }
        }

        lifetimeUi.card.setOnClickListener { selectedLifetime = true; paintSelection() }
        monthlyUi.card.setOnClickListener { selectedLifetime = false; paintSelection() }
        paintSelection()

        ProManager.fetchRemoteConfigAsync(activity) { fresh ->
            if (!activity.isFinishing && !activity.isDestroyed) {
                planCfg = fresh
                lifetimeUi.priceTv.text = fresh.lifetimePriceAmount
                monthlyUi.priceTv.text = fresh.monthlyPriceAmount
                paintSelection()
            }
        }

        ctaBtn.setOnClickListener {
            val url = if (selectedLifetime) planCfg.lifetimePaymentUrl else planCfg.monthlyPaymentUrl
            if (url.isBlank()) {
                Toast.makeText(
                    activity,
                    "Payment gateway link abhi set nahi hua hai. MonetizationConfig.kt mein link dalte hi payment chalu ho jayega.",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    Toast.makeText(activity, "Payment page open nahi ho paya.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        shell.addView(ctaBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
            bottomMargin = dp(8)
        })

        // ---- Secondary Option: Rewarded Ad ----
        val rwdBtn = Button(activity).apply {
            text = "▶  Watch 1 Short Ad  •  ${MonetizationConfig.REWARD_AD_FREE_MINUTES} Min Ad-Free"
            isAllCaps = false
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFA7F3D0.toInt())
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xFF0E2920.toInt())
                setStroke(dp(1), emerald)
            }
        }
        rwdBtn.setOnClickListener {
            rwdBtn.isEnabled = false
            rwdBtn.text = "Loading Rewarded Ad..."
            AdManager.showRewarded(activity, onEarned = {
                Toast.makeText(
                    activity,
                    "${MonetizationConfig.REWARD_AD_FREE_MINUTES} min Ad-Free unlocked!",
                    Toast.LENGTH_LONG
                ).show()
                onEntitlementChanged()
                try { dlgRef?.dismiss() } catch (_: Exception) {}
            }, onUnavailable = { msg ->
                rwdBtn.isEnabled = true
                rwdBtn.text = "▶  Watch 1 Short Ad  •  ${MonetizationConfig.REWARD_AD_FREE_MINUTES} Min Ad-Free"
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            })
        }
        shell.addView(rwdBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })

        // ---- Collapsible License Activation / Restore Drawer ----
        val restorePanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xFF0D131D.toInt())
                setStroke(dp(1), borderMuted)
            }
        }

        val toggleRestore = TextView(activity).apply {
            text = "Already paid? Activate / Restore License  ▾"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF93C5FD.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }
        toggleRestore.setOnClickListener {
            val show = restorePanel.visibility != View.VISIBLE
            restorePanel.visibility = if (show) View.VISIBLE else View.GONE
            toggleRestore.text = if (show) {
                "Hide License Activation  ▴"
            } else {
                "Already paid? Activate / Restore License  ▾"
            }
        }
        shell.addView(toggleRestore)

        val input = EditText(activity).apply {
            hint = "Paste Order ID or License Key"
            setHintTextColor(0xFF64748B.toInt())
            setTextColor(Color.WHITE)
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0xFF070A0F.toInt())
                setStroke(dp(1), 0xFF334155.toInt())
            }
        }
        restorePanel.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val statusMsg = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(0xFFFCA5A5.toInt())
            setPadding(0, dp(6), 0, dp(6))
            visibility = View.GONE
        }
        restorePanel.addView(statusMsg)

        val actBtn = Button(activity).apply {
            text = "Verify & Activate Pro"
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0xFF2563EB.toInt())
            }
        }
        actBtn.setOnClickListener {
            actBtn.isEnabled = false
            statusMsg.visibility = View.VISIBLE
            statusMsg.setTextColor(0xFF93C5FD.toInt())
            statusMsg.text = "Server se verify ho raha hai..."
            ProManager.activateLicenseAsync(activity, input.text.toString()) { ok, msg ->
                actBtn.isEnabled = true
                statusMsg.setTextColor(if (ok) emerald else 0xFFFCA5A5.toInt())
                statusMsg.text = msg
                if (ok) {
                    onEntitlementChanged()
                    statusPill.text = "CURRENT: ${ProManager.status(activity).label}"
                    statusPill.setTextColor(emerald)
                }
            }
        }
        restorePanel.addView(actBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        shell.addView(restorePanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
            bottomMargin = dp(6)
        })

        // ---- Trust Footer ----
        shell.addView(TextView(activity).apply {
            text = "🔒 Encrypted license check  •  Instant Ad-Free unlock"
            textSize = 10.5f
            setTextColor(0xFF64748B.toInt())
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        })

        try {
            val dlg = AlertDialog.Builder(activity)
                .setView(ScrollView(activity).apply {
                    isVerticalScrollBarEnabled = false
                    addView(outer)
                })
                .create()
            dlg.window?.let { w ->
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            dlgRef = dlg
            dlg.show()
        } catch (_: Exception) {}
    }
}
