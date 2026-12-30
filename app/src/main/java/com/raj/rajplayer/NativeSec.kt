package com.raj.rajplayer

internal object NativeSec {
    @Volatile private var loaded = false

    init {
        try {
            System.loadLibrary("rajplayer_mp3")
            loaded = true
        } catch (_: Throwable) {
            loaded = false
        }
    }

    fun isReady(): Boolean = loaded

    @JvmStatic external fun signApiPayload(ts: String, nonce: String, body: String): String
    @JvmStatic external fun leasePubKeyB64(): String
}
