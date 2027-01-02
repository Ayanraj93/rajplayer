package com.raj.rajplayer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object ProManager {
    private const val PREF_NAME = "lp_ent_v2"
    private const val KEY_PAID_B = "p_b"
    private const val KEY_PAID_M = "p_m"
    private const val KEY_RWD_B = "r_b"
    private const val KEY_RWD_M = "r_m"
    private const val KEY_CLK_B = "c_b"
    private const val KEY_CLK_M = "c_m"

    private val MASKED_SEED = intArrayOf(
        0x39, 0x72, 0x1F, 0xA4, 0x6B, 0xD2, 0x55, 0x8E,
        0xC1, 0x2A, 0x97, 0x4C, 0xE3, 0x18, 0x6F, 0xB0
    )

    private val pool = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val rng = SecureRandom()

    enum class Plan { FREE, REWARDED, MONTHLY, YEARLY, LIFETIME }

    data class Status(
        val plan: Plan,
        val expiresAtMs: Long,
        val label: String,
        val isAdFree: Boolean
    )

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun deviceId(ctx: Context): String = try {
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
    } catch (_: Exception) {
        "unknown"
    }

    private fun deviceModelName(): String {
        val m = (Build.MANUFACTURER ?: "").trim()
        val md = (Build.MODEL ?: "Android").trim()
        return if (m.isNotEmpty() && !md.startsWith(m, ignoreCase = true)) "$m $md" else md
    }

    private fun isOnline(ctx: Context): Boolean {
        return try {
            val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun randomNonceHex(): String {
        val b = ByteArray(16)
        rng.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun deriveKey(ctx: Context): ByteArray {
        val seed = ByteArray(MASKED_SEED.size) { i ->
            ((MASKED_SEED[i] xor ((0x4D + i * 17) and 0xFF)) and 0xFF).toByte()
        }
        val sig = AppSecurity.getApkSha256(ctx)
        val dev = deviceId(ctx)
        val material = "$dev|${ctx.packageName}|$sig|LP2".toByteArray(Charsets.UTF_8)
        val md = MessageDigest.getInstance("SHA-256")
        md.update(seed)
        return md.digest(material)
    }

    private fun hmac(ctx: Context, payloadB64: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(deriveKey(ctx), "HmacSHA256"))
        return Base64.encodeToString(mac.doFinal(payloadB64.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun writeSigned(ctx: Context, keyB: String, keyM: String, obj: JSONObject) {
        val b64 = Base64.encodeToString(obj.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val sig = hmac(ctx, b64)
        prefs(ctx).edit().putString(keyB, b64).putString(keyM, sig).apply()
    }

    private fun readSigned(ctx: Context, keyB: String, keyM: String): JSONObject? {
        return try {
            val sp = prefs(ctx)
            val b64 = sp.getString(keyB, null) ?: return null
            val sig = sp.getString(keyM, null) ?: return null
            val expected = hmac(ctx, b64)
            if (!MessageDigest.isEqual(sig.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))) {
                return null
            }
            JSONObject(String(Base64.decode(b64, Base64.NO_WRAP), Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun derInt(raw: ByteArray): ByteArray {
        var i = 0
        while (i < raw.size - 1 && raw[i] == 0.toByte()) i++
        val trimmed = raw.copyOfRange(i, raw.size)
        return if ((trimmed[0].toInt() and 0x80) != 0) byteArrayOf(0) + trimmed else trimmed
    }

    private fun p1363ToDer(sig64: ByteArray): ByteArray {
        val r = derInt(sig64.copyOfRange(0, 32))
        val s = derInt(sig64.copyOfRange(32, 64))
        val body = byteArrayOf(0x02, r.size.toByte()) + r + byteArrayOf(0x02, s.size.toByte()) + s
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    private fun verifyEcdsaLease(ctx: Context, token: String, nowWall: Long): JSONObject? {
        return try {
            if (!NativeSec.isReady()) return null
            val parts = token.split(".")
            if (parts.size != 3 || parts[0] != "ec1") return null
            val rawSig = Base64.decode(parts[2], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            if (rawSig.size != 64) return null
            val pubDer = Base64.decode(NativeSec.leasePubKeyB64(), Base64.DEFAULT)
            val pubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pubDer))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(pubKey)
            verifier.update(parts[1].toByteArray(Charsets.UTF_8))
            if (!verifier.verify(p1363ToDer(rawSig))) return null

            val payloadStr = String(
                Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP),
                Charsets.UTF_8
            )
            val payload = JSONObject(payloadStr)
            if (payload.optString("did", "") != deviceId(ctx)) return null
            if (payload.optLong("exp", 0L) <= nowWall) return null
            val boundSig = payload.optString("sig", "").lowercase()
            if (boundSig.isNotEmpty() && !boundSig.equals(AppSecurity.getApkSha256(ctx), ignoreCase = true)) {
                return null
            }
            payload
        } catch (_: Throwable) {
            null
        }
    }

    private fun checkAndUpdateMaxWall(ctx: Context, nowWall: Long): Boolean {
        val c = readSigned(ctx, KEY_CLK_B, KEY_CLK_M)
        val lastMax = c?.optLong("maxWall", 0L) ?: 0L
        if (lastMax > 0L && nowWall + 120_000L < lastMax) return false
        if (nowWall > lastMax + 30_000L || c == null) {
            writeSigned(ctx, KEY_CLK_B, KEY_CLK_M, JSONObject().put("maxWall", maxOf(nowWall, lastMax)))
        }
        return true
    }

    private fun clearPaid(ctx: Context) {
        prefs(ctx).edit().remove(KEY_PAID_B).remove(KEY_PAID_M).apply()
    }

    data class RemotePlanConfig(
        val monthlyPriceAmount: String,
        val lifetimePriceAmount: String,
        val monthlyPaymentUrl: String,
        val lifetimePaymentUrl: String,
        val yearlyPriceAmount: String = MonetizationConfig.YEARLY_PRICE_AMOUNT,
        val yearlyPaymentUrl: String = MonetizationConfig.YEARLY_PAYMENT_URL,
        val offerActive: Boolean = false,
        val offerTitle: String = "",
        val offerSubtitle: String = "",
        val offerBadge: String = "",
        val offerEndMs: Long = 0L,
        val baseMonthlyAmountInr: Int = 0,
        val baseYearlyAmountInr: Int = 0,
        val baseLifetimeAmountInr: Int = 0
    )

    fun getCachedPlanConfig(ctx: Context): RemotePlanConfig {
        val sp = ctx.applicationContext.getSharedPreferences("lp_remote_cfg_v1", Context.MODE_PRIVATE)
        val mAmt = sp.getString("m_amt", null)?.takeIf { it.isNotBlank() } ?: MonetizationConfig.MONTHLY_PRICE_AMOUNT
        val yAmt = sp.getString("y_amt", null)?.takeIf { it.isNotBlank() } ?: MonetizationConfig.YEARLY_PRICE_AMOUNT
        val lAmt = sp.getString("l_amt", null)?.takeIf { it.isNotBlank() } ?: MonetizationConfig.LIFETIME_PRICE_AMOUNT
        val mUrl = sp.getString("m_url", null)?.takeIf { it.isNotBlank() } ?: MonetizationConfig.MONTHLY_PAYMENT_URL
        val yUrl = sp.getString("y_url", null)?.takeIf { it.isNotBlank() } ?: MonetizationConfig.YEARLY_PAYMENT_URL
        val lUrl = sp.getString("l_url", null)?.takeIf { it.isNotBlank() } ?: MonetizationConfig.LIFETIME_PAYMENT_URL
        val endMs = sp.getLong("o_end", 0L)
        val stillValid = sp.getBoolean("o_act", false) && (endMs == 0L || System.currentTimeMillis() < endMs)
        val bm = sp.getInt("bm_inr", 0)
        val by = sp.getInt("by_inr", 0)
        val bl = sp.getInt("bl_inr", 0)
        return RemotePlanConfig(
            monthlyPriceAmount = if (stillValid) mAmt else (if (bm > 0) "₹$bm" else mAmt),
            lifetimePriceAmount = if (stillValid) lAmt else (if (bl > 0) "₹$bl" else lAmt),
            monthlyPaymentUrl = mUrl,
            lifetimePaymentUrl = lUrl,
            yearlyPriceAmount = if (stillValid) yAmt else (if (by > 0) "₹$by" else yAmt),
            yearlyPaymentUrl = yUrl,
            offerActive = stillValid,
            offerTitle = if (stillValid) (sp.getString("o_title", "") ?: "") else "",
            offerSubtitle = if (stillValid) (sp.getString("o_sub", "") ?: "") else "",
            offerBadge = if (stillValid) (sp.getString("o_badge", "") ?: "") else "",
            offerEndMs = if (stillValid) endMs else 0L,
            baseMonthlyAmountInr = bm,
            baseYearlyAmountInr = by,
            baseLifetimeAmountInr = bl
        )
    }

    fun fetchRemoteConfigAsync(ctx: Context, onUpdated: (RemotePlanConfig) -> Unit) {
        val app = ctx.applicationContext
        val endpoint = MonetizationConfig.REMOTE_CONFIG_URL.trim()
        if (!endpoint.startsWith("https://")) return
        pool.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                if (conn.responseCode in 200..299) {
                    val txt = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val j = JSONObject(txt)
                    val mInr = j.optInt("monthlyAmountInr", 0)
                    val yInr = j.optInt("yearlyAmountInr", 0)
                    val lInr = j.optInt("lifetimeAmountInr", 0)
                    val mAmt = if (mInr > 0) "₹$mInr" else MonetizationConfig.MONTHLY_PRICE_AMOUNT
                    val yAmt = if (yInr > 0) "₹$yInr" else MonetizationConfig.YEARLY_PRICE_AMOUNT
                    val lAmt = if (lInr > 0) "₹$lInr" else MonetizationConfig.LIFETIME_PRICE_AMOUNT
                    val mUrl = j.optString("monthlyPaymentUrl", "").trim()
                    val yUrl = j.optString("yearlyPaymentUrl", "").trim()
                    val lUrl = j.optString("lifetimePaymentUrl", "").trim()
                    val oEnd = j.optLong("offerEndMs", 0L)
                    val oAct = j.optBoolean("offerActive", false) && (oEnd == 0L || System.currentTimeMillis() < oEnd)
                    val oTitle = if (oAct) j.optString("offerTitle", "").trim() else ""
                    val oSub = if (oAct) j.optString("offerSubtitle", "").trim() else ""
                    val oBadge = if (oAct) j.optString("offerBadge", "").trim() else ""
                    val bm = j.optInt("baseMonthlyAmountInr", mInr)
                    val by = j.optInt("baseYearlyAmountInr", yInr)
                    val bl = j.optInt("baseLifetimeAmountInr", lInr)
                    app.getSharedPreferences("lp_remote_cfg_v1", Context.MODE_PRIVATE).edit()
                        .putString("m_amt", mAmt)
                        .putString("y_amt", yAmt)
                        .putString("l_amt", lAmt)
                        .putString("m_url", mUrl)
                        .putString("y_url", yUrl)
                        .putString("l_url", lUrl)
                        .putBoolean("o_act", oAct)
                        .putString("o_title", oTitle)
                        .putString("o_sub", oSub)
                        .putString("o_badge", oBadge)
                        .putLong("o_end", oEnd)
                        .putInt("bm_inr", bm)
                        .putInt("by_inr", by)
                        .putInt("bl_inr", bl)
                        .apply()
                    val cfg = RemotePlanConfig(
                        monthlyPriceAmount = mAmt,
                        lifetimePriceAmount = lAmt,
                        monthlyPaymentUrl = mUrl.ifBlank { MonetizationConfig.MONTHLY_PAYMENT_URL },
                        lifetimePaymentUrl = lUrl.ifBlank { MonetizationConfig.LIFETIME_PAYMENT_URL },
                        yearlyPriceAmount = yAmt,
                        yearlyPaymentUrl = yUrl.ifBlank { MonetizationConfig.YEARLY_PAYMENT_URL },
                        offerActive = oAct,
                        offerTitle = oTitle,
                        offerSubtitle = oSub,
                        offerBadge = oBadge,
                        offerEndMs = if (oAct) oEnd else 0L,
                        baseMonthlyAmountInr = bm,
                        baseYearlyAmountInr = by,
                        baseLifetimeAmountInr = bl
                    )
                    ui.post { onUpdated(cfg) }
                }
            } catch (_: Exception) {
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
    }

    fun status(ctx: Context): Status {
        AppSecurity.enforce(ctx)
        val nowWall = System.currentTimeMillis()
        val clockOk = checkAndUpdateMaxWall(ctx, nowWall)

        val paid = readSigned(ctx, KEY_PAID_B, KEY_PAID_M)
        if (paid != null && clockOk) {
            val leaseToken = paid.optString("leaseToken", "")
            val leasePayload = if (leaseToken.isNotEmpty()) verifyEcdsaLease(ctx, leaseToken, nowWall) else null
            if (leasePayload != null) {
                val planStr = leasePayload.optString("plan", "")
                val planExp = leasePayload.optLong("pexp", 0L)
                if (planStr == "lifetime") {
                    return Status(Plan.LIFETIME, Long.MAX_VALUE, "LIFETIME PRO", true)
                }
                if (planStr == "monthly" && nowWall < planExp) {
                    val daysLeft = ((planExp - nowWall) / 86_400_000L).coerceAtLeast(0L)
                    return Status(Plan.MONTHLY, planExp, "MONTHLY PRO (${daysLeft}d left)", true)
                }
                if (planStr == "yearly" && nowWall < planExp) {
                    val daysLeft = ((planExp - nowWall) / 86_400_000L).coerceAtLeast(0L)
                    return Status(Plan.YEARLY, planExp, "YEARLY PRO (${daysLeft}d left)", true)
                }
            }
        }

        val rwd = readSigned(ctx, KEY_RWD_B, KEY_RWD_M)
        if (rwd != null && clockOk) {
            val wallStart = rwd.optLong("wallStart", 0L)
            val wallEnd = rwd.optLong("wallEnd", 0L)
            val elStart = rwd.optLong("elStart", 0L)
            val elEnd = rwd.optLong("elEnd", 0L)
            val nowEl = SystemClock.elapsedRealtime()
            val sameBoot = nowEl >= elStart
            val validElapsed = if (sameBoot) nowEl < elEnd else true
            val validWall = nowWall in wallStart until wallEnd
            if (validWall && validElapsed) {
                val remMin = ((wallEnd - nowWall) / 60_000L).coerceAtLeast(1L)
                return Status(Plan.REWARDED, wallEnd, "AD-FREE (${remMin}m left)", true)
            }
        }

        return Status(Plan.FREE, 0L, "FREE PLAN", false)
    }

    fun isAdFree(ctx: Context): Boolean = status(ctx).isAdFree

    fun proTag(ctx: Context): String = if (isAdFree(ctx)) "" else "  \uD83D\uDD12 PRO"

    fun requirePro(activity: android.app.Activity, featureName: String, onUnlocked: () -> Unit) {
        AppSecurity.enforce(activity)
        if (isAdFree(activity)) {
            onUnlocked()
            return
        }
        android.widget.Toast.makeText(
            activity,
            "\uD83D\uDD12 $featureName is a Pro feature \u2014 Upgrade or watch 1 Ad to unlock",
            android.widget.Toast.LENGTH_SHORT
        ).show()
        PaywallDialog.show(activity) {
            if (isAdFree(activity)) onUnlocked()
        }
    }

    fun isPaidPro(ctx: Context): Boolean {
        val p = status(ctx).plan
        return p == Plan.MONTHLY || p == Plan.YEARLY || p == Plan.LIFETIME
    }

    fun logoutLicense(ctx: Context) {
        logoutLicenseOnlineAsync(ctx) { _, _ -> }
    }

    fun logoutLicenseOnlineAsync(ctx: Context, onResult: (Boolean, String) -> Unit) {
        AppSecurity.enforce(ctx)
        val app = ctx.applicationContext
        val paid = readSigned(app, KEY_PAID_B, KEY_PAID_M)
        val key = paid?.optString("licenseKey", "") ?: ""
        if (key.isBlank()) {
            clearPaid(app)
            ui.post { onResult(true, "Already logged out.") }
            return
        }
        if (!isOnline(app)) {
            ui.post { onResult(false, "Logout ke liye internet zaroori hai. Network ON karke dobara try karein.") }
            return
        }
        pool.execute {
            val payload = JSONObject()
                .put("licenseKey", key)
                .put("deviceId", deviceId(app))
                .put("deviceModel", deviceModelName())
                .put("packageName", app.packageName)
                .put("apkSha256", AppSecurity.getApkSha256(app))
                .toString()
            val (code, json) = signedPost(MonetizationConfig.LICENSE_LOGOUT_URL, payload)
            val ok = code in 200..299 && json != null && json.optBoolean("logoutRecorded", false)
            if (ok) {
                clearPaid(app)
                ui.post { onResult(true, "Logged out safely! App ab Normal mode mein switch ho gaya hai.") }
            } else {
                val err = json?.optString("message", "")?.takeIf { it.isNotBlank() }
                    ?: "Server se logout confirm nahi ho paya. Internet check karke dobara try karein."
                ui.post { onResult(false, err) }
            }
        }
    }

    fun currentLicenseKey(ctx: Context): String {
        return readSigned(ctx, KEY_PAID_B, KEY_PAID_M)?.optString("licenseKey", "") ?: ""
    }

    internal fun grantRewardedAdFree(ctx: Context, minutes: Int = MonetizationConfig.REWARD_AD_FREE_MINUTES) {
        AppSecurity.enforce(ctx)
        val nowWall = System.currentTimeMillis()
        val nowEl = SystemClock.elapsedRealtime()
        val durMs = minutes.coerceIn(1, 180) * 60_000L
        val obj = JSONObject()
            .put("wallStart", nowWall)
            .put("wallEnd", nowWall + durMs)
            .put("elStart", nowEl)
            .put("elEnd", nowEl + durMs)
        writeSigned(ctx, KEY_RWD_B, KEY_RWD_M, obj)
        checkAndUpdateMaxWall(ctx, nowWall)
    }

    fun activateLicenseAsync(ctx: Context, rawKey: String, onResult: (Boolean, String) -> Unit) {
        AppSecurity.enforce(ctx)
        val app = ctx.applicationContext
        val key = rawKey.trim()
        if (key.length < 6) {
            onResult(false, "Valid license key / payment ID dalein (kam se kam 6 characters).")
            return
        }
        val endpoint = MonetizationConfig.LICENSE_VERIFY_URL.trim()
        if (!endpoint.startsWith("https://")) {
            onResult(false, "License server configure nahi hua hai.")
            return
        }
        pool.execute {
            val (ok, msg) = verifyWithServer(app, endpoint, key)
            ui.post { onResult(ok, msg) }
        }
    }

    @Volatile private var lastHeartbeatAttemptMs: Long = 0L

    fun refreshLicenseIfDueAsync(
        ctx: Context,
        force: Boolean = false,
        onSynced: ((loggedOut: Boolean, changed: Boolean, msg: String?) -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        if (!isOnline(app)) return
        val paid = readSigned(app, KEY_PAID_B, KEY_PAID_M) ?: return
        val key = paid.optString("licenseKey", "")
        if (key.length < 6) return
        val lastCheck = paid.optLong("lastCheckMs", 0L)
        val now = System.currentTimeMillis()
        if (now - lastHeartbeatAttemptMs < 4_000L) return
        if (!force && now - lastCheck < MonetizationConfig.HEARTBEAT_INTERVAL_MS) return
        lastHeartbeatAttemptMs = now
        val oldExp = paid.optLong("expiresAtMs", 0L)
        val oldPlan = paid.optString("plan", "")
        pool.execute {
            val payload = JSONObject()
                .put("licenseKey", key)
                .put("deviceId", deviceId(app))
                .put("deviceModel", deviceModelName())
                .put("packageName", app.packageName)
                .put("apkSha256", AppSecurity.getApkSha256(app))
                .toString()
            val (code, json) = signedPost(MonetizationConfig.LICENSE_HEARTBEAT_URL, payload)
            if (json == null) return@execute
            if (json.optBoolean("forceLogout", false)) {
                clearPaid(app)
                val reason = json.optString("reason", "")
                val msg = when (reason) {
                    "PLAN_INACTIVE" -> "Pro plan expired or revoked by Admin — switched to Normal mode."
                    "LOGGED_OUT_REMOTELY" -> "Logged out from Admin / User Portal — switched to Normal mode."
                    else -> "Pro session ended — switched to Normal mode."
                }
                ui.post { onSynced?.invoke(true, true, msg) }
                return@execute
            }
            if (code in 200..299 && json.optBoolean("ok", false)) {
                val leaseToken = json.optString("leaseToken", "")
                val verified = verifyEcdsaLease(app, leaseToken, System.currentTimeMillis())
                if (verified != null) {
                    val newExp = verified.optLong("pexp", json.optLong("expiresAtMs", oldExp))
                    val newPlan = verified.optString("plan", oldPlan)
                    paid.put("plan", newPlan)
                    paid.put("leaseToken", leaseToken)
                    paid.put("expiresAtMs", newExp)
                    paid.put("lastCheckMs", System.currentTimeMillis())
                    writeSigned(app, KEY_PAID_B, KEY_PAID_M, paid)
                    checkAndUpdateMaxWall(app, System.currentTimeMillis())
                    val changed = (newExp != oldExp) || (newPlan != oldPlan)
                    if (changed) {
                        ui.post { onSynced?.invoke(false, true, "Pro plan updated from server!") }
                    } else {
                        ui.post { onSynced?.invoke(false, false, null) }
                    }
                }
            }
        }
    }

    private fun signedPost(endpoint: String, bodyJson: String): Pair<Int, JSONObject?> {
        var conn: HttpURLConnection? = null
        return try {
            if (!NativeSec.isReady()) return 0 to null
            val ts = System.currentTimeMillis().toString()
            val nonce = randomNonceHex()
            val sig = NativeSec.signApiPayload(ts, nonce, bodyJson)
            if (sig.isEmpty()) return 0 to null

            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 9000
                readTimeout = 9000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("X-LP-TS", ts)
                setRequestProperty("X-LP-NONCE", nonce)
                setRequestProperty("X-LP-SIG", sig)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(bodyJson) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val txt = if (stream != null) BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() } else ""
            val obj = try { if (txt.isNotBlank()) JSONObject(txt) else null } catch (_: Exception) { null }
            code to obj
        } catch (_: Exception) {
            0 to null
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun verifyWithServer(app: Context, endpoint: String, licenseKey: String): Pair<Boolean, String> {
        val body = JSONObject()
            .put("licenseKey", licenseKey)
            .put("deviceId", deviceId(app))
            .put("deviceModel", deviceModelName())
            .put("packageName", app.packageName)
            .put("apkSha256", AppSecurity.getApkSha256(app))
            .toString()

        val (code, json) = signedPost(endpoint, body)
        if (code == 0 || json == null) {
            return false to "Server connect nahi ho paya. Internet check karke dobara try karein."
        }
        val valid = json.optBoolean("valid", false)
        if (!valid) {
            return false to json.optString("message", "License verify nahi hua ($code).")
        }
        val leaseToken = json.optString("leaseToken", "")
        val now = System.currentTimeMillis()
        val lease = verifyEcdsaLease(app, leaseToken, now)
            ?: return false to "Security lease signature verify nahi hui."

        val plan = lease.optString("plan", "").lowercase()
        if (plan != "monthly" && plan != "yearly" && plan != "lifetime") {
            return false to "Invalid plan response from server."
        }
        val planExp = lease.optLong("pexp", 0L)
        val resolvedKey = json.optString("licenseKey", licenseKey).ifBlank { licenseKey }
        val receipt = JSONObject()
            .put("plan", plan)
            .put("expiresAtMs", planExp)
            .put("licenseKey", resolvedKey)
            .put("leaseToken", leaseToken)
            .put("lastCheckMs", now)
        writeSigned(app, KEY_PAID_B, KEY_PAID_M, receipt)
        checkAndUpdateMaxWall(app, now)
        return true to json.optString("message", "Pro activated!")
    }
}
