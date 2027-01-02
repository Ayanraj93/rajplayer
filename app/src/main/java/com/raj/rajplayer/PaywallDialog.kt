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
        var selectedPlan = "yearly" // Yearly pre-selected (Best Value • 58% OFF)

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

        // ---- Dynamic Live Offer Banner (Controlled remotely via Admin Panel /config API) ----
        val offerBanner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF2D1E0A.toInt(), 0xFF142923.toInt())
            ).apply {
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), gold)
            }
        }
        val offerTopRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val offerBadgeTv = TextView(activity).apply {
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF111827.toInt())
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(goldLight, goldDeep)
            ).apply { cornerRadius = dp(10).toFloat() }
        }
        val offerEndTv = TextView(activity).apply {
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(goldLight)
            gravity = Gravity.END
        }
        offerTopRow.addView(offerBadgeTv)
        offerTopRow.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        offerTopRow.addView(offerEndTv)
        offerBanner.addView(offerTopRow)
        val offerTitleTv = TextView(activity).apply {
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(5), 0, 0)
        }
        offerBanner.addView(offerTitleTv)
        val offerSubTv = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(0, dp(2), 0, 0)
        }
        offerBanner.addView(offerSubTv)
        shell.addView(offerBanner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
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

        // ---- Interactive 3-Plan Cards (Monthly ₹99 • Yearly ₹499 [58% OFF] • Lifetime ₹3,999) ----
        fun parseInr(s: String): Int = s.replace(Regex("[^0-9]"), "").toIntOrNull() ?: 0

        fun formatInr(amount: Int): String {
            val raw = amount.toString()
            if (raw.length <= 3) return "₹$raw"
            val last3 = raw.takeLast(3)
            val rest = raw.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
            return "₹$rest,$last3"
        }

        fun dispPrice(raw: String): String {
            val v = parseInr(raw)
            return if (v > 0) formatInr(v) else raw
        }

        data class YearlyMeta(
            val origLabel: String,
            val savingsLabel: String,
            val badgeLabel: String,
            val perMonthLabel: String
        )

        fun computeYearlyMeta(cfg: ProManager.RemotePlanConfig): YearlyMeta {
            val m = parseInr(cfg.monthlyPriceAmount)
            val y = parseInr(cfg.yearlyPriceAmount)
            val orig = m * 12
            return if (m > 0 && y > 0 && orig > y) {
                val save = orig - y
                val pct = Math.round((save * 100.0) / orig).toInt().coerceIn(1, 99)
                val perMo = Math.round(y / 12.0).toInt().coerceAtLeast(1)
                YearlyMeta(
                    origLabel = formatInr(orig),
                    savingsLabel = "Save ${formatInr(save)}",
                    badgeLabel = "$pct% OFF",
                    perMonthLabel = "≈ ${formatInr(perMo)}/mo"
                )
            } else {
                YearlyMeta(
                    origLabel = MonetizationConfig.YEARLY_ORIGINAL_PRICE_LABEL,
                    savingsLabel = MonetizationConfig.YEARLY_SAVINGS_LABEL,
                    badgeLabel = MonetizationConfig.YEARLY_DISCOUNT_BADGE,
                    perMonthLabel = MonetizationConfig.YEARLY_EFFECTIVE_MONTHLY_LABEL
                )
            }
        }

        data class PlanUi(
            val card: LinearLayout,
            val strip: LinearLayout,
            val topBadgeTv: TextView,
            val radio: TextView,
            val subtitleTv: TextView,
            val priceTv: TextView,
            val origPriceTv: TextView,
            val discountBadgeTv: TextView,
            val savingsTv: TextView,
            val isRecommended: Boolean
        )

        fun buildPlanCard(
            title: String,
            subtitle: String,
            priceAmount: String,
            priceUnit: String,
            topBadge: String?,
            discountBadge: String?,
            savingsChip: String?,
            origPrice: String?,
            isRecommended: Boolean
        ): PlanUi {
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            val strip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = if (topBadge != null || discountBadge != null || savingsChip != null) View.VISIBLE else View.GONE
            }
            val topBadgeTv = TextView(activity).apply {
                text = topBadge ?: ""
                visibility = if (topBadge != null) View.VISIBLE else View.GONE
                textSize = 9.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF111827.toInt())
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(goldLight, goldDeep)
                ).apply { cornerRadius = dp(10).toFloat() }
            }
            strip.addView(topBadgeTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
            val discountBadgeTv = TextView(activity).apply {
                text = discountBadge ?: ""
                visibility = if (discountBadge != null) View.VISIBLE else View.GONE
                textSize = 9.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF042F2E.toInt())
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(0xFF34D399.toInt())
                }
            }
            strip.addView(discountBadgeTv)
            strip.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            val savingsTv = TextView(activity).apply {
                text = savingsChip ?: ""
                visibility = if (savingsChip != null) View.VISIBLE else View.GONE
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF6EE7B7.toInt())
            }
            strip.addView(savingsTv)
            card.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            })

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val radio = TextView(activity).apply {
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, 0, dp(10), 0)
            }
            row.addView(radio)

            val mid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            mid.addView(TextView(activity).apply {
                text = title
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            val subtitleTv = TextView(activity).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(textMuted)
                setPadding(0, dp(2), 0, 0)
            }
            mid.addView(subtitleTv)
            row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val right = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(dp(8), 0, 0, 0)
            }
            val origPriceTv = TextView(activity).apply {
                text = origPrice ?: ""
                visibility = if (origPrice != null) View.VISIBLE else View.GONE
                textSize = 11f
                setTextColor(0xFF64748B.toInt())
                paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            }
            right.addView(origPriceTv)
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
            row.addView(right)

            card.addView(row)
            return PlanUi(card, strip, topBadgeTv, radio, subtitleTv, priceTv, origPriceTv, discountBadgeTv, savingsTv, isRecommended)
        }

        var planCfg = ProManager.getCachedPlanConfig(activity)
        var yMeta = computeYearlyMeta(planCfg)

        val monthlyUi = buildPlanCard(
            MonetizationConfig.MONTHLY_PLAN_LABEL,
            "Flexible 30-day pass • No auto-debit",
            dispPrice(planCfg.monthlyPriceAmount),
            MonetizationConfig.MONTHLY_PRICE_UNIT,
            null, null, null, null,
            false
        )
        val yearlyUi = buildPlanCard(
            MonetizationConfig.YEARLY_PLAN_LABEL,
            "365-day Pro pass • ${yMeta.perMonthLabel}",
            dispPrice(planCfg.yearlyPriceAmount),
            MonetizationConfig.YEARLY_PRICE_UNIT,
            "★ BEST VALUE",
            yMeta.badgeLabel,
            yMeta.savingsLabel,
            yMeta.origLabel,
            true
        )
        val lifetimeUi = buildPlanCard(
            MonetizationConfig.LIFETIME_PLAN_LABEL,
            "Pay once • Permanent ad-free access",
            dispPrice(planCfg.lifetimePriceAmount),
            MonetizationConfig.LIFETIME_PRICE_UNIT,
            "NO RENEWAL", null, null, null,
            false
        )

        val planLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(5), 0, dp(5))
        }
        shell.addView(monthlyUi.card, planLp)
        shell.addView(yearlyUi.card, planLp)
        shell.addView(lifetimeUi.card, planLp)

        // ---- Primary Gold Gradient CTA Button ----
        val ctaBtn = Button(activity).apply {
            isAllCaps = false
            textSize = 14.5f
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
                    setColor(
                        when {
                            active && ui.isRecommended -> 0xFF132624.toInt()
                            active -> cardSelectedBg
                            ui.isRecommended -> 0xFF102026.toInt()
                            else -> cardBg
                        }
                    )
                    setStroke(
                        dp(if (active) 2 else 1),
                        when {
                            active && ui.isRecommended -> 0xFF34D399.toInt()
                            active -> gold
                            ui.isRecommended -> 0xFF1F6F65.toInt()
                            else -> borderMuted
                        }
                    )
                }
                ui.radio.text = if (active) "●" else "○"
                ui.radio.setTextColor(
                    when {
                        active && ui.isRecommended -> 0xFF34D399.toInt()
                        active -> gold
                        else -> 0xFF64748B.toInt()
                    }
                )
                ui.priceTv.setTextColor(
                    when {
                        active && ui.isRecommended -> 0xFF6EE7B7.toInt()
                        active -> goldLight
                        else -> Color.WHITE
                    }
                )
            }
            styleCard(monthlyUi, selectedPlan == "monthly")
            styleCard(yearlyUi, selectedPlan == "yearly")
            styleCard(lifetimeUi, selectedPlan == "lifetime")

            ctaBtn.text = when (selectedPlan) {
                "lifetime" -> "Continue with Lifetime  •  ${dispPrice(planCfg.lifetimePriceAmount)}"
                "yearly" -> "Get Yearly Pro  •  ${dispPrice(planCfg.yearlyPriceAmount)}/yr (${yMeta.badgeLabel})"
                else -> "Continue with Monthly  •  ${dispPrice(planCfg.monthlyPriceAmount)}/mo"
            }
        }

        monthlyUi.card.setOnClickListener { selectedPlan = "monthly"; paintSelection() }
        yearlyUi.card.setOnClickListener { selectedPlan = "yearly"; paintSelection() }
        lifetimeUi.card.setOnClickListener { selectedPlan = "lifetime"; paintSelection() }
        paintSelection()

        fun formatOfferEndIst(ms: Long): String {
            if (ms <= 0L) return ""
            return try {
                val sdf = java.text.SimpleDateFormat("dd MMM, hh:mm a", java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
                "⏳ Ends ${sdf.format(java.util.Date(ms))} IST"
            } catch (_: Exception) { "" }
        }

        fun applyRemoteOfferUi(cfg: ProManager.RemotePlanConfig) {
            planCfg = cfg
            val mInr = parseInr(cfg.monthlyPriceAmount)
            val yInr = parseInr(cfg.yearlyPriceAmount)
            val lInr = parseInr(cfg.lifetimePriceAmount)
            val offerOn = cfg.offerActive && (cfg.offerEndMs == 0L || System.currentTimeMillis() < cfg.offerEndMs)

            if (offerOn) {
                offerBanner.visibility = View.VISIBLE
                offerBadgeTv.text = cfg.offerBadge.ifBlank { "SPECIAL OFFER" }
                offerTitleTv.text = cfg.offerTitle.ifBlank { "Limited-Time Festival Offer" }
                offerSubTv.text = cfg.offerSubtitle
                offerSubTv.visibility = if (cfg.offerSubtitle.isNotBlank()) View.VISIBLE else View.GONE
                val endTxt = formatOfferEndIst(cfg.offerEndMs)
                offerEndTv.text = endTxt
                offerEndTv.visibility = if (endTxt.isNotBlank()) View.VISIBLE else View.GONE
            } else {
                offerBanner.visibility = View.GONE
            }

            // Monthly
            monthlyUi.priceTv.text = dispPrice(cfg.monthlyPriceAmount)
            if (offerOn && cfg.baseMonthlyAmountInr > mInr && mInr > 0) {
                val save = cfg.baseMonthlyAmountInr - mInr
                val pct = Math.round((save * 100.0) / cfg.baseMonthlyAmountInr).toInt().coerceIn(1, 99)
                monthlyUi.origPriceTv.text = formatInr(cfg.baseMonthlyAmountInr)
                monthlyUi.origPriceTv.visibility = View.VISIBLE
                monthlyUi.discountBadgeTv.text = "$pct% OFF"
                monthlyUi.discountBadgeTv.visibility = View.VISIBLE
                monthlyUi.savingsTv.text = "Save ${formatInr(save)}"
                monthlyUi.savingsTv.visibility = View.VISIBLE
                monthlyUi.strip.visibility = View.VISIBLE
            } else {
                monthlyUi.origPriceTv.visibility = View.GONE
                monthlyUi.discountBadgeTv.visibility = View.GONE
                monthlyUi.savingsTv.visibility = View.GONE
                monthlyUi.strip.visibility = View.GONE
            }

            // Yearly
            val baseY = if (offerOn && cfg.baseYearlyAmountInr > yInr && yInr > 0) cfg.baseYearlyAmountInr else 0
            yMeta = if (baseY > 0) {
                val save = baseY - yInr
                val pct = Math.round((save * 100.0) / baseY).toInt().coerceIn(1, 99)
                val perMo = Math.round(yInr / 12.0).toInt().coerceAtLeast(1)
                YearlyMeta(formatInr(baseY), "Save ${formatInr(save)}", "$pct% OFF", "≈ ${formatInr(perMo)}/mo")
            } else {
                computeYearlyMeta(cfg)
            }
            yearlyUi.priceTv.text = dispPrice(cfg.yearlyPriceAmount)
            yearlyUi.subtitleTv.text = "365-day Pro pass • ${yMeta.perMonthLabel}"
            yearlyUi.origPriceTv.text = yMeta.origLabel
            yearlyUi.origPriceTv.visibility = View.VISIBLE
            yearlyUi.discountBadgeTv.text = yMeta.badgeLabel
            yearlyUi.discountBadgeTv.visibility = View.VISIBLE
            yearlyUi.savingsTv.text = yMeta.savingsLabel
            yearlyUi.savingsTv.visibility = View.VISIBLE
            yearlyUi.strip.visibility = View.VISIBLE

            // Lifetime
            lifetimeUi.priceTv.text = dispPrice(cfg.lifetimePriceAmount)
            if (offerOn && cfg.baseLifetimeAmountInr > lInr && lInr > 0) {
                val save = cfg.baseLifetimeAmountInr - lInr
                val pct = Math.round((save * 100.0) / cfg.baseLifetimeAmountInr).toInt().coerceIn(1, 99)
                lifetimeUi.origPriceTv.text = formatInr(cfg.baseLifetimeAmountInr)
                lifetimeUi.origPriceTv.visibility = View.VISIBLE
                lifetimeUi.discountBadgeTv.text = "$pct% OFF"
                lifetimeUi.discountBadgeTv.visibility = View.VISIBLE
                lifetimeUi.savingsTv.text = "Save ${formatInr(save)}"
                lifetimeUi.savingsTv.visibility = View.VISIBLE
            } else {
                lifetimeUi.origPriceTv.visibility = View.GONE
                lifetimeUi.discountBadgeTv.visibility = View.GONE
                lifetimeUi.savingsTv.visibility = View.GONE
            }
            paintSelection()
        }

        applyRemoteOfferUi(planCfg)

        ProManager.fetchRemoteConfigAsync(activity) { fresh ->
            if (!activity.isFinishing && !activity.isDestroyed) {
                applyRemoteOfferUi(fresh)
            }
        }

        ctaBtn.setOnClickListener {
            val url = when (selectedPlan) {
                "lifetime" -> planCfg.lifetimePaymentUrl
                "yearly" -> planCfg.yearlyPaymentUrl
                else -> planCfg.monthlyPaymentUrl
            }
            if (url.isBlank()) {
                Toast.makeText(
                    activity,
                    "Payment gateway link abhi set nahi hua hai. Worker /config update hote hi payment chalu ho jayega.",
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
        val portalLink = TextView(activity).apply {
            text = "Manage My Account / Devices (Gmail OTP)  ↗"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF38BDF8.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(2))
            setOnClickListener {
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MonetizationConfig.USER_PORTAL_URL)))
                } catch (_: Exception) {}
            }
        }
        restorePanel.addView(portalLink)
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
