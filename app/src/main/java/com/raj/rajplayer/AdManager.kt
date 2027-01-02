package com.raj.rajplayer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

object AdManager {
    private const val DOCK_TAG = "lp_ad_dock_v3"
    private const val PAUSE_TAG = "lp_pause_ad_v1"
    private const val PLAYER_TOP_TAG = "lp_player_top_ad_v1"
    private const val PREF_AD_STATE = "lp_ad_state_v1"
    private const val KEY_LAUNCH_COUNT = "launch_count"

    private val initPool = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    @Volatile private var initStarted = false
    @Volatile private var sdkReady = false
    @Volatile private var lifecycleInstalled = false
    @Volatile private var mainSessionActive = false
    @Volatile private var sessionLaunchCount = 0
    @Volatile private var firstSessionStartedMs = 0L

    // App Open Ad state
    private var appOpenAd: AppOpenAd? = null
    private var appOpenLoadedMs = 0L
    private var loadingAppOpen = false
    private var lastAppOpenShownMs = 0L
    private var pendingColdAppOpen = false
    private var coldOpenDeadlineMs = 0L
    private var startedActivityCount = 0
    private var backgroundedAtMs = 0L
    private var currentActivityRef = WeakReference<Activity?>(null)

    // Interstitial & Rewarded state
    @Volatile private var pendingInterstitial = false
    @Volatile private var forceLongVideoExitAd = false
    @Volatile private var exitCount = 0
    @Volatile private var lastInterstitialMs = 0L
    private var interstitialAd: InterstitialAd? = null
    private var loadingInterstitial = false
    private var rewardedAd: RewardedAd? = null
    private var loadingRewarded = false

    // Home Banner Dock state
    private var bannerViewRef = WeakReference<AdView?>(null)
    private var dockRef = WeakReference<LinearLayout?>(null)
    private var containerRef = WeakReference<FrameLayout?>(null)
    private var bannerLoadedOnce = false
    private var bannerLoadedSuccess = false
    private var bannerRetryScheduled = false
    private var lastBannerLoadAttemptMs = 0L
    private var appOpenRetryCount = 0
    private var interstitialRetryCount = 0

    // Player Watch-Time Mid-Roll & Pause Banner state
    private var lastTickElapsedMs = 0L
    private var totalWatchMs = 0L
    private var midrollWatchMs = 0L
    private var currentVideoDurationMs = 0L
    private var midrollCountdownActive = false
    private var midrollShowing = false
    private var pausedSinceMs = 0L
    private var pauseBannerDismissed = false
    private var pauseBannerWrapRef = WeakReference<FrameLayout?>(null)
    private var pauseAdViewRef = WeakReference<AdView?>(null)
    private var portraitTopBannerWrapRef = WeakReference<FrameLayout?>(null)
    private var portraitTopAdViewRef = WeakReference<AdView?>(null)
    private var portraitTopBannerLoaded = false
    private var portraitTopWantVisible = false
    private var lastPortraitTopLoadAttemptMs = 0L

    private fun statePrefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF_AD_STATE, Context.MODE_PRIVATE)

    fun isAdsSessionActive(ctx: Context): Boolean {
        val count = if (sessionLaunchCount > 0) sessionLaunchCount
        else statePrefs(ctx).getInt(KEY_LAUNCH_COUNT, 0)
        return count > MonetizationConfig.FREE_FIRST_LAUNCHES
    }

    private fun canShowAdsNow(ctx: Context): Boolean =
        isAdsSessionActive(ctx) && !ProManager.isAdFree(ctx)

    fun init(ctx: Context) {
        AppSecurity.enforce(ctx)
        val app = ctx.applicationContext
        ProManager.refreshLicenseIfDueAsync(app)
        installLifecycle(app)

        if (!mainSessionActive) {
            mainSessionActive = true
            val sp = statePrefs(app)
            val nextCount = sp.getInt(KEY_LAUNCH_COUNT, 0) + 1
            sp.edit().putInt(KEY_LAUNCH_COUNT, nextCount).apply()
            sessionLaunchCount = nextCount
            if (nextCount == 1) {
                firstSessionStartedMs = SystemClock.elapsedRealtime()
            } else if (!ProManager.isAdFree(app)) {
                pendingColdAppOpen = true
                coldOpenDeadlineMs = SystemClock.elapsedRealtime() + 10_000L
            }
        }

        if (!canShowAdsNow(app)) return
        startSdkIfNeeded(app)
    }

    private fun startSdkIfNeeded(app: Context) {
        if (initStarted || !canShowAdsNow(app)) return
        initStarted = true
        initPool.execute {
            try {
                MobileAds.initialize(app) {
                    sdkReady = true
                    ui.post {
                        if (canShowAdsNow(app)) {
                            preloadAppOpen(app)
                            preloadInterstitial(app)
                            preloadRewarded(app)
                            if (!bannerLoadedOnce) {
                                bannerLoadedOnce = true
                                try { bannerViewRef.get()?.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {}
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                initStarted = false
            }
        }
    }

    private fun installLifecycle(appCtx: Context) {
        if (lifecycleInstalled) return
        val app = appCtx as? Application ?: return
        lifecycleInstalled = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityStarted(activity: Activity) {
                currentActivityRef = WeakReference(activity)
                val wasBackground = (startedActivityCount == 0 && backgroundedAtMs > 0L)
                startedActivityCount++
                if (wasBackground) {
                    val now = SystemClock.elapsedRealtime()
                    val awayMs = now - backgroundedAtMs
                    backgroundedAtMs = 0L
                    // Returning from background after >= 10s (ignores quick permission prompts on 1st launch)
                    if (sessionLaunchCount <= MonetizationConfig.FREE_FIRST_LAUNCHES) {
                        val usedEnough = firstSessionStartedMs > 0L && (now - firstSessionStartedMs) >= 25_000L
                        if (awayMs >= 10_000L && usedEnough) {
                            val sp = statePrefs(app)
                            val nextCount = MonetizationConfig.FREE_FIRST_LAUNCHES + 1
                            sp.edit().putInt(KEY_LAUNCH_COUNT, nextCount).apply()
                            sessionLaunchCount = nextCount
                            if (canShowAdsNow(app)) {
                                startSdkIfNeeded(app)
                                if (sdkReady) {
                                    preloadAppOpen(app)
                                    preloadInterstitial(app)
                                    preloadRewarded(app)
                                }
                            }
                            if (activity is MainActivity) {
                                ui.post {
                                    if (dockRef.get() == null) {
                                        containerRef.get()?.let { attachBanner(activity, it) }
                                    } else {
                                        refreshDock(activity)
                                    }
                                }
                            }
                        }
                    } else if (awayMs >= 10_000L && activity is MainActivity) {
                        ui.postDelayed({ maybeShowAppOpen(activity) }, 250L)
                    }
                }
            }

            override fun onActivityResumed(activity: Activity) {
                currentActivityRef = WeakReference(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (activity is PlayerActivity) {
                    lastTickElapsedMs = 0L
                    hidePauseBanner()
                }
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                if (startedActivityCount == 0) {
                    backgroundedAtMs = SystemClock.elapsedRealtime()
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {
                if (activity is MainActivity && !activity.isChangingConfigurations) {
                    mainSessionActive = false
                }
            }
        })
    }

    private fun adaptiveBannerSize(activity: Activity): AdSize {
        return try {
            val dm = activity.resources.displayMetrics
            val widthDp = (dm.widthPixels / dm.density).toInt().coerceAtLeast(320)
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp)
        } catch (_: Throwable) {
            AdSize.BANNER
        }
    }

    fun attachBanner(activity: Activity, container: FrameLayout) {
        AppSecurity.enforce(activity)
        try {
            attachBannerInternal(activity, container)
        } catch (_: Throwable) {}
    }

    private fun attachBannerInternal(activity: Activity, container: FrameLayout) {
        containerRef = WeakReference(container)
        val app = activity.applicationContext
        if (!mainSessionActive) init(app)
        if (!canShowAdsNow(activity)) {
            // 1st install open or Pro: keep UI 100% clean, do not instantiate AdView or MobileAds
            container.findViewWithTag<View>(DOCK_TAG)?.let { old ->
                try { bannerViewRef.get()?.destroy() } catch (_: Throwable) {}
                container.removeView(old)
            }
            bannerLoadedOnce = false
            return
        }
        startSdkIfNeeded(app)

        AdBlockGuard.bind(activity) {
            ui.post {
                try {
                    refreshDock(activity)
                    if (canShowAdsNow(activity) && sdkReady) {
                        bannerLoadedOnce = true
                        bannerViewRef.get()?.loadAd(AdRequest.Builder().build())
                        if (appOpenAd == null) preloadAppOpen(app)
                        if (interstitialAd == null) preloadInterstitial(app)
                        if (rewardedAd == null) preloadRewarded(app)
                    }
                } catch (_: Throwable) {}
            }
        }
        AdBlockGuard.checkAndEnforce(activity)

        container.findViewWithTag<View>(DOCK_TAG)?.let { old ->
            try { bannerViewRef.get()?.destroy() } catch (_: Throwable) {}
            container.removeView(old)
        }
        bannerLoadedOnce = false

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
            setAdSize(adaptiveBannerSize(activity))
            adUnitId = MonetizationConfig.ADMOB_BANNER_ID
            adListener = object : AdListener() {
                override fun onAdLoaded() {
                    bannerLoadedSuccess = true
                    bannerRetryScheduled = false
                    AdBlockGuard.reportAdLoaded()
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    bannerLoadedSuccess = false
                    AdBlockGuard.reportAdFailed(error.code)
                    scheduleBannerRetry(activity)
                }
            }
        }
        dock.addView(adView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val dockLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        container.addView(dock, dockLp)
        dockRef = WeakReference(dock)
        bannerViewRef = WeakReference(adView)

        refreshDock(activity)
    }

    private fun scheduleBannerRetry(activity: Activity) {
        if (bannerRetryScheduled || bannerLoadedSuccess) return
        bannerRetryScheduled = true
        val actRef = WeakReference(activity)
        ui.postDelayed({
            bannerRetryScheduled = false
            val act = actRef.get() ?: return@postDelayed
            if (act.isFinishing || act.isDestroyed || bannerLoadedSuccess || !canShowAdsNow(act)) return@postDelayed
            val av = bannerViewRef.get() ?: return@postDelayed
            lastBannerLoadAttemptMs = SystemClock.elapsedRealtime()
            try { av.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {}
        }, 45_000L)
    }

    private fun refreshDock(activity: Activity) {
        val dock = dockRef.get()
        if (dock == null) {
            if (canShowAdsNow(activity)) {
                containerRef.get()?.let { attachBanner(activity, it) }
            }
            return
        }
        if (!canShowAdsNow(activity)) {
            dock.visibility = View.GONE
            AdBlockGuard.dismissDialog()
            try { bannerViewRef.get()?.pause() } catch (_: Exception) {}
        } else {
            dock.visibility = View.VISIBLE
            try {
                bannerViewRef.get()?.resume()
                val now = SystemClock.elapsedRealtime()
                if (!bannerLoadedOnce || (!bannerLoadedSuccess && now - lastBannerLoadAttemptMs >= 30_000L)) {
                    bannerLoadedOnce = true
                    lastBannerLoadAttemptMs = now
                    bannerViewRef.get()?.loadAd(AdRequest.Builder().build())
                }
            } catch (_: Throwable) {}
        }
    }

    fun openPaywall(activity: Activity) {
        PaywallDialog.show(activity) {
            refreshDock(activity)
            if (ProManager.isPaidPro(activity) && activity is MainActivity && !activity.isFinishing) {
                activity.recreate()
            }
        }
    }

    // ---------- App Open Ad (2nd+ Launch & Background Return) ----------
    private fun preloadAppOpen(appCtx: Context) {
        if (loadingAppOpen || !canShowAdsNow(appCtx)) return
        val now = SystemClock.elapsedRealtime()
        if (appOpenAd != null && now - appOpenLoadedMs < 3L * 60L * 60_000L) return
        loadingAppOpen = true
        try {
            AppOpenAd.load(
                appCtx,
                MonetizationConfig.ADMOB_APP_OPEN_ID,
                AdRequest.Builder().build(),
                object : AppOpenAd.AppOpenAdLoadCallback() {
                    override fun onAdLoaded(ad: AppOpenAd) {
                        loadingAppOpen = false
                        appOpenRetryCount = 0
                        appOpenAd = ad
                        appOpenLoadedMs = SystemClock.elapsedRealtime()
                        AdBlockGuard.reportAdLoaded()
                        if (pendingColdAppOpen && SystemClock.elapsedRealtime() <= coldOpenDeadlineMs) {
                            val act = currentActivityRef.get()
                            if (act is MainActivity && !act.isFinishing && !act.isDestroyed) {
                                pendingColdAppOpen = false
                                if (LaunchSplashOverlay.isShowing) {
                                    LaunchSplashOverlay.runAfterDismiss {
                                        val cur = currentActivityRef.get()
                                        if (cur is MainActivity && !cur.isFinishing && !cur.isDestroyed) {
                                            ui.postDelayed({ maybeShowAppOpen(cur) }, 220L)
                                        }
                                    }
                                } else {
                                    maybeShowAppOpen(act)
                                }
                            }
                        } else {
                            pendingColdAppOpen = false
                        }
                    }
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        loadingAppOpen = false
                        appOpenAd = null
                        pendingColdAppOpen = false
                        AdBlockGuard.reportAdFailed(error.code)
                        if (appOpenRetryCount < 3 && canShowAdsNow(appCtx)) {
                            appOpenRetryCount++
                            ui.postDelayed({ preloadAppOpen(appCtx) }, 60_000L)
                        }
                    }
                }
            )
        } catch (_: Throwable) {
            loadingAppOpen = false
        }
    }

    private fun maybeShowAppOpen(activity: Activity) {
        if (activity !is MainActivity || activity.isFinishing || activity.isDestroyed) return
        if (!canShowAdsNow(activity) || AdBlockGuard.isBlocked()) return
        val now = SystemClock.elapsedRealtime()
        if (lastAppOpenShownMs > 0L && now - lastAppOpenShownMs < MonetizationConfig.APP_OPEN_COOLDOWN_MS) return
        val ad = appOpenAd
        if (ad == null || now - appOpenLoadedMs >= 3L * 60L * 60_000L) {
            appOpenAd = null
            preloadAppOpen(activity.applicationContext)
            return
        }
        appOpenAd = null
        lastAppOpenShownMs = now
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                preloadAppOpen(activity.applicationContext)
            }
            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                preloadAppOpen(activity.applicationContext)
            }
        }
        try {
            ad.show(activity)
        } catch (_: Exception) {
            preloadAppOpen(activity.applicationContext)
        }
    }

    // ---------- Player Watch-Time Mid-Roll + Pause Banner + Movie Exit ----------
    fun onPlayerTick(
        activity: Activity,
        isPlaying: Boolean,
        isAudioMode: Boolean,
        isPip: Boolean,
        videoDurationMs: Long,
        pauseAction: () -> Unit,
        resumeAction: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (videoDurationMs > 0L) currentVideoDurationMs = videoDurationMs
        if (!canShowAdsNow(activity)) {
            hidePauseBanner()
            hidePortraitTopBanner()
            return
        }
        if (isAudioMode || isPip) {
            lastTickElapsedMs = 0L
            pausedSinceMs = 0L
            hidePauseBanner()
            hidePortraitTopBanner()
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (isPlaying) {
            pausedSinceMs = 0L
            pauseBannerDismissed = false
            hidePauseBanner()

            if (lastTickElapsedMs > 0L && !midrollShowing) {
                val delta = (now - lastTickElapsedMs).coerceIn(0L, 2000L)
                totalWatchMs += delta
                midrollWatchMs += delta
            }
            lastTickElapsedMs = now

            // Mid-roll ads disabled during active playback; only preload for pause/exit
            if (totalWatchMs >= 30_000L && interstitialAd == null && sdkReady) {
                preloadInterstitial(activity.applicationContext)
            }
        } else {
            lastTickElapsedMs = 0L
            if (!midrollShowing && !pauseBannerDismissed) {
                if (pausedSinceMs == 0L) {
                    pausedSinceMs = now
                } else if (now - pausedSinceMs >= 1200L) {
                    showPauseBanner(activity)
                }
            }
        }
    }

    private fun showPauseBanner(activity: Activity) {
        if (!canShowAdsNow(activity) || AdBlockGuard.isBlocked() || midrollShowing) return
        if (isPortraitTopBannerShowing()) {
            hidePauseBanner()
            return
        }
        val existing = pauseBannerWrapRef.get()
        if (existing != null && existing.parent != null) {
            if (existing.visibility != View.VISIBLE) {
                existing.visibility = View.VISIBLE
                try { pauseAdViewRef.get()?.resume() } catch (_: Exception) {}
            }
            return
        }
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        content.findViewWithTag<View>(PAUSE_TAG)?.let { content.removeView(it) }

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val wrap = FrameLayout(activity).apply {
            tag = PAUSE_TAG
            setPadding(dp(6), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0xDD0B0F16.toInt())
                setStroke(dp(1), 0x44FFFFFF)
            }
        }
        val adView = AdView(activity).apply {
            setAdSize(AdSize.BANNER)
            adUnitId = MonetizationConfig.ADMOB_BANNER_ID
            adListener = object : AdListener() {
                override fun onAdLoaded() { AdBlockGuard.reportAdLoaded() }
                override fun onAdFailedToLoad(error: LoadAdError) { AdBlockGuard.reportAdFailed(error.code) }
            }
        }
        wrap.addView(adView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val closeBtn = TextView(activity).apply {
            text = "✕"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC1E293B.toInt())
            }
            setOnClickListener {
                pauseBannerDismissed = true
                hidePauseBanner()
            }
        }
        wrap.addView(closeBtn, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END))

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dp(56)
        }
        content.addView(wrap, lp)
        pauseBannerWrapRef = WeakReference(wrap)
        pauseAdViewRef = WeakReference(adView)
        try { adView.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {}
    }

    private fun hidePauseBanner() {
        val wrap = pauseBannerWrapRef.get() ?: return
        if (wrap.visibility != View.GONE) {
            wrap.visibility = View.GONE
            try { pauseAdViewRef.get()?.pause() } catch (_: Exception) {}
        }
    }

    private fun destroyPauseBanner() {
        try {
            pauseAdViewRef.get()?.destroy()
            val wrap = pauseBannerWrapRef.get()
            (wrap?.parent as? ViewGroup)?.removeView(wrap)
        } catch (_: Exception) {}
        pauseAdViewRef = WeakReference(null)
        pauseBannerWrapRef = WeakReference(null)
    }

    private fun isPortraitTopBannerShowing(): Boolean {
        val wrap = portraitTopBannerWrapRef.get() ?: return false
        return portraitTopWantVisible && portraitTopBannerLoaded &&
            wrap.parent != null && wrap.visibility == View.VISIBLE
    }

    fun syncPortraitTopBanner(activity: Activity, show: Boolean, topMarginPx: Int) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!show || !canShowAdsNow(activity) || AdBlockGuard.isBlocked() || midrollShowing) {
            hidePortraitTopBanner()
            return
        }
        portraitTopWantVisible = true
        hidePauseBanner()

        val existing = portraitTopBannerWrapRef.get()
        if (existing != null && existing.parent != null && existing.context === activity) {
            val lp = existing.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && lp.topMargin != topMarginPx) {
                lp.topMargin = topMarginPx
                existing.layoutParams = lp
            }
            if (portraitTopBannerLoaded) {
                if (existing.visibility != View.VISIBLE) {
                    existing.visibility = View.VISIBLE
                    try { portraitTopAdViewRef.get()?.resume() } catch (_: Exception) {}
                }
            } else {
                val now = SystemClock.elapsedRealtime()
                if (now - lastPortraitTopLoadAttemptMs >= 60_000L) {
                    lastPortraitTopLoadAttemptMs = now
                    try { portraitTopAdViewRef.get()?.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {}
                }
            }
            return
        }

        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        destroyPortraitTopBanner()
        content.findViewWithTag<View>(PLAYER_TOP_TAG)?.let { content.removeView(it) }
        portraitTopWantVisible = true
        portraitTopBannerLoaded = false

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val wrap = FrameLayout(activity).apply {
            tag = PLAYER_TOP_TAG
            visibility = View.GONE
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(0xCC0B0F16.toInt())
                setStroke(dp(1), 0x33FFFFFF)
            }
        }
        val adView = AdView(activity).apply {
            setAdSize(AdSize.BANNER)
            adUnitId = MonetizationConfig.ADMOB_BANNER_ID
            adListener = object : AdListener() {
                override fun onAdLoaded() {
                    portraitTopBannerLoaded = true
                    AdBlockGuard.reportAdLoaded()
                    if (portraitTopWantVisible && canShowAdsNow(activity) && !midrollShowing &&
                        !activity.isFinishing && !activity.isDestroyed
                    ) {
                        hidePauseBanner()
                        wrap.visibility = View.VISIBLE
                        try { resume() } catch (_: Exception) {}
                    } else {
                        wrap.visibility = View.GONE
                        try { pause() } catch (_: Exception) {}
                    }
                }
                override fun onAdFailedToLoad(error: LoadAdError) {
                    portraitTopBannerLoaded = false
                    wrap.visibility = View.GONE
                    AdBlockGuard.reportAdFailed(error.code)
                }
            }
        }
        wrap.addView(
            adView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = topMarginPx
        }
        content.addView(wrap, lp)
        portraitTopBannerWrapRef = WeakReference(wrap)
        portraitTopAdViewRef = WeakReference(adView)
        lastPortraitTopLoadAttemptMs = SystemClock.elapsedRealtime()
        try { adView.loadAd(AdRequest.Builder().build()) } catch (_: Throwable) {}
    }

    fun pausePortraitTopBanner() {
        try { portraitTopAdViewRef.get()?.pause() } catch (_: Exception) {}
    }

    private fun hidePortraitTopBanner() {
        portraitTopWantVisible = false
        val wrap = portraitTopBannerWrapRef.get() ?: return
        if (wrap.visibility != View.GONE) {
            wrap.visibility = View.GONE
        }
        try { portraitTopAdViewRef.get()?.pause() } catch (_: Exception) {}
    }

    private fun destroyPortraitTopBanner() {
        portraitTopWantVisible = false
        portraitTopBannerLoaded = false
        lastPortraitTopLoadAttemptMs = 0L
        try {
            portraitTopAdViewRef.get()?.destroy()
            val wrap = portraitTopBannerWrapRef.get()
            (wrap?.parent as? ViewGroup)?.removeView(wrap)
        } catch (_: Exception) {}
        portraitTopAdViewRef = WeakReference(null)
        portraitTopBannerWrapRef = WeakReference(null)
    }

    fun markVideoExited() {
        exitCount++
        pendingInterstitial = true
        val watchedLongMovie = currentVideoDurationMs >= MonetizationConfig.LONG_VIDEO_DURATION_MS &&
            totalWatchMs >= MonetizationConfig.LONG_VIDEO_MIN_WATCH_MS
        if (watchedLongMovie) {
            forceLongVideoExitAd = true
        }
        lastTickElapsedMs = 0L
        totalWatchMs = 0L
        midrollWatchMs = 0L
        currentVideoDurationMs = 0L
        midrollCountdownActive = false
        midrollShowing = false
        pausedSinceMs = 0L
        pauseBannerDismissed = false
        destroyPauseBanner()
        destroyPortraitTopBanner()
    }

    fun showPendingInterstitial(activity: Activity) {
        AppSecurity.enforce(activity)
        refreshDock(activity)
        if (!canShowAdsNow(activity)) {
            pendingInterstitial = false
            forceLongVideoExitAd = false
            return
        }
        AdBlockGuard.checkAndEnforce(activity)

        if (!pendingInterstitial) return
        pendingInterstitial = false
        val isLongExit = forceLongVideoExitAd
        forceLongVideoExitAd = false

        val now = SystemClock.elapsedRealtime()
        if (isLongExit) {
            if (lastInterstitialMs > 0L && now - lastInterstitialMs < MonetizationConfig.LONG_VIDEO_EXIT_COOLDOWN_MS) return
        } else {
            if (exitCount < MonetizationConfig.INTERSTITIAL_MIN_EXITS) return
            if (lastInterstitialMs > 0L && now - lastInterstitialMs < MonetizationConfig.INTERSTITIAL_COOLDOWN_MS) return
        }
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
        if (loadingInterstitial || interstitialAd != null || !canShowAdsNow(appCtx)) return
        loadingInterstitial = true
        try {
            InterstitialAd.load(
                appCtx,
                MonetizationConfig.ADMOB_INTERSTITIAL_ID,
                AdRequest.Builder().build(),
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        loadingInterstitial = false
                        interstitialRetryCount = 0
                        interstitialAd = ad
                        AdBlockGuard.reportAdLoaded()
                    }
                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        loadingInterstitial = false
                        interstitialAd = null
                        AdBlockGuard.reportAdFailed(loadAdError.code)
                        if (interstitialRetryCount < 4 && canShowAdsNow(appCtx)) {
                            interstitialRetryCount++
                            ui.postDelayed({ preloadInterstitial(appCtx) }, 45_000L)
                        }
                    }
                }
            )
        } catch (_: Throwable) {
            loadingInterstitial = false
        }
    }

    private fun preloadRewarded(appCtx: Context) {
        if (loadingRewarded || rewardedAd != null || !canShowAdsNow(appCtx)) return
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
