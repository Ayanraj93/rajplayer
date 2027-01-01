package com.raj.rajplayer

import android.animation.ValueAnimator

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.InputType
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val GLOBAL_THUMB_CACHE = LruCache<String, Bitmap>(640)

class MainActivity : Activity() {

    data class V(val name: String, val uri: Uri, val dur: Long, val size: Long, val folder: String, val date: Long, val w: Int, val h: Int)
    data class Item(val title: String, val sub: String, val uri: Uri?, val badge: String, val tag: String, val res: String)
    class H(val check: TextView, val thumb: ImageView, val badge: TextView, val title: RgbTextView, val sub: TextView, val info: TextView)

    private val MP = ViewGroup.LayoutParams.MATCH_PARENT
    private val WC = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var frame: FrameLayout
    private lateinit var listHolder: FrameLayout
    private lateinit var miniBar: LinearLayout
    private lateinit var miniTitle: TextView
    private lateinit var miniPlay: TextView
    private var selCountTv: TextView? = null
    private var curAdapter: BaseAdapter? = null
    private var atomic: AtomicView? = null
    private var settingsSv: ScrollView? = null
    private var settingsY = 0
    private var settingsGearAnimator: ValueAnimator? = null
    private var settingsGearIcon: TextView? = null
    private var homeGearMotion: GearMotion? = null
    private var infoPosted = false
    private var swipeRefresh: SwipeRefreshLayout? = null
    private val mediaLoadRunning = AtomicBoolean(false)

    @Volatile private var videos: List<V> = emptyList()
    @Volatile private var audios: List<V> = emptyList()
    @Volatile private var loading = false
    @Volatile private var initialLoadDone = false
    private var shown: List<V> = emptyList()
    private var inSettings = false
    private var asked = false
    private var permissionGrantedAtPause = false
    private var dirty = true
    private var tab = 0
    private var folderMediaTab = 0
    private var curListView: ListView? = null
    private val tabScrollPos = HashMap<Int, Pair<Int, Int>>()
    private var pendingStreamUrl: String? = null
    private var openFolder: String? = null
    private var searchOn = false
    private var query = ""
    private var selectMode = false
    private var conversionSelectMode = false
    private var gestureGuideShowing = false
    private val selected = LinkedHashSet<String>()
    private val rgbTargets = ArrayList<(Int) -> Unit>()
    private var metaColors = intArrayOf(Color.CYAN, Color.YELLOW, Color.MAGENTA, Color.GREEN)

    private fun changeMetaColors() {
        val baseHue = java.util.Random().nextFloat() * 360f
        metaColors = IntArray(4) { i ->
            Color.HSVToColor(floatArrayOf((baseHue + i * 90f) % 360f, 0.78f, 0.98f))
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private val cache get() = GLOBAL_THUMB_CACHE
    private fun makeLifoPool(threads: Int): java.util.concurrent.ThreadPoolExecutor {
        val q = object : java.util.concurrent.LinkedBlockingDeque<Runnable>() {
            override fun offer(e: Runnable): Boolean = offerFirst(e)
            override fun take(): Runnable = takeFirst()
            override fun poll(): Runnable? = pollFirst()
        }
        return java.util.concurrent.ThreadPoolExecutor(threads, threads, 0L, java.util.concurrent.TimeUnit.MILLISECONDS, q)
    }
    private val cpuCores = Runtime.getRuntime().availableProcessors().coerceIn(4, 8)
    private val pool = makeLifoPool(cpuCores)
    private val av1ThumbPool = makeLifoPool(2)
    private val prewarmPool = Executors.newFixedThreadPool((cpuCores / 2).coerceIn(3, 4))
    private val prewarmGen = java.util.concurrent.atomic.AtomicInteger(0)
    private val fastInFlight = java.util.Collections.synchronizedSet(HashSet<String>())
    private val av1InFlight = java.util.Collections.synchronizedSet(HashSet<String>())
    private val boundThumbs = java.util.WeakHashMap<ImageView, String>()
    private val loader = Executors.newSingleThreadExecutor()

    private val palette = listOf(
        "#000000", "#0B0F14", "#121820", "#1A222D", "#1E1E2E", "#2D1B36", "#0F2A3F", "#FFFFFF",
        "#F5F7FA", "#FFD700", "#FF9800", "#FF5252", "#FF4081", "#E040FB", "#7C4DFF", "#448AFF",
        "#2979FF", "#00E5FF", "#00E676", "#76FF03"
    )

    private val miniTick = object : Runnable {
        override fun run() {
            refreshMini()
            ui.postDelayed(this, 700)
        }
    }

    private val rgbTick = object : Runnable {
        override fun run() {
            if (rgbTargets.isNotEmpty()) {
                val col = Theme.rgbNow(0f)
                for (t in rgbTargets) t(col)
                ui.postDelayed(this, 70)
            }
        }
    }

    // ================= lifecycle =================
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashCatcher.install(this)
        DisplayHz.install(application)
        DisplayHz.applyMaxHz(this)
        PlaybackErrorUi.attach(this)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                handleBackAction()
            }
        }
        AppSecurity.enforce(this)
        frame = FrameLayout(this)
        setContentView(frame)
        PerfBoost.startLaunchTurbo(this, 5000L)
        loadDiskMediaCache()
        AdManager.init(this)
        frame.post { AdManager.attachBanner(this, frame) }
        Engine.bgAudio = Prefs.bgAudio(this)
        ui.postDelayed({ Engine.ensure(applicationContext) }, 400)
        if (handleIncoming(intent)) {
            finish()
        } else {
            LaunchSplashOverlay.showIfColdStart(this)
        }
    }

    private fun startSettingsGearAnimation() {
        stopSettingsGearAnimation()
        val gear = settingsGearIcon ?: return
        homeGearMotion = GearMotion(gear).also { it.start() }
    }

    private fun stopSettingsGearAnimation() {
        homeGearMotion?.stop()
        homeGearMotion = null
    }

    override fun onResume() {
        super.onResume()
        PerfBoost.startLaunchTurbo(this, 4500L)
        AdManager.showPendingInterstitial(this)
        if (isFinishing) return
        if (!hasPerm() && (!asked || permissionGrantedAtPause)) {
            asked = true
            permissionGrantedAtPause = false
            reqPerms()
        } else if (hasPerm()) {
            asked = false
            permissionGrantedAtPause = true
        }
        ProManager.refreshLicenseIfDueAsync(this, force = true) { loggedOut, changed, msg ->
            if (!isFinishing && !isDestroyed) {
                if (msg != null) toast(msg)
                if (loggedOut || changed) {
                    if (inSettings) refreshSettings() else showHome()
                }
            }
        }
        dirty = true
        if (inSettings) {
            stopSettingsGearAnimation()
            refreshSettings()
        } else {
            showHome()
            startSettingsGearAnimation()
            val pending = pendingStreamUrl
            if (pending != null) {
                pendingStreamUrl = null
                ui.post { streamDialog(pending) }
            }
        }
        ui.post(miniTick)
        if (hasPerm()) Power.askOnce(this)
    }

    private fun saveListScroll() {
        val lv = curListView ?: return
        if (lv.childCount > 0) {
            tabScrollPos[tab] = lv.firstVisiblePosition to (lv.getChildAt(0)?.top ?: 0)
        }
    }

    override fun onPause() {
        saveListScroll()
        permissionGrantedAtPause = hasFullMediaPerm() && hasAllFilesAccess()
        stopSettingsGearAnimation()
        super.onPause()
        ui.removeCallbacks(miniTick)
        ui.removeCallbacks(rgbTick)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        dirty = true
        showHome()
    }

    private fun handleBackAction() {
        if (selectMode) {
            exitSelect()
        } else if (inSettings) {
            settingsY = 0
            showHome()
        } else if (searchOn || query.isNotEmpty()) {
            hideSearchKeyboard()
            searchOn = false
            query = ""
            showHome()
        } else if (openFolder != null) {
            openFolder = null
            showHome()
        } else {
            finishAfterTransition()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBackAction()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 9) {
            if (resultCode == RESULT_OK) afterDelete() else toast("Delete cancelled")
            return
        }
        if (requestCode == 10) {
            val u = deletingUri
            deletingUri = null
            if (resultCode == RESULT_OK && u != null) {
                try {
                    if (contentResolver.delete(u, null, null) <= 0) tryDirectFileDelete(u)
                } catch (_: Exception) {
                    tryDirectFileDelete(u)
                }
                deleteNextPending()
            } else {
                pendingDeleteUris.clear()
                toast("Delete cancelled")
            }
            return
        }
        if (resultCode != RESULT_OK) return
        val u = data?.data ?: return
        if (requestCode == 2) openUri(u, null)
        if (requestCode == 3) {
            try {
                contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
            }
            Prefs.setWall(this, u.toString())
            refreshSettings()
        }
    }

    // ================= share / open-with =================
    @Suppress("DEPRECATION")
    private fun handleIncoming(i: Intent?): Boolean {
        if (i == null) return false
        var u: Uri? = null
        if (i.action == Intent.ACTION_SEND) {
            u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            val cd = i.clipData
            if (u == null && cd != null && cd.itemCount > 0) u = cd.getItemAt(0).uri
            if (u == null) {
                val txt = i.getStringExtra(Intent.EXTRA_TEXT)?.trim() ?: ""
                val link = Regex("(magnet:\\?[^\\s]+|https?://[^\\s]+|rtsp://[^\\s]+)", RegexOption.IGNORE_CASE)
                    .find(txt)?.value
                if (link != null) {
                    val low = link.lowercase()
                    if (low.startsWith("magnet:?") || low.endsWith(".torrent") || low.contains(".torrent?")) {
                        pendingStreamUrl = link
                        return false
                    }
                    val pi = Intent(this, PlayerActivity::class.java)
                    pi.data = Uri.parse(link)
                    startActivity(pi)
                    return true
                }
            }
        } else if (i.action == Intent.ACTION_VIEW) {
            u = i.data
            if (u != null) {
                val raw = u.toString()
                val low = raw.lowercase()
                if (u.scheme.equals("magnet", true) || low.endsWith(".torrent") ||
                    low.contains(".torrent?") || i.type == "application/x-bittorrent"
                ) {
                    pendingStreamUrl = raw
                    return false
                }
            }
        }
        if (u == null) return false
        openUri(u, i.type)
        return true
    }

    private fun looksAudio(u: Uri): Boolean {
        val n = (u.lastPathSegment ?: "").lowercase()
        return n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".wav") ||
                n.endsWith(".ogg") || n.endsWith(".flac") || n.endsWith(".aac") || n.endsWith(".opus")
    }

    private fun openUri(u: Uri, mime: String?) {
        Prefs.setAudioModeSession(this, false)
        AudioActivity.audioModeSession = false
        val t = mime ?: contentResolver.getType(u) ?: ""
        val aud = t.startsWith("audio/") || (t.isEmpty() && looksAudio(u))
        val cls: Class<*> = if (aud) AudioActivity::class.java else Orient.videoClass(this, u)
        val i = Intent(this, cls)
        i.data = u
        i.clipData = ClipData.newRawUri("media", u)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(i)
    }

    // ================= helpers =================
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun perm(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun audioPerm(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasVideoPerm() = checkSelfPermission(perm()) == PackageManager.PERMISSION_GRANTED
    private fun hasAudioPerm() = checkSelfPermission(audioPerm()) == PackageManager.PERMISSION_GRANTED
    private fun hasLimitedVisualPerm() = Build.VERSION.SDK_INT >= 34 &&
        checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED
    private fun hasFullMediaPerm() = hasVideoPerm() && hasAudioPerm()
    private fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager() else hasVideoPerm()

    private fun openAllFilesSettings() {
        try {
            val i = Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
        } catch (_: Exception) {
            try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            catch (_: Exception) { openAppSettings() }
        }
    }

    private fun hasPerm() = hasVideoPerm() || hasAudioPerm() || hasLimitedVisualPerm() || hasAllFilesAccess()

    private fun reqPerms() {
        val l = ArrayList<String>()
        l.add(perm())
        if (audioPerm() != perm()) l.add(audioPerm())
        if (Build.VERSION.SDK_INT <= 29) l.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(l.toTypedArray(), 1)
    }

    private fun openAppSettings() {
        val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        i.data = Uri.fromParts("package", packageName, null)
        startActivity(i)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun contrast(c: Int) = if (Color.luminance(c) > 0.5f) Color.BLACK else Color.WHITE
    private fun isAudio(u: Uri) = if (u.scheme == "file") { val p = (u.path ?: "").lowercase(); p.endsWith(".mp3") || p.endsWith(".m4a") || p.endsWith(".aac") || p.endsWith(".wav") || p.endsWith(".ogg") || p.endsWith(".flac") || p.endsWith(".opus") } else u.toString().contains("/audio/")

    private fun label(t: String, size: Float, color: Int): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = size
        v.setTextColor(color)
        v.setPadding(0, dp(8), 0, dp(8))
        return v
    }

    private fun button(t: String, ac: Int, f: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.setBackgroundColor(ac)
        b.setTextColor(contrast(ac))
        b.setOnClickListener { f() }
        return b
    }

    private fun hideSearchKeyboard() {
        try {
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            val tok = currentFocus?.windowToken ?: window.decorView.windowToken
            imm?.hideSoftInputFromWindow(tok, 0)
        } catch (_: Throwable) { }
    }

    private fun searchLensIconView(
        iconColor: Int,
        iconDp: Int = 22,
        padHDp: Int = 10,
        padVDp: Int = 8,
        onClick: (() -> Unit)? = null
    ): View {
        val v = object : View(this) {
            private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
                color = iconColor
            }
            private val glintPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                color = (iconColor and 0x00FFFFFF) or (0x66 shl 24)
            }
            private val glintRect = android.graphics.RectF()

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = dp(iconDp) + paddingLeft + paddingRight
                val h = dp(iconDp) + paddingTop + paddingBottom
                setMeasuredDimension(
                    View.resolveSize(w, widthMeasureSpec),
                    View.resolveSize(h, heightMeasureSpec)
                )
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val availW = (width - paddingLeft - paddingRight).toFloat()
                val availH = (height - paddingTop - paddingBottom).toFloat()
                val sz = minOf(availW, availH)
                if (sz <= 2f) return
                val ox = paddingLeft + (availW - sz) * 0.5f
                val oy = paddingTop + (availH - sz) * 0.5f

                val sw = (sz * 0.115f).coerceAtLeast(2.2f)
                val cx = ox + sz * 0.43f
                val cy = oy + sz * 0.43f
                val r = sz * 0.30f

                strokePaint.strokeWidth = sw
                canvas.drawCircle(cx, cy, r, strokePaint)

                val gr = r * 0.62f
                glintPaint.strokeWidth = (sw * 0.62f).coerceAtLeast(1.4f)
                glintRect.set(cx - gr, cy - gr, cx + gr, cy + gr)
                canvas.drawArc(glintRect, 205f, 55f, false, glintPaint)

                strokePaint.strokeWidth = sw * 1.18f
                val hx1 = cx + r * 0.72f
                val hy1 = cy + r * 0.72f
                val hx2 = ox + sz * 0.88f
                val hy2 = oy + sz * 0.88f
                canvas.drawLine(hx1, hy1, hx2, hy2, strokePaint)
            }
        }
        v.setPadding(dp(padHDp), dp(padVDp), dp(padHDp), dp(padVDp))
        if (onClick != null) {
            v.isClickable = true
            v.isFocusable = true
            v.setOnClickListener { onClick() }
        }
        return v
    }

    private fun closeCrossIconView(
        iconColor: Int,
        iconDp: Int = 16,
        padDp: Int = 8,
        onClick: () -> Unit
    ): View {
        val v = object : View(this) {
            private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                color = iconColor
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = dp(iconDp) + paddingLeft + paddingRight
                val h = dp(iconDp) + paddingTop + paddingBottom
                setMeasuredDimension(
                    View.resolveSize(w, widthMeasureSpec),
                    View.resolveSize(h, heightMeasureSpec)
                )
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val availW = (width - paddingLeft - paddingRight).toFloat()
                val availH = (height - paddingTop - paddingBottom).toFloat()
                val sz = minOf(availW, availH)
                if (sz <= 2f) return
                val ox = paddingLeft + (availW - sz) * 0.5f
                val oy = paddingTop + (availH - sz) * 0.5f
                p.strokeWidth = (sz * 0.13f).coerceAtLeast(2f)
                val m = sz * 0.22f
                canvas.drawLine(ox + m, oy + m, ox + sz - m, oy + sz - m, p)
                canvas.drawLine(ox + sz - m, oy + m, ox + m, oy + sz - m, p)
            }
        }
        v.setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
        v.isClickable = true
        v.isFocusable = true
        v.setOnClickListener { onClick() }
        return v
    }

    private fun globeIconView(
        iconColor: Int,
        iconDp: Int = 22,
        padHDp: Int = 10,
        padVDp: Int = 8,
        onClick: () -> Unit
    ): View {
        val v = object : View(this) {
            private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
                color = iconColor
            }
            private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.FILL
                color = (iconColor and 0x00FFFFFF) or (0x14 shl 24)
            }
            private val ovalRect = android.graphics.RectF()

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = dp(iconDp) + paddingLeft + paddingRight
                val h = dp(iconDp) + paddingTop + paddingBottom
                setMeasuredDimension(
                    View.resolveSize(w, widthMeasureSpec),
                    View.resolveSize(h, heightMeasureSpec)
                )
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val availW = (width - paddingLeft - paddingRight).toFloat()
                val availH = (height - paddingTop - paddingBottom).toFloat()
                val sz = minOf(availW, availH)
                if (sz <= 2f) return
                val cx = paddingLeft + availW * 0.5f
                val cy = paddingTop + availH * 0.5f
                val r = sz * 0.42f
                val sw = (sz * 0.088f).coerceAtLeast(1.9f)

                canvas.drawCircle(cx, cy, r, fillPaint)

                strokePaint.strokeWidth = sw
                canvas.drawCircle(cx, cy, r, strokePaint)

                // Meridian oval & equator + latitude lines
                strokePaint.strokeWidth = (sw * 0.85f).coerceAtLeast(1.6f)
                ovalRect.set(cx - r * 0.48f, cy - r, cx + r * 0.48f, cy + r)
                canvas.drawOval(ovalRect, strokePaint)
                canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint)

                val yOff = r * 0.50f
                val halfChord = r * 0.866f
                canvas.drawLine(cx - halfChord, cy - yOff, cx + halfChord, cy - yOff, strokePaint)
                canvas.drawLine(cx - halfChord, cy + yOff, cx + halfChord, cy + yOff, strokePaint)
            }
        }
        v.setPadding(dp(padHDp), dp(padVDp), dp(padHDp), dp(padVDp))
        v.isClickable = true
        v.isFocusable = true
        v.setOnClickListener { onClick() }
        return v
    }

    private fun folderIconView(
        iconColor: Int,
        iconDp: Int = 22,
        padHDp: Int = 10,
        padVDp: Int = 8,
        onClick: () -> Unit
    ): View {
        val v = object : View(this) {
            private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
                color = iconColor
            }
            private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.FILL
                color = (iconColor and 0x00FFFFFF) or (0x16 shl 24)
            }
            private val flapPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                color = (iconColor and 0x00FFFFFF) or (0x5A shl 24)
            }
            private val folderPath = android.graphics.Path()
            private var lastSz = -1f
            private var lastOx = -1f
            private var lastOy = -1f

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = dp(iconDp) + paddingLeft + paddingRight
                val h = dp(iconDp) + paddingTop + paddingBottom
                setMeasuredDimension(
                    View.resolveSize(w, widthMeasureSpec),
                    View.resolveSize(h, heightMeasureSpec)
                )
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val availW = (width - paddingLeft - paddingRight).toFloat()
                val availH = (height - paddingTop - paddingBottom).toFloat()
                val sz = minOf(availW, availH)
                if (sz <= 2f) return
                val ox = paddingLeft + (availW - sz) * 0.5f
                val oy = paddingTop + (availH - sz) * 0.5f

                if (sz != lastSz || ox != lastOx || oy != lastOy) {
                    lastSz = sz; lastOx = ox; lastOy = oy
                    val pe = android.graphics.CornerPathEffect(sz * 0.085f)
                    strokePaint.pathEffect = pe
                    fillPaint.pathEffect = pe

                    val x0 = ox + sz * 0.08f
                    val x1 = ox + sz * 0.92f
                    val yTop = oy + sz * 0.17f
                    val xTab1 = ox + sz * 0.41f
                    val xTab2 = ox + sz * 0.51f
                    val yBodyTop = oy + sz * 0.29f
                    val yBot = oy + sz * 0.84f

                    folderPath.reset()
                    folderPath.moveTo(x0, yTop)
                    folderPath.lineTo(xTab1, yTop)
                    folderPath.lineTo(xTab2, yBodyTop)
                    folderPath.lineTo(x1, yBodyTop)
                    folderPath.lineTo(x1, yBot)
                    folderPath.lineTo(x0, yBot)
                    folderPath.close()
                }

                val sw = (sz * 0.092f).coerceAtLeast(2.0f)
                strokePaint.strokeWidth = sw
                flapPaint.strokeWidth = (sw * 0.72f).coerceAtLeast(1.4f)

                canvas.drawPath(folderPath, fillPaint)
                canvas.drawPath(folderPath, strokePaint)
                canvas.drawLine(ox + sz * 0.14f, oy + sz * 0.42f, ox + sz * 0.86f, oy + sz * 0.42f, flapPaint)
            }
        }
        v.setPadding(dp(padHDp), dp(padVDp), dp(padHDp), dp(padVDp))
        v.isClickable = true
        v.isFocusable = true
        v.setOnClickListener { onClick() }
        return v
    }

    private fun gearIconView(
        iconColor: Int,
        iconDp: Int = 22,
        padHDp: Int = 10,
        padVDp: Int = 8
    ): TextView {
        val v = object : TextView(this) {
            private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeCap = android.graphics.Paint.Cap.ROUND
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.FILL
            }
            private val hubPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
            }
            private val gearPath = android.graphics.Path()
            private var lastSz = -1f
            private var lastCx = -1f
            private var lastCy = -1f

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = dp(iconDp) + paddingLeft + paddingRight
                val h = dp(iconDp) + paddingTop + paddingBottom
                setMeasuredDimension(
                    View.resolveSize(w, widthMeasureSpec),
                    View.resolveSize(h, heightMeasureSpec)
                )
            }

            override fun onDraw(canvas: android.graphics.Canvas) {
                val availW = (width - paddingLeft - paddingRight).toFloat()
                val availH = (height - paddingTop - paddingBottom).toFloat()
                val sz = minOf(availW, availH)
                if (sz <= 2f) return
                val cx = paddingLeft + availW * 0.5f
                val cy = paddingTop + availH * 0.5f

                if (sz != lastSz || cx != lastCx || cy != lastCy) {
                    lastSz = sz; lastCx = cx; lastCy = cy
                    val pe = android.graphics.CornerPathEffect(sz * 0.042f)
                    strokePaint.pathEffect = pe
                    fillPaint.pathEffect = pe

                    gearPath.reset()
                    val rOut = sz * 0.45f
                    val rIn = sz * 0.325f
                    for (i in 0 until 8) {
                        val baseDeg = i * 45.0
                        val pts = doubleArrayOf(
                            baseDeg - 16.5, rIn.toDouble(),
                            baseDeg - 8.8, rOut.toDouble(),
                            baseDeg + 8.8, rOut.toDouble(),
                            baseDeg + 16.5, rIn.toDouble()
                        )
                        var k = 0
                        while (k < pts.size) {
                            val rad = Math.toRadians(pts[k])
                            val rLen = pts[k + 1]
                            val px = cx + (Math.cos(rad) * rLen).toFloat()
                            val py = cy + (Math.sin(rad) * rLen).toFloat()
                            if (i == 0 && k == 0) gearPath.moveTo(px, py) else gearPath.lineTo(px, py)
                            k += 2
                        }
                    }
                    gearPath.close()
                }

                val c = currentTextColor
                val sw = (sz * 0.088f).coerceAtLeast(1.9f)
                strokePaint.color = c
                strokePaint.strokeWidth = sw
                fillPaint.color = (c and 0x00FFFFFF) or (0x18 shl 24)
                hubPaint.color = c
                hubPaint.strokeWidth = sw

                canvas.drawPath(gearPath, fillPaint)
                canvas.drawPath(gearPath, strokePaint)
                canvas.drawCircle(cx, cy, sz * 0.155f, hubPaint)
            }
        }
        v.text = ""
        v.setTextColor(iconColor)
        v.setPadding(dp(padHDp), dp(padVDp), dp(padHDp), dp(padVDp))
        settingsGearIcon = v
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                if (!inSettings && !selectMode) startSettingsGearAnimation()
            }
            override fun onViewDetachedFromWindow(view: View) {
                stopSettingsGearAnimation()
            }
        })
        v.setOnClickListener {
            if (homeGearMotion == null) startSettingsGearAnimation()
            homeGearMotion?.tap()
            openSettingsLauncherDialog()
        }
        return v
    }

    private fun sym(t: String, color: Int, f: () -> Unit): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 22f
        v.setTextColor(color)
        v.setPadding(dp(10), dp(8), dp(10), dp(8))
        if (t.contains("\u2699")) {
            settingsGearIcon = v
            v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    if (!inSettings && !selectMode) startSettingsGearAnimation()
                }
                override fun onViewDetachedFromWindow(view: View) {
                    stopSettingsGearAnimation()
                }
            })
        }
        v.setOnClickListener {
            if (t.contains("\u2699")) {
                if (homeGearMotion == null) startSettingsGearAnimation()
                homeGearMotion?.tap()
                openSettingsLauncherDialog()
                return@setOnClickListener
            }
            f()
        }
        return v
    }

    private fun tabBtn(t: String, sel: Boolean, ac: Int, tc: Int, f: () -> Unit): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = 14f
        v.maxLines = 1
        v.setSingleLine(true)
        v.ellipsize = TextUtils.TruncateAt.END
        v.gravity = Gravity.CENTER
        v.setPadding(dp(2), dp(10), dp(2), dp(10))
        if (sel) {
            v.setBackgroundColor(ac)
            v.setTextColor(contrast(ac))
        } else {
            v.setTextColor(tc)
        }
        v.setOnClickListener { f() }
        return v
    }

    private fun addWallpaper() {
        val w = Prefs.wall(this) ?: return
        try {
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            iv.setImageURI(Uri.parse(w))
            frame.addView(iv, FrameLayout.LayoutParams(MP, MP))
            val dim = View(this)
            dim.setBackgroundColor(0x99000000.toInt())
            frame.addView(dim, FrameLayout.LayoutParams(MP, MP))
        } catch (e: Exception) {
            toast("Wallpaper could not be opened")
        }
    }

    private fun addAtomic() {
        atomic = null
        if (!Prefs.atomicOn(this) || Prefs.themeMode(this) == "none") return
        val av = AtomicView(this)
        atomic = av
        frame.addView(av, FrameLayout.LayoutParams(MP, MP))
    }

    private fun addBorder() {
        if (Prefs.rgbBorder(this)) frame.addView(RgbBorderView(this), FrameLayout.LayoutParams(MP, MP))
    }

    private fun startRgb() {
        ui.removeCallbacks(rgbTick)
        if (rgbTargets.isNotEmpty()) ui.post(rgbTick)
    }

    private fun durStr(ms: Long): String {
        val s = ms / 1000
        val hh = s / 3600
        val mm = (s % 3600) / 60
        val ss = s % 60
        return if (hh > 0) String.format("%d:%02d:%02d", hh, mm, ss) else String.format("%d:%02d", mm, ss)
    }

    // Video List file size: B / KB / MB / GB.
    private fun formatExactSize(b: Long): String = when {
        b <= 0L -> "0 B"
        b < 1000L -> "$b B"
        b < 1_000_000L -> String.format(java.util.Locale.US, "%.2f KB", b / 1000.0)
        b < 1_000_000_000L -> String.format(java.util.Locale.US, "%.2f MB", b / 1_000_000.0)
        else -> String.format(java.util.Locale.US, "%.2f GB", b / 1_000_000_000.0)
    }

    private fun sizeStr(b: Long): String = formatExactSize(b)

    // Audio-only size label. Keep sizeStr() unchanged so Video List appearance stays identical.
    private fun audioSizeStr(b: Long): String = formatExactSize(b)

    private fun audioFormat(name: String): String {
        val ext = name.substringAfterLast('.', "").uppercase()
        return if (ext.isBlank()) "AUDIO" else ext
    }

    private fun videoSizeStr(b: Long): String = formatExactSize(b)

    private fun videoFormat(name: String): String {
        val ext = name.substringAfterLast('.', "").uppercase()
        return if (ext.isBlank()) "VIDEO" else ext
    }

    private fun folderName(p: String): String {
        val s = p.trim('/').split('/').lastOrNull() ?: ""
        return if (s.isEmpty()) "Internal Storage" else s
    }

    private fun itemOf(v: V, badge: String): Item {
        val res = if (isAudio(v.uri) || v.w <= 0 || v.h <= 0) "" else VideoInfo.listResLabel(v.w, v.h)
        val folder = v.folder.trim('/').ifEmpty { "Internal Storage" }
        val sub = if (isAudio(v.uri)) {
            folder + " \u2022 " + audioFormat(v.name) + " \u2022 " + audioSizeStr(v.size)
        } else {
            folder + "\nSize: " + sizeStr(v.size)
        }
        return Item(v.name, sub, v.uri, durStr(v.dur), badge, res)
    }

    // FPS peeche pata chalne par list ko halka sa refresh
    private fun infoRefresh() {
        if (infoPosted) return
        infoPosted = true
        ui.postDelayed({
            infoPosted = false
            curAdapter?.notifyDataSetChanged()
        }, 600)
    }

    // ================= media load (background thread) =================
    private fun queryMedia(video: Boolean, deepScan: Boolean = true): List<V> {
        val base = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val proj = if (video) arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT
        ) else arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED
        )
        val sel = if (video) null else MediaStore.Audio.Media.IS_MUSIC + " != 0"
        val out = ArrayList<V>()
        contentResolver.query(base, proj, sel, null, null)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val durationCol = c.getColumnIndex(MediaStore.MediaColumns.DURATION)
            val sizeCol = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val pathCol = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val dateCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
            val widthCol = if (video) c.getColumnIndex(MediaStore.MediaColumns.WIDTH) else -1
            val heightCol = if (video) c.getColumnIndex(MediaStore.MediaColumns.HEIGHT) else -1
            while (c.moveToNext()) {
                val dur = if (durationCol >= 0) c.getLong(durationCol) else 0L
                val sz = if (sizeCol >= 0) c.getLong(sizeCol) else 0L
                if (sz <= 0L || (!video && dur <= 0L && sz < 4096L)) continue
                val w = if (widthCol >= 0) c.getInt(widthCol) else 0
                val h = if (heightCol >= 0) c.getInt(heightCol) else 0
                out.add(
                    V(
                        if (nameCol >= 0) c.getString(nameCol) ?: "media" else "media",
                        ContentUris.withAppendedId(base, c.getLong(idCol)),
                        dur,
                        sz,
                        if (pathCol >= 0) c.getString(pathCol) ?: "" else "",
                        if (dateCol >= 0) c.getLong(dateCol) else 0L,
                        w, h
                    )
                )
            }
        }
        // MediaStore can expose duplicate audio rows for the same file (often one stale 0-byte row).
        // Filename includes the extension, so MP3 and M4A versions remain separate entries.
        val unique = if (video) out else out
            .groupBy { (it.folder.trim('/') + "/" + it.name).lowercase(java.util.Locale.ROOT) }
            .values
            .map { copies -> copies.maxWithOrNull(
                compareBy<V> { it.size > 0L }
                    .thenBy { it.size }
                    .thenBy { it.dur }
                    .thenBy { it.date }
            ) ?: copies.first() }
        if (video && deepScan) return appendDeepVideos(unique)
        return sortList(unique)
    }

    private fun appendDeepVideos(baseList: List<V>): List<V> {
        val out = ArrayList(baseList)
        run {
            val vidExts = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "flv", "ts", "m2ts", "3gp", "wmv", "mpg", "mpeg", "ogv", "vob", "f4v")
            val seenKey = HashSet<String>()
            for (v in out) seenKey.add((v.folder.trim('/') + "/" + v.name).lowercase(java.util.Locale.ROOT))
            val seenNameSize = HashSet<String>()
            for (v in out) seenNameSize.add(v.name.lowercase(java.util.Locale.ROOT) + "|" + v.size)

            // Pass 2: MediaStore.Files for MKV/WebM/TS files skipped by MediaStore.Video
            try {
                val filesUri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
                val fProj = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DURATION,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.WIDTH,
                    MediaStore.MediaColumns.HEIGHT
                )
                contentResolver.query(filesUri, fProj, MediaStore.MediaColumns.SIZE + " > 4096", null, null)?.use { c ->
                    val idC = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nmC = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val duC = c.getColumnIndex(MediaStore.MediaColumns.DURATION)
                    val szC = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val paC = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    val dtC = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                    val wC = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                    val hC = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                    while (c.moveToNext()) {
                        val nm = if (nmC >= 0) c.getString(nmC) ?: continue else continue
                        val ext = nm.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                        if (ext !in vidExts) continue
                        val fld = if (paC >= 0) c.getString(paC) ?: "" else ""
                        val sz = if (szC >= 0) c.getLong(szC) else 0L
                        val k1 = (fld.trim('/') + "/" + nm).lowercase(java.util.Locale.ROOT)
                        val k2 = nm.lowercase(java.util.Locale.ROOT) + "|" + sz
                        if (k1 in seenKey || k2 in seenNameSize) continue
                        seenKey.add(k1); seenNameSize.add(k2)
                        out.add(V(
                            nm,
                            ContentUris.withAppendedId(filesUri, c.getLong(idC)),
                            if (duC >= 0) c.getLong(duC) else 0L,
                            sz, fld,
                            if (dtC >= 0) c.getLong(dtC) else 0L,
                            if (wC >= 0) c.getInt(wC) else 0,
                            if (hC >= 0) c.getInt(hC) else 0
                        ))
                    }
                }
            } catch (_: Exception) {}

            // Pass 3: Direct filesystem scan when All Files Access is granted
            if (hasAllFilesAccess()) {
                try {
                    val rootDir = android.os.Environment.getExternalStorageDirectory()
                    val rootPrefix = rootDir.absolutePath.trimEnd('/') + "/"
                    val toScan = ArrayList<String>()
                    val stack = ArrayDeque<java.io.File>()
                    stack.add(rootDir)
                    while (stack.isNotEmpty()) {
                        val dir = stack.removeLast()
                        val kids = dir.listFiles() ?: continue
                        for (f in kids) {
                            val fn = f.name
                            if (f.isDirectory) {
                                if (fn.startsWith(".")) continue
                                val rel = f.absolutePath.removePrefix(rootPrefix)
                                if (rel.equals("Android/data", true) || rel.equals("Android/obb", true)) continue
                                stack.add(f)
                            } else if (f.isFile && f.length() > 4096L) {
                                val ext = fn.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
                                if (ext !in vidExts) continue
                                val parentRel = (f.parentFile?.absolutePath ?: "").removePrefix(rootPrefix).trim('/')
                                val k1 = (parentRel + "/" + fn).lowercase(java.util.Locale.ROOT)
                                val k2 = fn.lowercase(java.util.Locale.ROOT) + "|" + f.length()
                                if (k1 in seenKey || k2 in seenNameSize) continue
                                seenKey.add(k1); seenNameSize.add(k2)
                                out.add(V(fn, Uri.fromFile(f), 0L, f.length(), if (parentRel.isEmpty()) "" else parentRel + "/", f.lastModified() / 1000L, 0, 0))
                                if (toScan.size < 40) toScan.add(f.absolutePath)
                            }
                        }
                    }
                    if (toScan.isNotEmpty()) {
                        android.media.MediaScannerConnection.scanFile(applicationContext, toScan.toTypedArray(), null, null)
                    }
                } catch (_: Exception) {}
            }
        }
        return sortList(out)
    }

    private fun sortList(l: List<V>): List<V> {
        val asc = Prefs.sortAsc(this)
        val sorted = when (Prefs.sortMode(this)) {
            1 -> l.sortedBy { it.name.lowercase() }
            2 -> l.sortedBy { it.size }
            3 -> l.sortedBy { it.dur }
            else -> l.sortedBy { it.date }
        }
        return if (asc) sorted else sorted.reversed()
    }

    private fun mediaCacheFile(): java.io.File = java.io.File(cacheDir, "media_list_cache_v1.bin")

    private fun readDiskThumbFast(key: String): Bitmap? {
        return try {
            val digest = java.security.MessageDigest.getInstance("MD5").digest(key.toByteArray())
            val hex = digest.joinToString("") { "%02x".format(it) }
            val f = java.io.File(java.io.File(cacheDir, "thumbs_v5"), "$hex.jpg")
            if (!f.exists() || f.length() <= 0L) return null
            val opts = android.graphics.BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts)
            bmp?.prepareToDraw()
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun warmupVisibleDiskThumbs(list: List<V>, awaitMs: Long = 0L) {
        if (list.isEmpty()) return
        val firstBatch = if (awaitMs > 0L) list.take(12) else emptyList()
        val restBatch = if (awaitMs > 0L) list.drop(12) else list
        if (firstBatch.isNotEmpty()) {
            val latch = java.util.concurrent.CountDownLatch(firstBatch.size)
            for (v in firstBatch) {
                val key = v.uri.toString()
                if (cache.get(key) != null) {
                    latch.countDown()
                    continue
                }
                pool.execute {
                    try {
                        PerfBoost.registerWorkerTid(android.os.Process.myTid()); android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
                        if (cache.get(key) == null) {
                            val bmp = readDiskThumbFast(key)
                            if (bmp != null) cache.put(key, bmp)
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            try { latch.await(awaitMs, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
        }
        for (v in restBatch.asReversed()) {
            val key = v.uri.toString()
            if (cache.get(key) != null) continue
            pool.execute {
                PerfBoost.registerWorkerTid(android.os.Process.myTid()); android.os.Process.setThreadPriority(if (PerfBoost.isLaunchTurboActive()) android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY else android.os.Process.THREAD_PRIORITY_DISPLAY)
                if (cache.get(key) != null) return@execute
                val bmp = readDiskThumbFast(key)
                if (bmp != null) publishThumb(key, bmp)
            }
        }
    }

    private fun saveDiskMediaCache(vids: List<V>, auds: List<V>) {
        try {
            val target = mediaCacheFile()
            val tmp = java.io.File(cacheDir, "media_list_cache_v1.tmp")
            java.io.DataOutputStream(java.io.BufferedOutputStream(java.io.FileOutputStream(tmp))).use { out ->
                out.writeInt(0x4C504D31)
                out.writeInt(vids.size)
                for (v in vids) {
                    out.writeUTF(v.name)
                    out.writeUTF(v.uri.toString())
                    out.writeLong(v.dur)
                    out.writeLong(v.size)
                    out.writeUTF(v.folder)
                    out.writeLong(v.date)
                    out.writeInt(v.w)
                    out.writeInt(v.h)
                }
                out.writeInt(auds.size)
                for (a in auds) {
                    out.writeUTF(a.name)
                    out.writeUTF(a.uri.toString())
                    out.writeLong(a.dur)
                    out.writeLong(a.size)
                    out.writeUTF(a.folder)
                    out.writeLong(a.date)
                    out.writeInt(a.w)
                    out.writeInt(a.h)
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {}
    }

    private fun loadDiskMediaCache() {
        if (!hasPerm()) return
        try {
            val f = mediaCacheFile()
            if (!f.exists() || f.length() < 12L) return
            java.io.DataInputStream(java.io.BufferedInputStream(java.io.FileInputStream(f))).use { inp ->
                if (inp.readInt() != 0x4C504D31) return
                val vCount = inp.readInt().coerceIn(0, 50000)
                val vList = ArrayList<V>(vCount)
                for (i in 0 until vCount) {
                    vList.add(V(
                        inp.readUTF(),
                        Uri.parse(inp.readUTF()),
                        inp.readLong(),
                        inp.readLong(),
                        inp.readUTF(),
                        inp.readLong(),
                        inp.readInt(),
                        inp.readInt()
                    ))
                }
                val aCount = inp.readInt().coerceIn(0, 50000)
                val aList = ArrayList<V>(aCount)
                for (i in 0 until aCount) {
                    aList.add(V(
                        inp.readUTF(),
                        Uri.parse(inp.readUTF()),
                        inp.readLong(),
                        inp.readLong(),
                        inp.readUTF(),
                        inp.readLong(),
                        inp.readInt(),
                        inp.readInt()
                    ))
                }
                videos = sortList(vList)
                audios = sortList(aList)
                if (videos.isNotEmpty() || audios.isNotEmpty()) {
                    initialLoadDone = true
                    warmupVisibleDiskThumbs(videos.take(96), awaitMs = 120L)
                    warmupVisibleDiskThumbs(audios.take(24))
                }
            }
        } catch (_: Exception) {}
    }

    private fun reloadMedia() {
        if (!hasPerm()) {
            swipeRefresh?.isRefreshing = false
            return
        }
        if (!mediaLoadRunning.compareAndSet(false, true)) return
        loading = true
        val hadVideos = videos.isNotEmpty()
        val hadAudios = audios.isNotEmpty()
        loader.execute {
            var error: Exception? = null
            var changed = false
            try {
                val fastVideos = queryMedia(true, deepScan = false)
                val fastAudios = queryMedia(false, deepScan = false)
                if (!hadVideos || !hadAudios) {
                    val vNow = if (!hadVideos) fastVideos else videos
                    val aNow = if (!hadAudios) fastAudios else audios
                    if (vNow != videos || aNow != audios) {
                        videos = vNow
                        audios = aNow
                        changed = true
                        initialLoadDone = true
                        saveDiskMediaCache(vNow, aNow)
                        warmupVisibleDiskThumbs(vNow.take(16))
                        runOnUiThread {
                            if (!isFinishing && !inSettings && ::listHolder.isInitialized) {
                                renderList()
                            }
                        }
                    }
                }
                val fullVideos = appendDeepVideos(fastVideos)
                if (fullVideos != videos || fastAudios != audios) {
                    videos = fullVideos
                    audios = fastAudios
                    changed = true
                    saveDiskMediaCache(fullVideos, fastAudios)
                }
                initialLoadDone = true
                prewarmAllThumbnails(fullVideos)
            } catch (e: Exception) {
                error = e
            } finally {
                loading = false
                mediaLoadRunning.set(false)
            }
            runOnUiThread {
                swipeRefresh?.isRefreshing = false
                if (!isFinishing && !inSettings && ::listHolder.isInitialized) {
                    if (changed || (videos.isEmpty() && audios.isEmpty())) {
                        renderList()
                    }
                    if (error != null) toast("Media list refresh failed. Please check permission and try again.")
                }
            }
        }
    }

    private fun refreshContainer(content: View, accent: Int): SwipeRefreshLayout {
        fun canAnyChildScrollUp(v: View?): Boolean {
            if (v == null || v.visibility != View.VISIBLE) return false
            if (v is ListView) {
                if (v.childCount > 0 && (v.firstVisiblePosition > 0 || v.getChildAt(0).top < v.paddingTop)) {
                    return true
                }
            } else if (v is ScrollView) {
                if (v.scrollY > 0) return true
            } else if (v.canScrollVertically(-1)) {
                return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (canAnyChildScrollUp(v.getChildAt(i))) return true
                }
            }
            return false
        }
        val swipe = object : SwipeRefreshLayout(this) {
            private var allowPull = false
            override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    val inTopHalf = height <= 0 || ev.y <= height * 0.5f
                    allowPull = inTopHalf && !canAnyChildScrollUp(content)
                }
                if (!allowPull) return false
                return super.onInterceptTouchEvent(ev)
            }
        }
        swipe.setColorSchemeColors(accent, Theme.rgbNow(120f), Theme.rgbNow(240f))
        swipe.isEnabled = !selectMode
        swipe.setDistanceToTriggerSync((130 * resources.displayMetrics.density).toInt())
        swipe.setOnChildScrollUpCallback { _, child -> canAnyChildScrollUp(child) }
        swipe.setOnRefreshListener {
            if (selectMode) {
                swipe.isRefreshing = false
            } else {
                reloadMedia()
            }
        }
        swipe.addView(content, ViewGroup.LayoutParams(MP, MP))
        swipeRefresh = swipe
        return swipe
    }

    // ================= play =================
    private fun playList(list: List<V>, index: Int) {
        if (index < 0 || index >= list.size) return
        hideSearchKeyboard()
        saveListScroll()
        Prefs.setAudioModeSession(this, false)
        AudioActivity.audioModeSession = false
        val cur = list[index]
        val aud = isAudio(cur.uri)
        val fullQ = list.filter { isAudio(it.uri) == aud }
        val rawQi = fullQ.indexOfFirst { it.uri == cur.uri }.coerceAtLeast(0)
        // Pass 100% full queue via Engine memory (no 250-item cap, no Binder TransactionTooLargeException)
        val qToken = Engine.stageQueue(fullQ.map { it.uri }, fullQ.map { it.name }, rawQi)
        val cls: Class<*> = if (aud) AudioActivity::class.java else Orient.videoClass(this, cur.uri)
        val i = Intent(this, cls).apply {
            data = cur.uri
            putExtra("qtok", qToken)
            putExtra("idx", rawQi)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            startActivity(i)
        } catch (_: Throwable) {
            try {
                val fb = Intent(this, if (aud) AudioActivity::class.java else PlayerActivity::class.java).apply {
                    data = cur.uri
                    putExtra("qtok", qToken)
                    putExtra("idx", rawQi)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(fb)
            } catch (_: Throwable) { }
        }
    }

    private fun scrollListToCurrentMedia() {
        val lv = curListView ?: return
        val curUri = Engine.items.getOrNull(Engine.idx) ?: return
        val listRef = shown
        val idx = listRef.indexOfFirst { it.uri == curUri }
        if (idx >= 0 && idx < lv.count) {
            lv.post {
                try {
                    lv.smoothScrollToPositionFromTop(idx, (lv.height * 0.25f).toInt().coerceAtLeast(0), 220)
                } catch (_: Throwable) {
                    try { lv.setSelection(idx) } catch (_: Throwable) { }
                }
            }
        }
    }

    private fun openLatestMedia() {
        if (Engine.active && Engine.items.isNotEmpty()) {
            openNowPlaying()
            return
        }
        val lastStr = Prefs.lastPlayedUri(this)
        if (!lastStr.isNullOrEmpty()) {
            val u = Uri.parse(lastStr)
            val vIdx = videos.indexOfFirst { it.uri == u }
            if (vIdx >= 0) {
                playList(videos, vIdx)
                return
            }
            val aIdx = audios.indexOfFirst { it.uri == u }
            if (aIdx >= 0) {
                playList(audios, aIdx)
                return
            }
            try {
                val cls: Class<*> = Orient.videoClass(this, u)
                val i = Intent(this, cls).apply {
                    data = u
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(i)
            } catch (_: Throwable) { }
        } else if (videos.isNotEmpty()) {
            playList(videos, 0)
        } else if (audios.isNotEmpty()) {
            playList(audios, 0)
        }
    }

    private fun openNowPlaying() {
        val inAudioMode = Prefs.audioModeSession(this) || AudioActivity.audioModeSession
        val openVideo = Engine.isVideo && !inAudioMode
        val curUri = Engine.items.getOrNull(Engine.idx)
        if (openVideo) {
            Bg.restoreVideo()
        }
        val cls: Class<*> =
            if (openVideo) Orient.videoClass(this, curUri)
            else AudioActivity::class.java
        val i = Intent(this, cls)
        i.data = curUri
        i.putExtra("cont", true)
        if (openVideo) i.putExtra("returnToVideo", true)
        else if (Engine.isVideo) i.putExtra("fromVideo", true)
        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(i)
    }

    private fun openFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
        startActivityForResult(i, 2)
    }

    private fun pickWall() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "image/*"
        startActivityForResult(i, 3)
    }

    private fun openStreamOrMagnet(raw: String) {
        val u = raw.trim()
        val low = u.lowercase()
        when {
            low.startsWith("magnet:?") || low.endsWith(".torrent") || low.contains(".torrent?") -> {
                try {
                    val base = Intent(Intent.ACTION_VIEW, Uri.parse(u))
                    val others = packageManager.queryIntentActivities(base, 0)
                        .filter { it.activityInfo?.packageName != packageName }
                    if (others.isNotEmpty()) {
                        val ai = others[0].activityInfo
                        val ext = Intent(Intent.ACTION_VIEW, Uri.parse(u)).apply {
                            setClassName(ai.packageName, ai.name)
                        }
                        startActivity(ext)
                    } else {
                        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("Magnet Link", u))
                        toast("Magnet link ready (copied). Install a torrent engine app to stream P2P torrents.")
                    }
                } catch (_: Exception) {
                    toast("Unable to open magnet/torrent link")
                }
            }
            low.startsWith("http://") || low.startsWith("https://") || low.startsWith("rtsp://") -> {
                val i = Intent(this, PlayerActivity::class.java)
                i.data = Uri.parse(u)
                startActivity(i)
            }
            else -> toast("Enter a valid magnet, HTTP, HTTPS, RTSP, or .torrent URL")
        }
    }

    private fun streamDialog(prefill: String? = null) {
        val et = EditText(this)
        et.hint = "Enter the magnet, HTTP or the url of torrent"
        et.setSingleLine(true)
        var initial = prefill?.trim() ?: ""
        if (initial.isEmpty()) {
            try {
                val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: ""
                if (clip.startsWith("http://", true) || clip.startsWith("https://", true) ||
                    clip.startsWith("rtsp://", true) || clip.startsWith("magnet:?", true) ||
                    clip.endsWith(".torrent", true)
                ) initial = clip
            } catch (_: Exception) {}
        }
        if (initial.isNotEmpty()) {
            et.setText(initial)
            et.setSelection(initial.length)
        }
        val pad = LinearLayout(this)
        pad.orientation = LinearLayout.VERTICAL
        pad.setPadding(dp(18), dp(10), dp(18), dp(4))
        pad.addView(et)
        AlertDialog.Builder(this)
            .setTitle("Magnet / HTTP / Torrent Stream")
            .setView(pad)
            .setPositiveButton("Play") { _, _ ->
                val u = et.text.toString().trim()
                if (u.isNotEmpty()) openStreamOrMagnet(u)
                else toast("Enter a magnet, HTTP, or torrent URL")
            }
            .setNeutralButton("Paste") { _, _ ->
                try {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: ""
                    if (clip.isNotEmpty()) streamDialog(clip)
                    else toast("Clipboard is empty")
                } catch (_: Exception) {}
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun shareUris(uris: List<Uri>) {
        val valid = uris.filter { it.scheme != "file" }
        val list = if (valid.isNotEmpty()) valid else uris
        if (list.isEmpty()) {
            toast("Select videos first")
            return
        }
        try {
            if (list.size == 1) {
                val u = list[0]
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = if (isAudio(u)) "audio/*" else "video/*"
                    putExtra(Intent.EXTRA_STREAM, u)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Share"))
            } else {
                val allAud = list.all { isAudio(it) }
                val allVid = list.none { isAudio(it) }
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = when {
                        allAud -> "audio/*"
                        allVid -> "video/*"
                        else -> "*/*"
                    }
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(list))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Share ${list.size} items"))
            }
        } catch (_: Exception) {
            toast("Unable to share selected file(s)")
        }
    }

    private fun rowMenu(chosen: Item) {
        val u = chosen.uri ?: return
        val v = shown.firstOrNull { it.uri == u } ?: return
        val fav = Prefs.isFav(this, u.toString())
        val aud = isAudio(u)
        val opts = if (aud) arrayOf(
            "Details / Info",
            "Select (tick)",
            "Play",
            "Share",
            if (fav) "Remove from Playlist" else "Add to Playlist",
            "Delete"
        ) else arrayOf(
            "Details / Info",
            "Select (tick)",
            "Play",
            "Share",
            if (fav) "Remove from Playlist" else "Add to Playlist",
            "Convert to Audio",
            "Delete"
        )
        AlertDialog.Builder(this)
            .setTitle(v.name)
            .setItems(opts) { _, i ->
                when (i) {
                    0 -> VideoInfo.show(this, u, v.name)
                    1 -> {
                        selectMode = true
                        selected.add(u.toString())
                        showHome()
                    }
                    2 -> playList(shown, shown.indexOfFirst { it.uri == u })
                    3 -> shareUris(listOf(u))
                    4 -> {
                        val added = Prefs.toggleFav(this, u.toString())
                        toast(if (added) "Added to Playlist" else "Removed from Playlist")
                        if (tab == 3) showHome()
                    }
                    5 -> if (aud) {
                        selected.clear()
                        selected.add(u.toString())
                        confirmDelete()
                    } else {
                        Hooks.convert(this, listOf(u), listOf(v.name), null)
                    }
                    6 -> {
                        selected.clear()
                        selected.add(u.toString())
                        confirmDelete()
                    }
                    else -> {}
                }
            }
            .show()
    }

    // ================= select + delete =================
    private fun toggleSel(u: Uri?) {
        if (u == null) return
        val k = u.toString()
        if (selected.contains(k)) selected.remove(k) else selected.add(k)
        updateSelCount()
    }

    private fun updateSelCount() {
        selCountTv?.text = selected.size.toString() + " selected"
        curAdapter?.notifyDataSetChanged()
    }

    private fun selectAll() {
        val allShownSelected = shown.isNotEmpty() && shown.all { selected.contains(it.uri.toString()) }
        if (allShownSelected) {
            for (v in shown) selected.remove(v.uri.toString())
        } else {
            for (v in shown) selected.add(v.uri.toString())
        }
        updateSelCount()
    }

    private fun exitSelect() {
        selectMode = false
        conversionSelectMode = false
        selected.clear()
        showHome()
    }

    private fun favSelected() {
        if (selected.isEmpty()) {
            toast("Tick some items first")
            return
        }
        var n = 0
        for (k in selected) {
            if (!Prefs.isFav(this, k)) {
                Prefs.toggleFav(this, k)
                n++
            }
        }
        toast(n.toString() + " item(s) added to Playlist")
        exitSelect()
    }

    private fun confirmDelete() {
        if (selected.isEmpty()) {
            toast("Tick some items first")
            return
        }
        val cnt = selected.size
        val opts = arrayOf(
            "Normal Delete ($cnt file${if (cnt > 1) "s" else ""})",
            "Permanent Shred Delete (No Recovery)"
        )
        AlertDialog.Builder(this)
            .setTitle("Delete $cnt file${if (cnt > 1) "s" else ""}?")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> doDelete()
                    1 -> confirmHardShred()
                }
            }
            .setNegativeButton("Cancel") { _, _ -> if (!selectMode) selected.clear() }
            .setOnCancelListener { if (!selectMode) selected.clear() }
            .show()
    }

    private fun confirmHardShred() {
        if (Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this)
                .setTitle("All Files Access Required")
                .setMessage("3-Pass Hard Shred ke liye 'All Files Access' permission on karein taaki file ke andar ka data overwrite ho sake.")
                .setPositiveButton("Allow Now") { _, _ ->
                    try {
                        val intent = Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(intent)
                    } catch (_: Exception) {
                        try {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                        } catch (_: Exception) {}
                    }
                }
                .setNegativeButton("Cancel") { _, _ -> if (!selectMode) selected.clear() }
                .show()
            return
        }
        val cnt = selected.size
        AlertDialog.Builder(this)
            .setTitle("Permanent Shred Delete?")
            .setMessage("$cnt file(s) ko 3-Pass (0x00 / 0xFF / Random) se overwrite karke hamesha ke liye mita diya jayega. Kisi bhi recovery software se wapas nahi aayegi.")
            .setPositiveButton("Shred Now") { _, _ -> doHardShred() }
            .setNegativeButton("Cancel") { _, _ -> if (!selectMode) selected.clear() }
            .show()
    }

    private fun shredSingleFile(f: java.io.File, onStatus: (String) -> Unit): Boolean {
        if (!f.exists() || !f.isFile) return false
        val sr = java.security.SecureRandom()
        val buf = ByteArray(256 * 1024)
        try {
            java.io.RandomAccessFile(f, "rw").use { raf ->
                val total = raf.length()
                if (total > 0L) {
                    for (pass in 1..3) {
                        raf.seek(0L)
                        var written = 0L
                        var chunks = 0
                        if (pass == 1) buf.fill(0)
                        else if (pass == 2) buf.fill(0xFF.toByte())
                        var lastPct = -1
                        while (written < total) {
                            if (pass == 3 && chunks % 4 == 0) sr.nextBytes(buf)
                            val n = minOf(buf.size.toLong(), total - written).toInt()
                            raf.write(buf, 0, n)
                            written += n
                            chunks++
                            val pct = ((written * 100L) / total).toInt()
                            if (pct != lastPct && pct % 10 == 0) {
                                lastPct = pct
                                onStatus("Pass $pass/3 ($pct%)")
                            }
                        }
                        raf.fd.sync()
                    }
                    raf.setLength(0L)
                    raf.fd.sync()
                }
            }
            val parent = f.parentFile
            val randName = ".shred_" + java.lang.Long.toHexString(sr.nextLong()) + ".tmp"
            val renamed = if (parent != null) java.io.File(parent, randName) else null
            return if (renamed != null && f.renameTo(renamed)) {
                renamed.delete()
            } else {
                f.delete()
            }
        } catch (_: Exception) {
            return false
        }
    }

    private fun shredThumbCache(key: String) {
        try {
            val digest = java.security.MessageDigest.getInstance("MD5").digest(key.toByteArray())
            val hex = digest.joinToString("") { "%02x".format(it) }
            for (dirName in arrayOf("thumbs_v5", "thumbs_v4")) {
                val tf = java.io.File(java.io.File(cacheDir, dirName), "$hex.jpg")
                if (tf.exists()) shredSingleFile(tf) {}
            }
        } catch (_: Exception) {}
    }

    private fun doHardShred() {
        val uris = selected.map { Uri.parse(it) }
        if (uris.isEmpty()) return
        if (Engine.active && Engine.items.isNotEmpty() && selected.contains(Engine.cur().toString())) {
            Engine.stopAll(this)
        }

        val appCtx = applicationContext
        val taskId = "shred_${System.currentTimeMillis()}"
        val hidden = java.util.concurrent.atomic.AtomicBoolean(false)
        val doneRef = java.util.concurrent.atomic.AtomicBoolean(false)
        val curMsg = java.util.concurrent.atomic.AtomicReference("Shredding 1/${uris.size}...")
        val curPct = java.util.concurrent.atomic.AtomicInteger(0)
        val activeDlg = java.util.concurrent.atomic.AtomicReference<AlertDialog?>(null)
        val activeMsgTv = java.util.concurrent.atomic.AtomicReference<TextView?>(null)
        val activeBar = java.util.concurrent.atomic.AtomicReference<android.widget.ProgressBar?>(null)

        fun showShredDialog(hostAct: android.app.Activity) {
            if (doneRef.get() || hostAct.isFinishing || hostAct.isDestroyed) return
            ui.post {
                if (doneRef.get() || hostAct.isFinishing || hostAct.isDestroyed) return@post
                try { activeDlg.get()?.let { if (it.isShowing) it.dismiss() } } catch (_: Exception) {}
                hidden.set(false)
                val dens = hostAct.resources.displayMetrics.density
                fun dpx(v: Int) = (v * dens).toInt()
                val box = LinearLayout(hostAct).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dpx(20), dpx(18), dpx(20), dpx(12))
                }
                val msgTv = TextView(hostAct).apply {
                    text = curMsg.get()
                    textSize = 14f
                    setPadding(0, 0, 0, dpx(10))
                }
                val pb = android.widget.ProgressBar(hostAct, null, android.R.attr.progressBarStyleHorizontal).apply {
                    if (uris.size <= 1) {
                        isIndeterminate = true
                    } else {
                        isIndeterminate = false
                        max = 100
                        progress = curPct.get().coerceIn(0, 100)
                    }
                }
                box.addView(msgTv)
                box.addView(pb, LinearLayout.LayoutParams(MP, WC))

                val d = AlertDialog.Builder(hostAct)
                    .setTitle("Permanent Shredding...")
                    .setView(box)
                    .setCancelable(true)
                    .setPositiveButton("Hide (Background)") { dialog, _ ->
                        hidden.set(true)
                        activeDlg.set(null)
                        activeMsgTv.set(null)
                        activeBar.set(null)
                        dialog.dismiss()
                        android.widget.Toast.makeText(appCtx, "Deleting in background... Long-press Love Player to view.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .create()
                d.setOnCancelListener {
                    hidden.set(true)
                    activeDlg.set(null)
                    activeMsgTv.set(null)
                    activeBar.set(null)
                    android.widget.Toast.makeText(appCtx, "Deleting in background... Long-press Love Player to view.", android.widget.Toast.LENGTH_SHORT).show()
                }
                activeMsgTv.set(msgTv)
                activeBar.set(pb)
                activeDlg.set(d)
                d.show()
            }
        }

        fun updateShredStatus(text: String, pct: Int) {
            curMsg.set(text)
            curPct.set(pct)
            BgTaskHub.startOrUpdate(taskId, "Shredding Files", text, if (uris.size <= 1) -1 else pct)
            ui.post {
                if (!hidden.get() && activeDlg.get()?.isShowing == true) {
                    activeMsgTv.get()?.text = text
                    if (uris.size > 1) activeBar.get()?.progress = pct.coerceIn(0, 100)
                }
            }
        }

        BgTaskHub.startOrUpdate(
            taskId,
            "Shredding Files",
            "1/${uris.size}",
            if (uris.size <= 1) -1 else 0
        ) { host -> showShredDialog(host) }
        showShredDialog(this)

        Thread {
            var shredded = 0
            val fallback = ArrayList<Uri>()
            try {
            for ((idx, u) in uris.withIndex()) {
                val label = "File ${idx + 1}/${uris.size}"
                updateShredStatus("$label \u2022 Starting...", ((idx * 100) / uris.size).coerceIn(0, 99))
                var path: String? = if (u.scheme == "file") u.path else null
                if (path.isNullOrBlank()) {
                    try {
                        contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                            if (c.moveToFirst()) path = c.getString(0)
                        }
                    } catch (_: Exception) {}
                }
                var ok = false
                if (!path.isNullOrBlank()) {
                    val f = java.io.File(path!!)
                    ok = shredSingleFile(f) { st -> updateShredStatus("$label \u2022 $st", ((idx * 100) / uris.size).coerceIn(0, 99)) }
                    if (ok) {
                        try { contentResolver.delete(u, null, null) } catch (_: Exception) {}
                        try { android.media.MediaScannerConnection.scanFile(this, arrayOf(path), null, null) } catch (_: Exception) {}
                    }
                }
                if (ok) {
                    shredded++
                    cache.remove(u.toString())
                    shredThumbCache(u.toString())
                } else {
                    fallback.add(u)
                }
            }
            } finally {
                doneRef.set(true)
                BgTaskHub.finish(taskId)
            }
            ui.post {
                try { activeDlg.get()?.let { if (it.isShowing) it.dismiss() } } catch (_: Exception) {}
                activeDlg.set(null); activeMsgTv.set(null); activeBar.set(null)
                if (fallback.isEmpty()) {
                    selected.clear()
                    selectMode = false
                    dirty = true
                    toast("Permanently shredded $shredded file(s)")
                    if (!isFinishing && !isDestroyed) showHome()
                } else {
                    selected.clear()
                    selected.addAll(fallback.map { it.toString() })
                    if (shredded > 0) toast("Shredded $shredded, ${fallback.size} need system delete")
                    if (!isFinishing && !isDestroyed) doDelete()
                }
            }
        }.start()
    }

    private val pendingDeleteUris = ArrayDeque<Uri>()
    private var deletingUri: Uri? = null

    private fun tryDirectFileDelete(u: Uri): Boolean {
        try {
            contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val p = c.getString(0)
                    if (!p.isNullOrEmpty()) {
                        val f = java.io.File(p)
                        if (f.exists() && f.delete()) {
                            try { contentResolver.delete(u, null, null) } catch (_: Exception) { }
                            return true
                        }
                    }
                }
            }
        } catch (_: Exception) { }
        return false
    }

    private fun deleteNextPending() {
        while (pendingDeleteUris.isNotEmpty()) {
            val u = pendingDeleteUris.removeFirst()
            try {
                val rows = contentResolver.delete(u, null, null)
                if (rows <= 0) tryDirectFileDelete(u)
            } catch (se: SecurityException) {
                if (Build.VERSION.SDK_INT >= 29 && se is android.app.RecoverableSecurityException) {
                    deletingUri = u
                    try {
                        startIntentSenderForResult(
                            se.userAction.actionIntent.intentSender,
                            10, null, 0, 0, 0
                        )
                        return
                    } catch (ex: Exception) {
                        toast("Delete failed: " + ex.message)
                        return
                    }
                } else if (!tryDirectFileDelete(u)) {
                    toast("Delete failed: " + se.message)
                    return
                }
            } catch (e: Exception) {
                toast("Delete failed: " + e.message)
                return
            }
        }
        deletingUri = null
        afterDelete()
    }

    private fun doDelete() {
        val uris = selected.map { Uri.parse(it) }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val pi = MediaStore.createDeleteRequest(contentResolver, uris)
                startIntentSenderForResult(pi.intentSender, 9, null, 0, 0, 0)
            } else {
                pendingDeleteUris.clear()
                pendingDeleteUris.addAll(uris)
                deletingUri = null
                deleteNextPending()
            }
        } catch (e: Exception) {
            toast("Delete failed: " + e.message)
        }
    }

    private fun afterDelete() {
        if (Engine.active && Engine.items.isNotEmpty() && selected.contains(Engine.cur().toString())) Engine.stopAll(this)
        selected.clear()
        selectMode = false
        dirty = true
        toast("Deleted")
        showHome()
    }

    private fun sortDialog() {
        val items = arrayOf(
            "Date: new to old", "Date: old to new",
            "Name: A to Z", "Name: Z to A",
            "Size: big to small", "Size: small to big",
            "Length: long to short", "Length: short to long"
        )
        val curMode = Prefs.sortMode(this).coerceIn(0, 3)
        val curAsc = Prefs.sortAsc(this)
        val curIdx = (curMode * 2 + if (curAsc) 1 else 0).coerceIn(0, items.lastIndex)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#0F1524"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), Color.parseColor("#00E5FF"))
            }
        }

        val titleTv = TextView(this).apply {
            text = "Sort by"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FFD740"))
            setPadding(dp(4), 0, dp(4), dp(10))
        }
        card.addView(titleTv)

        var dlg: AlertDialog? = null
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        for (i in items.indices) {
            val active = (i == curIdx)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor(if (active) "#1E3A3A" else "#161E31"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor(if (active) "#00E676" else "#26314A"))
                }
                setOnClickListener {
                    Prefs.setSortMode(this@MainActivity, i / 2)
                    Prefs.setSortAsc(this@MainActivity, i % 2 == 1)
                    dirty = true
                    dlg?.dismiss()
                    showHome()
                }
            }
            val labelTv = TextView(this).apply {
                text = items[i]
                textSize = 14.5f
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(Color.parseColor(if (active) "#00E676" else "#E6EEFF"))
            }
            val tickTv = TextView(this).apply {
                text = if (active) "\u2713" else ""
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#00E676"))
            }
            row.addView(labelTv, LinearLayout.LayoutParams(0, WC, 1f))
            row.addView(tickTv)
            listBox.addView(row, LinearLayout.LayoutParams(MP, WC).apply {
                bottomMargin = if (i < items.lastIndex) dp(7) else 0
            })
        }

        val scroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(listBox)
        }
        card.addView(scroll, LinearLayout.LayoutParams(MP, WC))

        val dialog = AlertDialog.Builder(this)
            .setView(card)
            .create()
        dlg = dialog
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((resources.displayMetrics.widthPixels * 0.88f).toInt(), WC)
        }
        dialog.show()
    }

    // ================= list rows =================
    private fun makeRow(): Pair<View, H> {
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(6), dp(6), dp(6), dp(6))

        val check = TextView(this)
        check.textSize = 22f
        check.setPadding(dp(2), 0, dp(10), 0)
        check.visibility = View.GONE
        row.addView(check)

        val box = FrameLayout(this)
        val thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.setBackgroundColor(0xFF1E1E2E.toInt())
        box.addView(thumb, FrameLayout.LayoutParams(MP, MP))

        val badge = TextView(this)
        badge.textSize = 11f
        badge.setTextColor(Color.WHITE)
        badge.setBackgroundColor(0xCC000000.toInt())
        badge.setPadding(dp(6), dp(2), dp(6), dp(2))
        val blp = FrameLayout.LayoutParams(WC, WC, Gravity.BOTTOM or Gravity.END)
        blp.setMargins(0, 0, dp(4), dp(4))
        box.addView(badge, blp)

        val rowWidth = if (Prefs.gridView(this)) dp(140) else dp(130)
        val rowHeight = if (Prefs.gridView(this)) dp(180) else dp(84)
        row.addView(box, LinearLayout.LayoutParams(rowWidth, rowHeight))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12), 0, 0, 0)
        val title = RgbTextView(this)
        title.textSize = 14f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        val sub = TextView(this)
        sub.textSize = 12f
        sub.maxLines = 2
        sub.ellipsize = TextUtils.TruncateAt.END
        val info = TextView(this)
        info.textSize = 11.5f
        info.setTypeface(null, Typeface.BOLD)
        info.visibility = View.GONE
        col.addView(title)
        col.addView(sub)
        col.addView(info)
        row.addView(col, LinearLayout.LayoutParams(0, WC, 1f))
        return Pair(row, H(check, thumb, badge, title, sub, info))
    }

    private fun makeAdapter(items: List<Item>, tc: Int, ac: Int): BaseAdapter {
        val audioSolidPalette = intArrayOf(
            0xFFFF6B6B.toInt(), 0xFFFFA94D.toInt(), 0xFFFFD43B.toInt(), 0xFF69DB7C.toInt(),
            0xFF38D9A9.toInt(), 0xFF3BC9DB.toInt(), 0xFF4DABF7.toInt(), 0xFF748FFC.toInt(),
            0xFF9775FA.toInt(), 0xFFDA77F2.toInt(), 0xFFF06595.toInt(), 0xFFFF8787.toInt(),
            0xFF20C997.toInt(), 0xFF15AABF.toInt(), 0xFF339AF0.toInt(), 0xFF5C7CFA.toInt(),
            0xFF845EF7.toInt(), 0xFFCC5DE8.toInt(), 0xFFE64980.toInt(), 0xFFFF922B.toInt(),
            0xFF82C91E.toInt(), 0xFF12B886.toInt(), 0xFF0CA678.toInt(), 0xFF1098AD.toInt(),
            0xFF228BE6.toInt(), 0xFF4263EB.toInt(), 0xFF6741D9.toInt(), 0xFF9C36B5.toInt(),
            0xFFD6336C.toInt(), 0xFFE8590C.toInt(), 0xFF66A80F.toInt(), 0xFF099268.toInt()
        ).filter { !metaColors.contains(it) }.shuffled()
        return object : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val holder: H
            val v: View
            if (convertView == null) {
                val pr = makeRow()
                v = pr.first
                holder = pr.second
                v.tag = holder
            } else {
                v = convertView
                holder = convertView.tag as H
            }
            val item = items[position]
            val isFolder = item.tag.startsWith("F:")
            val u = item.uri
            val isLast = !isFolder && u != null && u.toString() == Prefs.lastPlayedUri(this@MainActivity)
            v.setBackgroundColor(if (isLast) (ac and 0x00FFFFFF) or 0x33000000 else Color.TRANSPARENT)
            val tMode = Prefs.themeMode(this@MainActivity)
            holder.title.text = (if (isLast) "\u25B6 " else "") + item.title
            when (tMode) {
                "rgb" -> {
                    if (isFolder || (u != null && isAudio(u))) {
                        holder.title.setSolidColor(audioSolidPalette[position % audioSolidPalette.size])
                    } else {
                        holder.title.useRgbColors()
                        holder.title.setTextColor(if (isLast) ac else tc)
                    }
                }
                "pink" -> holder.title.setSolidColor(if (isLast) ac else tc)
                "dark" -> holder.title.setSolidColor(Color.WHITE)
                "light" -> holder.title.setSolidColor(Color.BLACK)
                "gradient" -> {
                    val gCol = when {
                        isLast -> ac
                        isFolder -> Color.parseColor("#38BDF8")
                        u != null && isAudio(u) -> Color.parseColor("#F472B6")
                        else -> Color.parseColor("#F3E8FF")
                    }
                    holder.title.setSolidColor(gCol)
                }
                else -> holder.title.setSolidColor(if (isLast) ac else tc)
            }
            if (u != null && !isFolder && !isAudio(u)) {
                val subText = android.text.SpannableString(item.sub)
                val pathEnd = item.sub.indexOf('\n').let { if (it < 0) item.sub.length else it }
                val sizeStart = item.sub.indexOf("Size:")
                val colFolder = when (tMode) {
                    "pink" -> Color.parseColor("#F472B6")
                    "dark" -> Color.WHITE
                    "light" -> Color.BLACK
                    "gradient" -> Color.parseColor("#C4B5FD")
                    "none" -> Color.parseColor("#94A3B8")
                    else -> metaColors[0]
                }
                val colSize = when (tMode) {
                    "pink" -> Color.parseColor("#F9A8D4")
                    "dark" -> Color.WHITE
                    "light" -> Color.BLACK
                    "gradient" -> Color.parseColor("#67E8F9")
                    "none" -> Color.parseColor("#CBD5E1")
                    else -> metaColors[1]
                }
                if (pathEnd > 0) {
                    subText.setSpan(
                        android.text.style.ForegroundColorSpan(colFolder),
                        0, pathEnd, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                if (sizeStart >= 0) {
                    subText.setSpan(
                        android.text.style.ForegroundColorSpan(colSize),
                        sizeStart, item.sub.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                holder.sub.text = subText
            } else {
                holder.sub.text = item.sub
                holder.sub.setTextColor(when (tMode) {
                    "pink" -> Color.parseColor("#F472B6")
                    "dark" -> Color.WHITE
                    "light" -> Color.BLACK
                    "gradient" -> Color.parseColor("#C4B5FD")
                    else -> Color.parseColor("#AAB4C3")
                })
            }
            holder.badge.text = item.badge
            holder.badge.visibility = if (item.badge.isEmpty()) View.GONE else View.VISIBLE

            // Compact video quality + FPS + HDR; full dimensions remain in Video Details.
            if (u == null || isFolder || isAudio(u)) {
                holder.info.visibility = View.GONE
            } else {
                val inf = VideoInfo.cached(u)
                var s = item.res
                if (inf != null) {
                    if (inf.durMs > 0L && (item.badge == "0:00" || item.badge.isEmpty())) {
                        holder.badge.text = durStr(inf.durMs)
                        holder.badge.visibility = View.VISIBLE
                    }
                    if (inf.w > 0 && inf.h > 0) s = VideoInfo.listResLabel(inf.w, inf.h)
                    if (inf.fps > 0f) s += (if (s.isEmpty()) "" else "  \u2022  ") + VideoInfo.fpsLabel(inf.fps) + " fps"
                    if (inf.hdr != "SDR") s += (if (s.isEmpty()) "" else "  \u2022  ") + inf.hdr
                }
                val infoText = android.text.SpannableString(s)
                val colQuality = when (tMode) {
                    "pink" -> Color.parseColor("#FF80BF")
                    "dark" -> Color.WHITE
                    "light" -> Color.BLACK
                    "gradient" -> Color.parseColor("#FDE047")
                    "none" -> Color.parseColor("#FACC15")
                    else -> Color.parseColor("#FFEA00")
                }
                val colFps = when (tMode) {
                    "pink" -> Color.parseColor("#F9A8D4")
                    "dark" -> Color.WHITE
                    "light" -> Color.BLACK
                    "gradient" -> Color.parseColor("#67E8F9")
                    "none" -> Color.parseColor("#CBD5E1")
                    else -> metaColors[3]
                }
                val qualityLabel = if (inf != null && inf.w > 0 && inf.h > 0)
                    VideoInfo.listResLabel(inf.w, inf.h) else item.res
                val qualityStart = if (qualityLabel.isNotEmpty()) s.indexOf(qualityLabel) else -1
                if (qualityStart >= 0) {
                    infoText.setSpan(
                        android.text.style.ForegroundColorSpan(colQuality),
                        qualityStart, qualityStart + qualityLabel.length,
                        android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                val fpsLabel = if (inf != null && inf.fps > 0f)
                    VideoInfo.fpsLabel(inf.fps) + " fps" else ""
                val fpsStart = if (fpsLabel.isNotEmpty()) s.indexOf(fpsLabel) else -1
                if (fpsStart >= 0) {
                    infoText.setSpan(
                        android.text.style.ForegroundColorSpan(colFps),
                        fpsStart, fpsStart + fpsLabel.length,
                        android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                holder.info.text = infoText
                holder.info.setTextColor(when (tMode) {
                    "pink" -> Color.parseColor("#F9A8D4")
                    "dark" -> Color.WHITE
                    "light" -> Color.BLACK
                    else -> Color.parseColor("#AAB4C3")
                })
                holder.info.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
                if (inf == null) VideoInfo.probeAsync(this@MainActivity, u) {
                    val pInf = VideoInfo.cached(u)
                    if (pInf != null && pInf.durMs > 0L) {
                        val curV = videos
                        val hit = curV.indexOfFirst { it.uri == u && it.dur <= 0L }
                        if (hit >= 0) {
                            val updated = ArrayList(curV)
                            val oldV = updated[hit]
                            updated[hit] = oldV.copy(
                                dur = pInf.durMs,
                                w = if (oldV.w > 0) oldV.w else pInf.w,
                                h = if (oldV.h > 0) oldV.h else pInf.h
                            )
                            videos = updated
                            loader.execute { saveDiskMediaCache(videos, audios) }
                        }
                    }
                    ui.post { infoRefresh() }
                }
            }

            holder.check.visibility = if (selectMode && !isFolder) View.VISIBLE else View.GONE
            holder.check.setTextColor(ac)
            holder.check.text = if (u != null && selected.contains(u.toString())) "\u2611" else "\u2610"

            if (u != null) {
                val key = u.toString()
                holder.thumb.tag = key
                boundThumbs[holder.thumb] = key
                val cached = cache.get(key) ?: readDiskThumbFast(key)?.also { cache.put(key, it) }
                if (cached != null) {
                    holder.thumb.setImageBitmap(cached)
                } else {
                    holder.thumb.setImageBitmap(null)
                    if (fastInFlight.add(key)) {
                        pool.execute {
                            try {
                                PerfBoost.registerWorkerTid(android.os.Process.myTid()); android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
                                val aud = isAudio(u)
                                val dur = videos.firstOrNull { it.uri == u }?.dur ?: 0L
                                val b: Bitmap? = try {
                                    Media3ThumbExtractor.extractFast(this@MainActivity, u, aud, dur)
                                } catch (_: Exception) {
                                    null
                                }
                                if (b != null) {
                                    publishThumb(key, b)
                                } else if (!aud && av1InFlight.add(key)) {
                                    av1ThumbPool.execute {
                                        try {
                                            PerfBoost.registerWorkerTid(android.os.Process.myTid()); android.os.Process.setThreadPriority(if (PerfBoost.isLaunchTurboActive()) android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY else android.os.Process.THREAD_PRIORITY_DISPLAY)
                                            val b2 = try {
                                                Media3ThumbExtractor.extractAv1Fallback(this@MainActivity, u, dur)
                                            } catch (_: Exception) {
                                                null
                                            }
                                            if (b2 != null) publishThumb(key, b2)
                                        } finally {
                                            av1InFlight.remove(key)
                                        }
                                    }
                                }
                            } finally {
                                fastInFlight.remove(key)
                            }
                        }
                    }
                }
            } else {
                holder.thumb.setImageBitmap(null)
                holder.thumb.tag = null
                boundThumbs.remove(holder.thumb)
            }
            return v
        }
    }
    }

    private fun loadMediaThumb(u: Uri): Bitmap? {
        val dur = videos.firstOrNull { it.uri == u }?.dur ?: 0L
        return Media3ThumbExtractor.extract(this, u, isAudio(u), dur)
    }

    private fun publishThumb(key: String, bmp: Bitmap) {
        try { bmp.prepareToDraw() } catch (_: Exception) {}
        cache.put(key, bmp)
        runOnUiThread {
            for ((iv, tKey) in boundThumbs.entries.toList()) {
                if (tKey == key && iv.tag == key) {
                    iv.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun prewarmAllThumbnails(list: List<V>) {
        val gen = prewarmGen.incrementAndGet()
        val snapshot = list.toList()
        val burstCount = Math.min(24, snapshot.size)
        for (idx in 0 until burstCount) {
            val v = snapshot[idx]
            prewarmPool.execute {
                if (prewarmGen.get() != gen || isDestroyed || isFinishing) return@execute
                PerfBoost.registerWorkerTid(android.os.Process.myTid()); android.os.Process.setThreadPriority(if (PerfBoost.isLaunchTurboActive()) android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY else android.os.Process.THREAD_PRIORITY_DISPLAY)
                val key = v.uri.toString()
                if (cache.get(key) != null) return@execute
                val disk = readDiskThumbFast(key)
                if (disk != null) {
                    publishThumb(key, disk)
                    return@execute
                }
                try {
                    val fast = Media3ThumbExtractor.extractFast(this@MainActivity, v.uri, false, v.dur)
                    if (fast != null) {
                        publishThumb(key, fast)
                    } else if (av1InFlight.add(key)) {
                        av1ThumbPool.execute {
                            try {
                                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
                                val deep = Media3ThumbExtractor.extractAv1Fallback(this@MainActivity, v.uri, v.dur)
                                if (deep != null) publishThumb(key, deep)
                            } catch (_: Exception) {
                            } finally {
                                av1InFlight.remove(key)
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        if (snapshot.size > burstCount) {
            prewarmPool.execute {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                for (i in burstCount until snapshot.size) {
                    if (prewarmGen.get() != gen || isDestroyed || isFinishing) return@execute
                    val v = snapshot[i]
                    val key = v.uri.toString()
                    if (cache.get(key) != null || Media3ThumbExtractor.hasDiskCache(this@MainActivity, key)) continue
                    try {
                        val fast = Media3ThumbExtractor.extractFast(this@MainActivity, v.uri, false, v.dur)
                        if (fast != null) {
                            publishThumb(key, fast)
                        } else {
                            while ((fastInFlight.isNotEmpty() || av1InFlight.isNotEmpty()) && prewarmGen.get() == gen && !isDestroyed) {
                                try { Thread.sleep(100L) } catch (_: Exception) { break }
                            }
                            if (prewarmGen.get() != gen || isDestroyed || isFinishing) return@execute
                            val deep = Media3ThumbExtractor.extractAv1Fallback(this@MainActivity, v.uri, v.dur)
                            if (deep != null) publishThumb(key, deep)
                        }
                    } catch (_: Exception) {}
                }
            }
        }
    }

    // ================= mini player =================
    private fun refreshMini() {
        if (!::miniBar.isInitialized) return
        if (!Engine.active || inSettings || !Prefs.showMiniBar(this)) {
            miniBar.visibility = View.GONE
            return
        }
        miniBar.visibility = View.VISIBLE
        miniTitle.text = (if (Engine.isVideo) "\uD83C\uDFAC " else "\uD83C\uDFB5 ") + Engine.title
        miniPlay.text = if (Engine.isPlaying()) "\u23F8" else "\u25B6"
    }

    private fun buildMini(ac: Int): LinearLayout {
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(12), dp(4), dp(4), dp(4))
        val g = GradientDrawable()
        g.setColor(0x26000000)
        g.setStroke(dp(1), ac)
        g.cornerRadius = dp(14).toFloat()
        bar.background = g
        miniTitle = TextView(this)
        miniTitle.setTextColor(Color.WHITE)
        miniTitle.textSize = 13f
        miniTitle.maxLines = 1
        miniTitle.ellipsize = TextUtils.TruncateAt.END
        bar.addView(miniTitle, LinearLayout.LayoutParams(0, WC, 1f))
        bar.addView(sym("\u23EE", Color.WHITE) { Engine.prev(this) })
        miniPlay = sym("\u23F8", Color.WHITE) { Engine.toggle(this) }
        bar.addView(miniPlay)
        bar.addView(sym("\u23ED", Color.WHITE) { Engine.next(this); curAdapter?.notifyDataSetChanged(); scrollListToCurrentMedia() })
        bar.addView(sym("\u2715", Color.WHITE) { Engine.stopAll(this) })
        bar.setOnClickListener { openNowPlaying() }
        bar.visibility = View.GONE
        return bar
    }

    private fun showGestureGuideIfNeeded() {
        if (gestureGuideShowing || !hasPerm()) return
        val prefs = getSharedPreferences("rajplayer_gesture_guide", MODE_PRIVATE)
        if (prefs.getBoolean("shown", false)) return
        gestureGuideShowing = true
        GestureGuideDialog.show(this) {
            prefs.edit().putBoolean("shown", true).apply()
            gestureGuideShowing = false
        }
    }

    // ================= Home =================
    private fun showHome() {
        if (!inSettings) saveListScroll()
        inSettings = false
        val tc = Prefs.text(this)
        val ac = Prefs.accent(this)
        val ic = Prefs.iconColor(this)
        val rgbAcc = Prefs.themeMode(this) == "rgb" && !Prefs.hasOverride(this, Prefs.K_ACCENT)
        rgbTargets.clear()
        frame.removeAllViews()
        frame.setBackgroundColor(Prefs.bg(this))
        addWallpaper()
        addAtomic()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(32), dp(12), dp(8))

        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        if (selectMode) {
            head.addView(sym("\u2715", ic) { exitSelect() })
            val cnt = TextView(this)
            cnt.text = selected.size.toString() + " selected"
            cnt.textSize = 15.5f
            cnt.setSingleLine(true)
            cnt.ellipsize = TextUtils.TruncateAt.END
            cnt.setTextColor(tc)
            selCountTv = cnt
            head.addView(cnt, LinearLayout.LayoutParams(0, WC, 1f))
            head.addView(sym("\u2611", ic) { selectAll() })
            head.addView(SelectActionIcons.makeAction(this, SelectActionIcons.Kind.SHARE, "Share", tc) {
                val chosen = (shown + videos + audios).distinctBy { it.uri.toString() }
                    .filter { selected.contains(it.uri.toString()) }
                if (chosen.isEmpty()) toast("Select videos first")
                else shareUris(chosen.map { it.uri })
            })
            if (conversionSelectMode) {
                head.addView(sym("\uD83C\uDFB5", ic) {
                    val chosen = shown.filter { selected.contains(it.uri.toString()) }
                    if (chosen.isEmpty()) {
                        toast("Select videos first")
                    } else {
                        Hooks.convert(this, chosen.map { it.uri }, chosen.map { it.name }) {
                            dirty = true
                            exitSelect()
                        }
                    }
                })
            } else {
                head.addView(SelectActionIcons.makeAction(this, SelectActionIcons.Kind.FAVORITE, "Favorite", tc) {
                    favSelected()
                })
                head.addView(SelectActionIcons.makeAction(this, SelectActionIcons.Kind.DELETE, "Delete", tc) {
                    confirmDelete()
                })
            }
        } else {
            selCountTv = null
            val brandRow = LinearLayout(this)
            brandRow.orientation = LinearLayout.HORIZONTAL
            brandRow.gravity = Gravity.CENTER_VERTICAL

            val iconBox = FrameLayout(this)
            iconBox.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                }
            }
            iconBox.clipToOutline = true
            val appIcon = ImageView(this)
            appIcon.scaleType = ImageView.ScaleType.CENTER_CROP
            appIcon.setImageResource(R.drawable.ic_brand_header)
            appIcon.scaleX = 1.36f
            appIcon.scaleY = 1.36f
            iconBox.addView(appIcon, FrameLayout.LayoutParams(MP, MP))
            val iconLp = LinearLayout.LayoutParams(dp(32), dp(32))
            iconLp.marginEnd = dp(4)
            brandRow.addView(iconBox, iconLp)
            val blinkAnim = android.animation.ObjectAnimator.ofFloat(appIcon, "alpha", 1f, 0.55f).apply {
                duration = 1100L
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            }
            appIcon.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (!blinkAnim.isStarted) blinkAnim.start()
                }
                override fun onViewDetachedFromWindow(v: View) {
                    blinkAnim.cancel()
                    v.alpha = 1f
                }
            })
            if (appIcon.isAttachedToWindow && !blinkAnim.isStarted) blinkAnim.start()

            val brand = RgbTextView(this)
            brand.text = "Love Player"
            brand.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16f)
            brand.setTypeface(null, Typeface.BOLD)
            brand.setSingleLine(true)
            brand.ellipsize = android.text.TextUtils.TruncateAt.END
            brandRow.addView(brand, LinearLayout.LayoutParams(WC, WC))

            if (ProManager.isPaidPro(this)) {
                val vipBg = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(0xFF141418.toInt())
                    setStroke(dp(1), 0xFFFFCA28.toInt())
                }
                val vipBadge = TextView(this).apply {
                    tag = "lp_vip_rgb_badge"
                    text = "VIP"
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 10f)
                    setTypeface(null, Typeface.BOLD)
                    letterSpacing = 0.04f
                    setTextColor(0xFFFFD54F.toInt())
                    includeFontPadding = false
                    setSingleLine(true)
                    gravity = Gravity.CENTER
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    background = vipBg
                    contentDescription = "VIP"
                }
                val vipGleam = android.animation.ObjectAnimator.ofFloat(vipBadge, "alpha", 1f, 0.72f).apply {
                    duration = 1400L
                    repeatMode = android.animation.ValueAnimator.REVERSE
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                }
                vipBadge.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        if (!vipGleam.isStarted) vipGleam.start()
                    }
                    override fun onViewDetachedFromWindow(v: View) {
                        vipGleam.cancel()
                        v.alpha = 1f
                    }
                })
                brandRow.addView(vipBadge, LinearLayout.LayoutParams(WC, WC).apply {
                    marginStart = dp(4)
                    gravity = Gravity.CENTER_VERTICAL
                })
            }
            brandRow.findViewWithTag<View>("lp_vip_rgb_badge")?.let {
                BgTaskHub.bindPulseView(it)
            }
            brandRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

            val brandOutlineBg = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(0x00000000)
                setStroke(dp(1), 0x00000000)
            }
            brandRow.setPadding(dp(0), dp(3), dp(2), dp(3))
            brandRow.background = brandOutlineBg
            var brandFxAnim: android.animation.ValueAnimator? = null
            fun playBrandOutlineAnim(glow: Boolean) {
                brandFxAnim?.cancel()
                val baseColor = ac
                val r = android.graphics.Color.red(baseColor)
                val g = android.graphics.Color.green(baseColor)
                val b = android.graphics.Color.blue(baseColor)
                val strokeW = if (glow) dp(2) else dp(1).coerceAtLeast(2)
                val dur = if (glow) 650L else 420L
                val peakScale = if (glow) 1.035f else 1.02f
                brandRow.animate().cancel()
                brandRow.animate()
                    .scaleX(peakScale).scaleY(peakScale)
                    .setDuration(120L)
                    .withEndAction {
                        brandRow.animate().scaleX(1f).scaleY(1f).setDuration(220L).start()
                    }
                    .start()
                brandFxAnim = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = dur
                    interpolator = android.view.animation.DecelerateInterpolator()
                    addUpdateListener { va ->
                        val t = va.animatedValue as Float
                        val sAlpha = (t * 255).toInt().coerceIn(0, 255)
                        val fAlpha = if (glow) (t * 78).toInt().coerceIn(0, 255) else (t * 22).toInt().coerceIn(0, 255)
                        brandOutlineBg.setStroke(strokeW, android.graphics.Color.argb(sAlpha, r, g, b))
                        brandOutlineBg.setColor(android.graphics.Color.argb(fAlpha, r, g, b))
                        brandRow.elevation = if (glow) dp(6) * t else 0f
                        brand.setShadowLayer(if (glow) 18f * t else 0f, 0f, 0f, android.graphics.Color.argb(sAlpha, r, g, b))
                    }
                    start()
                }
            }

            // Long-press on Love Player opens Multiple Features & License menu
            brandRow.setOnLongClickListener {
                playBrandOutlineAnim(glow = true)
                val pt = ProManager.proTag(this)
                val paidNow = ProManager.isPaidPro(this)
                val stLabel = ProManager.status(this).label
                val featsList = mutableListOf(
                    "Magnet / HTTP / Torrent Stream",
                    "Multiple Share / Select Videos",
                    "Convert Multiple Videos to Audio$pt",
                    "Codec Info (HW / SW)$pt",
                    "Real CPU & Hardware Info$pt",
                    if (paidNow) "Pro License / Switch Plan ($stLabel)" else "License Key Login / Upgrade Pro"
                )
                if (paidNow) {
                    featsList.add("Logout License (Switch Plan)")
                }
                val bgTaskIdx = if (BgTaskHub.hasActive()) {
                    featsList.add(BgTaskHub.summaryLabel())
                    featsList.lastIndex
                } else -1
                AlertDialog.Builder(this)
                    .setTitle("Love Player Options")
                    .setItems(featsList.toTypedArray()) { _, which ->
                        if (which == bgTaskIdx) {
                        BgTaskHub.openPopup(this)
                        return@setItems
                    }
                    when (which) {
                            0 -> streamDialog()
                            1 -> {
                                selectMode = true
                                conversionSelectMode = false
                                selected.clear()
                                toast("Select items to Share, Playlist, or Delete")
                                showHome()
                            }
                            2 -> ProManager.requirePro(this, "Batch Audio Converter") {
                                selectMode = true
                                conversionSelectMode = true
                                tab = 0
                                openFolder = null
                                searchOn = false
                                query = ""
                                selected.clear()
                                toast("Select videos to Convert or Share")
                                showHome()
                            }
                            3 -> ProManager.requirePro(this, "Codec Info (HW / SW)") {
                                startActivity(Intent(this, CodecInfoActivity::class.java))
                            }
                            4 -> ProManager.requirePro(this, "Real CPU & Hardware Info") {
                                startActivity(Intent(this, CpuInfoActivity::class.java))
                            }
                            5 -> PaywallDialog.show(this) {
                                showHome()
                            }
                            6 -> AlertDialog.Builder(this)
                                .setTitle("Logout License?")
                                .setMessage("Current plan ($stLabel) will be logged out from this device. You can switch to Monthly/Lifetime or log in again anytime.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Logout") { _, _ ->
                                    toast("Server se logout confirm ho raha hai...")
                                    ProManager.logoutLicenseOnlineAsync(this) { ok, msg ->
                                        toast(msg)
                                        if (ok) showHome()
                                    }
                                }
                                .show()
                        }
                    }
                    .show()
                true
            }
            brandRow.isClickable = true
            var lastBrandTapMs = 0L
            brandRow.setOnClickListener {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastBrandTapMs <= 360L) {
                    lastBrandTapMs = 0L
                    playBrandOutlineAnim(glow = false)
                    brandRow.postDelayed({ openLatestMedia() }, 180L)
                } else {
                    lastBrandTapMs = now
                }
            }
            head.addView(brandRow, LinearLayout.LayoutParams(0, WC, 1f))
            head.addView(searchLensIconView(if (searchOn) ac else ic, 22, 10, 8) {
                searchOn = !searchOn
                if (!searchOn) {
                    query = ""
                    hideSearchKeyboard()
                }
                showHome()
            })
            head.addView(globeIconView(ic, 22, 10, 8) { streamDialog() })
            head.addView(folderIconView(ic, 22, 10, 8) { openFile() })
            head.addView(gearIconView(ic, 22, 10, 8))
        }
        root.addView(head)

        val line = View(this)
        line.setBackgroundColor(ac)
        if (rgbAcc) rgbTargets.add { c -> line.setBackgroundColor(c) }
        val llp = LinearLayout.LayoutParams(MP, dp(2))
        llp.setMargins(0, dp(6), 0, 0)
        root.addView(line, llp)

        val navRow = LinearLayout(this)
        navRow.gravity = Gravity.CENTER_VERTICAL
        navRow.setPadding(0, dp(8), 0, dp(8))
        val tabs = LinearLayout(this)
        val tabNames = arrayOf("Videos", "Music", "Folder", "Playlist")
        for (i in tabNames.indices) {
            tabs.addView(tabBtn(tabNames[i], tab == i, ac, tc) {
                if (i == 0 || i == 1) folderMediaTab = i
                tab = i
                openFolder = null
                showHome()
            }, LinearLayout.LayoutParams(0, WC, 1f))
        }
        navRow.addView(tabs, LinearLayout.LayoutParams(0, WC, 1f))
        navRow.addView(sym("\u21C5", ic) { sortDialog() })
        navRow.addView(sym(if (Prefs.gridView(this)) "\u2637" else "\u2638", ic) {
            Prefs.setGridView(this, !Prefs.gridView(this))
            showHome()
        })
        if (!conversionSelectMode) root.addView(navRow)


        if (searchOn && !conversionSelectMode) {
            val searchBox = LinearLayout(this)
            searchBox.orientation = LinearLayout.HORIZONTAL
            searchBox.gravity = Gravity.CENTER_VERTICAL
            searchBox.setPadding(dp(12), dp(2), dp(6), dp(2))
            val sbBg = GradientDrawable().apply {
                setColor((tc and 0x00FFFFFF) or (0x16 shl 24))
                setStroke(dp(1), (ac and 0x00FFFFFF) or (0xCC shl 24))
                cornerRadius = dp(24).toFloat()
            }
            searchBox.background = sbBg
            if (rgbAcc) rgbTargets.add { c ->
                sbBg.setStroke(dp(1), (c and 0x00FFFFFF) or (0xCC shl 24))
            }

            val boxIconColor = (tc and 0x00FFFFFF) or (0xB3 shl 24)
            searchBox.addView(searchLensIconView(boxIconColor, 18, 2, 6, null))

            val se = EditText(this)
            se.hint = "Search videos, music..."
            se.textSize = 15f
            se.background = null
            se.setSingleLine(true)
            se.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            se.setTextColor(tc)
            se.setHintTextColor((tc and 0x00FFFFFF) or (0x80 shl 24))
            se.setPadding(dp(8), dp(9), dp(8), dp(9))
            se.setText(query)
            se.setSelection(se.text?.length ?: 0)
            se.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    hideSearchKeyboard()
                    true
                } else false
            }
            se.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString() ?: ""
                    renderList()
                }

                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            })
            searchBox.addView(se, LinearLayout.LayoutParams(0, WC, 1f))

            searchBox.addView(closeCrossIconView(boxIconColor, 16, 8) {
                if (se.text?.isNotEmpty() == true) {
                    se.setText("")
                } else {
                    hideSearchKeyboard()
                    searchOn = false
                    query = ""
                    showHome()
                }
            })

            val sblp = LinearLayout.LayoutParams(MP, WC)
            sblp.setMargins(0, dp(2), 0, dp(8))
            root.addView(searchBox, sblp)

            if (query.isEmpty()) {
                se.post {
                    se.requestFocus()
                    try {
                        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                        imm?.showSoftInput(se, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    } catch (_: Throwable) { }
                }
            }
        }

        listHolder = FrameLayout(this)
        root.addView(listHolder, LinearLayout.LayoutParams(MP, 0, 1f))

        miniBar = buildMini(ac)
        val mlp = LinearLayout.LayoutParams(MP, WC)
        mlp.setMargins(0, dp(6), 0, 0)
        if (!conversionSelectMode) root.addView(miniBar, mlp)

        renderList()
        refreshMini()
        frame.addView(root, FrameLayout.LayoutParams(MP, MP))
        addBorder()
        startRgb()

        if (hasPerm() && dirty) {
            dirty = false
            reloadMedia()
        }
        if (hasPerm()) frame.post { showGestureGuideIfNeeded() }
    }

    private fun renderList() {
        changeMetaColors()
        val tc = Prefs.text(this)
        val ac = Prefs.accent(this)
        listHolder.removeAllViews()

        if (!hasPerm()) {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.setPadding(dp(16), dp(24), dp(16), 0)
            col.addView(label("Storage permissions are required.", 16f, tc))
            col.addView(button("Grant Permission", ac) { reqPerms() })
            col.addView(button("Open App Settings", ac) { openAppSettings() })
            col.addView(label("Settings > Permissions: allow 'Music and audio' and 'Photos and videos', then come back.", 13f, tc))
            listHolder.addView(col)
            return
        }

        val items = ArrayList<Item>()
        val of = openFolder
        val q = query.trim().lowercase()

        if (tab !in 0..3) tab = 0
        if (conversionSelectMode) {
            shown = videos
            for (v in shown) items.add(itemOf(v, "V"))
        } else if (tab == 3) {
            val favSet = Prefs.favs(this)
            val favItems = videos.filter { favSet.contains(it.uri.toString()) } + audios.filter { favSet.contains(it.uri.toString()) }
            shown = if (q.isNotEmpty()) favItems.filter { it.name.lowercase().contains(q) } else favItems
            for (v in shown) items.add(itemOf(v, "\u2B50"))
        } else if (tab == 2) {
            val isAudioMode = folderMediaTab == 1
            val minDuration = Prefs.audioMinDurationMs(this)
            val sourceMedia = if (isAudioMode) {
                if (minDuration <= 0L) audios else audios.filter { it.dur >= minDuration }
            } else {
                videos
            }
            if (of != null) {
                val inFolder = sourceMedia.filter { it.folder == of }
                shown = if (q.isNotEmpty()) inFolder.filter { it.name.lowercase().contains(q) } else inFolder
                val badge = if (isAudioMode) "\uD83C\uDFB5" else "V"
                for (v in shown) items.add(itemOf(v, badge))
            } else {
                shown = emptyList()
                val grouped = sourceMedia.groupBy { it.folder }
                    .entries
                    .sortedBy { folderName(it.key).ifEmpty { "Internal Storage" }.lowercase() }
                for ((fKey, fList) in grouped) {
                    val fTitle = folderName(fKey).ifEmpty { "Internal Storage" }
                    if (q.isNotEmpty() && !fTitle.lowercase().contains(q)) continue
                    val unit = if (isAudioMode) "audio" else "video"
                    val sub = "${fList.size} $unit${if (fList.size == 1) "" else "s"}"
                    items.add(Item(fTitle, sub, null, "\uD83D\uDCC1", "F:$fKey", ""))
                }
            }
        } else if (tab == 1) {
            val minDuration = Prefs.audioMinDurationMs(this)
            val baseAudios = if (minDuration <= 0L) audios else audios.filter { it.dur >= minDuration }
            shown = if (q.isNotEmpty()) baseAudios.filter { it.name.lowercase().contains(q) } else baseAudios
            for (v in shown) items.add(itemOf(v, "\uD83C\uDFB5"))
        } else {
            val baseVideos = if (of != null) videos.filter { it.folder == of } else videos
            shown = if (q.isNotEmpty()) baseVideos.filter { it.name.lowercase().contains(q) } else baseVideos
            for (v in shown) items.add(itemOf(v, "V"))
        }

        if (items.isEmpty()) {
            val emptyMsg = when {
                loading || !initialLoadDone -> ""
                tab == 3 && q.isNotEmpty() -> "No matching items in Playlist."
                tab == 3 -> "Playlist is empty. Long-press an item and choose Add to Playlist."
                tab == 2 && q.isNotEmpty() -> "No matching folders found."
                tab == 2 -> if (folderMediaTab == 1) "No audio folders found." else "No video folders found."
                tab == 1 && q.isNotEmpty() -> "No matching music found."
                tab == 0 && q.isNotEmpty() -> "No matching video found."
                else -> "No items found."
            }
            val empty = FrameLayout(this)
            val emptyLabel = label(emptyMsg, 15f, tc)
            emptyLabel.gravity = Gravity.CENTER
            empty.addView(emptyLabel, FrameLayout.LayoutParams(MP, MP))
            listHolder.addView(refreshContainer(empty, ac), FrameLayout.LayoutParams(MP, MP))
            return
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        if (of != null && q.isEmpty() && (tab == 0 || tab == 2)) {
            val modeTag = if (tab == 2) (if (folderMediaTab == 1) " (Audio)" else " (Videos)") else ""
            col.addView(label("\uD83D\uDCC1 " + folderName(of).ifEmpty { "Internal Storage" } + modeTag, 15f, tc))
        }

        if (tab == 0 && !hasVideoPerm()) col.addView(button("Allow All Videos (Full Storage Access)", ac) { if (hasLimitedVisualPerm()) openAppSettings() else reqPerms() })
        if (tab == 0 && Build.VERSION.SDK_INT >= 30 && !hasAllFilesAccess()) col.addView(button("Allow All Files Access (Show All 4K / MKV Videos)", ac) { openAllFilesSettings() })
        val lv = ListView(this)
        lv.divider = null
        lv.isVerticalScrollBarEnabled = false
        lv.isFastScrollEnabled = true
        lv.isFastScrollAlwaysVisible = false
        lv.isVerticalScrollBarEnabled = true
        lv.isScrollbarFadingEnabled = true
        lv.scrollBarFadeDuration = 350
        lv.scrollBarDefaultDelayBeforeFade = 450
        lv.scrollBarSize = dp(10)
        lv.scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        lv.setFriction(android.view.ViewConfiguration.getScrollFriction() * 0.65f)
        curListView = lv
        val ad = makeAdapter(items, tc, ac)
        curAdapter = ad
        lv.adapter = ad
        if (q.isEmpty()) {
            if (Engine.active) {
                scrollListToCurrentMedia()
            } else {
                val saved = tabScrollPos[tab]
                if (saved != null && saved.first < items.size) {
                    lv.setSelectionFromTop(saved.first, saved.second)
                }
            }
        }
        lv.setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: android.widget.AbsListView?, scrollState: Int) {
                if (q.isEmpty() && view != null && view.childCount > 0) {
                    tabScrollPos[tab] = view.firstVisiblePosition to (view.getChildAt(0)?.top ?: 0)
                }
            }
            override fun onScroll(view: android.widget.AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {
                if (q.isEmpty() && view != null && view.childCount > 0) {
                    tabScrollPos[tab] = firstVisibleItem to (view.getChildAt(0)?.top ?: 0)
                }
            }
        })
        lv.setOnItemClickListener { _, _, i, _ ->
            val chosen = items.getOrNull(i) ?: return@setOnItemClickListener
            if (chosen.tag.startsWith("F:")) {
                if (!selectMode) {
                    openFolder = chosen.tag.substring(2)
                    showHome()
                }
            } else if (selectMode) {
                toggleSel(chosen.uri)
            } else {
                val snap = shown.toList()
                val idx = snap.indexOfFirst { it.uri == chosen.uri }
                if (idx >= 0) playList(snap, idx)
            }
        }
        lv.onItemLongClickListener = AdapterView.OnItemLongClickListener { _, _, i, _ ->
            val chosen = items[i]
            if (!chosen.tag.startsWith("F:") && chosen.uri != null) {
                if (selectMode) toggleSel(chosen.uri) else rowMenu(chosen)
            }
            true
        }

        // Selection gesture: left strip + one finger selects rows while dragging.
        // Right side remains native one-finger scroll; two-finger scroll is untouched.
        var dragSelecting = false
        var dragTargetSelect = true
        var lastDragPosition = ListView.INVALID_POSITION
        lv.setOnTouchListener { view, event ->
            if (!selectMode || event.pointerCount != 1) {
                dragSelecting = false
                lastDragPosition = ListView.INVALID_POSITION
                false
            } else {
                val leftSelectZone = event.x <= view.width * 0.38f
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!leftSelectZone) {
                            dragSelecting = false
                            false
                        } else {
                            dragSelecting = true
                            dragTargetSelect = true
                            lastDragPosition = ListView.INVALID_POSITION
                            val pos = lv.pointToPosition(event.x.toInt(), event.y.toInt())
                            if (pos != ListView.INVALID_POSITION) {
                                val item = items.getOrNull(pos)
                                if (item != null && !item.tag.startsWith("F:") && item.uri != null) {
                                    val key = item.uri.toString()
                                    dragTargetSelect = !selected.contains(key)
                                    if (dragTargetSelect) selected.add(key) else selected.remove(key)
                                    lastDragPosition = pos
                                    updateSelCount()
                                }
                            }
                            true
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!dragSelecting) false else {
                            val pos = lv.pointToPosition(event.x.toInt(), event.y.toInt())
                            if (pos != ListView.INVALID_POSITION && pos != lastDragPosition) {
                                val item = items.getOrNull(pos)
                                if (item != null && !item.tag.startsWith("F:") && item.uri != null) {
                                    val key = item.uri.toString()
                                    if (dragTargetSelect) selected.add(key) else selected.remove(key)
                                    lastDragPosition = pos
                                    updateSelCount()
                                }
                            }
                            true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasSelecting = dragSelecting
                        dragSelecting = false
                        lastDragPosition = ListView.INVALID_POSITION
                        wasSelecting
                    }
                    else -> dragSelecting
                }
            }
        }
        col.addView(lv, LinearLayout.LayoutParams(MP, 0, 1f))
        listHolder.addView(refreshContainer(col, ac), FrameLayout.LayoutParams(MP, MP))
    }

    // ================= Settings =================
    private fun doubleTapSeekDialog() {
        val cur = Prefs.doubleTapSeekSec(this)
        val et = EditText(this)
        et.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        et.hint = "Seconds (e.g. 5, 10, 15, 30)"
        et.setSingleLine(true)
        et.setText(cur.toString())
        et.setSelection(et.text.length)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(4))
        box.addView(et)
        AlertDialog.Builder(this)
            .setTitle("Double-Tap Seek (Left / Right)")
            .setMessage("Enter custom seek seconds (1 - 300s):")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val sec = et.text.toString().trim().toIntOrNull()
                if (sec == null || sec !in 1..300) {
                    toast("Enter a number between 1 and 300")
                } else {
                    Prefs.setDoubleTapSeekSec(this, sec)
                    toast("Double-tap seek set to ${sec}s")
                    refreshSettings()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshSettings() {
        settingsY = settingsSv?.scrollY ?: 0
        showSettings()
    }

    private fun toggle(root: LinearLayout, name: String, on: Boolean, ac: Int, f: () -> Unit) {
        root.addView(button(name + ": " + (if (on) "ON" else "OFF"), ac) {
            f()
            refreshSettings()
        })
    }

    private fun colorPicker(root: LinearLayout, title: String, key: String) {
        val tc = Prefs.text(this)
        val ac = Prefs.accent(this)

        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(0, dp(12), 0, dp(2))
        val sw = View(this)
        val g = GradientDrawable()
        g.setColor(Prefs.color(this, key))
        g.setStroke(dp(1), 0xFF888888.toInt())
        g.cornerRadius = dp(6).toFloat()
        sw.background = g
        head.addView(sw, LinearLayout.LayoutParams(dp(26), dp(26)))
        val state = if (Prefs.hasOverride(this, key)) "custom" else "theme"
        val t = TextView(this)
        t.text = "  " + title + "  (" + state + ")"
        t.textSize = 14f
        t.setTextColor(tc)
        head.addView(t)
        root.addView(head)

        val hs = HorizontalScrollView(this)
        val row = LinearLayout(this)
        for (hex in palette) {
            val c = Color.parseColor(hex)
            val b = View(this)
            val gd = GradientDrawable()
            gd.setColor(c)
            gd.setStroke(dp(1), 0xFF555555.toInt())
            gd.cornerRadius = dp(8).toFloat()
            b.background = gd
            val lp = LinearLayout.LayoutParams(dp(34), dp(34))
            lp.setMargins(dp(3), dp(3), dp(3), dp(3))
            b.layoutParams = lp
            b.setOnClickListener {
                Prefs.setColor(this, key, c)
                onThemeColorChanged()
            }
            row.addView(b)
        }
        hs.addView(row)
        root.addView(hs)

        val er = LinearLayout(this)
        er.gravity = Gravity.CENTER_VERTICAL
        val et = EditText(this)
        et.hint = "#RRGGBB or #AARRGGBB"
        et.setTextColor(tc)
        et.setHintTextColor((tc and 0x00FFFFFF) or 0x77000000)
        et.textSize = 13f
        et.setSingleLine(true)
        er.addView(et, LinearLayout.LayoutParams(0, WC, 1f))
        er.addView(button("Apply", ac) {
            var s = et.text.toString().trim()
            if (!s.startsWith("#")) s = "#" + s
            try {
                Prefs.setColor(this, key, Color.parseColor(s))
                onThemeColorChanged()
            } catch (e: Exception) {
                toast("Invalid hex code")
            }
        })
        er.addView(button("Reset", ac) {
            Prefs.clearColor(this, key)
            onThemeColorChanged()
        })
        root.addView(er)
    }


    private var customizeThemeDialog: AlertDialog? = null
    private var customizeThemeScrollY = 0

    private fun onThemeColorChanged() {
        val wasOpen = customizeThemeDialog?.isShowing == true
        if (wasOpen) {
            customizeThemeDialog?.dismiss()
            customizeThemeDialog = null
        }
        if (inSettings) refreshSettings() else showHome()
        if (wasOpen) openCustomizeThemeDialog()
    }

    private fun openSettingsLauncherDialog() {
        val opts = arrayOf(
            "\uD83C\uDFA8 Customize Theme",
            "\u2699\uFE0F App Settings",
            "\u2B50 Highlight Features (EN / HI)",
            "\u2728 Gesture Guide"
        )
        AlertDialog.Builder(this)
            .setTitle("Love Player Settings")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> openCustomizeThemeDialog()
                    1 -> showSettings()
                    2 -> HighlightFeaturesDialog.show(this)
                    3 -> GestureGuideDialog.show(this) {}
                }
            }
            .show()
    }

    private fun openCustomizeThemeDialog() {
        customizeThemeDialog?.dismiss()
        val tc = Prefs.text(this)
        val ac = Prefs.accent(this)
        val bgCol = Prefs.bg(this)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), ac)
            }
        }
        outer.addView(label("\uD83C\uDFA8 Customize Theme", 20f, ac))

        val sv = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        root.addView(label("Colours (palette or custom hex)", 15f, tc))
        colorPicker(root, "Background", Prefs.K_BG)
        colorPicker(root, "Accent", Prefs.K_ACCENT)
        colorPicker(root, "General Text", Prefs.K_TEXT)
        colorPicker(root, "Video Title Bar", Prefs.K_VBAR)
        colorPicker(root, "Video Title Text", Prefs.K_VTEXT)
        colorPicker(root, "Audio Title Bar", Prefs.K_ABAR)
        colorPicker(root, "Audio Title Text", Prefs.K_ATEXT)
        colorPicker(root, "General Icon Colour", Prefs.K_ICON)
        root.addView(button("Reset all colours to theme", ac) {
            Prefs.resetColors(this)
            onThemeColorChanged()
        })
        sv.addView(root)
        sv.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            customizeThemeScrollY = scrollY
        }
        outer.addView(sv, LinearLayout.LayoutParams(MP, 0, 1f))
        outer.addView(button("Done", ac) {
            customizeThemeScrollY = 0
            customizeThemeDialog?.dismiss()
            customizeThemeDialog = null
        })

        val dlg = AlertDialog.Builder(this)
            .setView(outer)
            .setOnDismissListener {
                if (customizeThemeDialog != null && !customizeThemeDialog!!.isShowing) {
                    customizeThemeDialog = null
                }
            }
            .create()
        customizeThemeDialog = dlg
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
        sv.post { sv.scrollTo(0, customizeThemeScrollY) }
    }

    private fun showSettings() {
        inSettings = true
        val tc = Prefs.text(this)
        val ac = Prefs.accent(this)
        rgbTargets.clear()
        frame.removeAllViews()
        frame.setBackgroundColor(Prefs.bg(this))
        addWallpaper()
        addAtomic()

        val sv = ScrollView(this)
        settingsSv = sv
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(40), dp(16), dp(32))

        root.addView(label("\u2699\uFE0F Settings", 24f, tc))
        root.addView(button("\u2190 Back", ac) {
            settingsY = 0
            showHome()
        })

        // ==== SECTION 1: RAJPLAYER CUSTOMIZATION ====
        root.addView(label("1. Love Player Customization", 18f, ac))

        // ---- theme presets ----
        root.addView(label("Theme Presets", 16f, tc))
        val cur = Prefs.themeMode(this)
        val presetRow = HorizontalScrollView(this)
        val pr = LinearLayout(this)
        for (i in Theme.MODES.indices) {
            val m = Theme.MODES[i]
            val nm = Theme.NAMES[i]
            pr.addView(button((if (m == cur) "\u2713 " else "") + nm, ac) {
                Prefs.setThemeMode(this, m, m != "none")
                refreshSettings()
            })
        }
        presetRow.addView(pr)
        root.addView(presetRow)
        root.addView(label("A preset sets every colour of that theme. 'None' keeps your manual colours and turns the animation off.", 12f, tc))

        // ---- animation ----
        root.addView(label("Animation", 16f, tc))
        root.addView(button("Double-Tap Seek (Left/Right): " + Prefs.doubleTapSeekSec(this) + "s", ac) { doubleTapSeekDialog() })
        toggle(root, "Atomic Animation (app)", Prefs.atomicOn(this), ac) { Prefs.setAtomicOn(this, !Prefs.atomicOn(this)) }
        toggle(root, "Video Margin Animation" + ProManager.proTag(this), Prefs.videoMarginAnim(this), ac) { if (Prefs.videoMarginAnim(this)) { Prefs.setVideoMarginAnim(this, false); refreshSettings() } else ProManager.requirePro(this, "Video Margin Animation") { Prefs.setVideoMarginAnim(this, true); refreshSettings() } }
        toggle(root, "RGB Border", Prefs.rgbBorder(this), ac) { Prefs.setRgbBorder(this, !Prefs.rgbBorder(this)) }
        val spTv = label("Animation Speed: " + String.format("%.2fx", Prefs.atomSpeed(this)), 14f, tc)
        root.addView(spTv)
        val spSb = SeekBar(this)
        spSb.max = 110
        spSb.progress = Math.round((Prefs.atomSpeed(this) - 0.5f) / 0.05f)
        spSb.progressTintList = ColorStateList.valueOf(ac)
        spSb.thumbTintList = ColorStateList.valueOf(ac)
        spSb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = 0.5f + p * 0.05f
                spTv.text = "Animation Speed: " + String.format("%.2fx", v)
                if (fromUser) atomic?.setSpeedMultiplier(v)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}

            override fun onStopTrackingTouch(s: SeekBar?) {
                Prefs.setAtomSpeed(this@MainActivity, 0.5f + (s?.progress ?: 10) * 0.05f)
            }
        })
        root.addView(spSb)

        // ==== SECTION 2: BACKGROUND PLAY ====
        root.addView(button("\u2B50 Highlight Features (Bluetooth Auto-Play / EN-HI)", ac) { HighlightFeaturesDialog.show(this) })
        root.addView(label("2. Background Play", 18f, ac))
        toggle(root, "Video Background Play (on back/exit)", Prefs.videoBgPlay(this), ac) {
            Prefs.setVideoBgPlay(this, !Prefs.videoBgPlay(this))
        }
        toggle(root, "Show Mini-Player Bar (Main Screen)", Prefs.showMiniBar(this), ac) {
            Prefs.setShowMiniBar(this, !Prefs.showMiniBar(this))
        }
        toggle(root, "Background Audio (Audio Mode Icon)", Prefs.bgAudio(this), ac) {
            Prefs.setBgAudio(this, !Prefs.bgAudio(this))
            Engine.bgAudio = Prefs.bgAudio(this)
        }
        toggle(root, "Always Audio Mode Play (On Back)", Prefs.alwaysAudioMode(this), ac) {
            Prefs.setAlwaysAudioMode(this, !Prefs.alwaysAudioMode(this))
        }
        toggle(root, "Audio Player Resume (OFF = Always 0:00)", Prefs.audioResume(this), ac) {
            Prefs.setAudioResume(this, !Prefs.audioResume(this))
        }
        root.addView(label(
            "Background Audio ON shows the Headphone (Audio Mode) icon in Video Player; OFF hides it. Always Audio Mode Play switches videos to Audio Mode on Back. Video Background Play keeps video running and tapping the Mini-Player opens Video directly.",
            12f, tc
        ))

        // ---- video / playback ----
        root.addView(label("Video & Playback", 16f, tc))
        toggle(root, "Auto-rotate to match video", Prefs.autoOrient(this), ac) { Prefs.setAutoOrient(this, !Prefs.autoOrient(this)) }
        val fitLabels = arrayOf("Fit (Original Ratio)", "Screen (Full Crop Fit)", "Fill (Full Stretch)", "16:9", "4:3", "Original Size")
        root.addView(button("Default Video Screen Fit: " + fitLabels[Prefs.videoScale(this).coerceIn(0, 5)], ac) {
            AlertDialog.Builder(this)
                .setTitle("Default Video Screen Fit")
                .setItems(fitLabels) { _, idx ->
                    Prefs.setVideoScale(this, idx)
                    refreshSettings()
                }
                .show()
        })
        root.addView(button("Battery usage (Allow background activity): " + (if (Power.isIgnoring(this)) "Check Smart mode" else "Tap to enable"), ac) {
            Power.request(this)
        })
        val seekSecs = intArrayOf(10, 20, 30, 40, 60)
        val seekNames = arrayOf("10 seconds", "20 seconds", "30 seconds", "40 seconds", "1 minute", "Custom (up to 4 minutes)")
        root.addView(button("Seek interval (Audio + Video): " + Prefs.seekSec(this) + "s", ac) {
            AlertDialog.Builder(this)
                .setTitle("Seek forward / backward")
                .setItems(seekNames) { _, i ->
                    if (i < seekSecs.size) {
                        Prefs.setSeekSec(this, seekSecs[i])
                        refreshSettings()
                    } else {
                        val input = EditText(this)
                        input.inputType = InputType.TYPE_CLASS_NUMBER
                        input.hint = "Seconds (10–240)"
                        input.setText(Prefs.seekSec(this).toString())
                        AlertDialog.Builder(this)
                            .setTitle("Custom seek interval")
                            .setMessage("Enter seconds. Maximum 240 seconds (4 minutes). Applies to audio and video.")
                            .setView(input)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                val value = input.text.toString().toIntOrNull()
                                if (value == null || value !in 10..240) {
                                    toast("Enter a value between 10 and 240 seconds")
                                } else {
                                    Prefs.setSeekSec(this, value)
                                    refreshSettings()
                                }
                            }
                            .show()
                    }
                }
                .show()
        })

        // ---- audio list duration filter ----
        root.addView(label("Audio List", 16f, tc))

        val durationOptions = arrayOf(
            "All", "5 seconds", "10 seconds", "20 seconds",
            "30 seconds", "40 seconds", "50 seconds",
            "1 minute", "2 minutes", "3 minutes",
            "Custom duration..."
        )

        val durationValues = longArrayOf(
            0L, 5000L, 10000L, 20000L, 30000L,
            40000L, 50000L, 60000L, 120000L, 180000L
        )

        val currentDuration = Prefs.audioMinDurationMs(this)
        val currentLabel = if (currentDuration == 0L) "All" else durStr(currentDuration)

        root.addView(button("Minimum audio duration: " + currentLabel, ac) {
            AlertDialog.Builder(this)
                .setTitle("Minimum Audio Duration")
                .setItems(durationOptions) { _, which ->
                    if (which < durationValues.size) {
                        Prefs.setAudioMinDurationMs(this, durationValues[which])
                        dirty = true
                        refreshSettings()
                    } else {
                        val input = EditText(this)
                        input.inputType = InputType.TYPE_CLASS_NUMBER
                        input.hint = "Seconds (1-86400)"
                        input.setText(
                            if (currentDuration > 0L)
                                (currentDuration / 1000L).toString()
                            else ""
                        )

                        AlertDialog.Builder(this)
                            .setTitle("Custom Minimum Duration")
                            .setMessage("Enter minimum duration in seconds (1 to 86400).")
                            .setView(input)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                val seconds = input.text.toString().toLongOrNull()
                                if (seconds == null || seconds !in 1L..86400L) {
                                    toast("Enter a value between 1 and 86400 seconds")
                                } else {
                                    Prefs.setAudioMinDurationMs(this, seconds * 1000L)
                                    dirty = true
                                    refreshSettings()
                                }
                            }
                            .show()
                    }
                }
                .show()
        })

        root.addView(label(
            "Hides audio files shorter than the selected duration from the Music tab and Audio folders. Video list and Playlist remain unchanged.",
            12f, tc
        ))

        // ---- customize theme (opens on tap) ----
        root.addView(label("Customize Theme", 16f, tc))
        root.addView(button("\uD83C\uDFA8 Customize Theme (Colours)", ac) {
            customizeThemeScrollY = 0
            openCustomizeThemeDialog()
        })
        root.addView(button("\u2728 View Gesture Guide", ac) {
            GestureGuideDialog.show(this) {}
        })

        // ---- wallpaper ----
        root.addView(label("Wallpaper", 16f, tc))
        root.addView(button("Choose Wallpaper", ac) { pickWall() })
        root.addView(button("Remove Wallpaper", ac) {
            Prefs.setWall(this, null)
            refreshSettings()
        })

        sv.addView(root)
        frame.addView(sv, FrameLayout.LayoutParams(MP, MP))
        addBorder()
        startRgb()
        sv.post { sv.scrollTo(0, settingsY) }
    }
}
