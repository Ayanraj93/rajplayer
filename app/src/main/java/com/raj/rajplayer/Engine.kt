package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.decoder.av1.Dav1dLibrary
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.exoplayer.Renderer
import androidx.media3.decoder.av1.Libdav1dVideoRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
object Engine {
    interface Listener { fun onItemChanged() }
    data class PendingQueue(val uris: List<Uri>, val names: List<String>, val index: Int)
    @Volatile private var pendingQueue: PendingQueue? = null
    @Volatile private var pendingToken: Long = 0L

    fun stageQueue(uris: List<Uri>, nm: List<String>, index: Int): Long {
        val tok = System.nanoTime()
        pendingQueue = PendingQueue(
            uris = uris.toList(),
            names = nm.toList(),
            index = index.coerceIn(0, (uris.size - 1).coerceAtLeast(0))
        )
        pendingToken = tok
        return tok
    }

    fun getStagedQueue(token: Long): PendingQueue? {
        if (token == 0L || token != pendingToken) return null
        return pendingQueue
    }

    var mp: MediaPlayer? = null
    var items: List<Uri> = emptyList()
    var names: List<String> = emptyList()
    var idx = 0
    var title = ""
    var isVideo = false
    var active = false
    var ended = false
    var bgAudio = false
    var listener: Listener? = null
    @Volatile var droppedFrames: Long = 0L
    @Volatile var liveRenderedFps: Float = 0f
    @Volatile var liveSourceFps: Float = 0f
    @Volatile var liveIsSwDecoder: Boolean = false
    private var fpsWinStartMs: Long = 0L
    private var fpsWinFrames: Int = 0
    @Volatile var renderedFrames: Long = 0L
        private set
    @Volatile var videoDecoderName: String = "Not initialized"
        private set
    @Volatile private var forceDav1dForCurrentItem: Boolean = false
    @Volatile private var av1FallbackTried: Boolean = false
    @Volatile private var forceSoftwareVideoForCurrentItem: Boolean = false
    @Volatile private var swFallbackTried: Boolean = false
    @Volatile var playerForeground: Boolean = false
    @Volatile var modeSwitching: Boolean = false
    @Volatile private var surfaceRecoveryCount: Int = 0
    @Volatile private var lastSurfaceRecoveryAt: Long = 0L

    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private var focusReq: AudioFocusRequest? = null
    private var resumeOnFocus = false
    @Volatile private var resumeAfterBluetooth = false
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val sleepRun = Runnable { pause(); notifyChanged() }
    private val releaseLockRun = Runnable {
        val st = try { mp?.player?.playbackState } catch (_: Throwable) { null }
        if (!isPlaying() && st != Player.STATE_BUFFERING) releaseLocks()
    }
    private var playbackThread: android.os.HandlerThread? = null

    private fun holdLocks() {
        try {
            var w = wake
            if (w == null) {
                val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
                w = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RajPlayer:playback")
                w.setReferenceCounted(false)
                wake = w
            }
            if (w?.isHeld == false) w.acquire(6 * 60 * 60 * 1000L)
            val u = items.getOrNull(idx)
            val net = u != null && (u.scheme == "http" || u.scheme == "https" || u.scheme == "rtsp")
            if (net) {
                var f = wifi
                if (f == null) {
                    val wm = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                    f = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "RajPlayer:wifi")
                    f.setReferenceCounted(false)
                    wifi = f
                }
                if (f?.isHeld == false) f.acquire()
            }
        } catch (_: Exception) { }
    }

    private fun releaseLocks() {
        try { if (wake?.isHeld == true) wake?.release() } catch (_: Exception) { }
        try { if (wifi?.isHeld == true) wifi?.release() } catch (_: Exception) { }
    }

    fun ensure(ctx: Context): MediaPlayer {
        app = ctx.applicationContext
        registerAudioDeviceCallback()
        mp?.let { return it }
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val lowMem = (am?.isLowRamDevice == true) || !android.os.Process.is64Bit() ||
            (Runtime.getRuntime().maxMemory() <= 256L * 1024L * 1024L)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                if (lowMem) 20000 else 30000,
                if (lowMem) 40000 else 60000,
                100,
                250
            )
            .setTargetBufferBytes(if (lowMem) 24 * 1024 * 1024 else 80 * 1024 * 1024)
            .setBackBuffer(if (lowMem) 3000 else 5000, false)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val av1DeviceCodecs = try {
            MediaCodecSelector.DEFAULT.getDecoderInfos(MimeTypes.VIDEO_AV1, false, false)
        } catch (_: Throwable) {
            emptyList()
        }
        val deviceHasSysDav1d = av1DeviceCodecs.any { it.name.contains("dav1d", ignoreCase = true) }

        val av1AwareSelector = MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(
                mimeType,
                requiresSecureDecoder,
                requiresTunnelingDecoder
            )
            if (forceSoftwareVideoForCurrentItem && mimeType.startsWith("video/", ignoreCase = true)) {
                val swCodecs = codecs.filter {
                    it.softwareOnly || !it.hardwareAccelerated ||
                        it.name.startsWith("OMX.google.", ignoreCase = true) ||
                        it.name.startsWith("c2.android.", ignoreCase = true)
                }.sortedByDescending { it.name.contains("dav1d", ignoreCase = true) }
                if (swCodecs.isNotEmpty()) swCodecs else codecs
            } else if (MimeTypes.VIDEO_AV1.equals(mimeType, ignoreCase = true)) {
                if (forceDav1dForCurrentItem && Dav1dLibrary.isAvailable() && !deviceHasSysDav1d) {
                    emptyList()
                } else {
                    val hwCodecs = codecs.filter { it.hardwareAccelerated && !it.softwareOnly }
                    val sysDav1d = codecs.filter { it.name.contains("dav1d", ignoreCase = true) }
                    when {
                        hwCodecs.isNotEmpty() -> hwCodecs + sysDav1d
                        sysDav1d.isNotEmpty() -> sysDav1d
                        Dav1dLibrary.isAvailable() -> emptyList()
                        else -> codecs
                    }
                }
            } else {
                codecs
            }
        }
        val renderers = object : DefaultRenderersFactory(app) {
            override fun buildVideoRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                eventHandler: Handler,
                eventListener: VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long,
                out: ArrayList<Renderer>
            ) {
                super.buildVideoRenderers(
                    context,
                    EXTENSION_RENDERER_MODE_OFF,
                    mediaCodecSelector,
                    enableDecoderFallback,
                    eventHandler,
                    eventListener,
                    allowedVideoJoiningTimeMs,
                    out
                )
                // Only register bundled JNI libdav1d on devices without Android's zero-copy Codec2 av1-dav1d
                // so 4K AV1 stays on the zero-copy system pipeline without capability-based fallback to JNI.
                if (Dav1dLibrary.isAvailable() && !deviceHasSysDav1d) {
                    try {
                        out.add(
                            Libdav1dVideoRenderer(
                                allowedVideoJoiningTimeMs,
                                eventHandler,
                                eventListener,
                                50,
                                0,
                                0,
                                8,
                                8,
                                false
                            )
                        )
                    } catch (_: Throwable) { }
                }
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): androidx.media3.exoplayer.audio.AudioSink {
                val bufferProvider = androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                    .setMinPcmBufferDurationUs(800_000)
                    .setMaxPcmBufferDurationUs(1_500_000)
                    .setPcmBufferMultiplicationFactor(8)
                    .build()
                boostProcessor.setBoostPercent(boostPercent)
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioTrackBufferSizeProvider(bufferProvider)
                    .setAudioProcessors(arrayOf<androidx.media3.common.audio.AudioProcessor>(boostProcessor))
                    .build()
            }
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setMediaCodecSelector(av1AwareSelector)
            .forceEnableMediaCodecAsynchronousQueueing()
            .setEnableDecoderFallback(true)
            // Force Media3's Sonic time-stretch path instead of device-specific AudioTrack speed.
            .setEnableAudioOutputPlaybackParameters(false)
        val mediaAudioAttrs = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(androidx.media3.common.C.USAGE_MEDIA)
            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val pbThread = playbackThread ?: android.os.HandlerThread(
            "RajPlayer:Playback",
            android.os.Process.THREAD_PRIORITY_URGENT_AUDIO
        ).apply {
            start()
            playbackThread = this
        }
        android.os.Handler(pbThread.looper).post {
            PerfBoost.setPlaybackThreadId(android.os.Process.myTid())
        }
        AudioFxManager.init(app)
        val exo = ExoPlayer.Builder(app, renderers)
            .setPlaybackLooper(pbThread.looper)
            .setLoadControl(loadControl)
            .setAudioAttributes(mediaAudioAttrs, false)
            .setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(false)
            .setDetachSurfaceTimeoutMs(300L)
            .build()
        exo.setPriority(androidx.media3.common.C.PRIORITY_PLAYBACK)
        PlaybackErrorUi.attach(app)
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                PerfBoost.updateVideoDimensions(videoSize.width, videoSize.height)
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                for (g in tracks.groups) {
                    if (g.type == androidx.media3.common.C.TRACK_TYPE_VIDEO && g.isSelected) {
                        for (i in 0 until g.length) {
                            if (g.isTrackSelected(i)) {
                                val f = g.getTrackFormat(i)
                                if (f.frameRate > 0f) liveSourceFps = f.frameRate
                                PerfBoost.updateVideoProfile(f.width, f.height, f.sampleMimeType, f.codecs, f.frameRate, videoDecoderName)
                                return
                            }
                        }
                    }
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                PerfBoost.setPlaying(isPlaying && isVideo)
            }
        })
        exo.setPlaybackParameters(PlaybackParameters(1f, 1f))
        exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
        exo.setVideoScalingMode(androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        exo.setVideoChangeFrameRateStrategy(androidx.media3.common.C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, true)
            .build()
        PlaybackErrorUi.attach(app)
        exo.addListener(object : Player.Listener {
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                CaptionController.onCues(cueGroup)
            }
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        active = true
                        surfaceRecoveryCount = 0
                        consecutiveSkipErrors = 0
                        if (exo.isPlaying) {
                            main.removeCallbacks(releaseLockRun)
                            holdLocks()
                            ensureBgServiceAlive()
                        }
                        notifyChanged()
                    }
                    Player.STATE_ENDED -> onEnded()
                    Player.STATE_BUFFERING -> {
                        if (active) {
                            main.removeCallbacks(releaseLockRun)
                            holdLocks()
                        }
                        notifyChanged()
                    }
                    Player.STATE_IDLE -> notifyChanged()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    main.removeCallbacks(releaseLockRun)
                    holdLocks()
                    ensureBgServiceAlive()
                } else {
                    main.removeCallbacks(releaseLockRun)
                    main.postDelayed(releaseLockRun, 15_000L)
                }
                notifyChanged()
            }
            override fun onRenderedFirstFrame() {
                notifyChanged()
            }
            private var consecutiveSkipErrors = 0
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val errText = generateSequence(error as Throwable?) { it.cause }
                    .mapNotNull { it.message }
                    .joinToString(" ")
                val isSurfaceBreak =
                    errText.contains("ANativeWindow", ignoreCase = true) ||
                    errText.contains("output buffer to surface", ignoreCase = true) ||
                    errText.contains("Surface has been released", ignoreCase = true) ||
                    errText.contains("BufferQueue", ignoreCase = true) ||
                    errText.contains("abandoned", ignoreCase = true)
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (nowMs - lastSurfaceRecoveryAt > 6000L) surfaceRecoveryCount = 0
                if (isSurfaceBreak && items.isNotEmpty() && surfaceRecoveryCount < 8) {
                    surfaceRecoveryCount++
                    lastSurfaceRecoveryAt = nowMs
                    val retryPos = exo.currentPosition.coerceAtLeast(0L)
                    val wasPlaying = exo.playWhenReady || exo.isPlaying
                    val uri = items[idx]
                    mp?.pauseSurface()
                    exo.stop()
                    val retryItem = MediaItem.Builder().setUri(uri).setMediaId(uri.toString()).build()
                    exo.setMediaItem(retryItem, retryPos)
                    exo.prepare()
                    exo.playWhenReady = wasPlaying
                    if (wasPlaying) exo.play()
                    if (playerForeground) {
                        main.postDelayed({
                            if (playerForeground && active) mp?.resumeSurface()
                        }, 16L)
                    }
                    notifyChanged()
                    return
                }
                val isDecoderFailure =
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                if (isDecoderFailure && isVideo && items.isNotEmpty()) {
                    val hasAv1 = exo.currentTracks.groups.any { g ->
                        (0 until g.length).any { i ->
                            MimeTypes.VIDEO_AV1.equals(g.getTrackFormat(i).sampleMimeType, ignoreCase = true)
                        }
                    }
                    if (hasAv1 && !av1FallbackTried && Dav1dLibrary.isAvailable()) {
                        av1FallbackTried = true
                        forceDav1dForCurrentItem = true
                        val retryPos = exo.currentPosition.coerceAtLeast(0L)
                        val uri = items[idx]
                        videoDecoderName = "Switching to dav1d AV1 fallback…"
                        exo.stop()
                        mp?.recreateSurface()
                        val retryItem = MediaItem.Builder().setUri(uri).setMediaId(uri.toString()).build()
                        exo.setMediaItem(retryItem, retryPos)
                        exo.prepare()
                        exo.playWhenReady = true
                        exo.play()
                        notifyChanged()
                        return
                    }
                    if (!swFallbackTried) {
                        swFallbackTried = true
                        forceSoftwareVideoForCurrentItem = true
                        val retryPos = exo.currentPosition.coerceAtLeast(0L)
                        val uri = items[idx]
                        videoDecoderName = "Switching to software video decoder…"
                        exo.stop()
                        mp?.recreateSurface()
                        val retryItem = MediaItem.Builder().setUri(uri).setMediaId(uri.toString()).build()
                        exo.setMediaItem(retryItem, retryPos)
                        exo.prepare()
                        exo.playWhenReady = true
                        exo.play()
                        notifyChanged()
                        return
                    }
                }
                val isIoOrSeekFault =
                    error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    errText.contains("ArrayIndexOutOfBounds", ignoreCase = true) ||
                    errText.contains("IndexOutOfBounds", ignoreCase = true)
                if (nowMs - lastIoRecoveryAt > 8000L) ioRecoveryCount = 0
                if (isIoOrSeekFault && items.isNotEmpty() && ioRecoveryCount < 6) {
                    val attempt = ioRecoveryCount
                    ioRecoveryCount++
                    lastIoRecoveryAt = nowMs
                    val dur = exo.duration.takeIf { it > 0L } ?: 0L
                    val basePos = if (nowMs - lastSeekAtMs < 5000L && lastSeekTargetMs >= 0L) {
                        lastSeekTargetMs
                    } else {
                        exo.currentPosition.coerceAtLeast(0L)
                    }
                    val offsets = longArrayOf(1500L, 4500L, -3000L, 9000L, -8000L, 0L)
                    val rawRetry = if (attempt == 5) 0L else (basePos + offsets[attempt]).coerceAtLeast(0L)
                    val retryPos = if (dur > 2000L) rawRetry.coerceIn(0L, dur - 1000L) else rawRetry
                    val wasPlaying = exo.playWhenReady || exo.isPlaying
                    val uri = items[idx]
                    val seekMode = when (attempt) {
                        0, 1, 3 -> androidx.media3.exoplayer.SeekParameters.NEXT_SYNC
                        2, 4 -> androidx.media3.exoplayer.SeekParameters.PREVIOUS_SYNC
                        else -> androidx.media3.exoplayer.SeekParameters.EXACT
                    }
                    try {
                        exo.stop()
                        exo.setSeekParameters(seekMode)
                        val retryItem = MediaItem.Builder().setUri(uri).setMediaId(uri.toString()).build()
                        exo.setMediaItem(retryItem, retryPos)
                        exo.prepare()
                        exo.playWhenReady = wasPlaying
                        if (wasPlaying) exo.play()
                        notifyChanged()
                        return
                    } catch (_: Exception) {}
                }
                active = false
                releaseLocks()
                val detail = error.cause?.message?.take(120) ?: error.message?.take(120) ?: ""
                val dav1dState = if (Dav1dLibrary.isAvailable()) "dav1d:on" else "dav1d:off"
                val curMedia = try { exo.currentMediaItem } catch (_: Throwable) { null }
                val curUri = curMedia?.localConfiguration?.uri?.toString().orEmpty()
                val curTitle = curMedia?.mediaMetadata?.title?.toString().orEmpty()
                val (errEn, errHi) = PlaybackErrorUi.resolve(app, error, "$errText $detail", curUri, curTitle)
                videoDecoderName = "$errEn / $errHi (${error.errorCodeName}, $dav1dState)"
                PlaybackErrorUi.show(app, errEn, errHi)
                notifyChanged()
            
                if (!isVideo && items.size > 1 && consecutiveSkipErrors < items.size) {
                    consecutiveSkipErrors++
                    main.postDelayed({
                        try {
                            if (items.size > 1) next(app)
                        } catch (_: Exception) {}
                    }, 150L)
                    return
                }
            }
        })
        exo.setVideoFrameMetadataListener { _, _, _, _ ->
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (fpsWinStartMs == 0L) {
                fpsWinStartMs = nowMs
                fpsWinFrames = 1
            } else {
                fpsWinFrames += 1
                val dt = nowMs - fpsWinStartMs
                if (dt >= 500L) {
                    liveRenderedFps = (fpsWinFrames * 1000f) / dt.toFloat()
                    fpsWinStartMs = nowMs
                    fpsWinFrames = 0
                }
            }
            this@Engine.renderedFrames += 1L
        }
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoFrameProcessingOffset(eventTime: AnalyticsListener.EventTime, totalProcessingOffsetUs: Long, frameCount: Int) {
                // Real-time per-frame FPS is measured via setVideoFrameMetadataListener above.
            }
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                videoDecoderName = decoderName
                liveIsSwDecoder = VideoInfo.classifyDecoder(decoderName) == "SW"
                PerfBoost.updateDecoder(decoderName)
            }
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                // Keep internal frame-drop monitoring; do not interrupt playback with a Toast.
                this@Engine.droppedFrames += droppedFrames.toLong()
            }
        })
        val compat = MediaPlayer(exo)
        mp = compat
        return compat
    }

    fun nameOf(ctx: Context, u: Uri): String {
        try {
            ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: Exception) { }
        return u.lastPathSegment ?: "Media"
    }

    fun setQueue(ctx: Context, uris: List<Uri>, nm: List<String>, index: Int, video: Boolean) {
        if (uris.isEmpty()) return
        ensure(ctx)
        saveProgress()
        items = uris.toList()
        names = nm.toList()
        isVideo = video
        idx = index.coerceIn(0, items.size - 1)
        droppedFrames = 0L
        liveRenderedFps = 0f
        fpsWinStartMs = 0L
        fpsWinFrames = 0
        renderedFrames = 0L
        loadAt(ctx, idx, saveCurrent = false)
    }

    fun cur(): Uri = items.getOrNull(idx) ?: items.first()
    fun isPlaying(): Boolean = mp?.isPlaying == true

    fun loadAt(ctx: Context, i: Int, saveCurrent: Boolean = true) {
        val p = ensure(ctx)
        if (items.isEmpty()) return
        if (saveCurrent) saveProgress()
        idx = i.coerceIn(0, items.size - 1)
        val uri = items[idx]
        title = names.getOrNull(idx) ?: nameOf(app, uri)
        val resume = if (isVideo || Prefs.audioResume(app)) Prefs.pos(app, uri.toString()) else 0L
        Prefs.setLastPlayedUri(app, uri.toString())
        val needsFreshSurface = isVideo && (
            forceDav1dForCurrentItem ||
            forceSoftwareVideoForCurrentItem ||
            videoDecoderName.contains("dav1d", ignoreCase = true)
        )
        forceDav1dForCurrentItem = false
        av1FallbackTried = false
        forceSoftwareVideoForCurrentItem = false
        swFallbackTried = false
        videoDecoderName = "Initializing MediaCodec…"
        ended = false
        resumeOnFocus = false
        resumeAfterBluetooth = false
        droppedFrames = 0L
        liveRenderedFps = 0f
        fpsWinStartMs = 0L
        fpsWinFrames = 0
        renderedFrames = 0L
        try {
            if (needsFreshSurface) {
                p.player.stop()
                p.recreateSurface()
            }
            val item = MediaItem.Builder().setUri(uri).setMediaId(uri.toString()).build()
            p.player.setMediaItem(item, resume.coerceAtLeast(0L))
            p.player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
            p.player.setPlaybackParameters(PlaybackParameters(1f, 1f))
            requestFocus()
            p.player.prepare()
            p.player.playWhenReady = true
            p.player.play()
            active = true
            holdLocks()
        } catch (e: Exception) {
            Toast.makeText(app, "File nahi khuli: ${e.message}", Toast.LENGTH_LONG).show()
        }
        // Keep the media foreground service available for audio and video playback.
        PlaybackService.start(ctx)
        listener?.onItemChanged()
        notifyChanged()
    }

    private fun onEnded() {
        if (items.isEmpty()) return
        idx = idx.coerceIn(0, items.size - 1)
        Prefs.setPos(app, items[idx].toString(), 0L)
        val rep = Prefs.repeatFor(app, isVideo)
        when {
            rep == 2 -> loadAt(app, idx)
            Prefs.shuffleFor(app, isVideo) && items.size > 1 -> loadAt(app, randomOther())
            idx + 1 < items.size -> loadAt(app, idx + 1)
            rep == 1 -> loadAt(app, 0)
            else -> { ended = true; active = false; releaseLocks(); notifyChanged() }
        }
    }
    private fun randomOther(): Int {
        var r = (0 until items.size).random()
        if (r == idx) r = (r + 1) % items.size
        return r
    }

    fun toggle(ctx: Context) {
        val p = mp ?: return
        if (ended) { loadAt(ctx, idx); return }
        if (p.isPlaying) { resumeOnFocus = false; resumeAfterBluetooth = false; p.pause(); saveProgress(); releaseLocks() }
        else { resumeAfterBluetooth = false; requestFocus(); p.play(); holdLocks() }
        notifyChanged()
    }
    fun pause() { resumeOnFocus = false; resumeAfterBluetooth = false; mp?.pause(); saveProgress(); releaseLocks() }
    fun next(ctx: Context) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            mp?.setTime(0)
            notifyChanged()
            return
        }
        if (Prefs.shuffleFor(app, isVideo)) loadAt(ctx, randomOther())
        else if (idx + 1 < items.size) loadAt(ctx, idx + 1)
        else loadAt(ctx, 0)
    }
    fun prev(ctx: Context) {
        if (items.isEmpty()) return
        if (items.size == 1) {
            mp?.setTime(0)
            notifyChanged()
            return
        }
        val target = if (idx > 0) idx - 1 else items.lastIndex
        loadAt(ctx, target)
    }
    val boostProcessor = BoostAudioProcessor()
    @Volatile var boostPercent: Int = 100
    @Volatile private var ioRecoveryCount = 0
    @Volatile private var lastIoRecoveryAt = 0L
    @Volatile private var lastSeekTargetMs = -1L
    @Volatile private var lastSeekAtMs = 0L

    fun seekTo(ms: Long) {
        val safeMs = ms.coerceAtLeast(0L)
        lastSeekTargetMs = safeMs
        lastSeekAtMs = android.os.SystemClock.elapsedRealtime()
        try {
            val exo = mp?.player
            if (exo != null) {
                val cur = exo.currentPosition.coerceAtLeast(0L)
                val params = when {
                    safeMs > cur -> androidx.media3.exoplayer.SeekParameters.NEXT_SYNC
                    safeMs < cur -> androidx.media3.exoplayer.SeekParameters.PREVIOUS_SYNC
                    else -> androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC
                }
                exo.setSeekParameters(params)
                exo.seekTo(safeMs)
                exo.playWhenReady = true
            } else {
                mp?.setTime(safeMs)
            }
        } catch (_: Throwable) {
            mp?.setTime(safeMs)
        }
        notifyChanged()
    }
    fun saveProgress() {
        val p = mp ?: return
        if (!active || items.isEmpty()) return
        val curUri = items.getOrNull(idx) ?: return
        val len = p.getLength(); val t = p.getTime(); val key = curUri.toString()
        if (!isVideo && !Prefs.audioResume(app)) Prefs.setPos(app, key, 0L) else if (len > 0 && t > 5000 && t < len - 5000) Prefs.setPos(app, key, t) else Prefs.setPos(app, key, 0L)
    }
    fun sleep(minutes: Int) { main.removeCallbacks(sleepRun); if (minutes > 0) main.postDelayed(sleepRun, minutes * 60000L) }
    private fun ensureBgServiceAlive() {
        try {
            if (!active) return
            val keepBg = !isVideo || bgAudio || Prefs.audioModeSession(app) || Prefs.videoBgPlay(app)
            if (keepBg && PlaybackService.instance == null) {
                PlaybackService.start(app)
            }
        } catch (_: Throwable) { }
    }

    fun stopAll(ctx: Context) {
        saveProgress(); main.removeCallbacks(sleepRun); main.removeCallbacks(releaseLockRun); resumeOnFocus = false; resumeAfterBluetooth = false
        AudioFxManager.release()
        try { mp?.player?.stop(); mp?.player?.release() } catch (_: Exception) { }
        PerfBoost.resetProfile()
        mp = null; active = false; ended = false; releaseLocks(); PlaybackService.stop(ctx); listener?.onItemChanged()
    }
    fun notifyChanged() { if (isPlaying()) holdLocks(); PlaybackService.instance?.refresh() }

    private fun requestFocus() {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (focusReq == null) {
                val attrs = AndroidAudioAttributes.Builder().setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                    .setContentType(AndroidAudioAttributes.CONTENT_TYPE_MUSIC).build()
                focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener { change -> main.post {
                        when (change) {
                            AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) {
                                resumeOnFocus = false
                                resumeAfterBluetooth = false
                                mp?.play()
                                holdLocks()
                                notifyChanged()
                            }
                            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                                // Do not duck or stutter on SMS/notification chimes or fingerprint UI.
                            }
                            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (isPlaying()) { resumeOnFocus = true; mp?.pause(); notifyChanged() }
                            AudioManager.AUDIOFOCUS_LOSS -> {
                                if (resumeAfterBluetooth) {
                                    resumeOnFocus = true
                                    mp?.pause()
                                    saveProgress()
                                    releaseLocks()
                                    notifyChanged()
                                } else {
                                    resumeOnFocus = false
                                    pause()
                                    notifyChanged()
                                }
                            }
                        }
                    } }.build()
            }
            val result = focusReq?.let { am.requestAudioFocus(it) } ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED && resumeOnFocus) {
                resumeOnFocus = false
                resumeAfterBluetooth = false
                mp?.play()
                holdLocks()
                notifyChanged()
            }
        } catch (_: Exception) { }
    }

    private fun isBluetoothOutput(d: AudioDeviceInfo): Boolean = when (d.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> true
        else -> false
    }

    private fun registerAudioDeviceCallback() {
        if (audioDeviceCallback != null) return
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                    main.post {
                        val removedBt = removedDevices.any { isBluetoothOutput(it) }
                        val btStillConnected = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isBluetoothOutput(it) }
                        if (removedBt && !btStillConnected && (isPlaying() || resumeOnFocus)) {
                            val autoBt = Prefs.btAutoResume(app)
                            resumeAfterBluetooth = autoBt
                            resumeOnFocus = autoBt
                            if (isPlaying()) mp?.pause()
                            saveProgress()
                            notifyChanged()
                        }
                    }
                }

                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                    main.post {
                        if (addedDevices.any { isBluetoothOutput(it) } && resumeAfterBluetooth && Prefs.btAutoResume(app)) {
                            requestFocus()
                        }
                    }
                }
            }
            am.registerAudioDeviceCallback(cb, main)
            audioDeviceCallback = cb
        } catch (_: Exception) { }
    }
}

object Dialogs {
    fun eq(a: Activity) {
        AudioFxManager.showDialog(a)
    }
    fun boost(a: Activity) {
        val p = Engine.mp ?: return
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val cur = Engine.boostPercent.coerceIn(100, 300)

        val box = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.parseColor("#111724"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), android.graphics.Color.parseColor("#00E5FF"))
            }
        }

        val title = android.widget.TextView(a).apply {
            text = "\uD83D\uDD0A Super Audio Booster"
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(android.graphics.Color.parseColor("#00E5FF"))
            gravity = android.view.Gravity.CENTER_HORIZONTAL
        }
        box.addView(title)

        val pctTv = android.widget.TextView(a).apply {
            textSize = 28f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, dp(2))
        }
        box.addView(pctTv)

        val statusTv = android.widget.TextView(a).apply {
            textSize = 12.5f
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        box.addView(statusTv)

        val sb = android.widget.SeekBar(a).apply {
            max = 200
            progress = cur - 100
        }

        fun applyVal(percent: Int, updateBar: Boolean) {
            val clamped = percent.coerceIn(100, 300)
            p.setVolume(clamped)
            if (updateBar && sb.progress != clamped - 100) sb.progress = clamped - 100
            val col = when {
                clamped <= 100 -> android.graphics.Color.parseColor("#00E676")
                clamped <= 175 -> android.graphics.Color.parseColor("#00E5FF")
                clamped <= 240 -> android.graphics.Color.parseColor("#FFAB40")
                else -> android.graphics.Color.parseColor("#FF4081")
            }
            pctTv.text = "${clamped}%"
            pctTv.setTextColor(col)
            statusTv.text = when {
                clamped <= 100 -> "Normal Volume (Boost Off)"
                clamped <= 175 -> "Clear Boost Active"
                clamped <= 240 -> "High Sound Booster Active"
                else -> "Ultra Max Booster Active (Soft-Limited)"
            }
            statusTv.setTextColor(col)
            sb.progressTintList = android.content.res.ColorStateList.valueOf(col)
            sb.thumbTintList = android.content.res.ColorStateList.valueOf(col)
        }

        sb.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) applyVal(100 + progress, false)
            }
            override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
        })
        box.addView(sb)

        val presetRow = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(12), 0, dp(6))
        }
        for (pv in intArrayOf(100, 150, 200, 250, 300)) {
            val b = android.widget.TextView(a).apply {
                text = "${pv}%"
                textSize = 12f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(android.graphics.Color.WHITE)
                gravity = android.view.Gravity.CENTER
                setPadding(dp(8), dp(7), dp(8), dp(7))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.parseColor("#1E283D"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), android.graphics.Color.parseColor("#44577A"))
                }
                setOnClickListener { applyVal(pv, true) }
            }
            presetRow.addView(b, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (pv < 300) dp(5) else 0
            })
        }
        box.addView(presetRow)

        applyVal(cur, true)

        var dlg: AlertDialog? = null
        val bottomRow = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val resetBtn = android.widget.TextView(a).apply {
            text = "Reset 100%"
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(android.graphics.Color.parseColor("#FF7043"))
            gravity = android.view.Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.parseColor("#22FF7043"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), android.graphics.Color.parseColor("#FF7043"))
            }
            setOnClickListener { applyVal(100, true) }
        }
        val doneBtn = android.widget.TextView(a).apply {
            text = "Done"
            textSize = 13.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(android.graphics.Color.parseColor("#061612"))
            gravity = android.view.Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.parseColor("#00E676"))
                cornerRadius = dp(20).toFloat()
            }
            setOnClickListener {
                Toast.makeText(a, "Audio Boost: ${Engine.boostPercent}%", Toast.LENGTH_SHORT).show()
                dlg?.dismiss()
            }
        }
        bottomRow.addView(resetBtn, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8)
        })
        bottomRow.addView(doneBtn, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(bottomRow)

        val dialog = AlertDialog.Builder(a).setView(box).create()
        dlg = dialog
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }
    fun sleep(a: Activity) {
        val mins = intArrayOf(0, 15, 30, 45, 60, 90)
        val names = arrayOf("Off", "15 mins", "30 mins", "45 mins", "60 mins", "90 mins")
        AlertDialog.Builder(a).setTitle("Sleep Timer").setItems(names) { _, i ->
            Engine.sleep(mins[i]); Toast.makeText(a, if (mins[i] > 0) "Sleep timer: ${names[i]}" else "Sleep timer off", Toast.LENGTH_SHORT).show()
        }.show()
    }
}
