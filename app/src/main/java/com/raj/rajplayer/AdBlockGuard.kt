package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors
import javax.net.ssl.SSLHandshakeException

object AdBlockGuard {
    private val KNOWN_ADBLOCK_DNS = listOf(
        "adguard", "nextdns", "controld", "rethinkdns", "cleanbrowsing",
        "mullvad", "pihole", "pi-hole", "adblock", "blokada", "dnsforge",
        "ahadns", "libredns", "decloudus", "tiarap", "bebasid", "keweon",
        "adhole", "stopad", "hagezi", "oisd", "dns0"
    )
    private val AD_HOSTS = arrayOf(
        "pagead2.googlesyndication.com",
        "googleads.g.doubleclick.net",
        "adservice.google.com"
    )

    private val pool = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    @Volatile private var blocked = false
    @Volatile private var lastReason = ""
    @Volatile private var checking = false
    @Volatile private var consecutiveAdNetFails = 0

    private var callbackRegistered = false
    private var actRef = WeakReference<Activity?>(null)
    private var dialog: AlertDialog? = null
    private var reasonTv: TextView? = null
    private var statusTv: TextView? = null
    private var onClearCallback: (() -> Unit)? = null

    fun isBlocked(): Boolean = blocked

    fun reportAdLoaded() {
        consecutiveAdNetFails = 0
        if (blocked) {
            blocked = false
            lastReason = ""
            ui.post { dismissDialog() }
        }
    }

    fun reportAdFailed(errorCode: Int) {
        if (errorCode == 2) {
            consecutiveAdNetFails++
            if (consecutiveAdNetFails >= 2) {
                val act = actRef.get()
                if (act != null && !act.isFinishing && !act.isDestroyed) {
                    checkAndEnforce(act, onClearCallback)
                }
            }
        }
    }

    fun bind(activity: Activity, onCleared: (() -> Unit)? = null) {
        actRef = WeakReference(activity)
        if (onCleared != null) onClearCallback = onCleared
        registerCallbackOnce(activity.applicationContext)
    }

    private fun registerCallbackOnce(appCtx: Context) {
        if (callbackRegistered) return
        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = triggerLiveRecheck()
                override fun onLost(network: Network) = triggerLiveRecheck()
                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = triggerLiveRecheck()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = triggerLiveRecheck()
            })
            callbackRegistered = true
        } catch (_: Exception) {}
    }

    private fun triggerLiveRecheck() {
        ui.postDelayed({
            val act = actRef.get()
            if (act != null && !act.isFinishing && !act.isDestroyed) {
                checkAndEnforce(act, onClearCallback)
            }
        }, 450L)
    }

    fun checkAndEnforce(activity: Activity, onCleared: (() -> Unit)? = null, showCheckingUi: Boolean = false) {
        actRef = WeakReference(activity)
        if (onCleared != null) onClearCallback = onCleared
        registerCallbackOnce(activity.applicationContext)

        if (ProManager.isAdFree(activity) || !AdManager.isAdsSessionActive(activity)) {
            blocked = false
            lastReason = ""
            dismissDialog()
            return
        }
        if (checking) return
        checking = true
        if (showCheckingUi) {
            statusTv?.text = "Live check chal raha hai..."
        }
        val app = activity.applicationContext
        pool.execute {
            val (isBlk, reason) = runProbe(app)
            checking = false
            blocked = isBlk
            lastReason = reason
            ui.post {
                val act = actRef.get()
                if (act == null || act.isFinishing || act.isDestroyed || ProManager.isAdFree(act)) {
                    dismissDialog()
                    return@post
                }
                if (isBlk) {
                    showOrUpdateDialog(act, reason)
                } else {
                    dismissDialog()
                    onClearCallback?.invoke()
                }
            }
        }
    }

    private fun runProbe(ctx: Context): Pair<Boolean, String> {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false to ""
        val net = cm.activeNetwork ?: return false to ""
        val caps = cm.getNetworkCapabilities(net) ?: return false to ""
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false to ""

        val vpnActive = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val lp: LinkProperties? = try { cm.getLinkProperties(net) } catch (_: Exception) { null }
        val privDnsActive = lp?.isPrivateDnsActive == true
        val privDnsName = lp?.privateDnsServerName?.trim()?.lowercase().orEmpty()

        if (privDnsActive && privDnsName.isNotEmpty()) {
            if (KNOWN_ADBLOCK_DNS.any { privDnsName.contains(it) }) {
                return true to "Private DNS active: $privDnsName"
            }
        }

        val internetOk = checkGeneralInternet()
        if (!internetOk) return false to ""

        val suffix = buildString {
            if (privDnsActive && privDnsName.isNotEmpty()) append(" [Private DNS: $privDnsName]")
            if (vpnActive) append(" [VPN active]")
        }

        for (host in AD_HOSTS) {
            try {
                val addrs = InetAddress.getAllByName(host)
                if (addrs.isEmpty()) {
                    return true to "Ad host empty DNS response: $host$suffix"
                }
                for (a in addrs) {
                    val ip = a.hostAddress.orEmpty()
                    if (a.isAnyLocalAddress || a.isLoopbackAddress || ip == "0.0.0.0" || ip == "::") {
                        return true to "Ad host sinkholed: $host -> $ip$suffix"
                    }
                }
            } catch (_: UnknownHostException) {
                return true to "Ad domain blocked by DNS / blocker: $host$suffix"
            } catch (_: Exception) {}
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL("https://googleads.g.doubleclick.net/").openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 3500
                readTimeout = 3500
                instanceFollowRedirects = false
            }
            conn.responseCode
        } catch (_: UnknownHostException) {
            return true to "Ad server DNS blocked: googleads.g.doubleclick.net$suffix"
        } catch (_: ConnectException) {
            return true to "Ad server connection blocked (firewall / ad-blocker)$suffix"
        } catch (_: SSLHandshakeException) {
            return true to "Ad server SSL intercepted / blocked (local filter / VPN)$suffix"
        } catch (_: SocketException) {
            return true to "Ad server connection reset by blocker$suffix"
        } catch (_: Exception) {
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }

        if (consecutiveAdNetFails >= 2) {
            return true to "AdMob ads blocked or unable to load on this network$suffix"
        }

        return false to ""
    }

    private fun checkGeneralInternet(): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            InetAddress.getByName("connectivitycheck.gstatic.com")
            conn = (URL("https://connectivitycheck.gstatic.com/generate_204").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 3000
                instanceFollowRedirects = false
            }
            val code = conn.responseCode
            code in 200..399
        } catch (_: Exception) {
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun openNetworkSettings(act: Activity) {
        val intents = listOf(
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_WIFI_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (it in intents) {
            try {
                act.startActivity(it)
                return
            } catch (_: Exception) {}
        }
    }

    private fun showOrUpdateDialog(act: Activity, reason: String) {
        if (act.isFinishing || act.isDestroyed) return
        val existing = dialog
        if (existing != null && existing.isShowing) {
            reasonTv?.text = "Detected: $reason"
            statusTv?.text = "Disable karte hi yeh screen apne-aap hat jayegi."
            return
        }

        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xFF0E131B.toInt())
                setStroke(dp(2), 0xFFFF5252.toInt())
            }
        }

        root.addView(TextView(act).apply {
            text = "Private DNS / Ad-Blocker Detected"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFF6B6B.toInt())
            gravity = Gravity.CENTER_HORIZONTAL
        })

        root.addView(TextView(act).apply {
            text = "Ads load karne ke liye Private DNS (AdGuard, NextDNS, etc.), VPN Ad-Blocker ya hosts blocker ko Off / Automatic karein — ya Ad-Free Pro lein."
            textSize = 13f
            setTextColor(0xFFDDDDDD.toInt())
            setPadding(0, dp(10), 0, dp(10))
        })

        val rTv = TextView(act).apply {
            text = "Detected: $reason"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFFFFD166.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(0xFF241B14.toInt())
                setStroke(dp(1), 0xFFFFB300.toInt())
            }
        }
        reasonTv = rTv
        root.addView(rTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val sTv = TextView(act).apply {
            text = "Disable karte hi ya Recheck tap karne par yeh live hat jayega."
            textSize = 11.5f
            setTextColor(0xFF9AA5B1.toInt())
            setPadding(0, dp(8), 0, dp(12))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        statusTv = sTv
        root.addView(sTv)

        fun makeBtn(label: String, bg: Int, stroke: Int, onClick: () -> Unit): Button =
            Button(act).apply {
                text = label
                isAllCaps = false
                setTextColor(Color.WHITE)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(bg)
                    setStroke(dp(1), stroke)
                }
                setOnClickListener { onClick() }
            }

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(0, dp(4), 0, dp(4))
        }
        root.addView(makeBtn("Open Network / Private DNS Settings", 0xFF1D4ED8.toInt(), 0xFF60A5FA.toInt()) {
            openNetworkSettings(act)
        }, lp)

        root.addView(makeBtn("Recheck Live Now", 0xFF1B3A2C.toInt(), 0xFF00E676.toInt()) {
            checkAndEnforce(act, onClearCallback, showCheckingUi = true)
        }, lp)

        root.addView(makeBtn("Go Ad-Free (Monthly / Lifetime)", 0xFF4A2511.toInt(), 0xFFFFB300.toInt()) {
            PaywallDialog.show(act) {
                dismissDialog()
                onClearCallback?.invoke()
            }
        }, lp)

        try {
            val dlg = AlertDialog.Builder(act)
                .setView(root)
                .setCancelable(false)
                .create()
            dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dlg.show()
            dialog = dlg
        } catch (_: Exception) {}
    }

    fun dismissDialog() {
        try {
            dialog?.let { if (it.isShowing) it.dismiss() }
        } catch (_: Exception) {}
        dialog = null
        reasonTv = null
        statusTv = null
    }
}
