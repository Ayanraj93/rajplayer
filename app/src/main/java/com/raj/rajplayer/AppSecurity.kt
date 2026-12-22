package com.raj.rajplayer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

object AppSecurity {
    private const val EXPECTED_PKG = "com.raj.rajplayer"

    fun isDebug(ctx: Context): Boolean =
        (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun getApkSha256Bytes(ctx: Context): ByteArray? {
        return try {
            val pm = ctx.packageManager
            val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = info.signingInfo ?: return null
                val sigs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                sigs.firstOrNull()?.toByteArray() ?: return null
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray() ?: return null
            }
            MessageDigest.getInstance("SHA-256").digest(sigBytes)
        } catch (_: Exception) {
            null
        }
    }

    fun getApkSha256(ctx: Context): String {
        val bytes = getApkSha256Bytes(ctx) ?: return ""
        return bytes.joinToString("") { "%02X".format(it) }
    }

    fun verify(ctx: Context): Boolean {
        if (ctx.packageName != EXPECTED_PKG) return false
        val masked = SigLockData.MASKED
        if (masked.size != 32) return false
        if (isDebug(ctx)) return false
        val actual = getApkSha256Bytes(ctx) ?: return false
        if (actual.size != 32) return false
        var diff = 0
        for (i in 0 until 32) {
            val expectedByte = (masked[i] xor ((SigLockData.BASE + i * SigLockData.STEP) and 0xFF)) and 0xFF
            val actualByte = actual[i].toInt() and 0xFF
            diff = diff or (expectedByte xor actualByte)
        }
        return diff == 0
    }

    fun enforce(ctx: Context) {
        if (!verify(ctx)) {
            try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Throwable) {}
            try { Runtime.getRuntime().halt(1) } catch (_: Throwable) {}
            throw SecurityException("Integrity verification failed")
        }
    }
}
