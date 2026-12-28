
package com.raj.rajplayer

import android.net.Uri
import android.view.SurfaceView
import android.graphics.PixelFormat
import androidx.media3.common.VideoSize
import android.view.TextureView
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.util.UnstableApi
import android.media.audiofx.Equalizer as AndroidEqualizer

/** Compatibility facade for the existing RajPlayer UI. */
@OptIn(UnstableApi::class)
class MediaPlayer(val player: ExoPlayer) {

    data class TrackDescription(val id: Int, val name: String?)

    enum class ScaleType {
        SURFACE_BEST_FIT,
        SURFACE_FIT_SCREEN,
        SURFACE_FILL,
        SURFACE_16_9,
        SURFACE_4_3,
        SURFACE_ORIGINAL
    }

    private var host: FrameLayout? = null
    private var surface: SurfaceView? = null
    private var texture: TextureView? = null
    private var equalizer: AndroidEqualizer? = null
    private var loudness: android.media.audiofx.LoudnessEnhancer? = null
    private var loudnessSessionId: Int = 0
    private var scaleType: ScaleType = ScaleType.SURFACE_BEST_FIT
    private var layoutChangeListener: android.view.View.OnLayoutChangeListener? = null
    private var surfaceCallback: android.view.SurfaceHolder.Callback? = null
    private var boundSurface: android.view.Surface? = null
    @Volatile private var surfacePaused: Boolean = false
    @Volatile private var hasAttachedOutput: Boolean = false
    @Volatile private var surfaceReady: Boolean = false

    init {
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                adjustSurface()
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyLoudnessEffect(Engine.boostPercent, audioSessionId)
                AudioFxManager.attachSession(audioSessionId)
            }
        })
    }

    val isPlaying: Boolean
        get() = player.isPlaying

    // Keep the old Kotlin property name used by AudioActivity.
    // Custom JVM getter name avoids clash with fun getTime().
    @get:JvmName("getTimeProperty")
    val time: Long
        get() = player.currentPosition.coerceAtLeast(0L)

    fun play() {
        player.playWhenReady = true
        player.play()
    }

    fun pause() {
        player.pause()
    }

    fun getTime(): Long {
        return player.currentPosition.coerceAtLeast(0L)
    }

    fun getLength(): Long {
        return player.duration.takeIf { it > 0L } ?: 0L
    }

    fun setTime(ms: Long) {
        val dur = getLength()
        val safeMs = if (dur > 1000L) ms.coerceIn(0L, dur - 500L) else ms.coerceAtLeast(0L)
        val cur = player.currentPosition.coerceAtLeast(0L)
        val params = when {
            safeMs > cur -> androidx.media3.exoplayer.SeekParameters.NEXT_SYNC
            safeMs < cur -> androidx.media3.exoplayer.SeekParameters.PREVIOUS_SYNC
            else -> androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC
        }
        player.setSeekParameters(params)
        CaptionController.onSeek()
        player.seekTo(safeMs)
    }

    fun getRate(): Float = player.playbackParameters.speed.coerceIn(0.25f, 5f)

    fun setRate(rate: Float) {
        val safe = (Math.round(rate.coerceIn(0.25f, 5f) * 100f) / 100f)
        if (Math.abs(player.playbackParameters.speed - safe) >= 0.005f) {
            player.setPlaybackParameters(PlaybackParameters(safe, 1f))
        }
    }

    fun setAudioDelay(@Suppress("UNUSED_PARAMETER") delayUs: Long) {
        // Media3 does not expose a general per-item audio delay setter.
    }

    private fun applyLoudnessEffect(percent: Int, sessionId: Int) {
        try {
            if (percent > 100) {
                if (sessionId <= 0 || sessionId == C.AUDIO_SESSION_ID_UNSET) return
                if (loudness == null || loudnessSessionId != sessionId) {
                    try { loudness?.release() } catch (_: Exception) {}
                    loudness = android.media.audiofx.LoudnessEnhancer(sessionId)
                    loudnessSessionId = sessionId
                }
                // Clean +0 dB to +10 dB native loudness lift paired with PCM BoostAudioProcessor
                val gainMb = ((percent - 100) * 10).coerceIn(0, 1500)
                loudness?.setTargetGain(gainMb)
                loudness?.enabled = true
            } else {
                loudness?.setTargetGain(0)
                loudness?.enabled = false
            }
        } catch (_: Exception) {}
    }

    fun setVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 300)
        Engine.boostPercent = clamped
        Engine.boostProcessor.setBoostPercent(clamped)
        player.volume = (clamped.coerceAtMost(100) / 100f).coerceIn(0f, 1f)
        applyLoudnessEffect(clamped, player.audioSessionId)
    }

    private fun bindSurfaceIfValid(sv: SurfaceView) {
        val holder = sv.holder
        val s = holder.surface
        if (!surfacePaused && surfaceReady && s != null && s.isValid) {
            if (boundSurface !== s) {
                boundSurface = s
                hasAttachedOutput = true
                try {
                    player.setVideoSurfaceView(sv)
                } catch (_: Exception) { }
                adjustSurface()
            }
        }
    }

    fun pauseSurface() {
        surfacePaused = true
        boundSurface = null
        if (hasAttachedOutput) {
            hasAttachedOutput = false
            try {
                player.clearVideoSurface()
            } catch (_: Exception) { }
        }
    }

    fun resumeSurface() {
        surfacePaused = false
        surface?.let { sv ->
            bindSurfaceIfValid(sv)
            return
        }
        texture?.let { tv ->
            try {
                hasAttachedOutput = true
            player.setVideoTextureView(tv)
                adjustSurface()
            } catch (_: Exception) { }
        }
    }

    fun attachViews(
        container: FrameLayout,
        @Suppress("UNUSED_PARAMETER") subtitles: Any?,
        @Suppress("UNUSED_PARAMETER") useTexture: Boolean,
        grading: Boolean
    ) {
        if (host === container) {
            val existing = if (grading) texture else surface
            if (existing != null && existing.parent === container) {
                resumeSurface()
                return
            }
        }

        detachViews()
        surfacePaused = false
        host = container
        container.removeAllViews()

        val listener = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            adjustSurface()
        }
        layoutChangeListener = listener
        container.addOnLayoutChangeListener(listener)

        if (grading) {
            val tv = TextureView(container.context)
            texture = tv
            container.addView(
                tv,
                FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER)
            )
            hasAttachedOutput = true
            player.setVideoTextureView(tv)
            adjustVideoView(tv)
        } else {
            val sv = SurfaceView(container.context)
            surface = sv
            sv.keepScreenOn = true
            sv.holder.setFormat(PixelFormat.OPAQUE)

            val cb = object : android.view.SurfaceHolder.Callback {
                override fun surfaceCreated(holder: android.view.SurfaceHolder) {
                    surfaceReady = true
                    surface?.let { bindSurfaceIfValid(it) }
                }
                override fun surfaceChanged(
                    holder: android.view.SurfaceHolder,
                    format: Int,
                    width: Int,
                    height: Int
                ) {
                    if (width > 0 && height > 0) surfaceReady = true
                    if (boundSurface === holder.surface) {
                        adjustSurface()
                    } else {
                        surface?.let { bindSurfaceIfValid(it) }
                    }
                }
                override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
                    surfaceReady = false
                    if (boundSurface === holder.surface) {
                        boundSurface = null
                        if (hasAttachedOutput) {
                            hasAttachedOutput = false
                            try {
                                player.clearVideoSurface()
                            } catch (_: Exception) { }
                        }
                    }
                }
            }
            surfaceCallback = cb
            sv.holder.addCallback(cb)

            container.addView(
                sv,
                FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER)
            )
            bindSurfaceIfValid(sv)
            adjustSurface()
        }
    }

    fun detachViews() {
        surfacePaused = true
        surfaceReady = false
        boundSurface = null
        try {
            surfaceCallback?.let { cb ->
                surface?.holder?.removeCallback(cb)
            }
        } catch (_: Exception) { }
        surfaceCallback = null

        if (hasAttachedOutput) {
            hasAttachedOutput = false
            try {
                player.clearVideoSurface()
            } catch (_: Exception) { }
        }

        try {
            val oldHost = host
            layoutChangeListener?.let { listener ->
                oldHost?.removeOnLayoutChangeListener(listener)
            }
            oldHost?.removeAllViews()
        } catch (_: Exception) { }

        layoutChangeListener = null
        surface = null
        texture = null
        host = null
    }

    fun recreateSurface() {
        val container = host ?: return
        val grading = texture != null
        detachViews()
        attachViews(container, null, true, grading)
    }

    fun setVideoScale(scale: ScaleType) {
        scaleType = scale
        try {
            player.setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
        } catch (_: Exception) {
        }
        adjustSurface()
    }

    private fun adjustSurface() {
        surface?.let { adjustVideoView(it) }
        texture?.let { adjustVideoView(it) }
    }

    private fun adjustVideoView(view: android.view.View) {
        val parent = host ?: return
        parent.clipChildren = true
        parent.clipToPadding = true

        val vs = player.videoSize
        val vw = vs.width
        val vh = vs.height

        if (parent.width <= 0 || parent.height <= 0) {
            parent.post {
                if (view.parent === parent) {
                    adjustVideoView(view)
                }
            }
            return
        }

        if (vw <= 0 || vh <= 0) return

        PerfBoost.applySurfaceFrameRate(surface?.holder?.surface)

        val frameW = parent.width
        val frameH = parent.height
        val par = if (vs.pixelWidthHeightRatio > 0f) vs.pixelWidthHeightRatio else 1f
        val aspect = (vw.toFloat() * par) / vh.toFloat()
        val frameAspect = frameW.toFloat() / frameH.toFloat()

        val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return

        when (scaleType) {
            ScaleType.SURFACE_FIT_SCREEN -> {
                // Proportional full-screen crop-to-fill: removes black bars cleanly on all videos (incl. AV1 & cinema bars)
                if (frameAspect > aspect) {
                    lp.width = frameW
                    lp.height = (frameW / aspect).toInt().coerceAtLeast(frameH)
                } else {
                    lp.height = frameH
                    lp.width = (frameH * aspect).toInt().coerceAtLeast(frameW)
                }
            }

            ScaleType.SURFACE_FILL -> {
                // Exact full-screen stretch without cropping
                lp.width = frameW
                lp.height = frameH
            }

            ScaleType.SURFACE_16_9 -> {
                val a = 16f / 9f
                if (frameAspect > a) {
                    lp.height = frameH
                    lp.width = (frameH * a).toInt()
                } else {
                    lp.width = frameW
                    lp.height = (frameW / a).toInt()
                }
            }

            ScaleType.SURFACE_4_3 -> {
                val a = 4f / 3f
                if (frameAspect > a) {
                    lp.height = frameH
                    lp.width = (frameH * a).toInt()
                } else {
                    lp.width = frameW
                    lp.height = (frameW / a).toInt()
                }
            }

            ScaleType.SURFACE_ORIGINAL -> {
                val effW = (vw * par).toInt().coerceAtLeast(1)
                if (effW <= frameW && vh <= frameH) {
                    lp.width = effW
                    lp.height = vh
                } else if (frameAspect > aspect) {
                    lp.height = frameH
                    lp.width = (frameH * aspect).toInt()
                } else {
                    lp.width = frameW
                    lp.height = (frameW / aspect).toInt()
                }
            }

            else -> {
                // SURFACE_BEST_FIT: clean proportional fit inside screen
                if (kotlin.math.abs(frameAspect - aspect) / frameAspect < 0.025f) {
                    lp.width = frameW
                    lp.height = frameH
                } else if (frameAspect > aspect) {
                    lp.height = frameH
                    lp.width = (frameH * aspect).toInt()
                } else {
                    lp.width = frameW
                    lp.height = (frameW / aspect).toInt()
                }
            }
        }

        lp.gravity = android.view.Gravity.CENTER
        view.layoutParams = lp
        view.requestLayout()
    }

    private fun tracks(type: Int): Array<TrackDescription> {
        val result = ArrayList<TrackDescription>()

        player.currentTracks.groups.forEachIndexed { gi, group ->
            if (group.type == type) {
                for (ti in 0 until group.length) {
                    val f = group.getTrackFormat(ti)
                    val label = f.label ?: f.language ?: "Track ${ti + 1}"

                    result.add(
                        TrackDescription(gi * 1000 + ti, label)
                    )
                }
            }
        }

        return result.toTypedArray()
    }

    fun getAudioTracks(): Array<TrackDescription> {
        return tracks(C.TRACK_TYPE_AUDIO)
    }

    fun getSpuTracks(): Array<TrackDescription> {
        return tracks(C.TRACK_TYPE_TEXT)
    }

    private fun selectTrack(type: Int, id: Int) {
        val groups = player.currentTracks.groups

        if (id < 0) {
            player.trackSelectionParameters =
                player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type)
                    .setTrackTypeDisabled(type, true)
                    .build()
            return
        }

        val gi = id / 1000
        val ti = id % 1000

        val group = groups.getOrNull(gi) ?: return

        if (group.type != type || ti !in 0 until group.length) {
            return
        }

        val override = TrackSelectionOverride(
            group.mediaTrackGroup,
            listOf(ti)
        )

        player.trackSelectionParameters =
            player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(type, false)
                .clearOverridesOfType(type)
                .addOverride(override)
                .build()
    }

    fun setAudioTrack(id: Int) {
        selectTrack(C.TRACK_TYPE_AUDIO, id)
    }

    fun setSpuTrack(id: Int) {
        selectTrack(C.TRACK_TYPE_TEXT, id)
    }

    fun getVideoTracksCount(): Int {
        return player.currentTracks.groups.count {
            it.type == C.TRACK_TYPE_VIDEO
        }
    }

    fun getVideoTrack(): Int {
        return if (
            player.currentTracks.groups.any { g ->
                g.type == C.TRACK_TYPE_VIDEO &&
                    (0 until g.length).any { g.isTrackSelected(it) }
            }
        ) 0 else -1
    }

    fun setVideoTrack(id: Int) {
        val disable = id < 0
        val alreadyDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
        if (disable == alreadyDisabled) return
        player.trackSelectionParameters =
            player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disable)
                .build()
    }

    fun addSlave(type: Int, uri: Uri, select: Boolean) {
        val old = player.currentMediaItem ?: return

        val ext = uri.lastPathSegment
            ?.substringAfterLast('.', "srt")
            ?.lowercase() ?: "srt"

        val mime = when (ext) {
            "vtt" -> "text/vtt"
            "ass", "ssa" -> "text/x-ssa"
            else -> "application/x-subrip"
        }

        val cfg = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(mime)
            .setLanguage("und")
            .setSelectionFlags(
                if (select) C.SELECTION_FLAG_DEFAULT else 0
            )
            .build()

        val pos = player.currentPosition
        val wasPlaying = player.isPlaying

        val existing =
            old.localConfiguration?.subtitleConfigurations.orEmpty()

        val updated = old.buildUpon()
            .setSubtitleConfigurations(existing + cfg)
            .build()

        player.setMediaItem(updated, pos)
        player.prepare()
        player.playWhenReady = wasPlaying
    }

    fun setEqualizer(preset: Equalizer?) {
        try {
            equalizer?.release()
            equalizer = null

            if (preset != null) {
                val eq = AndroidEqualizer(0, player.audioSessionId)
                eq.enabled = true
                eq.usePreset(preset.index.toShort())
                equalizer = eq
            }
        } catch (_: Exception) {
        }
    }

    data class Equalizer(val index: Int) {
        companion object {
            private val names = arrayOf(
                "Flat",
                "Classical",
                "Dance",
                "Folk",
                "Heavy Metal",
                "Hip Hop",
                "Jazz",
                "Pop",
                "Rock"
            )

            fun getPresetCount(): Int = names.size

            fun getPresetName(i: Int): String {
                return names.getOrElse(i) { "Preset $i" }
            }

            fun createFromPreset(i: Int): Equalizer {
                return Equalizer(i.coerceIn(0, names.lastIndex))
            }
        }
    }
}
