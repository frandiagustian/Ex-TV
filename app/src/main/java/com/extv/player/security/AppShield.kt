package com.extv.player.security

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Debug
import com.extv.player.BuildConfig
import java.io.File

/**
 * Runtime integrity, signature, and anti-tampering checks for release builds.
 */
object AppShield {

    fun verifyOrExit(activity: Activity): Boolean {
        if (BuildConfig.DEBUG) return true
        if (!isIntegrityValid(activity)) {
            activity.finishAffinity()
            return false
        }
        return true
    }

    fun isIntegrityValid(context: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        if (isDebuggable(context) || Debug.isDebuggerConnected() || Debug.waitingForDebugger()) {
            return false
        }
        val actualCert = CryptoVault.getSigningCertSha256(context)
        if (actualCert.isEmpty() || !actualCert.equals(CryptoVault.expectedReleaseCertSha256(), ignoreCase = true)) {
            return false
        }
        if (hasHookingArtifacts()) {
            return false
        }
        return true
    }

    private fun isDebuggable(context: Context): Boolean {
        return (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private fun hasHookingArtifacts(): Boolean {
        val suspiciousPaths = arrayOf(
            "/data/local/tmp/frida-server",
            "/data/local/tmp/re.frida.server",
            "/system/framework/XposedBridge.jar"
        )
        for (p in suspiciousPaths) {
            if (File(p).exists()) return true
        }
        return try {
            Class.forName("de.robv.android.xposed.XposedBridge")
            true
        } catch (_: Throwable) {
            false
        }
    }
}
