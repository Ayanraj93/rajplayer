package com.raj.rajplayer

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.lang.ref.WeakReference
import java.util.Locale

@OptIn(UnstableApi::class)
object CaptionController {

    enum class Mode { NONE, ENGLISH, HINDI }

    @Volatile
    var mode: Mode = Mode.NONE
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var overlayRef: WeakReference<TextView>? = null
    @Volatile
    private var lastCueText: String = ""

    fun bindView(tv: TextView) {
        overlayRef = WeakReference(tv)
        renderCurrentText()
    }

    fun unbindView(tv: TextView?) {
        if (tv == null || overlayRef?.get() === tv) {
            overlayRef = null
        }
    }

    fun resetToDefaultOff(player: ExoPlayer?) {
        mode = Mode.NONE
        lastCueText = ""
        try {
            player?.let { p ->
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            }
        } catch (_: Throwable) { }
        renderCurrentText()
    }

    fun onCues(cueGroup: CueGroup) {
        val text = try {
            cueGroup.cues
                .mapNotNull { it.text?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .joinToString("\n")
        } catch (_: Throwable) {
            ""
        }
        lastCueText = text
        renderCurrentText()
    }

    private fun renderCurrentText() {
        mainHandler.post {
            val tv = overlayRef?.get() ?: return@post
            val disabled = try {
                Engine.mp?.player?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_TEXT) == true
            } catch (_: Throwable) {
                false
            }
            if (disabled || lastCueText.isEmpty()) {
                tv.text = ""
                tv.visibility = View.GONE
            } else {
                tv.text = lastCueText
                tv.visibility = View.VISIBLE
            }
        }
    }

    fun openDialog(activity: Activity, player: ExoPlayer?) {
        val items = arrayOf(
            if (mode == Mode.NONE) "None (Off)  \u2713" else "None (Off)",
            if (mode == Mode.ENGLISH) "English  \u2713" else "English",
            if (mode == Mode.HINDI) "\u0939\u093F\u0902\u0926\u0940 (Hindi)  \u2713" else "\u0939\u093F\u0902\u0926\u0940 (Hindi)"
        )
        AlertDialog.Builder(activity)
            .setTitle("Captions / \u0915\u0948\u092A\u094D\u0936\u0928")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        resetToDefaultOff(player)
                        PlaybackErrorUi.show(
                            activity,
                            "Captions: None (Off)",
                            "\u0915\u0948\u092A\u094D\u0936\u0928 \u092C\u0902\u0926 \u0939\u0948",
                            0xFF38BDF8.toInt(),
                            0xFFFACC15.toInt()
                        )
                    }
                    1 -> selectLanguage(activity, player, Mode.ENGLISH)
                    2 -> selectLanguage(activity, player, Mode.HINDI)
                }
            }
            .show()
    }

    private fun selectLanguage(activity: Activity, player: ExoPlayer?, target: Mode) {
        if (player == null) {
            PlaybackErrorUi.show(activity, "No active video", "\u0915\u094B\u0908 \u0935\u0940\u0921\u093F\u092F\u094B \u092A\u094D\u0932\u0947 \u0928\u0939\u0940\u0902 \u0939\u0948")
            return
        }
        val groups = player.currentTracks.groups
        var matchedGroupIdx = -1
        var matchedTrackIdx = -1

        for (gi in groups.indices) {
            val g = groups[gi]
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (ti in 0 until g.length) {
                val fmt = g.getTrackFormat(ti)
                val lang = (fmt.language ?: "").lowercase(Locale.US)
                val label = (fmt.label ?: "").lowercase(Locale.US)
                val hit = when (target) {
                    Mode.ENGLISH -> lang == "en" || lang.startsWith("en-") || lang.startsWith("en_") ||
                        lang == "eng" || label.contains("english") || label.contains("eng")
                    Mode.HINDI -> lang == "hi" || lang.startsWith("hi-") || lang.startsWith("hi_") ||
                        lang == "hin" || label.contains("hindi") || label.contains("hin") ||
                        label.contains("\u0939\u093F\u0902\u0926") || label.contains("\u0939\u093F\u0928\u094D\u0926")
                    Mode.NONE -> false
                }
                if (hit) {
                    matchedGroupIdx = gi
                    matchedTrackIdx = ti
                    break
                }
            }
            if (matchedGroupIdx >= 0) break
        }

        if (matchedGroupIdx >= 0) {
            val group = groups[matchedGroupIdx]
            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(matchedTrackIdx))
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .addOverride(override)
                .build()
            mode = target
            renderCurrentText()
            if (target == Mode.ENGLISH) {
                PlaybackErrorUi.show(
                    activity,
                    "Captions: English",
                    "\u0907\u0902\u0917\u094D\u0932\u093F\u0936 \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942",
                    0xFF22C55E.toInt(),
                    0xFFFACC15.toInt()
                )
            } else {
                PlaybackErrorUi.show(
                    activity,
                    "Captions: Hindi",
                    "\u0939\u093F\u0902\u0926\u0940 \u0915\u0948\u092A\u094D\u0936\u0928 \u091A\u093E\u0932\u0942",
                    0xFF22C55E.toInt(),
                    0xFFFACC15.toInt()
                )
            }
        } else {
            if (target == Mode.ENGLISH) {
                PlaybackErrorUi.show(
                    activity,
                    "No English caption in video",
                    "\u0907\u0938 \u0935\u0940\u0921\u093F\u092F\u094B \u092E\u0947\u0902 English \u0915\u0948\u092A\u094D\u0936\u0928 \u0928\u0939\u0940\u0902 \u0939\u0948"
                )
            } else {
                PlaybackErrorUi.show(
                    activity,
                    "No Hindi caption in video",
                    "\u0907\u0938 \u0935\u0940\u0921\u093F\u092F\u094B \u092E\u0947\u0902 \u0939\u093F\u0902\u0926\u0940 \u0915\u0948\u092A\u094D\u0936\u0928 \u0928\u0939\u0940\u0902 \u0939\u0948"
                )
            }
        }
    }
}
