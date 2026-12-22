package com.raj.rajplayer

// Single config file: jab real AdMob IDs, Razorpay/Cashfree link aur Cloudflare/Supabase URL milen,
// sirf is ek file (aur AndroidManifest.xml ke APPLICATION_ID) ko update kar dena.
object MonetizationConfig {
    // Official Google AdMob TEST IDs (safe for testing before publishing)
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

    // HTTPS license verification endpoint (Cloudflare Workers / Supabase)
    // POST JSON: { "licenseKey": "...", "deviceId": "...", "packageName": "...", "apkSha256": "..." }
    // Response JSON: { "valid": true, "plan": "monthly"|"lifetime", "expiresAtMs": 0, "message": "..." }
    const val LICENSE_VERIFY_URL = ""

    // Ad timing & reward rules
    const val REWARD_AD_FREE_MINUTES = 60
    const val INTERSTITIAL_MIN_EXITS = 2
    const val INTERSTITIAL_COOLDOWN_MS = 90_000L
    const val LICENSE_RECHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
}
