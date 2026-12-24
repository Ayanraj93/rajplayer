package com.raj.rajplayer

// Single config file: jab real AdMob IDs, Razorpay/Cashfree link aur Cloudflare/Supabase URL milen,
// sirf is ek file (aur AndroidManifest.xml ke APPLICATION_ID) ko update kar dena.
object MonetizationConfig {
    // Official Google AdMob TEST IDs (safe for testing before publishing)
    const val ADMOB_APP_OPEN_ID = "ca-app-pub-3940256099942544/9257395921"
    const val ADMOB_BANNER_ID = "ca-app-pub-3940256099942544/6300978111"
    const val ADMOB_INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712"
    const val ADMOB_REWARDED_ID = "ca-app-pub-3940256099942544/5224354917"

    // Plans
    const val MONTHLY_PLAN_LABEL = "Monthly Pro"
    const val MONTHLY_PRICE_AMOUNT = "₹99"
    const val MONTHLY_PRICE_UNIT = "/ month"
    const val MONTHLY_PRICE_LABEL = "₹99 / month"

    const val LIFETIME_PLAN_LABEL = "Lifetime Pro"
    const val LIFETIME_PRICE_AMOUNT = "₹3999"
    const val LIFETIME_PRICE_UNIT = "one-time"
    const val LIFETIME_PRICE_LABEL = "₹3999 one-time"

    // External payment links (Razorpay / Cashfree) - KYC approve hone par yahan paste karein
    const val MONTHLY_PAYMENT_URL = ""
    const val LIFETIME_PAYMENT_URL = ""

    // HTTPS license verification & dynamic pricing endpoints (Cloudflare Workers)
    const val LICENSE_VERIFY_URL = "https://lucky-night-2560.singhjiwanraj123456.workers.dev/verify-license"
    const val REMOTE_CONFIG_URL = "https://lucky-night-2560.singhjiwanraj123456.workers.dev/config"

    // Smart Ad Pacing & Earning Rules (AdMob Policy-Safe)
    const val FREE_FIRST_LAUNCHES = 1                   // 1st install open = 0 ads; 2nd open onwards = ads ON
    const val APP_OPEN_COOLDOWN_MS = 180_000L           // 3 min cooldown between App Open ads
    const val MIDROLL_WATCH_INTERVAL_MS = 7L * 60_000L  // 7 min watch-time break (change to 5L or 10L anytime)
    const val LONG_VIDEO_DURATION_MS = 10L * 60_000L    // 10+ min = long video / movie
    const val LONG_VIDEO_MIN_WATCH_MS = 60_000L         // Watched >= 1 min -> immediate exit ad
    const val LONG_VIDEO_EXIT_COOLDOWN_MS = 45_000L     // Min 45s gap after mid-roll before exit ad
    const val INTERSTITIAL_MIN_EXITS = 2                // Short videos: show every 2 exits
    const val INTERSTITIAL_COOLDOWN_MS = 90_000L        // 90s cooldown for short video exits
    const val REWARD_AD_FREE_MINUTES = 60               // 1 Rewarded Ad = 60 min ad-free
    const val LICENSE_RECHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
}
