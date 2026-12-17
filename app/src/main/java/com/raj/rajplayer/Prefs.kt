package com.raj.rajplayer

import android.content.Context
import android.graphics.Color

// Theme presets: rgb | pink | dark | light | gradient | none
object Theme {
    val MODES = arrayOf("rgb", "pink", "dark", "light", "gradient", "none")
    val NAMES = arrayOf("RGB", "Pink", "Dark", "Light", "Gradient", "None")

    fun hueAt(deg: Float): Int {
        val h = ((deg % 360f) + 360f) % 360f
        return Color.HSVToColor(floatArrayOf(h, 0.85f, 1f))
    }

    fun rgbNow(offset: Float): Int = hueAt((System.currentTimeMillis() / 20L % 360L).toFloat() + offset)

    fun accentOf(mode: String): Int = when (mode) {
        "rgb" -> rgbNow(0f)
        "pink" -> Color.parseColor("#FF4081")
        "light" -> Color.parseColor("#2979FF")
        "gradient" -> Color.parseColor("#E040FB")
        else -> Color.parseColor("#00E676")
    }

    fun preset(mode: String, key: String): Int {
        val light = mode == "light"
        val accent = accentOf(mode)
        return when (key) {
            Prefs.K_BG -> when (mode) {
                "light" -> Color.parseColor("#F5F7FA")
                "pink" -> Color.parseColor("#1A0A12")
                "gradient" -> Color.parseColor("#120A1E")
                "rgb" -> Color.parseColor("#05060D")
                else -> Color.parseColor("#0B0F14")
            }
            Prefs.K_ACCENT -> accent
            Prefs.K_TEXT, Prefs.K_ATEXT -> when (mode) {
                "dark" -> Color.parseColor("#FFFFFF")
                "light" -> Color.parseColor("#111111")
                else -> Color.parseColor("#69F0AE")
            }
            Prefs.K_VBAR -> Color.parseColor("#99000000")
            Prefs.K_VTEXT -> if (mode == "dark") Color.parseColor("#FFFFFF") else Color.parseColor("#69F0AE")
            Prefs.K_ABAR -> (accent and 0x00FFFFFF) or 0x33000000
            Prefs.K_ICON -> when (mode) {
                "dark" -> Color.parseColor("#FFFFFF")
                "light" -> Color.parseColor("#111111")
                else -> Color.parseColor("#69F0AE")
            }
            else -> if (mode == "dark") Color.parseColor("#FFFFFF") else Color.parseColor("#69F0AE")
        }
    }
}

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("rajplayer_ultra", Context.MODE_PRIVATE)

    // purane keys (bg/text/accent) wahi hain, isliye manual rang jas ke tas rehte hain
    const val K_BG = "bg"
    const val K_TEXT = "text"
    const val K_ACCENT = "accent"
    const val K_VBAR = "c_vbar"
    const val K_VTEXT = "c_vtext"
    const val K_ABAR = "c_abar"
    const val K_ATEXT = "c_atext"
    const val K_ICON = "c_icon"
    val COLOR_KEYS = arrayOf(K_BG, K_TEXT, K_ACCENT, K_VBAR, K_VTEXT, K_ABAR, K_ATEXT, K_ICON)

    fun themeMode(c: Context): String = p(c).getString("theme_mode", "dark") ?: "dark"

    fun setThemeMode(c: Context, mode: String, resetColors: Boolean) {
        val e = p(c).edit()
        e.putString("theme_mode", mode)
        if (resetColors) for (k in COLOR_KEYS) e.remove(k)
        e.apply()
    }

    fun color(c: Context, key: String): Int {
        val s = p(c)
        return if (s.contains(key)) s.getInt(key, 0) else Theme.preset(themeMode(c), key)
    }

    fun hasOverride(c: Context, key: String): Boolean = p(c).contains(key)
    fun setColor(c: Context, key: String, v: Int) { p(c).edit().putInt(key, v).apply() }
    fun clearColor(c: Context, key: String) { p(c).edit().remove(key).apply() }

    fun resetColors(c: Context) {
        val e = p(c).edit()
        for (k in COLOR_KEYS) e.remove(k)
        e.apply()
    }

    fun bg(c: Context): Int = color(c, K_BG)
    fun text(c: Context): Int = color(c, K_TEXT)
    fun accent(c: Context): Int = color(c, K_ACCENT)
    fun videoBarColor(c: Context): Int = color(c, K_VBAR)
    fun videoTextColor(c: Context): Int = color(c, K_VTEXT)
    fun audioBarColor(c: Context): Int = color(c, K_ABAR)
    fun audioTextColor(c: Context): Int = color(c, K_ATEXT)
    fun iconColor(c: Context): Int = color(c, K_ICON)

    fun setBg(c: Context, v: Int) = setColor(c, K_BG, v)
    fun setText(c: Context, v: Int) = setColor(c, K_TEXT, v)
    fun setAccent(c: Context, v: Int) = setColor(c, K_ACCENT, v)

    // ---- animation ----
    fun atomicOn(c: Context): Boolean = p(c).getBoolean("atomic_on", true)
    fun setAtomicOn(c: Context, v: Boolean) { p(c).edit().putBoolean("atomic_on", v).apply() }

    fun videoMarginAnim(c: Context): Boolean = p(c).getBoolean("vmargin_anim", true)
    fun setVideoMarginAnim(c: Context, v: Boolean) { p(c).edit().putBoolean("vmargin_anim", v).apply() }

    // 0.5x .. 6.0x
    fun atomSpeed(c: Context): Float = p(c).getFloat("atom_speed", 1f).coerceIn(0.5f, 6f)
    fun setAtomSpeed(c: Context, v: Float) { p(c).edit().putFloat("atom_speed", v.coerceIn(0.5f, 6f)).apply() }

    fun rgbBorder(c: Context): Boolean = p(c).getBoolean("rgb_border", false)
    fun setRgbBorder(c: Context, v: Boolean) { p(c).edit().putBoolean("rgb_border", v).apply() }

    // ---- video behaviour ----
    fun autoOrient(c: Context): Boolean = p(c).getBoolean("auto_orient", true)
    fun setAutoOrient(c: Context, v: Boolean) { p(c).edit().putBoolean("auto_orient", v).apply() }

    fun muteFast(c: Context): Boolean = p(c).getBoolean("mute_fast", true)
    fun setMuteFast(c: Context, v: Boolean) { p(c).edit().putBoolean("mute_fast", v).apply() }

    // ---- last played ----
    fun lastPlayedUri(c: Context): String? = p(c).getString("last_uri", null)
    fun setLastPlayedUri(c: Context, v: String?) { p(c).edit().putString("last_uri", v).apply() }

    fun wall(c: Context): String? = p(c).getString("wall", null)
    fun setWall(c: Context, v: String?) { p(c).edit().putString("wall", v).apply() }

    // Audio Player appearance is isolated from Video List and Music List appearance.
    fun audioWall(c: Context): String? = p(c).getString("audio_wall", null)
    fun setAudioWall(c: Context, v: String?) { p(c).edit().putString("audio_wall", v).apply() }
    fun audioTheme(c: Context): String = p(c).getString("audio_theme", "basic") ?: "basic"
    fun setAudioTheme(c: Context, v: String) { p(c).edit().putString("audio_theme", v).apply() }
    fun audioModeSession(c: Context): Boolean = p(c).getBoolean("audio_mode_session", false)
    fun setAudioModeSession(c: Context, v: Boolean) { p(c).edit().putBoolean("audio_mode_session", v).apply() }

    fun pos(c: Context, key: String): Long = p(c).getLong("pos_" + key, 0L)
    fun setPos(c: Context, key: String, v: Long) {
        val e = p(c).edit()
        if (v <= 0L) e.remove("pos_" + key) else e.putLong("pos_" + key, v)
        e.apply()
    }

    fun hw(c: Context): Boolean = p(c).getBoolean("hw", true)
    fun setHw(c: Context, v: Boolean) { p(c).edit().putBoolean("hw", v).apply() }

    fun seekSec(c: Context): Int = p(c).getInt("seek_sec", 10).coerceIn(10, 240)
    fun setSeekSec(c: Context, v: Int) { p(c).edit().putInt("seek_sec", v.coerceIn(10, 240)).apply() }

    // Minimum audio duration filter (Music tab only)
    fun audioMinDurationMs(c: Context): Long =
        p(c).getLong("audio_min_duration_ms", 0L).coerceIn(0L, 86400000L)

    fun setAudioMinDurationMs(c: Context, v: Long) {
        p(c).edit().putLong("audio_min_duration_ms", v.coerceIn(0L, 86400000L)).apply()
    }

    fun sortMode(c: Context): Int = p(c).getInt("sort_mode", 0)
    fun setSortMode(c: Context, v: Int) { p(c).edit().putInt("sort_mode", v).apply() }

    fun sortAsc(c: Context): Boolean = p(c).getBoolean("sort_asc", false)
    fun setSortAsc(c: Context, v: Boolean) { p(c).edit().putBoolean("sort_asc", v).apply() }

    fun gridView(c: Context): Boolean = p(c).getBoolean("grid_view", false)
    fun setGridView(c: Context, v: Boolean) { p(c).edit().putBoolean("grid_view", v).apply() }

    fun bgAudio(c: Context): Boolean = p(c).getBoolean("bg_audio2", true)
    fun setBgAudio(c: Context, v: Boolean) { p(c).edit().putBoolean("bg_audio2", v).apply() }

    fun audioResume(c: Context): Boolean = p(c).getBoolean("audio_resume", false)
    fun setAudioResume(c: Context, v: Boolean) { p(c).edit().putBoolean("audio_resume", v).apply() }
    fun videoScale(c: Context): Int = p(c).getInt("video_scale_mode", 1).coerceIn(0, 5)
    fun setVideoScale(c: Context, v: Int) { p(c).edit().putInt("video_scale_mode", v.coerceIn(0, 5)).apply() }

    // audio ke repeat/shuffle
    fun repeat(c: Context): Int = p(c).getInt("repeat", 0)
    fun setRepeat(c: Context, v: Int) { p(c).edit().putInt("repeat", v).apply() }
    fun shuffle(c: Context): Boolean = p(c).getBoolean("shuffle", false)
    fun setShuffle(c: Context, v: Boolean) { p(c).edit().putBoolean("shuffle", v).apply() }

    // video aur audio ke repeat/shuffle ek dusre se linked (hamesha synced)
    fun repeatFor(c: Context, @Suppress("UNUSED_PARAMETER") video: Boolean): Int = repeat(c)
    fun setRepeatFor(c: Context, @Suppress("UNUSED_PARAMETER") video: Boolean, v: Int) {
        setRepeat(c, v)
    }
    fun shuffleFor(c: Context, @Suppress("UNUSED_PARAMETER") video: Boolean): Boolean = shuffle(c)
    fun setShuffleFor(c: Context, @Suppress("UNUSED_PARAMETER") video: Boolean, v: Boolean) {
        setShuffle(c, v)
    }

    fun favs(c: Context): Set<String> {
        return p(c).getStringSet("fav_uris", emptySet()) ?: emptySet()
    }

    fun toggleFav(c: Context, uriStr: String): Boolean {
        val set = favs(c).toMutableSet()
        val added = if (set.contains(uriStr)) {
            set.remove(uriStr)
            false
        } else {
            set.add(uriStr)
            true
        }
        p(c).edit().putStringSet("fav_uris", set).apply()
        return added
    }

    fun isFav(c: Context, uriStr: String): Boolean = favs(c).contains(uriStr)

    // ---- bookmarks ----
    fun bms(c: Context, key: String): List<Long> {
        val s = p(c).getString("bm_" + key, "") ?: ""
        if (s.isEmpty()) return emptyList()
        return s.split(",").mapNotNull { it.toLongOrNull() }
    }

    fun setBms(c: Context, key: String, v: List<Long>) {
        val e = p(c).edit()
        if (v.isEmpty()) e.remove("bm_" + key) else e.putString("bm_" + key, v.joinToString(","))
        e.apply()
    }

    fun videoBgPlay(c: Context): Boolean = p(c).getBoolean("video_bg_play", false)
    fun setVideoBgPlay(c: Context, v: Boolean) { p(c).edit().putBoolean("video_bg_play", v).apply() }

    fun alwaysAudioMode(c: Context): Boolean = p(c).getBoolean("always_audio_mode_back", false)
    fun setAlwaysAudioMode(c: Context, v: Boolean) { p(c).edit().putBoolean("always_audio_mode_back", v).apply() }

    fun showMiniBar(c: Context): Boolean = p(c).getBoolean("show_mini_bar", true)
    fun setShowMiniBar(c: Context, v: Boolean) { p(c).edit().putBoolean("show_mini_bar", v).apply() }

    fun doubleTapSeekSec(c: Context): Int = p(c).getInt("double_tap_seek_sec", 30).coerceIn(1, 300)
    fun setDoubleTapSeekSec(c: Context, v: Int) { p(c).edit().putInt("double_tap_seek_sec", v.coerceIn(1, 300)).apply() }

    // ---- live 4K tuning box ----
    fun tuneAv1Mode(c: Context): Int = p(c).getInt("tune_av1_mode", 0).coerceIn(0, 2)
    fun setTuneAv1Mode(c: Context, v: Int) { p(c).edit().putInt("tune_av1_mode", v.coerceIn(0, 2)).apply() }

    fun tuneDav1dThreads(c: Context): Int = p(c).getInt("tune_dav1d_threads", 0).coerceIn(0, 32)
    fun setTuneDav1dThreads(c: Context, v: Int) { p(c).edit().putInt("tune_dav1d_threads", v.coerceIn(0, 32)).apply() }

    fun tuneDav1dFrameDelay(c: Context): Int = p(c).getInt("tune_dav1d_frame_delay", 0).coerceIn(0, 32)
    fun setTuneDav1dFrameDelay(c: Context, v: Int) { p(c).edit().putInt("tune_dav1d_frame_delay", v.coerceIn(0, 32)).apply() }

    fun tuneDav1dInBuf(c: Context): Int = p(c).getInt("tune_dav1d_in_buf", 4).coerceIn(2, 64)
    fun setTuneDav1dInBuf(c: Context, v: Int) { p(c).edit().putInt("tune_dav1d_in_buf", v.coerceIn(2, 64)).apply() }

    fun tuneDav1dOutBuf(c: Context): Int = p(c).getInt("tune_dav1d_out_buf", 4).coerceIn(2, 64)
    fun setTuneDav1dOutBuf(c: Context, v: Int) { p(c).edit().putInt("tune_dav1d_out_buf", v.coerceIn(2, 64)).apply() }

    fun tuneDav1dCustomAlloc(c: Context): Boolean = p(c).getBoolean("tune_dav1d_custom_alloc", false)
    fun setTuneDav1dCustomAlloc(c: Context, v: Boolean) { p(c).edit().putBoolean("tune_dav1d_custom_alloc", v).apply() }

    fun tuneAsyncQueue(c: Context): Boolean = p(c).getBoolean("tune_async_queue", true)
    fun setTuneAsyncQueue(c: Context, v: Boolean) { p(c).edit().putBoolean("tune_async_queue", v).apply() }

    fun tunePerfBoost(c: Context): Boolean = p(c).getBoolean("tune_perf_boost", true)
    fun setTunePerfBoost(c: Context, v: Boolean) { p(c).edit().putBoolean("tune_perf_boost", v).apply() }

    fun tuneRgbMs(c: Context): Int = p(c).getInt("tune_rgb_ms", 250).coerceIn(0, 2000)
    fun setTuneRgbMs(c: Context, v: Int) { p(c).edit().putInt("tune_rgb_ms", v.coerceIn(0, 2000)).apply() }

    fun tuneGearMs(c: Context): Int = p(c).getInt("tune_gear_ms", 300).coerceIn(0, 2000)
    fun setTuneGearMs(c: Context, v: Int) { p(c).edit().putInt("tune_gear_ms", v.coerceIn(0, 2000)).apply() }

    fun tuneRefreshMode(c: Context): Int = p(c).getInt("tune_refresh_mode", 0).coerceIn(0, 3)
    fun setTuneRefreshMode(c: Context, v: Int) { p(c).edit().putInt("tune_refresh_mode", v.coerceIn(0, 3)).apply() }

    fun resetTuning(c: Context) {
        p(c).edit()
            .remove("tune_av1_mode")
            .remove("tune_dav1d_threads")
            .remove("tune_dav1d_frame_delay")
            .remove("tune_dav1d_in_buf")
            .remove("tune_dav1d_out_buf")
            .remove("tune_dav1d_custom_alloc")
            .remove("tune_async_queue")
            .remove("tune_perf_boost")
            .remove("tune_rgb_ms")
            .remove("tune_gear_ms")
            .remove("tune_refresh_mode")
            .apply()
    }
}
