package com.raj.rajplayer

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

object AdManager {
    private const val DOCK_TAG = "lp_ad_dock_v2"
    private val initPool = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    @Volatile private var initStarted = false
    @Volatile private var sdkReady = false
    @Volatile private var pendingInterstitial = false
    @Volatile private var exitCount = 0
    @Volatile private var lastInterstitialMs = 0L

    private var interstitialAd: InterstitialAd? = null
    private var loadingInterstitial = false
    private var rewardedAd: RewardedAd? = null
    private var loadingRewarded = false
    private var bannerViewRef = WeakReference<AdView?>(null)
    private var dockRef = WeakReference<LinearLayout?>(null)

    fun init(ctx: Context) {
        AppSecurity.enforce(ctx)
        val app = ctx.applicationContext
        ProManager.refreshLicenseIfDueAsync(app)
        if (initStarted) return
        initStarted = true
        initPool.execute {
            try {
                MobileAds.initialize(app) {
                    sdkReady = true
                    ui.post {
                        if (!ProManager.isAdFree(app)) {
                            preloadInterstitial(app)
                            preloadRewarded(app)
                        }
                    }
                }
            } catch (_: Throwable) {
                initStarted = false
            }
        }
    }

    fun attachBanner(activity: Activity, container: FrameLayout) {
        AppSecurity.enforce(activity)
        val app = activity.applicationContext
        if (!initStarted) init(app)

        AdBlockGuard.bind(activity) {
            ui.post {
                refreshDock(activity)
                if (!ProManager.isAdFree(activity) && sdkReady) {
                    bannerViewRef.get()?.loadAd(AdRequest.Builder().build())
                    if (interstitialAd == null) preloadInterstitial(app)
                    if (rewardedAd == null) preloadRewarded(app)
                }
            }
        }
        AdBlockGuard.checkAndEnforce(activity)

        container.findViewWithTag<View>(DOCK_TAG)?.let { old ->
            try { bannerViewRef.get()?.destroy() } catch (_: Exception) {}
            container.removeView(old)
        }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val dock = LinearLayout(activity).apply {
            tag = DOCK_TAG
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(0xEB0B0F16.toInt())
        }

        val strip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        fun pill(label: String, strokeColor: Int, bgColor: Int, textColor: Int, onTap: () -> Unit) = TextView(activity).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(bgColor)
                setStroke(dp(1), strokeColor)
            }
            setOnClickListener { onTap() }
        }
        strip.addView(pill("👑 Go Pro (Ad-Free)", 0xFFFFC107.toInt(), 0xFF2B210E.toInt(), 0xFFFFDF73.toInt()) {
            openPaywall(activity)
        })
        strip.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        strip.addView(pill("▶ 1h Free Ad", 0xFF10B981.toInt(), 0xFF0E2B21.toInt(), 0xFFA7F3D0.toInt()) {
            showRewarded(activity, onEarned = {
                Toast.makeText(activity, "60 min Ad-Free unlocked!", Toast.LENGTH_LONG).show()
                refreshDock(activity)
            }, onUnavailable = { msg ->
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            })
        })
        dock.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val adView = AdView(activity).apply {
            setAdSize(AdSize.BANNER)
            adUnitId = MonetizationConfig.ADMOB_BANNER_ID
            adListener = object : AdListener() {
                override fun onAdLoaded() {
                    AdBlockGuard.reportAdLoaded()
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    AdBlockGuard.reportAdFailed(error.code)
                }
            }
        }
        dock.addView(adView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val dockLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        container.addView(dock, dockLp)
        dockRef = WeakReference(dock)
        bannerViewRef = WeakReference(adView)

        if (ProManager.isAdFree(activity)) {
            dock.visibility = View.GONE
        } else {
            dock.visibility = View.VISIBLE
            try { adView.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {}
        }
    }

    private fun refreshDock(activity: Activity) {
        val dock = dockRef.get() ?: return
        if (ProManager.isAdFree(activity)) {
            dock.visibility = View.GONE
            AdBlockGuard.dismissDialog()
            try { bannerViewRef.get()?.pause() } catch (_: Exception) {}
        } else {
            dock.visibility = View.VISIBLE
            try { bannerViewRef.get()?.resume() } catch (_: Exception) {}
        }
    }

    fun openPaywall(activity: Activity) {
        PaywallDialog.show(activity) {
            refreshDock(activity)
        }
    }

    fun markVideoExited() {
        exitCount++
        pendingInterstitial = true
    }

    fun showPendingInterstitial(activity: Activity) {
        AppSecurity.enforce(activity)
        refreshDock(activity)
        if (ProManager.isAdFree(activity)) {
            pendingInterstitial = false
            return
        }
        AdBlockGuard.checkAndEnforce(activity)

        if (!pendingInterstitial) return
        pendingInterstitial = false

        val now = SystemClock.elapsedRealtime()
        if (exitCount < MonetizationConfig.INTERSTITIAL_MIN_EXITS) return
        if (lastInterstitialMs > 0L && now - lastInterstitialMs < MonetizationConfig.INTERSTITIAL_COOLDOWN_MS) return
        if (AdBlockGuard.isBlocked()) return

        val ad = interstitialAd
        if (ad == null) {
            if (sdkReady) preloadInterstitial(activity.applicationContext)
            return
        }
        interstitialAd = null
        exitCount = 0
        lastInterstitialMs = now
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                preloadInterstitial(activity.applicationContext)
            }
            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                preloadInterstitial(activity.applicationContext)
            }
        }
        try {
            ad.show(activity)
        } catch (_: Exception) {
            preloadInterstitial(activity.applicationContext)
        }
    }

    private fun preloadInterstitial(appCtx: Context) {
        if (loadingInterstitial || interstitialAd != null || ProManager.isAdFree(appCtx)) return
        loadingInterstitial = true
        try {
            InterstitialAd.load(
                appCtx,
                MonetizationConfig.ADMOB_INTERSTITIAL_ID,
                AdRequest.Builder().build(),
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        loadingInterstitial = false
                        interstitialAd = ad
                        AdBlockGuard.reportAdLoaded()
                    }
                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        loadingInterstitial = false
                        interstitialAd = null
                        AdBlockGuard.reportAdFailed(loadAdError.code)
                    }
                }
            )
        } catch (_: Throwable) {
            loadingInterstitial = false
        }
    }

    private fun preloadRewarded(appCtx: Context) {
        if (loadingRewarded || rewardedAd != null || ProManager.isAdFree(appCtx)) return
        loadingRewarded = true
        try {
            RewardedAd.load(
                appCtx,
                MonetizationConfig.ADMOB_REWARDED_ID,
                AdRequest.Builder().build(),
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        loadingRewarded = false
                        rewardedAd = ad
                        AdBlockGuard.reportAdLoaded()
                    }
                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        loadingRewarded = false
                        rewardedAd = null
                        AdBlockGuard.reportAdFailed(loadAdError.code)
                    }
                }
            )
        } catch (_: Throwable) {
            loadingRewarded = false
        }
    }

    fun showRewarded(
        activity: Activity,
        onEarned: () -> Unit,
        onUnavailable: ((String) -> Unit)? = null
    ) {
        AppSecurity.enforce(activity)
        if (activity.isFinishing || activity.isDestroyed) return
        if (AdBlockGuard.isBlocked()) {
            AdBlockGuard.checkAndEnforce(activity)
            onUnavailable?.invoke("Private DNS / Ad-Blocker band karein tabhi rewarded ad chalega.")
            return
        }
        val ready = rewardedAd
        if (ready != null) {
            rewardedAd = null
            presentRewarded(activity, ready, onEarned, onUnavailable)
            return
        }
        Toast.makeText(activity, "Rewarded ad load ho raha hai...", Toast.LENGTH_SHORT).show()
        try {
            RewardedAd.load(
                activity.applicationContext,
                MonetizationConfig.ADMOB_REWARDED_ID,
                AdRequest.Builder().build(),
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        AdBlockGuard.reportAdLoaded()
                        if (activity.isFinishing || activity.isDestroyed) {
                            rewardedAd = ad
                            return
                        }
                        presentRewarded(activity, ad, onEarned, onUnavailable)
                    }
                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        AdBlockGuard.reportAdFailed(loadAdError.code)
                        onUnavailable?.invoke("Ad load nahi ho paya (internet/DNS check karein).")
                    }
                }
            )
        } catch (_: Throwable) {
            onUnavailable?.invoke("Ad load error.")
        }
    }

    private fun presentRewarded(
        activity: Activity,
        ad: RewardedAd,
        onEarned: () -> Unit,
        onUnavailable: ((String) -> Unit)?
    ) {
        var rewardGranted = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                preloadRewarded(activity.applicationContext)
                if (rewardGranted) {
                    refreshDock(activity)
                    onEarned()
                }
            }
            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                preloadRewarded(activity.applicationContext)
                if (!rewardGranted) {
                    onUnavailable?.invoke("Rewarded ad show nahi ho paya.")
                }
            }
        }
        try {
            ad.show(activity, OnUserEarnedRewardListener {
                if (!rewardGranted) {
                    AppSecurity.enforce(activity)
                    rewardGranted = true
                    ProManager.grantRewardedAdFree(activity, MonetizationConfig.REWARD_AD_FREE_MINUTES)
                }
            })
        } catch (_: Exception) {
            preloadRewarded(activity.applicationContext)
            onUnavailable?.invoke("Ad open nahi ho paya.")
        }
    }
}
